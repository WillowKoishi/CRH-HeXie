package willow.train.hexie.compat.create.signal;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TrainIconType;
import com.simibubi.create.content.trains.graph.EdgeData;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.SignalEdgeGroup;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.compat.create.shadow.CreateShadowTrainManager;
import willow.train.hexie.compat.create.shadow.RailwaysCompat;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge.CreateEdgeRef;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge.CreateNodeRef;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.feedback.ConsistMotionStep;
import willow.train.hexie.running.feedback.TrainMotionFeedbackSink;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.ArcLengthTable;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;
import willow.train.hexie.track.spi.BackendCapabilities;
import willow.train.hexie.track.spi.BackendCapabilities.BackendCapability;
import willow.train.hexie.track.spi.OccupancyReporter;
import willow.train.hexie.track.spi.RailwayBackendHost;
import willow.train.hexie.track.spi.TurnoutBackend;

/**
 * Pure SPI bridge connecting HeXie train occupancy and turnout queries to Create 6.0.10's
 * {@link SignalEdgeGroup} occupancy sets and {@link TrackNode}/{@link TrackEdge} switch topology.
 *
 * <p>Uses lightweight in-memory marker {@link Train} instances (NEVER added to
 * {@code Create.RAILWAYS.trains}, so zero world-save pollution or client sync overhead) to report
 * HeXie consists into Create's {@link SignalEdgeGroup#trains} every tick after Create's railway
 * tick clears and rebuilds group occupancy, guaranteeing clean release on removal/shutdown.</p>
 */
public final class CreateOccupancyBridge {
    private static final BackendCapabilities CAPABILITIES = BackendCapabilities.of(
            BackendCapability.TURNOUT_STATE,
            BackendCapability.TURNOUT_CONTROL,
            BackendCapability.SIGNALS,
            BackendCapability.POINT_EVENTS,
            BackendCapability.OCCUPANCY_FEEDBACK,
            BackendCapability.ROUTE_RESERVATION,
            BackendCapability.STATIONS_AND_LINES,
            BackendCapability.BACKEND_AUTOMATION,
            BackendCapability.ROUTE_PREVIEW,
            BackendCapability.PORTAL_LINKS);

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final Map<UUID, Train> VIRTUAL_MARKERS = new ConcurrentHashMap<>();
    private static final Map<UUID, Set<UUID>> OCCUPIED_GROUPS_BY_TRAIN = new ConcurrentHashMap<>();
    private static final Map<UUID, Set<UUID>> RESERVED_GROUPS_BY_TRAIN = new ConcurrentHashMap<>();
    private static final Map<String, Map<Long, Map<DirectedEdge, DirectedEdge>>> SWITCH_PREFS_BY_DIM =
            new ConcurrentHashMap<>();
    private static final MotionSink MOTION_SINK = new MotionSink();

    // CTT submits from tickServer HEAD and joins at TAIL, after NeoForge's Post event.
    // Only the submitting thread may join. A railway worker must never wait on itself.
    private static final ThreadLocal<Future<?>> RAILWAY_UPDATE = new ThreadLocal<>();
    private static final Set<SignalEdgeGroup> INVALID_INTERSECTIONS = ConcurrentHashMap.newKeySet();

    private static volatile boolean hadActiveMarkersLastTick = false;

    private CreateOccupancyBridge() {}

