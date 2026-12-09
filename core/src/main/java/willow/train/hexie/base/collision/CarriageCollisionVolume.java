package willow.train.hexie.base.collision;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java Z0 high-performance pre-baked spatial collision volume stored directly alongside render
 * geometry inside each cached {@code CarriageBody} revision:
 * <ul>
 *   <li><strong>Greedy bake-time box merging</strong>: coalesces collinear axis-aligned floor/wall/roof
 *       boxes along X, Z, then Y (typically reducing a 500-cell carriage to ~30–60 primitives) while keeping
 *       arbitrary rotated {@link ConvexShape.OrientedBox}es and {@link ConvexShape.ConvexPolyhedron}s intact.</li>
 *   <li><strong>Flat open-addressed packed-long spatial grid</strong>: zero {@code Cell}/{@code Long}
 *       boxing during per-tick broad-phase lookup.</li>
 *   <li><strong>Precomputed local bounding sphere</strong>: O(1) distance rejection before touching
 *       per-entity SAT tests.</li>
 *   <li><strong>Reusable {@link QueryScratch}</strong>: zero-allocation deduplication via monotonic stamp array.</li>
 * </ul>
 */
public final class CarriageCollisionVolume {
    private static final double MERGE_EPS = 1.0e-6;
    private static final long EMPTY_KEY = Long.MIN_VALUE;
    private static final int MIN_PACKABLE_COORD = -0x100000;
    private static final int MAX_PACKABLE_COORD = 0xFFFFF;
    /**
     * Per-shape and total spatial-hash cell insertion budgets. Any realistic carriage slab/wall/roof
     * (including greedy-merged spans well over 48 blocks long, e.g. 256x6x1 = 1,799 cells) is indexed
     * in every covered spatial-hash cell; pathological/oversized shapes fall back to {@link #overflowShapes}
     * so memory stays bounded without ever dropping broad-phase hits.
     */
    private static final long MAX_CELLS_PER_SHAPE = 16_384L;
    private static final long MAX_TOTAL_GRID_INSERTIONS = 262_144L;

    public static final CarriageCollisionVolume EMPTY = new CarriageCollisionVolume(
            0L, new ConvexShape[0], new long[]{EMPTY_KEY}, new int[][]{null},
            false, 0, 0, 0, -1, -1, -1, new int[0],
            new long[]{EMPTY_KEY}, false, 0, 0, 0, -1, -1, -1, new Cell[0],
            null, Vec.ZERO, 0.0);

    /** Reusable per-thread scratch container avoiding ArrayList/HashSet/double[] allocations in hot loops. */
    public static final class QueryScratch {
        final List<ConvexShape> candidates = new ArrayList<>(32);
        final ConvexShape.SatScratch sat = new ConvexShape.SatScratch();
        int[] visitStamp = new int[64];
        int currentStamp = 1;

        void ensureStampCapacity(int shapeCount) {
            if (visitStamp.length < shapeCount) {
                visitStamp = new int[Math.max(shapeCount, visitStamp.length * 2)];
                currentStamp = 1;
            }
        }

        int nextStamp() {
            if (++currentStamp == Integer.MAX_VALUE) {
                Arrays.fill(visitStamp, 0);
                currentStamp = 1;
            }
            return currentStamp;
        }
    }

    private final long contentRevision;
    private final ConvexShape[] shapes;
    private final long[] gridKeys;
    private final int[][] gridBuckets;
    private final int gridMask;
    private final boolean hasGridEntries;
    private final int gridMinX;
    private final int gridMinY;
    private final int gridMinZ;
    private final int gridMaxX;
    private final int gridMaxY;
    private final int gridMaxZ;
    private final int[] overflowShapes;
    private final long[] climbableKeys;
    private final int climbableMask;
    private final boolean hasPackableClimbables;
    private final int climbMinX;
    private final int climbMinY;
    private final int climbMinZ;
    private final int climbMaxX;
    private final int climbMaxY;
    private final int climbMaxZ;
    private final Cell[] overflowClimbables;
    private final boolean hasClimbables;
    private final AABB localEnvelope;
    private final Vec localCenter;
    private final double boundingRadius;

