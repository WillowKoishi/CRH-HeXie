package willow.train.hexie.mc.neoforge1211.consist;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.spatial.model.*;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker.*;
import willow.train.hexie.consist.sync.*;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.*;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.world.*;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/** Ultra-thin MC event/network adapter over {@link ServerCarriagePlayerTracker} (zero server collision validation). */
public final class ServerCarriagePlayerManager {
    private record RestoreTicket(ServerLevel level, ChunkPos chunk, int entityId) {}
    private static final double RELATIVE_SYNC_AOI_RADIUS_SQ = 160.0 * 160.0;
    private static final ServerCarriagePlayerTracker TRACKER = new ServerCarriagePlayerTracker();
    private static final Map<UUID, RestoreTicket> TICKETS = new ConcurrentHashMap<>();
    private static final Map<UUID, Set<UUID>> TRACKED_CARS = new ConcurrentHashMap<>();
    private static final Map<UUID, Set<UUID>> SENT_ATTACHED_OBSERVERS = new ConcurrentHashMap<>();
    private static volatile boolean shuttingDown = false;
    private static long serverTick = 0L;
    private ServerCarriagePlayerManager() {}
    public static void register() {
        HexieCore.network().register(PacketDirection.C2S, CarriagePlayerProtocol.PLAYER_RELATIVE_MOVE_C2S, (ctx, p) -> { ServerPlayer pl = sender(ctx.senderPlayerId()); if (pl != null) handleMoveC2S(pl, CarriagePlayerProtocol.decodeMove(p)); });
        HexieCore.network().register(PacketDirection.C2S, CarriagePlayerProtocol.PLAYER_RESTORE_ACK_C2S, (ctx, p) -> { ServerPlayer pl = sender(ctx.senderPlayerId()); if (pl != null) TRACKER.handleRestoreAck(pl.getUUID(), CarriagePlayerProtocol.decodeRestoreAck(p)); });
        HexieSeatEntity.setServerSeatLifecycleHook(new HexieSeatEntity.ServerSeatLifecycleHook() {
            @Override public void onPlayerMountedCarriageSeat(ServerPlayer pl, HexieSeatEntity s, SeatedAttachment a) { onPlayerMountedSeat(pl, a); }
            @Override public void onPlayerDismountedCarriageSeat(ServerPlayer pl, HexieSeatEntity s, UUID c, UUID t, Vec h) { onPlayerDismountedSeat(pl, c, t, h); }
        });
        NeoForge.EVENT_BUS.addListener(ServerCarriagePlayerManager::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(ServerCarriagePlayerManager::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.StartTracking e) -> { if (e.getEntity() instanceof ServerPlayer o) { long tick = resolveServerTick(o.server); if (e.getTarget() instanceof ServerPlayer t) TRACKER.onObserverStartTrackingPlayer(o.getUUID(), t.getUUID(), tick).ifPresent(m -> sendState(o.getUUID(), m)); else if (e.getTarget() instanceof CarriageRuntimeEntity c) c.carriageId().ifPresent(id -> { TRACKED_CARS.computeIfAbsent(o.getUUID(), k -> ConcurrentHashMap.newKeySet()).add(id); for (RelativeStateS2C m : TRACKER.onObserverStartTrackingCarriage(o.getUUID(), id, tick)) sendState(o.getUUID(), m); }); } });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.StopTracking e) -> { if (e.getEntity() instanceof ServerPlayer o && e.getTarget() instanceof CarriageRuntimeEntity c) c.carriageId().ifPresent(id -> { Set<UUID> s = TRACKED_CARS.get(o.getUUID()); if (s != null) s.remove(id); }); });
        NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Post e) -> { TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld(); if (e.getEntity() instanceof ServerPlayer p && sim != null && TRACKER.hasPendingLoginRestore(p.getUUID())) applyRestore(p, sim, TRACKER.tickPendingLoginRestore(p.getUUID(), ctxOf(p, true), resolver(sim), isRestoreCarReady(p, sim), resolveServerTick(p.server))); });
        NeoForge.EVENT_BUS.addListener((LivingDeathEvent e) -> { if (!e.isCanceled() && e.getEntity() instanceof ServerPlayer p) { clearRestore(p); TRACKER.onPlayerDeath(p.getUUID(), poseOf(p), serverTick).ifPresent(m -> broadcast(p.server, p.getUUID(), m)); } });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> { if (e.getEntity() instanceof ServerPlayer p && !(p.connection instanceof CarriagePlayerConnectionAccess c && c.hexie$isRestoreTeleporting())) { clearRestore(p); TRACKER.onPlayerChangedDimension(p.getUUID(), false, poseOf(p), serverTick).ifPresent(m -> broadcast(p.server, p.getUUID(), m)); } });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.Clone e) -> { if (e.getOriginal() instanceof ServerPlayer o) { TRACKER.onPlayerCloned(o.getUUID()); clearRestore(o); e.getEntity().getPersistentData().remove(PlayerCarriageSavedData.PLAYER_BACKUP_NBT_KEY); } });
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> { if (!shuttingDown) persistAllBeforeShutdown(e.getServer()); });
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
    public static void onPlayerMountedSeat(ServerPlayer p, SeatedAttachment s) { if (p != null) TRACKER.onPlayerMountedSeat(p.getUUID(), s, poseOf(p), serverTick).ifPresent(m -> broadcast(p.server, p.getUUID(), m)); }
    public static void onPlayerDismountedSeat(ServerPlayer p, UUID cid, UUID tid, Vec hint) { if (p != null) { TRACKER.onPlayerDismountedSeat(p.getUUID(), cid, tid, dimOf(p), hint, serverTick); if (p.connection instanceof CarriagePlayerConnectionAccess c) c.hexie$grounded(); } }
    public static void detachPlayer(ServerPlayer p, boolean notify) { if (p != null) TRACKER.detachPlayer(p.getUUID(), poseOf(p), serverTick).ifPresent(m -> { if (notify) broadcast(p.server, p.getUUID(), m); }); }
    public static void onServerTeleport(ServerPlayer p, boolean restoreTp) { if (!restoreTp) releaseTicket(p.getUUID()); TRACKER.onServerTeleport(p.getUUID(), restoreTp, poseOf(p), serverTick).ifPresent(m -> broadcast(p.server, p.getUUID(), m)); }
    public static boolean retainTrackingForBoarding(ServerPlayer p, UUID cid, String dim, double range) { return TRACKER.retainTrackingForBoarding(p.getUUID(), cid, dimOf(p), dim, new Vec(p.getX(), p.getY(), p.getZ()), range, serverTick); }
    public static void onCarriageRemoved(MinecraftServer s, UUID cid) { if (s != null) for (RelativeStateS2C m : TRACKER.onCarriageRemoved(cid, id -> poseOf(s.getPlayerList().getPlayer(id)), serverTick)) broadcast(s, m.playerId(), m); }
    public static void clearAll() { TICKETS.values().forEach(t -> t.level.getChunkSource().removeRegionTicket(TicketType.POST_TELEPORT, t.chunk, 3, t.entityId)); TICKETS.clear(); TRACKED_CARS.clear(); SENT_ATTACHED_OBSERVERS.clear(); TRACKER.clearAll(); serverTick = 0L; }
    public static boolean onVanillaMovePacket(ServerPlayer p) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        var dec = TRACKER.onVanillaMovePacket(p.getUUID(), ctxOf(p, false), sim != null && TRACKER.attachedCarriageId(p.getUUID()).flatMap(sim::currentSupportFrame).isPresent(), poseOf(p), serverTick);
        dec.detachBroadcast().ifPresent(m -> broadcast(p.server, p.getUUID(), m)); return dec.suppressPacket();
    }
    public static void persistAllBeforeShutdown(MinecraftServer s) {
        shuttingDown = true; TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld(); if (s == null || s.overworld() == null || sim == null) return;
        CarriageLookup l = resolver(sim); for (ServerPlayer p : s.getPlayerList().getPlayers()) TRACKER.captureLogoutAnchor(p.getUUID(), seatOf(p), poseOf(p), dimOf(p), l).ifPresent(a -> saveAnchor(p, a));
    }
    public static void projectAttachedPlayers(MinecraftServer srv, TrainSimulationWorld sim) {
        if (srv == null || sim == null) return;
        List<ServerPlayer> onlinePlayers = srv.getPlayerList().getPlayers();
        if (onlinePlayers.isEmpty()) return;
        serverTick = srv.overworld() != null ? srv.overworld().getGameTime() : serverTick + 1L;
        final double boardingInterestRadiusSq = 96.0 * 96.0;
        for (ConsistTopology topo : sim.consists().allConsists()) {
            boolean moving = Math.abs(topo.speedMps()) > 1e-5;
            if (!moving && (serverTick % 10L) != 0L) continue;
            // Skip 20 Hz boarding history for distant unattended consists (>96m from all online players).
            boolean anyPlayerNear = false;
            String trainDim = topo.dimensionId();
            for (int pi = 0, psz = onlinePlayers.size(); pi < psz; pi++) {
                ServerPlayer sp = onlinePlayers.get(pi);
                if (sp == null) continue;
                if (TRACKER.attachedCarriageId(sp.getUUID()).map(topo::containsCarriage).orElse(false)) {
                    anyPlayerNear = true;
                    break;
                }
                if (!trainDim.equals(dimOf(sp))) continue;
                double dSq = sim.minCarriageDistanceSq(
                        topo.trainId(), new willow.train.hexie.base.math.Point3(sp.getX(), sp.getY(), sp.getZ()));
                if (dSq <= boardingInterestRadiusSq) {
                    anyPlayerNear = true;
                    break;
                }
            }
            if (!anyPlayerNear) continue;
            for (UUID cid : topo.orderedCarriages()) {
                sim.consists().blockSpace(cid).ifPresent(sp -> {
                    Pose po = sp.worldPose(); var r = po.rotation();
                    Vec prev = moving ? sim.previousSupportFrame(cid).map(SupportFrame::origin).orElse(po.position()) : po.position();
                    TRACKER.recordCarriageBoardingSample(cid, serverTick, po.position(), moving ? po.position().subtract(prev) : Vec.ZERO, new Quat(r.x(), r.y(), r.z(), r.w()));
                });
            }
        }
        TRACKER.pruneBoardingHistory(serverTick);
        TickSyncResult res = TRACKER.tickServer(serverTick, resolver(sim), id -> ctxOf(srv.getPlayerList().getPlayer(id), false), id -> poseOf(srv.getPlayerList().getPlayer(id)));
        for (IdleProjection ip : res.idleProjections()) { ServerPlayer pl = srv.getPlayerList().getPlayer(ip.playerId()); if (pl != null && pl.connection instanceof CarriagePlayerConnectionAccess c) c.hexie$projectIdleCarriagePose(v3(ip.worldPos()), ip.worldYaw()); }
        for (RelativeStateS2C m : res.observerBroadcasts()) broadcast(srv, m.playerId(), m);
    }
    private static void handleMoveC2S(ServerPlayer p, RelativeMoveC2S msg) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld(); if (sim == null) return;
        MoveResult res = TRACKER.handleMoveC2S(p.getUUID(), ctxOf(p, true), msg, resolver(sim), serverTick);
        if (res instanceof MoveResult.AcceptedAttached a && p.connection instanceof CarriagePlayerConnectionAccess c) c.hexie$acceptCarriageMovement(v3(a.worldPos()), v3(a.localMovement()), v3(a.worldMovement()), a.worldYaw(), a.pitch(), a.onGround());
        else if (res instanceof MoveResult.AcceptedDetach d) { if (p.connection instanceof CarriagePlayerConnectionAccess c) c.hexie$acceptCarriageMovement(v3(d.worldPos()), Vec3.ZERO, Vec3.ZERO, d.worldYaw(), d.pitch(), d.onGround()); d.detachBroadcast().ifPresent(m -> broadcast(p.server, p.getUUID(), m)); }
    }
    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent e) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld(); if (!(e.getEntity() instanceof ServerPlayer p) || sim == null) return;
        UUID pid = p.getUUID();
        long tick = resolveServerTick(p.server);
        Optional<SavedAnchor> saved = loadAnchor(p); LoginResult res = TRACKER.onPlayerLogin(pid, saved, resolver(sim), tick);
        for (RelativeStateS2C m : res.initialOtherPlayerStates()) sendState(pid, m); if (saved.isPresent()) applyRestore(p, sim, res.restorePlan());
    }
    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        UUID pid = p.getUUID();
        long tick = resolveServerTick(p.server);
        releaseTicket(pid); TRACKED_CARS.remove(pid); SENT_ATTACHED_OBSERVERS.values().forEach(obs -> obs.remove(pid));
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        LogoutResult r = TRACKER.onPlayerLogout(pid, seatOf(p), poseOf(p), dimOf(p), sim == null ? null : resolver(sim), shuttingDown, tick);
        if (!r.preserveExistingSavedAnchor()) r.savedAnchor().ifPresentOrElse(a -> saveAnchor(p, a), () -> clearRestore(p));
        r.detachBroadcast().ifPresent(m -> broadcast(p.server, pid, m));
        SENT_ATTACHED_OBSERVERS.remove(pid);
    }
    private static void applyRestore(ServerPlayer p, TrainSimulationWorld sim, RestorePlan plan) {
        switch (plan) {
            case RestorePlan.TeleportToCarriage tp -> { ServerLevel lvl = NeoForgeHexieServerState.levelByDimension(tp.dimensionId()); if (lvl != null) { keepTicket(p, lvl, chunkOf(tp.worldPos())); restoreTeleport(p, lvl, tp.worldPos(), tp.worldYaw(), tp.pitch()); NeoForgeConsistRuntimeBridge.syncPlayerAfterRestore(p); } }
            case RestorePlan.FallbackWorld fb -> { clearRestore(p); ServerLevel lvl = NeoForgeHexieServerState.levelByDimension(fb.dimensionId()); if (lvl != null && (p.serverLevel() != lvl || p.position().distanceToSqr(fb.worldPos().x(), fb.worldPos().y(), fb.worldPos().z()) > 1e-8)) restoreTeleport(p, lvl, fb.worldPos(), p.getYRot(), fb.pitch()); }
            case RestorePlan.RestoreSeated rs -> {
                ServerLevel lvl = NeoForgeHexieServerState.levelByDimension(rs.dimensionId()); ChunkPos cp = chunkOf(rs.worldPos()); boolean ok = false;
                if (lvl != null && lvl.getChunkSource().getChunkNow(cp.x, cp.z) != null) {
                    HexieSeatEntity seat = new HexieSeatEntity(lvl); BlockPos con = rs.consoleCell().map(NeoForgeLevelBlockSpace::toBlockPos).orElse(null);
                    seat.setPos(rs.worldPos().x(), rs.worldPos().y(), rs.worldPos().z()); seat.setYRot(rs.worldYaw());
                    seat.setSeatAnchor(rs.seatCell() != null ? NeoForgeLevelBlockSpace.toBlockPos(rs.seatCell()) : (con != null ? con : BlockPos.ZERO), rs.eyeHeightOffset(), Math.max(0, rs.seatSlot()));
                    seat.bindToCarriage(rs.trainId(), rs.carriageId(), rs.localPos(), rs.cabMode(), con, rs.simpleMode());
                    ok = lvl.addFreshEntity(seat) && p.startRiding(seat, true); if (!ok && !seat.isRemoved()) seat.discard();
                }
                if (!ok) applyRestore(p, sim, TRACKER.fallbackSeatedRestoreToStanding(p.getUUID(), rs, resolver(sim), resolveServerTick(p.server))); else clearRestore(p);
            }
            case RestorePlan.RestoreStanding st -> { clearRestore(p); p.setPos(st.worldPos().x(), st.worldPos().y(), st.worldPos().z()); p.serverLevel().getChunkSource().move(p); p.connection.resetPosition(); if (p.connection instanceof CarriagePlayerConnectionAccess c) c.hexie$grounded(); NeoForgeConsistRuntimeBridge.syncPlayerAfterRestore(p); sendState(p.getUUID(), st.ownerRestorePacket()); broadcast(p.server, p.getUUID(), st.observerStatePacket()); }
            case RestorePlan.None n -> { if (!TRACKER.hasPendingLoginRestore(p.getUUID())) clearRestore(p); }
            case RestorePlan.WaitForCarriage w -> {}
        }
    }
    private static long resolveServerTick(MinecraftServer srv) {
        if (srv != null && srv.overworld() != null) {
            serverTick = srv.overworld().getGameTime();
        }
        return serverTick;
    }
    private static boolean isRestoreCarReady(ServerPlayer p, TrainSimulationWorld sim) {
        UUID cid = loadAnchor(p).map(SavedAnchor::carriageId).orElse(null);
        Optional<Vec> origin = cid == null ? Optional.empty() : sim.currentSupportFrame(cid).map(SupportFrame::origin).or(() -> sim.consists().blockSpace(cid).map(s -> s.worldPose().position()));
        ServerLevel lvl = origin.isEmpty() ? null : NeoForgeHexieServerState.levelByDimension(sim.consists().consistOfCarriage(cid).map(ConsistTopology::dimensionId).orElse(dimOf(p)));
        if (lvl == null) return false; ChunkPos cp = chunkOf(origin.get()); keepTicket(p, lvl, cp); Set<UUID> set = TRACKED_CARS.get(p.getUUID());
        return lvl.getChunkSource().getChunkNow(cp.x, cp.z) != null && set != null && set.contains(cid);
    }
    private static void keepTicket(ServerPlayer p, ServerLevel lvl, ChunkPos cp) { RestoreTicket prev = TICKETS.put(p.getUUID(), new RestoreTicket(lvl, cp, p.getId())); if (prev != null && (prev.level != lvl || !prev.chunk.equals(cp))) prev.level.getChunkSource().removeRegionTicket(TicketType.POST_TELEPORT, prev.chunk, 3, prev.entityId); lvl.getChunkSource().addRegionTicket(TicketType.POST_TELEPORT, cp, 3, p.getId()); }
    private static void releaseTicket(UUID pid) { RestoreTicket t = TICKETS.remove(pid); if (t != null) t.level.getChunkSource().removeRegionTicket(TicketType.POST_TELEPORT, t.chunk, 3, t.entityId); }
    private static void clearRestore(ServerPlayer p) { if (p.server != null && p.server.overworld() != null) PlayerCarriageSavedData.getOrCreate(p.server.overworld()).remove(p.getUUID()); p.getPersistentData().remove(PlayerCarriageSavedData.PLAYER_BACKUP_NBT_KEY); releaseTicket(p.getUUID()); }
    private static void restoreTeleport(ServerPlayer p, ServerLevel lvl, Vec pos, float yaw, float pitch) { CarriagePlayerConnectionAccess c = p.connection instanceof CarriagePlayerConnectionAccess a ? a : null; if (c != null) c.hexie$setRestoreTeleporting(true); try { p.teleportTo(lvl, pos.x(), pos.y(), pos.z(), yaw, pitch); p.resetFallDistance(); } finally { if (c != null) c.hexie$setRestoreTeleporting(false); } }
    private static void saveAnchor(ServerPlayer p, SavedAnchor a) { if (p.server != null && p.server.overworld() != null) PlayerCarriageSavedData.getOrCreate(p.server.overworld()).putCore(a); p.getPersistentData().put(PlayerCarriageSavedData.PLAYER_BACKUP_NBT_KEY, PlayerCarriageSavedData.writeAnchor(a)); }
    private static Optional<SavedAnchor> loadAnchor(ServerPlayer p) { ServerLevel ow = p.server != null ? p.server.overworld() : null; Optional<SavedAnchor> o = ow != null ? PlayerCarriageSavedData.getOrCreate(ow).getCore(p.getUUID()) : Optional.empty(); return o.isPresent() ? o : (p.getPersistentData().contains(PlayerCarriageSavedData.PLAYER_BACKUP_NBT_KEY) ? PlayerCarriageSavedData.readAnchor(p.getUUID(), p.getPersistentData().getCompound(PlayerCarriageSavedData.PLAYER_BACKUP_NBT_KEY)) : Optional.empty()); }
    private static SeatedAttachment seatOf(ServerPlayer p) { return p.getVehicle() instanceof HexieSeatEntity s ? s.toSeatedAttachment(dimOf(p)).orElse(null) : null; }
    private static PlayerContext ctxOf(ServerPlayer p, boolean checkTp) { return p == null ? null : new PlayerContext(dimOf(p), p.isAlive(), p.isRemoved(), p.isPassenger(), p.wonGame, p.isSleeping(), p.isChangingDimension(), p.isSpectator(), p.getAbilities().flying, p.isFallFlying(), checkTp && p.connection instanceof CarriagePlayerConnectionAccess c && c.hexie$updateAwaitingTeleport()); }
    private static WorldPoseSnapshot poseOf(ServerPlayer p) { return p == null ? null : new WorldPoseSnapshot(new Vec(p.getX(), p.getY(), p.getZ()), p.getYRot(), p.getXRot()); }
    private static RestoreCarriageResolver resolver(TrainSimulationWorld sim) { return RestoreCarriageResolver.from(sim.consists(), sim::currentSupportFrame); }
    private static ServerPlayer sender(Optional<UUID> id) { MinecraftServer s = ServerLifecycleHooks.getCurrentServer(); return s == null || id.isEmpty() ? null : s.getPlayerList().getPlayer(id.get()); }
    private static String dimOf(ServerPlayer p) { return p.serverLevel().dimension().location().toString(); }
    private static ChunkPos chunkOf(Vec v) { return new ChunkPos(BlockPos.containing(v.x(), v.y(), v.z())); }
    private static Vec3 v3(Vec v) { return new Vec3(v.x(), v.y(), v.z()); }
    private static void sendState(UUID to, RelativeStateS2C m) {
        HexieCore.network().sendToPlayer(to, CarriagePlayerProtocol.PLAYER_RELATIVE_STATE_S2C, CarriagePlayerProtocol.encodeState(m));
        if (m.attached() && !m.restore() && !to.equals(m.playerId())) {
            SENT_ATTACHED_OBSERVERS.computeIfAbsent(m.playerId(), k -> ConcurrentHashMap.newKeySet()).add(to);
        }
    }
    private static void broadcast(MinecraftServer s, UUID exclude, RelativeStateS2C m) {
        if (s == null || m == null) return;
        UUID subjectId = m.playerId();
        ServerPlayer subject = s.getPlayerList().getPlayer(subjectId);
        ServerLevel subjectLevel = subject != null ? subject.serverLevel() : null;
        byte[] enc = null;

        if (m.attached()) {
            UUID cid = m.carriageId();
            Set<UUID> observers = null;
            for (ServerPlayer o : s.getPlayerList().getPlayers()) {
                UUID oid = o.getUUID();
                if (oid.equals(exclude)) continue;
                Set<UUID> tracked = TRACKED_CARS.get(oid);
                boolean tracksCar = tracked != null && tracked.contains(cid);
                boolean withinAoi = !tracksCar && subject != null && o.serverLevel() == subjectLevel
                        && o.position().distanceToSqr(subject.getX(), subject.getY(), subject.getZ()) <= RELATIVE_SYNC_AOI_RADIUS_SQ;
                if (tracksCar || withinAoi) {
                    if (enc == null) enc = CarriagePlayerProtocol.encodeState(m);
                    HexieCore.network().sendToPlayer(oid, CarriagePlayerProtocol.PLAYER_RELATIVE_STATE_S2C, enc);
                    if (observers == null) {
                        observers = SENT_ATTACHED_OBSERVERS.computeIfAbsent(subjectId, k -> ConcurrentHashMap.newKeySet());
                    }
                    observers.add(oid);
                }
            }
        } else {
            Set<UUID> prevObservers = SENT_ATTACHED_OBSERVERS.remove(subjectId);
            Set<UUID> notified = prevObservers != null ? new HashSet<>(prevObservers) : null;
            if (prevObservers != null) {
                for (UUID oid : prevObservers) {
                    if (oid.equals(exclude)) continue;
                    ServerPlayer o = s.getPlayerList().getPlayer(oid);
                    if (o != null) {
                        if (enc == null) enc = CarriagePlayerProtocol.encodeState(m);
                        HexieCore.network().sendToPlayer(oid, CarriagePlayerProtocol.PLAYER_RELATIVE_STATE_S2C, enc);
                    }
                }
            }
            if (subject != null) {
                for (ServerPlayer o : s.getPlayerList().getPlayers()) {
                    UUID oid = o.getUUID();
                    if (oid.equals(exclude) || (notified != null && notified.contains(oid))) continue;
                    if (o.serverLevel() == subjectLevel
                            && o.position().distanceToSqr(subject.getX(), subject.getY(), subject.getZ()) <= RELATIVE_SYNC_AOI_RADIUS_SQ) {
                        if (enc == null) enc = CarriagePlayerProtocol.encodeState(m);
                        HexieCore.network().sendToPlayer(oid, CarriagePlayerProtocol.PLAYER_RELATIVE_STATE_S2C, enc);
                    }
                }
            }
        }
    }
}
