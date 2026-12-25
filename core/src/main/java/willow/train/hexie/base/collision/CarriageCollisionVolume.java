package willow.train.hexie.base.collision;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Immutable broad-phase collision data for one carriage body revision. Grid cells store
 * shape indices in contact order. Large queries and shapes bypass the spatial index.
 */
public final class CarriageCollisionVolume {
    private static final double MERGE_EPS = 1.0e-6;
    private static final long EMPTY_KEY = Long.MIN_VALUE;
    private static final int MIN_PACKABLE_COORD = -0x100000;
    private static final int MAX_PACKABLE_COORD = 0xFFFFF;

    // Bound grid memory without dropping geometry outside the normal carriage envelope.
    private static final int MAX_CELLS_PER_SHAPE = 16_384;
    private static final int MAX_TOTAL_GRID_INSERTIONS = 262_144;
    public static final CarriageCollisionVolume EMPTY = build(0L, List.of(), Set.of());

    /** Reusable per-thread scratch container avoiding ArrayList/HashSet/double[] allocations in hot loops. */
    public static final class QueryScratch {
        final List<ConvexShape> candidates = new ArrayList<>(32);
        final ConvexShape.SatScratch sat = new ConvexShape.SatScratch();
        final CarriageSlideSolver slides = new CarriageSlideSolver(candidates, sat);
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
    private final ShapeIndex grid;
    private final Climbables ladders;
    private final AABB localEnvelope;
    private final Vec localCenter;
    private final double boundingRadius;

    private CarriageCollisionVolume(long revision, ConvexShape[] shapes, Set<Cell> climbableCells) {
        this.contentRevision = revision;
        this.shapes = shapes;
        grid = ShapeIndex.build(shapes);
        ladders = Climbables.build(climbableCells);
        localEnvelope = envelope(shapes);
        if (localEnvelope == null) {
            localCenter = Vec.ZERO;
            boundingRadius = 0;
        } else {
            localCenter = localEnvelope.min().add(localEnvelope.max()).scale(0.5);
            boundingRadius = localEnvelope.max().subtract(localEnvelope.min()).scale(0.5).length();
        }
    }

    public static CarriageCollisionVolume build(long contentRevision, List<ConvexShape> rawShapes,
                                                Set<Cell> climbableCells) {
        List<AABB> boxes = new ArrayList<>();
        List<ConvexShape> merged = new ArrayList<>();
        if (rawShapes != null) {
            for (ConvexShape shape : rawShapes) {
                if (shape == null || !isFiniteBounds(shape.localBounds())) continue;
                if (shape.isAxisAlignedBox()) boxes.add(shape.localBounds());
                else merged.add(shape);
            }
        }
        for (AABB box : greedyMergeAabbs(boxes)) merged.add(ConvexShape.OrientedBox.fromAabb(box));
        return new CarriageCollisionVolume(contentRevision, merged.toArray(ConvexShape[]::new), climbableCells);
    }

    private static AABB envelope(ConvexShape[] shapes) {
        if (shapes.length == 0) return null;
        AABB first = shapes[0].localBounds();
        double x0 = first.minX(), y0 = first.minY(), z0 = first.minZ();
        double x1 = first.maxX(), y1 = first.maxY(), z1 = first.maxZ();
        for (int i = 1; i < shapes.length; i++) {
            AABB b = shapes[i].localBounds();
            x0 = Math.min(x0, b.minX());
            y0 = Math.min(y0, b.minY());
            z0 = Math.min(z0, b.minZ());
            x1 = Math.max(x1, b.maxX());
            y1 = Math.max(y1, b.maxY());
            z1 = Math.max(z1, b.maxZ());
        }
        return new AABB(x0, y0, z0, x1, y1, z1);
    }

    /** Inclusive cell bounds. Unpackable geometry is never clamped into this range. */
    private record Range(int x0, int y0, int z0, int x1, int y1, int z1) {
        static final Range EMPTY = new Range(0, 0, 0, -1, -1, -1);

        boolean empty() { return x0 > x1 || y0 > y1 || z0 > z1; }

        boolean packable() {
            return x0 >= MIN_PACKABLE_COORD && y0 >= MIN_PACKABLE_COORD && z0 >= MIN_PACKABLE_COORD
                    && x1 <= MAX_PACKABLE_COORD && y1 <= MAX_PACKABLE_COORD && z1 <= MAX_PACKABLE_COORD;
        }

