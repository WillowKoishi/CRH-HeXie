package willow.train.hexie.compat.mtr.signal;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.mtr.core.data.Rail;
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2LongAVLTreeMap;
import willow.train.hexie.compat.mtr.automation.MtrServiceController;
import willow.train.hexie.compat.mtr.mixin.RailColorsAccessor;
import willow.train.hexie.compat.mtr.mixin.RailSignalAccessor;
import willow.train.hexie.compat.mtr.track.MtrSimulatorAccess;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.RailSnapshot;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.SimulatorSnapshot;
import willow.train.hexie.compat.mtr.track.MtrTurnoutBackend;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.feedback.ConsistMotionStep;
import willow.train.hexie.running.feedback.TrainMotionFeedbackSink;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.graph.TrackRoute;
import willow.train.hexie.track.spi.BackendCapabilities;
import willow.train.hexie.track.spi.BackendCapabilities.BackendCapability;
import willow.train.hexie.track.spi.OccupancyReporter;
import willow.train.hexie.track.spi.RailwayBackendHost;
import willow.train.hexie.track.spi.SignalState;
import willow.train.hexie.track.spi.SignalState.ClearanceKind;
import willow.train.hexie.track.spi.SignalStateBackend;
import willow.train.hexie.track.spi.TrackPointEvent;

/**
 * Bidirectional occupancy &amp; signal-state bridge between HeXie consists and MTR 4.1 TSC {@link Rail}
 * color-block reservations.
 *
 * <p>Each HeXie consist receives a deterministic non-zero {@code mtrVehicleId} ({@code 0x4858_...})
 * that never collides with MTR's {@code 0L} manual-block sentinel or native Siding/Vehicle IDs.
 * Every TSC {@link Simulator} tick (via {@code MixinSimulatorTick}, after {@code Rail.tick2} and
 * before {@code Siding.simulateVehicles}), occupied MTR rails are reserved with {@code CURRENTLY_RESERVE}
 * so native MTR trains brake and stop behind HeXie consists and physical 3D MTR signal lights turn RED.</p>
 */
public final class MtrOccupancyBridge {
    public static final Id MTR_SIGNAL_SYSTEM_ID = new Id("mtr", "color_block");

    private static final BackendCapabilities CAPABILITIES = BackendCapabilities.of(
            BackendCapability.CANT_SUPERELEVATION,
            BackendCapability.SIGNALS,
            BackendCapability.OCCUPANCY_FEEDBACK,
            BackendCapability.ROUTE_RESERVATION,
            BackendCapability.STATIONS_AND_LINES);

    private static final double PIDS_LOOKAHEAD_M = 2400.0;

    /** Live snapshot of one HeXie consist currently occupying/approaching MTR rails in a dimension. */
    public record HeXieMtrTrainState(
            UUID trainId,
            long mtrVehicleId,
            String displayName,
            int carriageCount,
            double speedMps,
            Set<String> occupiedRailHexIds,
            Set<String> reservedRailHexIds,
            Map<String, Double> aheadRailDistanceM,
            long updatedAtMillis) {}

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final Map<String, Map<UUID, HeXieMtrTrainState>> TRAINS_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<UUID, String> TRAIN_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<Long, String>> SIGNAL_ID_TO_RAIL_HEX_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<Long, Boolean>> SIGNAL_ID_FORWARD_BY_DIM = new ConcurrentHashMap<>();
    private static final MotionSink MOTION_SINK = new MotionSink();

    private MtrOccupancyBridge() {}

