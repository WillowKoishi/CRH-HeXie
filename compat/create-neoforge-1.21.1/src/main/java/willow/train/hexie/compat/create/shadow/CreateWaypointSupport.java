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
import com.simibubi.create.content.trains.schedule.destination.ChangeThrottleInstruction;
import com.simibubi.create.content.trains.schedule.destination.DestinationInstruction;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import net.createmod.catnip.data.Couple;
import net.createmod.catnip.data.Pair;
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

    private record Step(DestinationInstruction instruction, double exitLimitKmh) {}
    private record Following(double firstExitLimitKmh, List<Step> steps) {}

    public static List<DestinationInstruction> followingDestinations(Train train) {
        return followingSteps(train).steps().stream().map(Step::instruction).toList();
    }

    private static Following followingSteps(Train train) {
        if (train == null || train.runtime == null) return new Following(-1.0, List.of());
        Schedule schedule = train.runtime.getSchedule();
        if (schedule == null || schedule.entries.isEmpty()) return new Following(-1.0, List.of());
        int start = train.runtime.currentEntry;
        if (start < 0 || start >= schedule.entries.size()) return new Following(-1.0, List.of());
        double firstExitLimit = -1.0;
        List<DestinationInstruction> destinations = new ArrayList<>();
        List<Double> exitLimits = new ArrayList<>();
        for (int offset = 1; offset <= schedule.entries.size(); offset++) {
            int index = start + offset;
            if (index >= schedule.entries.size()) {
                if (!schedule.cyclic) break;
                index %= schedule.entries.size();
            }
            var instruction = schedule.entries.get(index).instruction;
            if (instruction instanceof ChangeThrottleInstruction throttle) {
                double limitKmh = HexieShadowTrain.throttleToLimitKmh(throttle.getThrottle());
                if (limitKmh >= 0.0) {
                    if (destinations.isEmpty()) {
                        firstExitLimit = limitKmh;
                    } else {
                        exitLimits.set(exitLimits.size() - 1, limitKmh);
                    }
                }
                continue;
            }
            if (!(instruction instanceof DestinationInstruction destination)) continue;
            destinations.add(destination);
            exitLimits.add(-1.0);
            if (!WAYPOINT.equals(instruction.getId())) break;
        }
        List<Step> steps = new ArrayList<>(destinations.size());
        for (int i = 0; i < destinations.size(); i++) {
            steps.add(new Step(destinations.get(i), exitLimits.get(i)));
        }
        return new Following(firstExitLimit, List.copyOf(steps));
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

        // Navigation.startNavigation also clears the live train's reservations and signal wait.
        // A scout needs only its own list of turnout choices.
        void select(DiscoveredPath path) {
            destination = path.destination;
            destinationBehindTrain = path.distance < 0;
            distanceToDestination = Math.abs(path.distance);
            if ((Navigation) this instanceof PathAccess access) {
                access.hexie$previewPath(new ArrayList<>(path.path));
            } else if (!path.path.isEmpty()) {
                throw new IllegalStateException("Cannot preview a turnout without navigation path access");
            }
        }
    }

    /** Snapshot the ordered node pairs. Both the live list and individual pairs can be edited in place. */
    static final class Turnouts {
        private final TrackNode[] nodes;

        Turnouts(List<Couple<TrackNode>> path) {
            nodes = new TrackNode[path.size() * 2];
            for (int i = 0; i < path.size(); i++) {
                var pair = path.get(i);
                if (pair == null) continue;
                nodes[2 * i] = pair.getFirst();
                nodes[2 * i + 1] = pair.getSecond();
            }
        }

        boolean matches(List<Couple<TrackNode>> path) {
            if (path.size() != nodes.length / 2) return false;
            for (int i = 0; i < path.size(); i++) {
                var pair = path.get(i);
                if (nodes[2 * i] != (pair == null ? null : pair.getFirst())
                        || nodes[2 * i + 1] != (pair == null ? null : pair.getSecond())) return false;
            }
            return true;
        }
    }

    /** Reuse the search beyond a waypoint. Always start signal traversal from the live train. */
    static final class PreviewCache {
        private record Stop(boolean waypoint, String filter, double exitLimitKmh) {
            Stop(Step step) {
                this(isWaypointInstruction(step.instruction()), step.instruction().getFilter(), step.exitLimitKmh());
            }
        }

        private record Route(TrackGraph graph, Schedule schedule, int entry, long generation, long revision,
                             Turnouts path, double firstExitLimitKmh, List<Stop> stops, Preview base) {}
        private Route route;

        Preview observe(Train train, long generation, long revision) {
            if (!currentInstruction(train) || train.navigation.destination == null || train.carriages.isEmpty()) {
                route = null;
                return null;
            }
            var choices = currentPath(train.navigation);
            var following = followingSteps(train);
            var next = following.steps().stream().map(Stop::new).toList();
            if (route != null && route.graph == train.graph && route.schedule == train.runtime.getSchedule()
                    && route.entry == train.runtime.currentEntry && route.generation == generation
                    && route.revision == revision && route.path.matches(choices)
                    && Double.compare(route.firstExitLimitKmh, following.firstExitLimitKmh()) == 0
                    && route.stops.equals(next)) {
                var moved = route.base.fromCurrentPosition(train);
                if (moved != null) return moved;
            }
            var preview = preview(train);
            route = preview == null || !preview.legs().getLast().reached()
                    || (preview.station() == null && !following.steps().isEmpty()) ? null
                    : new Route(train.graph, train.runtime.getSchedule(), train.runtime.currentEntry,
                            generation, revision, new Turnouts(choices), following.firstExitLimitKmh(), next, preview);
            return preview;
        }
    }

    @FunctionalInterface
    public interface LimitListener {
        void onSpeedLimit(double distanceM, double limitKmh);
    }

    private record Leg(
            TravellingPoint origin,
            Navigation navigation,
            GlobalStation destination,
            double distance,
            boolean reached,
            double exitLimitKmh) {}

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

        private Preview fromCurrentPosition(Train train) {
            Leg first = legs.getFirst();
            var nav = train.navigation;
            if (nav != first.navigation() || nav.destination != first.destination()
                    || (nav.destinationBehindTrain ? -1 : 1) != direction) return null;
            var now = leading(train, direction);
            var origin = first.origin();
            if (now == null || now.edge == null || now.edge != origin.edge
                    || now.node1 != origin.node1 || now.node2 != origin.node2) return null;
            // Both cursors are on the same directed edge. Keep the original base to avoid accumulating drift.
            double travelled = (now.position - origin.position) * direction;
            if (travelled == 0) return this;
            double remaining = first.distance() - travelled;
            if (!(remaining >= 0 && remaining <= DISPLAY_DISTANCE)) return null;
            var updated = new ArrayList<>(legs);
            updated.set(0, new Leg(copyPoint(now), nav, first.destination(), remaining, true, first.exitLimitKmh()));
            return new Preview(graph, direction, List.copyOf(updated), station, stationDistance - travelled, blocked);
        }

        public void traverse(double maximumDistance, TravellingPoint.IEdgePointListener listener) {
            traverse(maximumDistance, listener, null);
        }

        public void traverse(double maximumDistance, TravellingPoint.IEdgePointListener listener,
                             LimitListener limitListener) {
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
                            boolean atLegDest = event.getFirst() == leg.destination()
                                    && leg.destination().canApproachFrom(event.getSecond().getSecond());
                            Double previous = seen.put(event.getFirst(), base + distance);
                            if (previous != null && Math.abs(previous - base - distance) < 1e-7) {
                                return atLegDest;
                            }
                            if (listener.test(base + distance, event)) {
                                stopped[0] = true;
                                return true;
                            }
                            return atLegDest;
                        },
                        point.ignoreTurns());
                if (stopped[0] || !leg.reached()) break;
                offset += leg.distance();
                if (offset > maximumDistance) break;
                if (limitListener != null && leg.exitLimitKmh() >= 0.0) {
                    limitListener.onSpeedLimit(offset, leg.exitLimitKmh());
                }
                if (offset >= maximumDistance) break;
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

    private static TravellingPoint leading(Train train, int direction) {
        return direction > 0 ? train.carriages.getFirst().getLeadingPoint()
                : train.carriages.getLast().getTrailingPoint();
    }

    private static final class LegSearch implements TravellingPoint.IEdgePointListener {
        private final GlobalStation destination;
        private double measured = Double.NaN;

        LegSearch(GlobalStation destination) {
            this.destination = destination;
        }

        @Override
        public boolean test(Double distance, Pair<TrackEdgePoint, Couple<TrackNode>> event) {
            if (event.getFirst() != destination || !destination.canApproachFrom(event.getSecond().getSecond())) {
                return false;
            }
            measured = distance;
            return true;
        }

        Leg measure(TravellingPoint point, TrackGraph graph, Navigation navigation, int direction,
                    double remaining, double exitLimitKmh) {
            var origin = copyPoint(point);
            double estimate = Math.max(0.0, navigation.distanceToDestination);
            point.travel(graph, Math.min(remaining, estimate + 50.0) * direction,
                    navigation.controlSignalScout(), this, point.ignoreTurns());
            boolean reached = Double.isFinite(measured);
            return new Leg(origin, navigation, destination,
                    reached ? measured : Math.min(remaining, estimate), reached, exitLimitKmh);
        }
    }

    private static Preview buildPreview(Train train) {
        if (train == null || train.graph == null || train.carriages.isEmpty()) return null;
        if (!currentInstruction(train) || train.navigation.destination == null) return null;
        int direction = train.navigation.destinationBehindTrain ? -1 : 1;
        TravellingPoint start = leading(train, direction);
        if (start == null || start.edge == null) return null;

        TrackGraph graph = RailxCompat.connected(train.graph);
        Following following = followingSteps(train);
        TravellingPoint probe = copyPoint(start);
        var first = new LegSearch(train.navigation.destination).measure(
                probe, graph, train.navigation, direction, DISPLAY_DISTANCE, following.firstExitLimitKmh());
        if (!first.reached()) return null;
        List<Leg> legs = new ArrayList<>();
        legs.add(first);
        double totalDist = first.distance();
        GlobalStation stopStation = null;
        double stopDist = Double.NaN;
        boolean blocked = false;

        for (Step step : following.steps()) {
            DestinationInstruction nextInst = step.instruction();
            if (totalDist >= DISPLAY_DISTANCE) break;
            var filter = Pattern.compile(nextInst.getFilterForRegex());
            ArrayList<GlobalStation> candidates = new ArrayList<>();
            for (GlobalStation st : graph.getPoints(EdgePointType.STATION)) {
                if (st != null && st.name != null && filter.matcher(st.name).matches()) {
                    candidates.add(st);
                }
            }
            if (candidates.isEmpty()) {
                blocked = true;
                break;
            }
            PreviewNavigation previewNav = new PreviewNavigation(train, copyPoint(probe), legs.getLast().destination(), direction);
            DiscoveredPath discovered = previewNav.findPathTo(candidates, Double.MAX_VALUE);
            if (discovered == null || discovered.destination == null) {
                blocked = true;
                break;
            }
            previewNav.select(discovered);
            var leg = new LegSearch(discovered.destination).measure(
                    probe, graph, previewNav, direction, DISPLAY_DISTANCE - totalDist, step.exitLimitKmh());
            legs.add(leg);
            totalDist += leg.distance();
            if (!isWaypointInstruction(nextInst)) {
                stopStation = leg.destination();
                stopDist = totalDist;
                break;
            }
            if (!leg.reached()) {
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
