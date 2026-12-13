package willow.train.hexie.track.spi;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongPredicate;
import org.junit.jupiter.api.Test;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.dynamics.DefaultRailDynamicsSolver;
import willow.train.hexie.running.dynamics.DynamicsInput;
import willow.train.hexie.running.runtime.VehicleRuntime;
import willow.train.hexie.consist.model.*;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.engine.RouteCursor;
import willow.train.hexie.track.engine.SignalAnchor;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;
import willow.train.hexie.traincontrol.ctcs2.Z1SignalRouteObserver;
import willow.train.hexie.track.spi.CompositeRailwayBackendHost.Entry;
import willow.train.hexie.track.spi.OccupancyReporter.EdgeSpan;

class RailwayBackendRoutingTest {
    private static final Id DIM = Id.parse("minecraft:overworld");
    private static final UUID TRAIN = UUID.randomUUID();

    private static DirectedEdge f(long id) {
        return new DirectedEdge(id, Direction.FORWARD);
    }

    private static void edge(TrackNetwork net, long id, long a, long b, int x, int z, int endX, int endZ) {
        net.addEdge(new RailwayGraph.TrackEdge(new EdgeGeometry(id, a, b, 1,
                List.of(new Point3(x, 0, z), new Point3(endX, 0, endZ))), Set.of(0L)));
    }

    @Test void trackStopsAreDirectionalAndCannotBeSkippedAcrossAJoint() {
        var net = track();
        var route = TrackRoute.of(List.of(net.arcLength(1), net.arcLength(2), net.arcLength(3)));
        var binding = new RouteBinding(DIM.toString(), route, List.of(f(1), f(2), f(3)), net);
        var backend = new AutomationBackend() {
            @Override public Optional<AutomationIntent> pollIntent(UUID id, RouteCursor cursor, double speed,
                                                                  ControlAuthority authority) {
                return Optional.empty();
            }

            @Override public double firstStopOnEdge(UUID id, String dim, DirectedEdge edge,
                                                     double length, double from, double to) {
                assertEquals(2, edge.edgeId());
                assertEquals(TRAIN, id);
                assertEquals(DIM.toString(), dim);
                return edge.direction() == Direction.FORWARD ? 3 : length - 3;
            }
        };
        var provider = RailwayBackendHost.builder().automationBackend(backend).build();
        net.setBackendHost(CompositeRailwayBackendHost.compose(List.of(
                new Entry("stops", id -> id == 2, null, null, provider))));
        assertEquals(13, binding.firstStop(TRAIN, 2, 28), 1e-8);
        assertEquals(13, binding.firstStop(TRAIN, 22, 7), 1e-8);
        assertEquals(13, binding.firstStop(TRAIN, 13, 14), 1e-8);
        assertTrue(Double.isNaN(binding.firstStop(TRAIN, 14, 24)));
        assertTrue(Double.isNaN(binding.firstStop(TRAIN, 12, 7)));
        assertTrue(Double.isNaN(binding.firstStop(TRAIN, 13, 13)));
        net.setBackendHost(RailwayBackendHost.MINIMAL);
        assertTrue(Double.isNaN(binding.firstStop(TRAIN, 2, 28)));
    }