    /** Registers the MTR {@link RailwayBackendHost} provider, motion feedback sink, and shutdown hook. */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForgeHexieServerState.addRailwayBackendProvider(
                "mtr",
                MtrTrackGraphBridge::isMtrEdge,
                MtrTrackGraphBridge::isMtrNode,
                MtrTrackGraphBridge::isMtrSignal,
                MtrOccupancyBridge::backendHostForDimension);
        NeoForgeHexieServerState.addMotionFeedbackSink(MOTION_SINK);
        NeoForge.EVENT_BUS.addListener(MtrOccupancyBridge::onServerStopping);
        NeoForge.EVENT_BUS.addListener(MtrOccupancyBridge::pruneDetachedTrains);
    }

    /** Deterministic non-zero MTR vehicle ID for a HeXie consist ({@code 0x4858_...}, never 0). */
    public static long mtrVehicleId(UUID trainId) {
        if (trainId == null) return 0x4858_0000_0000_0001L;
        long low = (trainId.getMostSignificantBits() ^ Long.rotateLeft(trainId.getLeastSignificantBits(), 13))
                & 0x0000_FFFF_FFFF_FFFFL;
        if (low == 0L) low = 1L;
        return 0x4858_0000_0000_0000L | low;
    }

    /** Registers mapping from a {@code 0x78} MTR signal anchor ID to its guarded MTR rail hex ID. */
    public static void registerSignalMapping(String mcDim, long signalId, String railHexId, boolean forward) {
        String dim = MtrSimulatorAccess.normalizeMcDimension(mcDim);
        SIGNAL_ID_TO_RAIL_HEX_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>()).put(signalId, railHexId);
        SIGNAL_ID_FORWARD_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>()).put(signalId, forward);
    }

    public static void unregisterSignalMapping(String mcDim, long signalId) {
        String dim = MtrSimulatorAccess.normalizeMcDimension(mcDim);
        Map<Long, String> m = SIGNAL_ID_TO_RAIL_HEX_BY_DIM.get(dim);
        if (m != null) m.remove(signalId);
        Map<Long, Boolean> f = SIGNAL_ID_FORWARD_BY_DIM.get(dim);
        if (f != null) f.remove(signalId);
    }

    /** Returns an immutable snapshot of active HeXie consists currently on MTR rails in {@code mcDim}. */
    public static List<HeXieMtrTrainState> snapshotTrainStates(String mcDim) {
        Map<UUID, HeXieMtrTrainState> map = TRAINS_BY_DIM.get(MtrSimulatorAccess.normalizeMcDimension(mcDim));
        if (map == null || map.isEmpty()) return List.of();
        return List.copyOf(map.values());
    }

    /**
     * Checks whether a {@link RailSnapshot}'s color signal block is occupied by any train other than
     * {@code selfMtrVehicleId} (including MTR native trains, redstone-forced {@code 0L} blocks, and other HeXie trains).
     */
    public static boolean isRailBlockedByOther(String dimension, RailSnapshot rail, long selfMtrVehicleId) {
        if (rail == null || !rail.hasSignals()) return false;
        for (long occupant : MtrTrackGraphBridge.blockedColors(dimension, rail.railHexId()).values()) {
            if (occupant != selfMtrVehicleId) return true;
        }
        return false;
    }

    /**
     * Invoked on the TSC {@link Simulator} thread every tick via {@code MixinSimulatorTick} right after
     * {@code Rail.tick2} and right before {@code Siding.simulateVehicles}.
     *
     * <p>Reserves every MTR {@link Rail} occupied by HeXie consists with each consist's unique
     * {@code mtrVehicleId} so MTR native trains stop safely behind HeXie trains and 3D MTR signal lights
     * update automatically via {@code Rail.tick1}.</p>
     */
    public static void applyHeXieOccupancyOnSimulatorThread(Simulator simulator) {
        if (TRAIN_DIM.isEmpty() || simulator == null || simulator.railIdMap == null || simulator.railIdMap.isEmpty()) {
            return;
        }
        String mcDim = MtrSimulatorAccess.toMcDimensionId(simulator.dimension);
        Map<UUID, HeXieMtrTrainState> trains = TRAINS_BY_DIM.get(mcDim);
        if (trains == null || trains.isEmpty()) {
            return;
        }
        // Parked consists can sleep indefinitely without motion steps. Only the server owns their lifetime.
        for (HeXieMtrTrainState state : trains.values()) {
            long vid = state.mtrVehicleId();
            for (String railHexId : state.occupiedRailHexIds()) {
                Rail rail = simulator.railIdMap.get(railHexId);
                if (rail == null) continue;
                var colors = ((RailColorsAccessor) (Object) rail).hexie$signalColors();
                if (colors.isEmpty()) continue;
                RailSignalAccessor acc = (RailSignalAccessor) (Object) rail;
                boolean alreadyBlocked = acc.hexie$isBlocked(vid, Rail.BlockReservation.CURRENTLY_RESERVE);
                if (alreadyBlocked) {
                    // Ensure our physical presence on this rail is always recorded even if another train pre-reserved it.
                    Long2LongAVLTreeMap cur = acc.hexie$getCurrentlyBlockedVehicleIds();
                    if (cur != null) {
                        for (int i = 0; i < colors.size(); i++) {
                            cur.put(colors.getLong(i), vid);
                        }
                    }
                }
            }
        }
        // Physical occupancy takes priority. Stop pre-reserving at the first refused block.
        for (HeXieMtrTrainState state : trains.values()) {
            long vid = state.mtrVehicleId();
            var trip = MtrServiceController.trip(state.trainId());
            if (trip != null && mcDim.equals(trip.binding().dimension())) {
                for (String id : trip.requestedRails()) {
                    Rail rail = simulator.railIdMap.get(id);
                    if (rail == null || ((RailSignalAccessor) (Object) rail)
                            .hexie$isBlocked(vid, Rail.BlockReservation.PRE_RESERVE)) break;
                }
            }
            for (String railHexId : state.reservedRailHexIds()) {
                if (state.occupiedRailHexIds().contains(railHexId)) continue;
                Rail rail = simulator.railIdMap.get(railHexId);
                if (rail == null || ((RailColorsAccessor) (Object) rail).hexie$signalColors().isEmpty()) continue;
                ((RailSignalAccessor) (Object) rail).hexie$isBlocked(vid, Rail.BlockReservation.PRE_RESERVE);
            }
        }
    }

    private static RailwayBackendHost backendHostForDimension(String dimensionId) {
        String dim = MtrSimulatorAccess.normalizeMcDimension(dimensionId);
        return RailwayBackendHost.builder()
                .capabilities(CAPABILITIES)
                .occupancyReporter(new MtrOccupancyReporter(dim))
                .turnoutBackend(new MtrTurnoutBackend(dim))
                .signalStateBackend(new MtrSignalStateBackend(dim))
                .build();
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        TRAINS_BY_DIM.clear();
        TRAIN_DIM.clear();
        SIGNAL_ID_TO_RAIL_HEX_BY_DIM.clear();
        SIGNAL_ID_FORWARD_BY_DIM.clear();
    }

    private static void pruneDetachedTrains(ServerTickEvent.Post event) {
        if (TRAIN_DIM.isEmpty() || event.getServer().getTickCount() % 20 != 0) return;
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        TRAIN_DIM.forEach((id, dim) -> {
            var state = sim.runtimeState(id).orElse(null);
            if (state == null || state.routeBinding() == null
                    || !dim.equals(MtrSimulatorAccess.normalizeMcDimension(state.dimensionId()))) {
                removeTrain(id);
            }
        });
    }

    private static void removeTrain(UUID trainId) {
        if (trainId == null) return;
        String oldDim = TRAIN_DIM.remove(trainId);
        if (oldDim != null) {
            Map<UUID, HeXieMtrTrainState> m = TRAINS_BY_DIM.get(oldDim);
            if (m != null) m.remove(trainId);
        }
        for (Map<UUID, HeXieMtrTrainState> m : TRAINS_BY_DIM.values()) {
            m.remove(trainId);
        }
    }

    private static void updateTrainFromSpans(
            String dim,
            UUID trainId,
            String displayName,
            int carriageCount,
            double speedMps,
            Set<String> occupiedHexIds,
            Map<String, Double> aheadDistByHexId) {
        if (trainId == null) return;
        HeXieMtrTrainState old = TRAINS_BY_DIM.getOrDefault(dim, Map.of()).get(trainId);
        publishTrain(dim, trainId, displayName, carriageCount, speedMps, occupiedHexIds,
                old == null ? Set.of() : old.reservedRailHexIds(), aheadDistByHexId);
    }

    private static void publishTrain(
            String dim, UUID trainId, String displayName, int carriageCount, double speedMps,
            Set<String> occupiedHexIds, Set<String> reserved, Map<String, Double> aheadDistByHexId) {
        String prevDim = TRAIN_DIM.get(trainId);
        if (occupiedHexIds.isEmpty() && reserved.isEmpty() && aheadDistByHexId.isEmpty()) {
            if (dim.equals(prevDim)) removeTrain(trainId);
            return;
        }
        if (prevDim != null && !prevDim.equals(dim)) {
            Map<UUID, HeXieMtrTrainState> oldMap = TRAINS_BY_DIM.get(prevDim);
            if (oldMap != null) oldMap.remove(trainId);
        }
        TRAIN_DIM.put(trainId, dim);
        TRAINS_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>())
                .put(trainId, new HeXieMtrTrainState(
                        trainId,
                        mtrVehicleId(trainId),
                        displayName == null ? "" : displayName,
                        Math.max(1, carriageCount),
                        Double.isFinite(speedMps) ? speedMps : 0.0,
                        Set.copyOf(occupiedHexIds),
                        Set.copyOf(reserved),
                        aheadDistByHexId,
                        System.currentTimeMillis()));
    }

    private static final class MtrOccupancyReporter implements OccupancyReporter {
        private final String dim;

        MtrOccupancyReporter(String dim) {
            this.dim = dim;
        }

        @Override
        public void reportOccupancy(TrainSummary train, List<EdgeSpan> occupiedSpans) {
            if (train == null) return;
            if (train.derailed() || occupiedSpans == null || occupiedSpans.isEmpty()) {
                updateTrainFromSpans(dim, train.trainId(), train.displayName(),
                        train.carriageCount(), train.speedMps(), Set.of(), Map.of());
                return;
            }
            Set<String> hexIds = new LinkedHashSet<>();
            for (EdgeSpan span : occupiedSpans) {
                if (span == null || !MtrTrackGraphBridge.isMtrEdge(span.edgeId())) continue;
                MtrTrackGraphBridge.lookupEdge(dim, span.edgeId())
                        .ifPresent(ref -> hexIds.add(ref.railHexId()));
            }
            Map<String, Double> ahead = hexIds.isEmpty() ? Map.of() : collectAheadRails(dim, train.trainId());
            updateTrainFromSpans(dim, train.trainId(), train.displayName(),
                    train.carriageCount(), train.speedMps(), hexIds, ahead);
        }

        @Override
        public void reportTrainRemoved(UUID trainId) {
            if (trainId != null && dim.equals(TRAIN_DIM.get(trainId))) removeTrain(trainId);
        }

        @Override
        public boolean reserveRoute(UUID trainId, List<DirectedEdge> edges) {
            if (trainId == null) return true;
            if (edges == null || edges.isEmpty()) {
                releaseReservation(trainId);
                return true;
            }
            Set<String> hexIds = new LinkedHashSet<>();
            for (DirectedEdge de : edges) {
                if (de == null || !MtrTrackGraphBridge.isMtrEdge(de.edgeId())) continue;
                MtrTrackGraphBridge.lookupEdge(dim, de.edgeId())
                        .ifPresent(ref -> hexIds.add(ref.railHexId()));
            }
            setReservation(trainId, hexIds);
            return true;
        }

        @Override
        public void releaseReservation(UUID trainId) {
            if (trainId != null) setReservation(trainId, Set.of());
        }

        private void setReservation(UUID trainId, Set<String> reserved) {
            HeXieMtrTrainState old = TRAINS_BY_DIM.getOrDefault(dim, Map.of()).get(trainId);
            if (old == null) {
                if (!reserved.isEmpty()) publishTrain(dim, trainId, "", 1, 0.0, Set.of(), reserved, Map.of());
            } else if (!old.reservedRailHexIds().equals(reserved)) {
                publishTrain(dim, trainId, old.displayName(), old.carriageCount(), old.speedMps(),
                        old.occupiedRailHexIds(), reserved, old.aheadRailDistanceM());
            }
        }
    }

    private static final class MtrSignalStateBackend implements SignalStateBackend {
        private final String dim;

        MtrSignalStateBackend(String dim) {
            this.dim = dim;
        }

        @Override
        public void updateSubscriptions(UUID trainId, Set<Long> subscribeSignalIds, Set<Long> unsubscribeSignalIds) {
            // Snapshots already pull all signaled rails per dimension non-blockingly on TSC cadence.
        }

        @Override
        public Optional<SignalState> currentSignalState(long signalId) {
            if (!MtrTrackGraphBridge.isMtrSignal(signalId)) {
                return Optional.empty();
            }
            Map<Long, String> sigMap = SIGNAL_ID_TO_RAIL_HEX_BY_DIM.get(dim);
            if (sigMap == null) return Optional.empty();
            String railHexId = sigMap.get(signalId);
            if (railHexId == null) return Optional.empty();
            Optional<SimulatorSnapshot> snapOpt = MtrTrackGraphBridge.latestSnapshot(dim);
            if (snapOpt.isEmpty()) return Optional.empty();
            RailSnapshot rs = snapOpt.get().railsByHexId().get(railHexId);
            if (rs == null) return Optional.empty();

            boolean blocked = !MtrTrackGraphBridge.blockedColors(dim, railHexId).isEmpty();
            boolean fwd = Boolean.TRUE.equals(SIGNAL_ID_FORWARD_BY_DIM.getOrDefault(dim, Map.of()).get(signalId));
            double ceiling = fwd ? rs.speedLimit1Mps() : rs.speedLimit2Mps();
            if (!Double.isFinite(ceiling) || ceiling <= 0.0) {
                ceiling = Math.max(rs.speedLimit1Mps(), rs.speedLimit2Mps());
            }
            if (!Double.isFinite(ceiling) || ceiling <= 0.0) {
                ceiling = Double.NaN;
            }
            return Optional.of(new SignalState(
                    signalId,
                    blocked ? ClearanceKind.STOP : ClearanceKind.CLEAR,
                    ceiling,
                    blocked ? 0.0 : ceiling,
                    blocked ? 0.0 : Double.NaN,
                    blocked ? 0.0 : Double.NaN,
                    MTR_SIGNAL_SYSTEM_ID,
                    blocked ? "RED" : "GREEN",
                    Map.of("railHexId", railHexId)));
        }

        @Override
        public List<TrackPointEvent> pointEventsOnEdge(long edgeId) {
            return List.of();
        }
    }

    /** Motion feedback listener keeping MTR rail occupancy & PIDS lookahead updated every physics tick. */
    private static final class MotionSink implements TrainMotionFeedbackSink {
        @Override
        public void onConsistRemoved(UUID trainId) {
            removeTrain(trainId);
        }

        @Override
        public void onMotionStep(ConsistMotionStep step) {
            if (step == null) return;
            TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
            if (sim == null) return;
            Optional<TrainSimulationWorld.ConsistState> stOpt = sim.runtimeState(step.trainId());
            if (stOpt.isEmpty()) {
                removeTrain(step.trainId());
                return;
            }
            TrainSimulationWorld.ConsistState state = stOpt.get();
            RouteBinding binding = state.routeBinding();
            if (binding == null || binding.edges().isEmpty()) {
                removeTrain(step.trainId());
                return;
            }
            String dim = MtrSimulatorAccess.normalizeMcDimension(state.dimensionId());

            // Collect occupied MTR rail hex IDs spanning from min bogey distance to max bogey distance.
            double minDist = state.headDistanceM(-1);
            double maxDist = state.headDistanceM(1);
            if (!Double.isFinite(minDist) || !Double.isFinite(maxDist)) {
                removeTrain(step.trainId());
                return;
            }

            Set<String> occupiedHexIds = new LinkedHashSet<>();
            TrackRoute route = binding.route();
            List<DirectedEdge> edges = binding.edges();
            int first = route.segmentIndex(Math.clamp(minDist - 0.5, 0.0, route.maximumDistance()));
            int last = route.segmentIndex(Math.clamp(maxDist + 0.5, 0.0, route.maximumDistance()));
            for (int i = first; i <= last; i++) {
                DirectedEdge de = edges.get(i);
                if (!MtrTrackGraphBridge.isMtrEdge(de.edgeId())) continue;
                MtrTrackGraphBridge.lookupEdge(dim, de.edgeId())
                        .ifPresent(ref -> occupiedHexIds.add(ref.railHexId()));
            }

            if (occupiedHexIds.isEmpty()) {
                removeTrain(step.trainId());
                return;
            }

            Map<String, Double> ahead = collectAheadRailsFromState(dim, state, minDist, maxDist);
            Optional<ConsistTopology> topoOpt = sim.consists().consist(step.trainId());
            int carCount = topoOpt.map(t -> t.orderedCarriages().size()).orElse(1);
            String name = "CRH";
            updateTrainFromSpans(dim, step.trainId(), name, carCount, Math.abs(state.lastSpeedMps()), occupiedHexIds, ahead);
        }
    }

    private static Map<String, Double> collectAheadRails(String dim, UUID trainId) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return Map.of();
        TrainSimulationWorld.ConsistState state = sim.runtimeState(trainId).orElse(null);
        if (state == null) return Map.of();
        return collectAheadRailsFromState(dim, state, state.headDistanceM(-1), state.headDistanceM(1));
    }

    private static Map<String, Double> collectAheadRailsFromState(
            String dim, TrainSimulationWorld.ConsistState state, double minDist, double maxDist) {
        RouteBinding binding = state.routeBinding();
        if (binding == null || binding.edges().isEmpty()) return Map.of();
        TrackRoute route = binding.route();
        List<DirectedEdge> edges = binding.edges();
        boolean forward = state.lastSpeedMps() >= 0.0;
        double headDist = forward ? maxDist : minDist;

        RouteBinding.Section section = binding.sectionAt(headDist, forward ? 1 : -1, MtrTrackGraphBridge::isMtrEdge);
        if (section == null) return Map.of();
        // Preserve travel order for stations sharing a line, including when backing up.
        Map<String, Double> ahead = new LinkedHashMap<>();
        int step = forward ? 1 : -1;
        double tail = Math.clamp(forward ? minDist : maxDist, route.minimumDistance(), route.maximumDistance());
        int first = route.segmentIndex(tail, step);
        int last = forward ? section.last() : section.first();
        for (int i = Math.clamp(first, section.first(), section.last()); i != last + step; i += step) {
            double start = route.segmentStart(i);
            double end = start + route.segmentLength(i);
            double distance = start <= maxDist && end >= minDist ? 0.0 : step * (0.5 * (start + end) - headDist);
            if (distance > PIDS_LOOKAHEAD_M) break;
            var ref = MtrTrackGraphBridge.lookupEdge(dim, edges.get(i).edgeId()).orElse(null);
            if (ref != null && distance >= 0) ahead.putIfAbsent(ref.railHexId(), distance);
        }
        return ahead.isEmpty() ? Map.of() : Collections.unmodifiableMap(ahead);
    }
}
