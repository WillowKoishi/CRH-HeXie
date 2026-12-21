package willow.train.hexie.compat.straighttrack;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.spi.ExternalTrackSink;

/**
 * Pure SPI bridge translating placed/rotated/removed {@link StraightTrackBlock} cells into
 * chunk-aligned collinear macro-{@link RailwayGraph.TrackEdge} updates via {@link ExternalTrackSink}.
 *
 * <p>Contiguous same-axis runs within a 16-block chunk span merge into a single macro-edge with an
 * opaque, non-{@link BlockPos} 64-bit {@code edgeId} while preserving exact chunk-boundary node IDs
 * so adjacent chunks stitch with 0.0 m gap.</p>
 */
public final class StraightTrackBridge {
    private static final long MASK_26 = 0x3FFFFFFL;
    private static final long MASK_11 = 0x7FFL;

    private static final long MACRO_EDGE_TAG_MASK = 0xFF00_0000_0000_0000L;
    /**
     * Dedicated 8-bit namespace prefix ({@code 0x7E}) in bits 56..63. In {@link BlockPos#asLong()},
     * bits 56..63 hold the top 8 bits of signed 26-bit X, where {@code 0x7E} corresponds to
     * {@code X >= +33,030,144} (strictly outside Minecraft's +/-30,000,000 world border), ensuring
     * macro-edge IDs are strictly decoupled from and never collide with {@link BlockPos#asLong()}.
     */
    private static final long MACRO_EDGE_TAG = 0x7E00_0000_0000_0000L;
    private static final long MACRO_EDGE_SEED = 0x9E37_79B9_7F4A_7C15L ^ 0x4858_5354_5241_4947L;

    private StraightTrackBridge() {}

    /**
     * Packs an axis-disjoint 64-bit node ID: 1-bit axis flag (bit 63), 26-bit X (bits 37..62),
     * 26-bit Z (bits 11..36), and 11-bit Y (bits 0..10), ensuring perpendicular X/Z tracks never fuse.
     */
    public static long packAxisNode(boolean xAxis, int nx, int ny, int nz) {
        long axisBit = xAxis ? (1L << 63) : 0L;
        long xBits = ((long) nx & MASK_26) << 37;
        long zBits = ((long) nz & MASK_26) << 11;
        long yBits = ((long) ny) & MASK_11;
        return axisBit | xBits | zBits | yBits;
    }

    /**
     * Computes a deterministic, opaque 64-bit macro-edge ID tagged with {@link #MACRO_EDGE_TAG}
     * and strictly decoupled from {@link BlockPos#asLong()}.
     */
    public static long packMacroEdgeId(
            boolean xAxis, int y, int crossCoord, int runStart, int runEndExclusive) {
        long h = MACRO_EDGE_SEED;
        h = mix64(h ^ (xAxis ? 1L : 0L));
        h = mix64(h ^ Integer.toUnsignedLong(y));
        h = mix64(h ^ Integer.toUnsignedLong(crossCoord));
        h = mix64(h ^ Integer.toUnsignedLong(runStart));
        h = mix64(h ^ Integer.toUnsignedLong(runEndExclusive));
        return MACRO_EDGE_TAG | (h & ~MACRO_EDGE_TAG_MASK);
    }

    /** Returns {@code true} if {@code edgeId} carries this bridge's opaque macro-edge tag. */
    public static boolean isMacroEdgeId(long edgeId) {
        return (edgeId & MACRO_EDGE_TAG_MASK) == MACRO_EDGE_TAG;
    }

    public static void upsertBlock(ServerLevel level, BlockPos pos, Direction.Axis axis) {
        applyEdit(level, pos, axis, axis);
    }

    /** Rebuild both lines even if the level still reports the old state during a rotation. */
    public static void rotateBlock(
            ServerLevel level, BlockPos pos, Direction.Axis oldAxis, Direction.Axis newAxis) {
        if (!horizontal(newAxis)) return;
        if (oldAxis != newAxis) removeBlock(level, pos, oldAxis);
        upsertBlock(level, pos, newAxis);
    }

    public static void removeBlock(ServerLevel level, BlockPos pos, Direction.Axis oldAxis) {
        applyEdit(level, pos, oldAxis, null);
    }

    public static void removeBlock(ServerLevel level, BlockPos pos) {
        removeBlock(level, pos, Direction.Axis.X);
        removeBlock(level, pos, Direction.Axis.Z);
    }

    private static boolean horizontal(Direction.Axis axis) {
        return axis == Direction.Axis.X || axis == Direction.Axis.Z;
    }

    private static void applyEdit(ServerLevel level, BlockPos pos, Direction.Axis axis, Direction.Axis placed) {
        if (pos == null || !horizontal(axis)) return;
        int cross = axis == Direction.Axis.X ? pos.getZ() : pos.getX();
        rebuild(level, pos.getX() >> 4, pos.getZ() >> 4, axis, pos.getY(), cross, pos, placed);
    }