    @Test void physicalStopOnlyConstrainsTheLeadingWheelAndAllowsBackingAway() {
        var net = track();
        var route = TrackRoute.of(List.of(net.arcLength(1), net.arcLength(2), net.arcLength(3)));
        var binding = new RouteBinding(DIM.toString(), route, List.of(f(1), f(2), f(3)), net);
        var backend = new AutomationBackend() {
            @Override public Optional<AutomationIntent> pollIntent(UUID id, RouteCursor cursor, double speed,
                                                                  ControlAuthority authority) {
                return Optional.empty();
            }
            @Override public double firstStopOnEdge(UUID id, String dim, DirectedEdge edge,
                                                     double length, double from, double to) {
                return edge.edgeId() != 2 ? Double.NaN : edge.direction() == Direction.FORWARD ? 3 : length - 3;
            }
        };
        net.setBackendHost(RailwayBackendHost.builder().automationBackend(backend).build());
        for (int direction : List.of(-1, 1)) {
            UUID car = UUID.randomUUID();
            var bogeys = List.of(-2., 2.).stream().map(offset -> new BogeyDefinition(UUID.randomUUID(), "test:bogey",
                    offset, new BogeyGeometry(.5, List.of(-1., 1.)),
                    new BogeyParameters(100000, 80000, 100000, 0, .5, 1))).toList();
            var runtime = new VehicleRuntime(route);
            runtime.addCarriage(new CarriageDefinition(car, bogeys, List.of(), 3, 3), 13 - 6 * direction, 100 * direction);
            var input = new DynamicsInput(TRAIN, 1, .05, runtime, Map.of(), Set.of(), Set.of(), DerailState.ON_TRACK,
                    binding, List.of(), List.of(), false);
            var out = DefaultRailDynamicsSolver.INSTANCE.solve(input);
            assertFalse(out.derailState().isDerailed());
            assertEquals(0.0, out.consistSpeedMps(), 1e-8);
            var front = bogeys.get(direction > 0 ? 1 : 0).id();
            assertEquals(13, out.placement().bogeyPositions().get(front).distance(), 1e-6);
            runtime.speedForConsist(car, -direction);
            var reverse = DefaultRailDynamicsSolver.INSTANCE.solve(input);
            assertTrue(reverse.consistSpeedMps() * direction < 0);
        }
    }

    // Two junctions, each with a straight default. The second planned exit is stored backwards.
    private static TrackNetwork track() {
        TrackNetwork net = new TrackNetwork(DIM, 0);
        edge(net, 1, 0, 1, 0, 0, 10, 0);
        edge(net, 2, 1, 2, 10, 0, 20, 0);
        edge(net, 3, 2, 3, 20, 0, 30, 0);
        edge(net, 4, 2, 4, 20, 0, 30, 5);
        edge(net, 5, 4, 5, 30, 5, 40, 5);
        edge(net, 6, 5, 6, 40, 5, 50, 5);
        edge(net, 7, 7, 5, 50, 0, 40, 5);
        return net;
    }

    @Test void sparseJunctionPlanSurvivesOrdinaryTrackAndReverseEdges() {
        var net = track();
        List<DirectedEdge> plan = List.of(f(4), f(7).reverse());
        assertEquals(List.of(f(2), f(3)), net.walkForward(f(1), 100, Set.of()));
        assertEquals(List.of(f(2), f(4), f(5), f(7).reverse()),
                net.walkForward(f(1), 100, Set.of(), 0, plan));
        assertEquals(List.of(f(5), f(7).reverse()),
                net.walkForward(f(4), 100, Set.of(), 0, plan));
        assertEquals(List.of(f(2), f(4), f(5), f(7).reverse()),
                net.walkForward(f(1), 100, Set.of(), 0, List.of(f(1), f(2), f(4), f(5), f(7).reverse())));
    }

    @Test void plansCannotBypassManualSteeringBlockedEdgesOrOneWayTrack() {
        var net = track();
        var plan = List.of(f(1), f(2), f(4));
        assertEquals(List.of(f(2), f(3)), net.walkForward(f(1), 100, Set.of(), -1, plan));
        assertEquals(List.of(f(2)), net.walkForward(f(1), 100, Set.of(4L), 0, plan));
        net.setEdgeAttributes(4, new EdgeAttributes(Double.NaN, EdgeAttributes.TravelRule.BACKWARD_ONLY,
                EdgeAttributes.Electrification.NONE, Double.NaN, 1435, "", Set.of(), Set.of()));
        assertEquals(List.of(f(2), f(3)), net.walkForward(f(1), 100, Set.of(), 0, plan));
    }

    @Test void headChoosesContiguousBackendAtJointsAndIgnoresLookahead() {
        var net = track();
        TrackRoute route = TrackRoute.of(List.of(net.arcLength(1), net.arcLength(2), net.arcLength(3)));
        var binding = new RouteBinding(DIM.toString(), route, List.of(f(1), f(2), f(3)), net);
        LongPredicate outside = id -> id != 2;
        double joint = route.segmentStart(1);
        assertNull(binding.sectionAt(joint, 1, outside));
        assertEquals(new RouteBinding.Section(0, 0, 0), binding.sectionAt(joint, -1, outside));
        assertEquals(new RouteBinding.Section(1, 1, 1), binding.sectionAt(joint, 1, id -> id == 2));
        assertEquals(new RouteBinding.Section(2, 2, 2), binding.sectionAt(25, -1, outside));
        assertNull(binding.sectionAt(Double.NaN, 1, outside));
        assertTrue(binding.ownsSpan(11, 19, id -> id == 2));
        assertFalse(binding.ownsSpan(5, 25, outside));
        assertFalse(binding.ownsSpan(Double.NaN, 25, outside));
    }