        static Range covering(AABB box) {
            return new Range(floor(box.minX()), floor(box.minY()), floor(box.minZ()),
                    floor(box.maxX()), floor(box.maxY()), floor(box.maxZ()));
        }

        private static int floor(double value) {
            return (int) Math.floor(value);
        }

        Range union(Range next) {
            if (empty()) return next;
            return new Range(Math.min(x0, next.x0), Math.min(y0, next.y0), Math.min(z0, next.z0),
                    Math.max(x1, next.x1), Math.max(y1, next.y1), Math.max(z1, next.z1));
        }

        Range clip(AABB box) {
            return new Range(Math.max(x0, floor(box.minX())), Math.max(y0, floor(box.minY())), Math.max(z0, floor(box.minZ())),
                    Math.min(x1, floor(box.maxX())), Math.min(y1, floor(box.maxY())), Math.min(z1, floor(box.maxZ())));
        }

        // Only called on packable ranges. Even there, the full 21-bit cube is one past Long.MAX_VALUE.
        int countUpTo(int limit) {
            if (empty()) return 0;
            long xy = (x1 - x0 + 1L) * (y1 - y0 + 1L);
            if (xy > limit) return -1;
            long count = xy * (z1 - z0 + 1L);
            return count > limit ? -1 : (int) count;
        }
    }

    private static final class Cells {
        final long[] keys;
        final int mask;

        Cells(int maximumSize) {
            keys = new long[tableCapacity(maximumSize)];
            Arrays.fill(keys, EMPTY_KEY);
            mask = keys.length - 1;
        }

        int slot(long key) {
            int i = mix(key) & mask;
            while (keys[i] != EMPTY_KEY && keys[i] != key) i = (i + 1) & mask;
            return i;
        }

        int add(long key) {
            int i = slot(key);
            keys[i] = key;
            return i;
        }
    }

    /** Each occupied cell owns a contiguous slice of shape ids. Oversized spans are scanned separately. */
    private record ShapeIndex(Range bounds, Cells cells, int[] offsets, int[] indices, int[] overflow) {
        static ShapeIndex build(ConvexShape[] shapes) {
            Range[] ranges = new Range[shapes.length];
            Range bounds = Range.EMPTY;
            int total = 0, skipped = 0;
            for (int i = 0; i < shapes.length; i++) {
                Range range = Range.covering(shapes[i].localBounds());
                int budget = Math.min(MAX_CELLS_PER_SHAPE, MAX_TOTAL_GRID_INSERTIONS - total);
                int count = range.packable() ? range.countUpTo(budget) : -1;
                if (count < 0) {
                    skipped++;
                } else {
                    ranges[i] = range;
                    bounds = bounds.union(range);
                    total += count;
                }
            }

            int distinctLimit = bounds.countUpTo(total);
            Cells cells = new Cells(distinctLimit < 0 ? total : distinctLimit);
            int[] offsets = new int[cells.keys.length + 1];
            int[] overflow = new int[skipped];
            int next = 0;
            for (int i = 0; i < ranges.length; i++) {
                Range r = ranges[i];
                if (r == null) {
                    overflow[next++] = i;
                    continue;
                }
                for (int x = r.x0; x <= r.x1; x++) {
                    for (int y = r.y0; y <= r.y1; y++) {
                        for (int z = r.z0; z <= r.z1; z++) {
                            offsets[cells.add(packCell(x, y, z))]++;
                        }
                    }
                }
            }
            // Prefix sums give the end of each slice. Filling backwards leaves its start in
            // offsets and retains the original shape order for the collision solver.
            for (int i = 1; i < offsets.length; i++) offsets[i] += offsets[i - 1];
            int[] indices = new int[total];
            for (int i = ranges.length - 1; i >= 0; i--) {
                Range r = ranges[i];
                if (r == null) continue;
                for (int x = r.x0; x <= r.x1; x++) {
                    for (int y = r.y0; y <= r.y1; y++) {
                        for (int z = r.z0; z <= r.z1; z++) {
                            indices[--offsets[cells.slot(packCell(x, y, z))]] = i;
                        }
                    }
                }
            }
            return new ShapeIndex(bounds, cells, offsets, indices, overflow);
        }
    }

    private record Climbables(Range bounds, Cells cells, Cell[] overflow) {
        private static final Climbables NONE = new Climbables(Range.EMPTY, new Cells(0), new Cell[0]);

