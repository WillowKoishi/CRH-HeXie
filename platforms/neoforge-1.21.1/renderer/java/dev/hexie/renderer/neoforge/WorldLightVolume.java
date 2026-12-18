package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.RendererBackend.Section;
import dev.hexie.renderer.mc.RendererBackend.Snapshot;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.phys.AABB;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import static org.lwjgl.opengl.GL45C.*;

/** A section-aligned light volume. Camera motion shifts the existing samples in place.
 * Only newly exposed or dirty sections need to read the world's light layers. */
final class WorldLightVolume {
    private static final int VOL_XZ = 192; // 12 chunks wide (±96m + velocity look-ahead up to 144m ahead, 3.4 MB L2-friendly!)
    private static final int VOL_Y  = 48;  // 3 sections tall (±24m)
    private static final int MAX_SECTIONS_PER_FRAME = 24;
    private static final int MAX_SECTIONS_FAST_MOVE = 64;
    private static final int PROBE_STRIDE = 512;

    record Grid(int x, int y, int z, int width, int height, int depth) {
        static Grid around(Vec focus, double leadX, double leadY, double leadZ) {
            double fx = (focus != null ? focus.x() : 0.0) + leadX;
            double fy = (focus != null ? focus.y() : 64.0) + leadY;
            double fz = (focus != null ? focus.z() : 0.0) + leadZ;
            // Snap to 16-block chunk grid centered on velocity-biased camera focus
            int gx = (((int) Math.floor(fx) - VOL_XZ / 2 + 8) >> 4) << 4;
            int gy = (((int) Math.floor(fy) - VOL_Y / 2 + 8) >> 4) << 4;
            int gz = (((int) Math.floor(fz) - VOL_XZ / 2 + 8) >> 4) << 4;
            return new Grid(gx, gy, gz, VOL_XZ, VOL_Y, VOL_XZ);
        }

        // Initial sampling has no previous visible grid. Use the exact same
        // snap as around(), even when the player moves just across a boundary.
        boolean centeredOn(Vec focus) {
            double dx = focus.x() - (x + width * 0.5);
            double dy = focus.y() - (y + height * 0.5);
            double dz = focus.z() - (z + depth * 0.5);
            return dx >= -8 && dx < 8 && dy >= -8 && dy < 8 && dz >= -8 && dz < 8;
        }

        boolean needsShift(Vec focus, double leadX, double leadY, double leadZ) {
            if (focus == null) return false;
            double cx = x + width * 0.5;
            double cy = y + height * 0.5;
            double cz = z + depth * 0.5;
            double tx = focus.x() + leadX;
            double ty = focus.y() + leadY;
            double tz = focus.z() + leadZ;
            // Smooth hysteresis (> 20m XZ, > 10m Y) on 192x48x192 volume keeps >=76m behind & >=124m ahead at 350 km/h!
            return Math.abs(tx - cx) > 20.0
                    || Math.abs(ty - cy) > 10.0
                    || Math.abs(tz - cz) > 20.0;
        }
    }

    private record LocalBounds(Object key, AABB box, double radius) {
        LocalBounds(Object key, AABB box) {
            this(key, box, radius(box));
        }

        private static double radius(AABB b) {
            double x = Math.max(Math.abs(b.minX), Math.abs(b.maxX));
            double y = Math.max(Math.abs(b.minY), Math.abs(b.maxY));
            double z = Math.max(Math.abs(b.minZ), Math.abs(b.maxZ));
            return Math.sqrt(x*x + y*y + z*z);
        }
    }
    private final HashMap<Long, LocalBounds> locals = new HashMap<>();
    private ClientLevel level;
    private Grid grid;
    private Grid initialGrid;
    private int sampledSections;
    private static final int SECTION_COUNT = (VOL_XZ >> 4) * (VOL_Y >> 4) * (VOL_XZ >> 4);
    private int texture, probeOffset;
    private long revision, lastProbe, contentRevision;
    private ByteBuffer samples, subSamples;
    private final int[] uploadPbos = new int[2];
    private int uploadPboIdx;
    private final byte[] rowScratch = new byte[32];
    private final Set<Long> dirtySectionScratch = new HashSet<>();
    private final ArrayDeque<Long> pendingSections = new ArrayDeque<>();
    private final Set<Long> pendingSectionSet = new HashSet<>();
    private final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
    private Vec lastFocus;
    private long lastFocusNs;
    private long lastUpdatedFrameId = Long.MIN_VALUE;
    private double smoothVelX, smoothVelY, smoothVelZ;

