package willow.train.hexie.mc.neoforge1211.world;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.LongPredicate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.carrier.FloatingRailPickTarget;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.consist.ConsistStateCodec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy;
import willow.train.hexie.custom.asset.CustomAssetSyncPolicy;
import willow.train.hexie.mc.neoforge1211.consist.ConsistSavedData;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.PaintRegistrySavedData;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldHost;
import willow.train.hexie.mc.neoforge1211.track.TrackNetworkSavedData;
import willow.train.hexie.running.feedback.ConsistMotionStep;
import willow.train.hexie.running.feedback.TrainMotionFeedbackSink;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.station.ticketing.TicketSystem;
import willow.train.hexie.track.engine.BoundaryPort;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.EndState;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionPatch;
import willow.train.hexie.track.engine.SignalAnchor;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.spi.CompositeRailwayBackendHost;
import willow.train.hexie.track.spi.EdgeAttributes;
import willow.train.hexie.track.spi.ExternalTrackSink;
import willow.train.hexie.track.spi.PortalLink;
import willow.train.hexie.track.spi.RailwayBackendHost;
import willow.train.hexie.track.spi.SignalAnchorFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed;

/**
 * Per-server lifecycle holder on MC 1.21.1 NeoForge binding API-1 {@link NeoForgeWorldHost},
 * multi-dimension persisted Z1 {@link TrackNetwork}s fed strictly via API-2 {@link ExternalTrackSink}
 * and {@link SignalAnchorFeed}, world-scoped {@link ContentAssetStore},
 * {@link CustomAssetLifecyclePolicy}/{@link CustomAssetSyncPolicy} lifecycle hooks,
 * {@link BlueprintTableService}, {@link TrainSimulationWorld}, Z0 pick targets,
 * API-2 motion feedback, {@link ServerCarriagePlayerManager}, and {@link TicketSystem.StationLineMap}.
 */
public final class NeoForgeHexieServerState {
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static volatile boolean lifecycleHooksRegistered = false;
    private static volatile MinecraftServer activeServer;
    private static volatile ContentAssetStore assetStore;
    private static volatile CustomAssetLifecyclePolicy customAssetLifecycle;
    private static final CustomAssetSyncPolicy CUSTOM_ASSET_SYNC = new CustomAssetSyncPolicy();
    private static volatile BlueprintTableService blueprintService;
    private static volatile TicketSystem.StationLineMap stationLineMap = new TicketSystem.StationLineMap("default");
    private static volatile TrainSimulationWorld simulationWorld;
    private static final Map<String, TrackNetwork> TRACK_NETWORKS_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Set<Long>> KNOWN_TRACK_EDGES_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<Long, SignalAnchor>> SIGNAL_ANCHORS_BY_DIM = new ConcurrentHashMap<>();
    private record BackendProviderRegistration(
            String backendId,
            LongPredicate ownsEdge,
            LongPredicate ownsNode,
            LongPredicate ownsSignal,
            Function<String, RailwayBackendHost> provider) {}

    private static final Map<String, RailwayBackendHost> RAILWAY_BACKENDS_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, BackendProviderRegistration> RAILWAY_BACKEND_PROVIDERS = new LinkedHashMap<>();
    private static final Map<UUID, DerailState.Status> LAST_FEEDBACK_STATUS = new ConcurrentHashMap<>();
    private static volatile ConsistPickTarget consistPickTarget;
    private static volatile FloatingRailPickTarget railPickTarget;
    private static volatile TrainMotionFeedbackSink feedbackSink;
    private static volatile ConsistSavedData savedData;

    private NeoForgeHexieServerState() {}

