package willow.train.hexie.running.sync;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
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
import willow.train.hexie.consist.sync.ConsistSyncProtocol.L1MapTrainsMsg;
import willow.train.hexie.consist.sync.RegionSync;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.runtime.TrainSimulationWorld.RoutePages;
import willow.train.hexie.running.runtime.TrainSimulationWorld.TrainMotionStatus;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMetaMsg;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMotionBatchMsg;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMotionEntry;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.graph.TrackNetwork;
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

    /** Everything retained for a train leaves together when the player stops tracking it. */
    private static final class TrackedTrain {
        TrainMotionStatus sent;
        long lastSentTick;
        long regionsVersion;
        boolean fallback;
        boolean waitingForPages;
        RoutePages route;

        Set<RegionKey> pinned() {
            return route == null ? Set.of() : route.regions();
        }

        boolean needsMotion(TrainMotionStatus status, long tick) {
            if (sent == null || sent.metaRevision() != status.metaRevision()
                    || sent.derailStatus() != status.derailStatus() || sent.routeRevision() != status.routeRevision()
                    || sent.stopped() != status.stopped()
                    || Math.abs(status.speedMps() - sent.speedMps()) > SPEED_DELTA_TRIGGER_MPS
                    || Math.abs(status.accelMps2() - sent.accelMps2()) > ACCEL_DELTA_TRIGGER_MPS2) return true;
            int interval = Math.abs(status.speedMps()) >= HIGH_SPEED_HEARTBEAT_THRESHOLD_MPS
                    ? HIGH_SPEED_HEARTBEAT_INTERVAL_TICKS : MOVING_HEARTBEAT_INTERVAL_TICKS;
            return !status.stopped() && tick - lastSentTick >= interval;
        }

        boolean waitingOnSameRoute(TrainMotionStatus status) {
            return fallback && waitingForPages && !pinned().isEmpty()
                    && sent.derailStatus() == status.derailStatus() && sent.routeRevision() == status.routeRevision();
        }
    }

    private static final class PlayerSyncState {
        String lastRegionDim;
        int lastRegionCenterX = Integer.MIN_VALUE;
        int lastRegionCenterZ = Integer.MIN_VALUE;
        Function<RegionKey, RegionSnapshot> currentSnapshotProvider;
        final RegionSync.Subscription subscription;
        final RegionSendQueue regions = new RegionSendQueue();
        final Set<RegionKey> windowRegions = new LinkedHashSet<>();
        final Set<RegionKey> activeRegions = new LinkedHashSet<>();
        long activeRegionsVersion = 0L;
        final Map<UUID, TrackedTrain> visibleTrains = new LinkedHashMap<>();
        String l1MapDim;
        boolean l1TrainUpdates;
        boolean l1Framed;
        L1MapTrainsMsg lastMap;

        PlayerSyncState() {
            this.subscription = new RegionSync.Subscription(key -> safeSnapshot(currentSnapshotProvider, key));
        }

        void subscribeAll(Set<RegionKey> keys) {
            for (RegionKey key : keys) {
                if (!activeRegions.add(key)) continue;
                activeRegionsVersion++;
                regions.snapshot(subscription.subscribe(key), false);
            }
        }

        /** Both the player window and live train routes keep regions subscribed. */
        void releaseUnusedRegions() {
            var retained = new LinkedHashSet<>(windowRegions);
            for (TrackedTrain train : visibleTrains.values()) retained.addAll(train.pinned());
            var it = activeRegions.iterator();
            while (it.hasNext()) {
                RegionKey key = it.next();
                if (retained.contains(key)) continue;
                it.remove();
                activeRegionsVersion++;
                subscription.unsubscribe(key);
                regions.leave(key);
            }
        }
    }

    private final double trainAoiRadiusM;
    private final double trainAoiExitRadiusM;
    private final int regionRadius;
    private final long networkId;
    private final Map<UUID, PlayerSyncState> players = new LinkedHashMap<>();
    private final Map<String, Set<UUID>> mapSubscribers = new LinkedHashMap<>();
    private final Map<String, TrackNetwork> watchedMaps = new LinkedHashMap<>();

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
        onPlayerLeave(playerId);
        players.put(playerId, new PlayerSyncState());
    }

    public void onPlayerLeave(UUID playerId) {
        PlayerSyncState state = players.remove(playerId);
        if (state != null) unsubscribeMap(playerId, state);
    }

    public void clear() {
        players.clear();
        mapSubscribers.clear();
        watchedMaps.values().forEach(TrackNetwork::releaseL1Map);
        watchedMaps.clear();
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
            for (TrackedTrain train : state.visibleTrains.values()) train.route = null;
        }
        state.lastRegionDim = dimensionId;
        state.lastRegionCenterX = regionX;
        state.lastRegionCenterZ = regionZ;

        Id dim = Id.parse(dimensionId);
        RegionKey center = RegionKey.fromChunk(dim, networkId, chunkX, chunkZ);

        state.windowRegions.clear();
        for (int dx = -regionRadius; dx <= regionRadius; dx++) {
            for (int dz = -regionRadius; dz <= regionRadius; dz++) {
                state.windowRegions.add(new RegionKey(dim, networkId, center.regionX() + dx, center.regionZ() + dz));
            }
        }
        state.releaseUnusedRegions();
        state.subscribeAll(state.windowRegions);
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
        return tickPlayer(playerId, serverTick, playerDim, playerPos, sim, forceVisibleTrainIds,
                sim.consists().allConsists());
    }

    /** Reuse the current server batch's immutable topologies for every player's own AOI check. */
    public PlayerTickOutput tickPlayer(
            UUID playerId, long serverTick, String playerDim, Point3 playerPos, TrainSimulationWorld sim,
            Set<UUID> forceVisibleTrainIds, Collection<ConsistTopology> consists) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerDim, "playerDim");
        Objects.requireNonNull(playerPos, "playerPos");
        Objects.requireNonNull(sim, "sim");

        PlayerSyncState state = players.computeIfAbsent(playerId, ignored -> new PlayerSyncState());

        double enterRadiusSq = trainAoiRadiusM * trainAoiRadiusM;
        double exitRadiusSq = trainAoiExitRadiusM * trainAoiExitRadiusM;
        Set<UUID> forced = forceVisibleTrainIds == null ? Set.of() : forceVisibleTrainIds;

        Set<UUID> visible = new LinkedHashSet<>();
        for (ConsistTopology topo : consists) {
            UUID id = topo.trainId();
            if (!topo.isInDimension(playerDim) || sim.runtimeState(id).isEmpty()) continue;
            double limit = state.visibleTrains.containsKey(id) ? exitRadiusSq : enterRadiusSq;
            if (forced.contains(id) || sim.minCarriageDistanceSq(id, playerPos) <= limit) visible.add(id);
        }
        return new PlayerTick(state, sim, serverTick).run(visible, forced);
    }

    /** The train list and track pages share one player budget for the entire server tick. */
    private static final class PlayerTick {
        private final PlayerSyncState state;
        private final TrainSimulationWorld sim;
        private final long tick;
        private final List<byte[]> regions = new ArrayList<>();
        private final List<TrainMetaMsg> metadata = new ArrayList<>();
        private final List<TrainMotionEntry> updates = new ArrayList<>();
        private final List<UUID> removed = new ArrayList<>();
        private boolean pinsReleased;

        PlayerTick(PlayerSyncState state, TrainSimulationWorld sim, long tick) {
            this.state = state;
            this.sim = sim;
            this.tick = tick;
        }

        PlayerTickOutput run(Set<UUID> visible, Set<UUID> forced) {
            removeDeparted(visible);
            state.regions.beginTick(tick);
            // Stable priority without sorting or copying the visible set.
            if (!forced.isEmpty()) {
                for (UUID id : visible) if (forced.contains(id)) update(id);
            }
            for (UUID id : visible) if (!forced.contains(id)) update(id);

            if (pinsReleased && !state.windowRegions.isEmpty()) state.releaseUnusedRegions();
            state.regions.drainBackground(regions);
            if (updates.isEmpty() && removed.isEmpty() && metadata.isEmpty() && regions.isEmpty()) {
                return PlayerTickOutput.EMPTY;
            }
            Optional<TrainMotionBatchMsg> batch = updates.isEmpty() && removed.isEmpty()
                    ? Optional.empty() : Optional.of(new TrainMotionBatchMsg(tick, updates, removed));
            return new PlayerTickOutput(metadata, batch, regions);
        }

        private void removeDeparted(Set<UUID> visible) {
            var it = state.visibleTrains.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                if (visible.contains(entry.getKey())) continue;
                removed.add(entry.getKey());
                if (!entry.getValue().pinned().isEmpty()) pinsReleased = true;
                it.remove();
            }
        }

        private void update(UUID id) {
            TrainMotionStatus status = sim.probeTrainMotionStatus(id).orElse(null);
            if (status == null) return;
            TrackedTrain cached = state.visibleTrains.get(id);
            TrackedTrain train = cached == null ? new TrackedTrain() : cached;
            if (train.sent == null || train.sent.metaRevision() != status.metaRevision()) {
                TrainMetaMsg message = sim.extractTrainMeta(id).orElse(null);
                if (message == null) return;
                metadata.add(message);
            }

            boolean motionDue = train.needsMotion(status, tick);
            if (!motionDue && !routeNeedsRefresh(train, status)) return;
            boolean sendRoute = train.sent == null || train.fallback || train.sent.routeRevision() != status.routeRevision();
            TrainMotionEntry entry = sim.extractTrainMotionUpdate(id, sendRoute, route -> sendRegions(train, route))
                    .orElse(null);
            if (entry == null) return;

            train.regionsVersion = state.activeRegionsVersion;
            boolean fallback = !entry.fallbackPoses().isEmpty();
            if (!motionDue && train.fallback == fallback) return;
            updates.add(entry);
            train.sent = status;
            train.fallback = fallback;
            train.lastSentTick = tick;
            if (cached == null) state.visibleTrains.put(id, train);
        }

        private boolean routeNeedsRefresh(TrackedTrain train, TrainMotionStatus status) {
            if (train.regionsVersion != state.activeRegionsVersion) return true;
            // A stationary train can switch back to scalar motion as soon as its last fragment arrives.
            if (train.waitingOnSameRoute(status) && state.activeRegions.containsAll(train.pinned())) {
                state.regions.drain(train.pinned(), regions);
                return state.regions.ready(train.pinned());
            }
            return false;
        }

        private boolean sendRegions(TrackedTrain train, RoutePages route) {
            Set<RegionKey> keys = route.regions();
            // Keep a verified route until the graph or this player's delivered pages change.
            if (train.route == route && !train.fallback && train.regionsVersion == state.activeRegionsVersion) {
                return true;
            }
            train.waitingForPages = false;
            if (!train.pinned().isEmpty() && !train.pinned().equals(keys)) pinsReleased = true;
            train.route = route;
            if (keys.isEmpty()) return false;
            if (state.currentSnapshotProvider != null) state.subscribeAll(keys);
            state.regions.drain(keys, regions);
            train.waitingForPages = !state.regions.ready(keys);
            return !train.waitingForPages && state.regions.hasGeometry(route);
        }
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
        setL1MapSubscription(playerId, subscribe, dimensionId, false);
    }

    public void setL1MapSubscription(UUID playerId, boolean subscribe, String dimensionId, boolean trainUpdates) {
        Objects.requireNonNull(playerId, "playerId");
        if (subscribe && (dimensionId == null || dimensionId.isBlank())) {
            throw new IllegalArgumentException("L1 map subscription requires a non-blank dimensionId");
        }
        PlayerSyncState state = players.computeIfAbsent(playerId, ignored -> new PlayerSyncState());
        unsubscribeMap(playerId, state);
        if (subscribe) {
            state.l1MapDim = dimensionId.trim();
            state.l1TrainUpdates = trainUpdates;
            mapSubscribers.computeIfAbsent(state.l1MapDim, d -> new LinkedHashSet<>()).add(playerId);
        }
    }

    public void subscribeFramedMap(UUID playerId, String dimensionId, TrackNetwork network) {
        setL1MapSubscription(playerId, true, dimensionId, true);
        players.get(playerId).l1Framed = true;
        watchedMaps.put(dimensionId, network);
        network.watchL1Map();
    }

    private void unsubscribeMap(UUID playerId, PlayerSyncState state) {
        if (state.l1MapDim == null) return;
        Set<UUID> subscribers = mapSubscribers.get(state.l1MapDim);
        subscribers.remove(playerId);
        if (subscribers.isEmpty()) mapSubscribers.remove(state.l1MapDim);
        if (state.l1Framed && subscribers.stream().noneMatch(id -> players.get(id).l1Framed)) {
            var network = watchedMaps.remove(state.l1MapDim);
            if (network != null) network.releaseL1Map();
        }
        state.l1Framed = false;
        state.l1MapDim = null;
        state.lastMap = null;
    }

    public Set<String> l1MapDimensions() {
        return mapSubscribers.isEmpty() ? Set.of() : Collections.unmodifiableSet(mapSubscribers.keySet());
    }

    public Set<UUID> l1MapSubscribers(String dimensionId) {
        if (dimensionId == null) return Set.of();
        Set<UUID> subscribers = mapSubscribers.get(dimensionId.trim());
        return subscribers == null ? Set.of() : Collections.unmodifiableSet(subscribers);
    }

    public enum MapUpdate { NONE, TRAINS, FULL, FRAMED_TRAINS, FRAMED_CHANGES }

    /** All existing viewers share one last frame. New subscribers can have a newer initial snapshot. */
    public final class MapBatch {
        private final L1MapTrainsMsg frame;
        private L1MapTrainsMsg compared;
        private boolean sameMarkers;

        private MapBatch(L1MapTrainsMsg frame) {
            this.frame = frame;
        }

        public MapUpdate update(UUID playerId) {
            PlayerSyncState player = players.get(playerId);
            L1MapTrainsMsg last = player.lastMap;
            if (last == null || last.topologyRevision() != frame.topologyRevision()) {
                return player.l1Framed ? MapUpdate.FRAMED_CHANGES : MapUpdate.FULL;
            }
            if (last != compared) {
                sameMarkers = last.trains().equals(frame.trains());
                compared = last;
            }
            if (sameMarkers) return MapUpdate.NONE;
            if (player.l1Framed) return MapUpdate.FRAMED_TRAINS;
            return player.l1TrainUpdates ? MapUpdate.TRAINS : MapUpdate.FULL;
        }
    }

    public MapBatch mapBatch(L1MapTrainsMsg frame) {
        return new MapBatch(frame);
    }

    public void mapSent(UUID playerId, L1MapTrainsMsg frame) {
        players.get(playerId).lastMap = frame;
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
