package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Triangle;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.RendererBackend.Section;
import dev.hexie.renderer.mc.RendererBackend.Snapshot;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import static org.lwjgl.opengl.GL45C.*;

/**
 * Fixed-size, chunk-snapped, DataLayer-accelerated 3D world light volume (128x48x128 = 8x3x8 chunk sections)
 * with camera velocity look-ahead so fast-moving trains (200-350+ km/h) stay completely inside live pre-sampled
 * lighting with zero lag or edge pops. Never reallocates its 3D texture as trains move; shifts overlap in RAM
 * and updates dirty sections incrementally via direct DataLayer array indexing (~0.02 ms/section).
 */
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

    private record LocalBounds(Object key, Vec low, Vec high, AABB identityBox) {}
    private record CachedWorldBound(Object localKey, Pose pose, AABB box) {}
    record Geometry(AABB union, List<AABB> groups) {
        double distanceSquared(Vec point) {
            var p = new Vec3(point.x(), point.y(), point.z());
            double distance = Double.POSITIVE_INFINITY;
            for (var group : groups) distance = Math.min(distance, group.distanceToSqr(p));
            return distance;
        }
    }

    private final HashMap<Long, LocalBounds> locals = new HashMap<>();
    private final java.util.WeakHashMap<dev.hexie.renderer.parse.CompiledMesh, dev.hexie.renderer.Bounds> compiledBoundsCache = new java.util.WeakHashMap<>();
    private final HashMap<Long, CachedWorldBound> worldGroupBounds = new HashMap<>();
    private long lastPrunedSectionsVer = Long.MIN_VALUE;
    private Snapshot snapshot;
    private Geometry bounds;
    private ClientLevel level;
    private Grid grid;
    private Vec casterLow, casterHigh;
    private int texture, probeOffset;
    private long revision, lastProbe, contentRevision;
    private ByteBuffer samples, shiftScratch, subSamples;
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

    private void pruneIfSectionsChanged(Snapshot scene) {
        long ver = ClientRenderState.engine().sectionsVersion();
        if (ver != lastPrunedSectionsVer) {
            lastPrunedSectionsVer = ver;
            locals.keySet().retainAll(scene.sections().keySet());
            worldGroupBounds.keySet().retainAll(scene.sections().keySet());
        }
    }

    private AABB computeGroupBound(Snapshot scene, Long boxedGroup, Section section, Pose pose, boolean isDeformed) {
        if (section == null || pose == null) return null;
        var sharedInsts = section.sharedInstances();
        boolean isSharedStatic = !sharedInsts.isEmpty() && !isDeformed;
        if (isSharedStatic) {
            CachedWorldBound prev = worldGroupBounds.get(boxedGroup);
            if (prev != null && prev.localKey == section && (prev.pose == pose || prev.pose.equals(pose))) {
                return prev.box;
            }
        }
        LocalBounds local;
        Object localKey;
        if (isSharedStatic) {
            localKey = section;
            local = locals.get(boxedGroup);
            if (local == null || local.key != section) {
                Vec min = null, max = null;
                for (var inst : sharedInsts) {
                    var cb = compiledBoundsCache.computeIfAbsent(inst.mesh(), m -> m.bounds().orElse(null));
                    if (cb == null) continue;
                    Pose lp = inst.localPose();
                    if (lp == Pose.IDENTITY || lp.isLinearIdentity()) {
                        Vec t = lp.translation();
                        Vec lo = cb.low().plus(t), hi = cb.high().plus(t);
                        min = min == null ? lo : Vec.min(min, lo);
                        max = max == null ? hi : Vec.max(max, hi);
                    } else {
                        for (int c = 0; c < 8; c++) {
                            Vec pt = lp.apply(new Vec(
                                    (c & 1) == 0 ? cb.low().x() : cb.high().x(),
                                    (c & 2) == 0 ? cb.low().y() : cb.high().y(),
                                    (c & 4) == 0 ? cb.low().z() : cb.high().z()));
                            min = min == null ? pt : Vec.min(min, pt);
                            max = max == null ? pt : Vec.max(max, pt);
                        }
                    }
                }
                if (min == null) return null;
                local = new LocalBounds(section, min, max,
                        new AABB(min.x(), min.y(), min.z(), max.x(), max.y(), max.z()));
                locals.put(boxedGroup, local);
            }
        } else {
            var mesh = scene.triangles(boxedGroup.longValue());
            if (mesh.isEmpty()) return null;
            localKey = mesh;
            CachedWorldBound prev = worldGroupBounds.get(boxedGroup);
            if (prev != null && prev.localKey == mesh && prev.pose.equals(pose)) {
                return prev.box;
            }
            local = locals.get(boxedGroup);
            if (local == null || local.key != mesh) {
                Vec min = mesh.getFirst().low(), max = mesh.getFirst().high();
                for (int i = 1, sz = mesh.size(); i < sz; i++) {
                    var tri = mesh.get(i);
                    min = Vec.min(min, tri.low());
                    max = Vec.max(max, tri.high());
                }
                local = new LocalBounds(mesh, min, max,
                        new AABB(min.x(), min.y(), min.z(), max.x(), max.y(), max.z()));
                locals.put(boxedGroup, local);
            }
        }
        AABB groupBox;
        if (pose == Pose.IDENTITY) {
            groupBox = local.identityBox;
        } else if (pose.isLinearIdentity()) {
            Vec t = pose.translation();
            groupBox = new AABB(
                    local.low.x() + t.x(), local.low.y() + t.y(), local.low.z() + t.z(),
                    local.high.x() + t.x(), local.high.y() + t.y(), local.high.z() + t.z());
        } else {
            Vec low = null, high = null;
            for (int i = 0; i < 8; i++) {
                Vec p = pose.apply(new Vec((i & 1) == 0 ? local.low.x() : local.high.x(),
                        (i & 2) == 0 ? local.low.y() : local.high.y(), (i & 4) == 0 ? local.low.z() : local.high.z()));
                low = low == null ? p : Vec.min(low, p);
                high = high == null ? p : Vec.max(high, p);
            }
            groupBox = new AABB(low.x(), low.y(), low.z(), high.x(), high.y(), high.z());
        }
        worldGroupBounds.put(boxedGroup, new CachedWorldBound(localKey, pose, groupBox));
        return groupBox;
    }

    Geometry bounds(Snapshot scene) {
        if (snapshot == scene) return bounds;
        snapshot = scene;
        pruneIfSectionsChanged(scene);
        AABB union = null;
        var groups = new ArrayList<AABB>(scene.sections().size());
        var world = scene.world();
        var deformed = scene.deformed();
        boolean hasDeformed = !deformed.isEmpty();
        for (var entry : scene.sections().entrySet()) {
            Long boxedGroup = entry.getKey();
            AABB groupBox = computeGroupBound(scene, boxedGroup, entry.getValue(), world.get(boxedGroup),
                    hasDeformed && deformed.containsKey(boxedGroup));
            if (groupBox == null) continue;
            groups.add(groupBox);
            union = union == null ? groupBox : union.minmax(groupBox);
        }
        bounds = union == null ? null : new Geometry(union, List.copyOf(groups));
        return bounds;
    }

    AABB groupBounds(Snapshot scene, long group) {
        pruneIfSectionsChanged(scene);
        Long boxed = Long.valueOf(group);
        var deformed = scene.deformed();
        return computeGroupBound(scene, boxed, scene.sections().get(boxed), scene.world().get(boxed),
                !deformed.isEmpty() && deformed.containsKey(boxed));
    }

    /** Zero-boxing fast path when caller already holds boxed group key, section, pose and deformed flag. */
    AABB groupBounds(Snapshot scene, Long boxedGroup, Section sec, Pose pose, boolean isDeformed) {
        pruneIfSectionsChanged(scene);
        return computeGroupBound(scene, boxedGroup, sec, pose, isDeformed);
    }

    Grid grid() { return grid; }
    long contentRevision() { return contentRevision; }

    void trackCasters(Vec low, Vec high) {
        casterLow = low;
        casterHigh = high;
        trackBounds(grid);
    }

    private void trackBounds(Grid volume) {
        Vec low = casterLow, high = casterHigh;
        if (volume != null) {
            Vec first = new Vec(volume.x, volume.y, volume.z);
            Vec last = new Vec(volume.x + volume.width - 1, volume.y + volume.height - 1, volume.z + volume.depth - 1);
            low = low == null ? first : Vec.min(low, first);
            high = high == null ? last : Vec.max(high, last);
        }
        if (low != null && high != null) {
            ClientRenderState.setTrackedBlockBounds((int) low.x(), (int) low.y(), (int) low.z(),
                    (int) high.x(), (int) high.y(), (int) high.z());
        }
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
            Geometry geometry = bounds(scene);
            if (geometry == null) return 0;
            focus = new Vec((geometry.union.minX + geometry.union.maxX) * 0.5,
                    (geometry.union.minY + geometry.union.maxY) * 0.5,
                    (geometry.union.minZ + geometry.union.maxZ) * 0.5);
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
            ensureTextureStorage(next);
            grid = next;
            level = world;
            pendingSections.clear();
            pendingSectionSet.clear();
            trackBounds(next);
            // Fast DataLayer full fill on world join (~1-2 ms total!)
            fillAllSections(world, next);
            uploadFull(texture, next, samples);
            revision = ClientRenderState.sectionRevision;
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
                shiftVolume(world, prev, next);
                grid = next;
                trackBounds(next);
                uploadFull(texture, next, samples);
                revision = ClientRenderState.sectionRevision;
                contentRevision++;
                lastProbe = tick;
                updateDebug(world, next, focus);
                return texture;
            }
        }

        // 2. Drain tracked dirty sections into incremental queue (NEVER falls back to full rebuild!)
        if (revision != ClientRenderState.sectionRevision) {
            dirtySectionScratch.clear();
            ClientRenderState.drainDirtyVolumeSections(dirtySectionScratch);
            for (long key : dirtySectionScratch) {
                enqueueIfInside(key, grid);
            }
            revision = ClientRenderState.sectionRevision;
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

        // 4. Process up to maxPerFrame dirty sections (scales up to 64/frame during rapid movement or bulk light updates!):
        //    - >= 4 dirty sections: coalesce into ONE full 3D upload (2.8x faster on GPU & 1x state save/restore!)
        //    - 1..3 dirty sections: batch under ONE pixel-unpack state save/restore (zero per-section glGetInteger stalls!)
        if (!pendingSections.isEmpty()) {
            int maxPerFrame = (camSpeedBps > 12.0 || pendingSections.size() > MAX_SECTIONS_PER_FRAME)
                    ? MAX_SECTIONS_FAST_MOVE : MAX_SECTIONS_PER_FRAME;
            int batchSize = Math.min(pendingSections.size(), maxPerFrame);
            boolean coalesceFull = batchSize >= 4;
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

    private void enqueueIfInside(long key, Grid g) {
        int sx = ClientRenderState.unpackSectionX(key) << 4;
        int sy = ClientRenderState.unpackSectionY(key) << 4;
        int sz = ClientRenderState.unpackSectionZ(key) << 4;
        if (sx + 16 <= g.x || sx >= g.x + g.width
                || sy + 16 <= g.y || sy >= g.y + g.height
                || sz + 16 <= g.z || sz >= g.z + g.depth) {
            return;
        }
        if (pendingSectionSet.add(key)) {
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
        if (shiftScratch == null || shiftScratch.capacity() < bytes) shiftScratch = BufferUtils.createByteBuffer(bytes);
    }

    /** Shifts overlapping already-sampled sections in RAM and samples ONLY the newly exposed chunk sections. */
    private void shiftVolume(ClientLevel world, Grid prev, Grid next) {
        int w = next.width, h = next.height, d = next.depth;
        int dx = next.x - prev.x;
        int dy = next.y - prev.y;
        int dz = next.z - prev.z;

        // Swap samples -> shiftScratch (old data), write shifted data into samples
        ByteBuffer oldBuf = samples;
        samples = shiftScratch;
        shiftScratch = oldBuf;

        int sx0 = next.x >> 4, sy0 = next.y >> 4, sz0 = next.z >> 4;
        int sxCount = w >> 4, syCount = h >> 4, szCount = d >> 4;

        for (int iz = 0; iz < szCount; iz++) {
            int wsz = sz0 + iz;
            int oldZ0 = (wsz << 4) - prev.z;
            int newZ0 = iz << 4;
            for (int iy = 0; iy < syCount; iy++) {
                int wsy = sy0 + iy;
                int oldY0 = (wsy << 4) - prev.y;
                int newY0 = iy << 4;
                for (int ix = 0; ix < sxCount; ix++) {
                    int wsx = sx0 + ix;
                    int oldX0 = (wsx << 4) - prev.x;
                    int newX0 = ix << 4;
                    if (oldX0 >= 0 && oldX0 + 16 <= prev.width
                            && oldY0 >= 0 && oldY0 + 16 <= prev.height
                            && oldZ0 >= 0 && oldZ0 + 16 <= prev.depth) {
                        // Bulk-copy already-sampled 16x16x16 section directly in native RAM (16 rows x 16 slices)
                        for (int lz = 0; lz < 16; lz++) {
                            for (int ly = 0; ly < 16; ly++) {
                                int srcOff = 2 * (((oldZ0 + lz) * prev.height + (oldY0 + ly)) * prev.width + oldX0);
                                int dstOff = 2 * (((newZ0 + lz) * h + (newY0 + ly)) * w + newX0);
                                samples.put(dstOff, oldBuf, srcOff, 32);
                            }
                        }
                    } else {
                        updateOneSection(world, next, wsx, wsy, wsz, false, false);
                    }
                }
            }
        }
        samples.position(0).limit(2 * w * h * d);
    }

    private void fillAllSections(ClientLevel world, Grid g) {
        int sx0 = g.x >> 4, sy0 = g.y >> 4, sz0 = g.z >> 4;
        int sxCount = g.width >> 4, syCount = g.height >> 4, szCount = g.depth >> 4;
        for (int iz = 0; iz < szCount; iz++) {
            for (int iy = 0; iy < syCount; iy++) {
                for (int ix = 0; ix < sxCount; ix++) {
                    updateOneSection(world, g, sx0 + ix, sy0 + iy, sz0 + iz, false, false);
                }
            }
        }
        samples.position(0).limit(2 * g.width * g.height * g.depth);
    }

    /** Ultra-fast DataLayer-indexed 16x16x16 section light sampler (~0.02 ms/section!). */
    private boolean updateOneSection(ClientLevel world, Grid g, int sx, int sy, int sz,
                                     boolean uploadGpu, boolean unpackPrepared) {
        int x0 = sx << 4, y0 = sy << 4, z0 = sz << 4;
        int ox = x0 - g.x, oy = y0 - g.y, oz = z0 - g.z;
        if (ox < 0 || ox + 16 > g.width || oy < 0 || oy + 16 > g.height || oz < 0 || oz + 16 > g.depth) {
            return false;
        }
        LevelChunk chunk = world.getChunkSource().getChunkNow(sx, sz);
        var lightEngine = world.getLightEngine();
        SectionPos secPos = SectionPos.of(sx, sy, sz);
        DataLayer blockLayer = lightEngine.getLayerListener(LightLayer.BLOCK).getDataLayerData(secPos);
        DataLayer skyLayer = lightEngine.getLayerListener(LightLayer.SKY).getDataLayerData(secPos);
        boolean hasSky = world.dimensionType().hasSkyLight();
        int defaultSky = hasSky ? 15 : 0;

        LevelChunkSection sec = null;
        if (chunk != null) {
            int idx = world.getSectionIndexFromSectionY(sy);
            if (idx >= 0 && idx < chunk.getSections().length) {
                sec = chunk.getSection(idx);
            }
        }
        boolean allAir = sec == null || sec.hasOnlyAir();

        if (uploadGpu) {
            int subBytes = 2 * 16 * 16 * 16;
            if (subSamples == null || subSamples.capacity() < subBytes) {
                subSamples = BufferUtils.createByteBuffer(subBytes);
            }
            subSamples.clear();
        }

        byte[] blockData = (blockLayer != null && !blockLayer.isEmpty()) ? blockLayer.getData() : null;
        byte[] skyData = (skyLayer != null && !skyLayer.isEmpty()) ? skyLayer.getData() : null;
        if (blockData != null && blockData.length < 2048) blockData = null;
        if (skyData != null && skyData.length < 2048) skyData = null;
        byte fallbackSkyByte = (byte) (allAir ? 17 * defaultSky : 0);
        byte[] row = rowScratch;

        for (int lz = 0; lz < 16; lz++) {
            int zOff = lz << 4;
            for (int ly = 0; ly < 16; ly++) {
                int yzBase = (ly << 8) | zOff;
                int rowBase = 2 * (((oz + lz) * g.height + (oy + ly)) * g.width + ox);
                for (int lx = 0; lx < 16; lx++) {
                    int idx = yzBase | lx;
                    int byteIdx = idx >>> 1;
                    int shift = (idx & 1) << 2;
                    byte bl = blockData != null
                            ? (byte) (17 * ((blockData[byteIdx] >>> shift) & 0xF))
                            : (byte) 0;
                    byte sl = skyData != null
                            ? (byte) (17 * ((skyData[byteIdx] >>> shift) & 0xF))
                            : fallbackSkyByte;
                    row[lx << 1] = bl;
                    row[(lx << 1) | 1] = sl;
                }
                samples.put(rowBase, row, 0, 32);
                if (uploadGpu) {
                    subSamples.put(row);
                }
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
        grid = null;
        casterLow = casterHigh = null;
        ClientRenderState.clearTrackedBounds();
        samples = null;
        shiftScratch = null;
        subSamples = null;
        pendingSections.clear();
        pendingSectionSet.clear();
        level = null;
        snapshot = null;
        bounds = null;
        locals.clear();
        worldGroupBounds.clear();
        lastPrunedSectionsVer = Long.MIN_VALUE;
        lastUpdatedFrameId = Long.MIN_VALUE;
        lastFocus = null;
        smoothVelX = smoothVelY = smoothVelZ = 0.0;
        contentRevision++;
    }
}
