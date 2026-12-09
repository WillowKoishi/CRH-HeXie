package willow.train.hexie.running.sync;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.sync.ConsistSyncProtocol;
import willow.train.hexie.consist.sync.RegionSync;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMetaMsg;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMotionBatchMsg;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMotionEntry;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionPage;
import willow.train.hexie.track.engine.RegionPatch;
import willow.train.hexie.track.engine.RegionSnapshot;

/**
 * Pure-Java server-side per-player 3-channel synchronization coordinator:
 * <ul>
 *   <li>Channel 1: L0 track region sliding window ({@link RegionSync.Subscription} + incremental {@link RegionPatch}).</li>
 *   <li>Channel 2: AOI-gated train metadata ({@link TrainMetaMsg}) and scalar motion updates
 *       ({@link TrainMotionBatchMsg}) at 5 Hz moving cadence and 0 B/s when stationary, with
 *       automatic full-pose fallback when derailed or missing required L0 regions.</li>
 *   <li>Channel 3: Opt-in L1 network map subscriptions by dimension.</li>
 * </ul>
 */
public final class ServerTrainSyncScheduler {
    public static final double DEFAULT_TRAIN_AOI_RADIUS_M = 320.0;
    public static final double DEFAULT_TRAIN_AOI_EXIT_RADIUS_M = 352.0;
    public static final int DEFAULT_REGION_RADIUS = 1;
    public static final int MOVING_HEARTBEAT_INTERVAL_TICKS = 4;
    public static final double SPEED_DELTA_TRIGGER_MPS = 0.25;
    public static final double ACCEL_DELTA_TRIGGER_MPS2 = 0.35;

    /** Result of ticking one player's Channel 2 train metadata &amp; motion synchronization. */
    public record PlayerTickOutput(
            List<TrainMetaMsg> metaMessages,
            Optional<TrainMotionBatchMsg> motionBatch) {
        public static final PlayerTickOutput EMPTY = new PlayerTickOutput(List.of(), Optional.empty());

        public PlayerTickOutput {
            metaMessages = List.copyOf(metaMessages);
            Objects.requireNonNull(motionBatch, "motionBatch");
        }
    }

    private record SentTrainState(
            long lastSentTick,
            float lastSpeed,
            float lastAccel,
            boolean lastStopped,
            DerailState.Status lastDerailStatus,
            int lastRouteRevision,
            boolean lastUsedFallback,
            long lastRegionsVersion) {}

    private static final class PlayerSyncState {
        String dimensionId;
        String lastRegionDim;
        int lastRegionCenterX = Integer.MIN_VALUE;
        int lastRegionCenterZ = Integer.MIN_VALUE;
        Function<RegionKey, RegionSnapshot> currentSnapshotProvider;
        final RegionSync.Subscription subscription;
        final Set<RegionKey> activeRegions = new LinkedHashSet<>();
        long activeRegionsVersion = 0L;
        final Map<UUID, Long> sentMetaRevisions = new HashMap<>();
        final Map<UUID, SentTrainState> visibleTrains = new LinkedHashMap<>();
        boolean l1MapSubscribed;
        String l1MapDim;

        PlayerSyncState() {
            this.subscription = new RegionSync.Subscription(key -> safeSnapshot(currentSnapshotProvider, key));
        }
    }

    private final double trainAoiRadiusM;
    private final double trainAoiExitRadiusM;
    private final int regionRadius;
    private final long networkId;
    private final Map<UUID, PlayerSyncState> players = new LinkedHashMap<>();

    public ServerTrainSyncScheduler() {
        this(DEFAULT_TRAIN_AOI_RADIUS_M, DEFAULT_TRAIN_AOI_EXIT_RADIUS_M, DEFAULT_REGION_RADIUS, 0L);
    }

    public ServerTrainSyncScheduler(double trainAoiRadiusM, double trainAoiExitRadiusM, int regionRadius) {
        this(trainAoiRadiusM, trainAoiExitRadiusM, regionRadius, 0L);
    }

