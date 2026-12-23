package willow.train.hexie.mc.forge1201.world;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.carrier.FloatingRailPickTarget;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.mc.forge1201.consist.ConsistSavedData;
import willow.train.hexie.mc.forge1201.consist.ForgeConsistRuntimeBridge;
import willow.train.hexie.mc.forge1201.host.ForgePlayerCarryHook;
import willow.train.hexie.mc.forge1201.host.ForgeWorldHost;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.station.ticketing.TicketSystem;
import willow.train.hexie.track.graph.TrackNetwork;

/**
 * Per-server lifecycle holder on MC 1.20.1 Forge binding API-1 {@link ForgeWorldHost},
 * world-scoped {@link ContentAssetStore}, {@link BlueprintTableService}, {@link TrainSimulationWorld},
 * Z0 pick targets, player carry hook, and {@link TicketSystem.StationLineMap}.
 */
public final class ForgeHexieServerState {
    private static volatile ContentAssetStore assetStore;
    private static volatile BlueprintTableService blueprintService;
    private static volatile TicketSystem.StationLineMap stationLineMap = new TicketSystem.StationLineMap("default");
    private static volatile TrainSimulationWorld simulationWorld;
    private static volatile TrackNetwork overworldTracks;
    private static final Set<Long> KNOWN_TRACK_EDGES = ConcurrentHashMap.newKeySet();
    private static volatile ConsistPickTarget consistPickTarget;
    private static volatile FloatingRailPickTarget railPickTarget;
    private static volatile ConsistSavedData savedData;
    private static final ForgePlayerCarryHook CARRY_HOOK =
            new ForgePlayerCarryHook(ForgeHexieServerState::simulationWorld);

    private ForgeHexieServerState() {}

    public static void registerLifecycleHooks() {
        MinecraftForge.EVENT_BUS.addListener(ForgeHexieServerState::onServerStarting);
        MinecraftForge.EVENT_BUS.addListener(ForgeHexieServerState::onServerStarted);
        MinecraftForge.EVENT_BUS.addListener(ForgeHexieServerState::onServerStopping);
        CARRY_HOOK.install();
    }

    private static void onServerStarting(ServerStartingEvent event) {
        MinecraftServer server = event.getServer();
        HexieCore.setWorldHost(new ForgeWorldHost(server));

        Path worldRoot = server.getWorldPath(LevelResource.ROOT);
        Path assetDir = worldRoot.resolve("hexie_assets");
        Path serverRoot = server.getServerDirectory().toPath();
        assetStore = new ContentAssetStore(assetDir);
        blueprintService = new BlueprintTableService(serverRoot);
        stationLineMap = new TicketSystem.StationLineMap("default");

        ConsistManager manager = new ConsistManager();
        simulationWorld = new TrainSimulationWorld(manager, HexieCore.dynamicsSolvers(), HexieCore.motionFeedback());
        overworldTracks = HexieCore.trackNetworks().network(server, "minecraft:overworld", 0L);
        KNOWN_TRACK_EDGES.clear();

        consistPickTarget = new ConsistPickTarget(manager);
        railPickTarget = new FloatingRailPickTarget(() -> overworldTracks, () -> KNOWN_TRACK_EDGES);
        HexieCore.rayPicker().registerTarget(consistPickTarget);
        HexieCore.rayPicker().registerTarget(railPickTarget);
    }

    private static void onServerStarted(ServerStartedEvent event) {
        ServerLevel overworld = event.getServer().overworld();
        TrainSimulationWorld sim = simulationWorld;
        if (overworld != null && sim != null) {
            savedData = ConsistSavedData.getOrCreate(overworld);
            savedData.bindAndRestore(sim.consists());
            for (ConsistTopology topo : sim.consists().allConsists()) {
                sim.ensureRuntimeAttached(topo, "minecraft:overworld");
            }
            sim.consists().addLifecycleListener(new ConsistManager.LifecycleListener() {
                @Override public void onConsistCreated(ConsistTopology t) { markSavedDirty(); }
                @Override public void onConsistChanged(ConsistTopology t) { markSavedDirty(); }
                @Override public void onConsistRemoved(UUID id) { markSavedDirty(); }
            });
        }
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        if (savedData != null) savedData.setDirty();
        if (consistPickTarget != null) HexieCore.rayPicker().unregisterTarget(consistPickTarget);
        if (railPickTarget != null) HexieCore.rayPicker().unregisterTarget(railPickTarget);
        consistPickTarget = null;
        railPickTarget = null;
        savedData = null;
        simulationWorld = null;
        overworldTracks = null;
        KNOWN_TRACK_EDGES.clear();
        CARRY_HOOK.clearAll();
        ForgeConsistRuntimeBridge.clearEntities();
        HexieCore.trackNetworks().releaseLevel(event.getServer());
        HexieCore.setWorldHost(null);
        assetStore = null;
        blueprintService = null;
        ForgeLevelBlockSpace.clearCachedAttachments();
    }

    public static void markSavedDirty() {
        ConsistSavedData data = savedData;
        if (data != null) data.setDirty();
    }

    public static String equipment(UUID carriageId) {
        ConsistSavedData data = savedData;
        return data == null ? null : data.equipment(carriageId);
    }

    public static void registerTrackEdgeId(long edgeId) {
        KNOWN_TRACK_EDGES.add(edgeId);
    }

    public static Collection<Long> knownTrackEdgeIds() {
        return KNOWN_TRACK_EDGES;
    }

    public static TrackNetwork overworldTracks() {
        return overworldTracks;
    }

    public static TrainSimulationWorld simulationWorld() {
        return simulationWorld;
    }

    public static ContentAssetStore assetStore() {
        ContentAssetStore store = assetStore;
        if (store == null) {
            store = new ContentAssetStore(Path.of("hexie_assets"));
            assetStore = store;
        }
        return store;
    }

    public static BlueprintTableService blueprintService() {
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
}
