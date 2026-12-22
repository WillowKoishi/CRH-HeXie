package willow.train.hexie.track.spi;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongPredicate;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RouteCursor;
import willow.train.hexie.track.spi.BackendCapabilities.BackendCapability;

/**
 * Multi-backend composite adapter allowing multiple railway compat providers (e.g. Create and MTR)
 * to coexist cleanly within the same dimension's {@link RailwayBackendHost} without overwriting one another.
 *
 * <p>Ownership predicates route edge, node, and signal calls to the matching provider while fanning out
 * lifecycle/occupancy/region-page notifications across every registered provider.</p>
 */
public final class CompositeRailwayBackendHost {

    public record Entry(
            String backendId,
            LongPredicate ownsEdge,
            LongPredicate ownsNode,
            LongPredicate ownsSignal,
            RailwayBackendHost host) {
        public Entry {
            Objects.requireNonNull(backendId, "backendId");
            ownsEdge = ownsEdge == null ? id -> false : ownsEdge;
            ownsNode = ownsNode == null ? id -> false : ownsNode;
            ownsSignal = ownsSignal == null ? id -> false : ownsSignal;
            Objects.requireNonNull(host, "host");
        }
    }

    private CompositeRailwayBackendHost() {}

    /** Composes zero, one, or many backend entries into a single {@link RailwayBackendHost}. */
    public static RailwayBackendHost compose(Collection<Entry> rawEntries) {
        if (rawEntries == null || rawEntries.isEmpty()) {
            return RailwayBackendHost.MINIMAL;
        }
        List<Entry> entries = List.copyOf(rawEntries);

        // A single provider can still coexist with native track or own only a subset of IDs.
        EnumSet<BackendCapability> caps = EnumSet.noneOf(BackendCapability.class);
        List<Entry> regionEntries = new ArrayList<>();
        List<Entry> turnoutEntries = new ArrayList<>();
        List<Entry> signalEntries = new ArrayList<>();
        List<Entry> occupancyEntries = new ArrayList<>();
        List<Entry> stationEntries = new ArrayList<>();
        List<Entry> automationEntries = new ArrayList<>();
        List<Entry> assemblyEntries = new ArrayList<>();

        for (Entry e : entries) {
            RailwayBackendHost h = e.host();
            caps.addAll(h.capabilities().asSet());
            if (h.regionPageLoader().isPresent()) regionEntries.add(e);
            if (h.turnoutBackend().isPresent()) turnoutEntries.add(e);
            if (h.signalStateBackend().isPresent()) signalEntries.add(e);
            if (h.occupancyReporter().isPresent()) occupancyEntries.add(e);
            if (h.stationDirectoryFeed().isPresent()) stationEntries.add(e);
            if (h.automationBackend().isPresent()) automationEntries.add(e);
            if (h.stationAssemblyPort().isPresent()) assemblyEntries.add(e);
        }

        RailwayBackendHost.Builder builder = RailwayBackendHost.builder()
                .capabilities(BackendCapabilities.of(caps))
                .edgeOwner(id -> {
                    for (Entry entry : entries) {
                        if (entry.ownsEdge().test(id)) return entry.host().forEdge(id);
                    }
                    return RailwayBackendHost.MINIMAL;
                });

        if (!regionEntries.isEmpty()) {
            builder.regionPageLoader(regionEntries.size() == 1
                    ? regionEntries.get(0).host().regionPageLoader().orElseThrow()
                    : new CompositeRegionPageLoader(List.copyOf(regionEntries)));
        }
        if (!turnoutEntries.isEmpty()) {
            builder.turnoutBackend(new CompositeTurnoutBackend(List.copyOf(turnoutEntries)));
        }
        if (!signalEntries.isEmpty()) {
            builder.signalStateBackend(new CompositeSignalStateBackend(List.copyOf(signalEntries)));
        }
        if (!occupancyEntries.isEmpty()) {
            builder.occupancyReporter(new CompositeOccupancyReporter(List.copyOf(occupancyEntries)));
        }
        if (!stationEntries.isEmpty()) {
            builder.stationDirectoryFeed(stationEntries.get(0).host().stationDirectoryFeed().orElseThrow());
        }
        if (!automationEntries.isEmpty()) {
            builder.automationBackend(new CompositeAutomationBackend(List.copyOf(automationEntries)));
        }
        if (!assemblyEntries.isEmpty()) {
            builder.stationAssemblyPort(new CompositeStationAssemblyPort(List.copyOf(assemblyEntries)));
        }

        return builder.build();
    }

