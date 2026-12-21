package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.mc.RenderSettings;
import dev.hexie.renderer.neoforge.TerrainShadowBaker.CachedSection;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

/** Keeps the terrain portion of the shadow buffers resident across frames.
 * Edits and newly visible sections share a time budget and a section limit. */
final class TerrainShadowCache {
    private static final int MAX_BOXES = 65536;
    static final int MAX_OPAQUE_TRIS = 393216;
    static final int MAX_CUTOUT_TRIS = 196608;
    private static final int SECTION_RADIUS_XZ = 8;
    private static final int SECTION_RADIUS_Y = 3;
    private static final int MAX_NEW_SECTIONS_PER_FRAME = 20;
    private static final int MAX_NEW_SECTIONS_FAST_MOVE = 64;
    private static final long MAX_SCAN_BUDGET_NS = 1_500_000L;      // Smooth 1.5ms/frame when stationary
    private static final long MAX_SCAN_BUDGET_FAST_NS = 2_500_000L; // Faster 2.5ms/frame catch-up at 200-350 km/h
    private static final long REPACK_THROTTLE_NS = 90_000_000L;
    private static final long REPACK_THROTTLE_FAST_NS = 30_000_000L;

    final ShadowBatch boxes = new ShadowBatch(0);
    final ShadowBatch opaque = new ShadowBatch(1);
    final ShadowBatch cutout = new ShadowBatch(1);
    private final TerrainShadowBaker baker = new TerrainShadowBaker();
    private final CameraMotion motion = CameraMotion.terrain();
    private final Long2ObjectOpenHashMap<CachedSection> sectionCache = new Long2ObjectOpenHashMap<>(2048);
    private final LongLinkedOpenHashSet pendingDirtySections = new LongLinkedOpenHashSet();
    private final List<double[]> changes = new ArrayList<>();
    private List<ForwardLight.Lamp> emitters = List.of();
    private ClientLevel level;
    private boolean exactBlockShapes;
    private long memoryBytes;
    private int boxLimit;
    private AABB window;
    private int centerSecX, centerSecY, centerSecZ, minSecY, maxSecY;
    private boolean windowFullyScanned, missingScanDeferred;
    private int unloadedRetryCountdown;
    private boolean pendingRepack, urgentRepack;
    private long lastRepackNanos;
    private int scannedThisFrame, scanBudget;
    private long scanStartNs, scanTimeLimitNs;
    private long triangleRevision = 1L;
    private boolean boxesChanged, invalidateAll;

    AABB window() { return window; }
    int boxLimit() { return boxLimit; }
    long triangleRevision() { return triangleRevision; }
    boolean boxesChanged() { return boxesChanged; }
    List<ForwardLight.Lamp> emitters() { return emitters; }

    /** Null requests a full refresh of the point-light atlas. An empty list keeps every tile. */
    List<double[]> dirtyBounds() { return invalidateAll ? null : changes; }

    void clear() {
        sectionCache.clear();
        baker.clear();
        motion.reset();
        pendingDirtySections.clear();
        changes.clear();
        emitters = List.of();
        window = null;
        level = null;
        missingScanDeferred = false;
        pendingRepack = false;
        lastRepackNanos = 0L;
        boxes.finish(null);
        opaque.finish(null);
        cutout.finish(null);
    }

    /** A new world or different geometry settings invalidate both terrain and scene models. */
    boolean update(ClientLevel world, Vec focus, RenderSettings settings, boolean staticWorldAtLimit) {
        long bytes = (long) settings.get(RenderSettings.Field.MEMORY_MIB) << 20;
        boolean exact = settings.get(RenderSettings.Field.BLOCK_SHAPE_SHADOWS) != 0;
        boolean reset = level != world || bytes != memoryBytes || exact != exactBlockShapes;
        if (world != level) motion.reset();
        level = world;
        exactBlockShapes = exact;
        memoryBytes = bytes;
        boxLimit = (int) Math.min(MAX_BOXES, Math.max(1024L, bytes / 64));
        motion.update(focus, System.nanoTime());
        if (reset) {
            sectionCache.clear();
            baker.clear();
            pendingDirtySections.clear();
            missingScanDeferred = false;
            window = null;
        }

        ClientRenderState.drainDirtyCasterSections(pendingDirtySections);
        boolean moved = moveWindow(focus, world);
        urgentRepack = moved;
        if (moved) {
            windowFullyScanned = false;
            unloadedRetryCountdown = 0;
            pendingRepack = true;
        }
        if (reset && pendingDirtySections.isEmpty()) seedNearbySections();
        scan(focus, moved);

        boxesChanged = false;
        invalidateAll = reset;
        changes.clear();
        long now = System.nanoTime();
        long throttle = motion.fastMoving() ? REPACK_THROTTLE_FAST_NS : REPACK_THROTTLE_NS;
        if (pendingRepack && (urgentRepack || now - lastRepackNanos >= throttle)) {
            pendingRepack = false;
            lastRepackNanos = now;
            repack(focus, staticWorldAtLimit);
        }
        return reset;
    }

