package willow.train.hexie.mc.neoforge1211.consist;

import willow.train.hexie.mc.neoforge1211.custom.AttachmentSnapshots;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintServerStore;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.consist.sync.ConsistSyncProtocol;
import willow.train.hexie.consist.sync.L1MapTransfer;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.consist.sync.SyncServerTracker;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.sync.ServerTrainSyncScheduler;
import willow.train.hexie.running.sync.TrainMotionProtocol;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionPatch;
import willow.train.hexie.track.graph.TrackNetwork;

/**
 * Thin MC 1.21.1 server tick, entity synchronization, Start/Stop tracking sync, attachment sync,
 * 3-channel layered sync ({@link ServerTrainSyncScheduler}), and Z0 in-carriage interaction bridge
 * driving {@link TrainSimulationWorld} and {@link SyncServerTracker}.
 */
public final class NeoForgeConsistRuntimeBridge {
    private static final double FIXED_DT_SECONDS = 0.05;
    private static final int L1_MAP_SYNC_INTERVAL_TICKS = 20;
    private static final Map<UUID, CarriageRuntimeEntity> ENTITIES_BY_CARRIAGE = new HashMap<>();
    private static final Map<UUID, SyncPeer> SYNC_CLIENTS = new ConcurrentHashMap<>();
    private static final ServerTrainSyncScheduler SYNC_SCHEDULER = new ServerTrainSyncScheduler();
    private static final Set<TrackNetwork> PATCH_LISTENED_NETWORKS =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Consumer<RegionPatch> REGION_PATCH_LISTENER =
            patch -> SYNC_SCHEDULER.publishRegionPatches(List.of(patch));
    private static volatile boolean registered = false;
    private static ConsistManager boundConsists;
    private static long lastBroadcastCompositionRev = -1L;

    private record SyncPeer(
            ServerGamePacketListenerImpl connection,
            SyncServerTracker tracker,
            SyncServerTracker.Client client) {}

    private static final ConsistManager.ConsistListener CONSIST_LISTENER = new ConsistManager.ConsistListener() {
        @Override
        public void onConsistCreated(ConsistTopology topology) {
            rebindConsistEntities(topology);
        }

        @Override
        public void onConsistChanged(ConsistTopology topology) {
            rebindConsistEntities(topology);
            pruneRemovedCarriageEntities(boundConsists);
        }

        @Override
        public void onConsistSplit(UUID originalTrainId, ConsistTopology head, ConsistTopology tail) {
            willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge.sessionManager().onConsistSplit(head, tail);
            // Rebind surviving head & tail carriages in place WITHOUT premature entity discard or Interest retraction.
            rebindConsistEntities(head);
            rebindConsistEntities(tail);
            pruneRemovedCarriageEntities(boundConsists);
        }

        @Override
        public void onConsistRemoved(UUID trainId) {
            // Only discard carriages genuinely absent from ConsistManager (so coupling merges never retract trainB).
            pruneRemovedCarriageEntities(boundConsists);
        }
    };

    private NeoForgeConsistRuntimeBridge() {}

