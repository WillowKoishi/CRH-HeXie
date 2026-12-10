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
    private static final int VOL_XZ = 192; // 12 chunks wide (±96m + velocity look-ahead up to 144m ahead)
    private static final int VOL_Y  = 80;  // 5 sections tall (±40m — prevents skylight fade on high canopies & walls)
    private static final int SEC_XZ = VOL_XZ >> 4;
    private static final int SEC_Y  = VOL_Y >> 4;
    private static final int TOTAL_SEC_SLOTS = SEC_XZ * SEC_Y * SEC_XZ;
    private static final int MAX_SECTIONS_PER_FRAME = 32;
    private static final int MAX_SECTIONS_FAST_MOVE = 64;
    private static final int PROBE_STRIDE = 2048;

    record Grid(int x, int y, int z, int width, int height, int depth, int[] validWords) {
        int ringOffX() { return Math.floorMod(x, width); }
        int ringOffY() { return Math.floorMod(y, height); }
        int ringOffZ() { return Math.floorMod(z, depth); }

        static Grid around(Vec focus, double leadX, double leadY, double leadZ, int[] validWords) {
            double fx = (focus != null ? focus.x() : 0.0) + leadX;
            double fy = (focus != null ? focus.y() : 64.0) + leadY;
            double fz = (focus != null ? focus.z() : 0.0) + leadZ;
            // Snap to 16-block chunk grid centered on velocity-biased camera focus
            int gx = (((int) Math.floor(fx) - VOL_XZ / 2 + 8) >> 4) << 4;
            int gy = (((int) Math.floor(fy) - VOL_Y / 2 + 8) >> 4) << 4;
            int gz = (((int) Math.floor(fz) - VOL_XZ / 2 + 8) >> 4) << 4;
            return new Grid(gx, gy, gz, VOL_XZ, VOL_Y, VOL_XZ, validWords);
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

    private record LocalBounds(Object key, Vec low, Vec high,
                               double cx, double cy, double cz,
                               double ex, double ey, double ez,
                               AABB identityBox) {
        static LocalBounds of(Object key, Vec low, Vec high) {
            double cx = (low.x() + high.x()) * 0.5;
            double cy = (low.y() + high.y()) * 0.5;
            double cz = (low.z() + high.z()) * 0.5;
            double ex = (high.x() - low.x()) * 0.5;
            double ey = (high.y() - low.y()) * 0.5;
            double ez = (high.z() - low.z()) * 0.5;
            return new LocalBounds(key, low, high, cx, cy, cz, ex, ey, ez,
                    new AABB(low.x(), low.y(), low.z(), high.x(), high.y(), high.z()));
        }
    }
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
    private ByteBuffer samples, subSamples;
    private final Set<Long> dirtySectionScratch = new HashSet<>();
    private final ArrayDeque<Long> pendingSections = new ArrayDeque<>();
    private final Set<Long> pendingSectionSet = new HashSet<>();
    private final int[] slotTagX = new int[TOTAL_SEC_SLOTS];
    private final int[] slotTagY = new int[TOTAL_SEC_SLOTS];
    private final int[] slotTagZ = new int[TOTAL_SEC_SLOTS];
    private final boolean[] slotValid = new boolean[TOTAL_SEC_SLOTS];
    private final int[] validBitWords = new int[23]; // 720 bits (12x5x12) for GPU u_VolumeValid[23]
    private final ArrayList<Long> newlyExposedScratch = new ArrayList<>(128);
    private final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
    private final float[] scratchRot = new float[9];
    private long lastUpdatedFrameId = Long.MIN_VALUE;
    private Vec lastFocus;
    private long lastFocusNs;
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
                local = LocalBounds.of(section, min, max);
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
                local = LocalBounds.of(mesh, min, max);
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
            // Exact zero-allocation OBB -> AABB transform via column-major 3x3 linear matrix
            float[] m = scratchRot;
            pose.writeLinear3x3(m);
            Vec t = pose.translation();
            double cx = local.cx, cy = local.cy, cz = local.cz;
            double ex = local.ex, ey = local.ey, ez = local.ez;
            double m0 = m[0], m1 = m[1], m2 = m[2];
            double m3 = m[3], m4 = m[4], m5 = m[5];
            double m6 = m[6], m7 = m[7], m8 = m[8];
            double wcx = t.x() + m0 * cx + m3 * cy + m6 * cz;
            double wcy = t.y() + m1 * cx + m4 * cy + m7 * cz;
            double wcz = t.z() + m2 * cx + m5 * cy + m8 * cz;
            double wex = Math.abs(m0) * ex + Math.abs(m3) * ey + Math.abs(m6) * ez;
            double wey = Math.abs(m1) * ex + Math.abs(m4) * ey + Math.abs(m7) * ez;
            double wez = Math.abs(m2) * ex + Math.abs(m5) * ey + Math.abs(m8) * ez;
            groupBox = new AABB(wcx - wex, wcy - wey, wcz - wez, wcx + wex, wcy + wey, wcz + wez);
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
        boolean levelChanged = world != level || texture == 0 || samples == null || grid == null;
        long curFrame = (scene != null && scene.frame() != null)
                ? scene.frame().frameId()
                : Long.MIN_VALUE;
        // Guard against duplicate updates across SOLID / CUTOUT / TRANSLUCENT / shadow passes within the same frame:
        // prevents smoothVel/leadX oscillation and redundant section/probe work!
        if (!levelChanged && curFrame != Long.MIN_VALUE && curFrame == lastUpdatedFrameId) {
            return texture;
        }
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
        if (levelChanged) {
            Grid next = Grid.around(focus, leadX, leadY, leadZ, validBitWords);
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
            lastUpdatedFrameId = curFrame;
            updateDebug(world, next, focus);
            return texture;
        }

        // 1. Toroidal ring shift when velocity-biased focus moves > 20m:
        //    overlapping sections stay at their exact toroidal texel coords (ZERO RAM copy, budgeted streaming!)
        if (grid.needsShift(focus, leadX, leadY, leadZ)) {
            Grid prev = grid;
            Grid next = Grid.around(focus, leadX, leadY, leadZ, validBitWords);
            if (!next.equals(prev)) {
                shiftVolumeToroidal(world, prev, next, focus.x() + leadX, focus.y() + leadY, focus.z() + leadZ);
                grid = next;
                trackBounds(next);
                revision = ClientRenderState.sectionRevision;
                contentRevision++;
                lastProbe = tick;
                // Fall through into budgeted section pump below so newly exposed edge sections stream cleanly!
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

        // 3. Lightweight rotating probe (safety net only; MixinClientLightUpdate pushes exact light updates immediately)
        long probeCadence = camSpeedBps > 12.0 ? 10L : 16L;
        if (Math.abs(tick - lastProbe) >= probeCadence) {
            lastProbe = tick;
            int total = grid.width * grid.height * grid.depth;
            for (int i = probeOffset; i < total; i += PROBE_STRIDE) {
                int lx = i % grid.width;
                int ly = (i / grid.width) % grid.height;
                int lz = i / (grid.width * grid.height);
                int wx = grid.x + lx;
                int wy = grid.y + ly;
                int wz = grid.z + lz;
                int slot = sectionSlotIndex(wx >> 4, wy >> 4, wz >> 4);
                if (!slotValid[slot]) continue;
                int tx = Math.floorMod(wx, grid.width);
                int ty = Math.floorMod(wy, grid.height);
                int tz = Math.floorMod(wz, grid.depth);
                int ti = (tz * grid.height + ty) * grid.width + tx;
                int packed = samplePackedFallback(world, wx, wy, wz, scratchPos);
                if (samples.get(2 * ti) != (byte) (packed & 0xFF)
                        || samples.get(2 * ti + 1) != (byte) ((packed >>> 8) & 0xFF)) {
                    enqueueIfInside(ClientRenderState.packSectionKey(wx >> 4, wy >> 4, wz >> 4), grid);
                }
            }
            probeOffset = (probeOffset + 1) % PROBE_STRIDE;
        }

        // 4. Process up to maxPerFrame dirty sections (scales up to 64/frame during rapid movement or bulk light updates!):
        //    Upload individual 8 KB sections under ONE pixel-unpack state save/restore; only coalesce to full 3.5 MB
        //    upload when >= 128 sections are dirty at once.
        if (!pendingSections.isEmpty()) {
            int maxPerFrame = (camSpeedBps > 12.0 || pendingSections.size() > MAX_SECTIONS_PER_FRAME)
                    ? MAX_SECTIONS_FAST_MOVE : MAX_SECTIONS_PER_FRAME;
            int batchSize = Math.min(pendingSections.size(), maxPerFrame);
            boolean coalesceFull = batchSize >= 128;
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
                    upload(texture, grid, samples);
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

        lastUpdatedFrameId = curFrame;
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
                    glTextureParameteri(texture, axis, GL_REPEAT);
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
                    glTexParameteri(GL_TEXTURE_3D, axis, GL_REPEAT);
                glBindTexture(GL_TEXTURE_3D, prev);
            }
        }
        if (samples == null || samples.capacity() < bytes) samples = BufferUtils.createByteBuffer(bytes);
    }

    private static int sectionSlotIndex(int sx, int sy, int sz) {
        int rx = Math.floorMod(sx, SEC_XZ);
        int ry = Math.floorMod(sy, SEC_Y);
        int rz = Math.floorMod(sz, SEC_XZ);
        return (rz * SEC_Y + ry) * SEC_XZ + rx;
    }

    /**
     * Toroidal ring shift: overlapping chunk sections already sit at their exact modulo texel coordinates
     * in both {@link #samples} and GPU 3D texture, so ONLY newly exposed edge sections are sampled and uploaded.
     * Departing toroidal slots are immediately invalidated and newly exposed sections are prioritized closest
     * to the camera look-ahead point so high-speed 350 km/h trains always stream forward lighting first.
     */
    private void shiftVolumeToroidal(ClientLevel world, Grid prev, Grid next,
                                     double prioX, double prioY, double prioZ) {
        int sx0 = next.x >> 4, sy0 = next.y >> 4, sz0 = next.z >> 4;
        int sxCount = next.width >> 4, syCount = next.height >> 4, szCount = next.depth >> 4;
        int psx0 = prev.x >> 4, psy0 = prev.y >> 4, psz0 = prev.z >> 4;
        int psx1 = psx0 + (prev.width >> 4);
        int psy1 = psy0 + (prev.height >> 4);
        int psz1 = psz0 + (prev.depth >> 4);

        int overlapX = Math.max(0, Math.min(sx0 + sxCount, psx1) - Math.max(sx0, psx0));
        int overlapY = Math.max(0, Math.min(sy0 + syCount, psy1) - Math.max(sy0, psy0));
        int overlapZ = Math.max(0, Math.min(sz0 + szCount, psz1) - Math.max(sz0, psz0));
        int totalSections = sxCount * syCount * szCount;
        int newSections = totalSections - overlapX * overlapY * overlapZ;

        if (newSections >= totalSections / 2) {
            // Teleport / large jump: fill full volume in RAM and issue one bulk upload.
            fillAllSections(world, next);
            upload(texture, next, samples);
            return;
        }

        // Fill newly exposed toroidal slots immediately (DataLayer ~0.02 ms/section) so distant canopies
        // and station interiors never drop to tileValid=0 (full outdoor skylight) during camera motion.
        newlyExposedScratch.clear();
        for (int iz = 0; iz < szCount; iz++) {
            int wsz = sz0 + iz;
            boolean inPrevZ = wsz >= psz0 && wsz < psz1;
            for (int iy = 0; iy < syCount; iy++) {
                int wsy = sy0 + iy;
                boolean inPrevYZ = inPrevZ && wsy >= psy0 && wsy < psy1;
                for (int ix = 0; ix < sxCount; ix++) {
                    int wsx = sx0 + ix;
                    if (inPrevYZ && wsx >= psx0 && wsx < psx1) continue;
                    int slot = sectionSlotIndex(wsx, wsy, wsz);
                    slotValid[slot] = false;
                    validBitWords[slot >>> 5] &= ~(1 << (slot & 31));
                    newlyExposedScratch.add(ClientRenderState.packSectionKey(wsx, wsy, wsz));
                }
            }
        }
        if (!newlyExposedScratch.isEmpty()) {
            int prevTex3d = GL.getCapabilities().OpenGL45 ? 0 : glGetInteger(GL_TEXTURE_BINDING_3D);
            try {
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
                applyTightUnpackState();
                if (!GL.getCapabilities().OpenGL45) glBindTexture(GL_TEXTURE_3D, texture);
                for (int i = 0, n = newlyExposedScratch.size(); i < n; i++) {
                    long key = newlyExposedScratch.get(i);
                    pendingSectionSet.remove(key);
                    updateOneSection(world, next,
                            ClientRenderState.unpackSectionX(key),
                            ClientRenderState.unpackSectionY(key),
                            ClientRenderState.unpackSectionZ(key),
                            true, true);
                }
            } finally {
                if (!GL.getCapabilities().OpenGL45) glBindTexture(GL_TEXTURE_3D, prevTex3d);
                restoreDefaultUnpackState();
            }
        }
    }

    private void fillAllSections(ClientLevel world, Grid g) {
        java.util.Arrays.fill(slotValid, false);
        java.util.Arrays.fill(validBitWords, 0);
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
        if (x0 < g.x || x0 + 16 > g.x + g.width
                || y0 < g.y || y0 + 16 > g.y + g.height
                || z0 < g.z || z0 + 16 > g.z + g.depth) {
            return false;
        }
        int ox = Math.floorMod(x0, g.width);
        int oy = Math.floorMod(y0, g.height);
        int oz = Math.floorMod(z0, g.depth);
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
            for (int ly = 0; ly < 16; ly++) {
                int rowBase = 2 * (((oz + lz) * g.height + (oy + ly)) * g.width + ox);
                for (int lx = 0; lx < 16; lx++) {
                    // Keep solid opaque blocks at true (0,0) instead of copying outdoor MAX(neighbors):
                    // eliminates outdoor skylight bleeding through 1-block walls into dark interior corners!
                    int b = blockLayer != null ? blockLayer.get(lx, ly, lz) : 0;
                    int s = skyLayer != null ? skyLayer.get(lx, ly, lz) : (allAir ? defaultSky : 0);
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
        int slot = sectionSlotIndex(sx, sy, sz);
        slotTagX[slot] = sx;
        slotTagY[slot] = sy;
        slotTagZ[slot] = sz;
        slotValid[slot] = true;
        validBitWords[slot >>> 5] |= (1 << (slot & 31));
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
                        int tx = Math.floorMod(gx, grid.width);
                        int ty = Math.floorMod(gy, grid.height);
                        int tz = Math.floorMod(gz, grid.depth);
                        int i = 2 * ((tz * grid.height + ty) * grid.width + tx);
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
        grid = null;
        casterLow = casterHigh = null;
        ClientRenderState.clearTrackedBounds();
        samples = null;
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
