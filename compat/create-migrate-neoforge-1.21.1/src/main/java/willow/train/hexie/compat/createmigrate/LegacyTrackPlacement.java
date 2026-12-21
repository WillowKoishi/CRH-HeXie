package willow.train.hexie.compat.createmigrate;

import com.simibubi.create.content.trains.RailwaySavedData;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.compat.create.track.CreateTrackGeometry;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.LegacySavedRoute;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;

/** A saved route takes priority. Without one, use the original wheel edge before searching nearby rails. */
record LegacyTrackPlacement(
        String dimensionId,
        RouteBinding savedRoute,
        DirectedEdge edge,
        double bogeyMidpointDistanceMeters,
        Point3 fallbackWorldPos) {

    // CreateRoutePersistence saved the ordered nodes of the original route. Route.Origin was
    // an assembly seed, not an offset to add to the saved bogey distances.
    static RouteBinding readRoute(LegacySavedRoute route, RailwaySavedData data, String fallbackDim) {
        String dim = route.dimensionId() == null || route.dimensionId().isBlank() ? fallbackDim : route.dimensionId();
        var graphs = route.graphIds().stream().map(data.getTrackNetworks()::get).toList();
        var graph = RailxCompat.savedGraph(graphs);
        List<TrackNodeLocation> locations = route.locations(dim);
        var segments = new ArrayList<TrackRoute.DirectedSegment>(locations.size() - 1);
        var edges = new ArrayList<DirectedEdge>(locations.size() - 1);
        var from = graph.locateNode(locations.getFirst());
        for (int i = 1; i < locations.size(); i++) {
            var to = graph.locateNode(locations.get(i));
            var directed = CreateTrackGraphBridge.directedEdge(dim, locations.get(i - 1), locations.get(i));
            edges.add(directed);
            var edge = graph.getConnectionsFrom(from).get(to);
            var opposite = graph.getConnectionsFrom(to).get(from);
            // Match the old BoundGeometry: both directions measure the rendered primary curve.
            boolean reverse = edge.isTurn() && opposite.isTurn() && edge.getTurn().primary != opposite.getTurn().primary
                    ? opposite.getTurn().primary
                    : directed.direction() == Direction.BACKWARD;
            var geometry = new CreateTrackGeometry(graph, reverse ? opposite : edge);
            segments.add(new TrackRoute.DirectedSegment(geometry.sectionGeometry(), reverse));
            from = to;
        }
        return new RouteBinding(dim, TrackRoute.directed(segments), edges, NeoForgeHexieServerState.trackNetwork(dim));
    }

    static LegacyTrackPlacement resolve(TrackGraph graph, Carriage anchor, Carriage adjacentRear,
                                        String fallbackDim, boolean flip) {
        if (anchor == null) return new LegacyTrackPlacement(fallbackDim, null, null, 0, null);
        var bogey = anchor.leadingBogey();
        TravellingPoint point = anchor.getLeadingPoint();
        if (point == null && bogey != null) point = bogey.trailing();
        String dim = dimension(bogey, point, fallbackDim);

        var wheels = BogeyPositions.of(graph, anchor);
        Point3 center = wheels.center();
        if (center == null) {
            var entity = anchor.anyAvailableEntity();
            if (entity != null) center = new Point3(entity.getX(), entity.getY(), entity.getZ());
        }
        // On a hairpin the tail of a long train can be in front of its head. Use at most the next car.
        Point3 heading = wheels.heading(flip);
        if (heading == null && center != null && adjacentRear != null) {
            heading = heading(center, BogeyPositions.of(graph, adjacentRear).center(), 0.25);
        }
        var net = NeoForgeHexieServerState.trackNetwork(dim);
        if (net != null) {
            double halfSpan = anchor.isOnTwoBogeys() ? anchor.bogeySpacing * 0.5 : 0.0;
            var exact = onWheelEdge(net, graph, dim, point, bogey, heading, flip, halfSpan, center);
            if (exact != null) return exact;

            Point3 probe = wheels.lead != null ? wheels.lead : center;
            if (probe != null) {
                var nearest = net.findNearestEdge(probe, 4.0, heading).orElse(null);
                if (nearest != null) {
                    double offset = nearest.arcOffsetMeters();
                    if (wheels.lead != null && wheels.trail != null) offset += flip ? halfSpan : -halfSpan;
                    return new LegacyTrackPlacement(dim, null, nearest.edge(), offset, center);
                }
            }
        }
        return new LegacyTrackPlacement(dim, null, null, 0.0, center);
    }

    private static String dimension(CarriageBogey bogey, TravellingPoint point, String fallback) {
        var dim = bogey == null ? null : bogey.getDimension();
        if (dim == null && point != null && point.node1 != null && point.node1.getLocation() != null) {
            dim = point.node1.getLocation().dimension;
        }
        return dim == null ? fallback : dim.location().toString();
    }

    private static LegacyTrackPlacement onWheelEdge(
            TrackNetwork net, TrackGraph graph, String dim, TravellingPoint wheel, CarriageBogey bogey,
            Point3 heading, boolean flip, double halfSpan, Point3 center) {
        if (wheel == null || wheel.node1 == null || wheel.node2 == null) return null;
        var from = wheel.node1.getLocation();
        var to = wheel.node2.getLocation();
        long id = CreateTrackGraphBridge.edgeId(dim, from, to);
        if (!net.hasEdge(id)) return null;
        var geometry = net.graph().geometry(id);
        long first = CreateTrackGraphBridge.nodeId(from);
        long second = CreateTrackGraphBridge.nodeId(to);
        Direction direction;
        if (geometry.fromNode() == first && geometry.toNode() == second) direction = Direction.FORWARD;
        else if (geometry.fromNode() == second && geometry.toNode() == first) direction = Direction.BACKWARD;
        else return null;

        var curve = net.arcLength(id).table();
        double length = curve.lengthM();
        double distance = Math.clamp(wheel.position, 0.0, length);
        // Only clamp the wheel. The car midpoint can be on the preceding edge at a joint.
        double offset = bogeyCenter(graph, wheel, bogey.trailing(), distance, length) - halfSpan;
        if (heading != null) {
            double station = direction == Direction.FORWARD ? distance : length - distance;
            flip = curve.sampleFrame(station, direction).tangent().dot(heading) < 0;
        }
        var edge = new DirectedEdge(id, direction);
        return new LegacyTrackPlacement(dim, null, flip ? edge.reverse() : edge, flip ? length - offset : offset, center);
    }

    private static double bogeyCenter(TrackGraph graph, TravellingPoint lead, TravellingPoint trail,
                                      double distance, double length) {
        if (trail == null || lead == trail) return distance;
        if (lead.node1.equals(trail.node1) && lead.node2.equals(trail.node2)) {
            return (distance + Math.clamp(trail.position, 0.0, length)) * 0.5;
        }
        var a = wheelPosition(graph, lead);
        var b = wheelPosition(graph, trail);
        return a == null || b == null ? distance : distance - a.minus(b).length() * 0.5;
    }

    static DerailState.DerailedPose derailedPose(TrackGraph graph, Carriage car, boolean flip) {
        var wheels = BogeyPositions.of(graph, car);
        Point3 center = wheels.center();
        double yaw = 0.0;
        if (wheels.lead != null && wheels.trail != null) {
            Point3 d = flip ? wheels.trail.minus(wheels.lead) : wheels.lead.minus(wheels.trail);
            if (d.x() * d.x() + d.z() * d.z() > 1e-4) yaw = Math.atan2(-d.x(), -d.z());
        }
        if (center == null) {
            var entity = car.anyAvailableEntity();
            if (entity == null) return null;
            center = new Point3(entity.getX(), entity.getY(), entity.getZ());
            yaw = Math.toRadians(-entity.yaw);
        }
        if (Math.abs(center.x()) + Math.abs(center.y()) + Math.abs(center.z()) <= 1e-4) return null;
        return new DerailState.DerailedPose(center, yaw, 0.0, 0.0, 0.0);
    }

    private record BogeyPositions(Point3 lead, Point3 trail) {
        static BogeyPositions of(TrackGraph graph, Carriage car) {
            return new BogeyPositions(bogeyPosition(graph, car.leadingBogey()),
                    car.isOnTwoBogeys() ? bogeyPosition(graph, car.trailingBogey()) : null);
        }

        Point3 center() {
            return midpoint(lead, trail);
        }

        Point3 heading(boolean flip) {
            return flip ? LegacyTrackPlacement.heading(trail, lead, 0.04) : LegacyTrackPlacement.heading(lead, trail, 0.04);
        }
    }

    private static Point3 heading(Point3 front, Point3 rear, double minLengthSquared) {
        if (front == null || rear == null) return null;
        var delta = front.minus(rear);
        return delta.lengthSquared() > minLengthSquared ? delta : null;
    }

    private static Point3 midpoint(Point3 a, Point3 b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.plus(b).scale(0.5);
    }

    private static Point3 bogeyPosition(TrackGraph graph, CarriageBogey bogey) {
        if (bogey == null) return null;
        // Carriage.read leaves carriage.train unset. getAnchorPosition() dereferences train.graph.
        return midpoint(wheelPosition(graph, bogey.leading()), wheelPosition(graph, bogey.trailing()));
    }

    private static Point3 wheelPosition(TrackGraph graph, TravellingPoint wheel) {
        if (graph == null || wheel == null || wheel.edge == null || wheel.node1 == null || wheel.node2 == null) return null;
        Vec3 pos = wheel.getPosition(graph);
        return pos == null ? null : new Point3(pos.x, pos.y, pos.z);
    }
}