    public static synchronized void registerLifecycleAndNetwork() {
        if (registered) return;
        registered = true;

        NeoForge.EVENT_BUS.addListener(NeoForgeConsistRuntimeBridge::onServerStarted);
        NeoForge.EVENT_BUS.addListener(NeoForgeConsistRuntimeBridge::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(NeoForgeConsistRuntimeBridge::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(NeoForgeConsistRuntimeBridge::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(NeoForgeConsistRuntimeBridge::onStartTracking);
        NeoForge.EVENT_BUS.addListener(NeoForgeConsistRuntimeBridge::onStopTracking);
        ServerCarriagePlayerManager.register();

        HexieCore.network().register(PacketDirection.C2S, ConsistSyncProtocol.GET_BODY, (ctx, payload) -> {
            TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
            if (sim == null || ctx.senderPlayerId().isEmpty()) return;
            SyncMessage.GetBody req;
            try {
                req = ConsistSyncProtocol.GET_BODY_CODEC.decode(payload);
            } catch (IllegalArgumentException ignored) {
                return;
            }
            ServerPlayer player = resolvePlayer(ctx.senderPlayerId().get());
            if (player == null) return;
            SyncPeer peer = activePeer(player, sim.consists().syncTracker());
            if (peer == null) return;
            peer.client.receive(req).ifPresent(body -> {
                AttachmentSnapshots.send(ConsistSyncProtocol.BODY, ConsistSyncProtocol.BODY_CODEC.encode(body), ctx::reply);
                sim.consists().blockSpace(body.carriageId()).ifPresent(space ->
                        AttachmentSnapshots.send(player.getUUID(), CarriageInteractionProtocol.ATTACHMENTS_S2C,
                                CarriageInteractionProtocol.ATTACHMENTS_CODEC.encode(encodeAttachments(space))));
            });
        });

        HexieCore.network().register(PacketDirection.C2S, ConsistSyncProtocol.INTEREST, (ctx, payload) -> {
            TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
            if (sim == null || ctx.senderPlayerId().isEmpty()) return;
            SyncMessage.Interest msg;
            try {
                msg = ConsistSyncProtocol.INTEREST_CODEC.decode(payload);
            } catch (IllegalArgumentException ignored) {
                return;
            }
            ServerPlayer player = resolvePlayer(ctx.senderPlayerId().get());
            if (player == null) return;
            ensureConsistListenerBound(sim.consists());
            SyncServerTracker tracker = sim.consists().syncTracker();
            SyncPeer peer = ensurePeer(player, tracker, sim.consists().hasConsists());
            peer.client.tracking(msg.carriageId(), msg.tracking()).ifPresent(ack -> {
                ctx.reply(ConsistSyncProtocol.INTEREST, ConsistSyncProtocol.INTEREST_CODEC.encode(ack));
                if (ack.tracking()) {
                    sim.consists().blockSpace(ack.carriageId()).ifPresent(space -> {
                        if (!space.allAttachments().isEmpty()) {
                            AttachmentSnapshots.send(player.getUUID(), CarriageInteractionProtocol.ATTACHMENTS_S2C,
                                    CarriageInteractionProtocol.ATTACHMENTS_CODEC.encode(encodeAttachments(space)));
                        }
                    });
                }
            });
        });

        HexieCore.network().register(PacketDirection.C2S, ConsistSyncProtocol.GET_REGION, (ctx, payload) -> {
            if (ctx.senderPlayerId().isEmpty()) return;
            RegionKey key;
            try {
                key = ConsistSyncProtocol.GET_REGION_CODEC.decode(payload);
            } catch (IllegalArgumentException ignored) {
                return;
            }
            UUID playerId = ctx.senderPlayerId().get();
            ServerPlayer player = resolvePlayer(playerId);
            if (player == null) return;
            String dim = key.dimensionId().toString();
            if (!isKnownServerDimension(player.getServer(), dim)) return;
            TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dim);
            if (net == null) return;
            ensurePatchListenerBound(net);
            SYNC_SCHEDULER.handleGetRegion(playerId, key, k -> net.graph().snapshot(k));
        });

        HexieCore.network().register(PacketDirection.C2S, ConsistSyncProtocol.L1_MAP_SUBSCRIBE_C2S, (ctx, payload) -> {
            if (ctx.senderPlayerId().isEmpty()) return;
            ConsistSyncProtocol.L1MapSubscribeMsg msg;
            try {
                msg = ConsistSyncProtocol.L1_MAP_SUBSCRIBE_CODEC.decode(payload);
            } catch (IllegalArgumentException ignored) {
                return;
            }
            UUID playerId = ctx.senderPlayerId().get();
            ServerPlayer player = resolvePlayer(playerId);
            if (player == null) return;
            if (!msg.subscribe()) {
                SYNC_SCHEDULER.setL1MapSubscription(playerId, false, "");
                return;
            }
            String dim = msg.dimensionId().isBlank()
                    ? player.serverLevel().dimension().location().toString()
                    : msg.dimensionId().trim();
            if (!isKnownServerDimension(player.getServer(), dim)) return;
            TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dim);
            if (net == null) return;
            ensurePatchListenerBound(net);
            TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
            var frame = l1TrainMarkers(dim, net, sim, sim == null ? List.of() : sim.consists().consistsInDimension(dim));
            if (msg.framed()) {
                for (byte[] part : L1MapTransfer.snapshot(net, frame)) {
                    ctx.reply(ConsistSyncProtocol.L1_MAP_FRAME_S2C, part);
                }
                SYNC_SCHEDULER.subscribeFramedMap(playerId, dim, net);
            } else {
                byte[] snapshot = encodeL1Map(net, frame);
                if (!legacyMapFits(player, snapshot)) {
                    SYNC_SCHEDULER.setL1MapSubscription(playerId, false, "");
                    return;
                }
                ctx.reply(ConsistSyncProtocol.L1_MAP_SNAPSHOT_S2C, snapshot);
                SYNC_SCHEDULER.setL1MapSubscription(playerId, true, dim, msg.trainUpdates());
            }
            SYNC_SCHEDULER.mapSent(playerId, frame);
        });

        HexieCore.network().register(PacketDirection.C2S, CarriageInteractionProtocol.INTERACT_C2S, (ctx, payload) -> {
            if (ctx.senderPlayerId().isEmpty()) return;
            ServerPlayer player = resolvePlayer(ctx.senderPlayerId().get());
            if (player == null) return;
            InteractMsg msg;
            try {
                msg = CarriageInteractionProtocol.INTERACT_CODEC.decode(payload);
            } catch (IllegalArgumentException ignored) {
                return;
            }
            NeoForgeCarriageInteractionAdapter.handle(player, msg);
        });
    }

    private static void onServerStarted(ServerStartedEvent event) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim != null) {
            ensureConsistListenerBound(sim.consists());
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            ensurePatchListenerBound(NeoForgeHexieServerState.trackNetwork(level));
        }
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        SYNC_SCHEDULER.onPlayerJoin(player.getUUID());
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) {
            updatePlayerRegions(player);
            return;
        }
        ensureConsistListenerBound(sim.consists());
        ensurePeer(player, sim.consists().syncTracker(), sim.consists().hasConsists());
        syncPlayerNow(player, sim, resolveServerTick(player.getServer()), sim.consists().allConsists());
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            SYNC_SCHEDULER.onPlayerLeave(player.getUUID());
            SYNC_CLIENTS.computeIfPresent(player.getUUID(), (id, p) -> p.connection == player.connection ? null : p);
            NeoForgeCarriageInteractionAdapter.onPlayerLoggedOut(player.getUUID());
        }
    }

    private static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getTarget() instanceof CarriageRuntimeEntity car) {
            car.carriageId().ifPresent(cid -> updateTracking(player, cid, true));
        }
    }

    private static void onStopTracking(PlayerEvent.StopTracking event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getTarget() instanceof CarriageRuntimeEntity car) {
            car.carriageId().ifPresent(cid -> updateTracking(player, cid, false));
        }
    }

    private static void updateTracking(ServerPlayer player, UUID carriageId, boolean active) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null || carriageId == null) return;
        ensureConsistListenerBound(sim.consists());
        SyncServerTracker tracker = sim.consists().syncTracker();
        SyncPeer peer = active
                ? ensurePeer(player, tracker, sim.consists().hasConsists())
                : activePeer(player, tracker);
        if (peer == null) return;
        peer.client.tracking(carriageId, active).ifPresent(interest -> {
            HexieCore.network().sendToPlayer(player.getUUID(), ConsistSyncProtocol.INTEREST,
                    ConsistSyncProtocol.INTEREST_CODEC.encode(interest));
            if (interest.tracking()) {
                sim.consists().blockSpace(carriageId).ifPresent(space -> {
                    if (!space.allAttachments().isEmpty()) {
                        AttachmentSnapshots.send(player.getUUID(), CarriageInteractionProtocol.ATTACHMENTS_S2C,
                                CarriageInteractionProtocol.ATTACHMENTS_CODEC.encode(encodeAttachments(space)));
                    }
                });
            }
        });
    }

    /** O(1) server lookup for an active {@link CarriageRuntimeEntity} by carriage UUID. */
    public static CarriageRuntimeEntity runtimeEntityForCarriage(UUID carriageId) {
        return carriageId == null ? null : ENTITIES_BY_CARRIAGE.get(carriageId);
    }

    public static void clearEntities() {
        for (CarriageRuntimeEntity ent : ENTITIES_BY_CARRIAGE.values()) {
            if (ent != null && !ent.isRemoved()) {
                ent.discard();
            }
        }
        ENTITIES_BY_CARRIAGE.clear();
        if (boundConsists != null) {
            boundConsists.removeConsistListener(CONSIST_LISTENER);
            boundConsists = null;
        }
        SYNC_CLIENTS.clear();
        for (TrackNetwork net : PATCH_LISTENED_NETWORKS) {
            net.removePatchListener(REGION_PATCH_LISTENER);
        }
        PATCH_LISTENED_NETWORKS.clear();
        SYNC_SCHEDULER.clear();
        lastBroadcastCompositionRev = -1L;
        NeoForgeCarriageInteractionAdapter.clearState();
        ServerCarriagePlayerManager.clearAll();
        willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge.clearState();
    }

    /** Broadcasts an incremental {@link SyncMessage.CellPatch} to every client currently tracking {@code carriageId}. */
    public static void broadcastCarriageCellPatch(UUID carriageId, long baseRevision, long newRevision,
                                                  List<SyncMessage.CellChange> changes) {
        // A revision-only patch keeps the next block edit in sync after an attachment-only edit.
        if (carriageId == null || changes == null || newRevision <= baseRevision) return;
        for (var entry : SYNC_CLIENTS.entrySet()) {
            UUID playerId = entry.getKey();
            entry.getValue().client.patch(carriageId, baseRevision, newRevision, changes).ifPresent(patch ->
                    AttachmentSnapshots.send(playerId, ConsistSyncProtocol.CELL_PATCH,
                            ConsistSyncProtocol.CELL_PATCH_CODEC.encode(patch)));
        }
    }

    /** Send one revision step, including any earlier edits still queued on the same carriage. */
    public static void broadcastSpaceCellPatch(CarriageBlockSpace space, long baseRevision) {
        broadcastSpaceCellPatch(space, baseRevision, List.of());
    }

    public static void broadcastSpaceCellPatch(CarriageBlockSpace space, long baseRevision, List<Cell> fallbackCells) {
        if (space == null || space.revision() <= baseRevision) return;
        // An attachment can change the revision before the first block write in this edit.
        baseRevision = Math.min(baseRevision, space.pendingCellBaseRevision());
        List<SyncMessage.CellChange> changes = space.drainPendingCellChanges();
        if (changes.isEmpty() && fallbackCells != null && !fallbackCells.isEmpty()) {
            changes = new ArrayList<>(fallbackCells.size());
            for (Cell c : fallbackCells) {
                BlockStateData s = space.getBlock(c);
                changes.add(new SyncMessage.CellChange(c, s.isAir() ? Optional.empty() : Optional.of(s)));
            }
        }
        broadcastCarriageCellPatch(space.spaceId(), baseRevision, space.revision(), changes);
        releaseDetachedDecals(space);
    }

    private static void releaseDetachedDecals(CarriageBlockSpace space) {
        var removed = space.drainDetachedDecals();
        if (removed.isEmpty()) return;
        for (UUID id : removed) FreePaintServerStore.releaseCarriageSticker(space.spaceId(), id);
        broadcastCarriageAttachments(space);
        NeoForgeHexieServerState.markSavedDirty();
    }

    /** Broadcasts updated carriage attachments (e.g., window cutouts &amp; sticker decals) to tracking clients only. */
    public static void broadcastCarriageAttachments(CarriageBlockSpace space) {
        if (space == null) return;
        UUID spaceId = space.spaceId();
        byte[] encoded = null;
        for (var entry : SYNC_CLIENTS.entrySet()) {
            if (!entry.getValue().client.tracks(spaceId)) continue;
            if (encoded == null) {
                encoded = CarriageInteractionProtocol.ATTACHMENTS_CODEC.encode(encodeAttachments(space));
            }
            AttachmentSnapshots.send(entry.getKey(), CarriageInteractionProtocol.ATTACHMENTS_S2C, encoded);
        }
    }

    private static CarriageAttachmentsMsg encodeAttachments(CarriageBlockSpace space) {
        List<CarriageAttachmentsMsg.AttachmentEntry> list = new ArrayList<>();
        Map<UUID, Cell> cellMap = space.attachmentCells();
        for (AttachmentData att : space.allAttachments()) {
            Cell c = cellMap.getOrDefault(att.attachmentId(), new Cell(0, 0, 0));
            list.add(new CarriageAttachmentsMsg.AttachmentEntry(c, att));
        }
        return new CarriageAttachmentsMsg(space.spaceId(), space.revision(), list);
    }

    private static void onServerTickPost(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;

        ConsistManager mgr = sim.consists();
        ensureConsistListenerBound(mgr);
        MovingBlockInteractions.tick(server, sim);

        boolean hasPlayers = !server.getPlayerList().getPlayers().isEmpty();
        // Tick active driving consoles BEFORE checking consist emptiness so static bench-mode cabs stay responsive
        willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge.tickActiveCabs(sim, hasPlayers);

        List<SyncMessage.Composition> pendingComps = mgr.drainPendingCompositions();
        if (hasPlayers && !pendingComps.isEmpty()) {
            for (SyncMessage.Composition delta : pendingComps) {
                lastBroadcastCompositionRev = delta.compositionRevision();
                HexieCore.network().sendToAll(ConsistSyncProtocol.COMPOSITION,
                        ConsistSyncProtocol.COMPOSITION_CODEC.encode(delta));
            }
        }

        if (!mgr.hasConsists()) {
            boolean clearedAny = !ENTITIES_BY_CARRIAGE.isEmpty();
            if (clearedAny) {
                for (var entry : ENTITIES_BY_CARRIAGE.entrySet()) {
                    CarriageRuntimeEntity ent = entry.getValue();
                    if (ent != null && !ent.isRemoved()) ent.discard();
                    retireCarriageFromPeers(entry.getKey());
                    ServerCarriagePlayerManager.onCarriageRemoved(server, entry.getKey());
                }
                ENTITIES_BY_CARRIAGE.clear();
            }
            if (hasPlayers) syncAllPlayersNow(server, sim, true);
            return;
        }

        if (willow.train.hexie.mc.neoforge1211.base.VehicleConfig.SPEC.isLoaded()) {
            sim.setDynamicsMultipliers(
                    willow.train.hexie.mc.neoforge1211.base.VehicleConfig.ACCELERATION_MULTIPLIER.get(),
                    willow.train.hexie.mc.neoforge1211.base.VehicleConfig.BRAKING_MULTIPLIER.get(),
                    willow.train.hexie.mc.neoforge1211.base.VehicleConfig.LINE_POWER_MULTIPLIER.get());
        }
        sim.tick(FIXED_DT_SECONDS);
        for (ConsistTopology topo : mgr.allConsists()) {
            for (UUID cid : topo.orderedCarriages()) {
                mgr.blockSpace(cid).ifPresent(space -> {
                    if (!space.hasPendingCellChanges()) return;
                    if (hasPlayers) broadcastSpaceCellPatch(space, space.pendingCellBaseRevision());
                    else {
                        space.drainPendingCellChanges();
                        releaseDetachedDecals(space);
                    }
                });
            }
        }
        ServerCarriagePlayerManager.projectAttachedPlayers(server, sim);

        syncRuntimeEntities(server, sim);

        if (hasPlayers) {
            long curCompRev = mgr.syncTracker().compositionRevision();
            if (curCompRev != lastBroadcastCompositionRev) {
                SyncMessage.Composition comp = mgr.syncTracker().snapshot();
                lastBroadcastCompositionRev = comp.compositionRevision();
                HexieCore.network().sendToAll(ConsistSyncProtocol.COMPOSITION,
                        ConsistSyncProtocol.COMPOSITION_CODEC.encode(comp));
            }
            syncAllPlayersNow(server, sim, true);
        }
    }

    /**
     * Synchronizes L0 track region windows and Channel 2 AOI-gated train metadata &amp; scalar motion
     * updates for every online player immediately.
     */
    public static void syncAllPlayersNow(MinecraftServer server, TrainSimulationWorld sim) {
        if (server != null && sim != null) syncAllPlayersNow(server, sim, false);
    }

    private static void syncAllPlayersNow(MinecraftServer server, TrainSimulationWorld sim, boolean periodic) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        long serverTick = resolveServerTick(server);
        var consists = sim.consists().allConsists();
        for (ServerPlayer sp : players) {
            syncPlayerNow(sp, sim, serverTick, consists);
        }
        if (periodic && serverTick % L1_MAP_SYNC_INTERVAL_TICKS == 0L) {
            syncL1MapSubscribers(server, sim, consists);
        }
    }

    /**
     * Triggers an immediate AOI-gated Channel 2 train metadata &amp; scalar motion sync across all
     * online players after out-of-tick mutations (e.g., coupling, wrench tuning, iTrains edits).
     */
    public static void flushImmediateMotionSync() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (server == null || sim == null) return;
        syncAllPlayersNow(server, sim);
    }

    /** Immediately pushes L0 regions, composition, and train motion for a player after login restore teleport/placement. */
    public static void syncPlayerAfterRestore(ServerPlayer player) {
        if (player == null) return;
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        ensureConsistListenerBound(sim.consists());
        ensurePeer(player, sim.consists().syncTracker(), sim.consists().hasConsists());
        syncPlayerNow(player, sim, resolveServerTick(player.getServer()), sim.consists().allConsists());
    }

    private static void syncPlayerNow(ServerPlayer sp, TrainSimulationWorld sim, long serverTick,
            Collection<ConsistTopology> consists) {
        if (sp == null || sim == null) return;
        ServerLevel level = sp.serverLevel();
        if (level == null) return;
        String dimId = level.dimension().location().toString();
        updatePlayerRegions(sp);
        Set<UUID> forceVisible = collectForceVisibleTrains(sp, sim);
        ServerTrainSyncScheduler.PlayerTickOutput out = SYNC_SCHEDULER.tickPlayer(
                sp.getUUID(),
                serverTick,
                dimId,
                new Point3(sp.getX(), sp.getY(), sp.getZ()),
                sim,
                forceVisible, consists);
        for (byte[] payload : out.regionPayloads()) {
            HexieCore.network().sendToPlayer(sp.getUUID(), ConsistSyncProtocol.REGION, payload);
        }
        for (TrainMotionProtocol.TrainMetaMsg meta : out.metaMessages()) {
            HexieCore.network().sendToPlayer(sp.getUUID(), TrainMotionProtocol.TRAIN_META_S2C,
                    TrainMotionProtocol.TRAIN_META_CODEC.encode(meta));
        }
        out.motionBatch().ifPresent(batch -> HexieCore.network().sendToPlayer(
                sp.getUUID(), TrainMotionProtocol.TRAIN_MOTION_S2C,
                TrainMotionProtocol.TRAIN_MOTION_CODEC.encode(batch)));
    }

    private static void updatePlayerRegions(ServerPlayer sp) {
        if (sp == null) return;
        ServerLevel level = sp.serverLevel();
        if (level == null) return;
        String dimId = level.dimension().location().toString();
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(level);
        if (net == null) return;
        ensurePatchListenerBound(net);
        SYNC_SCHEDULER.updatePlayerRegionWindow(
                sp.getUUID(), dimId, sp.getX(), sp.getZ(), k -> net.graph().snapshot(k));
    }

    private static void ensurePatchListenerBound(TrackNetwork net) {
        if (net != null && PATCH_LISTENED_NETWORKS.add(net)) {
            net.addPatchListener(REGION_PATCH_LISTENER);
        }
    }

    private static void syncL1MapSubscribers(MinecraftServer server, TrainSimulationWorld sim,
            Collection<ConsistTopology> consists) {
        if (SYNC_SCHEDULER.l1MapDimensions().isEmpty()) return;
        List<UUID> incompatible = null;
        for (String dim : SYNC_SCHEDULER.l1MapDimensions()) {
            if (!isKnownServerDimension(server, dim)) continue;
            TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dim);
            if (net == null) continue;
            var frame = l1TrainMarkers(dim, net, sim, consists);
            var batch = SYNC_SCHEDULER.mapBatch(frame);
            byte[] full = null;
            byte[] markers = null;
            List<byte[]> staticUpdate = null;
            List<byte[]> trainUpdate = null;
            for (UUID playerId : SYNC_SCHEDULER.l1MapSubscribers(dim)) {
                switch (batch.update(playerId)) {
                    case NONE -> {}
                    case FRAMED_CHANGES -> {
                        if (staticUpdate == null) staticUpdate = L1MapTransfer.changes(net, frame, net.watchL1Map());
                        sendMapFrames(playerId, staticUpdate);
                    }
                    case FRAMED_TRAINS -> {
                        if (trainUpdate == null) trainUpdate = L1MapTransfer.markers(frame);
                        sendMapFrames(playerId, trainUpdate);
                    }
                    case TRAINS -> {
                        if (markers == null) markers = ConsistSyncProtocol.L1_MAP_TRAINS_CODEC.encode(frame);
                        if (!legacyMapFits(server.getPlayerList().getPlayer(playerId), markers)) {
                            if (incompatible == null) incompatible = new ArrayList<>();
                            incompatible.add(playerId);
                            continue;
                        }
                        HexieCore.network().sendToPlayer(playerId, ConsistSyncProtocol.L1_MAP_TRAINS_S2C, markers);
                    }
                    case FULL -> {
                        if (full == null) full = encodeL1Map(net, frame);
                        if (!legacyMapFits(server.getPlayerList().getPlayer(playerId), full)) {
                            if (incompatible == null) incompatible = new ArrayList<>();
                            incompatible.add(playerId);
                            continue;
                        }
                        HexieCore.network().sendToPlayer(playerId, ConsistSyncProtocol.L1_MAP_SNAPSHOT_S2C, full);
                    }
                }
                SYNC_SCHEDULER.mapSent(playerId, frame);
            }
            if (staticUpdate != null) net.watchL1Map().clear();
        }
        if (incompatible != null) {
            for (UUID id : incompatible) SYNC_SCHEDULER.setL1MapSubscription(id, false, "");
        }
    }

    private static void sendMapFrames(UUID playerId, List<byte[]> frames) {
        for (byte[] part : frames) {
            HexieCore.network().sendToPlayer(playerId, ConsistSyncProtocol.L1_MAP_FRAME_S2C, part);
        }
    }

    private static boolean legacyMapFits(ServerPlayer player, byte[] payload) {
        if (payload.length <= NetworkChannel.MAX_PAYLOAD_BYTES) return true;
        if (player != null) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "HeXie 线路图需要分片传输。请更新客户端后重新打开线路图。"));
        }
        return false;
    }

    private static byte[] encodeL1Map(TrackNetwork net, ConsistSyncProtocol.L1MapTrainsMsg frame) {
        return ConsistSyncProtocol.L1_MAP_SNAPSHOT_CODEC.encode(new ConsistSyncProtocol.L1MapSnapshotMsg(
                frame.dimensionId(), frame.topologyRevision(), net.l1TopologySummary(),
                List.copyOf(net.allStations()), frame.trains()));
    }

    private static ConsistSyncProtocol.L1MapTrainsMsg l1TrainMarkers(
            String dimensionId, TrackNetwork net, TrainSimulationWorld sim, Collection<ConsistTopology> consists) {
        List<ConsistSyncProtocol.L1TrainBlip> blips = new ArrayList<>();
        for (ConsistTopology topo : consists) {
            if (!topo.isInDimension(dimensionId)) continue;
            Point3 headPos = resolveTrainHeadPos(sim, topo);
            if (headPos == null) continue;
            double speed = sim.runtimeState(topo.trainId())
                    .map(TrainSimulationWorld.ConsistState::lastSpeedMps)
                    .orElse(topo.speedMps());
            if (!Double.isFinite(speed)) speed = 0.0;
            blips.add(new ConsistSyncProtocol.L1TrainBlip(
                    topo.trainId(), headPos, speed, topo.derailState().isDerailed()));
        }
        return new ConsistSyncProtocol.L1MapTrainsMsg(dimensionId, net.l1MapRevision(), blips);
    }

    private static Point3 resolveTrainHeadPos(TrainSimulationWorld sim, ConsistTopology topo) {
        UUID frontCar = topo.frontCarriageId();
        var spaceOpt = sim.consists().blockSpace(frontCar);
        if (spaceOpt.isPresent()) {
            var pos = spaceOpt.get().worldPose().position();
            if (Double.isFinite(pos.x()) && Double.isFinite(pos.y()) && Double.isFinite(pos.z())) {
                return new Point3(pos.x(), pos.y(), pos.z());
            }
        }
        return sim.trainCenter(topo.trainId())
                .filter(p -> Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z()))
                .orElse(null);
    }

    private static Set<UUID> collectForceVisibleTrains(ServerPlayer sp, TrainSimulationWorld sim) {
        Set<UUID> forced = null;
        Optional<UUID> attachedCar = ServerCarriagePlayerManager.attachedCarriageId(sp.getUUID());
        if (attachedCar.isPresent()) {
            Optional<UUID> tid = sim.consists().consistOfCarriage(attachedCar.get()).map(ConsistTopology::trainId);
            if (tid.isPresent()) {
                forced = new HashSet<>(2);
                forced.add(tid.get());
            }
        }
        Optional<UUID> pendingCar = ServerCarriagePlayerManager.pendingRestoreCarriageId(sp.getUUID());
        if (pendingCar.isPresent()) {
            Optional<UUID> tid = sim.consists().consistOfCarriage(pendingCar.get()).map(ConsistTopology::trainId);
            if (tid.isPresent()) {
                if (forced == null) forced = new HashSet<>(2);
                forced.add(tid.get());
            }
        }
        if (sp.getVehicle() instanceof HexieSeatEntity seat) {
            Optional<UUID> seatCar = seat.attachedCarriageId();
            if (seatCar.isPresent()) {
                Optional<UUID> tid = sim.consists().consistOfCarriage(seatCar.get()).map(ConsistTopology::trainId);
                if (tid.isPresent()) {
                    if (forced == null) forced = new HashSet<>(2);
                    forced.add(tid.get());
                }
            }
            Optional<UUID> seatTrain = seat.cabTrainId();
            if (seatTrain.isPresent()) {
                if (forced == null) forced = new HashSet<>(2);
                forced.add(seatTrain.get());
            }
        }
        return forced == null ? Set.of() : forced;
    }

    private static long resolveServerTick(MinecraftServer server) {
        if (server == null) return 0L;
        return server.overworld() != null ? server.overworld().getGameTime() : server.getTickCount();
    }

    private static boolean isKnownServerDimension(MinecraftServer server, String dimensionId) {
        if (server == null || dimensionId == null || dimensionId.isBlank()) return false;
        for (ServerLevel level : server.getAllLevels()) {
            if (dimensionId.equals(level.dimension().location().toString())) {
                return true;
            }
        }
        return false;
    }

    private static void syncRuntimeEntities(MinecraftServer server, TrainSimulationWorld sim) {
        Set<UUID> liveCarriages = new HashSet<>();
        for (ConsistTopology topo : sim.consists().allConsists()) {
            String dim = sim.runtimeState(topo.trainId())
                    .map(TrainSimulationWorld.ConsistState::dimensionId).orElse(topo.dimensionId());
            ServerLevel level = NeoForgeHexieServerState.levelByDimension(dim);
            if (level == null) level = server.overworld();
            if (level == null) continue;
            for (UUID cid : topo.orderedCarriages()) {
                liveCarriages.add(cid);
                Pose pose = sim.consists().blockSpace(cid).map(CarriageBlockSpace::worldPose).orElse(null);
                CarriageRuntimeEntity ent = ENTITIES_BY_CARRIAGE.get(cid);
                if (ent == null || ent.isRemoved() || ent.level() != level) {
                    if (ent != null && !ent.isRemoved()) ent.discard();
                    ent = new CarriageRuntimeEntity(NeoForgeConsistRegistries.CARRIAGE_ENTITY.get(), level);
                    ent.bindIds(topo.trainId(), cid);
                    if (pose != null) {
                        ent.setPos(pose.position().x(), pose.position().y(), pose.position().z());
                    }
                    level.addFreshEntity(ent);
                    ENTITIES_BY_CARRIAGE.put(cid, ent);
                } else {
                    if (!ent.trainId().map(topo.trainId()::equals).orElse(false)) {
                        ent.bindIds(topo.trainId(), cid);
                    }
                    if (pose != null) {
                        double px = pose.position().x();
                        double py = pose.position().y();
                        double pz = pose.position().z();
                        double dx = px - ent.getX();
                        double dy = py - ent.getY();
                        double dz = pz - ent.getZ();
                        boolean chunkChanged = (((int) Math.floor(px)) >> 4) != (((int) Math.floor(ent.getX())) >> 4)
                                || (((int) Math.floor(pz)) >> 4) != (((int) Math.floor(ent.getZ())) >> 4);
                        if (chunkChanged || dx * dx + dy * dy + dz * dz > 1.0) {
                            ent.setPos(px, py, pz);
                        }
                    }
                }
            }
        }
        ENTITIES_BY_CARRIAGE.entrySet().removeIf(e -> {
            if (!liveCarriages.contains(e.getKey())) {
                if (e.getValue() != null && !e.getValue().isRemoved()) e.getValue().discard();
                retireCarriageFromPeers(e.getKey());
                ServerCarriagePlayerManager.onCarriageRemoved(server, e.getKey());
                return true;
            }
            return false;
        });
    }

    private static void ensureConsistListenerBound(ConsistManager mgr) {
        if (mgr == null || boundConsists == mgr) return;
        if (boundConsists != null) {
            boundConsists.removeConsistListener(CONSIST_LISTENER);
        }
        boundConsists = mgr;
        mgr.addConsistListener(CONSIST_LISTENER);
    }

    private static void rebindConsistEntities(ConsistTopology topology) {
        if (topology == null) return;
        UUID trainId = topology.trainId();
        for (UUID cid : topology.orderedCarriages()) {
            CarriageRuntimeEntity ent = ENTITIES_BY_CARRIAGE.get(cid);
            if (ent != null && !ent.isRemoved()) {
                ent.bindIds(trainId, cid);
            }
        }
    }

    private static void pruneRemovedCarriageEntities(ConsistManager mgr) {
        if (mgr == null || ENTITIES_BY_CARRIAGE.isEmpty()) return;
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        ENTITIES_BY_CARRIAGE.entrySet().removeIf(entry -> {
            UUID cid = entry.getKey();
            if (mgr.blockSpace(cid).isPresent()) return false;
            CarriageRuntimeEntity ent = entry.getValue();
            if (ent != null && !ent.isRemoved()) ent.discard();
            retireCarriageFromPeers(cid);
            ServerCarriagePlayerManager.onCarriageRemoved(server, cid);
            return true;
        });
    }

    private static void retireCarriageFromPeers(UUID carriageId) {
        if (carriageId == null) return;
        for (var entry : SYNC_CLIENTS.entrySet()) {
            UUID playerId = entry.getKey();
            entry.getValue().client.tracking(carriageId, false).ifPresent(interest ->
                    HexieCore.network().sendToPlayer(playerId, ConsistSyncProtocol.INTEREST,
                            ConsistSyncProtocol.INTEREST_CODEC.encode(interest)));
        }
    }

    private static SyncPeer ensurePeer(ServerPlayer player, SyncServerTracker tracker, boolean sendComposition) {
        UUID playerId = player.getUUID();
        SyncPeer previous = SYNC_CLIENTS.get(playerId);
        if (previous != null && previous.connection == player.connection && previous.tracker == tracker) {
            return previous;
        }
        SyncPeer fresh = new SyncPeer(player.connection, tracker, tracker.new Client());
        if (previous == null) {
            SyncPeer raced = SYNC_CLIENTS.putIfAbsent(playerId, fresh);
            if (raced != null && raced.connection == player.connection && raced.tracker == tracker) {
                return raced;
            }
            if (raced != null) {
                SYNC_CLIENTS.put(playerId, fresh);
            }
        } else {
            SYNC_CLIENTS.put(playerId, fresh);
        }
        if (sendComposition) {
            HexieCore.network().sendToPlayer(playerId, ConsistSyncProtocol.COMPOSITION,
                    ConsistSyncProtocol.COMPOSITION_CODEC.encode(tracker.snapshot()));
        }
        return fresh;
    }

    private static SyncPeer activePeer(ServerPlayer player, SyncServerTracker tracker) {
        SyncPeer peer = SYNC_CLIENTS.get(player.getUUID());
        return (peer != null && peer.connection == player.connection && peer.tracker == tracker) ? peer : null;
    }

    private static ServerPlayer resolvePlayer(UUID playerId) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null || playerId == null ? null : server.getPlayerList().getPlayer(playerId);
    }
}
