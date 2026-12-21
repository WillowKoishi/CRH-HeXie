package willow.train.hexie.mc.neoforge1211.consist;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker.*;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.RelativeMoveC2S;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.RelativeStateS2C;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/** Connects NeoForge player events and network packets to the carriage tracker. */
public final class ServerCarriagePlayerManager {
    private static final double RELATIVE_SYNC_AOI_RADIUS_SQ = 160.0 * 160.0;
    private static final double BOARDING_RADIUS_SQ = 96.0 * 96.0;
    private static final ServerCarriagePlayerTracker TRACKER = new ServerCarriagePlayerTracker();
    private static final CarriageLoginRestore RESTORE = new CarriageLoginRestore();
    private static final Map<UUID, Set<UUID>> TRACKED_CARS = new ConcurrentHashMap<>();
    private static final Map<UUID, Set<UUID>> SENT_ATTACHED_OBSERVERS = new ConcurrentHashMap<>();
    private static volatile boolean shuttingDown;
    private static long serverTick;

    private ServerCarriagePlayerManager() {}

    public static void register() {
        HexieCore.network().register(PacketDirection.C2S, CarriagePlayerProtocol.PLAYER_RELATIVE_MOVE_C2S, (ctx, bytes) -> {
            ServerPlayer player = sender(ctx.senderPlayerId());
            if (player != null) handleMoveC2S(player, CarriagePlayerProtocol.decodeMove(bytes));
        });
        HexieCore.network().register(PacketDirection.C2S, CarriagePlayerProtocol.PLAYER_RESTORE_ACK_C2S, (ctx, bytes) -> {
            ServerPlayer player = sender(ctx.senderPlayerId());
            if (player != null) TRACKER.handleRestoreAck(player.getUUID(), CarriagePlayerProtocol.decodeRestoreAck(bytes));
        });
        HexieSeatEntity.setServerSeatLifecycleHook(new HexieSeatEntity.ServerSeatLifecycleHook() {
            @Override
            public void onPlayerMountedCarriageSeat(ServerPlayer player, HexieSeatEntity seat, SeatedAttachment anchor) {
                onPlayerMountedSeat(player, anchor);
            }

            @Override
            public void onPlayerDismountedCarriageSeat(ServerPlayer player, HexieSeatEntity seat,
                                                      UUID carriageId, UUID trainId, Vec hint) {
                onPlayerDismountedSeat(player, carriageId, trainId, hint);
            }
        });
        var events = NeoForge.EVENT_BUS;
        events.addListener(ServerCarriagePlayerManager::onPlayerLoggedIn);
        events.addListener(ServerCarriagePlayerManager::onPlayerLoggedOut);
        events.addListener(ServerCarriagePlayerManager::onStartTracking);
        events.addListener(ServerCarriagePlayerManager::onStopTracking);
        events.addListener(ServerCarriagePlayerManager::onPlayerTick);
        events.addListener(ServerCarriagePlayerManager::onDeath);
        events.addListener(ServerCarriagePlayerManager::onDimensionChange);
        events.addListener(ServerCarriagePlayerManager::onPlayerClone);
        events.addListener((ServerStoppingEvent event) -> {
            if (!shuttingDown) persistAllBeforeShutdown(event.getServer());
        });
    }

    public static void onServerStarting() { shuttingDown = false; }
    public static ServerCarriagePlayerTracker tracker() { return TRACKER; }
    public static boolean isAttached(UUID pid) { return TRACKER.isAttached(pid); }
    public static boolean isCarried(UUID pid) { return TRACKER.isCarried(pid); }
    public static Optional<UUID> attachedCarriageId(UUID pid) { return TRACKER.attachedCarriageId(pid); }
    public static Optional<UUID> pendingRestoreCarriageId(UUID pid) { return TRACKER.pendingRestoreCarriageId(pid); }
    public static boolean hasSupportedPlayers(UUID cid) { return TRACKER.hasSupportedPlayers(cid); }
    public static boolean wasCarriedBy(UUID pid, UUID cid) { return TRACKER.wasCarriedBy(pid, cid); }
    public static boolean isAwaitingRestore(UUID pid) { return TRACKER.isAwaitingCarriageRestore(pid); }
    public static boolean canCarry(UUID pid, boolean awaitingTp) { return TRACKER.canCarry(pid, awaitingTp); }
    public static void handleRestoreAck(ServerPlayer p, long token) { if (p != null) TRACKER.handleRestoreAck(p.getUUID(), token); }
    public static void onPlayerMountedSeat(ServerPlayer p) { onPlayerMountedSeat(p, null); }

