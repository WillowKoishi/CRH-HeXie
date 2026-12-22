package willow.train.hexie.compat.create.track;

import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.track.BezierConnection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The track block and the graph deserialize separate copies of the same curve. */
final class CreateCurveOverrides {
    private static final Map<BezierConnection, BezierConnection> EDITS = new ConcurrentHashMap<>();

    private CreateCurveOverrides() {}

    static BezierConnection curve(TrackEdge edge) {
        BezierConnection original = edge.getTurn();
        return EDITS.getOrDefault(original, original);
    }

    static void replace(BezierConnection original, BezierConnection edited) {
        EDITS.put(original, edited);
    }

    static void forget(BezierConnection original) {
        EDITS.remove(original);
    }

    static void clear() {
        EDITS.clear();
    }
}