    public ServerTrainSyncScheduler(
            double trainAoiRadiusM, double trainAoiExitRadiusM, int regionRadius, long networkId) {
        if (!Double.isFinite(trainAoiRadiusM) || trainAoiRadiusM <= 0.0) {
            throw new IllegalArgumentException("trainAoiRadiusM must be positive finite: " + trainAoiRadiusM);
        }
        if (!Double.isFinite(trainAoiExitRadiusM) || trainAoiExitRadiusM < trainAoiRadiusM) {
            throw new IllegalArgumentException("trainAoiExitRadiusM must be >= trainAoiRadiusM: " + trainAoiExitRadiusM);
        }
        if (regionRadius < 0) {
            throw new IllegalArgumentException("regionRadius must be non-negative: " + regionRadius);
        }
        this.trainAoiRadiusM = trainAoiRadiusM;
        this.trainAoiExitRadiusM = trainAoiExitRadiusM;
        this.regionRadius = regionRadius;
        this.networkId = networkId;
    }

    public void onPlayerJoin(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        players.put(playerId, new PlayerSyncState());
    }

    public void onPlayerLeave(UUID playerId) {
        if (playerId != null) {
            players.remove(playerId);
        }
    }

    public void clear() {
        players.clear();
    }

    /**
     * Updates a player's L0 track-region subscription window around {@code (playerX, playerZ)},
     * emitting {@link ConsistSyncProtocol.RegionMsg.Leave} for departed regions and
     * {@link ConsistSyncProtocol.RegionMsg.Snapshot} for newly entered regions.
     */
    public List<ConsistSyncProtocol.RegionMsg> updatePlayerRegionWindow(
            UUID playerId,
            String dimensionId,
            double playerX,
            double playerZ,
            Function<RegionKey, RegionSnapshot> snapshotProvider) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(snapshotProvider, "snapshotProvider");
        if (!Double.isFinite(playerX) || !Double.isFinite(playerZ)) {
            throw new IllegalArgumentException("Non-finite player position");
        }
        PlayerSyncState state = players.computeIfAbsent(playerId, ignored -> new PlayerSyncState());
        state.dimensionId = dimensionId;
        state.currentSnapshotProvider = snapshotProvider;

        int chunkX = (int) Math.floor(playerX / 16.0);
        int chunkZ = (int) Math.floor(playerZ / 16.0);
        int regionX = Math.floorDiv(chunkX, 16);
        int regionZ = Math.floorDiv(chunkZ, 16);
        if (dimensionId.equals(state.lastRegionDim)
                && regionX == state.lastRegionCenterX
                && regionZ == state.lastRegionCenterZ
                && !state.activeRegions.isEmpty()) {
            return List.of();
        }
        state.lastRegionDim = dimensionId;
        state.lastRegionCenterX = regionX;
        state.lastRegionCenterZ = regionZ;

        Id dim = Id.parse(dimensionId);
        RegionKey center = RegionKey.fromChunk(dim, networkId, chunkX, chunkZ);

        Set<RegionKey> target = new LinkedHashSet<>();
        for (int dx = -regionRadius; dx <= regionRadius; dx++) {
            for (int dz = -regionRadius; dz <= regionRadius; dz++) {
                target.add(new RegionKey(dim, networkId, center.regionX() + dx, center.regionZ() + dz));
            }
        }

        List<ConsistSyncProtocol.RegionMsg> messages = new ArrayList<>();
        // Unsubscribe departed regions first
        List<RegionKey> departed = new ArrayList<>();
        for (RegionKey existing : state.activeRegions) {
            if (!target.contains(existing)) {
                departed.add(existing);
            }
        }
        for (RegionKey oldKey : departed) {
            state.activeRegions.remove(oldKey);
            state.activeRegionsVersion++;
            state.subscription.unsubscribe(oldKey);
            messages.add(new ConsistSyncProtocol.RegionMsg.Leave(oldKey));
        }