    public static void onPlayerMountedSeat(ServerPlayer player, SeatedAttachment seat) {
        if (player != null) {
            TRACKER.onPlayerMountedSeat(player.getUUID(), seat, poseOf(player), serverTick)
                    .ifPresent(message -> broadcast(player.server, message));
        }
    }

    public static void onPlayerDismountedSeat(ServerPlayer player, UUID carriageId, UUID trainId, Vec hint) {
        if (player == null) return;
        TRACKER.onPlayerDismountedSeat(player.getUUID(), carriageId, trainId, dimensionOf(player), hint, serverTick);
        if (player.connection instanceof CarriagePlayerConnectionAccess access) access.hexie$grounded();
    }

    public static void detachPlayer(ServerPlayer player, boolean notify) {
        if (player == null) return;
        var detach = TRACKER.detachPlayer(player.getUUID(), poseOf(player), serverTick);
        if (notify) detach.ifPresent(message -> broadcast(player.server, message));
        else SENT_ATTACHED_OBSERVERS.remove(player.getUUID());
    }

    public static void onServerTeleport(ServerPlayer player, boolean restoreTeleport) {
        if (player == null || restoreTeleport) return;
        UUID id = player.getUUID();
        if (TRACKER.hasPendingLoginRestore(id) && !shuttingDown) RESTORE.clear(player);
        else RESTORE.release(id);
        TRACKER.onServerTeleport(id, false, poseOf(player), serverTick)
                .ifPresent(message -> broadcast(player.server, message));
    }

