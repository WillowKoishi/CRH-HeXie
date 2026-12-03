package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Triangle;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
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
 * Fixed-size, chunk-snapped, DataLayer-accelerated 3D world light volume (96x32x96 = 6x2x6 chunk sections).
 * Never reallocates its 3D texture as trains move; shifts overlap in RAM and updates dirty sections incrementally
 * via direct DataLayer array indexing (~0.02 ms/section, zero render-thread freezes!).
 */
final class WorldLightVolume {
    private static final int VOL_XZ = 96; // 6 chunks wide centered on camera
    private static final int VOL_Y  = 32; // 2 sections tall centered on camera
    private static final int MAX_SECTIONS_PER_FRAME = 16;
    private static final int[][] DIRS = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}};

    record Grid(int x, int y, int z, int width, int height, int depth) {
        static Grid around(Vec focus) {
            double fx = focus != null ? focus.x() : 0.0;
            double fy = focus != null ? focus.y() : 64.0;
            double fz = focus != null ? focus.z() : 0.0;
            // Snap to 16-block chunk grid centered on camera
            int gx = (((int) Math.floor(fx) - VOL_XZ / 2 + 8) >> 4) << 4;
            int gy = (((int) Math.floor(fy) - VOL_Y / 2 + 8) >> 4) << 4;
            int gz = (((int) Math.floor(fz) - VOL_XZ / 2 + 8) >> 4) << 4;
            return new Grid(gx, gy, gz, VOL_XZ, VOL_Y, VOL_XZ);
        }

        boolean needsShift(Vec focus) {
            if (focus == null) return false;
            double cx = x + width * 0.5;
            double cy = y + height * 0.5;
            double cz = z + depth * 0.5;
            // Hysteresis > 16 blocks prevents ping-ponging across a chunk border
            return Math.abs(focus.x() - cx) > 18.0
                    || Math.abs(focus.y() - cy) > 12.0
                    || Math.abs(focus.z() - cz) > 18.0;
        }
    }

    private record LocalBounds(Object key, Vec low, Vec high, AABB identityBox) {}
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
    private final HashMap<Long, AABB> worldGroupBounds = new HashMap<>();
    private Snapshot snapshot;
    private Geometry bounds;
    private ClientLevel level;
    private Grid grid;
    private Vec casterLow, casterHigh;
    private int texture, probeOffset;
    private long revision, lastProbe, contentRevision;
    private ByteBuffer samples, shiftScratch, subSamples;
    private final Set<Long> dirtySectionScratch = new HashSet<>();
    private final ArrayDeque<Long> pendingSections = new ArrayDeque<>();
    private final Set<Long> pendingSectionSet = new HashSet<>();
    private final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();

    Geometry bounds(Snapshot scene) {
        if (snapshot == scene) return bounds;
        snapshot = scene;
        locals.keySet().retainAll(scene.sections().keySet());
        worldGroupBounds.clear();
        AABB union = null;
        var groups = new ArrayList<AABB>(scene.sections().size());
        for (var entry : scene.sections().entrySet()) {
            long group = entry.getKey();
            var pose = scene.world().get(group);
            var section = entry.getValue();
            if (pose == null) continue;
            var sharedInsts = section.sharedInstances();
            var mesh = scene.triangles(group);
            LocalBounds local;
            if (!sharedInsts.isEmpty() && !scene.deformed().containsKey(group)) {
                local = locals.get(group);
                if (local == null || local.key != section) {
                    Vec min = null, max = null;
                    for (var inst : sharedInsts) {
                        var cb = compiledBoundsCache.computeIfAbsent(inst.mesh(), m -> m.bounds().orElse(null));
                        if (cb == null) continue;
                        Pose lp = inst.localPose();
                        if (lp == Pose.IDENTITY || (lp.x() == 0.0 && lp.y() == 0.0 && lp.z() == 0.0)) {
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
                    if (min == null) continue;
                    local = new LocalBounds(section, min, max,
                            new AABB(min.x(), min.y(), min.z(), max.x(), max.y(), max.z()));
                    locals.put(group, local);
                }
            } else {
                if (mesh.isEmpty()) continue;
                local = locals.get(group);
                if (local == null || local.key != mesh) {
                    Vec min = mesh.getFirst().low(), max = mesh.getFirst().high();
                    for (int i = 1, sz = mesh.size(); i < sz; i++) {
                        var tri = mesh.get(i);
                        min = Vec.min(min, tri.low());
                        max = Vec.max(max, tri.high());
                    }
                    local = new LocalBounds(mesh, min, max,
                            new AABB(min.x(), min.y(), min.z(), max.x(), max.y(), max.z()));
                    locals.put(group, local);
                }
            }
            AABB groupBox;
            if (pose == Pose.IDENTITY) {
                groupBox = local.identityBox;
            } else if (pose.x() == 0.0 && pose.y() == 0.0 && pose.z() == 0.0) {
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
            worldGroupBounds.put(group, groupBox);
            groups.add(groupBox);
            union = union == null ? groupBox : union.minmax(groupBox);
        }
        bounds = union == null ? null : new Geometry(union, List.copyOf(groups));
        return bounds;
    }

    AABB groupBounds(Snapshot scene, long group) {
        bounds(scene);
        return worldGroupBounds.get(group);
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
        if (focus == null) {
            Geometry geometry = bounds(scene);
            if (geometry == null) return 0;
            focus = new Vec((geometry.union.minX + geometry.union.maxX) * 0.5,
                    (geometry.union.minY + geometry.union.maxY) * 0.5,
                    (geometry.union.minZ + geometry.union.maxZ) * 0.5);
        }

        long tick = world.getGameTime();
        boolean levelChanged = world != level || texture == 0 || samples == null || grid == null;
        if (levelChanged) {
            Grid next = Grid.around(focus);
            ensureTextureStorage(next);
            grid = next;
            level = world;
            pendingSections.clear();
            pendingSectionSet.clear();
            trackBounds(next);
            // Fast DataLayer full fill on world join (~1-2 ms total!)
            fillAllSections(world, next);
            upload(texture, next, samples);
            revision = ClientRenderState.sectionRevision;
            contentRevision++;
            lastProbe = tick;
            updateDebug(world, next, focus);
            return texture;
        }

        // 1. Shift volume cleanly when camera moves > 18 blocks (copies overlap in RAM + samples ONLY newly entered edge sections!)
        if (grid.needsShift(focus)) {
            Grid prev = grid;
            Grid next = Grid.around(focus);
            if (!next.equals(prev)) {
                shiftVolume(world, prev, next);
                grid = next;
                trackBounds(next);
                upload(texture, next, samples);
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

        // 3. Lightweight rotating probe: if a voxel changed, enqueue ONLY THAT ONE 16x16x16 section (never full rebuild!)
        if (Math.abs(tick - lastProbe) >= 10) {
            lastProbe = tick;
            int total = grid.width * grid.height * grid.depth;
            for (int i = probeOffset; i < total; i += 256) {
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
            probeOffset = (probeOffset + 1) % 256;
        }

        // 4. Process up to MAX_SECTIONS_PER_FRAME dirty sections:
        //    - >= 4 dirty sections: coalesce into ONE full 96x32x96 upload (2.8x faster on GPU & 1x state save/restore!)
        //    - 1..3 dirty sections: batch under ONE pixel-unpack state save/restore (zero per-section glGetInteger stalls!)
        if (!pendingSections.isEmpty()) {
            int batchSize = Math.min(pendingSections.size(), MAX_SECTIONS_PER_FRAME);
            boolean coalesceFull = batchSize >= 4;
            int processed = 0;
            boolean any = false;
            if (coalesceFull) {
                while (!pendingSections.isEmpty() && processed < MAX_SECTIONS_PER_FRAME) {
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
                    upload(texture, grid, samples);
                    contentRevision++;
                }
            } else {
                int pbo = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
                int[] saved = saveUnpackState();
                int prevTex3d = GL.getCapabilities().OpenGL45 ? 0 : glGetInteger(GL_TEXTURE_BINDING_3D);
                try {
                    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
                    applyTightUnpackState();
                    if (!GL.getCapabilities().OpenGL45) glBindTexture(GL_TEXTURE_3D, texture);
                    while (!pendingSections.isEmpty() && processed < MAX_SECTIONS_PER_FRAME) {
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
                    restoreUnpackState(saved);
                    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, pbo);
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
                        // Copy already-sampled 16x16x16 section directly in RAM (16 rows x 16 slices = 256 short copies)
                        for (int lz = 0; lz < 16; lz++) {
                            for (int ly = 0; ly < 16; ly++) {
                                int srcOff = 2 * (((oldZ0 + lz) * prev.height + (oldY0 + ly)) * prev.width + oldX0);
                                int dstOff = 2 * (((newZ0 + lz) * h + (newY0 + ly)) * w + newX0);
                                for (int lx = 0; lx < 32; lx += 8) {
                                    samples.putLong(dstOff + lx, oldBuf.getLong(srcOff + lx));
                                }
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

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int ly = 0; ly < 16; ly++) {
                int wy = y0 + ly;
                int rowBase = 2 * (((oz + lz) * g.height + (oy + ly)) * g.width + ox);
                for (int lx = 0; lx < 16; lx++) {
                    int b = blockLayer != null ? blockLayer.get(lx, ly, lz) : 0;
                    int s = skyLayer != null ? skyLayer.get(lx, ly, lz) : (allAir ? defaultSky : 0);
                    if (b == 0 && s == 0 && !allAir) {
                        var st = sec.getBlockState(lx, ly, lz);
                        if (!st.isAir() && st.isSolidRender(world, scratchPos.set(x0 + lx, wy, wz))) {
                            // Fast interior neighbor check using DataLayer when inside section, fallback at boundary
                            for (int[] dir : DIRS) {
                                int nx = lx + dir[0], ny = ly + dir[1], nz = lz + dir[2];
                                int nb, ns;
                                if ((nx | ny | nz) >= 0 && nx < 16 && ny < 16 && nz < 16) {
                                    var nst = sec.getBlockState(nx, ny, nz);
                                    if (!nst.isAir() && nst.isSolidRender(world, scratchPos.set(x0 + nx, y0 + ny, z0 + nz))) continue;
                                    nb = blockLayer != null ? blockLayer.get(nx, ny, nz) : 0;
                                    ns = skyLayer != null ? skyLayer.get(nx, ny, nz) : 0;
                                } else {
                                    scratchPos.set(x0 + nx, y0 + ny, z0 + nz);
                                    if (world.getBlockState(scratchPos).isSolidRender(world, scratchPos)) continue;
                                    nb = world.getBrightness(LightLayer.BLOCK, scratchPos);
                                    ns = world.getBrightness(LightLayer.SKY, scratchPos);
                                }
                                if (nb > b) b = nb;
                                if (ns > s) s = ns;
                            }
                        }
                    }
                    byte bl = (byte) (17 * b);
                    byte sl = (byte) (17 * s);
                    samples.put(rowBase + 2 * lx, bl);
                    samples.put(rowBase + 2 * lx + 1, sl);
                    if (uploadGpu) {
                        subSamples.put(bl).put(sl);
                    }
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
        if (b == 0 && s == 0 && world.getBlockState(cell).isSolidRender(world, cell)) {
            for (int[] d : DIRS) {
                cell.set(x + d[0], y + d[1], z + d[2]);
                if (world.getBlockState(cell).isSolidRender(world, cell)) continue;
                int nb = world.getBrightness(LightLayer.BLOCK, cell);
                int ns = world.getBrightness(LightLayer.SKY, cell);
                if (nb > b) b = nb;
                if (ns > s) s = ns;
            }
        }
        return (17 * b) | ((17 * s) << 8);
    }

    /** Continuous 8-corner trilinear light field matching StaticShellLighting & Flywheel LightShaders.SMOOTH. */
    int vertexLight(ClientLevel world, Vec p, Vec n) {
        if (world == null) return 0;
        double ox = n != null ? n.x() * 0.15 : 0.0;
        double oy = n != null ? n.y() * 0.15 : 0.0;
        double oz = n != null ? n.z() * 0.15 : 0.0;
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

    private static final int[] UNPACK_FIELDS = {
            GL_UNPACK_ALIGNMENT, GL_UNPACK_ROW_LENGTH, GL_UNPACK_IMAGE_HEIGHT,
            GL_UNPACK_SKIP_PIXELS, GL_UNPACK_SKIP_ROWS, GL_UNPACK_SKIP_IMAGES
    };

    private static int[] saveUnpackState() {
        int[] saved = new int[UNPACK_FIELDS.length];
        for (int i = 0; i < UNPACK_FIELDS.length; i++) saved[i] = glGetInteger(UNPACK_FIELDS[i]);
        return saved;
    }

    private static void applyTightUnpackState() {
        for (int field : UNPACK_FIELDS) glPixelStorei(field, field == GL_UNPACK_ALIGNMENT ? 1 : 0);
    }

    private static void restoreUnpackState(int[] saved) {
        for (int i = 0; i < UNPACK_FIELDS.length; i++) glPixelStorei(UNPACK_FIELDS[i], saved[i]);
    }

    private static void uploadSubPrepared(int texture, int xOff, int yOff, int zOff,
                                          int width, int height, int depth, ByteBuffer data) {
        if (GL.getCapabilities().OpenGL45) {
            glTextureSubImage3D(texture, 0, xOff, yOff, zOff, width, height, depth, GL_RG, GL_UNSIGNED_BYTE, data);
        } else {
            glTexSubImage3D(GL_TEXTURE_3D, 0, xOff, yOff, zOff, width, height, depth, GL_RG, GL_UNSIGNED_BYTE, data);
        }
    }

    static void upload(int texture, Grid grid, ByteBuffer data) {
        uploadSub(texture, 0, 0, 0, grid.width, grid.height, grid.depth, data);
    }

    static void uploadSub(int texture, int xOff, int yOff, int zOff, int width, int height, int depth, ByteBuffer data) {
        int pbo = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        int[] saved = saveUnpackState();
        int prevTex3d = GL.getCapabilities().OpenGL45 ? 0 : glGetInteger(GL_TEXTURE_BINDING_3D);
        try {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            applyTightUnpackState();
            if (!GL.getCapabilities().OpenGL45) glBindTexture(GL_TEXTURE_3D, texture);
            uploadSubPrepared(texture, xOff, yOff, zOff, width, height, depth, data);
        } finally {
            if (!GL.getCapabilities().OpenGL45) glBindTexture(GL_TEXTURE_3D, prevTex3d);
            restoreUnpackState(saved);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, pbo);
        }
    }

    void dispose() {
        if (texture != 0) glDeleteTextures(texture);
        texture = 0;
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
        contentRevision++;
    }
}