    private static class Switch implements TurnoutBackend {
        int calls;
        boolean locked;
        public Optional<TurnoutState> queryTurnout(long node) {
            calls++;
            return locked ? Optional.of(new TurnoutState(node, Map.of(f(2), f(3)),
                    TurnoutLockState.LOCKED_BY_ROUTE)) : Optional.empty();
        }
        public boolean isTurnAllowed(long node, DirectedEdge in, DirectedEdge out) { calls++; return false; }
        public boolean requestSwitch(long node, DirectedEdge in, DirectedEdge out, UUID train) { calls++; return true; }
    }

    @Test void singleProviderOnlyReceivesOwnedNodeAndTrainRequests() {
        Switch turnout = new Switch();
        List<Long> heads = new ArrayList<>();
        var provider = RailwayBackendHost.builder().turnoutBackend(turnout)
                .automationBackend((train, head, speed, authority) -> {
                    heads.add(head.edgeId());
                    return Optional.empty();
                }).build();
        var host = CompositeRailwayBackendHost.compose(List.of(new Entry(
                "foreign", id -> id == 4, id -> id == 8, null, provider)));
        var net = track();
        net.setBackendHost(host);
        assertEquals(List.of(f(2), f(3)), net.walkForward(f(1), 100, Set.of()));
        assertFalse(host.turnoutBackend().orElseThrow().requestSwitch(2, f(2), f(4), TRAIN));
        assertFalse(host.turnoutBackend().orElseThrow().requestSwitch(8, f(2), f(4), TRAIN));
        assertEquals(0, turnout.calls);
        var auto = host.automationBackend().orElseThrow();
        assertTrue(auto.schedulePort().isEmpty());
        assertTrue(auto.routePreview().isEmpty());
        for (long id : List.of(3L, 4L)) {
            auto.pollIntent(TRAIN, new RouteCursor(id, 0, Direction.FORWARD), 0, AutomationBackend.ControlAuthority.BACKEND_ATO);
        }
        assertEquals(List.of(4L), heads);
    }

    @Test void lockedTurnoutWinsOverAdvisoryPlan() {
        var net = track();
        Switch turnout = new Switch() {
            @Override public boolean isTurnAllowed(long node, DirectedEdge in, DirectedEdge out) { return true; }
        };
        turnout.locked = true;
        net.setBackendHost(CompositeRailwayBackendHost.compose(List.of(new Entry("junction", id -> true,
                id -> id == 2, null, RailwayBackendHost.builder().turnoutBackend(turnout).build()))));
        assertEquals(List.of(f(2), f(3)), net.walkForward(f(1), 100, Set.of(), 0, List.of(f(1), f(2), f(4))));
    }

    private static class Reports implements OccupancyReporter {
        final List<List<EdgeSpan>> received = new ArrayList<>();
        public void reportOccupancy(TrainSummary train, List<EdgeSpan> spans) { received.add(List.copyOf(spans)); }
        public void reportTrainRemoved(UUID id) {}
    }

    @Test void occupancyIsSplitAndAnEmptyUpdateReleasesThePreviousSection() {
        var a = new Reports();
        var b = new Reports();
        var first = new Entry("a", id -> id == 1, null, null, RailwayBackendHost.builder().occupancyReporter(a).build());
        var second = new Entry("b", id -> id == 2, null, null, RailwayBackendHost.builder().occupancyReporter(b).build());
        var report = CompositeRailwayBackendHost.compose(List.of(first, second)).occupancyReporter().orElseThrow();
        var summary = new OccupancyReporter.TrainSummary(TRAIN, "", 2, "", 0, false);
        var one = new EdgeSpan(1, 8, 10);
        var two = new EdgeSpan(2, 0, 4);
        report.reportOccupancy(summary, List.of(one, two));
        report.reportOccupancy(summary, List.of(two));
        assertEquals(List.of(List.of(one), List.of()), a.received);
        assertEquals(List.of(List.of(two), List.of(two)), b.received);
        CompositeRailwayBackendHost.compose(List.of(first)).occupancyReporter().orElseThrow()
                .reportOccupancy(summary, List.of(two));
        assertTrue(a.received.get(2).isEmpty());
    }