        // Subscribe newly entered regions
        for (RegionKey key : target) {
            if (state.activeRegions.add(key)) {
                state.activeRegionsVersion++;
                RegionSnapshot snap = state.subscription.subscribe(key);
                messages.add(new ConsistSyncProtocol.RegionMsg.Snapshot(snap, true));
            }
        }
        return messages.isEmpty() ? List.of() : List.copyOf(messages);
    }

    /** Routes each {@link RegionPatch} strictly to players currently subscribed to {@code patch.key()}. */
    public Map<UUID, List<ConsistSyncProtocol.RegionMsg>> publishRegionPatches(Collection<RegionPatch> patches) {
        if (patches == null || patches.isEmpty() || players.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<ConsistSyncProtocol.RegionMsg>> routed = new LinkedHashMap<>();
        for (Map.Entry<UUID, PlayerSyncState> entry : players.entrySet()) {
            List<RegionPatch> matched = entry.getValue().subscription.publish(patches);
            if (!matched.isEmpty()) {
                List<ConsistSyncProtocol.RegionMsg> msgs = new ArrayList<>(matched.size());
                for (RegionPatch patch : matched) {
                    msgs.add(new ConsistSyncProtocol.RegionMsg.Delta(patch));
                }
                routed.put(entry.getKey(), List.copyOf(msgs));
            }
        }
        return routed.isEmpty() ? Map.of() : Collections.unmodifiableMap(routed);
    }

    /** Handles client on-demand/recovery {@code GET_REGION}, subscribing if needed and returning a snapshot. */
    public Optional<ConsistSyncProtocol.RegionMsg> handleGetRegion(
            UUID playerId,
            RegionKey key,
            Function<RegionKey, RegionSnapshot> snapshotProvider) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(snapshotProvider, "snapshotProvider");
        PlayerSyncState state = players.computeIfAbsent(playerId, ignored -> new PlayerSyncState());
        state.currentSnapshotProvider = snapshotProvider;
        RegionSnapshot snap = safeSnapshot(snapshotProvider, key);
        state.subscription.subscribe(snap);
        if (state.activeRegions.add(key)) {
            state.activeRegionsVersion++;
        }
        return Optional.of(new ConsistSyncProtocol.RegionMsg.Snapshot(snap, true));
    }

    /**
     * Evaluates AOI visibility, rare metadata updates, and scalar/fallback motion emissions for one
     * player on {@code serverTick}.
     */
    public PlayerTickOutput tickPlayer(
            UUID playerId,
            long serverTick,
            String playerDim,
            Point3 playerPos,
            TrainSimulationWorld sim,
            Set<UUID> forceVisibleTrainIds) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerDim, "playerDim");
        Objects.requireNonNull(playerPos, "playerPos");
        Objects.requireNonNull(sim, "sim");

        PlayerSyncState state = players.computeIfAbsent(playerId, ignored -> new PlayerSyncState());
        state.dimensionId = playerDim;

        double enterRadiusSq = trainAoiRadiusM * trainAoiRadiusM;
        double exitRadiusSq = trainAoiExitRadiusM * trainAoiExitRadiusM;
        Set<UUID> forced = forceVisibleTrainIds == null ? Set.of() : forceVisibleTrainIds;

        // 1. Determine visible trains in playerDim with entry/exit hysteresis
        Set<UUID> nowVisible = new LinkedHashSet<>();
        for (ConsistTopology topo : sim.consists().allConsists()) {
            UUID trainId = topo.trainId();
            if (!topo.isInDimension(playerDim)) continue;
            if (sim.runtimeState(trainId).isEmpty()) continue;

            boolean wasVisible = state.visibleTrains.containsKey(trainId);
            boolean isForced = forced.contains(trainId);
            if (isForced) {
                nowVisible.add(trainId);
                continue;
            }
            double minDistSq = sim.minCarriageDistanceSq(trainId, playerPos);
            double limitSq = wasVisible ? exitRadiusSq : enterRadiusSq;
            if (minDistSq <= limitSq) {
                nowVisible.add(trainId);
            }
        }

        // 2. Collect removed / AOI-exited trains
        List<UUID> removedTrainIds = new ArrayList<>();
        for (UUID previouslyVisible : List.copyOf(state.visibleTrains.keySet())) {
            if (!nowVisible.contains(previouslyVisible)) {
                removedTrainIds.add(previouslyVisible);
                state.visibleTrains.remove(previouslyVisible);
                state.sentMetaRevisions.remove(previouslyVisible);
            }
        }

        // 3. Emit metadata changes & gated motion updates for each visible train
        List<TrainMetaMsg> metaMessages = new ArrayList<>();
        List<TrainMotionEntry> updatedTrains = new ArrayList<>();

        for (UUID trainId : nowVisible) {
            Optional<TrainSimulationWorld.TrainMotionStatus> statusOpt = sim.probeTrainMotionStatus(trainId);
            if (statusOpt.isEmpty()) continue;
            TrainSimulationWorld.TrainMotionStatus status = statusOpt.get();

            Long prevMetaRev = state.sentMetaRevisions.get(trainId);
            boolean metaChanged = prevMetaRev == null || prevMetaRev.longValue() != status.metaRevision();
            if (metaChanged) {
                Optional<TrainMetaMsg> metaOpt = sim.extractTrainMeta(trainId);
                if (metaOpt.isEmpty()) continue;
                metaMessages.add(metaOpt.get());
                state.sentMetaRevisions.put(trainId, status.metaRevision());
            }

            SentTrainState prev = state.visibleTrains.get(trainId);
            boolean newlyEntered = (prev == null);
            boolean derailChanged = prev != null && prev.lastDerailStatus != status.derailStatus();
            boolean routeChanged = prev != null && prev.lastRouteRevision != status.routeRevision();
            boolean speedChanged = prev != null
                    && Math.abs(status.speedMps() - prev.lastSpeed) > SPEED_DELTA_TRIGGER_MPS;
            boolean accelChanged = prev != null
                    && Math.abs(status.accelMps2() - prev.lastAccel) > ACCEL_DELTA_TRIGGER_MPS2;
            boolean stopTransition = prev != null && prev.lastStopped != status.stopped();
            boolean movingHeartbeat = !status.stopped()
                    && prev != null
                    && (serverTick - prev.lastSentTick) >= MOVING_HEARTBEAT_INTERVAL_TICKS;
            boolean regionsChanged = prev != null && prev.lastRegionsVersion != state.activeRegionsVersion;

            // Fast-path: avoid calling extractTrainMotionSnapshot at 20 Hz on non-trigger ticks!
            if (!newlyEntered && !metaChanged && !derailChanged && !routeChanged
                    && !speedChanged && !accelChanged && !stopTransition && !movingHeartbeat && !regionsChanged) {
                continue;
            }

            boolean derailedStatus = status.derailStatus() == DerailState.Status.DERAILED;
            boolean wantRouteEdgesUpfront = !derailedStatus && (newlyEntered || routeChanged);
            Optional<TrainSimulationWorld.TrainMotionSnapshot> probeOpt =
                    sim.extractTrainMotionSnapshot(trainId, wantRouteEdgesUpfront, derailedStatus);
            if (probeOpt.isEmpty()) continue;
            TrainSimulationWorld.TrainMotionSnapshot probe = probeOpt.get();
            TrainMotionEntry probeEntry = probe.entry();

            boolean derailed = probeEntry.derailStatus() == DerailState.Status.DERAILED;
            boolean hasAllRegions = probeEntry.onTrack()
                    && !probe.requiredRegions().isEmpty()
                    && state.activeRegions.containsAll(probe.requiredRegions());
            boolean needFallback = derailed || !hasAllRegions;
            boolean fallbackFlipped = prev != null && prev.lastUsedFallback != needFallback;

            boolean shouldSendMotion = newlyEntered
                    || metaChanged
                    || derailChanged
                    || fallbackFlipped
                    || routeChanged
                    || speedChanged
                    || accelChanged
                    || stopTransition
                    || movingHeartbeat;

            if (shouldSendMotion) {
                boolean includeRouteEdges = !needFallback
                        && probeEntry.onTrack()
                        && (newlyEntered || routeChanged || fallbackFlipped);
                boolean alreadyHasRoute = !includeRouteEdges || wantRouteEdgesUpfront;
                boolean alreadyHasFallback = !needFallback || derailedStatus;
                TrainMotionEntry finalEntry;
                if (!alreadyHasRoute || !alreadyHasFallback) {
                    finalEntry = sim.extractTrainMotionSnapshot(trainId, includeRouteEdges, needFallback)
                            .map(TrainSimulationWorld.TrainMotionSnapshot::entry)
                            .orElse(probeEntry);
                } else {
                    finalEntry = probeEntry;
                }
                updatedTrains.add(finalEntry);
                state.visibleTrains.put(trainId, new SentTrainState(
                        serverTick,
                        finalEntry.speedMps(),
                        finalEntry.accelMps2(),
                        finalEntry.stopped(),
                        finalEntry.derailStatus(),
                        finalEntry.routeRevision(),
                        needFallback,
                        state.activeRegionsVersion));
            } else if (regionsChanged && prev != null) {
                // Regions changed without flipping fallback state; advance lastRegionsVersion so next tick fast-exits.
                state.visibleTrains.put(trainId, new SentTrainState(
                        prev.lastSentTick, prev.lastSpeed, prev.lastAccel, prev.lastStopped,
                        prev.lastDerailStatus, prev.lastRouteRevision, prev.lastUsedFallback,
                        state.activeRegionsVersion));
            }
        }

        if (updatedTrains.isEmpty() && removedTrainIds.isEmpty()) {
            return metaMessages.isEmpty()
                    ? PlayerTickOutput.EMPTY
                    : new PlayerTickOutput(metaMessages, Optional.empty());
        }
        return new PlayerTickOutput(
                metaMessages,
                Optional.of(new TrainMotionBatchMsg(serverTick, updatedTrains, removedTrainIds)));
    }

    public boolean isPlayerTrackingTrain(UUID playerId, UUID trainId) {
        if (playerId == null || trainId == null) return false;
        PlayerSyncState state = players.get(playerId);
        return state != null && state.visibleTrains.containsKey(trainId);
    }

    public Set<RegionKey> activeRegions(UUID playerId) {
        if (playerId == null) return Set.of();
        PlayerSyncState state = players.get(playerId);
        return state == null ? Set.of() : Set.copyOf(state.activeRegions);
    }

    public void setL1MapSubscription(UUID playerId, boolean subscribe, String dimensionId) {
        Objects.requireNonNull(playerId, "playerId");
        PlayerSyncState state = players.computeIfAbsent(playerId, ignored -> new PlayerSyncState());
        if (subscribe) {
            if (dimensionId == null || dimensionId.isBlank()) {
                throw new IllegalArgumentException("L1 map subscription requires a non-blank dimensionId");
            }
            state.l1MapSubscribed = true;
            state.l1MapDim = dimensionId.trim();
        } else {
            state.l1MapSubscribed = false;
            state.l1MapDim = null;
        }
    }

    public Set<UUID> l1MapSubscribers(String dimensionId) {
        if (dimensionId == null || dimensionId.isBlank() || players.isEmpty()) return Set.of();
        String target = dimensionId.trim();
        Set<UUID> out = new LinkedHashSet<>();
        for (Map.Entry<UUID, PlayerSyncState> e : players.entrySet()) {
            PlayerSyncState st = e.getValue();
            if (st.l1MapSubscribed && target.equals(st.l1MapDim)) {
                out.add(e.getKey());
            }
        }
        return out.isEmpty() ? Set.of() : Set.copyOf(out);
    }

    private static RegionSnapshot safeSnapshot(
            Function<RegionKey, RegionSnapshot> provider, RegionKey key) {
        if (provider != null) {
            try {
                RegionSnapshot snap = provider.apply(key);
                if (snap != null) {
                    return snap;
                }
            } catch (IllegalStateException missingPage) {
                // Unpopulated region with no tracks yet -> synthesize empty page at revision 0.
            }
        }
        return new RegionSnapshot(new RegionPage(key, 0L, List.of(), List.of()), Map.of());
    }
}
