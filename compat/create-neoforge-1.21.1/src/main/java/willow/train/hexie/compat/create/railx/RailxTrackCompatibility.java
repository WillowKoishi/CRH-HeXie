package willow.train.hexie.compat.create.railx;

import com.lhwdev.minecraft.railx.common.carriageTilt.DimensionalCarriageEntityWithTilt;
import com.lhwdev.minecraft.railx.flexiTrack.FlexiDirection;
import com.lhwdev.minecraft.railx.flexiTrack.rotate.RotationUtils;
import com.lhwdev.minecraft.railx.splitGraph.AllConnectedTrackGraphs;
import com.lhwdev.minecraft.railx.splitGraph.CarriageSyncDataForSplit;
import com.lhwdev.minecraft.railx.splitGraph.MergedTrackGraph;
import com.lhwdev.minecraft.railx.splitGraph.MergedTrackGraphBase;
import com.lhwdev.minecraft.railx.splitGraph.MergedTrackGraphImpl;
import com.lhwdev.minecraft.railx.splitGraph.MovingTravellingPoint;
import com.lhwdev.minecraft.railx.splitGraph.SplittingTrackNode;
import com.lhwdev.minecraft.railx.splitGraph.TrainForSplit;
import com.lhwdev.minecraft.railx.splitGraph.TravelingPointSplitUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageSyncData;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import willow.train.hexie.compat.create.track.TrackRailSurface;

/**
 * Loaded ONLY after {@link RailxCompat#isLoaded()} confirms RailX is present.
 * Bridges RailX flexible track geometry, cant/tilt, and SplitGraph ownership into V3's Create compat
 * without invoking Create or RailX train physics.
 */
final class RailxTrackCompatibility {
    private RailxTrackCompatibility() {}

    private static List<TrackGraph> members(TrackGraph graph) {
        return graph instanceof MergedTrackGraph merged ? List.copyOf(merged.getGraphs()) : List.of(graph);
    }

    static TrackGraph merged(List<TrackGraph> graphs) {
        return new MergedTrackGraphImpl(graphs);
    }

    static TrackGraph connected(GlobalRailwayManager manager, TrackGraph graph) {
        TrackGraph base = MergedTrackGraphBase.getBase(graph);
        TrackGraph current = manager.trackNetworks.get(base.id);
        if (current == null) {
            return graph;
        }
        AllConnectedTrackGraphs connected = new AllConnectedTrackGraphs(manager, current);
        return connected.getGraphs().size() == 1 ? current : connected;
    }

    static boolean owns(TrackGraph graph, TrackNode node) {
        for (TrackGraph member : members(graph)) {
            if (member.locateNode(node.getLocation()) == node) {
                return true;
            }
        }
        return false;
    }

    static TrackNode canonical(TrackGraph graph, TrackNode node) {
        return node instanceof SplittingTrackNode ? graph.locateNode(node.getLocation()) : node;
    }

    static UUID splitTarget(TrackNode node) {
        return node instanceof SplittingTrackNode split ? split.getOtherGraph() : null;
    }

    static boolean sameNetwork(TrackGraph first, TrackGraph second) {
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (railways == null) {
            return first == second;
        }
        return new LinkedHashSet<>(members(connected(railways, first)))
                .equals(new LinkedHashSet<>(members(connected(railways, second))));
    }

    static List<UUID> graphIds(TrackGraph graph) {
        return members(graph).stream().map(member -> member.id).toList();
    }

    static boolean containsDirectedEdge(TrackGraph physical, TrackEdge edge) {
        if (physical == null || edge == null || edge.node1 == null || edge.node2 == null) {
            return false;
        }
        TrackNode from = physical.locateNode(edge.node1.getLocation());
        TrackNode to = physical.locateNode(edge.node2.getLocation());
        if (from == null || to == null) {
            return false;
        }
        Map<TrackNode, TrackEdge> conns = physical.getConnectionsFrom(from);
        return conns != null && conns.get(to) == edge;
    }

    static TrackGraph physicalGraph(TrackGraph graph, TrackEdge edge) {
        for (TrackGraph member : members(graph)) {
            if (containsDirectedEdge(member, edge)) {
                return member;
            }
        }
        return graph;
    }

    static TravellingPoint point(TrackGraph graph, TravellingPoint source) {
        MovingTravellingPoint result = new MovingTravellingPoint(source);
        TrackGraph owner = physicalGraph(graph, source.edge);
        TrackNode n1 = owner.locateNode(source.node1.getLocation());
        TrackNode n2 = owner.locateNode(source.node2.getLocation());
        if (n1 != null) {
            result.node1 = n1;
        }
        if (n2 != null) {
            result.node2 = n2;
        }
        TravelingPointSplitUtils.setDestinationGraph(result, owner);
        return result;
    }

    static TravellingPoint copyPoint(TravellingPoint source) {
        MovingTravellingPoint copy = new MovingTravellingPoint(source);
        copyPointState(source, copy);
        return copy;
    }

    static void setDestinationGraph(TravellingPoint point, TrackGraph physicalGraph) {
        TrackGraph base = MergedTrackGraphBase.getBase(physicalGraph);
        TravelingPointSplitUtils.setDestinationGraph(point, base);
    }

    static void copyPointState(TravellingPoint source, TravellingPoint target) {
        TravelingPointSplitUtils.setDestinationGraph(target, TravelingPointSplitUtils.getDestinationGraph(source));
    }