    void clearGroupBounds() {
        locals.clear();
    }

    void retainGroupBounds(Set<Long> ids) {
        locals.keySet().retainAll(ids);
    }

    private AABB sceneBounds(Snapshot scene) {
        retainGroupBounds(scene.sections().keySet());
        AABB union = null;
        for (var entry : scene.sections().entrySet()) {
            Long id = entry.getKey();
            AABB b = groupBounds(scene, id, entry.getValue(), scene.world().get(id), scene.deformed().containsKey(id));
            if (b != null) union = union == null ? b : union.minmax(b);
        }
        return union;
    }

    AABB groupBounds(Snapshot scene, Long id, Section section, Pose pose, boolean deformed) {
        if (section == null || pose == null) return null;
        var local = localBounds(scene, id, section, deformed);
        return local == null ? null : GeometryBounds.transformBox(local.box, pose);
    }

    /** Same group-local coordinates as the rigid shadow vertex buffer. */
    AABB rigidBounds(Snapshot scene, Long id, Section section) {
        var local = localBounds(scene, id, section, false);
        return local == null ? null : local.box;
    }

    boolean inWindow(Snapshot scene, Long id, Section section, Pose pose, boolean deformed, AABB window) {
        LocalBounds local = localBounds(scene, id, section, deformed);
        if (local == null) return true;
        // Avoid building a matrix and an AABB for all parts of a moving train.
        // Only boundary cases need an exact check. Both tests include tangency.
        Vec t = pose.translation();
        double r = local.radius * pose.maxAbsScale() + 1e-6;
        if (t.x()+r < window.minX || t.x()-r > window.maxX
                || t.y()+r < window.minY || t.y()-r > window.maxY
                || t.z()+r < window.minZ || t.z()-r > window.maxZ) return false;
        if (t.x()-r >= window.minX && t.x()+r <= window.maxX
                && t.y()-r >= window.minY && t.y()+r <= window.maxY
                && t.z()-r >= window.minZ && t.z()+r <= window.maxZ) return true;
        AABB b = GeometryBounds.transformBox(local.box, pose);
        return b.maxX >= window.minX && b.minX <= window.maxX
                && b.maxY >= window.minY && b.minY <= window.maxY
                && b.maxZ >= window.minZ && b.minZ <= window.maxZ;
    }

    private LocalBounds localBounds(Snapshot scene, Long id, Section section, boolean deformed) {
        // A moving caster already remembers its last pose in WorldCasters.
        // Cache only the immutable local extent, never the per-frame scene.
        var instances = section.sharedInstances();
        var triangles = !deformed && !instances.isEmpty() ? null : scene.triangles(id);
        Object key = triangles == null ? section : triangles;
        LocalBounds cached = locals.get(id);
        if (cached != null && cached.key == key) return cached;
        var bounds = new GeometryBounds();
        if (triangles == null) {
            for (var inst : instances) {
                var cb = inst.mesh().bounds().orElse(null);
                if (cb != null) bounds.include(cb, inst.localPose());
            }
        } else {
            for (var tri : triangles) {
                bounds.include(tri.a());
                bounds.include(tri.b());
                bounds.include(tri.c());
            }
        }
        AABB b = bounds.box();
        if (b == null) return null;
        var local = new LocalBounds(key, b);
        locals.put(id, local);
        return local;
    }

    Grid grid() { return grid; }
    long contentRevision() { return contentRevision; }

    private static void trackBounds(Grid grid) {
        ClientRenderState.setTrackedVolumeBounds(grid.x, grid.y, grid.z,
                grid.x + grid.width - 1, grid.y + grid.height - 1, grid.z + grid.depth - 1);
    }