    private CarriageCollisionVolume(
            long contentRevision,
            ConvexShape[] shapes,
            long[] gridKeys,
            int[][] gridBuckets,
            boolean hasGridEntries,
            int gridMinX,
            int gridMinY,
            int gridMinZ,
            int gridMaxX,
            int gridMaxY,
            int gridMaxZ,
            int[] overflowShapes,
            long[] climbableKeys,
            boolean hasPackableClimbables,
            int climbMinX,
            int climbMinY,
            int climbMinZ,
            int climbMaxX,
            int climbMaxY,
            int climbMaxZ,
            Cell[] overflowClimbables,
            AABB localEnvelope,
            Vec localCenter,
            double boundingRadius) {
        this.contentRevision = contentRevision;
        this.shapes = shapes;
        this.gridKeys = gridKeys;
        this.gridBuckets = gridBuckets;
        this.gridMask = gridKeys.length - 1;
        this.hasGridEntries = hasGridEntries;
        this.gridMinX = gridMinX;
        this.gridMinY = gridMinY;
        this.gridMinZ = gridMinZ;
        this.gridMaxX = gridMaxX;
        this.gridMaxY = gridMaxY;
        this.gridMaxZ = gridMaxZ;
        this.overflowShapes = overflowShapes;
        this.climbableKeys = climbableKeys;
        this.climbableMask = climbableKeys.length - 1;
        this.hasPackableClimbables = hasPackableClimbables;
        this.climbMinX = climbMinX;
        this.climbMinY = climbMinY;
        this.climbMinZ = climbMinZ;
        this.climbMaxX = climbMaxX;
        this.climbMaxY = climbMaxY;
        this.climbMaxZ = climbMaxZ;
        this.overflowClimbables = overflowClimbables;
        this.hasClimbables = hasPackableClimbables || overflowClimbables.length > 0;
        this.localEnvelope = localEnvelope;
        this.localCenter = localCenter;
        this.boundingRadius = boundingRadius;
    }