    static TrackRailSurface.Section flexibleSection(
            Vec3 base, Vec3 tangent, Vec3 normal, double along, double surfaceHeight) {
        var direction = new FlexiDirection.Two(tangent.normalize(), normal.normalize());
        var rotation = RotationUtils.rotationValue(direction);
        Vec3 forward = vector(rotation.transform(new Vector3d(1.0, 0.0, 0.0)));
        Vec3 side = vector(rotation.transform(new Vector3d(0.0, 0.0, -1.0)));
        Vec3 up = vector(rotation.transform(new Vector3d(0.0, 1.0, 0.0)));
        return TrackRailSurface.rotatedSection(base, forward, side, up, along, surfaceHeight);
    }

    private static Vec3 vector(Vector3d v) {
        return new Vec3(v.x, v.y, v.z);
    }

    /**
     * Node locations identify topology at 1/128 precision; curve starts retain the exact unrounded joint.
     * Falls back to the closest matching candidate or Create's quantized node position if distinct
     * branches quantized to the same node diverge.
     */
    static Vec3 straightEndpoint(TrackGraph graph, TrackEdge edge, boolean first) {
        TrackGraph owner = physicalGraph(graph, edge);
        TrackNode refNode = first ? edge.node1 : edge.node2;
        TrackNode node = owner.locateNode(refNode.getLocation());
        if (node == null) {
            return edge.getPosition(graph, first ? 0.0 : 1.0);
        }
        Map<TrackNode, TrackEdge> conns = graph.getConnectionsFrom(node);
        if (conns == null || conns.isEmpty()) {
            return edge.getPosition(graph, first ? 0.0 : 1.0);
        }
        Vec3 endpoint = null;
        List<Vec3> candidates = new ArrayList<>();
        for (Map.Entry<TrackNode, TrackEdge> adjacent : conns.entrySet()) {
            TrackEdge curve = adjacent.getValue();
            if (curve == null || !curve.isTurn()) {
                continue;
            }
            Map<TrackNode, TrackEdge> revMap = graph.getConnectionsFrom(adjacent.getKey());
            TrackEdge reverse = revMap != null ? revMap.get(node) : null;
            Vec3 candidate = !curve.getTurn().primary && reverse != null && reverse.isTurn()
                    && reverse.getTurn().primary
                    ? reverse.getTurn().starts.getSecond()
                    : curve.getTurn().starts.getFirst();
            candidates.add(candidate);
            if (endpoint == null || comparePosition(candidate, endpoint) < 0) {
                endpoint = candidate;
            }
        }
        if (endpoint == null) {
            return edge.getPosition(graph, first ? 0.0 : 1.0);
        }
        for (Vec3 candidate : candidates) {
            if (endpoint.distanceToSqr(candidate) > 1e-12) {
                // Multiple distinct real joints collapsed onto one 1/128 graph node: pick the
                // unrounded start closest to this edge's quantized endpoint rather than failing sync.
                Vec3 fallback = edge.getPosition(graph, first ? 0.0 : 1.0);
                Vec3 closest = fallback;
                double bestDistSq = 0.02 * 0.02;
                for (Vec3 c : candidates) {
                    double dSq = c.distanceToSqr(fallback);
                    if (dSq < bestDistSq) {
                        bestDistSq = dSq;
                        closest = c;
                    }
                }
                return closest;
            }
        }
        return endpoint;
    }

    private static int comparePosition(Vec3 first, Vec3 second) {
        int order = Double.compare(first.x, second.x);
        if (order == 0) {
            order = Double.compare(first.y, second.y);
        }
        return order == 0 ? Double.compare(first.z, second.z) : order;
    }

    /** Mirrors occupied split-graph ownership after V3's solver updates points, without Train.tick motion. */
    static void synchronizeGraph(Train train) {
        if (train.graph == null) {
            return;
        }
        LinkedHashSet<TrackGraph> graphs = new LinkedHashSet<>();
        for (Carriage carriage : train.carriages) {
            carriage.bogeys.forEach(bogey -> {
                if (bogey != null) {
                    for (TravellingPoint point : List.of(bogey.leading(), bogey.trailing())) {
                        TrackGraph g = TravelingPointSplitUtils.getDestinationGraph(point);
                        if (g != null) {
                            graphs.add(g);
                        }
                    }
                }
            });
        }
        if (graphs.isEmpty()) {
            return;
        }
        TrackGraph nextGraph = graphs.size() == 1 ? graphs.iterator().next() : new MergedTrackGraphImpl(graphs);
        if (nextGraph != train.graph) {
            ((TrainForSplit) train).railx$replaceGraphPreserving(train.graph, nextGraph);
        }
    }

    static void prepareClientSync(CarriageSyncData data, TrackGraph graph) {
        ((CarriageSyncDataForSplit) data).railx$setConnectedGraph(graph);
    }

    /** Supplies V3's solved body roll directly before RailX's alignEntity tilt hook consumes it. */
    static void synchronizePose(Carriage.DimensionalCarriageEntity dimensional, double rollRadians) {
        var tilt = ((DimensionalCarriageEntityWithTilt) dimensional).getRailx$tilt();
        double rollDegrees = Math.toDegrees(rollRadians);
        tilt.setFirst(rollDegrees);
        tilt.setSecond(rollDegrees);
    }

    static void clientPointsApplied(Carriage carriage, TrackGraph graph) {
        carriage.bogeys.forEach(bogey -> {
            if (bogey != null) {
                for (TravellingPoint point : List.of(bogey.leading(), bogey.trailing())) {
                    if (point.edge == null) {
                        continue;
                    }
                    TravellingPoint resolved = point(graph, point);
                    copyPointState(resolved, point);
                }
            }
        });
    }
}
