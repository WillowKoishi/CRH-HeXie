package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.content.trains.entity.Navigation;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.DiscoveredPath;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.schedule.Schedule;
import com.simibubi.create.content.trains.schedule.destination.DestinationInstruction;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.createmod.catnip.data.Couple;
import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.compat.create.railx.RailxCompat;

/** Optional Steam 'n' Rails {@code railways:waypoint_destination} preview &amp; passage support. */
public final class CreateWaypointSupport {
    public static final double DISPLAY_DISTANCE = 16000.0;
    private static final ResourceLocation WAYPOINT =
            ResourceLocation.fromNamespaceAndPath("railways", "waypoint_destination");

    private CreateWaypointSupport() {}

    public static boolean isWaypointInstruction(DestinationInstruction instruction) {
        return instruction != null && WAYPOINT.equals(instruction.getId());
    }

    public static boolean currentInstruction(Train train) {
        if (train == null || train.runtime == null) return false;
        Schedule schedule = train.runtime.getSchedule();
        int index = train.runtime.currentEntry;
        return schedule != null
                && index >= 0
                && index < schedule.entries.size()
                && schedule.entries.get(index).instruction != null
                && WAYPOINT.equals(schedule.entries.get(index).instruction.getId());
    }

    public static boolean active(Train train) {
        return train != null && !train.manualTick && !train.runtime.paused && !train.runtime.completed
                && currentInstruction(train);
    }

    public static List<DestinationInstruction> followingDestinations(Train train) {
        if (train == null || train.runtime == null) return List.of();
        Schedule schedule = train.runtime.getSchedule();
        if (schedule == null || schedule.entries.isEmpty()) return List.of();
        int start = train.runtime.currentEntry;
        if (start < 0 || start >= schedule.entries.size()) return List.of();
        List<DestinationInstruction> result = new ArrayList<>();
        for (int offset = 1; offset <= schedule.entries.size(); offset++) {
            int index = start + offset;
            if (index >= schedule.entries.size()) {
                if (!schedule.cyclic) break;
                index %= schedule.entries.size();
            }
            var instruction = schedule.entries.get(index).instruction;
            if (!(instruction instanceof DestinationInstruction destination)) continue;
            result.add(destination);
            if (!WAYPOINT.equals(instruction.getId())) break;
        }
        return List.copyOf(result);
    }

    public static String nextStationLabel(Train train) {
        for (DestinationInstruction instruction : followingDestinations(train)) {
            if (!WAYPOINT.equals(instruction.getId())) {
                return instruction.getFilter();
            }
        }
        return "";
    }

    public static TravellingPoint previewPoint(Navigation navigation) {
        return navigation instanceof PreviewNavigation preview ? preview.origin : null;
    }

    public interface PathAccess {
        void hexie$previewPath(List<Couple<TrackNode>> path);

        List<Couple<TrackNode>> hexie$currentPath();
    }

    private static final class PreviewNavigation extends Navigation {
        private final TravellingPoint origin;

        PreviewNavigation(Train train, TravellingPoint origin, GlobalStation from, int direction) {
            super(train);
            this.origin = origin;
            this.destination = from;
            this.destinationBehindTrain = direction < 0;
            this.ticksWaitingForSignal = train.navigation.ticksWaitingForSignal;
        }
    }

    private record Leg(
            TravellingPoint origin,
            Navigation navigation,
            GlobalStation destination,
            double distance,
            boolean reached) {}

    public record Preview(
            TrackGraph graph,
            int direction,
            List<Leg> legs,
            GlobalStation station,
            double stationDistance,
            boolean blocked) {
        public double observedDistance() {
            return legs.stream().mapToDouble(Leg::distance).sum();
        }

        public void traverse(double maximumDistance, TravellingPoint.IEdgePointListener listener) {
            double offset = 0.0;
            Map<TrackEdgePoint, Double> seen = new IdentityHashMap<>();
            for (Leg leg : legs) {
                if (offset > maximumDistance) break;
                double base = offset;
                boolean[] stopped = {false};
                TravellingPoint point = copyPoint(leg.origin());
                point.travel(
                        graph,
                        Math.max(6.0, Math.min(leg.distance(), maximumDistance - offset) + 0.001) * direction,
                        leg.navigation().controlSignalScout(),
                        (distance, event) -> {
                            if (base + distance > maximumDistance || distance > leg.distance() + 1e-7) return true;
                            Double previous = seen.put(event.getFirst(), base + distance);
                            if (previous != null && Math.abs(previous - base - distance) < 1e-7) {
                                return event.getFirst() == leg.destination();
                            }
                            if (listener.test(base + distance, event)) {
                                stopped[0] = true;
                                return true;
                            }
                            return event.getFirst() == leg.destination();
                        },
                        point.ignoreTurns());
                if (stopped[0] || !leg.reached() || offset + leg.distance() >= maximumDistance) break;
                offset += leg.distance();
            }
        }
    }