    private boolean moveWindow(Vec focus, LevelHeightAccessor level) {
        int x = (int) Math.floor(focus.x() + motion.leadX()) >> 4;
        int y = Math.clamp((int) Math.floor(focus.y()) >> 4, level.getMinSection(), level.getMaxSection() - 1);
        int z = (int) Math.floor(focus.z() + motion.leadZ()) >> 4;
        if (window != null && x == centerSecX && y == centerSecY && z == centerSecZ) return false;

        centerSecX = x;
        centerSecY = y;
        centerSecZ = z;
        minSecY = Math.max(level.getMinSection(), centerSecY - SECTION_RADIUS_Y);
        maxSecY = Math.min(level.getMaxSection() - 1, centerSecY + SECTION_RADIUS_Y);
        int x0 = (x - SECTION_RADIUS_XZ) << 4, x1 = (x + SECTION_RADIUS_XZ + 1) << 4;
        int z0 = (z - SECTION_RADIUS_XZ) << 4, z1 = (z + SECTION_RADIUS_XZ + 1) << 4;
        int y0 = minSecY << 4, y1 = (maxSecY + 1) << 4;
        window = new AABB(x0, y0, z0, x1, y1, z1);
        ClientRenderState.setTrackedCasterBounds(x0, Math.max(level.getMinBuildHeight(), y0), z0,
                x1 - 1, Math.min(level.getMaxBuildHeight(), y1) - 1, z1 - 1);

        // Edits outside the tracked window aren't reported. A retained section
        // could otherwise return with stale block shadows after a round trip.
        sectionCache.values().removeIf(s -> !contains(s.secX(), s.secY(), s.secZ()));
        pendingDirtySections.removeIf((long key) -> !contains(ClientRenderState.unpackSectionX(key),
                ClientRenderState.unpackSectionY(key), ClientRenderState.unpackSectionZ(key)));
        return true;
    }

    private boolean contains(int x, int y, int z) {
        return Math.abs(x - centerSecX) <= SECTION_RADIUS_XZ && Math.abs(z - centerSecZ) <= SECTION_RADIUS_XZ
                && y >= minSecY && y <= maxSecY;
    }

    private void seedNearbySections() {
        for (int sx = centerSecX - 1; sx <= centerSecX + 1; sx++) {
            for (int sy = Math.max(minSecY, centerSecY - 1); sy <= Math.min(maxSecY, centerSecY + 1); sy++) {
                for (int sz = centerSecZ - 1; sz <= centerSecZ + 1; sz++) {
                    pendingDirtySections.add(ClientRenderState.packSectionKey(sx, sy, sz));
                }
            }
        }
    }

    private void scan(Vec focus, boolean moved) {
        boolean fast = motion.fastMoving();
        scanBudget = fast || moved || pendingRepack ? MAX_NEW_SECTIONS_FAST_MOVE : MAX_NEW_SECTIONS_PER_FRAME;
        scanTimeLimitNs = fast ? MAX_SCAN_BUDGET_FAST_NS : MAX_SCAN_BUDGET_NS;
        scanStartNs = System.nanoTime();
        scannedThisFrame = 0;

        // An indivisible rescan may consume the entire frame. Alternate queues
        // in that case so continuous edits cannot starve newly visible sections.
        if (!missingScanDeferred && !pendingDirtySections.isEmpty()) scanEdits();
        missingScanDeferred = false;
        if (!windowFullyScanned) {
            if (unloadedRetryCountdown > 0) unloadedRetryCountdown--;
            else if (exhausted(scanBudget, scanTimeLimitNs)) missingScanDeferred = true;
            else scanMissing(focus);
        }
        ClientRenderState.timings.casterSections += scannedThisFrame;
    }

    private boolean exhausted(int count, long nanos) {
        return scannedThisFrame >= count || (scannedThisFrame > 0 && System.nanoTime() - scanStartNs >= nanos);
    }

    private void scanEdits() {
        int distantRescanned = 0;
        boolean reserveForMissing = !windowFullyScanned && unloadedRetryCountdown == 0;
        long dirtyBudgetNs = reserveForMissing ? scanTimeLimitNs / 2 : scanTimeLimitNs;
        int dirtyLimit = reserveForMissing ? scanBudget / 2 : scanBudget;
        for (int pass = 0; pass < 2; pass++) {
            var it = pendingDirtySections.iterator();
            while (it.hasNext()) {
                long key = it.nextLong();
                int sx = ClientRenderState.unpackSectionX(key);
                int sy = ClientRenderState.unpackSectionY(key);
                int sz = ClientRenderState.unpackSectionZ(key);
                if (!contains(sx, sy, sz)) {
                    it.remove();
                    continue;
                }
                boolean isNear = Math.abs(sx - centerSecX) <= 2 && Math.abs(sz - centerSecZ) <= 2
                        && Math.abs(sy - centerSecY) <= 2;
                if (isNear != (pass == 0)) continue;
                if (!isNear && distantRescanned >= 4) return;
                if (exhausted(dirtyLimit, dirtyBudgetNs)) return;
                it.remove();
                CachedSection old = sectionCache.get(key);
                if (old == null) {
                    windowFullyScanned = false;
                    unloadedRetryCountdown = 0;
                    continue;
                }
                if (!level.hasChunk(sx, sz)) {
                    sectionCache.remove(key);
                    windowFullyScanned = false;
                    if (old.hasShadowGeometry()) markChanged(isNear);
                    continue;
                }
                var sections = level.getChunk(sx, sz).getSections();
                var rebuilt = baker.bake(level, sections, sx, sy, sz, exactBlockShapes).reuseUnchanged(old);
                scannedThisFrame++;
                if (!isNear) distantRescanned++;
                if (rebuilt != old) {
                    sectionCache.put(key, rebuilt);
                    markChanged(isNear);
                }
            }
        }
    }

