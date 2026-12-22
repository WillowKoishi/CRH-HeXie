package willow.train.hexie.compat.create.track;

import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;

/** Native callbacks only enqueue changes. Read the finished graphs on the server after train workers join. */
public final class CreateTrackChanges {
    private static Set<UUID> graphs = new HashSet<>();
    private static final Set<TrackBlockEntity> editedBlocks = new HashSet<>();
    private static Set<UUID> pointGraphs = new HashSet<>();
    private static Set<String> previewDimensions = new HashSet<>();
    private static Set<String> switchDimensions = new HashSet<>();

    private CreateTrackChanges() {}

    public static synchronized void graphChanged(TrackGraph graph) {
        graphs.add(graph.id);
    }

    public static void blockChanged(TrackBlockEntity block) {
        if (block.getLevel() instanceof ServerLevel) {
            synchronized (CreateTrackChanges.class) {
                editedBlocks.add(block);
            }
        }
    }

    static synchronized Set<UUID> takeGraphs() {
        if (!editedBlocks.isEmpty()) {
            for (var block : editedBlocks) {
                if (!block.isRemoved()) CreateTrackGraphBridge.refreshCurves(block, graphs);
            }
            editedBlocks.clear();
        }
        if (graphs.isEmpty()) return Set.of();
        var pending = graphs;
        graphs = new HashSet<>();
        return pending;
    }

    public static synchronized void pointsChanged(TrackGraph graph) {
        pointGraphs.add(graph.id);
    }

    static synchronized void tracksApplied(Set<UUID> edits, Set<UUID> neighbours) {
        pointGraphs.addAll(edits);
        pointGraphs.addAll(neighbours);
    }

    public static void facingChanged(TrackEdgePoint point) {
        // Adding the second signal on an existing edge does not pass its graph to the callback.
        if (point.edgeLocation == null) return;
        var a = point.edgeLocation.getFirst();
        var b = point.edgeLocation.getSecond();
        if (a == null || b == null || a.getDimension() == null) return;
        String dim = a.getDimension().location().toString();
        var owner = CreateTrackGraphBridge.lookupNode(dim, CreateTrackGraphBridge.nodeId(a)).orElse(null);
        for (; owner != null; owner = owner.next()) {
            if (owner.graph().getPoint(point.getType(), point.id) == point) {
                pointsChanged(owner.graph());
                break;
            }
        }
    }

    public static synchronized Set<UUID> takePointGraphs() {
        if (pointGraphs.isEmpty()) return Set.of();
        var pending = pointGraphs;
        pointGraphs = new HashSet<>();
        return pending;
    }

    public static synchronized void switchChanged(TrackEdgePoint point) {
        if (point.edgeLocation == null) return;
        var node = point.edgeLocation.getFirst();
        if (node == null || node.getDimension() == null) return;
        String dimension = node.getDimension().location().toString();
        switchDimensions.add(dimension);
        previewDimensions.add(dimension);
    }

    public static synchronized Set<String> takeSwitchDimensions() {
        if (switchDimensions.isEmpty()) return Set.of();
        var pending = switchDimensions;
        switchDimensions = new HashSet<>();
        return pending;
    }

    public static void previewChanged(TrackEdgePoint point) {
        if (point.edgeLocation == null) return;
        var node = point.edgeLocation.getFirst();
        if (node != null && node.getDimension() != null) previewChanged(node.getDimension().location().toString());
    }

    public static synchronized void previewChanged(String dimension) {
        previewDimensions.add(dimension);
    }

    public static synchronized Set<String> takePreviewDimensions() {
        if (previewDimensions.isEmpty()) return Set.of();
        var pending = previewDimensions;
        previewDimensions = new HashSet<>();
        return pending;
    }

    static synchronized void clear() {
        graphs.clear();
        editedBlocks.clear();
        pointGraphs.clear();
        previewDimensions.clear();
        switchDimensions.clear();
    }
}
