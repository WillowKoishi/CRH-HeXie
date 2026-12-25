package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.feedback.ConsistMotionStep.BogeyTrackSample;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.graph.TrackNetwork;

/** The graph, endpoints and position must describe the same directed Create edge. */
record ShadowTrackPoint(TrackGraph graph, TrackNode from, TrackNode to, TrackEdge edge, double position) {
    static TravellingPoint initial(String dim, RouteBinding route, double distance) {
        if (route == null) return new TravellingPoint(); // Local assembly, no Create graph.
        var pos = route.locateEdge(distance);
        var point = locate(dim, route.network(), pos.edgeId(), pos.edgeArcLengthM(), pos.direction());
        return point == null ? null
                : RailxCompat.createPoint(point.graph, point.from, point.to, point.edge, point.position, false);
    }

    static ShadowTrackPoint sample(String dim, TrackNetwork network, BogeyTrackSample sample) {
        return sample == null ? null
                : locate(dim, network, sample.edgeId(), sample.edgeArcLengthM(), sample.edgeDirection());
    }

    private static ShadowTrackPoint locate(String dim, TrackNetwork network, long id, double arc, Direction direction) {
        var ref = CreateTrackGraphBridge.lookupEdge(dim, id).orElse(null);
        if (ref == null) return null;
        boolean forward = direction == Direction.FORWARD;
        TrackNode from = forward ? ref.from() : ref.to();
        TrackNode to = forward ? ref.to() : ref.from();
        TrackEdge edge = CreateWaypointSupport.edgeBetween(ref.graph(), from, to);
        if (edge == null) {
            // Only the published direction may be available during a graph refresh. If both
            // disappeared, the batched bridge still has a stale edge. Keep the live carriage
            // until the simulation resolves the replacement or reports derailment.
            forward = !ref.edgeInverted();
            from = forward ? ref.from() : ref.to();
            to = forward ? ref.to() : ref.from();
            edge = CreateWaypointSupport.edgeBetween(ref.graph(), from, to);
            if (edge == null) return null;
        }
        var table = network != null && network.hasEdge(id) ? network.arcLength(id).table() : null;
        double length = table == null ? ref.edge().getLength() : table.lengthM();
        double fraction = table != null && ref.edge().isTurn() ? table.sampleFractionAtDistance(arc)
                : Math.clamp(arc / length, 0.0, 1.0);
        double position = (forward ? fraction : 1.0 - fraction) * edge.getLength();
        return new ShadowTrackPoint(ref.graph(), from, to, edge, position);
    }

    void snap(CarriageBogey bogey, Set<UUID> occupied) {
        // Both Create wheel points represent the same HeXie bogey centre.
        update(bogey.leading());
        update(bogey.trailing());
        var data = edge.getEdgeData();
        if (data == null) return;
        UUID group = data.getGroupAtPosition(graph, position);
        if (group == null) group = data.getEffectiveEdgeGroupId(graph);
        if (group != null) occupied.add(group);
    }

    private void update(TravellingPoint point) {
        point.node1 = from;
        point.node2 = to;
        point.edge = edge;
        point.position = position;
        RailxCompat.setDestinationGraph(point, graph);
    }
}