    @Test void fallbackSignalsAndCapabilitiesStopAtTheNextBackend() {
        var net = track();
        var system = Id.parse("test:signals");
        var foreign = RailwayBackendHost.builder().capabilities(BackendCapabilities.BackendCapability.SIGNALS).build();
        var host = CompositeRailwayBackendHost.compose(List.of(new Entry("other", id -> id == 2, null, null, foreign)));
        net.setBackendHost(host);
        assertSame(foreign, host.forEdge(2));
        assertSame(RailwayBackendHost.MINIMAL, host.forEdge(1));
        net.updateSignalAnchors(List.of(
                new SignalAnchor(11, system, 1, 6, Direction.FORWARD),
                new SignalAnchor(12, system, 2, 5, Direction.FORWARD),
                new SignalAnchor(13, system, 3, 4, Direction.FORWARD),
                new SignalAnchor(14, system, 2, 2, Direction.BACKWARD),
                new SignalAnchor(15, system, 1, 3, Direction.BACKWARD)));
        var route = TrackRoute.of(List.of(net.arcLength(1), net.arcLength(2), net.arcLength(3)));
        var edges = List.of(f(1), f(2), f(3));
        var ahead = Z1SignalRouteObserver.observe(net, route, edges, 1, 10, 1, Set.of(2L), "", "");
        assertEquals(1, ahead.sections().size());
        var reverse = Z1SignalRouteObserver.observe(net, route, edges, 20, -10, -1, Set.of(), "", "");
        assertEquals(1, reverse.sections().size());
        net.setBackendHost(RailwayBackendHost.MINIMAL);
        assertEquals(3, Z1SignalRouteObserver.observe(net, route, edges, 1, 10, 1, Set.of(), "", "").sections().size());
    }

    @Test void unrelatedSignalAndAssemblyRequestsAreNeverSentToTheOnlyService() {
        var signalCalls = new ArrayList<Long>();
        SignalStateBackend signals = new SignalStateBackend() {
            public void updateSubscriptions(UUID train, Set<Long> add, Set<Long> remove) { signalCalls.addAll(add); }
            public Optional<SignalState> currentSignalState(long id) { signalCalls.add(id); return Optional.empty(); }
            public List<TrackPointEvent> pointEventsOnEdge(long edge) { signalCalls.add(edge); return List.of(); }
        };
        var port = new ExternalStationAssemblyPort() {
            public AssemblyResult assembleAtStation(AssemblyRequest request) { return AssemblyResult.ok(TRAIN); }
            public AssemblyResult disassembleAtStation(DisassemblyRequest request) { return AssemblyResult.ok(TRAIN); }
            public AssemblyResult relocateConsist(RelocationRequest request) { return AssemblyResult.ok(TRAIN); }
        };
        var provider = RailwayBackendHost.builder().signalStateBackend(signals).stationAssemblyPort(port).build();
        var host = CompositeRailwayBackendHost.compose(List.of(
                new Entry("one", id -> id == 1, null, id -> id == 11, provider),
                new Entry("two", id -> id == 2, null, id -> id == 22, RailwayBackendHost.MINIMAL)));
        var signal = host.signalStateBackend().orElseThrow();
        signal.updateSubscriptions(TRAIN, Set.of(11L, 22L), Set.of());
        signal.currentSignalState(22);
        signal.pointEventsOnEdge(2);
        assertEquals(List.of(11L), signalCalls);
        var assembly = host.stationAssemblyPort().orElseThrow();
        var target = new RouteCursor(2, 0, Direction.FORWARD);
        assertFalse(assembly.assembleAtStation(new ExternalStationAssemblyPort.AssemblyRequest(
                DIM, "", target, "", TRAIN, Map.of())).success());
        assertFalse(assembly.relocateConsist(new ExternalStationAssemblyPort.RelocationRequest(
                TRAIN, DIM, target, TRAIN)).success());
        assertTrue(assembly.relocateConsist(new ExternalStationAssemblyPort.RelocationRequest(
                TRAIN, DIM, new RouteCursor(1, 0, Direction.FORWARD), TRAIN)).success());
    }
}