    /** Use idle frames on world entry to populate the first volume. No partial
     * grid is ever bound. If geometry arrives sooner, update completes it inline. */
    void prepareInitial(ClientLevel world, Vec focus) {
        if (grid != null || level != null && level != world) return;
        if (initialGrid == null || !initialGrid.centeredOn(focus)) {
            int cx = (int) Math.floor(focus.x()) >> 4, cz = (int) Math.floor(focus.z()) >> 4;
            if (world.getChunkSource().getChunkNow(cx, cz) == null) return;
            initialGrid = Grid.around(focus, 0, 0, 0);
            sampledSections = 0;
            level = world;
            ensureTextureStorage(initialGrid);
            trackBounds(initialGrid);
        }
        if (sampledSections < SECTION_COUNT) {
            fillSections(world, initialGrid, Math.min(SECTION_COUNT, sampledSections + 12));
        } else if (revision != ClientRenderState.sectionRevision) {
            refreshInitialSections(world, initialGrid);
        }
    }

    private void refreshInitialSections(ClientLevel world, Grid next) {
        long current = ClientRenderState.sectionRevision;
        dirtySectionScratch.clear();
        ClientRenderState.drainDirtyVolumeSections(dirtySectionScratch);
        for (long key : dirtySectionScratch) {
            updateOneSection(world, next, ClientRenderState.unpackSectionX(key),
                    ClientRenderState.unpackSectionY(key), ClientRenderState.unpackSectionZ(key), false, false);
        }
        revision = current;
    }

    int update(ClientLevel world, Snapshot scene) {
        return update(world, scene, null);
    }