    public static synchronized void registerLifecycleHooks() {
        if (lifecycleHooksRegistered) return;
        lifecycleHooksRegistered = true;
        NeoForge.EVENT_BUS.addListener(NeoForgeHexieServerState::onServerStarting);
        // Create resolves live track connections at NORMAL. Restore trains after that
        // index is ready, but before the legacy train migrator runs at LOWEST.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, NeoForgeHexieServerState::restoreTrackNetworks);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, NeoForgeHexieServerState::restoreConsists);
        NeoForge.EVENT_BUS.addListener(NeoForgeHexieServerState::onServerStopping);
        NeoForge.EVENT_BUS.addListener(NeoForgeHexieServerState::onServerStopped);
        NeoForge.EVENT_BUS.addListener(NeoForgeHexieServerState::onServerTick);
        NeoForge.EVENT_BUS.addListener(NeoForgeHexieServerState::onLevelSave);
        NeoForge.EVENT_BUS.addListener(NeoForgeHexieServerState::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(NeoForgeHexieServerState::onPlayerLoggedOut);
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            CUSTOM_ASSET_SYNC.onPlayerJoin(player.getUUID());
        }
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            UUID playerId = player.getUUID();
            CustomAssetLifecyclePolicy lifecycle = customAssetLifecycle;
            if (lifecycle != null) {
                lifecycle.onPlayerDisconnect(playerId);
            }
            CUSTOM_ASSET_SYNC.onPlayerLogout(playerId);
        }
    }

    private static void onLevelSave(LevelEvent.Save event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level != level.getServer().overworld()) return;
        ContentAssetStore store = assetStore;
        if (store == null || store.isClosed()) return;
        try {
            store.flush();
        } catch (IOException e) {
            LOGGER.warn("Failed to save the world asset manifest", e);
        }
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        CustomAssetLifecyclePolicy lifecycle = customAssetLifecycle;
        if (lifecycle == null || lifecycle.isClosed()) return;
        ContentAssetStore store = assetStore;
        if (store != null && event.getServer().getTickCount() % 20 == 0) {
            store.flushPendingAsync();
        }
        try {
            // Delegates 1200-tick (60s) GC cadence & known-hash eviction strictly to :core policy;
            // ContentAssetStore sweeps ONLY explicitly released, unreferenced, unpinned PAINT_PNG blobs.
            Optional<CustomAssetSyncPolicy.ManifestDelta> evictionOpt =
                    CUSTOM_ASSET_SYNC.tickServerGc(lifecycle, System.currentTimeMillis());
            if (evictionOpt.isPresent()) {
                List<String> evictedHexes = evictionOpt.get().removedHashes();
                if (!evictedHexes.isEmpty()) {
                    CustomNetworkHandlers.broadcastPaintEvictions(event.getServer(), evictedHexes);
                }
            }
        } catch (Exception ignored) {
            // Transient file lock on Windows; will retry next sweep cycle
        }
    }

    private static void onServerStarting(ServerStartingEvent event) {
        MinecraftServer server = event.getServer();
        activeServer = server;
        ServerCarriagePlayerManager.onServerStarting();
        HexieCore.setWorldHost(new NeoForgeWorldHost(server));

        Path worldRoot = server.getWorldPath(LevelResource.ROOT);
        Path assetDir = worldRoot.resolve("hexie_assets");
        Path serverRoot = server.getServerDirectory();
        synchronized (NeoForgeHexieServerState.class) {
            closeAssetStoreLocked();
            ContentAssetStore store = ContentAssetStore.openWorld(assetDir);
            assetStore = store;
            customAssetLifecycle = new CustomAssetLifecyclePolicy(store);
            blueprintService = new BlueprintTableService(serverRoot);
        }
        CUSTOM_ASSET_SYNC.onServerStopping();
        stationLineMap = new TicketSystem.StationLineMap("default");

        TRACK_NETWORKS_BY_DIM.clear();
        KNOWN_TRACK_EDGES_BY_DIM.clear();
        SIGNAL_ANCHORS_BY_DIM.clear();
        LAST_FEEDBACK_STATUS.clear();

        if (consistPickTarget != null) HexieCore.rayPicker().unregisterTarget(consistPickTarget);
        if (railPickTarget != null) HexieCore.rayPicker().unregisterTarget(railPickTarget);
        if (feedbackSink != null) HexieCore.motionFeedback().unregister(feedbackSink);

        ConsistManager manager = new ConsistManager();
        simulationWorld = new TrainSimulationWorld(manager, HexieCore.dynamicsSolvers(), HexieCore.motionFeedback());
        trackNetwork("minecraft:overworld");

        consistPickTarget = new ConsistPickTarget(manager);
        railPickTarget = new FloatingRailPickTarget(
                NeoForgeHexieServerState::trackNetwork,
                NeoForgeHexieServerState::knownTrackEdgeIds);
        HexieCore.rayPicker().registerTarget(consistPickTarget);
        HexieCore.rayPicker().registerTarget(railPickTarget);

        feedbackSink = new NeoForgeMotionFeedbackSink();
        HexieCore.motionFeedback().register(feedbackSink);
    }

    private static void restoreTrackNetworks(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();

        // Import world assets before restoring consists, even without Create or any pending trains.
        CustomAssetLifecyclePolicy lifecycle = customAssetLifecycle;
        if (lifecycle != null && !lifecycle.isClosed()) {
            PaintRegistrySavedData reg = PaintRegistrySavedData.get(server);
            if (reg != null) {
                reg.importLegacyAssets(server);
            }
        }

        // Load the saved edges before the track bridges reconcile them with their live graphs.
        for (ServerLevel level : server.getAllLevels()) {
            String dim = level.dimension().location().toString();
            TrackNetwork net = trackNetwork(dim);
            TrackNetworkSavedData trackData = TrackNetworkSavedData.getOrCreate(level);
            for (RailwayGraph.TrackEdge edge : trackData.snapshotEdges()) {
                if (net != null) {
                    net.addEdge(edge);
                    registerTrackEdgeId(dim, edge.geometry().edgeId());
                }
            }
        }
    }

    private static void restoreConsists(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        TrainSimulationWorld sim = simulationWorld;
        if (overworld != null && sim != null) {
            savedData = ConsistSavedData.getOrCreate(overworld);
            savedData.bindAndRestore(sim.consists(), id -> sim.currentTrackAnchor(id).orElse(null));
            for (ConsistTopology topo : sim.consists().allConsists()) {
                ConsistStateCodec.TrackAnchor anchor = savedData.restoredAnchor(topo.trainId());
                String dim = anchor != null ? anchor.dimensionId() : topo.dimensionId();
                try {
                    sim.restoreConsistRuntime(topo, dim, trackNetwork(dim), anchor);
                } catch (RuntimeException ex) {
                    LOGGER.error("Failed to restore consist {} in {}; skipping broken runtime restore", topo.trainId(), dim, ex);
                }
            }
            sim.consists().addLifecycleListener(new ConsistManager.LifecycleListener() {
                @Override public void onConsistCreated(ConsistTopology t) { markSavedDirty(); }
                @Override public void onConsistChanged(ConsistTopology t) { markSavedDirty(); }
                @Override public void onTrainNameChanged(UUID trainId, String trainName) { markSavedDirty(); }
                @Override public void onConsistSplit(UUID originalTrainId, ConsistTopology head, ConsistTopology tail) {
                    markSavedDirty();
                }
                @Override public void onConsistRemoved(UUID id) {
                    LAST_FEEDBACK_STATUS.remove(id);
                    markSavedDirty();
                }
            });
        }
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        // Persist all online players' carriage-relative logout anchors BEFORE simulationWorld & entities are cleared!
        ServerCarriagePlayerManager.persistAllBeforeShutdown(event.getServer());
        if (savedData != null) savedData.setDirty();

        // Clear transient upload staging and per-player known-hash sync state;
        // ContentAssetStore MUST stay open until ServerStoppedEvent so chunks/SavedData finish saving/unloading.
        CustomAssetLifecyclePolicy lifecycle = customAssetLifecycle;
        if (lifecycle != null) {
            lifecycle.onServerStopping();
        }
        CUSTOM_ASSET_SYNC.onServerStopping();

        if (consistPickTarget != null) HexieCore.rayPicker().unregisterTarget(consistPickTarget);
        if (railPickTarget != null) HexieCore.rayPicker().unregisterTarget(railPickTarget);
        if (feedbackSink != null) HexieCore.motionFeedback().unregister(feedbackSink);
        consistPickTarget = null;
        railPickTarget = null;
        feedbackSink = null;
        savedData = null;
        simulationWorld = null;
        activeServer = null;
        TRACK_NETWORKS_BY_DIM.clear();
        KNOWN_TRACK_EDGES_BY_DIM.clear();
        SIGNAL_ANCHORS_BY_DIM.clear();
        LAST_FEEDBACK_STATUS.clear();
        ServerCarriagePlayerManager.clearAll();
        NeoForgeConsistRuntimeBridge.clearEntities();
        HexieCore.trackNetworks().releaseLevel(event.getServer());
        HexieCore.setWorldHost(null);
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        // Close ContentAssetStore strictly AFTER all chunks and SavedData have saved and unloaded.
        synchronized (NeoForgeHexieServerState.class) {
            closeAssetStoreLocked();
            blueprintService = null;
        }
        CUSTOM_ASSET_SYNC.onServerStopping();
    }

    private static synchronized void closeAssetStoreLocked() {
        ContentAssetStore store = assetStore;
        assetStore = null;
        customAssetLifecycle = null;
        if (store != null) {
            store.close();
        }
    }

    public static void markSavedDirty() {
        ConsistSavedData data = savedData;
        if (data != null) data.setDirty();
    }

    public static TrackNetwork trackNetwork(ServerLevel level) {
        if (level == null) return trackNetwork("minecraft:overworld");
        return trackNetwork(level.dimension().location().toString());
    }

    public static TrackNetwork trackNetwork(String dimensionId) {
        MinecraftServer srv = activeServer;
        if (srv == null) return null;
        String dim = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        return TRACK_NETWORKS_BY_DIM.computeIfAbsent(dim, d -> {
            TrackNetwork net = HexieCore.trackNetworks().network(srv, d, 0L);
            RailwayBackendHost host = resolveRailwayBackend(d);
            if (host != null) {
                net.setBackendHost(host);
            }
            return net;
        });
    }

    private static RailwayBackendHost resolveRailwayBackend(String dim) {
        RailwayBackendHost explicit = RAILWAY_BACKENDS_BY_DIM.get(dim);
        List<BackendProviderRegistration> regs;
        synchronized (RAILWAY_BACKEND_PROVIDERS) {
            regs = List.copyOf(RAILWAY_BACKEND_PROVIDERS.values());
        }
        List<CompositeRailwayBackendHost.Entry> entries = new ArrayList<>(regs.size() + 1);
        if (explicit != null) {
            entries.add(new CompositeRailwayBackendHost.Entry("explicit", id -> true, id -> true, id -> true, explicit));
        }
        for (BackendProviderRegistration reg : regs) {
            RailwayBackendHost host = reg.provider().apply(dim);
            if (host != null) {
                entries.add(new CompositeRailwayBackendHost.Entry(
                        reg.backendId(), reg.ownsEdge(), reg.ownsNode(), reg.ownsSignal(), host));
            }
        }
        if (entries.isEmpty()) return null;
        return CompositeRailwayBackendHost.compose(entries);
    }

    /**
     * Registers a named, ownership-routed {@link RailwayBackendHost} provider so multiple external
     * railway compat mods (e.g. Create and MTR) coexist cleanly without overwriting each other.
     */
    public static void addRailwayBackendProvider(
            String backendId,
            LongPredicate ownsEdge,
            LongPredicate ownsNode,
            LongPredicate ownsSignal,
            Function<String, RailwayBackendHost> provider) {
        if (backendId == null || backendId.isBlank() || provider == null) return;
        synchronized (RAILWAY_BACKEND_PROVIDERS) {
            RAILWAY_BACKEND_PROVIDERS.put(
                    backendId,
                    new BackendProviderRegistration(
                            backendId,
                            ownsEdge != null ? ownsEdge : id -> true,
                            ownsNode != null ? ownsNode : id -> true,
                            ownsSignal != null ? ownsSignal : id -> true,
                            provider));
        }
        for (var entry : TRACK_NETWORKS_BY_DIM.entrySet()) {
            RailwayBackendHost host = resolveRailwayBackend(entry.getKey());
            entry.getValue().setBackendHost(host != null ? host : RailwayBackendHost.MINIMAL);
        }
    }

    /** Legacy single-provider registration; delegates to {@link #addRailwayBackendProvider}. */
    public static void setRailwayBackendProvider(Function<String, RailwayBackendHost> provider) {
        if (provider == null) {
            synchronized (RAILWAY_BACKEND_PROVIDERS) {
                RAILWAY_BACKEND_PROVIDERS.remove("default");
            }
            for (var entry : TRACK_NETWORKS_BY_DIM.entrySet()) {
                RailwayBackendHost host = resolveRailwayBackend(entry.getKey());
                entry.getValue().setBackendHost(host != null ? host : RailwayBackendHost.MINIMAL);
            }
            return;
        }
        addRailwayBackendProvider("default", id -> true, id -> true, id -> true, provider);
    }

    /** Registers a {@link RailwayBackendHost} directly for one dimension. */
    public static void registerRailwayBackend(String dimensionId, RailwayBackendHost host) {
        String dim = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        if (host == null) {
            RAILWAY_BACKENDS_BY_DIM.remove(dim);
        } else {
            RAILWAY_BACKENDS_BY_DIM.put(dim, host);
        }
        TrackNetwork net = TRACK_NETWORKS_BY_DIM.get(dim);
        if (net != null) {
            RailwayBackendHost resolved = resolveRailwayBackend(dim);
            net.setBackendHost(resolved != null ? resolved : RailwayBackendHost.MINIMAL);
        }
    }

    /** API-2 inbound {@link StationDirectoryFeed} backed directly by the dimension's {@link TrackNetwork}. */
    public static StationDirectoryFeed stationDirectoryFeed(String dimensionId) {
        return trackNetwork(dimensionId);
    }

    /** Registers an external {@link TrainMotionFeedbackSink} listener on {@link HexieCore#motionFeedback()}. */
    public static void addMotionFeedbackSink(TrainMotionFeedbackSink sink) {
        if (sink != null) HexieCore.motionFeedback().register(sink);
    }

    /** Unregisters an external {@link TrainMotionFeedbackSink} listener. */
    public static void removeMotionFeedbackSink(TrainMotionFeedbackSink sink) {
        if (sink != null) HexieCore.motionFeedback().unregister(sink);
    }

    public static TrackNetwork overworldTracks() {
        return trackNetwork("minecraft:overworld");
    }

    /**
     * API-2 inbound {@link ExternalTrackSink} for external railway backends to push physical track
     * topology into Z1 {@link TrackNetwork}, persist edges across reloads, and notify
     * {@link TrainSimulationWorld} of track-removal patches.
     */
    public static ExternalTrackSink externalTrackSink(ServerLevel level) {
        String dim = level != null ? level.dimension().location().toString() : "minecraft:overworld";
        TrackNetwork net = trackNetwork(dim);
        return new ExternalTrackSink() {
            @Override public RegionKey region(long chunkKey) { return net.region(chunkKey); }

            @Override
            public void addEdge(RailwayGraph.TrackEdge edge) {
                if (net == null || edge == null) return;
                net.addEdge(edge);
                long id = edge.geometry().edgeId();
                registerTrackEdgeId(dim, id);
                if (level != null) TrackNetworkSavedData.getOrCreate(level).putEdge(net.graph().trackEdge(id));
            }

            @Override
            public void loadPage(RegionKey region, long revision, List<BoundaryPort> boundary) {
                if (net != null) net.loadPage(region, revision, boundary);
            }

            @Override
            public void setAvailability(RegionKey region, EndState availability) {
                if (net != null) net.setAvailability(region, availability);
            }

            @Override
            public void locateSwitch(long nodeId, RegionKey region) {
                if (net != null) net.locateSwitch(nodeId, region);
            }

            @Override
            public List<RegionPatch> editChunk(long chunkKey, Collection<RailwayGraph.TrackEdge> replacements,
                                               Set<Long> removed, Map<RegionKey, List<BoundaryPort>> boundaries) {
                if (net == null) return List.of();
                List<RegionPatch> patches = net.editChunk(chunkKey, replacements, removed, boundaries);
                TrackNetworkSavedData store = level != null ? TrackNetworkSavedData.getOrCreate(level) : null;
                if (removed != null) {
                    for (long edgeId : removed) {
                        unregisterTrackEdgeId(dim, edgeId);
                        if (store != null) store.removeEdge(edgeId);
                    }
                }
                if (replacements != null) {
                    for (RailwayGraph.TrackEdge e : replacements) {
                        long id = e.geometry().edgeId();
                        registerTrackEdgeId(dim, id);
                        // editChunk advances the graph revision even after removal and reinsertion.
                        if (store != null) store.putEdge(net.graph().trackEdge(id));
                    }
                }
                TrainSimulationWorld sim = simulationWorld;
                if (sim != null) {
                    for (RegionPatch patch : patches) sim.enqueueTrackPatch(patch);
                }
                return patches;
            }

            @Override
            public EdgeGeometry measureEdge(long edgeId, long fromNode, long toNode, long revision, TrackGeometry geometry) {
                return net.measureEdge(edgeId, fromNode, toNode, revision, geometry);
            }

            @Override
            public void setEdgeAttributes(long edgeId, EdgeAttributes attributes) {
                if (net != null) net.setEdgeAttributes(edgeId, attributes);
            }

            @Override
            public EdgeAttributes edgeAttributes(long edgeId) {
                return net != null ? net.edgeAttributes(edgeId) : EdgeAttributes.DEFAULT;
            }

            @Override
            public void addPortalLink(PortalLink link) {
                if (net != null) net.addPortalLink(link);
            }

            @Override
            public void removePortalLink(long portalId) {
                if (net != null) net.removePortalLink(portalId);
            }

            @Override
            public Collection<PortalLink> portalLinks() {
                return net != null ? net.portalLinks() : List.of();
            }
        };
    }

    /** API-2 inbound {@link SignalAnchorFeed} forwarding external signal anchors into Z1 {@link TrackNetwork}. */
    public static SignalAnchorFeed signalAnchorFeed(String dimensionId) {
        String dim = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        Map<Long, SignalAnchor> anchors = SIGNAL_ANCHORS_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        return new SignalAnchorFeed() {
            @Override
            public void updateSignalAnchors(Collection<SignalAnchor> updated) {
                if (updated == null) return;
                List<SignalAnchor> clean = new ArrayList<>(updated.size());
                for (SignalAnchor a : updated) {
                    if (a != null) {
                        anchors.put(a.signalId(), a);
                        clean.add(a);
                    }
                }
                TrackNetwork net = trackNetwork(dim);
                if (net != null && !clean.isEmpty()) {
                    net.updateSignalAnchors(clean);
                }
            }

            @Override
            public void removeSignalAnchors(Collection<Long> signalIds) {
                if (signalIds == null) return;
                List<Long> clean = new ArrayList<>(signalIds.size());
                for (Long id : signalIds) {
                    if (id != null) {
                        anchors.remove(id);
                        clean.add(id);
                    }
                }
                TrackNetwork net = trackNetwork(dim);
                if (net != null && !clean.isEmpty()) {
                    net.removeSignalAnchors(clean);
                }
            }

            @Override
            public Collection<SignalAnchor> allSignalAnchors() {
                TrackNetwork net = trackNetwork(dim);
                return net != null ? net.allSignalAnchors() : List.copyOf(anchors.values());
            }
        };
    }

    public static void registerTrackEdgeId(String dimensionId, long edgeId) {
        String dim = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        KNOWN_TRACK_EDGES_BY_DIM.computeIfAbsent(dim, k -> ConcurrentHashMap.newKeySet()).add(edgeId);
    }

    public static void unregisterTrackEdgeId(String dimensionId, long edgeId) {
        String dim = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        Set<Long> set = KNOWN_TRACK_EDGES_BY_DIM.get(dim);
        if (set != null) set.remove(edgeId);
    }

    public static Collection<Long> knownTrackEdgeIds(String dimensionId) {
        String dim = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        return KNOWN_TRACK_EDGES_BY_DIM.getOrDefault(dim, Set.of());
    }

    public static ServerLevel levelByDimension(String dimensionId) {
        MinecraftServer srv = activeServer;
        if (srv == null) return null;
        if (dimensionId == null || dimensionId.isBlank()) return srv.overworld();
        ResourceLocation loc = ResourceLocation.tryParse(dimensionId);
        if (loc == null) return srv.overworld();
        for (ServerLevel sl : srv.getAllLevels()) {
            if (sl.dimension().location().equals(loc)) return sl;
        }
        return srv.overworld();
    }

    public static TrainSimulationWorld simulationWorld() {
        return simulationWorld;
    }

    /**
     * Returns the active world-scoped {@link ContentAssetStore} while a server is running (open from
     * {@link ServerStartingEvent} until {@link ServerStoppedEvent}), or {@link Optional#empty()} when
     * no server is active — ZERO fallback to a working-directory {@code hexie_assets} folder.
     */
    public static synchronized Optional<ContentAssetStore> assetStore() {
        ContentAssetStore store = assetStore;
        return (store != null && !store.isClosed()) ? Optional.of(store) : Optional.empty();
    }

    /**
     * Returns the active world-scoped {@link CustomAssetLifecyclePolicy} bound to {@link #assetStore()},
     * or {@link Optional#empty()} when no server is running.
     */
    public static synchronized Optional<CustomAssetLifecyclePolicy> customAssetLifecycle() {
        CustomAssetLifecyclePolicy lifecycle = customAssetLifecycle;
        return (lifecycle != null && !lifecycle.isClosed()) ? Optional.of(lifecycle) : Optional.empty();
    }

    /** Returns the active server-side {@link CustomAssetSyncPolicy} coordinator. */
    public static CustomAssetSyncPolicy customAssetSync() {
        return CUSTOM_ASSET_SYNC;
    }

    public static synchronized BlueprintTableService blueprintService() {
        BlueprintTableService svc = blueprintService;
        if (svc == null) {
            svc = new BlueprintTableService(Path.of("."));
            blueprintService = svc;
        }
        return svc;
    }

    public static TicketSystem.StationLineMap stationLineMap() {
        return stationLineMap;
    }

    /** API-2 outbound motion feedback consumer playing server-side derailment &amp; buffer-stop cues. */
    private static final class NeoForgeMotionFeedbackSink implements TrainMotionFeedbackSink {
        @Override
        public void onMotionStep(ConsistMotionStep step) {
            if (step == null || step.bogeySamples().isEmpty()) return;
            DerailState.Status cur = step.derailState().status();
            DerailState.Status prev = LAST_FEEDBACK_STATUS.put(step.trainId(), cur);
            if (prev == cur) return;
            TrainSimulationWorld sim = simulationWorld;
            String dim = sim != null
                    ? sim.runtimeState(step.trainId()).map(TrainSimulationWorld.ConsistState::dimensionId).orElse("minecraft:overworld")
                    : "minecraft:overworld";
            ServerLevel level = levelByDimension(dim);
            if (level == null) return;
            if (cur == DerailState.Status.DERAILED
                    || (cur == DerailState.Status.AT_TRACK_END && prev == DerailState.Status.ON_TRACK)) {
                markSavedDirty();
            }
        }
    }
}
