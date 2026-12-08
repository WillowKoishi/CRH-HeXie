package willow.train.hexie.mc.forge1201.consist;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.ConsistSyncProtocol;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.consist.sync.SyncServerTracker;
import willow.train.hexie.mc.forge1201.world.ForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/**
 * Thin MC 1.20.1 server tick &amp; entity synchronization bridge driving {@link TrainSimulationWorld}.
 */
public final class ForgeConsistRuntimeBridge {
    private static final double FIXED_DT_SECONDS = 0.05;
    private static final Map<UUID, CarriageRuntimeEntity> ENTITIES_BY_CARRIAGE = new HashMap<>();
    private static final Map<UUID, SyncServerTracker.Client> SYNC_CLIENTS = new ConcurrentHashMap<>();

    private ForgeConsistRuntimeBridge() {}

    public static void registerLifecycleAndNetwork() {
        MinecraftForge.EVENT_BUS.addListener(ForgeConsistRuntimeBridge::onServerTick);
        HexieCore.network().register(PacketDirection.C2S, ConsistSyncProtocol.GET_BODY, (ctx, payload) -> {
            TrainSimulationWorld sim = ForgeHexieServerState.simulationWorld();
            if (sim == null || ctx.senderPlayerId().isEmpty()) return;
            SyncMessage.GetBody req = ConsistSyncProtocol.GET_BODY_CODEC.decode(payload);
            SyncServerTracker.Client client = SYNC_CLIENTS.computeIfAbsent(
                    ctx.senderPlayerId().get(), k -> sim.consists().syncTracker().new Client());
            client.receive(req).ifPresent(body ->
                    ctx.reply(ConsistSyncProtocol.BODY, ConsistSyncProtocol.BODY_CODEC.encode(body)));
        });
        HexieCore.network().register(PacketDirection.C2S, ConsistSyncProtocol.INTEREST, (ctx, payload) -> {
            TrainSimulationWorld sim = ForgeHexieServerState.simulationWorld();
            if (sim == null || ctx.senderPlayerId().isEmpty()) return;
            SyncMessage.Interest msg = ConsistSyncProtocol.INTEREST_CODEC.decode(payload);
            SyncServerTracker.Client client = SYNC_CLIENTS.computeIfAbsent(
                    ctx.senderPlayerId().get(), k -> sim.consists().syncTracker().new Client());
            client.tracking(msg.carriageId(), msg.tracking()).ifPresent(ack ->
                    ctx.reply(ConsistSyncProtocol.INTEREST, ConsistSyncProtocol.INTEREST_CODEC.encode(ack)));
        });
    }

    public static void clearEntities() {
        ENTITIES_BY_CARRIAGE.clear();
        SYNC_CLIENTS.clear();
    }

    private static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        TrainSimulationWorld sim = ForgeHexieServerState.simulationWorld();
        if (sim == null) return;

        ConsistManager mgr = sim.consists();
        if (mgr.allConsists().isEmpty()) {
            if (!ENTITIES_BY_CARRIAGE.isEmpty()) {
                for (CarriageRuntimeEntity ent : ENTITIES_BY_CARRIAGE.values()) {
                    if (!ent.isRemoved()) ent.discard();
                }
                ENTITIES_BY_CARRIAGE.clear();
            }
            return;
        }

        sim.tick(FIXED_DT_SECONDS);

        ServerLevel overworld = server.overworld();
        if (overworld != null) {
            syncRuntimeEntities(overworld, sim);
        }

        if (!server.getPlayerList().getPlayers().isEmpty()) {
            byte[] poseBytes = sim.encodePoseSyncPayload();
            HexieCore.network().sendToAll(TrainSimulationWorld.POSE_SYNC_S2C, poseBytes);
        }
    }

    private static void syncRuntimeEntities(ServerLevel level, TrainSimulationWorld sim) {
        java.util.Set<UUID> liveCarriages = new java.util.HashSet<>();
        for (ConsistTopology topo : sim.consists().allConsists()) {
            for (UUID cid : topo.orderedCarriages()) {
                liveCarriages.add(cid);
                Pose pose = sim.consists().blockSpace(cid).map(s -> s.worldPose()).orElse(null);
                CarriageRuntimeEntity ent = ENTITIES_BY_CARRIAGE.get(cid);
                if (ent == null || ent.isRemoved()) {
                    ent = new CarriageRuntimeEntity(ForgeConsistRegistries.CARRIAGE_ENTITY.get(), level);
                    ent.bindIds(topo.trainId(), cid);
                    if (pose != null) {
                        ent.setPos(pose.position().x(), pose.position().y(), pose.position().z());
                    }
                    level.addFreshEntity(ent);
                    ENTITIES_BY_CARRIAGE.put(cid, ent);
                } else if (pose != null) {
                    ent.setPos(pose.position().x(), pose.position().y(), pose.position().z());
                }
            }
        }
        ENTITIES_BY_CARRIAGE.entrySet().removeIf(e -> {
            if (!liveCarriages.contains(e.getKey())) {
                if (!e.getValue().isRemoved()) e.getValue().discard();
                return true;
            }
            return false;
        });
    }
}