    private static final class CompositeRegionPageLoader implements RegionPageLoader {
        private final List<Entry> entries;

        CompositeRegionPageLoader(List<Entry> entries) {
            this.entries = entries;
        }

        @Override
        public void requestRegionPage(RegionKey region) {
            for (Entry e : entries) {
                e.host().regionPageLoader().ifPresent(l -> l.requestRegionPage(region));
            }
        }
    }

    private static final class CompositeTurnoutBackend implements TurnoutBackend {
        private final List<Entry> entries;

        CompositeTurnoutBackend(List<Entry> entries) {
            this.entries = entries;
        }

        private TurnoutBackend resolve(long nodeId) {
            for (Entry e : entries) {
                if (e.ownsNode().test(nodeId)) {
                    return e.host().turnoutBackend().orElse(null);
                }
            }
            return null;
        }

        @Override
        public Optional<UUID> physicalGraph(long edgeId) {
            for (Entry entry : entries) {
                if (entry.ownsEdge().test(edgeId)) {
                    return entry.host().turnoutBackend().flatMap(backend -> backend.physicalGraph(edgeId));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<TurnoutState> queryTurnout(long nodeId) {
            TurnoutBackend owner = resolve(nodeId);
            return owner == null ? Optional.empty() : owner.queryTurnout(nodeId);
        }

        @Override
        public boolean isConnected(long nodeId, DirectedEdge incoming, DirectedEdge outgoing) {
            TurnoutBackend owner = resolve(nodeId);
            return owner == null ? TurnoutBackend.super.isConnected(nodeId, incoming, outgoing)
                    : owner.isConnected(nodeId, incoming, outgoing);
        }

        @Override
        public boolean isTurnAllowed(long nodeId, DirectedEdge incoming, DirectedEdge outgoing) {
            TurnoutBackend owner = resolve(nodeId);
            if (owner != null) return owner.isTurnAllowed(nodeId, incoming, outgoing);
            return true;
        }

        @Override
        public boolean requestSwitch(long nodeId, DirectedEdge incoming, DirectedEdge desiredOutgoing, UUID trainId) {
            if (incoming == null || desiredOutgoing == null) return false;
            for (Entry entry : entries) {
                if (!entry.ownsNode().test(nodeId)) continue;
                return entry.ownsEdge().test(incoming.edgeId()) && entry.ownsEdge().test(desiredOutgoing.edgeId())
                        && entry.host().turnoutBackend().orElseThrow()
                                .requestSwitch(nodeId, incoming, desiredOutgoing, trainId);
            }
            return false;
        }
    }

    private static final class CompositeSignalStateBackend implements SignalStateBackend {
        private final List<Entry> entries;

        CompositeSignalStateBackend(List<Entry> entries) {
            this.entries = entries;
        }

        @Override
        public void updateSubscriptions(UUID trainId, Set<Long> subscribeSignalIds, Set<Long> unsubscribeSignalIds) {
            for (Entry e : entries) {
                Set<Long> sub = filterIds(subscribeSignalIds, e.ownsSignal());
                Set<Long> unsub = filterIds(unsubscribeSignalIds, e.ownsSignal());
                if (!sub.isEmpty() || !unsub.isEmpty()) {
                    e.host().signalStateBackend().orElseThrow().updateSubscriptions(trainId, sub, unsub);
                }
            }
        }

        @Override
        public Optional<SignalState> currentSignalState(long signalId) {
            for (Entry e : entries) {
                if (e.ownsSignal().test(signalId)) {
                    return e.host().signalStateBackend().orElseThrow().currentSignalState(signalId);
                }
            }
            return Optional.empty();
        }

        @Override
        public List<TrackPointEvent> pointEventsOnEdge(long edgeId) {
            for (Entry e : entries) {
                if (e.ownsEdge().test(edgeId)) {
                    return e.host().signalStateBackend().orElseThrow().pointEventsOnEdge(edgeId);
                }
            }
            return List.of();
        }

        private static Set<Long> filterIds(Set<Long> ids, LongPredicate predicate) {
            if (ids == null || ids.isEmpty()) return Set.of();
            Set<Long> out = new LinkedHashSet<>();
            for (Long id : ids) {
                if (id != null && predicate.test(id)) out.add(id);
            }
            return out;
        }
    }

    private static final class CompositeOccupancyReporter implements OccupancyReporter {
        private final List<Entry> entries;

        CompositeOccupancyReporter(List<Entry> entries) {
            this.entries = entries;
        }

        @Override
        public void reportOccupancy(TrainSummary train, List<EdgeSpan> occupiedSpans) {
            Map<Entry, List<EdgeSpan>> buckets = new LinkedHashMap<>(entries.size());
            for (Entry e : entries) {
                buckets.put(e, new ArrayList<>());
            }
            if (occupiedSpans != null) {
                for (EdgeSpan span : occupiedSpans) {
                    if (span == null) continue;
                    for (Entry e : entries) {
                        if (e.ownsEdge().test(span.edgeId())) {
                            buckets.get(e).add(span);
                            break;
                        }
                    }
                }
            }
            // Always notify every backend (including empty span list when train leaves its tracks)
            // so stale occupancy is released immediately.
            for (var kv : buckets.entrySet()) {
                kv.getKey().host().occupancyReporter().orElseThrow().reportOccupancy(train, kv.getValue());
            }
        }

        @Override
        public void reportTrainRemoved(UUID trainId) {
            for (Entry e : entries) {
                e.host().occupancyReporter().orElseThrow().reportTrainRemoved(trainId);
            }
        }

        @Override
        public boolean reserveRoute(UUID trainId, List<DirectedEdge> edges) {
            Map<Entry, List<DirectedEdge>> buckets = new LinkedHashMap<>(entries.size());
            for (Entry e : entries) {
                buckets.put(e, new ArrayList<>());
            }
            if (edges != null) {
                for (DirectedEdge de : edges) {
                    if (de == null) continue;
                    for (Entry e : entries) {
                        if (e.ownsEdge().test(de.edgeId())) {
                            buckets.get(e).add(de);
                            break;
                        }
                    }
                }
            }
            boolean allOk = true;
            for (var kv : buckets.entrySet()) {
                List<DirectedEdge> list = kv.getValue();
                if (!list.isEmpty()) {
                    allOk &= kv.getKey().host().occupancyReporter().orElseThrow().reserveRoute(trainId, list);
                } else {
                    kv.getKey().host().occupancyReporter().orElseThrow().releaseReservation(trainId);
                }
            }
            return allOk;
        }

        @Override
        public void releaseReservation(UUID trainId) {
            for (Entry e : entries) {
                e.host().occupancyReporter().orElseThrow().releaseReservation(trainId);
            }
        }
    }

    private static final class CompositeAutomationBackend implements AutomationBackend {
        private final List<Entry> entries;
        private final TrainOperationListener listener;

        CompositeAutomationBackend(List<Entry> entries) {
            this.entries = entries;
            this.listener = new TrainOperationListener() {
                @Override
                public void onStationStopped(UUID trainId, String stationId, String platformId) {
                    for (Entry e : entries) {
                        e.host().automationBackend().orElseThrow().operationListener()
                                .onStationStopped(trainId, stationId, platformId);
                    }
                }

                @Override
                public void onDoorsStateChanged(UUID trainId, StationDirectoryFeed.DoorSide openSide) {
                    for (Entry e : entries) {
                        e.host().automationBackend().orElseThrow().operationListener()
                                .onDoorsStateChanged(trainId, openSide);
                    }
                }

                @Override
                public void onControlModeChanged(UUID trainId, ControlAuthority activeAuthority) {
                    for (Entry e : entries) {
                        e.host().automationBackend().orElseThrow().operationListener()
                                .onControlModeChanged(trainId, activeAuthority);
                    }
                }

                @Override
                public void onConsistTopologyChanged(UUID trainId, int carriageCount) {
                    for (Entry e : entries) {
                        e.host().automationBackend().orElseThrow().operationListener()
                                .onConsistTopologyChanged(trainId, carriageCount);
                    }
                }

                @Override
                public void onDerailed(UUID trainId, String reason) {
                    for (Entry e : entries) {
                        e.host().automationBackend().orElseThrow().operationListener()
                                .onDerailed(trainId, reason);
                    }
                }
            };
        }

        @Override
        public Optional<AutomationIntent> pollIntent(
                UUID trainId, RouteCursor headCursor, double currentSpeedMps, ControlAuthority activeAuthority) {
            if (headCursor != null) {
                long edgeId = headCursor.edgeId();
                for (Entry e : entries) {
                    if (e.ownsEdge().test(edgeId)) {
                        return e.host().automationBackend().orElseThrow()
                                .pollIntent(trainId, headCursor, currentSpeedMps, activeAuthority);
                    }
                }
                return Optional.empty();
            }
            for (Entry e : entries) {
                Optional<AutomationIntent> intent = e.host().automationBackend().orElseThrow()
                        .pollIntent(trainId, headCursor, currentSpeedMps, activeAuthority);
                if (intent.isPresent()) return intent;
            }
            return Optional.empty();
        }

        @Override
        public Optional<SchedulePort> schedulePort() {
            if (entries.size() == 1) return entries.get(0).host().automationBackend().orElseThrow().schedulePort();
            if (entries.stream().noneMatch(e -> e.host().automationBackend().orElseThrow().schedulePort().isPresent())) {
                return Optional.empty();
            }
            return Optional.of(new SchedulePort() {
                @Override
                public Optional<ScheduleSnapshot> readSchedule(UUID trainId) {
                    for (Entry e : entries) {
                        Optional<SchedulePort> port = e.host().automationBackend().orElseThrow().schedulePort();
                        if (port.isPresent()) {
                            Optional<ScheduleSnapshot> snap = port.get().readSchedule(trainId);
                            if (snap.isPresent()) return snap;
                        }
                    }
                    return Optional.empty();
                }

                @Override
                public boolean writeSchedule(UUID trainId, ScheduleSnapshot schedule) {
                    for (Entry e : entries) {
                        Optional<SchedulePort> port = e.host().automationBackend().orElseThrow().schedulePort();
                        if (port.isPresent() && port.get().writeSchedule(trainId, schedule)) {
                            return true;
                        }
                    }
                    return false;
                }
            });
        }

        @Override
        public Optional<RoutePreviewQuery> routePreview() {
            if (entries.size() == 1) return entries.get(0).host().automationBackend().orElseThrow().routePreview();
            if (entries.stream().noneMatch(e -> e.host().automationBackend().orElseThrow().routePreview().isPresent())) {
                return Optional.empty();
            }
            return Optional.of((trainId, lookaheadMeters) -> {
                for (Entry e : entries) {
                    Optional<RoutePreviewQuery> q = e.host().automationBackend().orElseThrow().routePreview();
                    if (q.isPresent()) {
                        Optional<RoutePreview> p = q.get().previewRoute(trainId, lookaheadMeters);
                        if (p.isPresent()) return p;
                    }
                }
                return Optional.empty();
            });
        }

        @Override
        public TrainOperationListener operationListener() {
            return listener;
        }
    }

    private static final class CompositeStationAssemblyPort implements ExternalStationAssemblyPort {
        private final List<Entry> entries;

        CompositeStationAssemblyPort(List<Entry> entries) {
            this.entries = entries;
        }

        @Override
        public AssemblyResult assembleAtStation(AssemblyRequest request) {
            long edgeId = request.targetCursor().edgeId();
            for (Entry e : entries) {
                if (e.ownsEdge().test(edgeId)) {
                    return e.host().stationAssemblyPort().orElseThrow().assembleAtStation(request);
                }
            }
            return AssemblyResult.fail("NO_BACKEND", "No station assembly backend owns edge " + edgeId);
        }

        @Override
        public AssemblyResult disassembleAtStation(DisassemblyRequest request) {
            if (entries.size() == 1) {
                return entries.get(0).host().stationAssemblyPort().orElseThrow().disassembleAtStation(request);
            }
            for (Entry e : entries) {
                AssemblyResult res = e.host().stationAssemblyPort().orElseThrow().disassembleAtStation(request);
                if (res.success()) return res;
            }
            return AssemblyResult.fail("NO_BACKEND", "No railway backend handled disassembly");
        }

        @Override
        public AssemblyResult relocateConsist(RelocationRequest request) {
            long edgeId = request.targetCursor().edgeId();
            for (Entry e : entries) {
                if (e.ownsEdge().test(edgeId)) {
                    return e.host().stationAssemblyPort().orElseThrow().relocateConsist(request);
                }
            }
            return AssemblyResult.fail("NO_BACKEND", "No station assembly backend owns edge " + edgeId);
        }
    }
}
