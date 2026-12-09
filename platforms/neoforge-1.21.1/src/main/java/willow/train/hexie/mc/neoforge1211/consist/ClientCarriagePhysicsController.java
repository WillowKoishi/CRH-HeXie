package willow.train.hexie.mc.neoforge1211.consist;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.*;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Quaternionf;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.collision.*;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.spatial.model.*;
import willow.train.hexie.consist.player.ClientCarriageCarryEngine;
import willow.train.hexie.consist.player.ClientCarriageCarryEngine.*;
import willow.train.hexie.consist.sync.*;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.*;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.client.CarriagePlayerRenderPose;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;

/** Thin NeoForge 1.21.1 pure-client adapter delegating carriage carry, SAT physics, static shells, and relative sync to {@code :core}. */
public final class ClientCarriagePhysicsController {
    @FunctionalInterface
    public interface StaticShellProvider { List<AABB> collectWorldBoxes(ClientLevel level, AABB queryWorldAabb); }

    private record StaticShellStep(Vec targetPos, boolean collided, boolean landedOnFloor, boolean hitCeiling,
                                   boolean horizontalCollision, Vec contactWorldNormal) {}

    private record ActiveMoveContext(
            boolean anyCollided,
            boolean landed,
            boolean ceiling,
            boolean staticWorldBlockedX,
            boolean staticWorldBlockedZ,
            boolean carriageHitWall,
            boolean onClimbable,
            Vec preMoveVelocity,
            Vec projectedVelocity,
            UUID landedCarriageId,
            UUID climbCarriageId
    ) {}

