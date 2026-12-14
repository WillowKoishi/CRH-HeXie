package willow.train.hexie.running.sync;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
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
    public static final int DEFAULT_REGION_RADIUS = 2;
    /** Uncompressed L0 payload bytes per player per server tick, including fragmentation headers. */
    public static final int REGION_BYTES_PER_TICK = 32 * 1024;
    public static final int MOVING_HEARTBEAT_INTERVAL_TICKS = 4;
    public static final int HIGH_SPEED_HEARTBEAT_INTERVAL_TICKS = 2;
    public static final double HIGH_SPEED_HEARTBEAT_THRESHOLD_MPS = 25.0;
    public static final double SPEED_DELTA_TRIGGER_MPS = 0.25;
    public static final double ACCEL_DELTA_TRIGGER_MPS2 = 0.35;

    /** Result of ticking one player's Channel 2 train metadata &amp; motion synchronization. */
    public record PlayerTickOutput(
            List<TrainMetaMsg> metaMessages,
            Optional<TrainMotionBatchMsg> motionBatch,
            List<byte[]> regionPayloads) {
        public static final PlayerTickOutput EMPTY = new PlayerTickOutput(List.of(), Optional.empty(), List.of());

        public PlayerTickOutput(List<TrainMetaMsg> metaMessages, Optional<TrainMotionBatchMsg> motionBatch) {
            this(metaMessages, motionBatch, List.of());
        }

        public PlayerTickOutput {
            metaMessages = List.copyOf(metaMessages);
            Objects.requireNonNull(motionBatch, "motionBatch");
            regionPayloads = List.copyOf(regionPayloads);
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
        final RegionSendQueue regions = new RegionSendQueue();
        final Set<RegionKey> windowRegions = new LinkedHashSet<>();
        final Map<UUID, Set<RegionKey>> trainPinnedRegions = new HashMap<>();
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

    /** Queue window changes. tickPlayer assigns the shared budget after discovering train routes. */
    public void updatePlayerRegionWindow(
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
            return;
        }
        if (!dimensionId.equals(state.lastRegionDim)) {
            state.trainPinnedRegions.clear();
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
        state.windowRegions.clear();
        state.windowRegions.addAll(target);

        // Preserve any L0 regions still pinned by currently visible on-track trains so crossing a
        // region boundary at high speed NEVER evicts a live route edge or forces 5 Hz fallback!
        Set<RegionKey> retained = new LinkedHashSet<>(target);
        for (Set<RegionKey> pinned : state.trainPinnedRegions.values()) {
            retained.addAll(pinned);
        }

        // Unsubscribe departed regions first
        List<RegionKey> departed = new ArrayList<>();
        for (RegionKey existing : state.activeRegions) {
            if (!retained.contains(existing)) {
                departed.add(existing);
            }
        }
        for (RegionKey oldKey : departed) {
            state.activeRegions.remove(oldKey);
            state.activeRegionsVersion++;
            state.subscription.unsubscribe(oldKey);
            state.regions.leave(oldKey);
        }

        // Subscribe newly entered regions
        for (RegionKey key : target) {
            if (state.activeRegions.add(key)) {
                state.activeRegionsVersion++;
                state.regions.snapshot(state.subscription.subscribe(key), false);
            }
        }
    }

    /** Routes each {@link RegionPatch} strictly to players currently subscribed to {@code patch.key()}. */
    public void publishRegionPatches(Collection<RegionPatch> patches) {
        if (patches == null || patches.isEmpty()) return;
        for (PlayerSyncState state : players.values()) {
            for (RegionPatch patch : state.subscription.publish(patches)) {
                state.regions.patch(patch, state.subscription);
                state.activeRegionsVersion++;
            }
        }
    }

    /** On-demand subscriptions and repairs always carry full geometry under the normal budget. */
    public void handleGetRegion(
            UUID playerId,
            RegionKey key,
            Function<RegionKey, RegionSnapshot> snapshotProvider) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(snapshotProvider, "snapshotProvider");
        PlayerSyncState state = players.computeIfAbsent(playerId, ignored -> new PlayerSyncState());
        RegionSnapshot snapshot = safeSnapshot(snapshotProvider, key);
        state.subscription.subscribe(snapshot);
        state.activeRegions.add(key);
        state.regions.snapshot(snapshot, true);
        state.activeRegionsVersion++;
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
        boolean pinnedChanged = false;
        for (UUID previouslyVisible : List.copyOf(state.visibleTrains.keySet())) {
            if (!nowVisible.contains(previouslyVisible)) {
                removedTrainIds.add(previouslyVisible);
                state.visibleTrains.remove(previouslyVisible);
                state.sentMetaRevisions.remove(previouslyVisible);
                if (state.trainPinnedRegions.remove(previouslyVisible) != null) {
                    pinnedChanged = true;
                }
            }
        }

        // 3. Emit metadata changes, on-demand train L0 regions, & gated motion updates for each visible train
        state.regions.beginTick(serverTick);
        List<byte[]> regionPayloads = new ArrayList<>();
        List<TrainMetaMsg> metaMessages = new ArrayList<>();
        List<TrainMotionEntry> updatedTrains = new ArrayList<>();

        // The rider's own train takes precedence over other trains entering the AOI this tick.
        Collection<UUID> sendOrder = nowVisible;
        if (!forced.isEmpty() && nowVisible.size() > 1) {
            var ordered = new ArrayList<>(nowVisible);
            ordered.sort(Comparator.comparing(id -> !forced.contains(id)));
            sendOrder = ordered;
        }
        for (UUID trainId : sendOrder) {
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
            int heartbeatInterval = Math.abs(status.speedMps()) >= HIGH_SPEED_HEARTBEAT_THRESHOLD_MPS
                    ? HIGH_SPEED_HEARTBEAT_INTERVAL_TICKS
                    : MOVING_HEARTBEAT_INTERVAL_TICKS;
            boolean movingHeartbeat = !status.stopped()
                    && prev != null
                    && (serverTick - prev.lastSentTick) >= heartbeatInterval;
            boolean regionsChanged = prev != null && prev.lastRegionsVersion != state.activeRegionsVersion;
            boolean waitingForRoute = false;
            boolean routeBecameReady = false;
            if (prev != null && prev.lastUsedFallback && !derailChanged && !routeChanged) {
                // Drain the pinned route at its normal priority without rebuilding a pose just to
                // poll for completion. A real motion trigger must still send the fallback.
                Set<RegionKey> pinned = state.trainPinnedRegions.get(trainId);
                if (pinned != null && state.activeRegions.containsAll(pinned)) {
                    state.regions.drain(pinned, regionPayloads);
                    routeBecameReady = state.regions.ready(pinned);
                    waitingForRoute = !routeBecameReady;
                    regionsChanged = routeBecameReady;
                }
            }

            // Fast-path: avoid calling extractTrainMotionSnapshot at 20 Hz on non-trigger ticks!
            if (!newlyEntered && !metaChanged && !derailChanged && !routeChanged
                    && !speedChanged && !accelChanged && !stopTransition && !movingHeartbeat && !regionsChanged) {
                continue;
            }

            boolean derailedStatus = status.derailStatus() == DerailState.Status.DERAILED;
            boolean wantRouteEdgesUpfront = !derailedStatus && (newlyEntered || routeChanged || routeBecameReady);
            boolean wantPosesUpfront = derailedStatus || waitingForRoute;
            Optional<TrainSimulationWorld.TrainMotionSnapshot> probeOpt =
                    sim.extractTrainMotionSnapshot(trainId, wantRouteEdgesUpfront, wantPosesUpfront);
            if (probeOpt.isEmpty()) continue;
            TrainSimulationWorld.TrainMotionSnapshot probe = probeOpt.get();
            TrainMotionEntry probeEntry = probe.entry();

            boolean derailed = probeEntry.derailStatus() == DerailState.Status.DERAILED;
            // A subscription is only usable once every fragment has gone out ahead of motion.
            if (!derailed && probeEntry.onTrack() && !probe.requiredRegions().isEmpty()) {
                Set<RegionKey> prevPinned = state.trainPinnedRegions.put(trainId, probe.requiredRegions());
                if (prevPinned != null && !prevPinned.equals(probe.requiredRegions())) {
                    pinnedChanged = true;
                }
                if (state.currentSnapshotProvider != null && !state.activeRegions.containsAll(probe.requiredRegions())) {
                    for (RegionKey reqKey : probe.requiredRegions()) {
                        if (state.activeRegions.add(reqKey)) {
                            state.activeRegionsVersion++;
                            state.regions.snapshot(state.subscription.subscribe(reqKey), false);
                        }
                    }
                }
                state.regions.drain(probe.requiredRegions(), regionPayloads);
            } else if (state.trainPinnedRegions.remove(trainId) != null) {
                pinnedChanged = true;
            }

            boolean hasAllRegions = probeEntry.onTrack()
                    && !probe.requiredRegions().isEmpty()
                    && state.regions.ready(probe.requiredRegions());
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
                boolean alreadyHasFallback = needFallback == wantPosesUpfront;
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

        // Release any train-pinned L0 regions that are no longer needed by the spatial window or any visible train
        if (pinnedChanged && !state.windowRegions.isEmpty()) {
            Set<RegionKey> retained = new LinkedHashSet<>(state.windowRegions);
            for (Set<RegionKey> pinned : state.trainPinnedRegions.values()) {
                retained.addAll(pinned);
            }
            List<RegionKey> orphaned = null;
            for (RegionKey existing : state.activeRegions) {
                if (!retained.contains(existing)) {
                    if (orphaned == null) orphaned = new ArrayList<>(4);
                    orphaned.add(existing);
                }
            }
            if (orphaned != null) {
                for (RegionKey oldKey : orphaned) {
                    state.activeRegions.remove(oldKey);
                    state.activeRegionsVersion++;
                    state.subscription.unsubscribe(oldKey);
                    state.regions.leave(oldKey);
                }
            }
        }

        state.regions.drainBackground(regionPayloads);
        if (updatedTrains.isEmpty() && removedTrainIds.isEmpty()) {
            return (metaMessages.isEmpty() && regionPayloads.isEmpty())
                    ? PlayerTickOutput.EMPTY
                    : new PlayerTickOutput(metaMessages, Optional.empty(), regionPayloads);
        }
        return new PlayerTickOutput(
                metaMessages,
                Optional.of(new TrainMotionBatchMsg(serverTick, updatedTrains, removedTrainIds)),
                regionPayloads);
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