    public static TravellingPoint copyPoint(TravellingPoint src) {
        return RailxCompat.copyPoint(src);
    }

    /** Read-only native search piercing intermediate waypoints to the next real stopping station. */
    public static Preview preview(Train train) {
        try {
            return buildPreview(train);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static Preview buildPreview(Train train) {
        if (train == null || train.graph == null || train.carriages.isEmpty()) return null;
        if (!currentInstruction(train) || train.navigation.destination == null) return null;
        int direction = train.navigation.destinationBehindTrain ? -1 : 1;
        TravellingPoint start = direction > 0
                ? train.carriages.getFirst().getLeadingPoint()
                : train.carriages.getLast().getTrailingPoint();
        if (start == null || start.edge == null) return null;

        TrackGraph graph = RailxCompat.connected(train.graph);
        List<Leg> legs = new ArrayList<>();
        GlobalStation currentDest = train.navigation.destination;
        double totalDist = 0.0;

        TravellingPoint probe = copyPoint(start);
        double[] legDist = {0.0};
        boolean[] reached = {false};
        double maxFirst = Math.max(0.0, train.navigation.distanceToDestination) + 50.0;
        probe.travel(
                graph,
                Math.min(DISPLAY_DISTANCE, maxFirst) * direction,
                train.navigation.controlSignalScout(),
                (dist, ev) -> {
                    if (ev.getFirst() == currentDest) {
                        legDist[0] = dist;
                        reached[0] = true;
                        return true;
                    }
                    return false;
                },
                probe.ignoreTurns());
        if (!reached[0]) {
            return null;
        }
        legs.add(new Leg(copyPoint(start), train.navigation, currentDest, legDist[0], true));
        totalDist += legDist[0];

        GlobalStation stopStation = null;
        double stopDist = Double.NaN;
        boolean blocked = false;
        GlobalStation prevStation = currentDest;

        for (DestinationInstruction nextInst : followingDestinations(train)) {
            if (totalDist >= DISPLAY_DISTANCE) break;
            String regex = nextInst.getFilterForRegex();
            ArrayList<GlobalStation> candidates = new ArrayList<>();
            for (GlobalStation st : graph.getPoints(EdgePointType.STATION)) {
                if (st != null && st.name != null && st.name.matches(regex)) {
                    candidates.add(st);
                }
            }
            if (candidates.isEmpty()) {
                blocked = true;
                break;
            }
            PreviewNavigation previewNav = new PreviewNavigation(train, copyPoint(probe), prevStation, direction);
            DiscoveredPath discovered = previewNav.findPathTo(candidates, Double.MAX_VALUE);
            if (discovered == null || discovered.destination == null) {
                blocked = true;
                break;
            }
            previewNav.startNavigation(discovered);
            double remaining = DISPLAY_DISTANCE - totalDist;
            TravellingPoint legStart = copyPoint(probe);
            double[] d2 = {0.0};
            boolean[] r2 = {false};
            GlobalStation targetSt = discovered.destination;
            probe.travel(
                    graph,
                    Math.min(remaining, Math.max(0.0, discovered.distance) + 50.0) * direction,
                    previewNav.controlSignalScout(),
                    (dist, ev) -> {
                        if (ev.getFirst() == targetSt) {
                            d2[0] = dist;
                            r2[0] = true;
                            return true;
                        }
                        return false;
                    },
                    probe.ignoreTurns());
            double measured = r2[0] ? d2[0] : Math.min(remaining, Math.max(0.0, discovered.distance));
            legs.add(new Leg(legStart, previewNav, targetSt, measured, r2[0]));
            totalDist += measured;
            prevStation = targetSt;
            if (!isWaypointInstruction(nextInst)) {
                stopStation = targetSt;
                stopDist = totalDist;
                break;
            }
            if (!r2[0]) {
                blocked = true;
                break;
            }
        }
        return new Preview(graph, direction, List.copyOf(legs), stopStation, stopDist, blocked);
    }

    /** Extracts the active {@link Navigation#currentPath} edge-node pairs via mixin accessor. */
    public static List<Couple<TrackNode>> currentPath(Navigation nav) {
        if (nav instanceof PathAccess access) {
            List<Couple<TrackNode>> path = access.hexie$currentPath();
            return path == null ? List.of() : path;
        }
        return List.of();
    }

    /** Computes Create TrackEdge between two adjacent nodes in a graph, or null. */
    public static TrackEdge edgeBetween(TrackGraph graph, TrackNode a, TrackNode b) {
        if (graph == null || a == null || b == null) return null;
        var conns = graph.getConnectionsFrom(a);
        return conns != null ? conns.get(b) : null;
    }
}