    /**
     * Registers HeXie's {@link RailwayBackendHost} provider, {@link TrainMotionFeedbackSink},
     * Create post-tick occupancy injection, and server-stopping cleanup (idempotent).
     */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForgeHexieServerState.addRailwayBackendProvider(
                "create",
                CreateTrackGraphBridge::isCreateEdge,
                CreateTrackGraphBridge::isCreateNode,
                CreatePointDirectory::isCreateSignal,
                CreateOccupancyBridge::backendHostForDimension);
        NeoForgeHexieServerState.addMotionFeedbackSink(MOTION_SINK);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, CreateOccupancyBridge::beforeServerPost);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, CreateOccupancyBridge::onOverworldTickPost);
        NeoForge.EVENT_BUS.addListener(CreateOccupancyBridge::onServerStopping);
    }

    public static void trackRailwayUpdate(Future<?> update) {
        RAILWAY_UPDATE.set(update);
    }

    private static void beforeServerPost(ServerTickEvent.Post event) {
        // Cab lookahead runs at NORMAL priority. The level may already have joined for markers.
        if (!finishRailwayUpdate(true) || INVALID_INTERSECTIONS.isEmpty()) return;
        // Create adds groups as it walks. A failed walk may leave a non-empty partial
        // cache, which would otherwise suppress rebuilding on the next query.
        for (SignalEdgeGroup group : INVALID_INTERSECTIONS) {
            group.intersectingResolved.clear();
            INVALID_INTERSECTIONS.remove(group);
        }
    }

    /** Wait only at tick boundaries. Earlier reads stay closed while the railway worker is busy. */
    public static boolean finishRailwayUpdate(boolean wait) {
        Future<?> update = RAILWAY_UPDATE.get();
        if (update == null) return true;
        if (!wait && !update.isDone()) return false;
        try {
            update.get();
            RAILWAY_UPDATE.remove();
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | CancellationException failed) {
            // CTT reports the worker failure at tick tail. Keep this tick closed.
            return false;
        }
    }

    /** Keep Create's complete intersection, reservation and addon checks, including SimuRail. */
    public static boolean isOccupiedUnless(SignalEdgeGroup group, Train self) {
        if (!finishRailwayUpdate(false) || INVALID_INTERSECTIONS.contains(group)) return true;
        try {
            return group.isOccupiedUnless(self);
        } catch (ConcurrentModificationException topologyChanged) {
            // Both lazy walkIntersecting and traversal of the resolved set can race a graph edit.
            // A failed read must never grant a turnout change or a signal reservation.
            INVALID_INTERSECTIONS.add(group);
            return true;
        }
    }

    /**
     * Checks whether a Create {@link SignalEdgeGroup} is occupied or reserved by any Create native
     * train or any OTHER HeXie train (excluding {@code selfTrainId}'s own virtual marker).
     */
    public static boolean isGroupOccupiedByOther(SignalEdgeGroup group, UUID selfTrainId) {
        if (group == null) {
            return false;
        }
        var shadowOpt = CreateShadowTrainManager.shadowTrain(selfTrainId);
        if (shadowOpt.isPresent()) {
            return isOccupiedUnless(group, shadowOpt.get());
        }
        Train selfMarker = selfTrainId != null ? VIRTUAL_MARKERS.get(selfTrainId) : null;
        return isOccupiedUnless(group, selfMarker);
    }

    private static RailwayBackendHost backendHostForDimension(String dimensionId) {
        String dim = CreateTrackGraphBridge.normalizeDimension(dimensionId);
        return RailwayBackendHost.builder()
                .capabilities(CAPABILITIES)
                .occupancyReporter(new CreateOccupancyReporter(dim))
                .turnoutBackend(new CreateTurnoutBackend(dim))
                .automationBackend(CreateShadowTrainManager.instance())
                .build();
    }

    private static Train markerFor(UUID trainId) {
        return VIRTUAL_MARKERS.computeIfAbsent(trainId, id -> {
            String shortId = id.toString().substring(0, 8);
            return new Train(
                    id,
                    null,
                    null,
                    List.of(),
                    List.of(),
                    true,
                    Component.literal("HeXie-" + shortId),
                    TrainIconType.getDefault(),
                    0);
        });
    }

    private static void updateTrainGroups(UUID trainId, Map<UUID, Set<UUID>> targetMap, Set<UUID> nextGroups) {
        if (trainId == null) {
            return;
        }
        Set<UUID> prevApplied = combinedGroups(trainId);
        if (nextGroups == null || nextGroups.isEmpty()) {
            targetMap.remove(trainId);
        } else {
            targetMap.put(trainId, Set.copyOf(nextGroups));
        }
        Set<UUID> nextApplied = combinedGroups(trainId);
        if (prevApplied.equals(nextApplied)) {
            return;
        }
        applyGroupDiff(trainId, prevApplied, nextApplied);
        if (nextApplied.isEmpty()) {
            VIRTUAL_MARKERS.remove(trainId);
        }
    }

    private static Set<UUID> combinedGroups(UUID trainId) {
        Set<UUID> occ = OCCUPIED_GROUPS_BY_TRAIN.get(trainId);
        Set<UUID> res = RESERVED_GROUPS_BY_TRAIN.get(trainId);
        if ((occ == null || occ.isEmpty()) && (res == null || res.isEmpty())) {
            return Set.of();
        }
        if (res == null || res.isEmpty()) {
            return occ;
        }
        if (occ == null || occ.isEmpty()) {
            return res;
        }
        Set<UUID> merged = new HashSet<>(occ.size() + res.size());
        merged.addAll(occ);
        merged.addAll(res);
        return merged;
    }

    private static void applyGroupDiff(UUID trainId, Set<UUID> prevGroups, Set<UUID> nextGroups) {
        // The level-post pass reapplies the current marker set after Create clears it.
        if (!finishRailwayUpdate(false)) return;
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (railways == null || railways.signalEdgeGroups == null) {
            return;
        }
        Train marker = nextGroups.isEmpty() ? VIRTUAL_MARKERS.get(trainId) : markerFor(trainId);
        if (marker == null) {
            return;
        }
        for (UUID oldId : prevGroups) {
            if (!nextGroups.contains(oldId)) {
                SignalEdgeGroup group = railways.signalEdgeGroups.get(oldId);
                if (group != null) {
                    group.trains.remove(marker);
                }
            }
        }
        for (UUID newId : nextGroups) {
            if (!prevGroups.contains(newId)) {
                SignalEdgeGroup group = railways.signalEdgeGroups.get(newId);
                if (group != null) {
                    group.trains.add(marker);
                }
            }
        }
    }

    /** A newly attached shadow replaces the temporary occupancy marker in the same tick. */
    public static void onShadowAttached(UUID trainId) {
        releaseTrain(trainId);
    }

    private static void releaseTrain(UUID trainId) {
        if (trainId == null) {
            return;
        }
        Set<UUID> prev = combinedGroups(trainId);
        OCCUPIED_GROUPS_BY_TRAIN.remove(trainId);
        RESERVED_GROUPS_BY_TRAIN.remove(trainId);
        Train marker = VIRTUAL_MARKERS.remove(trainId);
        if (marker == null || prev.isEmpty() || !finishRailwayUpdate(false)) {
            return;
        }
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (railways == null || railways.signalEdgeGroups == null) {
            return;
        }
        for (UUID groupId : prev) {
            SignalEdgeGroup group = railways.signalEdgeGroups.get(groupId);
            if (group != null) {
                group.trains.remove(marker);
            }
        }
    }

    private static void releaseAll() {
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (railways != null && railways.signalEdgeGroups != null) {
            for (Map.Entry<UUID, Train> entry : VIRTUAL_MARKERS.entrySet()) {
                Train marker = entry.getValue();
                for (UUID groupId : combinedGroups(entry.getKey())) {
                    SignalEdgeGroup group = railways.signalEdgeGroups.get(groupId);
                    if (group != null) {
                        group.trains.remove(marker);
                    }
                }
            }
        }
        VIRTUAL_MARKERS.clear();
        OCCUPIED_GROUPS_BY_TRAIN.clear();
        RESERVED_GROUPS_BY_TRAIN.clear();
        SWITCH_PREFS_BY_DIM.clear();
        hadActiveMarkersLastTick = false;
    }

    /**
     * Runs immediately after Create's {@code GlobalRailwayManager.tick(overworld)} (which clears
     * {@code SignalEdgeGroup.trains} each tick) to re-apply active HeXie train markers and refresh
     * Create's {@link SignalBoundary} block states.
     */
    private static void onOverworldTickPost(LevelTickEvent.Post event) {
        Level level = event.getLevel();
        if (level == null || level.isClientSide() || level.dimension() != Level.OVERWORLD) {
            return;
        }
        if (OCCUPIED_GROUPS_BY_TRAIN.isEmpty() && RESERVED_GROUPS_BY_TRAIN.isEmpty() && !hadActiveMarkersLastTick) {
            return;
        }
        if (!finishRailwayUpdate(true)) return;
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (railways == null || railways.signalEdgeGroups == null) {
            return;
        }

        // Prune any stale train IDs no longer present in TrainSimulationWorld (prevents stuck reds).
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim != null && !OCCUPIED_GROUPS_BY_TRAIN.isEmpty()) {
            for (UUID trainId : List.copyOf(OCCUPIED_GROUPS_BY_TRAIN.keySet())) {
                if (sim.runtimeState(trainId).isEmpty()) {
                    releaseTrain(trainId);
                }
            }
        }

        boolean hasMarkers = false;
        Set<UUID> touchedTrains = new HashSet<>(OCCUPIED_GROUPS_BY_TRAIN.keySet());
        touchedTrains.addAll(RESERVED_GROUPS_BY_TRAIN.keySet());

        for (UUID trainId : touchedTrains) {
            // When a passive HexieShadowTrain owns this consist in Create.RAILWAYS, avoid adding a
            // second duplicate virtual marker to the same SignalEdgeGroups.
            if (CreateShadowTrainManager.shadowTrain(trainId).isPresent()) {
                continue;
            }
            Set<UUID> groups = combinedGroups(trainId);
            if (groups.isEmpty()) {
                continue;
            }
            Train marker = markerFor(trainId);
            for (UUID groupId : groups) {
                SignalEdgeGroup group = railways.signalEdgeGroups.get(groupId);
                if (group != null) {
                    group.trains.add(marker);
                    hasMarkers = true;
                }
            }
        }

        if ((hasMarkers || hadActiveMarkersLastTick) && railways.trackNetworks != null) {
            for (TrackGraph graph : railways.trackNetworks.values()) {
                if (graph != null && !graph.isEmpty()) {
                    graph.tickPoints(false);
                }
            }
        }
        hadActiveMarkersLastTick = hasMarkers;
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        RAILWAY_UPDATE.remove();
        INVALID_INTERSECTIONS.clear();
        releaseAll();
    }

    private static void collectEdgeSpanGroups(
            String dimensionId, long hexieEdgeId, double startS, double endS, Set<UUID> outGroups) {
        Optional<CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dimensionId, hexieEdgeId);
        if (refOpt.isEmpty()) {
            return;
        }
        CreateEdgeRef ref = refOpt.get();
        TrackGraph graph = ref.graph();
        TrackEdge edge = ref.edge();
        EdgeData edgeData = edge.getEdgeData();
        if (edgeData == null) {
            return;
        }
        double createLen = edge.getLength();
        if (!Double.isFinite(createLen) || createLen <= 1e-6) {
            UUID fallback = edgeData.getEffectiveEdgeGroupId(graph);
            if (fallback != null) {
                outGroups.add(fallback);
            }
            return;
        }

        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dimensionId);
        var table = net != null && net.hasEdge(hexieEdgeId) ? net.arcLength(hexieEdgeId).table() : null;
        double posA = toCreateEdgePosition(ref, table, startS);
        double posB = startS == endS ? posA : toCreateEdgePosition(ref, table, endS);
        double lo = Math.min(posA, posB);
        double hi = Math.max(posA, posB);

        addGroupAt(graph, edgeData, lo, outGroups);
        if (hi - lo > 1e-4) {
            addGroupAt(graph, edgeData, hi, outGroups);
            if (edgeData.hasSignalBoundaries()) {
                for (TrackEdgePoint point : edgeData.getPoints()) {
                    if (point instanceof SignalBoundary boundary) {
                        double pLoc = boundary.getLocationOn(edge);
                        if (pLoc >= lo - 1e-4 && pLoc <= hi + 1e-4) {
                            UUID g1 = boundary.getGroup(edge.node1);
                            UUID g2 = boundary.getGroup(edge.node2);
                            if (g1 != null) outGroups.add(g1);
                            if (g2 != null) outGroups.add(g2);
                        }
                    }
                }
            }
        }
    }

    private static void collectWholeEdgeGroups(String dimensionId, long hexieEdgeId, Set<UUID> outGroups) {
        Optional<CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dimensionId, hexieEdgeId);
        if (refOpt.isEmpty()) {
            return;
        }
        CreateEdgeRef ref = refOpt.get();
        EdgeData edgeData = ref.edge().getEdgeData();
        if (edgeData == null) {
            return;
        }
        if (!edgeData.hasSignalBoundaries()) {
            UUID g = edgeData.getEffectiveEdgeGroupId(ref.graph());
            if (g != null) {
                outGroups.add(g);
            }
            return;
        }
        addGroupAt(ref.graph(), edgeData, 0.0, outGroups);
        addGroupAt(ref.graph(), edgeData, ref.edge().getLength(), outGroups);
        for (TrackEdgePoint point : edgeData.getPoints()) {
            if (point instanceof SignalBoundary boundary) {
                UUID g1 = boundary.getGroup(ref.edge().node1);
                UUID g2 = boundary.getGroup(ref.edge().node2);
                if (g1 != null) outGroups.add(g1);
                if (g2 != null) outGroups.add(g2);
            }
        }
    }

    private static void addGroupAt(TrackGraph graph, EdgeData edgeData, double createPos, Set<UUID> out) {
        UUID groupId = edgeData.getGroupAtPosition(graph, createPos);
        if (groupId == null) {
            groupId = edgeData.getEffectiveEdgeGroupId(graph);
        }
        if (groupId != null) {
            out.add(groupId);
        }
    }

    private static double toCreateEdgePosition(CreateEdgeRef ref, ArcLengthTable table, double sM) {
        double length = table == null ? ref.edge().getLength() : table.lengthM();
        double frac = table != null && ref.edge().isTurn() ? table.sampleFractionAtDistance(sM)
                : Math.clamp(sM / length, 0.0, 1.0);
        double orientedFrac = ref.edgeInverted() ? (1.0 - frac) : frac;
        return orientedFrac * ref.edge().getLength();
    }

    private static final class CreateOccupancyReporter implements OccupancyReporter {
        private final String dimensionId;

        CreateOccupancyReporter(String dimensionId) {
            this.dimensionId = dimensionId;
        }

        @Override
        public void reportOccupancy(TrainSummary train, List<EdgeSpan> occupiedSpans) {
            if (train == null) {
                return;
            }
            Set<UUID> groups = new HashSet<>();
            if (occupiedSpans != null) {
                for (EdgeSpan span : occupiedSpans) {
                    if (span != null && CreateTrackGraphBridge.isCreateEdge(span.edgeId())) {
                        collectEdgeSpanGroups(dimensionId, span.edgeId(), span.startS(), span.endS(), groups);
                    }
                }
            }
            updateTrainGroups(train.trainId(), OCCUPIED_GROUPS_BY_TRAIN, groups);
        }

        @Override
        public void reportTrainRemoved(UUID trainId) {
            releaseTrain(trainId);
        }

        @Override
        public boolean reserveRoute(UUID trainId, List<DirectedEdge> edges) {
            if (trainId == null) {
                return true;
            }
            Set<UUID> groups = new HashSet<>();
            if (edges != null) {
                for (DirectedEdge de : edges) {
                    if (de != null && CreateTrackGraphBridge.isCreateEdge(de.edgeId())) {
                        collectWholeEdgeGroups(dimensionId, de.edgeId(), groups);
                    }
                }
            }
            updateTrainGroups(trainId, RESERVED_GROUPS_BY_TRAIN, groups);
            return true;
        }

        @Override
        public void releaseReservation(UUID trainId) {
            updateTrainGroups(trainId, RESERVED_GROUPS_BY_TRAIN, Set.of());
        }
    }

    private static final class MotionSink implements TrainMotionFeedbackSink {
        @Override
        public void onMotionStep(ConsistMotionStep step) {
            if (step == null) {
                return;
            }
            UUID trainId = step.trainId();
            // Shadow-owned consists report native occupancy directly via HexieShadowTrain's Create graph points;
            // adding a separate virtual marker here would make the train see its own marker as a red-signal blocker!
            if (CreateShadowTrainManager.shadowTrain(trainId).isPresent()) {
                return;
            }
            TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
            TrainSimulationWorld.ConsistState state = sim != null
                    ? sim.runtimeState(trainId).orElse(null)
                    : null;
            String dim = state != null
                    ? CreateTrackGraphBridge.normalizeDimension(state.dimensionId())
                    : "minecraft:overworld";

            Set<UUID> groups = new HashSet<>();
            double minRoute = Double.POSITIVE_INFINITY;
            double maxRoute = Double.NEGATIVE_INFINITY;
            for (ConsistMotionStep.BogeyTrackSample bogey : step.bogeySamples()) {
                if (CreateTrackGraphBridge.isCreateEdge(bogey.edgeId())) {
                    collectEdgeSpanGroups(dim, bogey.edgeId(), bogey.edgeArcLengthM(), bogey.edgeArcLengthM(), groups);
                }
                double d = bogey.routeDistanceM();
                if (Double.isFinite(d)) {
                    if (d < minRoute) minRoute = d;
                    if (d > maxRoute) maxRoute = d;
                }
            }

            // Cover every intermediate Create edge spanned by the consist body between tail and head bogeys.
            RouteBinding binding = state != null ? state.routeBinding() : null;
            if (binding != null && Double.isFinite(minRoute) && Double.isFinite(maxRoute) && maxRoute > minRoute) {
                TrackRoute route = binding.route();
                double lo = Math.clamp(minRoute, route.minimumDistance(), route.maximumDistance());
                double hi = Math.clamp(maxRoute, route.minimumDistance(), route.maximumDistance());
                int firstSeg = route.segmentIndex(lo);
                int lastSeg = route.segmentIndex(hi);
                List<DirectedEdge> edges = binding.edges();
                for (int i = firstSeg; i <= lastSeg; i++) {
                    DirectedEdge de = edges.get(i);
                    if (!CreateTrackGraphBridge.isCreateEdge(de.edgeId())) {
                        continue;
                    }
                    double segStart = route.segmentStart(i);
                    double segLen = route.segmentLength(i);
                    double localLo = Math.clamp(lo - segStart, 0.0, segLen);
                    double localHi = Math.clamp(hi - segStart, 0.0, segLen);
                    double edgeLo = de.direction() == Direction.FORWARD ? localLo : segLen - localHi;
                    double edgeHi = de.direction() == Direction.FORWARD ? localHi : segLen - localLo;
                    collectEdgeSpanGroups(dim, de.edgeId(), edgeLo, edgeHi, groups);
                }
            }

            updateTrainGroups(trainId, OCCUPIED_GROUPS_BY_TRAIN, groups);
        }

        @Override
        public void onConsistRemoved(UUID trainId) {
            releaseTrain(trainId);
        }
    }

    private static final class CreateTurnoutBackend implements TurnoutBackend {
        private final String dimensionId;

        CreateTurnoutBackend(String dimensionId) {
            this.dimensionId = dimensionId;
        }

        @Override
        public Optional<UUID> physicalGraph(long edgeId) {
            return CreateTrackGraphBridge.lookupEdge(dimensionId, edgeId).map(ref -> ref.graph().id);
        }

        @Override
        public Optional<TurnoutState> queryTurnout(long nodeId) {
            Optional<CreateNodeRef> nodeRefOpt = CreateTrackGraphBridge.lookupNode(dimensionId, nodeId);
            if (nodeRefOpt.isEmpty()) {
                return Optional.empty();
            }
            boolean junction = false;
            boolean occupied = false;
            for (CreateNodeRef ref = nodeRefOpt.get(); ref != null; ref = ref.next()) {
                var conns = ref.graph().getConnectionsFrom(ref.node());
                if (conns == null) continue;
                CreateNodeRef partner = ref.nextPartner();
                var across = partner == null ? null : partner.graph().getConnectionsFrom(partner.node());
                if (conns.size() + (across == null ? 0 : across.size()) <= 2) continue;
                junction = true;
                if (isJunctionOccupied(ref.graph(), conns)
                        || (across != null && isJunctionOccupied(partner.graph(), across))) {
                    occupied = true;
                    break;
                }
            }
            if (!junction) return Optional.empty();
            TurnoutLockState lockState = occupied ? TurnoutLockState.OCCUPIED : TurnoutLockState.FREE;

            Map<DirectedEdge, DirectedEdge> active = Map.of();
            Map<Long, Map<DirectedEdge, DirectedEdge>> dimPrefs = SWITCH_PREFS_BY_DIM.get(dimensionId);
            if (dimPrefs != null) {
                Map<DirectedEdge, DirectedEdge> nodePrefs = dimPrefs.get(nodeId);
                if (nodePrefs != null && !nodePrefs.isEmpty()) {
                    Map<DirectedEdge, DirectedEdge> valid = new HashMap<>();
                    for (Map.Entry<DirectedEdge, DirectedEdge> e : nodePrefs.entrySet()) {
                        if (isTurnAllowed(nodeId, e.getKey(), e.getValue())) {
                            valid.put(e.getKey(), e.getValue());
                        }
                    }
                    active = valid;
                }
            }
            return Optional.of(new TurnoutState(nodeId, active, lockState));
        }

        @Override
        public boolean isConnected(long nodeId, DirectedEdge incoming, DirectedEdge outgoing) {
            return checkConnection(nodeId, incoming, outgoing, false);
        }

        @Override
        public boolean isTurnAllowed(long nodeId, DirectedEdge incoming, DirectedEdge outgoing) {
            return checkConnection(nodeId, incoming, outgoing, true);
        }

        private boolean checkConnection(long nodeId, DirectedEdge incoming, DirectedEdge outgoing, boolean checkSwitch) {
            if (incoming == null || outgoing == null || incoming.reverse().equals(outgoing)) {
                return false;
            }
            if (!CreateTrackGraphBridge.isCreateEdge(incoming.edgeId())
                    || !CreateTrackGraphBridge.isCreateEdge(outgoing.edgeId())) {
                // Hybrid junctions still follow the other backend's rules.
                return true;
            }
            Optional<CreateEdgeRef> inRefOpt = CreateTrackGraphBridge.lookupEdge(dimensionId, incoming.edgeId());
            Optional<CreateEdgeRef> outRefOpt = CreateTrackGraphBridge.lookupEdge(dimensionId, outgoing.edgeId());
            if (inRefOpt.isEmpty() || outRefOpt.isEmpty()) {
                return false;
            }

            CreateEdgeRef inRef = inRefOpt.get();
            CreateEdgeRef outRef = outRefOpt.get();
            // Resolve both directions on their own live graphs. The node index is position-based
            // and cannot distinguish a real RailX split from two unrelated endpoints.
            TrackEdge createIn = resolveDirectedCreateEdge(inRef, incoming.direction());
            TrackEdge createOut = resolveDirectedCreateEdge(outRef, outgoing.direction());
            if (createIn == null || createOut == null
                    || CreateTrackGraphBridge.nodeId(createIn.node2.getLocation()) != nodeId
                    || !createIn.node2.getLocation().equals(createOut.node1.getLocation())
                    || createIn.node1.getLocation().equals(createOut.node2.getLocation())) {
                return false;
            }
            if (inRef.graph() != outRef.graph()) {
                if (!outRef.graph().id.equals(RailxCompat.splitTarget(createIn.node2))
                        || !inRef.graph().id.equals(RailxCompat.splitTarget(createOut.node1))) {
                    return false;
                }
            }
            return !checkSwitch || RailwaysCompat.canTravel(createIn, createOut);
        }

        private static TrackEdge resolveDirectedCreateEdge(CreateEdgeRef ref, Direction direction) {
            TrackGraph graph = ref.graph();
            TrackNode from = direction == Direction.FORWARD ? ref.from() : ref.to();
            TrackNode to = direction == Direction.FORWARD ? ref.to() : ref.from();
            TrackNode a = graph.locateNode(from.getLocation());
            TrackNode b = graph.locateNode(to.getLocation());
            if (a == null || b == null) return null;
            Map<TrackNode, TrackEdge> conns = graph.getConnectionsFrom(a);
            return conns != null ? conns.get(b) : null;
        }

        @Override
        public boolean requestSwitch(
                long nodeId, DirectedEdge incoming, DirectedEdge desiredOutgoing, UUID trainId) {
            if (!finishRailwayUpdate(false) || !isTurnAllowed(nodeId, incoming, desiredOutgoing)) {
                return false;
            }
            Optional<CreateNodeRef> nodeRefOpt = CreateTrackGraphBridge.lookupNode(dimensionId, nodeId);
            if (nodeRefOpt.isEmpty()) {
                return false;
            }
            DirectedEdge previous = SWITCH_PREFS_BY_DIM
                    .computeIfAbsent(dimensionId, k -> new ConcurrentHashMap<>())
                    .computeIfAbsent(nodeId, k -> new ConcurrentHashMap<>())
                    .put(incoming, desiredOutgoing);
            if (!desiredOutgoing.equals(previous)) {
                TrackNetwork network = NeoForgeHexieServerState.trackNetwork(dimensionId);
                if (network != null) network.invalidateConnections();
            }
            return true;
        }

        private static boolean isJunctionOccupied(TrackGraph graph, Map<TrackNode, TrackEdge> conns) {
            if (!finishRailwayUpdate(false)) return true;
            GlobalRailwayManager railways = Create.RAILWAYS;
            if (railways == null || railways.signalEdgeGroups == null) {
                return false;
            }
            UUID previousGroup = null;
            for (TrackEdge edge : conns.values()) {
                if (edge == null || edge.getEdgeData() == null) {
                    continue;
                }
                UUID groupId = edge.getEdgeData().getGroupAtPosition(graph, 0.0);
                if (groupId == null) {
                    groupId = edge.getEdgeData().getEffectiveEdgeGroupId(graph);
                }
                if (groupId != null && !groupId.equals(previousGroup)) {
                    previousGroup = groupId;
                    SignalEdgeGroup group = railways.signalEdgeGroups.get(groupId);
                    if (group != null && isOccupiedUnless(group, null)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