    int update(ClientLevel world, Snapshot scene, Vec focus) {
        if (world == null) return 0;
        long curFrame = ClientRenderState.engine().route().frameId();
        if (level == world && texture != 0 && grid != null && curFrame == lastUpdatedFrameId) {
            return texture;
        }
        lastUpdatedFrameId = curFrame;
        if (focus == null) {
            AABB bounds = sceneBounds(scene);
            if (bounds == null) return 0;
            focus = new Vec((bounds.minX + bounds.maxX) * 0.5,
                    (bounds.minY + bounds.maxY) * 0.5, (bounds.minZ + bounds.maxZ) * 0.5);
        }

        long nowNs = System.nanoTime();
        double leadX = 0.0, leadY = 0.0, leadZ = 0.0;
        double camSpeedBps = 0.0;
        if (lastFocus != null && level == world) {
            double dt = Math.max(0.001, (nowNs - lastFocusNs) * 1e-9);
            if (dt < 0.5) {
                double dx = focus.x() - lastFocus.x();
                double dy = focus.y() - lastFocus.y();
                double dz = focus.z() - lastFocus.z();
                double instDistSq = dx * dx + dy * dy + dz * dz;
                if (instDistSq < 128.0 * 128.0) {
                    double vx = dx / dt, vy = dy / dt, vz = dz / dt;
                    double alpha = Math.min(1.0, dt * 8.0);
                    smoothVelX += (vx - smoothVelX) * alpha;
                    smoothVelY += (vy - smoothVelY) * alpha;
                    smoothVelZ += (vz - smoothVelZ) * alpha;
                } else {
                    smoothVelX = smoothVelY = smoothVelZ = 0.0;
                }
            } else {
                smoothVelX = smoothVelY = smoothVelZ = 0.0;
            }
            camSpeedBps = Math.sqrt(smoothVelX * smoothVelX + smoothVelY * smoothVelY + smoothVelZ * smoothVelZ);
            if (camSpeedBps > 8.0) {
                // Look ahead ~0.55s along direction of travel (clamped to ±44m XZ / ±10m Y) so 300+ km/h trains never outrun lighting!
                double scale = Math.min(44.0, camSpeedBps * 0.55) / camSpeedBps;
                leadX = smoothVelX * scale;
                leadY = Math.clamp(smoothVelY * scale, -10.0, 10.0);
                leadZ = smoothVelZ * scale;
            }
        } else {
            smoothVelX = smoothVelY = smoothVelZ = 0.0;
        }
        lastFocus = focus;
        lastFocusNs = nowNs;

        long tick = world.getGameTime();
        boolean levelChanged = world != level || texture == 0 || samples == null || grid == null;
        if (levelChanged) {
            Grid next = Grid.around(focus, leadX, leadY, leadZ);
            boolean reuse = world == level && next.equals(initialGrid);
            if (!reuse) sampledSections = 0;
            ensureTextureStorage(next);
            grid = next;
            level = world;
            pendingSections.clear();
            pendingSectionSet.clear();
            trackBounds(next);
            // Do not acknowledge publications arriving while the grid is sampled.
            revision = ClientRenderState.sectionRevision;
            fillSections(world, next, SECTION_COUNT);
            if (reuse) refreshInitialSections(world, next);
            initialGrid = null;
            uploadFull(texture, next, samples);
            contentRevision++;
            lastProbe = tick;
            updateDebug(world, next, focus);
            return texture;
        }

        // 1. Shift volume cleanly when velocity-biased focus moves > 14m (copies overlap in RAM + samples ONLY newly entered edge sections!)
        if (grid.needsShift(focus, leadX, leadY, leadZ)) {
            Grid prev = grid;
            Grid next = Grid.around(focus, leadX, leadY, leadZ);
            if (!next.equals(prev)) {
                trackBounds(next);
                pendingSections.removeIf(key -> {
                    if (inside(key, next)) return false;
                    pendingSectionSet.remove(key);
                    return true;
                });
                shiftVolume(world, prev, next);
                grid = next;
                // Keep the last drained revision. Overlap may still have dirty
                // sections and new publications can race the edge sampling.
                uploadFull(texture, next, samples);
                contentRevision++;
                lastProbe = tick;
                updateDebug(world, next, focus);
                return texture;
            }
        }

        // 2. Drain tracked dirty sections into incremental queue (NEVER falls back to full rebuild!)
        long published = ClientRenderState.sectionRevision;
        if (revision != published) {
            dirtySectionScratch.clear();
            ClientRenderState.drainDirtyVolumeSections(dirtySectionScratch);
            for (long key : dirtySectionScratch) {
                enqueueIfInside(key, grid);
            }
            revision = published;
        }

        // 3. Lightweight rotating probe: catches any lighting change even without block dirty hooks (faster cadence at high speed)
        long probeCadence = camSpeedBps > 12.0 ? 4L : 8L;
        if (Math.abs(tick - lastProbe) >= probeCadence) {
            lastProbe = tick;
            int total = grid.width * grid.height * grid.depth;
            for (int i = probeOffset; i < total; i += PROBE_STRIDE) {
                int lx = i % grid.width;
                int ly = (i / grid.width) % grid.height;
                int lz = i / (grid.width * grid.height);
                int packed = samplePackedFallback(world, grid.x + lx, grid.y + ly, grid.z + lz, scratchPos);
                if (samples.get(2 * i) != (byte) (packed & 0xFF)
                        || samples.get(2 * i + 1) != (byte) ((packed >>> 8) & 0xFF)) {
                    enqueueIfInside(ClientRenderState.packSectionKey(
                            (grid.x + lx) >> 4, (grid.y + ly) >> 4, (grid.z + lz) >> 4), grid);
                }
            }
            probeOffset = (probeOffset + 1) % PROBE_STRIDE;
        }

        // Small changes share one pixel-unpack setup. A full upload costs 432 sections
        // of bandwidth, so reserve it for larger bursts.
        if (!pendingSections.isEmpty()) {
            int maxPerFrame = (camSpeedBps > 12.0 || pendingSections.size() > MAX_SECTIONS_PER_FRAME)
                    ? MAX_SECTIONS_FAST_MOVE : MAX_SECTIONS_PER_FRAME;
            int batchSize = Math.min(pendingSections.size(), maxPerFrame);
            boolean coalesceFull = batchSize >= 32;
            int processed = 0;
            boolean any = false;
            if (coalesceFull) {
                while (!pendingSections.isEmpty() && processed < maxPerFrame) {
                    long key = pendingSections.pollFirst();
                    pendingSectionSet.remove(key);
                    int sx = ClientRenderState.unpackSectionX(key);
                    int sy = ClientRenderState.unpackSectionY(key);
                    int sz = ClientRenderState.unpackSectionZ(key);
                    if (updateOneSection(world, grid, sx, sy, sz, false, false)) {
                        any = true;
                    }
                    processed++;
                }
                if (any) {
                    samples.position(0).limit(2 * grid.width * grid.height * grid.depth);
                    uploadFull(texture, grid, samples);
                    contentRevision++;
                }
            } else {
                int prevTex3d = GL.getCapabilities().OpenGL45 ? 0 : glGetInteger(GL_TEXTURE_BINDING_3D);
                try {
                    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
                    applyTightUnpackState();
                    if (!GL.getCapabilities().OpenGL45) glBindTexture(GL_TEXTURE_3D, texture);
                    while (!pendingSections.isEmpty() && processed < maxPerFrame) {
                        long key = pendingSections.pollFirst();
                        pendingSectionSet.remove(key);
                        int sx = ClientRenderState.unpackSectionX(key);
                        int sy = ClientRenderState.unpackSectionY(key);
                        int sz = ClientRenderState.unpackSectionZ(key);
                        if (updateOneSection(world, grid, sx, sy, sz, true, true)) {
                            any = true;
                        }
                        processed++;
                    }
                } finally {
                    if (!GL.getCapabilities().OpenGL45) glBindTexture(GL_TEXTURE_3D, prevTex3d);
                    restoreDefaultUnpackState();
                }
                if (any) contentRevision++;
            }
        }

        return texture;
    }