    private static final ClientCarriageCarryEngine ENGINE = new ClientCarriageCarryEngine();
    private static final CarriageCollisionVolume.QueryScratch STATIC_SCRATCH = new CarriageCollisionVolume.QueryScratch();
    private static final CarriageCollisionVolume.QueryScratch REMOTE_PROBE_SCRATCH = new CarriageCollisionVolume.QueryScratch();
    private static final List<StaticShellProvider> STATIC_SHELL_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final Map<Integer, Vec> PRE_POS = new HashMap<>(64);
    private static final Map<Integer, Boolean> PRE_GROUND = new HashMap<>(64);
    private static final Set<Integer> RESOLVED_IN_MOVE = new HashSet<>(64);
    private static final Set<Integer> GROUNDED_ON_CARRIAGE = new HashSet<>(64);
    private static final Map<Integer, UUID> MOVE_LANDED_CARRIAGE = new HashMap<>(16);
    private static final Map<Integer, UUID> MOVE_CLIMB_CARRIAGE = new HashMap<>(16);
    private static final Map<Integer, ActiveMoveContext> ACTIVE_MOVE_CTX = new HashMap<>(16);
    private static volatile boolean installed;
    private static Runnable deferredVanillaMovePacket;
    private ClientCarriagePhysicsController() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        HexieSeatEntity.setClientCarriagePoseResolver(NeoForgeConsistClientBridge::interpolatedSpatialPose);
        HexieSeatEntity.setClientCarriageVolumeResolver(NeoForgeConsistClientBridge::collisionVolume);
        HexieSeatEntity.setClientCarriageSpaceResolver(id -> NeoForgeConsistClientBridge.clientBody(id).map(body -> {
            CarriageBlockSpace space = new CarriageBlockSpace(id, body.contentRevision(), body.cells());
            NeoForgeConsistClientBridge.interpolatedSpatialPose(id, 1.0f).ifPresent(space::updateWorldPose);
            return (BlockSpace) space;
        }));
        HexieCore.network().register(PacketDirection.S2C, CarriagePlayerProtocol.PLAYER_RELATIVE_STATE_S2C, (ctx, payload) -> {
            RelativeStateS2C msg = CarriagePlayerProtocol.decodeState(payload);
            Minecraft.getInstance().execute(() -> handleRelativeStateS2C(msg));
        });
        NeoForge.EVENT_BUS.addListener(ClientCarriagePhysicsController::onClientTickPre);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ClientCarriagePhysicsController::onClientTickPost);
        NeoForge.EVENT_BUS.addListener(ClientCarriagePhysicsController::onEntityLeaveLevel);
        NeoForge.EVENT_BUS.addListener(ClientCarriagePhysicsController::onLevelUnload);
    }

    public static void clear() {
        PRE_POS.clear(); PRE_GROUND.clear();
        CACHED_ACTIVE_VIEWS.clear();
        RESOLVED_IN_MOVE.clear(); GROUNDED_ON_CARRIAGE.clear();
        MOVE_LANDED_CARRIAGE.clear(); MOVE_CLIMB_CARRIAGE.clear();
        ACTIVE_MOVE_CTX.clear();
        deferredVanillaMovePacket = null; ENGINE.clear(); CarriageCamera.clear();
    }
    public static void registerStaticShellProvider(StaticShellProvider p) { if (p != null && !STATIC_SHELL_PROVIDERS.contains(p)) STATIC_SHELL_PROVIDERS.add(p); }
    public static ClientCarriageCarryEngine engine() { return ENGINE; }
    public static long movementEpoch() { return ENGINE.movementEpoch(); }
    public static void deferVanillaMovePacket(Runnable vanillaSend) { deferredVanillaMovePacket = vanillaSend; }
    public static boolean isRemotePlayerAttached(Player p) { return p != null && !p.isLocalPlayer() && ENGINE.isRemoteAttached(p.getUUID()); }
    public static Vec3 remoteLocalWalkDelta(Player p) { return p == null ? Vec3.ZERO : toVec3(ENGINE.remoteLocalWalkDelta(p.getUUID())); }
    public static void worldTeleport(Player p) { if (p != null && Minecraft.getInstance().player == p) { deferredVanillaMovePacket = null; ENGINE.onWorldTeleport(); } }
    public static void beginDismountToStanding(Player p, UUID cid, Vec localFeet) { if (p != null && Minecraft.getInstance().player == p && cid != null) ENGINE.beginDismountToStanding(p.getUUID(), cid, localFeet); }
    public static Vec3 renderOffset(Player p, float pt) { return renderOffset(p, pt, new Vec3(p.xo, p.yo, p.zo).lerp(p.position(), pt)); }

    public static boolean isLocalPlayerAttached() {
        return ENGINE.isLocalAttachedOrPending() || (Minecraft.getInstance().player instanceof LocalPlayer p && p.getVehicle() instanceof HexieSeatEntity s && s.attachedCarriageId().isPresent());
    }

    public static boolean isEntityGroundedOnCarriage(Entity e) {
        if (e == null) return false;
        if (GROUNDED_ON_CARRIAGE.contains(e.getId())) return true;
        if (RESOLVED_IN_MOVE.contains(e.getId())) return false;
        if (e instanceof LocalPlayer && ENGINE.isLocalGroundedOnCarriage()) return true;
        if (!ENGINE.hasActiveCarriages()
                || !ENGINE.isNearAnyActiveCarriage(e.getX(), e.getY(), e.getZ(), e.getBbWidth() + 2.0)) {
            return false;
        }
        return ENGINE.hasFloorAt(toVec(e.position()), e.getBbWidth());
    }

    public static boolean isEntityOnCarriageClimbable(Entity e) {
        if (e == null || !ENGINE.hasActiveCarriages()) return false;
        if (e instanceof LocalPlayer && e == Minecraft.getInstance().player) {
            if (ENGINE.isLocalOnClimbable()) return true;
        }
        if (!ENGINE.isNearAnyActiveCarriage(e.getX(), e.getY(), e.getZ(), e.getBbWidth() + e.getBbHeight() + 2.0)) {
            return false;
        }
        return ENGINE.isClimbableAt(toHexieAabb(e.getBoundingBox()));
    }

    public static boolean isLocalPlayerGroundedOnCarriage() {
        Minecraft mc = Minecraft.getInstance();
        return ENGINE.isLocalGroundedOnCarriage()
                || (mc.player != null && GROUNDED_ON_CARRIAGE.contains(mc.player.getId()));
    }

    public static float localWalkSpeedForAnimation(LivingEntity e) {
        double horiz;
        if (e != null && ENGINE.isLocalCarried()
                && ENGINE.localFrame().isPresent()
                && ENGINE.previousLocalPosition().isPresent()) {
            Vec liveLocal = ENGINE.localFrame().get().local(toVec(e.position()));
            Vec prevLocal = ENGINE.previousLocalPosition().get();
            if (Double.isFinite(liveLocal.x()) && Double.isFinite(liveLocal.z())) {
                horiz = Math.hypot(liveLocal.x() - prevLocal.x(), liveLocal.z() - prevLocal.z());
            } else {
                Vec d = ENGINE.localWalkDelta();
                horiz = Math.hypot(d.x(), d.z());
            }
        } else {
            Vec d = ENGINE.localWalkDelta();
            horiz = Math.hypot(d.x(), d.z());
        }
        return (float) Math.min(horiz * 4.0, 1.0);
    }

    public static boolean isCarriageSneakControlled(Entity e, MoverType type) {
        return e instanceof LocalPlayer local
                && local == Minecraft.getInstance().player
                && type == MoverType.SELF
                && local.isShiftKeyDown()
                && ENGINE.isLocalCarried()
                && (local.onGround() || isEntityGroundedOnCarriage(local))
                && !local.getAbilities().flying;
    }

    public static Vec3 clampSneakInEntityMove(Entity e, MoverType type, Vec3 desired) {
        if (isCarriageSneakControlled(e, type)) {
            LocalPlayer local = (LocalPlayer) e;
            return toVec3(ENGINE.clampCrouchEdgeForLocalPlayer(
                    toVec(local.position()), toVec(desired), local.getBbWidth(), local.maxUpStep()));
        }
        return desired;
    }

    public static Vec3 resolveInEntityMove(Entity e, Vec3 rawMove, Vec3 worldAllowed) {
        if (e == null || !(e.level() instanceof ClientLevel level) || !isCandidate(e)) {
            return worldAllowed;
        }
        // Static head shell collision is strictly for Players (matching H:\hexie MixinHeadPlayerCollision:20),
        // eliminating 729-block chunk scans on every mob/item/projectile/XP orb every tick!
        boolean hasStatic = (e instanceof Player) && !STATIC_SHELL_PROVIDERS.isEmpty() && !e.isSpectator();
        boolean hasActive = ENGINE.hasActiveCarriages()
                && ENGINE.isNearAnyActiveCarriage(
                        e.getX(), e.getY(), e.getZ(),
                        Math.max(e.getBbWidth(), e.getBbHeight()) + worldAllowed.length() + 4.0);
        if (!hasActive && !hasStatic) {
            return worldAllowed;
        }
        Vec start = toVec(e.position());
        Vec target = start.add(toVec(worldAllowed));
        Vec preMoveVel = toVec(e.getDeltaMovement());
        boolean staticWorldBlockedX = !Mth.equal(rawMove.x, worldAllowed.x);
        boolean staticWorldBlockedZ = !Mth.equal(rawMove.z, worldAllowed.z);
        boolean staticCollided = false;
        boolean landedStatic = false;
        boolean ceilingStatic = false;
        boolean horizStatic = false;
        Vec staticHorizNormal = Vec.ZERO;
        if (hasStatic && !e.isSpectator()) {
            StaticShellStep sh = resolveStaticHeadShellDelta(level, e, start, target);
            if (sh.collided()) {
                staticCollided = true;
                target = sh.targetPos();
                landedStatic = sh.landedOnFloor();
                ceilingStatic = sh.hitCeiling();
                horizStatic = sh.horizontalCollision();
                staticHorizNormal = sh.contactWorldNormal();
            }
        }
        boolean isLocal = e instanceof LocalPlayer && e == Minecraft.getInstance().player;
        LocalPlayer local = isLocal ? (LocalPlayer) e : null;
        boolean preGround = PRE_GROUND.getOrDefault(e.getId(), e.onGround());
        EntityStepResult res;
        if (hasActive) {
            res = ENGINE.resolveEntityStep(new EntityStepInput(
                    isLocal,
                    e instanceof LivingEntity,
                    start,
                    target,
                    preMoveVel,
                    e.getBbWidth(),
                    e.getBbHeight(),
                    preGround,
                    e.horizontalCollision,
                    e.maxUpStep(),
                    isLocal && local.input != null && local.input.jumping,
                    isLocal && local.isShiftKeyDown(),
                    isLocal && local.input != null && local.input.forwardImpulse > 0.1f));
        } else {
            res = new EntityStepResult(
                    false, target, preMoveVel,
                    false, false, false, false, false, null, null);
        }
        RESOLVED_IN_MOVE.add(e.getId());
        boolean anyCollided = staticCollided || res.collided();
        Vec finalPos = anyCollided ? res.finalWorldPos() : target;
        boolean landed = res.landedOnFloor() || landedStatic;
        boolean ceiling = res.hitCeiling() || ceilingStatic;
        boolean carriageHitWall = res.horizontalCollision() || horizStatic;
        boolean grounded = landed
                || (isLocal && ENGINE.isLocalCarried()
                        && rawMove.y <= 0.0 && rawMove.y > -0.10
                        && !anyCollided
                        && ENGINE.hasFloorAt(finalPos, e.getBbWidth()));
        if (grounded) {
            GROUNDED_ON_CARRIAGE.add(e.getId());
        } else {
            GROUNDED_ON_CARRIAGE.remove(e.getId());
        }
        if (res.landedCarriageId() != null) {
            MOVE_LANDED_CARRIAGE.put(e.getId(), res.landedCarriageId());
        } else {
            MOVE_LANDED_CARRIAGE.remove(e.getId());
        }
        if (res.climbCarriageId() != null) {
            MOVE_CLIMB_CARRIAGE.put(e.getId(), res.climbCarriageId());
        } else {
            MOVE_CLIMB_CARRIAGE.remove(e.getId());
        }
        Vec projectedVel = res.newVelocity();
        if (staticCollided) {
            double pvx = projectedVel.x();
            double pvy = projectedVel.y();
            double pvz = projectedVel.z();
            if ((landedStatic && pvy < 0.0) || (ceilingStatic && pvy > 0.0)) pvy = 0.0;
            if (horizStatic && staticHorizNormal.lengthSquared() > 1.0e-6) {
                double into = pvx * staticHorizNormal.x() + pvy * staticHorizNormal.y() + pvz * staticHorizNormal.z();
                if (into < 0.0) {
                    pvx -= staticHorizNormal.x() * into;
                    pvy -= staticHorizNormal.y() * into;
                    pvz -= staticHorizNormal.z() * into;
                }
            }
            projectedVel = new Vec(pvx, pvy, pvz);
        }
        if (anyCollided || res.onClimbable() || (isLocal && (ENGINE.isLocalCarried() || grounded))) {
            ACTIVE_MOVE_CTX.put(e.getId(), new ActiveMoveContext(
                    anyCollided,
                    landed,
                    ceiling,
                    staticWorldBlockedX,
                    staticWorldBlockedZ,
                    carriageHitWall,
                    res.onClimbable(),
                    preMoveVel,
                    projectedVel,
                    res.landedCarriageId(),
                    res.climbCarriageId()));
        } else {
            ACTIVE_MOVE_CTX.remove(e.getId());
        }
        if (res.resetFallDistance() || landedStatic) {
            e.resetFallDistance();
        }
        // CRITICAL: Never return (start + worldAllowed) - start when uncollided or unchanged on an axis!
        // Vanilla Entity.move checks exact IEEE-754 `pos.y != vec3.y`; a 1-ULP float round-trip
        // sets verticalCollisionBelow=true and zeroes gravity deltaMovement.y every tick!
        if (!anyCollided) {
            return worldAllowed;
        }
        double rx = finalPos.x() - start.x();
        double ry = finalPos.y() - start.y();
        double rz = finalPos.z() - start.z();
        double outX = Math.abs(rx - worldAllowed.x) > 1.0e-9 ? rx : worldAllowed.x;
        double outY = Math.abs(ry - worldAllowed.y) > 1.0e-9 ? ry : worldAllowed.y;
        double outZ = Math.abs(rz - worldAllowed.z) > 1.0e-9 ? rz : worldAllowed.z;
        return new Vec3(outX, outY, outZ);
    }

    /**
     * Post-move fixup at {@code Entity.move} TAIL (after {@code setPos} and vanilla's axis-aligned
     * {@code horizontalCollision} velocity-zeroing block):
     * <ul>
     *   <li>Clears false {@code horizontalCollision} caused by tilted/canted/swaying carriage floors
     *       and restores horizontal walking momentum so sprinting and walking run at 100% vanilla speed;</li>
     *   <li>Preserves tangential wall-slide velocity when brushing rotated/curved carriage walls;</li>
     *   <li>Refreshes local carriage support ONCE after {@code setPos} (preventing {@code setPosRaw}
     *       double-integration of {@code carriedLocalPos}).</li>
     * </ul>
     */
    public static void finishInEntityMove(Entity e) {
        if (e == null || e.level() == null || !e.level().isClientSide) return;
        ActiveMoveContext ctx = ACTIVE_MOVE_CTX.remove(e.getId());
        if (ctx == null) return;
        if (ctx.anyCollided()) {
            boolean trueHoriz = ctx.staticWorldBlockedX() || ctx.staticWorldBlockedZ() || ctx.carriageHitWall();
            Vec3 currVel = e.getDeltaMovement();
            double vy = currVel.y;
            if ((ctx.landed() && vy < 0.0) || (ctx.ceiling() && vy > 0.0)) {
                vy = 0.0;
            }
            if (!trueHoriz) {
                if (e.horizontalCollision) {
                    e.horizontalCollision = false;
                    e.minorHorizontalCollision = false;
                    e.setDeltaMovement(ctx.preMoveVelocity().x(), vy, ctx.preMoveVelocity().z());
                } else if (vy != currVel.y) {
                    e.setDeltaMovement(currVel.x, vy, currVel.z);
                }
            } else if (ctx.carriageHitWall()) {
                double vx = ctx.staticWorldBlockedX() ? 0.0 : ctx.projectedVelocity().x();
                double vz = ctx.staticWorldBlockedZ() ? 0.0 : ctx.projectedVelocity().z();
                e.setDeltaMovement(vx, vy, vz);
            } else if (vy != currVel.y) {
                e.setDeltaMovement(currVel.x, vy, currVel.z);
            }
        }
        if (e instanceof LocalPlayer local && local == Minecraft.getInstance().player) {
            if (ctx.onClimbable()) {
                local.setDeltaMovement(toVec3(ctx.projectedVelocity()));
            }
            ENGINE.updateLocalSupportAfterCollision(
                    snapshotLocal(local),
                    ctx.landedCarriageId(),
                    ctx.climbCarriageId(),
                    touchesStaticWorld(local));
        }
    }
    public static UUID mountedOrStandingCarriageId(Player p) {
        return p == null ? null : (p.getVehicle() instanceof HexieSeatEntity s ? s.attachedCarriageId().orElse(null) : ENGINE.standingCarriageId(p.getUUID(), p.isLocalPlayer()).orElse(null));
    }

    public static Vec3 renderOffset(Player p, float pt, Vec3 vanilla) {
        if (p == null) return Vec3.ZERO;
        if (p.getVehicle() instanceof HexieSeatEntity s && s.attachedCarriageId().isPresent()) {
            return s.interpolatedRiderFeetPos(p, pt).map(f -> f.subtract(vanilla)).orElse(Vec3.ZERO);
        }
        if (p.isLocalPlayer() || ENGINE.isRemoteAttached(p.getUUID())) {
            return toVec3(ENGINE.interpolatedRenderOffset(
                    p.getUUID(), p.isLocalPlayer(), pt, toVec(vanilla),
                    id -> NeoForgeConsistClientBridge.interpolatedSupportFrame(id, pt)));
        }
        // Pure local fallback for remote players standing on a carriage before/without RelativeStateS2C:
        // apply only the client-local hunting delta (baseFrame -> renderedFrame) so there is zero double-displacement.
        Vec feetWorld = toVec(vanilla);
        UUID localCid = findLocalCarriageForRemotePlayer(p, feetWorld, pt);
        if (localCid == null) return Vec3.ZERO;
        var baseOpt = NeoForgeConsistClientBridge.interpolatedBaseSupportFrame(localCid, pt);
        var renderedOpt = NeoForgeConsistClientBridge.interpolatedSupportFrame(localCid, pt);
        if (baseOpt.isEmpty() || renderedOpt.isEmpty()) return Vec3.ZERO;
        Vec swayedWorld = renderedOpt.get().world(baseOpt.get().local(feetWorld));
        return toVec3(swayedWorld).subtract(vanilla);
    }

    public static void renderPlayer(Player player, float partial, PoseStack stack, Runnable render) {
        if (player == null) {
            render.run();
            return;
        }
        // LevelRenderer interpolates the model from xOld; Camera interpolates from xo.
        Vec3 vanilla = new Vec3(player.xOld, player.yOld, player.zOld).lerp(player.position(), partial);
        Vec3 offset = renderOffset(player, partial, vanilla);
        CarriagePlayerRenderPose.withPosition(stack, offset, render);
    }

    public static void rotatePlayerModel(Player player, float partial, PoseStack stack, Vec3 rendererOffset, float scale) {
        if (player == null) return;
        UUID carriageId = mountedOrStandingCarriageId(player);
        if (carriageId == null && !player.isLocalPlayer()) {
            Vec3 vanilla = new Vec3(player.xOld, player.yOld, player.zOld).lerp(player.position(), partial);
            carriageId = findLocalCarriageForRemotePlayer(player, toVec(vanilla), partial);
        }
        if (carriageId == null) return;
        NeoForgeConsistClientBridge.interpolatedRenderPose(carriageId, partial).ifPresent(rp -> {
            var q = rp.rotation().normalize();
            CarriagePlayerRenderPose.rotateModel(
                    stack,
                    new Quaternionf((float) q.x(), (float) q.y(), (float) q.z(), (float) q.w()),
                    rendererOffset,
                    scale);
        });
    }

    private static UUID findLocalCarriageForRemotePlayer(Player p, Vec feetWorld, float partial) {
        if (p == null || p.isLocalPlayer() || !p.isAlive() || p.isRemoved()
                || p.isSpectator() || p.isPassenger() || p.getAbilities().flying || p.isFallFlying()) {
            return null;
        }
        var active = ENGINE.activeCarriages();
        if (active.isEmpty()) return null;
        double safeWidth = ClientCarriageCarryEngine.effectivePlayerCarriageWidth(p.getBbWidth());
        UUID bestId = null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        for (ActiveCarriageView car : active) {
            if (!car.hasCollision()) continue;
            AABB worldBox = car.queryWorldAabb();
            if (feetWorld.x() < worldBox.minX() - 0.5 || feetWorld.x() > worldBox.maxX() + 0.5
                    || feetWorld.y() < worldBox.minY() - 0.5 || feetWorld.y() > worldBox.maxY() + 0.5
                    || feetWorld.z() < worldBox.minZ() - 0.5 || feetWorld.z() > worldBox.maxZ() + 0.5) {
                continue;
            }
            UUID cid = car.carriageId();
            SupportFrame baseFrame = NeoForgeConsistClientBridge.interpolatedBaseSupportFrame(cid, partial)
                    .orElse(car.currFrame());
            SupportFrame renderedFrame = NeoForgeConsistClientBridge.interpolatedSupportFrame(cid, partial)
                    .orElse(car.currFrame());
            boolean onFloor = car.volume().hasFloor(feetWorld, safeWidth, baseFrame, REMOTE_PROBE_SCRATCH)
                    || car.volume().hasFloor(feetWorld, safeWidth, renderedFrame, REMOTE_PROBE_SCRATCH);
            Vec localFeet = baseFrame.local(feetWorld);
            AABB env = car.volume().localEnvelope();
            boolean insideEnvelope = env != null
                    && localFeet.x() >= env.minX() && localFeet.x() <= env.maxX()
                    && localFeet.z() >= env.minZ() && localFeet.z() <= env.maxZ()
                    && localFeet.y() >= env.minY() - 0.15 && localFeet.y() <= env.maxY() + 0.25;
            if (onFloor || insideEnvelope) {
                double dSq = localFeet.x() * localFeet.x() + localFeet.z() * localFeet.z();
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    bestId = cid;
                }
            }
        }
        return bestId;
    }

    private static void onLevelUnload(LevelEvent.Unload e) { if (e.getLevel().isClientSide()) clear(); }
    private static void onEntityLeaveLevel(EntityLeaveLevelEvent e) {
        if (!e.getLevel().isClientSide()) return;
        if (e.getEntity() instanceof Player p) { if (p.isLocalPlayer()) deferredVanillaMovePacket = null; ENGINE.onPlayerRemoved(p.getUUID(), p.isLocalPlayer()); }
        else if (e.getEntity() instanceof CarriageRuntimeEntity car) car.carriageId().ifPresent(ENGINE::onCarriageRemoved);
    }

    private static void onClientTickPre(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.isPaused()) return;
        deferredVanillaMovePacket = null; PRE_POS.clear(); PRE_GROUND.clear();
        RESOLVED_IN_MOVE.clear(); GROUNDED_ON_CARRIAGE.clear();
        MOVE_LANDED_CARRIAGE.clear(); MOVE_CLIMB_CARRIAGE.clear();
        ACTIVE_MOVE_CTX.clear();
        NeoForgeConsistClientBridge.advanceClientTickPoses();
        LocalPlayer p = mc.player;
        TickPreResult preResult = ENGINE.tickPre(snapshotLocal(p), collectActiveCarriages(), touchesStaticWorld(p), d -> checkStaticWorldFree(p, d));
        applyTickPre(p, preResult);
        if (preResult.setOnGround() && preResult.onGroundValue()) {
            GROUNDED_ON_CARRIAGE.add(p.getId());
        }
        double px = p.getX(), py = p.getY(), pz = p.getZ();
        List<net.minecraft.world.phys.AABB> clusters = computeNearbyCarriageClusters(ENGINE.activeCarriages(), px, py, pz);
        for (int ci = 0, cn = clusters.size(); ci < cn; ci++) {
            for (Entity e : mc.level.getEntities((Entity) null, clusters.get(ci), ClientCarriagePhysicsController::isCandidate)) {
                if (intersectsAnyActiveCarriageQuery(ENGINE.activeCarriages(), e)) {
                    PRE_POS.putIfAbsent(e.getId(), toVec(e.position()));
                    PRE_GROUND.putIfAbsent(e.getId(), e.onGround());
                }
            }
        }
        if (isCandidate(p)) { PRE_POS.put(p.getId(), toVec(p.position())); PRE_GROUND.put(p.getId(), p.onGround()); }
    }

    private static void applyTickPre(LocalPlayer p, TickPreResult r) {
        if (r.prevWorldAnchor() != null) setAnchor(p, r.prevWorldAnchor(), r.teleported());
        if (r.newWorldPos() != null) {
            ENGINE.setPlacingFromLocal(true);
            try { p.setPos(r.newWorldPos().x(), r.newWorldPos().y(), r.newWorldPos().z()); } finally { ENGINE.setPlacingFromLocal(false); }
        }
        if (r.newVelocity() != null) p.setDeltaMovement(toVec3(r.newVelocity()));
        if (r.hasRotationOverride()) {
            p.setYRot(r.worldYawDeg()); p.yRotO = p.yHeadRot = p.yHeadRotO = r.worldYawDeg(); p.setXRot(r.pitchDeg()); p.xRotO = r.pitchDeg();
        } else if (r.deltaYawDeg() != 0.0f) {
            float dy = r.deltaYawDeg(); p.yBodyRot += dy; p.yBodyRotO += dy;
            if (!r.applyBodyYawOnly()) { p.setYRot(p.getYRot() + dy); p.yRotO += dy; p.yHeadRot += dy; p.yHeadRotO += dy; }
        }
        if (r.setOnGround()) p.setOnGround(r.onGroundValue());
        if (r.resetFallDistance()) p.resetFallDistance();
    }

    private static void onClientTickPost(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.isPaused()) return;
        if (!RESOLVED_IN_MOVE.contains(mc.player.getId())) {
            resolveStaticHeadShells(mc.level, mc.player);
        }
        resolveCarriageEntities(mc.level, mc.player);
        flushLocalSync(mc.player); tickRemotePlayers(mc.level);
    }

    private static final java.util.Map<Long, CarriageCollisionVolume> STATIC_SHELL_VOL_CACHE =
            new java.util.LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<Long, CarriageCollisionVolume> eldest) {
                    return size() > 128;
                }
            };

    private static StaticShellStep resolveStaticHeadShellDelta(ClientLevel level, Entity e, Vec start, Vec target) {
        if (STATIC_SHELL_PROVIDERS.isEmpty() || e.isSpectator()) {
            return new StaticShellStep(target, false, false, false, false, Vec.ZERO);
        }
        double effW = e instanceof Player
                ? ClientCarriageCarryEngine.effectivePlayerCarriageWidth(e.getBbWidth())
                : e.getBbWidth();
        double effH = e instanceof Player
                ? ClientCarriageCarryEngine.effectivePlayerCarriageHeight(e.getBbHeight())
                : e.getBbHeight();
        double hw = effW * 0.5, h = effH, pad = CarriageEntityCollision.BROAD_PHASE_MARGIN + e.maxUpStep();
        AABB query = new AABB(Math.min(start.x(), target.x()) - hw - pad, Math.min(start.y(), target.y()) - pad, Math.min(start.z(), target.z()) - hw - pad,
                Math.max(start.x(), target.x()) + hw + pad, Math.max(start.y(), target.y()) + h + pad, Math.max(start.z(), target.z()) + hw + pad);
        List<AABB> collectedBoxes = null;
        long sig = 17L;
        for (StaticShellProvider provider : STATIC_SHELL_PROVIDERS) {
            List<AABB> boxes = provider.collectWorldBoxes(level, query);
            if (boxes != null && !boxes.isEmpty()) {
                if (collectedBoxes == null) collectedBoxes = new ArrayList<>(boxes.size());
                for (AABB b : boxes) {
                    if (b == null) continue;
                    collectedBoxes.add(b);
                    sig = sig * 31L + Double.doubleToLongBits(b.min().x());
                    sig = sig * 31L + Double.doubleToLongBits(b.min().y());
                    sig = sig * 31L + Double.doubleToLongBits(b.min().z());
                    sig = sig * 31L + Double.doubleToLongBits(b.max().x());
                    sig = sig * 31L + Double.doubleToLongBits(b.max().y());
                    sig = sig * 31L + Double.doubleToLongBits(b.max().z());
                }
            }
        }
        if (collectedBoxes == null || collectedBoxes.isEmpty()) {
            return new StaticShellStep(target, false, false, false, false, Vec.ZERO);
        }
        CarriageCollisionVolume vol = STATIC_SHELL_VOL_CACHE.get(sig);
        if (vol == null) {
            List<ConvexShape> shapes = new ArrayList<>(collectedBoxes.size());
            for (int i = 0, n = collectedBoxes.size(); i < n; i++) {
                shapes.add(ConvexShape.OrientedBox.fromAabb(collectedBoxes.get(i)));
            }
            vol = CarriageCollisionVolume.build(0L, shapes, Set.of());
            STATIC_SHELL_VOL_CACHE.put(sig, vol);
        }
        var res = CarriageEntityCollision.resolveAgainstVolume(LocalPlayerInput.boundsFromFeet(start, effW, h),
                target.subtract(start), SupportFrame.IDENTITY, SupportFrame.IDENTITY, vol,
                false, PRE_GROUND.getOrDefault(e.getId(), e.onGround()), e.maxUpStep(), STATIC_SCRATCH);
        if (!res.collided()) {
            return new StaticShellStep(target, false, false, false, false, Vec.ZERO);
        }
        return new StaticShellStep(start.add(res.resolvedWorldMovement()), true, res.landedOnFloor(), res.hitCeiling(),
                res.horizontalCollision(), res.contactWorldNormal());
    }

    private static void resolveStaticHeadShells(ClientLevel level, LocalPlayer p) {
        if (STATIC_SHELL_PROVIDERS.isEmpty() || !isCandidate(p) || p.isSpectator()) return;
        Vec curr = toVec(p.position()), start = PRE_POS.getOrDefault(p.getId(), curr);
        StaticShellStep res = resolveStaticHeadShellDelta(level, p, start, curr);
        if (!res.collided()) return;
        Vec fin = res.targetPos(); p.setPos(fin.x(), fin.y(), fin.z());
        Vec3 v = p.getDeltaMovement();
        double vx = v.x, vy = (res.landedOnFloor() && v.y < 0) || (res.hitCeiling() && v.y > 0) ? 0.0 : v.y, vz = v.z;
        if (res.horizontalCollision()) {
            Vec n = res.contactWorldNormal(); double into = vx * n.x() + vy * n.y() + vz * n.z();
            if (into < 0.0) { vx -= n.x() * into; vy -= n.y() * into; vz -= n.z() * into; }
            p.horizontalCollision = true;
        }
        p.setDeltaMovement(vx, vy, vz);
        if (res.landedOnFloor()) { p.setOnGround(true); p.resetFallDistance(); GROUNDED_ON_CARRIAGE.add(p.getId()); }
    }

    private static void resolveCarriageEntities(ClientLevel level, LocalPlayer local) {
        if (!ENGINE.hasActiveCarriages()) {
            if (ENGINE.isLocalCarried()) ENGINE.updateLocalSupportAfterCollision(snapshotLocal(local), null, null, touchesStaticWorld(local));
            return;
        }
        Map<Integer, Entity> entities = new HashMap<>(PRE_POS.size() + 8);
        double lx = local.getX(), ly = local.getY(), lz = local.getZ();
        List<net.minecraft.world.phys.AABB> clusters = computeNearbyCarriageClusters(ENGINE.activeCarriages(), lx, ly, lz);
        for (int ci = 0, cn = clusters.size(); ci < cn; ci++) {
            for (Entity e : level.getEntities((Entity) null, clusters.get(ci), ClientCarriagePhysicsController::isCandidate)) {
                if (intersectsAnyActiveCarriageQuery(ENGINE.activeCarriages(), e)) {
                    entities.put(e.getId(), e);
                }
            }
        }
        if (isCandidate(local)) entities.put(local.getId(), local);
        for (Entity e : entities.values()) {
            boolean isLocal = e == local;
            if (RESOLVED_IN_MOVE.contains(e.getId())) {
                if (isLocal) {
                    ENGINE.updateLocalSupportAfterCollision(snapshotLocal(local),
                            MOVE_LANDED_CARRIAGE.get(local.getId()), MOVE_CLIMB_CARRIAGE.get(local.getId()), touchesStaticWorld(local));
                }
                continue;
            }
            boolean preGround = PRE_GROUND.getOrDefault(e.getId(), e.onGround());
            Vec curr = toVec(e.position()), start = PRE_POS.getOrDefault(e.getId(), curr);
            if (isLocal && local.isShiftKeyDown() && ENGINE.isLocalCarried() && preGround && !local.getAbilities().flying) {
                Vec desired = curr.subtract(start), clamped = ENGINE.clampCrouchEdgeForLocalPlayer(start, desired, local.getBbWidth(), local.maxUpStep());
                if (clamped != desired) { curr = start.add(clamped); local.setPos(curr.x(), curr.y(), curr.z()); }
            }
            var res = ENGINE.resolveEntityStep(new EntityStepInput(isLocal, e instanceof LivingEntity, start, curr,
                    toVec(e.getDeltaMovement()), e.getBbWidth(), e.getBbHeight(), preGround, e.horizontalCollision, e.maxUpStep(),
                    isLocal && local.input != null && local.input.jumping, isLocal && local.isShiftKeyDown(),
                    isLocal && local.input != null && local.input.forwardImpulse > 0.1f));
            if (res.collided()) {
                e.setPos(res.finalWorldPos().x(), res.finalWorldPos().y(), res.finalWorldPos().z());
                if (res.landedOnFloor()) { e.setOnGround(true); GROUNDED_ON_CARRIAGE.add(e.getId()); }
                if (res.horizontalCollision()) e.horizontalCollision = true;
            }
            if (res.collided() || (res.onClimbable() && isLocal)) e.setDeltaMovement(toVec3(res.newVelocity()));
            if (res.resetFallDistance()) e.resetFallDistance();
            if (isLocal) ENGINE.updateLocalSupportAfterCollision(snapshotLocal(local), res.landedCarriageId(), res.climbCarriageId(), touchesStaticWorld(local));
        }
    }

    private static void flushLocalSync(LocalPlayer p) {
        Runnable vanilla = deferredVanillaMovePacket; deferredVanillaMovePacket = null;
        var flush = ENGINE.tickPostSync(snapshotLocal(p), vanilla != null);
        if (flush.renderPrevWorldAnchor() != null) setAnchor(p, flush.renderPrevWorldAnchor(), true);
        if (flush.acknowledgedRestoreToken() != 0L) HexieCore.network().sendToServer(CarriagePlayerProtocol.PLAYER_RESTORE_ACK_C2S, CarriagePlayerProtocol.encodeRestoreAck(new RestoreAckC2S(flush.acknowledgedRestoreToken())));
        if (flush.packetToSend().isPresent()) HexieCore.network().sendToServer(CarriagePlayerProtocol.PLAYER_RELATIVE_MOVE_C2S, CarriagePlayerProtocol.encodeMove(flush.packetToSend().get()));
        else if (flush.sendDeferredVanillaPacket() && vanilla != null) vanilla.run();
    }
    private static void handleRelativeStateS2C(RelativeStateS2C msg) {
        Minecraft mc = Minecraft.getInstance();
        ENGINE.onRelativeStateS2C(mc.player != null ? mc.player.getUUID() : null, msg, NeoForgeConsistClientBridge::currentSupportFrame).remoteDetach().ifPresent(d -> {
            if (mc.level != null && mc.level.getPlayerByUUID(d.playerId()) instanceof RemotePlayer rp && !rp.isPassenger())
                rp.lerpTo(d.worldPos().x(), d.worldPos().y(), d.worldPos().z(), d.worldYawDeg(), d.pitchDeg(), d.lerpSteps());
        });
    }
    private static void tickRemotePlayers(ClientLevel level) {
        for (var p : ENGINE.tickRemotePlayers(id -> level.getPlayerByUUID(id) instanceof RemotePlayer rp ? new RemoteEntityState(true, rp.isRemoved(), rp.isPassenger()) : RemoteEntityState.MISSING,
                NeoForgeConsistClientBridge::currentSupportFrame, NeoForgeConsistClientBridge::previousSupportFrame)) {
            if (!(level.getPlayerByUUID(p.playerId()) instanceof RemotePlayer rp)) continue;
            setAnchor(rp, p.prevWorldPos(), true); rp.setPos(p.currWorldPos().x(), p.currWorldPos().y(), p.currWorldPos().z());
            rp.yRotO = rp.yHeadRotO = p.prevWorldYawDeg(); rp.setYRot(p.currWorldYawDeg()); rp.yHeadRot = p.currWorldYawDeg(); rp.setXRot(p.pitchDeg());
        }
    }
    /**
     * Groups nearby carriage query AABBs into tight per-consist clusters (merging only AABBs within
     * 6 m of each other) so {@code level.getEntities} NEVER scans hundreds of unrelated entities
     * sitting in the empty space between distant trains!
     */
    private static List<net.minecraft.world.phys.AABB> computeNearbyCarriageClusters(
            java.util.Collection<ActiveCarriageView> carriages, double px, double py, double pz) {
        if (carriages.isEmpty()) return List.of();
        List<net.minecraft.world.phys.AABB> clusters = null;
        final double mergeGap = 6.0;
        for (ActiveCarriageView car : carriages) {
            double dx = car.worldCenter().x() - px;
            double dy = car.worldCenter().y() - py;
            double dz = car.worldCenter().z() - pz;
            double maxRange = car.radius() + 48.0;
            if (dx * dx + dy * dy + dz * dz > maxRange * maxRange) continue;
            AABB qa = car.queryWorldAabb();
            double x0 = qa.minX(), y0 = qa.minY(), z0 = qa.minZ();
            double x1 = qa.maxX(), y1 = qa.maxY(), z1 = qa.maxZ();
            if (clusters == null) {
                clusters = new ArrayList<>(4);
                clusters.add(new net.minecraft.world.phys.AABB(x0, y0, z0, x1, y1, z1));
                continue;
            }
            boolean merged = false;
            for (int i = 0, n = clusters.size(); i < n; i++) {
                net.minecraft.world.phys.AABB c = clusters.get(i);
                if (x1 + mergeGap >= c.minX && x0 - mergeGap <= c.maxX
                        && y1 + mergeGap >= c.minY && y0 - mergeGap <= c.maxY
                        && z1 + mergeGap >= c.minZ && z0 - mergeGap <= c.maxZ) {
                    clusters.set(i, new net.minecraft.world.phys.AABB(
                            Math.min(c.minX, x0), Math.min(c.minY, y0), Math.min(c.minZ, z0),
                            Math.max(c.maxX, x1), Math.max(c.maxY, y1), Math.max(c.maxZ, z1)));
                    merged = true;
                    break;
                }
            }
            if (!merged) {
                clusters.add(new net.minecraft.world.phys.AABB(x0, y0, z0, x1, y1, z1));
            }
        }
        return clusters == null ? List.of() : clusters;
    }

    private static boolean intersectsAnyActiveCarriageQuery(java.util.Collection<ActiveCarriageView> carriages, Entity e) {
        net.minecraft.world.phys.AABB eb = e.getBoundingBox();
        for (ActiveCarriageView car : carriages) {
            AABB qa = car.queryWorldAabb();
            if (eb.maxX > qa.minX() && eb.minX < qa.maxX()
                    && eb.maxY > qa.minY() && eb.minY < qa.maxY()
                    && eb.maxZ > qa.minZ() && eb.minZ < qa.maxZ()) {
                return true;
            }
        }
        return false;
    }

    private static final Map<UUID, ActiveCarriageView> CACHED_ACTIVE_VIEWS = new HashMap<>();

    private static List<ActiveCarriageView> collectActiveCarriages() {
        var poses = NeoForgeConsistClientBridge.allCurrentPoses();
        if (poses.isEmpty()) {
            if (!CACHED_ACTIVE_VIEWS.isEmpty()) CACHED_ACTIVE_VIEWS.clear();
            return List.of();
        }
        List<ActiveCarriageView> list = new ArrayList<>(poses.size());
        for (ClientCarriagePose pose : poses) {
            UUID cid = pose.carriageId();
            var volOpt = NeoForgeConsistClientBridge.collisionVolume(cid);
            var currOpt = NeoForgeConsistClientBridge.currentSupportFrame(cid);
            if (volOpt.isEmpty() || currOpt.isEmpty()) continue;
            var vol = volOpt.get();
            if (vol.isEmpty() || vol.localEnvelope() == null) continue;
            var curr = currOpt.get();
            var prev = NeoForgeConsistClientBridge.previousSupportFrame(cid).orElse(curr);
            double spd = pose.speedMps();
            ActiveCarriageView cached = CACHED_ACTIVE_VIEWS.get(cid);
            if (cached != null
                    && cached.prevFrame() == prev
                    && cached.currFrame() == curr
                    && cached.volume() == vol
                    && cached.speedMps() == spd) {
                list.add(cached);
            } else {
                ActiveCarriageView fresh = ActiveCarriageView.of(cid, prev, curr, vol, spd);
                CACHED_ACTIVE_VIEWS.put(cid, fresh);
                list.add(fresh);
            }
        }
        if (CACHED_ACTIVE_VIEWS.size() > poses.size() * 2 + 16) {
            CACHED_ACTIVE_VIEWS.clear();
            for (ActiveCarriageView v : list) CACHED_ACTIVE_VIEWS.put(v.carriageId(), v);
        }
        return list;
    }
    private static LocalPlayerInput snapshotLocal(LocalPlayer p) {
        UUID rideId = p.getVehicle() instanceof HexieSeatEntity s ? s.attachedCarriageId().orElse(null) : null;
        var b = p.getBoundingBox();
        return new LocalPlayerInput(p.getUUID(), toVec(p.position()), toVec(p.getDeltaMovement()), new AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ),
                p.getBbWidth(), p.getBbHeight(), p.getYRot(), p.getXRot(), p.isAlive(), p.isRemoved(), p.isSpectator(), p.isPassenger(), rideId,
                p.getAbilities().flying, p.isFallFlying(), p.onGround(), p.isShiftKeyDown(),
                p.input != null && p.input.jumping, p.input != null && p.input.forwardImpulse > 0.1f, CarriageCamera.isControlling(p));
    }

    private static LocalPlayerInput snapshotLocalAt(LocalPlayer p, Vec feetWorld, boolean onGround) {
        UUID rideId = p.getVehicle() instanceof HexieSeatEntity s ? s.attachedCarriageId().orElse(null) : null;
        AABB bounds = LocalPlayerInput.boundsFromFeet(feetWorld, p.getBbWidth(), p.getBbHeight());
        return new LocalPlayerInput(p.getUUID(), feetWorld, toVec(p.getDeltaMovement()), bounds,
                p.getBbWidth(), p.getBbHeight(), p.getYRot(), p.getXRot(), p.isAlive(), p.isRemoved(), p.isSpectator(), p.isPassenger(), rideId,
                p.getAbilities().flying, p.isFallFlying(), onGround, p.isShiftKeyDown(),
                p.input != null && p.input.jumping, p.input != null && p.input.forwardImpulse > 0.1f, CarriageCamera.isControlling(p));
    }

    private static void setAnchor(Entity e, Vec a, boolean oldToo) { e.xo = a.x(); e.yo = a.y(); e.zo = a.z(); if (oldToo) { e.xOld = a.x(); e.yOld = a.y(); e.zOld = a.z(); } }
    private static boolean isCandidate(Entity e) { return !e.isRemoved() && !e.isPassenger() && !e.noPhysics && !(e instanceof RemotePlayer); }
    private static boolean touchesStaticWorld(Player p) {
        net.minecraft.world.phys.AABB box = ENGINE.isLocalCarried()
                ? carriagePlayerWorldBox(p, toVec(p.position()))
                : p.getBoundingBox();
        return p.level().getBlockCollisions(p, box.inflate(PlayerCarrySolver.WORLD_TOUCH_INFLATE)).iterator().hasNext();
    }
    private static Vec checkStaticWorldFree(Player p, Vec d) {
        if (d.lengthSquared() < PlayerCarrySolver.WORLD_HIT_EPSILON_SQ) return d;
        net.minecraft.world.phys.AABB box = ENGINE.isLocalCarried()
                ? carriagePlayerWorldBox(p, toVec(p.position()))
                : p.getBoundingBox();
        return toVec(Entity.collideBoundingBox(p, toVec3(d), box, p.level(), List.of()));
    }
    private static net.minecraft.world.phys.AABB carriagePlayerWorldBox(Player p, Vec feetWorld) {
        double effW = ClientCarriageCarryEngine.effectivePlayerCarriageWidth(p.getBbWidth());
        double effH = ClientCarriageCarryEngine.effectivePlayerCarriageHeight(p.getBbHeight());
        return toMcAabb(LocalPlayerInput.boundsFromFeet(feetWorld, effW, effH));
    }
    private static Vec toVec(Vec3 v) { return new Vec(v.x, v.y, v.z); }
    private static Vec3 toVec3(Vec v) { return new Vec3(v.x(), v.y(), v.z()); }
    private static AABB toHexieAabb(net.minecraft.world.phys.AABB b) { return new AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ); }
    private static net.minecraft.world.phys.AABB toMcAabb(AABB b) { return new net.minecraft.world.phys.AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()); }
}