    /**
     * Scans the 16-block collinear line inside chunk {@code (chunkCoordX, chunkCoordZ)} for the given
     * {@code (axis, y, crossCoord)} and reconciles all maximal contiguous runs as single macro-edges.
     *
     * <ul>
     *   <li>For {@link Direction.Axis#X}: {@code crossCoord = z}, scans {@code x = cx*16 .. cx*16 + 15}.</li>
     *   <li>For {@link Direction.Axis#Z}: {@code crossCoord = x}, scans {@code z = cz*16 .. cz*16 + 15}.</li>
     * </ul>
     */
    public static void rebuildChunkLine(
            ServerLevel level,
            int chunkCoordX,
            int chunkCoordZ,
            Direction.Axis axis,
            int y,
            int crossCoord) {
        rebuild(level, chunkCoordX, chunkCoordZ, axis, y, crossCoord, null, null);
    }

    private static void rebuild(ServerLevel level, int cx, int cz, Direction.Axis axis, int y, int cross,
                                BlockPos edited, Direction.Axis placed) {
        if (level == null || !horizontal(axis)) return;
        boolean xAxis = axis == Direction.Axis.X;
        if ((cross >> 4) != (xAxis ? cz : cx) || !level.hasChunk(cx, cz)) return;
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(level);
        if (net == null) return;

        long chunk = RegionKey.chunkKey(cx, cz);
        ChunkLine line = new ChunkLine(axis, y, cross, (xAxis ? cx : cz) << 4);
        Set<Long> removed = new LinkedHashSet<>();
        for (long id : net.graph().edgesInChunk(chunk)) {
            if (line.owns(net.graph().geometry(id))) removed.add(id);
        }

        List<RailwayGraph.TrackEdge> replacements = new ArrayList<>();
        line.scan(level, edited, placed, (start, end) -> {
            long id = line.edgeId(start, end);
            EdgeGeometry previous = removed.remove(id) ? net.graph().geometry(id) : null;
            List<Point3> samples = line.samples(start, end);
            if (previous != null && !previous.hasCant() && previous.samples().equals(samples)) return;

            // RailwayGraph assigns the next revision when replacing or restoring a known id.
            EdgeGeometry next = new EdgeGeometry(id, line.node(start), line.node(end), 1L, samples);
            replacements.add(new RailwayGraph.TrackEdge(next, Set.of(chunk)));
        });
        if (replacements.isEmpty() && removed.isEmpty()) return;
        ExternalTrackSink sink = NeoForgeHexieServerState.externalTrackSink(level);
        if (sink != null) sink.editChunk(chunk, replacements, removed, Map.of());
    }

    /** All coordinates along a run are absolute. The end node lies just beyond its last block. */
    private record ChunkLine(Direction.Axis axis, int y, int cross, int base) {
        boolean alongX() {
            return axis == Direction.Axis.X;
        }

        void scan(ServerLevel level, BlockPos edited, Direction.Axis placed, RunConsumer runs) {
            var cursor = new BlockPos.MutableBlockPos();
            int start = base;
            int limit = base + 16;
            for (int coord = base; coord < limit; coord++) {
                cursor.set(alongX() ? coord : cross, y, alongX() ? cross : coord);
                if (cursor.equals(edited) ? placed == axis : matches(level.getBlockState(cursor))) continue;
                if (start < coord) runs.accept(start, coord);
                start = coord + 1;
            }
            if (start < limit) runs.accept(start, limit);
        }

        private boolean matches(BlockState state) {
            return state.getBlock() instanceof StraightTrackBlock && state.getValue(StraightTrackBlock.AXIS) == axis;
        }

        long edgeId(int start, int end) {
            return packMacroEdgeId(alongX(), y, cross, start, end);
        }

        long node(int coordinate) {
            return alongX() ? packAxisNode(true, coordinate, y, cross) : packAxisNode(false, cross, y, coordinate);
        }

        List<Point3> samples(int start, int end) {
            double height = y + BogeyTuning.RAIL_SURFACE_HEIGHT;
            double center = cross + 0.5;
            return alongX()
                    ? List.of(new Point3(start, height, center), new Point3(end, height, center))
                    : List.of(new Point3(center, height, start), new Point3(center, height, end));
        }

        boolean owns(EdgeGeometry geometry) {
            int start = coordinate(geometry.fromNode());
            int end = coordinate(geometry.toNode());
            if (start < base || end > base + 16 || start >= end) return false;
            if (geometry.fromNode() != node(start) || geometry.toNode() != node(end)) return false;
            if (geometry.edgeId() == edgeId(start, end)) return true;

            // Old saves used the block position. Require an exact match before retiring a legacy edge.
            if (end != start + 1) return false;
            long legacy = alongX() ? BlockPos.asLong(start, y, cross) : BlockPos.asLong(cross, y, start);
            return geometry.edgeId() == legacy && geometry.samples().equals(samples(start, end));
        }

        private int coordinate(long node) {
            // Sign-extend the 26-bit X or Z field from packAxisNode.
            return (int) ((node << (alongX() ? 1 : 27)) >> 38);
        }
    }

    @FunctionalInterface
    private interface RunConsumer {
        void accept(int start, int end);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58_476D_1CE4_E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D0_49BB_1331_11EBL;
        return z ^ (z >>> 31);
    }
}