        static Climbables build(Set<Cell> ladders) {
            if (ladders == null || ladders.isEmpty()) return NONE;
            Cells cells = new Cells(ladders.size());
            Range bounds = Range.EMPTY;
            List<Cell> overflow = new ArrayList<>();
            for (Cell c : ladders) {
                if (c == null) continue;
                Range cell = new Range(c.x(), c.y(), c.z(), c.x(), c.y(), c.z());
                if (cell.packable()) {
                    bounds = bounds.union(cell);
                    cells.add(packCell(c.x(), c.y(), c.z()));
                } else {
                    overflow.add(c);
                }
            }
            return bounds.empty() && overflow.isEmpty() ? NONE : new Climbables(bounds, cells, overflow.toArray(Cell[]::new));
        }

        boolean intersects(AABB box) {
            if (this == NONE || box == null) return false;
            if (indexedHit(box)) return true;
            // Compare in double precision. Values outside the int domain must not alias MAX_VALUE or MIN_VALUE.
            for (Cell c : overflow) {
                if (covers(box, c.x(), c.y(), c.z())) return true;
            }
            return false;
        }

        private boolean indexedHit(AABB box) {
            Range r = bounds.clip(box);
            if (r.empty()) return false;
            if (r.countUpTo(cells.keys.length) < 0) return scan(box);
            for (int x = r.x0; x <= r.x1; x++) {
                for (int y = r.y0; y <= r.y1; y++) {
                    for (int z = r.z0; z <= r.z1; z++) {
                        if (cells.keys[cells.slot(packCell(x, y, z))] != EMPTY_KEY) return true;
                    }
                }
            }
            return false;
        }

        private boolean scan(AABB box) {
            for (long key : cells.keys) {
                if (key != EMPTY_KEY && covers(box, unpackX(key), unpackY(key), unpackZ(key))) return true;
            }
            return false;
        }

        private static boolean covers(AABB box, int x, int y, int z) {
            return x >= Math.floor(box.minX()) && x <= box.maxX()
                    && y >= Math.floor(box.minY()) && y <= box.maxY()
                    && z >= Math.floor(box.minZ()) && z <= box.maxZ();
        }
    }

    public long contentRevision() { return contentRevision; }
    public int shapeCount() { return shapes.length; }
    public AABB localEnvelope() { return localEnvelope; }
    public Vec localCenter() { return localCenter; }
    public double boundingRadius() { return boundingRadius; }
    public boolean isEmpty() { return shapes.length == 0 && !hasClimbableCells(); }
    public boolean hasClimbableCells() { return ladders != Climbables.NONE; }
    public boolean isClimbable(AABB localBox) { return ladders.intersects(localBox); }

    /** The returned candidate list belongs to scratch and is reused on the next query. */
    public List<ConvexShape> queryShapes(AABB localQuery, QueryScratch scratch) {
        var out = scratch.candidates;
        out.clear();
        if (localEnvelope == null || localQuery == null || !localQuery.intersects(localEnvelope)) return out;
        Range r = grid.bounds.clip(localQuery);
        if (r.countUpTo(shapes.length) < 0) {
            for (ConvexShape shape : shapes) {
                if (shape.localBounds().intersects(localQuery)) out.add(shape);
            }
            return out;
        }
        if (!r.empty()) {
            scratch.ensureStampCapacity(shapes.length);
            int stamp = scratch.nextStamp();
            for (int x = r.x0; x <= r.x1; x++) {
                for (int y = r.y0; y <= r.y1; y++) {
                    for (int z = r.z0; z <= r.z1; z++) {
                        int slot = grid.cells.slot(packCell(x, y, z));
                        for (int i = grid.offsets[slot], end = grid.offsets[slot + 1]; i < end; i++) {
                            int id = grid.indices[i];
                            if (scratch.visitStamp[id] == stamp) continue;
                            scratch.visitStamp[id] = stamp;
                            if (shapes[id].localBounds().intersects(localQuery)) out.add(shapes[id]);
                        }
                    }
                }
            }
        }
        for (int id : grid.overflow) {
            if (shapes[id].localBounds().intersects(localQuery)) out.add(shapes[id]);
        }
        return out;
    }

    /** Convenience allocating query for tests and low-frequency callers. */
    public List<ConvexShape> queryShapes(AABB localQuery) {
        return List.copyOf(queryShapes(localQuery, new QueryScratch()));
    }