    private static boolean inside(long key, Grid g) {
        int sx = ClientRenderState.unpackSectionX(key) << 4;
        int sy = ClientRenderState.unpackSectionY(key) << 4;
        int sz = ClientRenderState.unpackSectionZ(key) << 4;
        return sx >= g.x && sx < g.x + g.width
                && sy >= g.y && sy < g.y + g.height
                && sz >= g.z && sz < g.z + g.depth;
    }

    private void enqueueIfInside(long key, Grid g) {
        if (inside(key, g) && pendingSectionSet.add(key)) {
            pendingSections.addLast(key);
        }
    }

    private void ensureTextureStorage(Grid next) {
        int bytes = 2 * next.width * next.height * next.depth;
        if (texture == 0) {
            if (GL.getCapabilities().OpenGL45) {
                texture = glCreateTextures(GL_TEXTURE_3D);
                glTextureStorage3D(texture, 1, GL_RG8, next.width, next.height, next.depth);
                glTextureParameteri(texture, GL_TEXTURE_BASE_LEVEL, 0);
                glTextureParameteri(texture, GL_TEXTURE_MAX_LEVEL, 0);
                glTextureParameteri(texture, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTextureParameteri(texture, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                for (int axis : new int[]{GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T, GL_TEXTURE_WRAP_R})
                    glTextureParameteri(texture, axis, GL_CLAMP_TO_EDGE);
            } else {
                texture = glGenTextures();
                int prev = glGetInteger(GL_TEXTURE_BINDING_3D);
                glBindTexture(GL_TEXTURE_3D, texture);
                glTexStorage3D(GL_TEXTURE_3D, 1, GL_RG8, next.width, next.height, next.depth);
                glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_BASE_LEVEL, 0);
                glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MAX_LEVEL, 0);
                glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                for (int axis : new int[]{GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T, GL_TEXTURE_WRAP_R})
                    glTexParameteri(GL_TEXTURE_3D, axis, GL_CLAMP_TO_EDGE);
                glBindTexture(GL_TEXTURE_3D, prev);
            }
        }
        if (samples == null || samples.capacity() < bytes) samples = BufferUtils.createByteBuffer(bytes);
    }