    private static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof ServerPlayer player)) return;
        RESTORE.clear(player);
        TRACKER.onPlayerDeath(player.getUUID(), poseOf(player), serverTick)
                .ifPresent(message -> broadcast(player.server, message));
    }

    private static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (player.connection instanceof CarriagePlayerConnectionAccess access && access.hexie$isRestoreTeleporting()) return;
        RESTORE.clear(player);
        TRACKER.onPlayerChangedDimension(player.getUUID(), false, poseOf(player), serverTick)
                .ifPresent(message -> broadcast(player.server, message));
    }

    private static void onPlayerClone(PlayerEvent.Clone event) {
        if (!(event.getOriginal() instanceof ServerPlayer original)) return;
        TRACKER.onPlayerCloned(original.getUUID());
        RESTORE.clear(original);
        event.getEntity().getPersistentData().remove(PlayerCarriageSavedData.PLAYER_BACKUP_NBT_KEY);
    }

    public static boolean retainTrackingForBoarding(ServerPlayer player, UUID carriageId, String dimension, double range) {
        return TRACKER.retainTrackingForBoarding(player.getUUID(), carriageId, dimensionOf(player), dimension,
                new Vec(player.getX(), player.getY(), player.getZ()), range, serverTick);
    }

    public static void onCarriageRemoved(MinecraftServer server, UUID carriageId) {
        if (server == null || carriageId == null) return;
        TRACKED_CARS.values().forEach(cars -> cars.remove(carriageId));
        var messages = TRACKER.onCarriageRemoved(carriageId,
                id -> poseOf(server.getPlayerList().getPlayer(id)), serverTick);
        for (var message : messages) broadcast(server, message);
    }

    public static void clearAll() {
        RESTORE.close();
        TRACKED_CARS.clear();
        SENT_ATTACHED_OBSERVERS.clear();
        TRACKER.clearAll();
        serverTick = 0;
    }

    public static boolean onVanillaMovePacket(ServerPlayer player) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        boolean live = sim != null && TRACKER.attachedCarriageId(player.getUUID())
                .flatMap(sim::currentSupportFrame).isPresent();
        var decision = TRACKER.onVanillaMovePacket(player.getUUID(), contextOf(player, false), live,
                poseOf(player), serverTick);
        decision.detachBroadcast().ifPresent(message -> broadcast(player.server, message));
        return decision.suppressPacket();
    }

    public static void persistAllBeforeShutdown(MinecraftServer server) {
        shuttingDown = true;
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (server == null || server.overworld() == null || sim == null) return;
        CarriageLookup lookup = resolver(sim);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            TRACKER.captureLogoutAnchor(player.getUUID(), seatOf(player), poseOf(player), dimensionOf(player), lookup)
                    .ifPresent(anchor -> RESTORE.save(player, anchor));
        }
    }

    public static void projectAttachedPlayers(MinecraftServer server, TrainSimulationWorld sim) {
        if (server == null || sim == null) return;
        var players = server.getPlayerList();
        if (players.getPlayers().isEmpty()) return;
        serverTick = server.overworld() == null ? serverTick + 1L : server.overworld().getGameTime();
        recordBoardingHistory(sim, players.getPlayers());
        TickSyncResult result = TRACKER.tickServer(serverTick, resolver(sim),
                id -> contextOf(players.getPlayer(id), false), id -> poseOf(players.getPlayer(id)));
        for (var pose : result.idleProjections()) {
            ServerPlayer player = players.getPlayer(pose.playerId());
            if (player != null && player.connection instanceof CarriagePlayerConnectionAccess access) {
                access.hexie$projectIdleCarriagePose(v3(pose.worldPos()), pose.worldYaw());
            }
        }
        for (var message : result.observerBroadcasts()) broadcast(server, message);
    }

    private static void recordBoardingHistory(TrainSimulationWorld sim, List<ServerPlayer> players) {
        for (ConsistTopology train : sim.consists().allConsists()) {
            boolean moving = Math.abs(train.speedMps()) > 1e-5;
            if (!moving && serverTick % 10L != 0) continue;
            if (!nearPlayer(sim, train, players)) continue;
            for (UUID carriageId : train.orderedCarriages()) {
                var space = sim.consists().blockSpace(carriageId).orElse(null);
                if (space == null) continue;
                var pose = space.worldPose();
                var r = pose.rotation();
                Vec pos = pose.position();
                Vec delta = moving ? pos.subtract(sim.previousSupportFrame(carriageId)
                        .map(SupportFrame::origin).orElse(pos)) : Vec.ZERO;
                TRACKER.recordCarriageBoardingSample(carriageId, serverTick, pos, delta,
                        new Quat(r.x(), r.y(), r.z(), r.w()));
            }
        }
        TRACKER.pruneBoardingHistory(serverTick);
    }

    private static boolean nearPlayer(TrainSimulationWorld sim, ConsistTopology train, List<ServerPlayer> players) {
        for (ServerPlayer player : players) {
            if (player == null) continue;
            UUID carriageId = TRACKER.attachedCarriageId(player.getUUID()).orElse(null);
            if (carriageId != null && train.containsCarriage(carriageId)) return true;
            if (!train.dimensionId().equals(dimensionOf(player))) continue;
            Point3 pos = new Point3(player.getX(), player.getY(), player.getZ());
            if (sim.minCarriageDistanceSq(train.trainId(), pos) <= BOARDING_RADIUS_SQ) return true;
        }
        return false;
    }

    private static void handleMoveC2S(ServerPlayer player, RelativeMoveC2S message) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        var result = TRACKER.handleMoveC2S(player.getUUID(), contextOf(player, true), message, resolver(sim), serverTick);
        if (result instanceof MoveResult.AcceptedAttached move
                && player.connection instanceof CarriagePlayerConnectionAccess access) {
            access.hexie$acceptCarriageMovement(v3(move.worldPos()), v3(move.localMovement()), v3(move.worldMovement()),
                    move.worldYaw(), move.pitch(), move.onGround());
        } else if (result instanceof MoveResult.AcceptedDetach exit) {
            if (player.connection instanceof CarriagePlayerConnectionAccess access) {
                access.hexie$acceptCarriageMovement(v3(exit.worldPos()), Vec3.ZERO, Vec3.ZERO,
                        exit.worldYaw(), exit.pitch(), exit.onGround());
            }
            exit.detachBroadcast().ifPresent(packet -> broadcast(player.server, packet));
        }
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        UUID id = player.getUUID();
        var saved = RESTORE.load(player);
        var login = TRACKER.onPlayerLogin(id, saved, resolver(sim), resolveServerTick(player.server));
        for (var message : login.initialOtherPlayerStates()) sendState(id, message);
        if (saved.isPresent()) applyRestore(player, sim, login.restorePlan());
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        UUID id = player.getUUID();
        RESTORE.release(id);
        TRACKED_CARS.remove(id);
        SENT_ATTACHED_OBSERVERS.values().forEach(observers -> observers.remove(id));
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        var result = TRACKER.onPlayerLogout(id, seatOf(player), poseOf(player), dimensionOf(player),
                sim == null ? null : resolver(sim), shuttingDown, resolveServerTick(player.server));
        if (!result.preserveExistingSavedAnchor()) {
            result.savedAnchor().ifPresentOrElse(anchor -> RESTORE.save(player, anchor), () -> RESTORE.clear(player));
        }
        result.detachBroadcast().ifPresent(message -> broadcast(player.server, message));
        SENT_ATTACHED_OBSERVERS.remove(id);
    }

    private static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        UUID id = player.getUUID();
        UUID carriageId = TRACKER.pendingRestoreCarriageId(id).orElse(null);
        if (carriageId == null) return;
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        boolean ready = RESTORE.prepare(player, sim, carriageId) && tracks(id, carriageId);
        var plan = TRACKER.tickPendingLoginRestore(id, contextOf(player, true), resolver(sim), ready,
                resolveServerTick(player.server));
        applyRestore(player, sim, plan);
    }

    private static void applyRestore(ServerPlayer player, TrainSimulationWorld sim, RestorePlan plan) {
        UUID id = player.getUUID();
        switch (plan) {
            case RestorePlan.RestoreSeated seated -> {
                var space = sim.consists().blockSpace(seated.carriageId()).orElse(null);
                if (RESTORE.mount(player, seated, space)) return;
                RestorePlan fallback = TRACKER.fallbackSeatedRestoreToStanding(id, seated,
                        resolver(sim), resolveServerTick(player.server));
                applyRestore(player, sim, fallback);
            }
            case RestorePlan.TeleportToCarriage teleport -> RESTORE.teleportToCarriage(player, teleport);
            case RestorePlan.FallbackWorld fallback -> RESTORE.fallback(player, fallback);
            case RestorePlan.RestoreStanding standing -> {
                RESTORE.stand(player, standing);
                sendState(id, standing.ownerRestorePacket());
                broadcast(player.server, standing.observerStatePacket());
            }
            case RestorePlan.None ignored -> {
                if (!TRACKER.hasPendingLoginRestore(id)) RESTORE.clear(player);
            }
            case RestorePlan.WaitForCarriage ignored -> {}
        }
    }

    private static long resolveServerTick(MinecraftServer srv) {
        if (srv != null && srv.overworld() != null) {
            serverTick = srv.overworld().getGameTime();
        }
        return serverTick;
    }

    private static SeatedAttachment seatOf(ServerPlayer player) {
        return player.getVehicle() instanceof HexieSeatEntity seat
                ? seat.toSeatedAttachment(dimensionOf(player)).orElse(null) : null;
    }

    private static PlayerContext contextOf(ServerPlayer player, boolean checkTeleport) {
        if (player == null) return null;
        boolean awaiting = checkTeleport && player.connection instanceof CarriagePlayerConnectionAccess access
                && access.hexie$updateAwaitingTeleport();
        return new PlayerContext(dimensionOf(player), player.isAlive(), player.isRemoved(), player.isPassenger(),
                player.wonGame, player.isSleeping(), player.isChangingDimension(), player.isSpectator(),
                player.getAbilities().flying, player.isFallFlying(), awaiting);
    }

    private static WorldPoseSnapshot poseOf(ServerPlayer player) {
        if (player == null) return null;
        Vec pos = new Vec(player.getX(), player.getY(), player.getZ());
        return new WorldPoseSnapshot(pos, player.getYRot(), player.getXRot());
    }

    private static RestoreCarriageResolver resolver(TrainSimulationWorld sim) {
        return RestoreCarriageResolver.from(sim.consists(), sim::currentSupportFrame);
    }

    private static ServerPlayer sender(Optional<UUID> id) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null || id.isEmpty() ? null : server.getPlayerList().getPlayer(id.get());
    }

    private static String dimensionOf(ServerPlayer player) {
        return player.serverLevel().dimension().location().toString();
    }

    private static Vec3 v3(Vec v) {
        return new Vec3(v.x(), v.y(), v.z());
    }

    private static void onStartTracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        UUID id = player.getUUID();
        long tick = resolveServerTick(player.server);
        if (event.getTarget() instanceof ServerPlayer target) {
            TRACKER.onObserverStartTrackingPlayer(id, target.getUUID(), tick).ifPresent(message -> sendState(id, message));
        } else if (event.getTarget() instanceof CarriageRuntimeEntity car) {
            car.carriageId().ifPresent(carriageId -> {
                TRACKED_CARS.computeIfAbsent(id, key -> ConcurrentHashMap.newKeySet()).add(carriageId);
                for (var message : TRACKER.onObserverStartTrackingCarriage(id, carriageId, tick)) sendState(id, message);
            });
        }
    }

    private static void onStopTracking(PlayerEvent.StopTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || !(event.getTarget() instanceof CarriageRuntimeEntity car)) return;
        Set<UUID> tracked = TRACKED_CARS.get(player.getUUID());
        if (tracked != null) car.carriageId().ifPresent(tracked::remove);
    }

    private static boolean tracks(UUID playerId, UUID carriageId) {
        Set<UUID> cars = TRACKED_CARS.get(playerId);
        return cars != null && cars.contains(carriageId);
    }

    private static void sendState(UUID recipient, RelativeStateS2C message) {
        sendState(recipient, message, CarriagePlayerProtocol.encodeState(message));
    }

    private static void sendState(UUID recipient, RelativeStateS2C message, byte[] payload) {
        HexieCore.network().sendToPlayer(recipient, CarriagePlayerProtocol.PLAYER_RELATIVE_STATE_S2C, payload);
        if (message.attached() && !message.restore() && !recipient.equals(message.playerId())) {
            SENT_ATTACHED_OBSERVERS.computeIfAbsent(message.playerId(), key -> ConcurrentHashMap.newKeySet())
                    .add(recipient);
        }
    }

    private static void broadcast(MinecraftServer server, RelativeStateS2C message) {
        if (server == null) return;
        var players = server.getPlayerList();
        broadcast(players.getPlayer(message.playerId()), players.getPlayers(), message);
    }

    private static void broadcast(ServerPlayer subject, List<ServerPlayer> online, RelativeStateS2C message) {
        // A detach must also reach everyone who saw this passenger before they left tracking range.
        Set<UUID> previous = message.attached() ? null : SENT_ATTACHED_OBSERVERS.remove(message.playerId());
        byte[] payload = null;
        for (ServerPlayer observer : online) {
            UUID recipient = observer.getUUID();
            if (recipient.equals(message.playerId())) continue;
            boolean watching = message.attached() ? tracks(recipient, message.carriageId())
                    : previous != null && previous.contains(recipient);
            if (!watching && !nearby(observer, subject)) continue;
            if (payload == null) payload = CarriagePlayerProtocol.encodeState(message);
            sendState(recipient, message, payload);
        }
    }

    private static boolean nearby(ServerPlayer observer, ServerPlayer subject) {
        return subject != null && observer.serverLevel() == subject.serverLevel()
                && observer.position().distanceToSqr(subject.position()) <= RELATIVE_SYNC_AOI_RADIUS_SQ;
    }
}