    /** Exact SAT touch check between a world-space entity box and cached arbitrary-angle carriage shapes. */
    public boolean touches(AABB worldBounds, SupportFrame frame, QueryScratch scratch) {
        if (localEnvelope == null) return false;
        ConvexShape.OrientedBox body = ConvexShape.OrientedBox.fromWorldAabbInFrame(
                worldBounds, frame, PlayerCarrySolver.CARRIAGE_TOUCH_INFLATE);
        List<ConvexShape> hits = queryShapes(body.localBounds(), scratch);
        scratch.sat.start(body);
        for (int i = 0; i < hits.size(); i++) {
            if (scratch.sat.overlap(hits.get(i))) return true;
        }
        return false;
    }

    /**
     * Check the space a player needs to rise from the low pose, keeping the feet fixed.
     * Sweeping the low box upward covers just the new space. Contacts already beside the
     * player or under the feet must not force the player to crawl.
     */
    public boolean blocksHeadroom(AABB pose, double lowHeight, SupportFrame frame, QueryScratch scratch) {
        double rise = pose.maxY() - pose.minY() - lowHeight;
        if (rise <= 0 || localEnvelope == null) return false;
        AABB low = new AABB(pose.minX(), pose.minY(), pose.minZ(),
                pose.maxX(), pose.minY() + lowHeight, pose.maxZ());
        ConvexShape.OrientedBox body = ConvexShape.OrientedBox.fromWorldAabbInFrame(low, frame);
        Vec lift = new Vec(frame.x().y() * rise, frame.y().y() * rise, frame.z().y() * rise);
        List<ConvexShape> hits = queryShapes(AabbCollisionSolver.expandTowards(body.localBounds(), lift), scratch);
        scratch.sat.start(body);
        for (int i = 0; i < hits.size(); i++) {
            if (scratch.sat.sweep(lift.x(), lift.y(), lift.z(), hits.get(i))) return true;
        }
        return false;
    }

    /** Five-point feet floor probe against arbitrary-shape, arbitrary-angle {@link ConvexShape}s. */
    public boolean hasFloor(Vec feetWorld, double entityWidth, SupportFrame frame, QueryScratch scratch) {
        if (localEnvelope == null) return false;
        return hasLocalFloor(frame.local(feetWorld), entityWidth, frame, scratch);
    }

    /** Width zero probes the exact anchor, used to resolve competing world and carriage floors. */
    public boolean hasLocalFloor(Vec localFeet, double entityWidth, SupportFrame frame, QueryScratch scratch) {
        if (localEnvelope == null) return false;
        double radius = PlayerCarrySolver.floorProbeRadius(entityWidth);
        int count = radius == 0 ? 1 : PlayerCarrySolver.FLOOR_PROBE_COUNT;
        for (int i = 0; i < count; i++) {
            AABB ray = PlayerCarrySolver.floorProbe(localFeet, radius, i);
            List<ConvexShape> hits = queryShapes(ray, scratch);
            for (int j = 0; j < hits.size(); j++) {
                Vec normal = hits.get(j).rayEntryNormal(ray.max(), ray.min());
                if (normal != null && (normal.y() > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y
                        || frame.rotateVectorToWorld(normal).y() > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y)) return true;
            }
        }
        return false;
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
        Comparator<AABB> profile = Comparator.comparingDouble((AABB b) -> keyA(b, axis))
                .thenComparingDouble(b -> keyB(b, axis))
                .thenComparingDouble(b -> keyC(b, axis))
                .thenComparingDouble(b -> keyD(b, axis));
        sorted.sort(profile.thenComparingDouble(b -> minOf(b, axis)));
        List<AABB> out = new ArrayList<>(sorted.size());
        AABB cur = sorted.get(0);
        for (int i = 1; i < sorted.size(); i++) {
            AABB next = sorted.get(i);
            // Only identical profiles share the sort order along the merge axis. Treating a
            // slightly inset box as identical could discard the entire leading end of it.
            if (profile.compare(cur, next) == 0 && minOf(next, axis) <= maxOf(cur, axis) + MERGE_EPS) {
                if (maxOf(next, axis) > maxOf(cur, axis)) cur = extendMax(cur, axis, maxOf(next, axis));
            } else {
                out.add(cur);
                cur = next;
            }
        }
        out.add(cur);
        return out;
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