    /** Shifts overlapping already-sampled sections in RAM and samples ONLY the newly exposed chunk sections. */
    private void shiftVolume(ClientLevel world, Grid prev, Grid next) {
        int w = next.width, h = next.height, d = next.depth;
        int dx = next.x - prev.x;
        int dy = next.y - prev.y;
        int dz = next.z - prev.z;

        samples.position(0).limit(2 * w * h * d);
        LightVolumeOverlap.copyOverlap(samples, samples, w, h, d, dx, dy, dz);

        // Grid origins and extents are section-aligned. Only sample newly exposed sections.
        for (int z = 0; z < d; z += 16) {
            for (int y = 0; y < h; y += 16) {
                for (int x = 0; x < w; x += 16) {
                    if (x + dx >= 0 && x + dx < w && y + dy >= 0 && y + dy < h
                            && z + dz >= 0 && z + dz < d) continue;
                    updateOneSection(world, next, (next.x + x) >> 4, (next.y + y) >> 4,
                            (next.z + z) >> 4, false, false);
                }
            }
        }
    }

    private void fillSections(ClientLevel world, Grid g, int limit) {
        int sx = g.width >> 4, sy = g.height >> 4;
        for (; sampledSections < limit; sampledSections++) {
            int ix = sampledSections % sx;
            int iy = sampledSections / sx % sy;
            int iz = sampledSections / (sx * sy);
            updateOneSection(world, g, (g.x >> 4) + ix, (g.y >> 4) + iy, (g.z >> 4) + iz, false, false);
        }
    }

    /** Copy packed light nibbles without expanding constant DataLayers in the world. */
    private boolean updateOneSection(ClientLevel world, Grid g, int sx, int sy, int sz,
                                     boolean uploadGpu, boolean unpackPrepared) {
        int x0 = sx << 4, y0 = sy << 4, z0 = sz << 4;
        int ox = x0 - g.x, oy = y0 - g.y, oz = z0 - g.z;
        if (ox < 0 || ox + 16 > g.width || oy < 0 || oy + 16 > g.height || oz < 0 || oz + 16 > g.depth) {
            return false;
        }
        var lightEngine = world.getLightEngine();
        SectionPos secPos = SectionPos.of(sx, sy, sz);
        DataLayer blockLayer = lightEngine.getLayerListener(LightLayer.BLOCK).getDataLayerData(secPos);
        var sky = lightEngine.getLayerListener(LightLayer.SKY);
        DataLayer skyLayer = sky.getDataLayerData(secPos);
        boolean hasSky = world.dimensionType().hasSkyLight();
        // When the sky layer is absent Minecraft uses the light propagated from the
        // next layer above. The value is constant along each missing vertical column.
        boolean fromAbove = skyLayer == null && hasSky && world.getChunkSource().getChunkNow(sx, sz) != null;
        int block = blockLayer == null ? 0 : blockLayer.get(0, 0, 0);
        int skyLight = skyLayer != null ? skyLayer.get(0, 0, 0) : (hasSky ? 15 : 0);

        if (uploadGpu) {
            int subBytes = 2 * 16 * 16 * 16;
            if (subSamples == null || subSamples.capacity() < subBytes) {
                subSamples = BufferUtils.createByteBuffer(subBytes);
            }
            subSamples.clear();
        }

        byte[] blockData = blockLayer != null && !blockLayer.isDefinitelyHomogenous() ? blockLayer.getData() : null;
        byte[] skyData = skyLayer != null && !skyLayer.isDefinitelyHomogenous() ? skyLayer.getData() : null;
        byte[] row = rowScratch;
        boolean uniformRow = blockData == null && skyData == null;
        if (uniformRow) {
            for (int x = 0; x < 32; x += 2) {
                row[x] = (byte) (17 * block);
                row[x + 1] = (byte) (17 * skyLight);
            }
        }
        for (int lz = 0; lz < 16; lz++) {
            if (fromAbove) {
                for (int lx = 0; lx < 16; lx++) {
                    row[2 * lx + 1] = (byte) (17 * sky.getLightValue(scratchPos.set(x0 + lx, y0, z0 + lz)));
                }
            }
            for (int ly = 0; ly < 16; ly++) {
                int rowBase = 2 * (((oz + lz) * g.height + (oy + ly)) * g.width + ox);
                if (!uniformRow) {
                    int start = (ly << 7) | (lz << 3);
                    for (int i = 0; i < 8; i++) {
                        int b = blockData == null ? block * 17 : blockData[start + i];
                        int j = 4 * i;
                        row[j] = (byte) (17 * (b & 15));
                        row[j + 2] = (byte) (17 * ((b >>> 4) & 15));
                        if (!fromAbove) {
                            int s = skyData == null ? skyLight * 17 : skyData[start + i];
                            row[j + 1] = (byte) (17 * (s & 15));
                            row[j + 3] = (byte) (17 * ((s >>> 4) & 15));
                        }
                    }
                }
                samples.put(rowBase, row, 0, 32);
                if (uploadGpu) subSamples.put(row);
            }
        }
        if (uploadGpu) {
            subSamples.flip();
            if (unpackPrepared) {
                uploadSubPrepared(texture, ox, oy, oz, 16, 16, 16, subSamples);
            } else {
                uploadSub(texture, ox, oy, oz, 16, 16, 16, subSamples);
            }
        }
        return true;
    }

