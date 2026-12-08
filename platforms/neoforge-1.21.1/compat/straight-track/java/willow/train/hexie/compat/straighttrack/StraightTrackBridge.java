package willow.train.hexie.compat.straighttrack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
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
        if (level == null || pos == null || axis == null || axis == Direction.Axis.Y) {
            return;
        }
        int crossCoord = axis == Direction.Axis.X ? pos.getZ() : pos.getX();
        rebuildChunkLineInternal(
                level, pos.getX() >> 4, pos.getZ() >> 4, axis, pos.getY(), crossCoord, pos, axis);
    }

    /**
     * Handles an in-place axis change (e.g. Harmony Wrench rotation {@code X <-> Z} or {@code /setblock}):
     * rebuilds both the previous axis line (excluding {@code pos}) and the new axis line (including {@code pos}).
     */
    public static void rotateBlock(
            ServerLevel level, BlockPos pos, Direction.Axis oldAxis, Direction.Axis newAxis) {
        if (level == null || pos == null || newAxis == null || newAxis == Direction.Axis.Y) {
            return;
        }
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        int y = pos.getY();
        if (oldAxis != null && oldAxis != Direction.Axis.Y && oldAxis != newAxis) {
            int oldCross = oldAxis == Direction.Axis.X ? pos.getZ() : pos.getX();
            rebuildChunkLineInternal(level, cx, cz, oldAxis, y, oldCross, pos, newAxis);
        }
        int newCross = newAxis == Direction.Axis.X ? pos.getZ() : pos.getX();
        rebuildChunkLineInternal(level, cx, cz, newAxis, y, newCross, pos, newAxis);
    }

    public static void removeBlock(ServerLevel level, BlockPos pos, Direction.Axis oldAxis) {
        if (level == null || pos == null || oldAxis == null || oldAxis == Direction.Axis.Y) {
            return;
        }
        int crossCoord = oldAxis == Direction.Axis.X ? pos.getZ() : pos.getX();
        rebuildChunkLineInternal(
                level, pos.getX() >> 4, pos.getZ() >> 4, oldAxis, pos.getY(), crossCoord, pos, null);
    }

    public static void removeBlock(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        int y = pos.getY();
        rebuildChunkLineInternal(level, cx, cz, Direction.Axis.X, y, pos.getZ(), pos, null);
        rebuildChunkLineInternal(level, cx, cz, Direction.Axis.Z, y, pos.getX(), pos, null);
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
        rebuildChunkLineInternal(level, chunkCoordX, chunkCoordZ, axis, y, crossCoord, null, null);
    }

    private static void rebuildChunkLineInternal(
            ServerLevel level,
            int chunkCoordX,
            int chunkCoordZ,
            Direction.Axis axis,
            int y,
            int crossCoord,
            BlockPos overridePos,
            Direction.Axis overrideAxis) {
        if (level == null || axis == null || axis == Direction.Axis.Y) {
            return;
        }
        boolean xAxis = axis == Direction.Axis.X;
        if (xAxis ? (crossCoord >> 4) != chunkCoordZ : (crossCoord >> 4) != chunkCoordX) {
            return;
        }
        if (!level.hasChunk(chunkCoordX, chunkCoordZ)) {
            return;
        }
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(level);
        if (net == null) {
            return;
        }
        ExternalTrackSink sink = NeoForgeHexieServerState.externalTrackSink(level);
        if (sink == null) {
            return;
        }

        int lineBase = (xAxis ? chunkCoordX : chunkCoordZ) << 4;
        int lineLimit = lineBase + 16;
        long chunkKey = RegionKey.chunkKey(chunkCoordX, chunkCoordZ);

        boolean[] present = new boolean[16];
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        boolean hasOverride = overridePos != null
                && overridePos.getY() == y
                && (xAxis ? overridePos.getZ() == crossCoord : overridePos.getX() == crossCoord);
        int overrideCoord = hasOverride ? (xAxis ? overridePos.getX() : overridePos.getZ()) : 0;

        for (int offset = 0; offset < 16; offset++) {
            int coord = lineBase + offset;
            if (hasOverride && coord == overrideCoord) {
                present[offset] = (overrideAxis == axis);
                continue;
            }
            if (xAxis) {
                cursor.set(coord, y, crossCoord);
            } else {
                cursor.set(crossCoord, y, coord);
            }
            BlockState state = level.getBlockState(cursor);
            present[offset] = state.getBlock() instanceof StraightTrackBlock
                    && state.getValue(StraightTrackBlock.AXIS) == axis;
        }

        Map<Long, EdgeGeometry> desiredById = new LinkedHashMap<>();
        int offset = 0;
        while (offset < 16) {
            if (!present[offset]) {
                offset++;
                continue;
            }
            int startOffset = offset;
            while (offset < 16 && present[offset]) {
                offset++;
            }
            int runStart = lineBase + startOffset;
            int runEndExclusive = lineBase + offset;
            long edgeId = packMacroEdgeId(xAxis, y, crossCoord, runStart, runEndExclusive);
            long fromNode = xAxis
                    ? packAxisNode(true, runStart, y, crossCoord)
                    : packAxisNode(false, crossCoord, y, runStart);
            long toNode = xAxis
                    ? packAxisNode(true, runEndExclusive, y, crossCoord)
                    : packAxisNode(false, crossCoord, y, runEndExclusive);
            List<Point3> samples = buildSamples(xAxis, y, crossCoord, runStart, runEndExclusive);
            long revision = net.hasEdge(edgeId)
                    ? net.graph().geometry(edgeId).geometryRevision() + 1L
                    : 1L;
            desiredById.put(edgeId, new EdgeGeometry(edgeId, fromNode, toNode, revision, samples));
        }

        Set<Long> chunkEdgeIds = net.graph().edgesInChunk(chunkKey);
        Map<Long, EdgeGeometry> existingLineById = new LinkedHashMap<>();
        for (long edgeId : chunkEdgeIds) {
            if (!net.hasEdge(edgeId)) {
                continue;
            }
            EdgeGeometry geom = net.graph().geometry(edgeId);
            if (belongsToStraightTrackLine(geom, xAxis, lineBase, lineLimit, y, crossCoord)) {
                existingLineById.put(edgeId, geom);
            }
        }

        Set<Long> removedIds = new LinkedHashSet<>();
        for (long existingId : existingLineById.keySet()) {
            if (!desiredById.containsKey(existingId)) {
                removedIds.add(existingId);
            }
        }

        List<RailwayGraph.TrackEdge> replacements = new ArrayList<>();
        Set<Long> chunkFootprint = Set.of(chunkKey);
        for (Map.Entry<Long, EdgeGeometry> entry : desiredById.entrySet()) {
            long edgeId = entry.getKey();
            EdgeGeometry desired = entry.getValue();
            EdgeGeometry existing = existingLineById.get(edgeId);
            if (existing != null && sameGeometry(existing, desired)) {
                continue;
            }
            replacements.add(new RailwayGraph.TrackEdge(desired, chunkFootprint));
        }

        if (replacements.isEmpty() && removedIds.isEmpty()) {
            return;
        }
        sink.editChunk(chunkKey, replacements, removedIds, Map.of());
    }

    private static List<Point3> buildSamples(
            boolean xAxis, int y, int crossCoord, int runStart, int runEndExclusive) {
        double railY = y + BogeyTuning.RAIL_SURFACE_HEIGHT;
        if (xAxis) {
            double zCenter = crossCoord + 0.5;
            return List.of(
                    new Point3(runStart, railY, zCenter),
                    new Point3(runEndExclusive, railY, zCenter));
        }
        double xCenter = crossCoord + 0.5;
        return List.of(
                new Point3(xCenter, railY, runStart),
                new Point3(xCenter, railY, runEndExclusive));
    }

    private static boolean belongsToStraightTrackLine(
            EdgeGeometry geometry,
            boolean xAxis,
            int lineBase,
            int lineLimit,
            int y,
            int crossCoord) {
        long fromNode = geometry.fromNode();
        long toNode = geometry.toNode();
        if (unpackIsXAxis(fromNode) != xAxis || unpackIsXAxis(toNode) != xAxis) {
            return false;
        }
        if (unpackNodeY(fromNode) != y || unpackNodeY(toNode) != y) {
            return false;
        }
        int runStart;
        int runEndExclusive;
        if (xAxis) {
            if (unpackNodeZ(fromNode) != crossCoord || unpackNodeZ(toNode) != crossCoord) {
                return false;
            }
            runStart = unpackNodeX(fromNode);
            runEndExclusive = unpackNodeX(toNode);
        } else {
            if (unpackNodeX(fromNode) != crossCoord || unpackNodeX(toNode) != crossCoord) {
                return false;
            }
            runStart = unpackNodeZ(fromNode);
            runEndExclusive = unpackNodeZ(toNode);
        }
        if (runStart < lineBase || runEndExclusive > lineLimit || runStart >= runEndExclusive) {
            return false;
        }
        long edgeId = geometry.edgeId();
        if (edgeId == packMacroEdgeId(xAxis, y, crossCoord, runStart, runEndExclusive)) {
            return true;
        }
        // Seamless cleanup of legacy 1-block micro-edges from pre-macro-edge saves:
        if (runEndExclusive == runStart + 1) {
            long legacyBlockId = xAxis
                    ? BlockPos.asLong(runStart, y, crossCoord)
                    : BlockPos.asLong(crossCoord, y, runStart);
            if (edgeId == legacyBlockId) {
                return geometry.samples().equals(buildSamples(xAxis, y, crossCoord, runStart, runEndExclusive));
            }
        }
        return false;
    }

    private static boolean sameGeometry(EdgeGeometry existing, EdgeGeometry desired) {
        return existing.fromNode() == desired.fromNode()
                && existing.toNode() == desired.toNode()
                && existing.samples().equals(desired.samples());
    }

    private static boolean unpackIsXAxis(long nodeId) {
        return nodeId < 0L;
    }

    private static int unpackNodeX(long nodeId) {
        return (int) ((nodeId << 1) >> 38);
    }

    private static int unpackNodeZ(long nodeId) {
        return (int) ((nodeId << 27) >> 38);
    }

    private static int unpackNodeY(long nodeId) {
        return (int) ((nodeId << 53) >> 53);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58_476D_1CE4_E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D0_49BB_1331_11EBL;
        return z ^ (z >>> 31);
    }
}