    private void markChanged(boolean urgent) {
        pendingRepack = true;
        urgentRepack |= urgent;
    }

    private void scanMissing(Vec focus) {
        boolean anyUnloadedChunk = false;
        int camSecX = (int) Math.floor(focus.x()) >> 4;
        int camSecZ = (int) Math.floor(focus.z()) >> 4;
        boolean fast = motion.fastMoving();
        int passes = fast ? 2 : 1;
        for (int pass = 0; pass < passes; pass++) {
            for (int radius = 0; radius <= SECTION_RADIUS_XZ; radius++) {
                for (int sx = centerSecX - radius; sx <= centerSecX + radius; sx++) {
                    for (int sz = centerSecZ - radius; sz <= centerSecZ + radius; sz++) {
                        if (Math.abs(sx - centerSecX) != radius && Math.abs(sz - centerSecZ) != radius) continue;
                        if (fast && motion.inForwardCone(sx - camSecX, sz - camSecZ) != (pass == 0)) continue;
                        if (!level.hasChunk(sx, sz)) {
                            anyUnloadedChunk = true;
                            continue;
                        }
                        if (!scanColumn(sx, sz, radius <= 1)) return;
                    }
                }
            }
        }
        if (anyUnloadedChunk) unloadedRetryCountdown = 15;
        else windowFullyScanned = true;
    }

    private boolean scanColumn(int sx, int sz, boolean near) {
        LevelChunkSection[] sections = null;
        for (int sy = minSecY; sy <= maxSecY; sy++) {
            long key = ClientRenderState.packSectionKey(sx, sy, sz);
            if (sectionCache.containsKey(key)) continue;
            if (sections == null) sections = level.getChunk(sx, sz).getSections();
            var built = baker.bake(level, sections, sx, sy, sz, exactBlockShapes);
            sectionCache.put(key, built);
            if (built.hasShadowGeometry()) markChanged(near);
            scannedThisFrame++;
            if (exhausted(scanBudget, scanTimeLimitNs)) return false;
        }
        return true;
    }

    private void repack(Vec focus, boolean staticWorldAtLimit) {
        ClientRenderState.timings.terrainScans++;
        // Keep the nearest sections when the geometry budget is exhausted.
        var activeSections = new ArrayList<CachedSection>(256);
        for (int sx = centerSecX - SECTION_RADIUS_XZ; sx <= centerSecX + SECTION_RADIUS_XZ; sx++) {
            for (int sz = centerSecZ - SECTION_RADIUS_XZ; sz <= centerSecZ + SECTION_RADIUS_XZ; sz++) {
                for (int sy = minSecY; sy <= maxSecY; sy++) {
                    CachedSection cs = sectionCache.get(ClientRenderState.packSectionKey(sx, sy, sz));
                    if (cs != null && cs.hasShadowGeometry()) {
                        activeSections.add(cs);
                    }
                }
            }
        }
        final double fx = focus.x(), fy = focus.y(), fz = focus.z();
        activeSections.sort(Comparator.comparingDouble(s -> {
            double dx = (s.secX() << 4) + 8 - fx;
            double dy = (s.secY() << 4) + 8 - fy;
            double dz = (s.secZ() << 4) + 8 - fz;
            return dx * dx + dy * dy + dz * dz;
        }));

        var allEmitters = new ArrayList<ForwardLight.Lamp>(64);
        for (var cs : activeSections) {
            int x = cs.secX() << 4, y = cs.secY() << 4, z = cs.secZ() << 4;
            boxes.select(cs.boxes(), boxLimit, x, y, z);
            opaque.select(cs.opaqueVerts(), MAX_OPAQUE_TRIS * 3, x, y, z);
            cutout.select(cs.cutoutVerts(), MAX_CUTOUT_TRIS * 3, x, y, z);
            allEmitters.addAll(cs.emitters());
        }

        List<double[]> dirty = dirtyBounds();
        boxesChanged = boxes.finish(dirty);
        boolean opaqueChanged = opaque.finish(dirty);
        boolean cutoutChanged = cutout.finish(dirty);
        // A limited model suffix must be re-ranked when the camera window moves.
        if (opaqueChanged || cutoutChanged || staticWorldAtLimit) triangleRevision++;
        emitters = allEmitters;
    }
}