    public static CarriageCollisionVolume build(long contentRevision, List<ConvexShape> rawShapes,
                                                Set<Cell> climbableCells) {
        boolean emptyShapes = rawShapes == null || rawShapes.isEmpty();
        boolean emptyClimb = climbableCells == null || climbableCells.isEmpty();
        if (emptyShapes && emptyClimb) {
            return new CarriageCollisionVolume(contentRevision, new ConvexShape[0],
                    new long[]{EMPTY_KEY}, new int[][]{null},
                    false, 0, 0, 0, -1, -1, -1, new int[0],
                    new long[]{EMPTY_KEY}, false, 0, 0, 0, -1, -1, -1, new Cell[0],
                    null, Vec.ZERO, 0.0);
        }

        // 1. Separate axis-aligned boxes for bake-time greedy merging; keep arbitrary rotated/polyhedron shapes verbatim
        List<AABB> aabbs = new ArrayList<>();
        List<ConvexShape> merged = new ArrayList<>();
        if (!emptyShapes) {
            for (ConvexShape s : rawShapes) {
                if (s == null || !isFiniteBounds(s.localBounds())) continue;
                if (s.isAxisAlignedBox()) {
                    aabbs.add(s.localBounds());
                } else {
                    merged.add(s);
                }
            }
            if (!aabbs.isEmpty()) {
                for (AABB b : greedyMergeAabbs(aabbs)) {
                    merged.add(ConvexShape.OrientedBox.fromAabb(b));
                }
            }
        }

        ConvexShape[] shapeArr = merged.toArray(ConvexShape[]::new);

        // 2. Compute tight envelope + bounding sphere & collect grid cell -> shape indices
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        int gMinX = Integer.MAX_VALUE, gMinY = Integer.MAX_VALUE, gMinZ = Integer.MAX_VALUE;
        int gMaxX = Integer.MIN_VALUE, gMaxY = Integer.MIN_VALUE, gMaxZ = Integer.MIN_VALUE;

        // Temporary map during bake (cold path); packed into flat open-addressed table for zero-GC hot path
        HashMap<Long, List<Integer>> tempGrid = new HashMap<>(Math.max(16, shapeArr.length * 4));
        List<Integer> overflowList = new ArrayList<>();
        long totalGridInsertions = 0L;
        for (int idx = 0; idx < shapeArr.length; idx++) {
            AABB b = shapeArr[idx].localBounds();
            if (b.min().x() < minX) minX = b.min().x();
            if (b.min().y() < minY) minY = b.min().y();
            if (b.min().z() < minZ) minZ = b.min().z();
            if (b.max().x() > maxX) maxX = b.max().x();
            if (b.max().y() > maxY) maxY = b.max().y();
            if (b.max().z() > maxZ) maxZ = b.max().z();

            double fMinX = Math.floor(b.min().x());
            double fMinY = Math.floor(b.min().y());
            double fMinZ = Math.floor(b.min().z());
            double fMaxX = Math.floor(b.max().x());
            double fMaxY = Math.floor(b.max().y());
            double fMaxZ = Math.floor(b.max().z());

            boolean indexed = false;
            if (fMinX >= MIN_PACKABLE_COORD && fMaxX <= MAX_PACKABLE_COORD
                    && fMinY >= MIN_PACKABLE_COORD && fMaxY <= MAX_PACKABLE_COORD
                    && fMinZ >= MIN_PACKABLE_COORD && fMaxZ <= MAX_PACKABLE_COORD) {
                int cx0 = (int) fMinX;
                int cy0 = (int) fMinY;
                int cz0 = (int) fMinZ;
                int cx1 = (int) fMaxX;
                int cy1 = (int) fMaxY;
                int cz1 = (int) fMaxZ;
                long spanX = (long) cx1 - (long) cx0 + 1L;
                long spanY = (long) cy1 - (long) cy0 + 1L;
                long spanZ = (long) cz1 - (long) cz0 + 1L;
                if (spanX <= MAX_CELLS_PER_SHAPE && spanY <= MAX_CELLS_PER_SHAPE && spanZ <= MAX_CELLS_PER_SHAPE) {
                    long cellCount = spanX * spanY * spanZ;
                    if (cellCount <= MAX_CELLS_PER_SHAPE
                            && totalGridInsertions + cellCount <= MAX_TOTAL_GRID_INSERTIONS) {
                        for (int x = cx0; x <= cx1; x++) {
                            for (int y = cy0; y <= cy1; y++) {
                                for (int z = cz0; z <= cz1; z++) {
                                    long key = packCell(x, y, z);
                                    tempGrid.computeIfAbsent(key, k -> new ArrayList<>(2)).add(idx);
                                }
                            }
                        }
                        totalGridInsertions += cellCount;
                        if (cx0 < gMinX) gMinX = cx0;
                        if (cy0 < gMinY) gMinY = cy0;
                        if (cz0 < gMinZ) gMinZ = cz0;
                        if (cx1 > gMaxX) gMaxX = cx1;
                        if (cy1 > gMaxY) gMaxY = cy1;
                        if (cz1 > gMaxZ) gMaxZ = cz1;
                        indexed = true;
                    }
                }
            }
            if (!indexed) {
                overflowList.add(idx);
            }
        }

        // Pack into power-of-2 flat open-addressed arrays
        boolean hasGrid = !tempGrid.isEmpty();
        if (!hasGrid) {
            gMinX = gMinY = gMinZ = 0;
            gMaxX = gMaxY = gMaxZ = -1;
        }
        int gridCap = tableCapacity(tempGrid.size());
        long[] gKeys = new long[gridCap];
        Arrays.fill(gKeys, EMPTY_KEY);
        int[][] gBuckets = new int[gridCap][];
        int gMask = gridCap - 1;
        for (var e : tempGrid.entrySet()) {
            long key = e.getKey();
            List<Integer> list = e.getValue();
            int[] arr = new int[list.size()];
            for (int i = 0; i < list.size(); i++) arr[i] = list.get(i);
            int slot = mix(key) & gMask;
            while (gKeys[slot] != EMPTY_KEY) slot = (slot + 1) & gMask;
            gKeys[slot] = key;
            gBuckets[slot] = arr;
        }

        int[] overflowArr = new int[overflowList.size()];
        for (int i = 0; i < overflowList.size(); i++) {
            overflowArr[i] = overflowList.get(i);
        }

        // Pack climbable cell keys into flat open-addressed set (skip nulls; route out-of-range cells to overflow)
        List<Cell> packableClimbList = null;
        List<Cell> overflowClimbList = null;
        int cMinX = Integer.MAX_VALUE, cMinY = Integer.MAX_VALUE, cMinZ = Integer.MAX_VALUE;
        int cMaxX = Integer.MIN_VALUE, cMaxY = Integer.MIN_VALUE, cMaxZ = Integer.MIN_VALUE;
        if (!emptyClimb) {
            for (Cell c : climbableCells) {
                if (c == null) continue;
                int x = c.x(), y = c.y(), z = c.z();
                if (x >= MIN_PACKABLE_COORD && x <= MAX_PACKABLE_COORD
                        && y >= MIN_PACKABLE_COORD && y <= MAX_PACKABLE_COORD
                        && z >= MIN_PACKABLE_COORD && z <= MAX_PACKABLE_COORD) {
                    if (packableClimbList == null) packableClimbList = new ArrayList<>();
                    packableClimbList.add(c);
                    if (x < cMinX) cMinX = x;
                    if (y < cMinY) cMinY = y;
                    if (z < cMinZ) cMinZ = z;
                    if (x > cMaxX) cMaxX = x;
                    if (y > cMaxY) cMaxY = y;
                    if (z > cMaxZ) cMaxZ = z;
                } else {
                    if (overflowClimbList == null) overflowClimbList = new ArrayList<>();
                    overflowClimbList.add(c);
                }
            }
        }
        boolean hasPackableClimb = packableClimbList != null && !packableClimbList.isEmpty();
        if (!hasPackableClimb) {
            cMinX = cMinY = cMinZ = 0;
            cMaxX = cMaxY = cMaxZ = -1;
        }
        int climbCap = tableCapacity(hasPackableClimb ? packableClimbList.size() : 0);
        long[] cKeys = new long[climbCap];
        Arrays.fill(cKeys, EMPTY_KEY);
        int cMask = climbCap - 1;
        if (hasPackableClimb) {
            for (Cell c : packableClimbList) {
                long key = packCell(c.x(), c.y(), c.z());
                int slot = mix(key) & cMask;
                while (cKeys[slot] != EMPTY_KEY && cKeys[slot] != key) slot = (slot + 1) & cMask;
                cKeys[slot] = key;
            }
        }
        Cell[] overflowClimbArr = overflowClimbList == null
                ? new Cell[0]
                : overflowClimbList.toArray(Cell[]::new);

        AABB envelope = null;
        Vec center = Vec.ZERO;
        double radius = 0.0;
        if (minX <= maxX) {
            envelope = new AABB(new Vec(minX, minY, minZ), new Vec(maxX, maxY, maxZ));
            center = new Vec((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5);
            double hx = (maxX - minX) * 0.5, hy = (maxY - minY) * 0.5, hz = (maxZ - minZ) * 0.5;
            radius = Math.sqrt(hx * hx + hy * hy + hz * hz);
        }
        return new CarriageCollisionVolume(contentRevision, shapeArr, gKeys, gBuckets,
                hasGrid, gMinX, gMinY, gMinZ, gMaxX, gMaxY, gMaxZ, overflowArr,
                cKeys, hasPackableClimb, cMinX, cMinY, cMinZ, cMaxX, cMaxY, cMaxZ, overflowClimbArr,
                envelope, center, radius);
    }

    public long contentRevision() { return contentRevision; }
    public int shapeCount() { return shapes.length; }
    public AABB localEnvelope() { return localEnvelope; }
    public Vec localCenter() { return localCenter; }
    public double boundingRadius() { return boundingRadius; }
    public boolean isEmpty() { return shapes.length == 0 && !hasClimbables; }
    public boolean hasClimbableCells() { return hasClimbables; }

    /** Zero-allocation spatial query populating {@code scratch.candidates}. */
    public List<ConvexShape> queryShapes(AABB localQuery, QueryScratch scratch) {
        scratch.candidates.clear();
        if (shapes.length == 0 || localEnvelope == null || localQuery == null
                || !AabbCollisionSolver.intersects(localQuery, localEnvelope)) {
            return scratch.candidates;
        }
        scratch.ensureStampCapacity(shapes.length);
        int stamp = scratch.nextStamp();
        int[] stamps = scratch.visitStamp;

        if (hasGridEntries) {
            double qMinX = Math.floor(localQuery.min().x());
            double qMinY = Math.floor(localQuery.min().y());
            double qMinZ = Math.floor(localQuery.min().z());
            double qMaxX = Math.floor(localQuery.max().x());
            double qMaxY = Math.floor(localQuery.max().y());
            double qMaxZ = Math.floor(localQuery.max().z());

            if (qMaxX >= gridMinX && qMinX <= gridMaxX
                    && qMaxY >= gridMinY && qMinY <= gridMaxY
                    && qMaxZ >= gridMinZ && qMinZ <= gridMaxZ) {
                int cx0 = (int) Math.max(qMinX, (double) gridMinX);
                int cy0 = (int) Math.max(qMinY, (double) gridMinY);
                int cz0 = (int) Math.max(qMinZ, (double) gridMinZ);
                int cx1 = (int) Math.min(qMaxX, (double) gridMaxX);
                int cy1 = (int) Math.min(qMaxY, (double) gridMaxY);
                int cz1 = (int) Math.min(qMaxZ, (double) gridMaxZ);

                long spanX = (long) cx1 - (long) cx0 + 1L;
                long spanY = (long) cy1 - (long) cy0 + 1L;
                long spanZ = (long) cz1 - (long) cz0 + 1L;
                if (spanX > shapes.length || spanY > shapes.length || spanZ > shapes.length
                        || spanX * spanY > shapes.length || spanX * spanY * spanZ > shapes.length) {
                    for (int idx = 0; idx < shapes.length; idx++) {
                        ConvexShape s = shapes[idx];
                        if (AabbCollisionSolver.intersects(s.localBounds(), localQuery)) {
                            scratch.candidates.add(s);
                        }
                    }
                    return scratch.candidates;
                }

                for (int x = cx0; x <= cx1; x++) {
                    for (int y = cy0; y <= cy1; y++) {
                        for (int z = cz0; z <= cz1; z++) {
                            int[] bucket = lookupBucket(packCell(x, y, z));
                            if (bucket == null) continue;
                            for (int idx : bucket) {
                                if (stamps[idx] == stamp) continue;
                                stamps[idx] = stamp;
                                ConvexShape s = shapes[idx];
                                if (AabbCollisionSolver.intersects(s.localBounds(), localQuery)) {
                                    scratch.candidates.add(s);
                                }
                            }
                        }
                    }
                }
            }
        }

        for (int idx : overflowShapes) {
            if (stamps[idx] == stamp) continue;
            stamps[idx] = stamp;
            ConvexShape s = shapes[idx];
            if (AabbCollisionSolver.intersects(s.localBounds(), localQuery)) {
                scratch.candidates.add(s);
            }
        }
        return scratch.candidates;
    }

    /** Convenience allocating query for tests and low-frequency callers. */
    public List<ConvexShape> queryShapes(AABB localQuery) {
        return List.copyOf(queryShapes(localQuery, new QueryScratch()));
    }

    /** Exact SAT touch check between a world-space entity box and cached arbitrary-angle carriage shapes. */
    public boolean touches(AABB worldBounds, SupportFrame frame, QueryScratch scratch) {
        if (shapes.length == 0 || localEnvelope == null) return false;
        ConvexShape.OrientedBox entityObb = ConvexShape.OrientedBox.fromWorldAabbInFrame(worldBounds, frame)
                .inflated(PlayerCarrySolver.CARRIAGE_TOUCH_INFLATE);
        if (!AabbCollisionSolver.intersects(entityObb.localBounds(), localEnvelope)) return false;
        List<ConvexShape> hits = queryShapes(entityObb.localBounds(), scratch);
        for (int i = 0; i < hits.size(); i++) {
            if (ConvexShape.overlapMtv(entityObb, hits.get(i), scratch.sat)) return true;
        }
        return false;
    }

    /** Five-point feet floor probe against arbitrary-shape, arbitrary-angle {@link ConvexShape}s. */
    public boolean hasFloor(Vec feetWorld, double entityWidth, SupportFrame frame, QueryScratch scratch) {
        if (shapes.length == 0 || localEnvelope == null) return false;
        double radius = Math.max(0.0, entityWidth * 0.5 - PlayerCarrySolver.FLOOR_PROBE_INSET);
        Vec localFeet = frame.local(feetWorld);
        for (int i = 0; i < 5; i++) {
            double ox = i == 0 ? 0.0 : (i <= 2 ? -radius : radius);
            double oz = i == 0 ? 0.0 : (i % 2 == 0 ? -radius : radius);
            Vec start = new Vec(localFeet.x() + ox, localFeet.y() + PlayerCarrySolver.FLOOR_PROBE_START_Y, localFeet.z() + oz);
            Vec end = new Vec(localFeet.x() + ox, localFeet.y() + PlayerCarrySolver.FLOOR_PROBE_END_Y, localFeet.z() + oz);
            AABB probeBox = new AABB(
                    new Vec(Math.min(start.x(), end.x()), Math.min(start.y(), end.y()), Math.min(start.z(), end.z())),
                    new Vec(Math.max(start.x(), end.x()), Math.max(start.y(), end.y()), Math.max(start.z(), end.z())));
            List<ConvexShape> hits = queryShapes(probeBox, scratch);
            for (int j = 0; j < hits.size(); j++) {
                Vec hitNormalLocal = hits.get(j).rayEntryNormal(start, end);
                if (hitNormalLocal != null) {
                    if (hitNormalLocal.y() > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y
                            || frame.rotateVectorToWorld(hitNormalLocal).y() > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Zero-allocation climbable ladder overlap check. */
    public boolean isClimbable(AABB localBox) {
        if (!hasClimbables || localBox == null) return false;
        double qMinX = Math.floor(localBox.min().x());
        double qMinY = Math.floor(localBox.min().y());
        double qMinZ = Math.floor(localBox.min().z());
        double qMaxX = Math.floor(localBox.max().x());
        double qMaxY = Math.floor(localBox.max().y());
        double qMaxZ = Math.floor(localBox.max().z());
        if (Double.isNaN(qMinX) || Double.isNaN(qMinY) || Double.isNaN(qMinZ)
                || Double.isNaN(qMaxX) || Double.isNaN(qMaxY) || Double.isNaN(qMaxZ)) {
            return false;
        }

        if (hasPackableClimbables
                && qMaxX >= climbMinX && qMinX <= climbMaxX
                && qMaxY >= climbMinY && qMinY <= climbMaxY
                && qMaxZ >= climbMinZ && qMinZ <= climbMaxZ) {
            int minX = (int) Math.max(qMinX, (double) climbMinX);
            int minY = (int) Math.max(qMinY, (double) climbMinY);
            int minZ = (int) Math.max(qMinZ, (double) climbMinZ);
            int maxX = (int) Math.min(qMaxX, (double) climbMaxX);
            int maxY = (int) Math.min(qMaxY, (double) climbMaxY);
            int maxZ = (int) Math.min(qMaxZ, (double) climbMaxZ);

            long spanX = (long) maxX - (long) minX + 1L;
            long spanY = (long) maxY - (long) minY + 1L;
            long spanZ = (long) maxZ - (long) minZ + 1L;
            int tableLen = climbableKeys.length;
            if (spanX > tableLen || spanY > tableLen || spanZ > tableLen
                    || spanX * spanY > tableLen || spanX * spanY * spanZ > tableLen) {
                for (long k : climbableKeys) {
                    if (k == EMPTY_KEY) continue;
                    int cx = unpackX(k);
                    int cy = unpackY(k);
                    int cz = unpackZ(k);
                    if (cx >= minX && cx <= maxX && cy >= minY && cy <= maxY && cz >= minZ && cz <= maxZ) {
                        return true;
                    }
                }
            } else {
                for (int x = minX; x <= maxX; x++) {
                    for (int y = minY; y <= maxY; y++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            if (containsClimbable(packCell(x, y, z))) return true;
                        }
                    }
                }
            }
        }

        for (Cell c : overflowClimbables) {
            if ((double) c.x() >= qMinX && (double) c.x() <= qMaxX
                    && (double) c.y() >= qMinY && (double) c.y() <= qMaxY
                    && (double) c.z() >= qMinZ && (double) c.z() <= qMaxZ) {
                return true;
            }
        }
        return false;
    }

    private int[] lookupBucket(long key) {
        int slot = mix(key) & gridMask;
        while (true) {
            long k = gridKeys[slot];
            if (k == key) return gridBuckets[slot];
            if (k == EMPTY_KEY) return null;
            slot = (slot + 1) & gridMask;
        }
    }

    private boolean containsClimbable(long key) {
        int slot = mix(key) & climbableMask;
        while (true) {
            long k = climbableKeys[slot];
            if (k == key) return true;
            if (k == EMPTY_KEY) return false;
            slot = (slot + 1) & climbableMask;
        }
    }

    // ---- Bake-time greedy collinear AABB merging (Z -> X -> Y) ----
    private static List<AABB> greedyMergeAabbs(List<AABB> input) {
        List<AABB> stepZ = mergeAlongAxis(input, 2);
        List<AABB> stepX = mergeAlongAxis(stepZ, 0);
        return mergeAlongAxis(stepX, 1);
    }

    private static List<AABB> mergeAlongAxis(List<AABB> boxes, int axis) {
        if (boxes.size() <= 1) return boxes;
        List<AABB> sorted = new ArrayList<>(boxes);
        sorted.sort(Comparator.comparingDouble((AABB b) -> keyA(b, axis))
                .thenComparingDouble(b -> keyB(b, axis))
                .thenComparingDouble(b -> keyC(b, axis))
                .thenComparingDouble(b -> keyD(b, axis))
                .thenComparingDouble(b -> minOf(b, axis)));
        List<AABB> out = new ArrayList<>(sorted.size());
        AABB cur = sorted.get(0);
        for (int i = 1; i < sorted.size(); i++) {
            AABB next = sorted.get(i);
            if (sameCrossSection(cur, next, axis)
                    && minOf(next, axis) <= maxOf(cur, axis) + MERGE_EPS
                    && maxOf(next, axis) >= maxOf(cur, axis) - MERGE_EPS) {
                cur = extendMax(cur, axis, Math.max(maxOf(cur, axis), maxOf(next, axis)));
            } else {
                out.add(cur);
                cur = next;
            }
        }
        out.add(cur);
        return out;
    }

    private static boolean sameCrossSection(AABB a, AABB b, int axis) {
        return Math.abs(keyA(a, axis) - keyA(b, axis)) <= MERGE_EPS
                && Math.abs(keyB(a, axis) - keyB(b, axis)) <= MERGE_EPS
                && Math.abs(keyC(a, axis) - keyC(b, axis)) <= MERGE_EPS
                && Math.abs(keyD(a, axis) - keyD(b, axis)) <= MERGE_EPS;
    }

    private static double keyA(AABB b, int axis) { return axis == 0 ? b.min().y() : b.min().x(); }
    private static double keyB(AABB b, int axis) { return axis == 0 ? b.max().y() : b.max().x(); }
    private static double keyC(AABB b, int axis) { return axis == 2 ? b.min().y() : b.min().z(); }
    private static double keyD(AABB b, int axis) { return axis == 2 ? b.max().y() : b.max().z(); }
    private static double minOf(AABB b, int axis) { return axis == 0 ? b.min().x() : (axis == 1 ? b.min().y() : b.min().z()); }
    private static double maxOf(AABB b, int axis) { return axis == 0 ? b.max().x() : (axis == 1 ? b.max().y() : b.max().z()); }

    private static AABB extendMax(AABB b, int axis, double newMax) {
        return switch (axis) {
            case 0 -> new AABB(b.min(), new Vec(newMax, b.max().y(), b.max().z()));
            case 1 -> new AABB(b.min(), new Vec(b.max().x(), newMax, b.max().z()));
            default -> new AABB(b.min(), new Vec(b.max().x(), b.max().y(), newMax));
        };
    }

    private static long packCell(int x, int y, int z) {
        long lx = (x + 0x100000L) & 0x1FFFFFL;
        long ly = (y + 0x100000L) & 0x1FFFFFL;
        long lz = (z + 0x100000L) & 0x1FFFFFL;
        return (lx << 42) | (ly << 21) | lz;
    }

    private static int unpackX(long key) {
        return (int) (((key >>> 42) & 0x1FFFFFL) - 0x100000L);
    }

    private static int unpackY(long key) {
        return (int) (((key >>> 21) & 0x1FFFFFL) - 0x100000L);
    }

    private static int unpackZ(long key) {
        return (int) ((key & 0x1FFFFFL) - 0x100000L);
    }

    private static int mix(long k) {
        k ^= (k >>> 33);
        k *= 0xff51afd7ed558ccdL;
        k ^= (k >>> 33);
        return (int) k;
    }

    private static boolean isFiniteBounds(AABB b) {
        return b != null
                && Double.isFinite(b.min().x()) && Double.isFinite(b.min().y()) && Double.isFinite(b.min().z())
                && Double.isFinite(b.max().x()) && Double.isFinite(b.max().y()) && Double.isFinite(b.max().z());
    }

    private static int tableCapacity(int entries) {
        int cap = 4;
        long min = Math.max(4L, (long) entries * 2L);
        while (cap < min && cap < (1 << 30)) cap <<= 1;
        return cap;
    }
}