    private void updateDebug(ClientLevel world, Grid next, Vec focus) {
        int fx = focus != null ? (int) Math.floor(focus.x()) : next.x + next.width / 2;
        int fy = focus != null ? (int) Math.floor(focus.y()) : next.y + next.height / 2;
        int fz = focus != null ? (int) Math.floor(focus.z()) : next.z + next.depth / 2;
        int fp = samplePackedFallback(world, fx, fy, fz, scratchPos);
        ClientRenderState.volumeDebug = String.format("tex=%d [%d..%d,%d..%d,%d..%d] %dx%dx%d focus(%d,%d,%d)=b%d/s%d",
                texture, next.x, next.x + next.width, next.y, next.y + next.height, next.z, next.z + next.depth,
                next.width, next.height, next.depth, fx, fy, fz, (fp & 0xFF) / 17, ((fp >>> 8) & 0xFF) / 17);
    }

    private static int samplePackedFallback(ClientLevel world, int x, int y, int z, BlockPos.MutableBlockPos cell) {
        cell.set(x, y, z);
        int b = world.getBrightness(LightLayer.BLOCK, cell);
        int s = world.getBrightness(LightLayer.SKY, cell);
        return (17 * b) | ((17 * s) << 8);
    }

    /** Continuous 8-corner trilinear light field matching StaticShellLighting & Flywheel LightShaders.SMOOTH. */
    int vertexLight(ClientLevel world, Vec p, Vec n) {
        if (world == null) return 0;
        double ox = n != null ? n.x() * 0.45 : 0.0;
        double oy = n != null ? n.y() * 0.45 : 0.0;
        double oz = n != null ? n.z() * 0.45 : 0.0;
        double x = p.x() + ox - 0.5, y = p.y() + oy - 0.5, z = p.z() + oz - 0.5;
        int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
        double fx = x - bx, fy = y - by, fz = z - bz;
        double block = 0.0, sky = 0.0;
        for (int dx = 0; dx < 2; dx++) {
            double wx = dx == 0 ? (1.0 - fx) : fx;
            int gx = bx + dx;
            for (int dy = 0; dy < 2; dy++) {
                double wxy = wx * (dy == 0 ? (1.0 - fy) : fy);
                int gy = by + dy;
                for (int dz = 0; dz < 2; dz++) {
                    double w = wxy * (dz == 0 ? (1.0 - fz) : fz);
                    int gz = bz + dz;
                    int bVal, sVal;
                    if (grid != null && level == world
                            && gx >= grid.x && gx < grid.x + grid.width
                            && gy >= grid.y && gy < grid.y + grid.height
                            && gz >= grid.z && gz < grid.z + grid.depth) {
                        int i = 2 * (((gz - grid.z) * grid.height + (gy - grid.y)) * grid.width + (gx - grid.x));
                        bVal = Byte.toUnsignedInt(samples.get(i)) / 17;
                        sVal = Byte.toUnsignedInt(samples.get(i + 1)) / 17;
                    } else {
                        int packed = samplePackedFallback(world, gx, gy, gz, scratchPos);
                        bVal = (packed & 0xFF) / 17;
                        sVal = ((packed >>> 8) & 0xFF) / 17;
                    }
                    block += bVal * w;
                    sky += sVal * w;
                }
            }
        }
        return LightTexture.pack((int) Math.round(block), (int) Math.round(sky));
    }

    private static void applyTightUnpackState() {
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glPixelStorei(GL_UNPACK_IMAGE_HEIGHT, 0);
        glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
        glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
        glPixelStorei(GL_UNPACK_SKIP_IMAGES, 0);
    }

    private static void restoreDefaultUnpackState() {
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    }

    private static void uploadSubPrepared(int texture, int xOff, int yOff, int zOff,
                                          int width, int height, int depth, ByteBuffer data) {
        if (GL.getCapabilities().OpenGL45) {
            glTextureSubImage3D(texture, 0, xOff, yOff, zOff, width, height, depth, GL_RG, GL_UNSIGNED_BYTE, data);
        } else {
            glTexSubImage3D(GL_TEXTURE_3D, 0, xOff, yOff, zOff, width, height, depth, GL_RG, GL_UNSIGNED_BYTE, data);
        }
    }

    private void uploadFull(int texture, Grid grid, ByteBuffer data) {
        if (!GL.getCapabilities().OpenGL45) {
            upload(texture, grid, data);
            return;
        }
        int bytes = 2 * grid.width * grid.height * grid.depth;
        int slot = uploadPboIdx;
        uploadPboIdx = slot ^ 1;
        int pbo = uploadPbos[slot];
        if (pbo == 0) {
            pbo = glCreateBuffers();
            uploadPbos[slot] = pbo;
        }
        data.position(0).limit(bytes);
        glNamedBufferData(pbo, bytes, GL_STREAM_DRAW);
        glNamedBufferSubData(pbo, 0L, data);
        try {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, pbo);
            applyTightUnpackState();
            glTextureSubImage3D(texture, 0, 0, 0, 0, grid.width, grid.height, grid.depth, GL_RG, GL_UNSIGNED_BYTE, 0L);
        } finally {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            restoreDefaultUnpackState();
        }
    }

    static void upload(int texture, Grid grid, ByteBuffer data) {
        uploadSub(texture, 0, 0, 0, grid.width, grid.height, grid.depth, data);
    }

    static void uploadSub(int texture, int xOff, int yOff, int zOff, int width, int height, int depth, ByteBuffer data) {
        int prevTex3d = GL.getCapabilities().OpenGL45 ? 0 : glGetInteger(GL_TEXTURE_BINDING_3D);
        try {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            applyTightUnpackState();
            if (!GL.getCapabilities().OpenGL45) glBindTexture(GL_TEXTURE_3D, texture);
            uploadSubPrepared(texture, xOff, yOff, zOff, width, height, depth, data);
        } finally {
            if (!GL.getCapabilities().OpenGL45) glBindTexture(GL_TEXTURE_3D, prevTex3d);
            restoreDefaultUnpackState();
        }
    }

    void dispose() {
        if (texture != 0) glDeleteTextures(texture);
        texture = 0;
        for (int i = 0; i < uploadPbos.length; i++) {
            if (uploadPbos[i] != 0) {
                glDeleteBuffers(uploadPbos[i]);
                uploadPbos[i] = 0;
            }
        }
        uploadPboIdx = 0;
        grid = initialGrid = null;
        sampledSections = 0;
        ClientRenderState.clearTrackedBounds();
        dirtySectionScratch.clear();
        samples = null;
        subSamples = null;
        pendingSections.clear();
        pendingSectionSet.clear();
        level = null;
        clearGroupBounds();
        lastUpdatedFrameId = Long.MIN_VALUE;
        lastFocus = null;
        smoothVelX = smoothVelY = smoothVelZ = 0.0;
        contentRevision++;
    }
}
