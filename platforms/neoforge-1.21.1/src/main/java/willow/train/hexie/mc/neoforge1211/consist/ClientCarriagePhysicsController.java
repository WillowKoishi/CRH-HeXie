package willow.train.hexie.mc.neoforge1211.consist;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.*;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.Pose;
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
import willow.train.hexie.consist.sync.*;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.*;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.client.CarriagePlayerRenderPose;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;

/**
 * Client-side collision and player movement aboard trains. Based on the legacy
 * {@code CarriagePlayerSupport} / {@code CarriageClientPlacement} /
 * {@code CarriageStandingClient} / {@code MixinCarriageLocalPlayer} model:
 * <ul>
 *   <li>Carriage collision and carry use the carbody's true rigid-body {@code renderedPose};</li>
 *   <li>Player-vs-carriage collision shrinks ONLY sides (width) and top/head (height), leaving
 *       feet {@code minY}, floor probes, and static world collision untouched;</li>
 *   <li>Only support beneath the feet transfers standing between carriages and the world.
 *       Jumping preserves the current frame until landing.</li>
 * </ul>
 */
public final class ClientCarriagePhysicsController {
    @FunctionalInterface
    public interface StaticShellProvider { List<AABB> collectWorldBoxes(ClientLevel level, AABB queryWorldAabb); }

    /** Shrunk player-vs-carriage side collision width scale (0.60m -> 0.36m, min 0.24m). */
    public static final double PLAYER_CARRIAGE_WIDTH_SCALE = 0.60;
    public static final double PLAYER_CARRIAGE_MIN_WIDTH = 0.24;
    /** Shrunk player-vs-carriage top/head collision height scale (1.80m -> 1.65m; feet minY unchanged). */
    public static final double PLAYER_CARRIAGE_HEIGHT_SCALE = 1.65 / 1.80;
    public static final double PLAYER_CARRIAGE_MIN_HEIGHT = 0.50;

    private static final double CROUCH_EDGE_STEP = 0.05;
    private static final int MAX_CROUCH_BACKOFF_ITERS = 128;
    // Entity.move can report a landing without applying a displacement whose squared length is <= 1e-7.
    private static final double WORLD_FLOOR_DEPTH = Math.sqrt(1.0e-7) + PlayerCarrySolver.WORLD_TOUCH_INFLATE;

    private static final class ActiveCarriage {
        final UUID carriageId;
        final SupportFrame prevFrame;
        final SupportFrame currFrame;
        final CarriageCollisionVolume volume;
        final Vec worldCenter;
        final double radius;
        final AABB queryWorldAabb;

        ActiveCarriage(UUID carriageId, SupportFrame prevFrame, SupportFrame currFrame, CarriageCollisionVolume volume) {
            this.carriageId = carriageId;
            this.prevFrame = prevFrame;
            this.currFrame = currFrame;
            this.volume = volume;
            Vec c0 = prevFrame.world(volume.localCenter());
            Vec c1 = currFrame.world(volume.localCenter());
            this.worldCenter = c1;
            this.radius = volume.boundingRadius();
            double movePad = c0.subtract(c1).length() + CarriageEntityCollision.BROAD_PHASE_MARGIN + 1.0;
            AABB env = volume.localEnvelope();
            this.queryWorldAabb = AabbCollisionSolver.inflate(
                    unionWorldBounds(env, prevFrame, currFrame),
                    CarriageEntityCollision.BROAD_PHASE_MARGIN + Math.min(movePad, 6.0));
        }

        private static AABB unionWorldBounds(AABB local, SupportFrame f0, SupportFrame f1) {
            double[] xs = {local.min().x(), local.max().x()};
            double[] ys = {local.min().y(), local.max().y()};
            double[] zs = {local.min().z(), local.max().z()};
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (double x : xs) {
                for (double y : ys) {
                    for (double z : zs) {
                        Vec p0 = f0.world(new Vec(x, y, z));
                        if (p0.x() < minX) minX = p0.x(); if (p0.y() < minY) minY = p0.y(); if (p0.z() < minZ) minZ = p0.z();
                        if (p0.x() > maxX) maxX = p0.x(); if (p0.y() > maxY) maxY = p0.y(); if (p0.z() > maxZ) maxZ = p0.z();
                        if (f1 != f0) {
                            Vec p1 = f1.world(new Vec(x, y, z));
                            if (p1.x() < minX) minX = p1.x(); if (p1.y() < minY) minY = p1.y(); if (p1.z() < minZ) minZ = p1.z();
                            if (p1.x() > maxX) maxX = p1.x(); if (p1.y() > maxY) maxY = p1.y(); if (p1.z() > maxZ) maxZ = p1.z();
                        }
                    }
                }
            }
            return new AABB(new Vec(minX, minY, minZ), new Vec(maxX, maxY, maxZ));
        }
    }

    /** Support owner, previous frame, and successive carriage-local foot positions. */
    private static final int SUPPORT_GRACE_TICKS = 6;

    private static final class Standing {
        final UUID carriageId;
        ActiveCarriage support;
        SupportFrame frame;
        Vec local;
        Vec previousLocal;
        boolean placingFromLocal;
        int missingTicks;

        Standing(ActiveCarriage car, Vec local) {
            this.carriageId = car.carriageId;
            this.support = car;
            this.frame = car.currFrame;
            this.local = local;
            this.previousLocal = local;
        }
    }

    private static final class RemoteStanding {
        final UUID carriageId;
        SupportFrame frame;
        Vec local;
        Vec previousLocal;
        float localYaw;
        float pitch;
        RemotePlayerInterpolation interp;
        int missingTicks;

        RemoteStanding(UUID carriageId, SupportFrame frame, Vec start, float localYaw, float pitch, long startTick) {
            this.carriageId = carriageId;
            this.frame = frame;
            this.local = start;
            this.previousLocal = start;
            this.localYaw = localYaw;
            this.pitch = pitch;
            this.interp = new RemotePlayerInterpolation(start, startTick);
        }
    }

    private record PendingRestore(UUID carriageId, Vec local, float localYaw, float pitch, long token) {}
    private record PendingDismount(UUID playerId, UUID carriageId, Vec localFeet) {}
    private record PlacementReport(UUID carriageId, long token) {}

    private record StaticShellStep(Vec targetPos, boolean collided, CarriageCollisionVolume floor, boolean hitCeiling,
                                   boolean horizontalCollision, Vec contactWorldNormal) {
        boolean landedOnFloor() { return floor != null; }

        boolean supports(Player player) {
            return landedOnFloor() && Math.abs(player.getY() - targetPos.y()) <= WORLD_FLOOR_DEPTH
                    && floor.hasFloor(toVec(player.position()), player.getBbWidth(), SupportFrame.IDENTITY, STATIC_SCRATCH);
        }
    }

    private record ActiveMoveContext(
            StaticShellStep staticFloor,
            boolean landed,
            boolean ceiling,
            boolean staticWorldBlockedX,
            boolean staticWorldBlockedZ,
            boolean carriageHitWall,
            Vec preMoveVelocity,
            Vec projectedVelocity,
            List<ActiveCarriage> floorCandidates
    ) {}

    private static final CarriageCollisionVolume.QueryScratch SCRATCH = new CarriageCollisionVolume.QueryScratch();
    private static final CarriageCollisionVolume.QueryScratch STATIC_SCRATCH = new CarriageCollisionVolume.QueryScratch();
    private static final CarriageWorldCollision WORLD_COLLISION = new CarriageWorldCollision();
    private static final List<StaticShellProvider> STATIC_SHELL_PROVIDERS = new CopyOnWriteArrayList<>();
    private static AABB shellQuery;
    private static List<AABB> shellBoxes = List.of();
    private static boolean checkCurrentPose;

    private static final Map<UUID, ActiveCarriage> ACTIVE_CARRIAGES = new LinkedHashMap<>();
    private static final Map<Integer, Entity> PRE_ENTITIES = new HashMap<>(64);
    private static final Map<Integer, Vec> PRE_POS = new HashMap<>(64);
    private static final Map<Integer, Boolean> PRE_GROUND = new HashMap<>(64);
    private static final Set<Integer> RESOLVED_IN_MOVE = new HashSet<>(64);
    private static final Set<Integer> GROUNDED_ON_CARRIAGE = new HashSet<>(64);
    private static final Map<Integer, ActiveMoveContext> ACTIVE_MOVE_CTX = new HashMap<>(16);

    private static final Map<UUID, RemoteStanding> REMOTE_PLAYERS = new HashMap<>();
    private static final Map<UUID, RelativeStateS2C> PENDING_REMOTES = new HashMap<>();

    private static final Map<Long, CarriageCollisionVolume> STATIC_SHELL_VOL_CACHE =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, CarriageCollisionVolume> eldest) {
                    return size() > 128;
                }
            };

    private static Standing localStanding;
    private static PendingRestore pendingRestore;
    private static PendingDismount pendingDismount;
    private static PlacementReport placementReport;
    private static Vec preAdvanceLocalPos;
    private static boolean carriedLocalThisTick;

    private static Runnable deferredVanillaMovePacket;
    private static UUID sentCarriageId;
    private static Vec sentLocal;
    private static float sentYaw;
    private static float sentPitch;
    private static boolean sentGround;

    private static volatile boolean installed;

    private ClientCarriagePhysicsController() {}

    public static double effectivePlayerCarriageWidth(double vanillaWidth) {
        double safe = Double.isFinite(vanillaWidth) && vanillaWidth > 0.0 ? vanillaWidth : 0.6;
        return Math.min(safe, Math.max(PLAYER_CARRIAGE_MIN_WIDTH, safe * PLAYER_CARRIAGE_WIDTH_SCALE));
    }

    public static double effectivePlayerCarriageHeight(double vanillaHeight) {
        double safe = Double.isFinite(vanillaHeight) && vanillaHeight > 0.0 ? vanillaHeight : 1.8;
        return Math.min(safe, Math.max(PLAYER_CARRIAGE_MIN_HEIGHT, safe * PLAYER_CARRIAGE_HEIGHT_SCALE));
    }

    /** Only veto taller poses under an actual overhead face. Vanilla still selects the pose. */
    public static boolean hasPoseHeadroom(LocalPlayer player, Pose pose) {
        if (player != Minecraft.getInstance().player || !(player.level() instanceof ClientLevel level)
                || localStanding != null || player.noPhysics || player.isPassenger() || player.isSpectator()
                || player.isFallFlying() || player.isSleeping()) return true;
        var dimensions = player.getDimensions(pose);
        // Normally only check growth. After an exterior hit, recheck an already oversized
        // pose as well (e.g. a standing pose received from the server while under the train).
        if (!checkCurrentPose && dimensions.height() <= player.getBbHeight()) return true;
        double inset = PlayerCarrySolver.WORLD_TOUCH_INFLATE;
        double low = effectivePlayerCarriageHeight(player.getDimensions(Pose.SWIMMING).height()) - inset;
        double h = effectivePlayerCarriageHeight(dimensions.height());
        if (h - inset <= low) return true;
        double w = effectivePlayerCarriageWidth(dimensions.width());
        AABB box = boundsFromFeet(toVec(player.position()), w - 2 * inset, h - inset);
        for (ActiveCarriage car : ACTIVE_CARRIAGES.values()) {
            if (box.intersects(car.queryWorldAabb)
                    && car.volume.blocksHeadroom(box, low, car.currFrame, SCRATCH)) return false;
        }
        for (AABB shell : staticShellBoxes(level, box,
                CarriageEntityCollision.BROAD_PHASE_MARGIN + player.maxUpStep() + 0.4)) {
            if (shell.minY() >= box.minY() + low && box.intersects(shell)) return false;
        }
        return true;
    }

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
        checkCurrentPose = false;
        shellQuery = null;
        shellBoxes = List.of();
        STATIC_SHELL_VOL_CACHE.clear();
        ACTIVE_CARRIAGES.clear();
        PRE_ENTITIES.clear();
        PRE_POS.clear();
        PRE_GROUND.clear();
        RESOLVED_IN_MOVE.clear();
        GROUNDED_ON_CARRIAGE.clear();
        ACTIVE_MOVE_CTX.clear();
        REMOTE_PLAYERS.clear();
        PENDING_REMOTES.clear();
        localStanding = null;
        pendingRestore = null;
        pendingDismount = null;
        placementReport = null;
        preAdvanceLocalPos = null;
        carriedLocalThisTick = false;
        deferredVanillaMovePacket = null;
        forgetSentSupport();
        CarriageCamera.clear();
    }

    public static void registerStaticShellProvider(StaticShellProvider provider) {
        if (provider != null && !STATIC_SHELL_PROVIDERS.contains(provider)) {
            STATIC_SHELL_PROVIDERS.add(provider);
        }
    }

    public static void deferVanillaMovePacket(Runnable vanillaSend) {
        deferredVanillaMovePacket = vanillaSend;
    }

    /** Verbatim {@code CarriagePlayerSupport.moved}: integrate only the player's own resolved displacement. */
    public static void onLocalWorldDisplacement(Vec displacement) {
        Standing s = localStanding;
        if (s == null || s.placingFromLocal || displacement == null || displacement.lengthSquared() == 0.0) {
            return;
        }
        s.local = PlayerCarrySolver.integrateLocalDisplacement(s.local, s.frame, displacement);
    }

    /** Verbatim {@code CarriagePlayerSupport.worldTeleport}: real world teleport supersedes standing & handoffs. */
    public static void worldTeleport(Player player) {
        if (player == null || Minecraft.getInstance().player != player) return;
        WindowLeanCamera.clear();
        localStanding = null;
        pendingRestore = null;
        pendingDismount = null;
        placementReport = null;
        preAdvanceLocalPos = null;
        carriedLocalThisTick = false;
        deferredVanillaMovePacket = null;
        forgetSentSupport();
    }

    /**
     * Preserves {@code xo/yo/zo} and {@code xOld/yOld/zOld} as the previous tick's world position
     * whenever {@link #advanceLocal} carried the player before {@code LocalPlayer.baseTick()} ran,
     * keeping {@code player.getPosition(partialTick)} smoothly interpolated across every tick.
     */
    public static void afterLocalPlayerTick(LocalPlayer player) {
        if (player == null || !carriedLocalThisTick || localStanding == null || preAdvanceLocalPos == null) {
            return;
        }
        player.xo = player.xOld = preAdvanceLocalPos.x();
        player.yo = player.yOld = preAdvanceLocalPos.y();
        player.zo = player.zOld = preAdvanceLocalPos.z();
    }

    /** Verbatim {@code CarriageStandingClient.dismount}: capture seat exit before vanilla passenger ejection. */
    public static void beginDismountToStanding(Player player, UUID carriageId, Vec localFeet) {
        if (player == null || Minecraft.getInstance().player != player || carriageId == null) return;
        pendingDismount = new PendingDismount(player.getUUID(), carriageId, localFeet);
    }

    public static boolean isLocalPlayerAttached() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return false;
        if (mc.player.getVehicle() instanceof HexieSeatEntity seat && seat.attachedCarriageId().isPresent()) {
            return true;
        }
        return (localStanding != null && eligible(mc.player)) || pendingRestore != null || pendingDismount != null;
    }

    public static UUID mountedOrStandingCarriageId(Player player) {
        if (player == null) return null;
        if (player.getVehicle() instanceof HexieSeatEntity seat) {
            return seat.attachedCarriageId().orElse(null);
        }
        if (player.isLocalPlayer() && player == Minecraft.getInstance().player) {
            return localStanding != null && eligible(player) ? localStanding.carriageId : null;
        }
        RemoteStanding rs = REMOTE_PLAYERS.get(player.getUUID());
        return rs != null && eligible(player)
                ? rs.carriageId : null;
    }

    /** Camera clearance at the displayed pose. Window cutouts leave the host's solid collision intact. */
    static boolean touchesOtherCarriage(UUID host, net.minecraft.world.phys.AABB sweep, float partial) {
        AABB bounds = toHexieAabb(sweep);
        for (ActiveCarriage car : ACTIVE_CARRIAGES.values()) {
            if (car.carriageId.equals(host) || !car.queryWorldAabb.intersects(bounds)) continue;
            var frame = NeoForgeConsistClientBridge.interpolatedSupportFrame(car.carriageId, partial);
            if (car.volume.touches(bounds, frame.orElse(car.currFrame), SCRATCH)) return true;
        }
        return false;
    }

    public static boolean isRemotePlayerAttached(Player player) {
        if (player == null || player.isLocalPlayer()) return false;
        RemoteStanding rs = REMOTE_PLAYERS.get(player.getUUID());
        return rs != null && eligible(player);
    }

    public static Vec3 remoteLocalWalkDelta(Player player) {
        if (player == null) return Vec3.ZERO;
        RemoteStanding rs = REMOTE_PLAYERS.get(player.getUUID());
        return rs == null ? Vec3.ZERO : toVec3(rs.local.subtract(rs.previousLocal));
    }

    public static boolean isEntityGroundedOnCarriage(Entity entity) {
        if (entity == null) return false;
        if (GROUNDED_ON_CARRIAGE.contains(entity.getId())) return true;
        if (RESOLVED_IN_MOVE.contains(entity.getId())) return false;
        if (entity instanceof LocalPlayer && localStanding != null && localStanding.missingTicks > 0) {
            return hasFloorAt(toVec(entity.position()), entity.getBbWidth());
        }
        if (ACTIVE_CARRIAGES.isEmpty()) return false;
        return hasFloorAt(toVec(entity.position()), entity.getBbWidth());
    }

    public static boolean isLocalPlayerGroundedOnCarriage() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null && isEntityGroundedOnCarriage(player);
    }

    public static boolean isEntityOnCarriageClimbable(Entity entity) {
        if (entity == null || ACTIVE_CARRIAGES.isEmpty()) return false;
        AABB worldBox = toHexieAabb(entity.getBoundingBox());
        return findClimbableCarriage(worldBox) != null;
    }

    public static float localWalkSpeedForAnimation(LivingEntity entity) {
        Standing s = localStanding;
        if (entity == null || s == null) return 0.0f;
        Vec delta = s.local.subtract(s.previousLocal);
        double horiz = Math.hypot(delta.x(), delta.z());
        return (float) Math.min(horiz * 4.0, 1.0);
    }

    public static boolean isCarriageSneakControlled(Entity entity, MoverType type) {
        return entity instanceof LocalPlayer local
                && local == Minecraft.getInstance().player
                && type == MoverType.SELF
                && local.isShiftKeyDown()
                && localStanding != null
                && (local.onGround() || isEntityGroundedOnCarriage(local))
                && !local.getAbilities().flying;
    }

    public static Vec3 clampSneakInEntityMove(Entity entity, MoverType type, Vec3 desired) {
        if (!isCarriageSneakControlled(entity, type)) return desired;
        LocalPlayer local = (LocalPlayer) entity;
        ActiveCarriage car = carriage(local);
        if (car == null) return desired;
        Vec start = toVec(local.position());
        Vec move = toVec(desired);
        double lx = dot(move, car.currFrame.x());
        double lz = dot(move, car.currFrame.z());
        if (hasSneakSupport(local, car, start.add(new Vec(move.x(), 0, move.z())))) return desired;

        int iters = 0;
        while (lx != 0.0 && iters++ < MAX_CROUCH_BACKOFF_ITERS
                && !hasSneakSupport(local, car, start.add(car.currFrame.x().scale(lx)))) {
            lx = shrinkStep(lx);
        }
        iters = 0;
        while (lz != 0.0 && iters++ < MAX_CROUCH_BACKOFF_ITERS
                && !hasSneakSupport(local, car, start.add(car.currFrame.z().scale(lz)))) {
            lz = shrinkStep(lz);
        }
        iters = 0;
        while (lx != 0.0 && lz != 0.0 && iters++ < MAX_CROUCH_BACKOFF_ITERS
                && !hasSneakSupport(local, car, start.add(car.currFrame.x().scale(lx)).add(car.currFrame.z().scale(lz)))) {
            lx = shrinkStep(lx);
            lz = shrinkStep(lz);
        }
        Vec clamped = car.currFrame.x().scale(lx).add(car.currFrame.z().scale(lz)).add(new Vec(0.0, move.y(), 0.0));
        return toVec3(clamped);
    }

    private static boolean hasSneakSupport(LocalPlayer player, ActiveCarriage car, Vec feet) {
        // Match the footprint used by each collider. Beyond the immediate floor, allow
        // one step down to a platform or from a seat to the aisle.
        double depth = player.maxUpStep() + PlayerCarrySolver.WORLD_TOUCH_INFLATE;
        return hasFloorAt(feet, effectivePlayerCarriageWidth(player.getBbWidth()))
                || hasWorldFloor(player, feet.x() - player.getX(), feet.z() - player.getZ(), depth)
                || probeCarriageFloor(player, car, feet, depth).landedOnFloor();
    }

    /** Sweep straight down, without stepping up or snapping to a floor beyond the requested drop. */
    private static CarriageEntityCollision.Resolution probeCarriageFloor(
            LocalPlayer player, ActiveCarriage car, Vec feet, double depth) {
        AABB body = boundsFromFeet(feet, effectivePlayerCarriageWidth(player.getBbWidth()),
                effectivePlayerCarriageHeight(player.getBbHeight()));
        return CarriageEntityCollision.resolveAgainstVolume(body, new Vec(0, -depth, 0),
                car.currFrame, car.currFrame, car.volume, true, false, 0, SCRATCH);
    }

    private static Vec3 retrySupportedWalk(LocalPlayer player, ActiveCarriage car, Vec start,
                                           Vec3 requested, Vec3 allowed) {
        // Vanilla resolves gravity before X/Z. Even a tiny gap above a flush platform can
        // turn its side into a wall because vanilla only tries non-negative step heights.
        if (requested.y >= 0 || allowed.y >= 0 || (requested.x == allowed.x && requested.z == allowed.z)) return allowed;
        var floor = probeCarriageFloor(player, car, start, -allowed.y);
        double dy = Math.min(0, floor.resolvedWorldMovement().y());
        if (!floor.landedOnFloor() || dy <= allowed.y + AabbCollisionSolver.EPSILON) return allowed;

        // Retry at the supported height against blocks, entities and the world border.
        // The normal carriage pass below still checks the full walk against doors and walls.
        Vec3 walk = new Vec3(requested.x, dy, requested.z);
        var box = player.getBoundingBox();
        var level = player.level();
        Vec3 retry = Entity.collideBoundingBox(player, walk, box, level,
                level.getEntityCollisions(player, box.expandTowards(walk)));
        return retry.horizontalDistanceSqr() > allowed.horizontalDistanceSqr() ? retry : allowed;
    }

    public static Vec3 resolveInEntityMove(Entity entity, Vec3 rawMove, Vec3 worldAllowed) {
        if (entity == null || !(entity.level() instanceof ClientLevel level) || !isCandidate(entity)) {
            return worldAllowed;
        }
        boolean hasStatic = (entity instanceof Player) && !STATIC_SHELL_PROVIDERS.isEmpty() && !entity.isSpectator();
        boolean isLocal = entity instanceof LocalPlayer && entity == Minecraft.getInstance().player;
        ActiveCarriage owned = isLocal ? attachedCarriage((LocalPlayer) entity) : null;
        boolean hasActive = owned != null || !ACTIVE_CARRIAGES.isEmpty()
                && isNearAnyActiveCarriage(entity.getX(), entity.getY(), entity.getZ(),
                        Math.max(entity.getBbWidth(), entity.getBbHeight()) + worldAllowed.length() + 4.0);
        if (!hasActive && !hasStatic) {
            return worldAllowed;
        }

        Vec start = toVec(entity.position());
        if (owned != null) {
            worldAllowed = retrySupportedWalk((LocalPlayer) entity, owned, start, rawMove, worldAllowed);
        }
        Vec target = start.add(toVec(worldAllowed));
        Vec preMoveVel = toVec(entity.getDeltaMovement());
        boolean staticWorldBlockedX = !Mth.equal(rawMove.x, worldAllowed.x);
        boolean staticWorldBlockedZ = !Mth.equal(rawMove.z, worldAllowed.z);

        boolean anyCollided = false;
        boolean landed = false;
        boolean ceiling = false;
        boolean hitWall = false;
        Vec projectedVel = preMoveVel;

        // Oversized static shells can support the feet outside the owning block's vanilla shape.
        StaticShellStep staticFloor = null;
        if (hasStatic) {
            StaticShellStep sh = resolveStaticHeadShellDelta(level, entity, start, target);
            if (sh.collided()) {
                anyCollided = true;
                target = sh.targetPos();
                landed = sh.landedOnFloor();
                if (landed) staticFloor = sh;
                ceiling = sh.hitCeiling();
                hitWall = sh.horizontalCollision();
                projectedVel = projectVelocity(projectedVel, sh.landedOnFloor(), sh.hitCeiling(),
                        sh.horizontalCollision(), sh.contactWorldNormal());
            }
        }

        // A second move in this tick (e.g. a piston) starts at the already advanced train pose.
        boolean replay = isLocal && RESOLVED_IN_MOVE.contains(entity.getId());
        boolean preGround = PRE_GROUND.getOrDefault(entity.getId(), entity.onGround());
        List<ActiveCarriage> floorCandidates = null;

        if (hasActive) {
            double colW = entity instanceof Player ? effectivePlayerCarriageWidth(entity.getBbWidth()) : entity.getBbWidth();
            double colH = entity instanceof Player ? effectivePlayerCarriageHeight(entity.getBbHeight()) : entity.getBbHeight();
            UUID ownedId = owned != null ? owned.carriageId : null;

            // Resolve owned carriage first (zero relative motion), then any other overlapping carriages
            // using exact (carMotion - ownedMotion) relative sweep matching legacy HeXie MixinCarriagePlayerCollision.
            if (owned != null) {
                var step = resolveAgainstSingleCarriage(owned, null, start, target, colW, colH, true, preGround,
                        entity.maxUpStep(), false, false);
                if (step.collided()) {
                    anyCollided = true;
                    target = start.add(step.resolvedWorldMovement());
                    landed |= step.landedOnFloor();
                    ceiling |= step.hitCeiling();
                    hitWall |= step.horizontalCollision();
                    projectedVel = projectVelocity(projectedVel, step.landedOnFloor(), step.hitCeiling(),
                            step.horizontalCollision(), step.contactWorldNormal());
                }
            }
            AABB entitySweep = null;
            for (ActiveCarriage car : ACTIVE_CARRIAGES.values()) {
                if (car.carriageId.equals(ownedId)) continue;
                if (entitySweep == null) entitySweep = entityQueryAabb(start, target, colW, colH, entity.maxUpStep());
                if (!AabbCollisionSolver.intersects(entitySweep, car.queryWorldAabb)) continue;
                var step = resolveAgainstSingleCarriage(car, owned, start, target, colW, colH, false, preGround || landed,
                        entity.maxUpStep(), isLocal && owned == null, replay);
                if (step.collided()) {
                    anyCollided = true;
                    target = start.add(step.resolvedWorldMovement());
                    entitySweep = null;
                    landed |= step.landedOnFloor();
                    ceiling |= step.hitCeiling();
                    hitWall |= step.horizontalCollision();
                    projectedVel = projectVelocity(projectedVel, step.landedOnFloor(), step.hitCeiling(),
                            step.horizontalCollision(), step.contactWorldNormal());
                    if (isLocal && step.landedOnFloor()) {
                        if (floorCandidates == null) floorCandidates = new ArrayList<>(2);
                        floorCandidates.add(car);
                    }
                }
            }
        }

        RESOLVED_IN_MOVE.add(entity.getId());
        if (landed) {
            GROUNDED_ON_CARRIAGE.add(entity.getId());
            entity.resetFallDistance();
        } else {
            GROUNDED_ON_CARRIAGE.remove(entity.getId());
        }

        if (!anyCollided) {
            ACTIVE_MOVE_CTX.remove(entity.getId());
            return worldAllowed;
        }
        if (isLocal) {
            checkCurrentPose |= owned == null && (ceiling || hitWall);
            Vec clipped = clipExtraPush((LocalPlayer) entity, start, target, worldAllowed);
            staticWorldBlockedX |= Math.abs(clipped.x() - target.x()) > AabbCollisionSolver.EPSILON;
            staticWorldBlockedZ |= Math.abs(clipped.z() - target.z()) > AabbCollisionSolver.EPSILON;
            target = clipped;
        }
        ACTIVE_MOVE_CTX.put(entity.getId(), new ActiveMoveContext(
                staticFloor, landed, ceiling, staticWorldBlockedX, staticWorldBlockedZ,
                hitWall, preMoveVel, projectedVel, floorCandidates));
        double rx = target.x() - start.x();
        double ry = target.y() - start.y();
        double rz = target.z() - start.z();
        double outX = Math.abs(rx - worldAllowed.x) > 1.0e-9 ? rx : worldAllowed.x;
        double outY = Math.abs(ry - worldAllowed.y) > 1.0e-9 ? ry : worldAllowed.y;
        double outZ = Math.abs(rz - worldAllowed.z) > 1.0e-9 ? rz : worldAllowed.z;
        return new Vec3(outX, outY, outZ);
    }

    public static void finishInEntityMove(Entity entity) {
        if (ACTIVE_MOVE_CTX.isEmpty() || entity == null || entity.level() == null || !entity.level().isClientSide) {
            return;
        }
        ActiveMoveContext ctx = ACTIVE_MOVE_CTX.remove(entity.getId());
        if (ctx == null) return;
        boolean trueHoriz = ctx.staticWorldBlockedX() || ctx.staticWorldBlockedZ() || ctx.carriageHitWall();
        Vec3 currVel = entity.getDeltaMovement();
        double vy = currVel.y;
        if ((ctx.landed() && vy < 0.0) || (ctx.ceiling() && vy > 0.0)) {
            vy = 0.0;
        }
        if (!trueHoriz) {
            if (entity.horizontalCollision) {
                entity.horizontalCollision = false;
                entity.minorHorizontalCollision = false;
                entity.setDeltaMovement(ctx.preMoveVelocity().x(), vy, ctx.preMoveVelocity().z());
            } else if (vy != currVel.y) {
                entity.setDeltaMovement(currVel.x, vy, currVel.z);
            }
        } else if (ctx.carriageHitWall()) {
            double vx = ctx.staticWorldBlockedX() ? 0.0 : ctx.projectedVelocity().x();
            double vz = ctx.staticWorldBlockedZ() ? 0.0 : ctx.projectedVelocity().z();
            entity.setDeltaMovement(vx, vy, vz);
        } else if (vy != currVel.y) {
            entity.setDeltaMovement(currVel.x, vy, currVel.z);
        }
        if (entity instanceof LocalPlayer local && local == Minecraft.getInstance().player) {
            if (ctx.staticFloor() != null && ctx.staticFloor().supports(local)
                    && !supportedByCarriage(attachedCarriage(local))) {
                localStanding = null;
            } else {
                transferToFloor(local, ctx.floorCandidates());
            }
        }
    }

    public static Vec3 renderOffset(Player player, float partial) {
        return renderOffset(player, partial, new Vec3(player.xo, player.yo, player.zo).lerp(player.position(), partial));
    }

    /** Verbatim {@code CarriageClientPlacement.renderOffset}. */
    public static Vec3 renderOffset(Player player, float partial, Vec3 vanillaPosition) {
        if (player == null) return Vec3.ZERO;
        if (player.getVehicle() instanceof HexieSeatEntity seat && seat.attachedCarriageId().isPresent()) {
            return seat.interpolatedRiderFeetPos(player, partial).map(f -> f.subtract(vanillaPosition)).orElse(Vec3.ZERO);
        }
        if (player.isLocalPlayer() && player == Minecraft.getInstance().player) {
            Standing s = localStanding;
            if (s == null || !eligible(player)) return Vec3.ZERO;
            Vec local = lerpVec(s.previousLocal, s.local, partial);
            SupportFrame frame = NeoForgeConsistClientBridge.interpolatedSupportFrame(s.carriageId, partial).orElse(s.frame);
            return toVec3(frame.world(local)).subtract(vanillaPosition);
        }
        RemoteStanding rs = REMOTE_PLAYERS.get(player.getUUID());
        if (rs == null || !eligible(player)) return Vec3.ZERO;
        Vec local = lerpVec(rs.previousLocal, rs.local, partial);
        SupportFrame frame = NeoForgeConsistClientBridge.interpolatedSupportFrame(rs.carriageId, partial).orElse(rs.frame);
        return toVec3(frame.world(local)).subtract(vanillaPosition);
    }

    public static void renderPlayer(Player player, float partial, PoseStack stack, Runnable render) {
        if (player == null) {
            render.run();
            return;
        }
        Vec3 vanilla = new Vec3(player.xOld, player.yOld, player.zOld).lerp(player.position(), partial);
        Vec3 offset = renderOffset(player, partial, vanilla);
        CarriagePlayerRenderPose.withPosition(stack, offset, render);
    }

    public static void rotatePlayerModel(Player player, float partial, PoseStack stack, Vec3 rendererOffset, float scale) {
        if (player == null) return;
        UUID carriageId = mountedOrStandingCarriageId(player);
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

    // =========================================================================
    // Tick lifecycle
    // =========================================================================

    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) clear();
    }

    private static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (!event.getLevel().isClientSide()) return;
        if (event.getEntity() instanceof Player player) {
            if (player.isLocalPlayer() && player == Minecraft.getInstance().player) {
                localStanding = null;
                pendingRestore = null;
                pendingDismount = null;
                placementReport = null;
                deferredVanillaMovePacket = null;
                forgetSentSupport();
            } else {
                REMOTE_PLAYERS.remove(player.getUUID());
                PENDING_REMOTES.remove(player.getUUID());
            }
        } else if (event.getEntity() instanceof CarriageRuntimeEntity car) {
            car.carriageId().ifPresent(cid -> {
                // Only clear client carry/restore/remote state when the carriage itself is genuinely gone
                // from the motion/composition stream (never on transient vanilla entity tracker hiccups).
                if (knownCarriage(cid)) {
                    return;
                }
                if (localStanding != null && localStanding.carriageId.equals(cid)) {
                    localStanding = null;
                }
                if (pendingRestore != null && pendingRestore.carriageId.equals(cid)) {
                    PendingRestore r = pendingRestore;
                    pendingRestore = null;
                    LocalPlayer local = Minecraft.getInstance().player;
                    if (local != null && !local.isRemoved()) {
                        placementReport = new PlacementReport(r.carriageId, r.token);
                    }
                }
                REMOTE_PLAYERS.entrySet().removeIf(e -> e.getValue().carriageId.equals(cid));
            });
        }
    }

    private static void onClientTickPre(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.isPaused()) return;
        checkCurrentPose = false;
        shellQuery = null;
        shellBoxes = List.of();
        deferredVanillaMovePacket = null;
        PRE_ENTITIES.clear();
        PRE_POS.clear();
        PRE_GROUND.clear();
        RESOLVED_IN_MOVE.clear();
        GROUNDED_ON_CARRIAGE.clear();
        ACTIVE_MOVE_CTX.clear();
        preAdvanceLocalPos = null;
        carriedLocalThisTick = false;

        NeoForgeConsistClientBridge.advanceClientTickPoses();
        refreshActiveCarriages();

        LocalPlayer player = mc.player;
        resolvePendingRemotes(mc.level);
        finishDismount(player);
        resolvePendingRestore(player);

        // beginClientTick: snapshot previousLocal for local & tick remote interpolation.
        // Count missing support in simulation ticks, never in camera/render calls.
        if (localStanding != null) {
            Standing s = localStanding;
            ActiveCarriage active = ACTIVE_CARRIAGES.get(s.carriageId);
            if (active != null) {
                s.support = active;
                s.missingTicks = 0;
            } else if (++s.missingTicks > SUPPORT_GRACE_TICKS || !knownCarriage(s.carriageId)) {
                localStanding = null;
            } else {
                // During a brief pose/body handoff keep the last baked floor for this passenger
                // only. Otherwise gravity during the gap becomes a permanent local offset.
                SupportFrame next = NeoForgeConsistClientBridge.currentSupportFrame(s.carriageId).orElse(s.frame);
                s.support = new ActiveCarriage(s.carriageId, s.frame, next, s.support.volume);
            }
            s.previousLocal = s.local;
        }
        for (RemoteStanding rs : REMOTE_PLAYERS.values()) {
            rs.previousLocal = rs.local;
            if (rs.interp != null) {
                rs.local = rs.interp.tick();
            }
        }

        // Advance carried local player with the carriage's rigid frame while remembering pre-carry
        // world feet so afterLocalPlayerTick restores smooth (xo -> pos) tick interpolation.
        Vec preCarry = toVec(player.position());
        if (advanceLocal(player)) {
            preAdvanceLocalPos = preCarry;
            carriedLocalThisTick = true;
        }

        // Snapshot pre-move positions for nearby entities ONCE per tick (reused in Post, no duplicate query).
        if (!ACTIVE_CARRIAGES.isEmpty()) {
            List<net.minecraft.world.phys.AABB> clusters = computeNearbyCarriageClusters(player.getX(), player.getY(), player.getZ());
            for (int ci = 0, cn = clusters.size(); ci < cn; ci++) {
                for (Entity e : mc.level.getEntities((Entity) null, clusters.get(ci), ClientCarriagePhysicsController::isCandidate)) {
                    if (intersectsAnyActiveCarriage(e)) {
                        int eid = e.getId();
                        PRE_ENTITIES.putIfAbsent(eid, e);
                        PRE_POS.putIfAbsent(eid, toVec(e.position()));
                        PRE_GROUND.putIfAbsent(eid, e.onGround());
                    }
                }
            }
            if (isCandidate(player)) {
                int pid = player.getId();
                PRE_ENTITIES.put(pid, player);
                PRE_POS.put(pid, toVec(player.position()));
                PRE_GROUND.put(pid, player.onGround());
            }
        }
    }

    private static void onClientTickPost(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.isPaused()) return;
        LocalPlayer player = mc.player;

        if (!STATIC_SHELL_PROVIDERS.isEmpty() && !RESOLVED_IN_MOVE.contains(player.getId())) {
            resolveStaticHeadShells(mc.level, player);
        }
        if (!ACTIVE_CARRIAGES.isEmpty() || !PRE_POS.isEmpty()) {
            resolveUnmovedCarriageEntities(mc.level, player);
        }
        flushLocalSync(player);
        placeRemotePlayers(mc.level);
    }

    // =========================================================================
    // Standing and carry motion
    // =========================================================================

    private static boolean knownCarriage(UUID id) {
        return NeoForgeConsistClientBridge.latestCarriagePose(id).isPresent()
                || NeoForgeConsistClientBridge.isActiveMotionCarriage(id)
                || NeoForgeConsistClientBridge.compositionForCarriage(id).isPresent();
    }

    private static ActiveCarriage attachedCarriage(LocalPlayer player) {
        return localStanding != null && eligible(player) ? localStanding.support : null;
    }

    /** A platform brushing a corner of the vanilla box must not unseat a supported foot point. */
    private static boolean supportedByCarriage(ActiveCarriage car) {
        return car != null && localStanding != null && car.carriageId.equals(localStanding.carriageId)
                && car.volume.hasLocalFloor(localStanding.local, 0, localStanding.frame, SCRATCH);
    }

    private static ActiveCarriage carriage(LocalPlayer player) {
        if (localStanding == null || player == null) return null;
        ActiveCarriage car = localStanding.support;
        if (!eligible(player) || (!supportedByCarriage(car) && hasWorldFloor(player))) {
            localStanding = null;
            return null;
        }
        return car;
    }

    /** Returns true if the player was carried this tick. */
    private static boolean advanceLocal(LocalPlayer player) {
        ActiveCarriage car = carriage(player);
        Standing s = localStanding;
        if (s == null) return false;
        SupportFrame next = car.currFrame;
        if (next.equals(s.frame)) return false;
        SupportFrame previous = s.frame;
        Vec carried = next.world(s.local);
        Vec current = toVec(player.position());
        s.frame = next;

        // Never feed the train's world travel back into the passenger's local movement.
        Vec reached = PlayerCarrySolver.sweepCarriedFeet(previous, next, s.local, current,
                (from, delta) -> WORLD_COLLISION.clip(player, from, delta));
        placeFromLocal(player, s, reached);
        boolean worldHit = reached.subtract(carried).lengthSquared() > PlayerCarrySolver.WORLD_HIT_EPSILON_SQ;
        if (worldHit) {
            // Only a confirmed obstruction can rebase the anchor. Never publish an offset beyond
            // the supporting floor as a new standing position on this carriage.
            Vec clipped = next.local(reached);
            if ((car.volume.hasLocalFloor(s.local, player.getBbWidth(), next, SCRATCH)
                    && !car.volume.hasLocalFloor(clipped, player.getBbWidth(), next, SCRATCH))
                    || (hasWorldFloor(player) && !car.volume.hasLocalFloor(clipped, 0, next, SCRATCH))) {
                localStanding = null;
                RESOLVED_IN_MOVE.add(player.getId());
                return false;
            }
            s.local = clipped;
        }
        Vec rotated = next.rotateHorizontalFrom(previous, toVec(player.getDeltaMovement()));
        player.setDeltaMovement(rotated.x(), rotated.y(), rotated.z());
        return true;
    }

    /** Check the final feet position after all collision responses, keeping the current floor at seams. */
    private static void transferToFloor(LocalPlayer player, List<ActiveCarriage> candidates) {
        if (candidates == null || !eligible(player)) return;
        ActiveCarriage previous = attachedCarriage(player);
        if (supportedByCarriage(previous)) return;
        if (hasWorldFloor(player)) {
            localStanding = null;
            return;
        }
        Vec feet = toVec(player.position());
        double width = player.getBbWidth();
        if (previous != null && previous.volume.hasFloor(feet, width, previous.currFrame, SCRATCH)) return;
        for (ActiveCarriage car : candidates) {
            if (!car.volume.hasFloor(feet, width, car.currFrame, SCRATCH)) continue;
            Standing next = new Standing(car, car.currFrame.local(feet));
            if (previous != null) {
                next.previousLocal = car.prevFrame.local(previous.prevFrame.world(localStanding.previousLocal));
            }
            localStanding = next;
            return;
        }
    }

    /** Verbatim {@code CarriageClientPlacement.startClientFollowing}. */
    private static void startClientFollowing(LocalPlayer player, ActiveCarriage car, Vec localFeet, long restoreToken) {
        Standing s = new Standing(car, localFeet);
        localStanding = s;
        Vec world = car.currFrame.world(localFeet);
        placeFromLocal(player, s, world);
        player.setDeltaMovement(Vec3.ZERO);
        player.setOnGround(false);
        player.resetFallDistance();
        placementReport = new PlacementReport(car.carriageId, restoreToken);
        player.xo = player.xOld = player.getX();
        player.yo = player.yOld = player.getY();
        player.zo = player.zOld = player.getZ();
        carriedLocalThisTick = false;
        preAdvanceLocalPos = null;
    }

    private static void finishDismount(LocalPlayer player) {
        PendingDismount exit = pendingDismount;
        if (exit == null) return;
        if (!player.getUUID().equals(exit.playerId) || !player.isAlive() || player.isRemoved()) {
            pendingDismount = null;
            return;
        }
        if (player.isPassenger()) return;
        pendingDismount = null;
        ActiveCarriage car = ACTIVE_CARRIAGES.get(exit.carriageId);
        if (car != null && exit.localFeet != null) {
            startClientFollowing(player, car, exit.localFeet, 0L);
        } else {
            localStanding = null;
            placementReport = new PlacementReport(exit.carriageId, 0L);
        }
    }

    private static void resolvePendingRestore(LocalPlayer player) {
        PendingRestore restore = pendingRestore;
        if (restore == null || player.isRemoved()) {
            if (player.isRemoved()) pendingRestore = null;
            return;
        }
        if (player.isPassenger()) return;
        ActiveCarriage car = ACTIVE_CARRIAGES.get(restore.carriageId);
        if (car == null) {
            // Carriage pose may arrive before body download/collision bake completes on a server:
            // pin player cleanly at the carriage's live SupportFrame so gravity never drops them out.
            Optional<SupportFrame> frameOpt = NeoForgeConsistClientBridge.currentSupportFrame(restore.carriageId);
            if (frameOpt.isPresent()) {
                SupportFrame frame = frameOpt.get();
                Vec world = frame.world(restore.local);
                player.setPos(world.x(), world.y(), world.z());
                player.setDeltaMovement(Vec3.ZERO);
                player.resetFallDistance();
                player.xo = player.xOld = player.getX();
                player.yo = player.yOld = player.getY();
                player.zo = player.zOld = player.getZ();
                float worldYaw = wrapDegrees((float) Math.toDegrees(frame.yawRadians()) + restore.localYaw);
                player.setYRot(worldYaw);
                player.yRotO = player.yHeadRot = player.yHeadRotO = worldYaw;
                player.setXRot(restore.pitch);
                player.xRotO = restore.pitch;
            }
            return;
        }
        pendingRestore = null;
        startClientFollowing(player, car, restore.local, restore.token);
        float worldYaw = wrapDegrees((float) Math.toDegrees(car.currFrame.yawRadians()) + restore.localYaw);
        player.setYRot(worldYaw);
        player.yRotO = player.yHeadRot = player.yHeadRotO = worldYaw;
        player.setXRot(restore.pitch);
        player.xRotO = restore.pitch;
    }

    /** Verbatim {@code MixinCarriageLocalPlayer.hexie$sendResolvedMovement}. */
    private static void flushLocalSync(LocalPlayer player) {
        Runnable vanillaMovement = deferredVanillaMovePacket;
        deferredVanillaMovePacket = null;
        if (Minecraft.getInstance().player != player) return;

        PlacementReport placement = placementReport;
        placementReport = null;
        long ackToken = 0L;
        if (placement != null) {
            ackToken = placement.token;
            if (ackToken != 0L) {
                HexieCore.network().sendToServer(
                        CarriagePlayerProtocol.PLAYER_RESTORE_ACK_C2S,
                        CarriagePlayerProtocol.encodeRestoreAck(new RestoreAckC2S(ackToken)));
            }
            sentCarriageId = placement.carriageId;
            sentLocal = null;
        }
        if (player.isPassenger()) {
            forgetSentSupport();
            return;
        }
        if (pendingRestore != null) {
            // Do not send stale vanilla world packets while waiting for login restore body bake.
            return;
        }
        ActiveCarriage car = carriage(player);
        // Never publish the fallback contact or send a spurious world-space exit.
        if (localStanding != null && localStanding.missingTicks > 0) return;
        if (car == null) {
            if (sentCarriageId != null) {
                HexieCore.network().sendToServer(
                        CarriagePlayerProtocol.PLAYER_RELATIVE_MOVE_C2S,
                        CarriagePlayerProtocol.encodeMove(new RelativeMoveC2S(
                                false, sentCarriageId, toVec(player.position()),
                                player.getYRot(), player.getXRot(), player.onGround(), Vec.ZERO, ackToken)));
                forgetSentSupport();
            } else if (vanillaMovement != null) {
                vanillaMovement.run();
            }
            return;
        }
        Standing s = localStanding;
        Vec local = s.local;
        boolean grounded = player.onGround()
                && car.volume.hasFloor(toVec(player.position()), player.getBbWidth(), car.currFrame, SCRATCH);
        float localYaw = wrapDegrees(player.getYRot() - (float) Math.toDegrees(car.currFrame.yawRadians()));
        float pitch = player.getXRot();
        boolean changedCar = sentLocal == null || !car.carriageId.equals(sentCarriageId);
        if (!changedCar && vanillaMovement == null && ackToken == 0L
                && local.subtract(sentLocal).lengthSquared() <= 1.0e-8
                && localYaw == sentYaw && pitch == sentPitch && grounded == sentGround) {
            return;
        }
        Vec localDelta = changedCar ? Vec.ZERO : local.subtract(sentLocal);
        HexieCore.network().sendToServer(
                CarriagePlayerProtocol.PLAYER_RELATIVE_MOVE_C2S,
                CarriagePlayerProtocol.encodeMove(new RelativeMoveC2S(
                        true, car.carriageId, local, localYaw, pitch, grounded, localDelta, ackToken)));
        sentCarriageId = car.carriageId;
        sentLocal = local;
        sentYaw = localYaw;
        sentPitch = pitch;
        sentGround = grounded;
    }

    private static void forgetSentSupport() {
        sentCarriageId = null;
        sentLocal = null;
    }

    private static void placeFromLocal(LocalPlayer player, Standing standing, Vec world) {
        standing.placingFromLocal = true;
        try {
            player.setPos(world.x(), world.y(), world.z());
        } finally {
            standing.placingFromLocal = false;
        }
    }

    // =========================================================================
    // Remote Player Sync (Verbatim CarriageClientPlacement)
    // =========================================================================

    private static void handleRelativeStateS2C(RelativeStateS2C msg) {
        Minecraft mc = Minecraft.getInstance();
        // Owner login-restore packets are exclusively targeted to the local player and may arrive
        // before mc.player finishes spawning on dedicated servers — never route them to PENDING_REMOTES.
        if (msg.restore() || (mc.player != null && msg.playerId().equals(mc.player.getUUID()))) {
            if (msg.restore()) {
                if (msg.attached()) {
                    pendingRestore = new PendingRestore(
                            msg.carriageId(), msg.position(), msg.yaw(), msg.pitch(), msg.restoreToken());
                } else {
                    pendingRestore = null;
                    localStanding = null;
                }
            }
            return;
        }
        if (mc.level != null && applyRemote(mc.level, msg)) {
            PENDING_REMOTES.remove(msg.playerId());
        } else {
            PENDING_REMOTES.put(msg.playerId(), msg);
        }
    }

    private static void resolvePendingRemotes(ClientLevel level) {
        if (PENDING_REMOTES.isEmpty()) return;
        PENDING_REMOTES.entrySet().removeIf(entry -> applyRemote(level, entry.getValue()));
    }

    private static boolean applyRemote(ClientLevel level, RelativeStateS2C msg) {
        if (!(level.getPlayerByUUID(msg.playerId()) instanceof RemotePlayer rp)) return false;
        if (!msg.attached()) {
            REMOTE_PLAYERS.remove(msg.playerId());
            if (!rp.isPassenger()) {
                rp.lerpTo(msg.position().x(), msg.position().y(), msg.position().z(),
                        msg.yaw(), msg.pitch(), RemotePlayerInterpolation.SAMPLE_INTERVAL);
            }
            return true;
        }
        if (rp.isPassenger()) {
            REMOTE_PLAYERS.remove(msg.playerId());
            return false;
        }
        Optional<SupportFrame> frameOpt = NeoForgeConsistClientBridge.currentSupportFrame(msg.carriageId());
        if (frameOpt.isEmpty()) return false;
        SupportFrame currFrame = frameOpt.get();
        RemoteStanding existing = REMOTE_PLAYERS.get(msg.playerId());
        if (existing == null || !existing.carriageId.equals(msg.carriageId())) {
            Vec start = msg.position();
            long startTick = msg.sampleTick();
            if (existing != null) {
                Optional<SupportFrame> prevFrameOpt = NeoForgeConsistClientBridge.currentSupportFrame(existing.carriageId);
                if (prevFrameOpt.isPresent()) {
                    start = currFrame.local(prevFrameOpt.get().world(existing.local));
                    startTick = msg.sampleTick() - RemotePlayerInterpolation.SAMPLE_INTERVAL;
                }
            }
            existing = new RemoteStanding(msg.carriageId(), currFrame, start, msg.yaw(), msg.pitch(), startTick);
            REMOTE_PLAYERS.put(msg.playerId(), existing);
            Vec world = currFrame.world(start);
            rp.setPos(world.x(), world.y(), world.z());
        }
        existing.localYaw = msg.yaw();
        existing.pitch = msg.pitch();
        existing.interp.accept(msg.position(), msg.sampleTick());
        return true;
    }

    private static void placeRemotePlayers(ClientLevel level) {
        if (REMOTE_PLAYERS.isEmpty()) return;
        Iterator<Map.Entry<UUID, RemoteStanding>> it = REMOTE_PLAYERS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            UUID pid = entry.getKey();
            RemoteStanding rs = entry.getValue();
            if (!(level.getPlayerByUUID(pid) instanceof RemotePlayer rp) || rp.isRemoved() || !eligible(rp)) {
                it.remove();
                continue;
            }
            Optional<SupportFrame> frameOpt = NeoForgeConsistClientBridge.currentSupportFrame(rs.carriageId);
            if (frameOpt.isEmpty()) {
                if (++rs.missingTicks > SUPPORT_GRACE_TICKS || !knownCarriage(rs.carriageId)) it.remove();
                continue;
            }
            rs.missingTicks = 0;
            SupportFrame currFrame = frameOpt.get();
            rs.frame = currFrame;
            Vec world = currFrame.world(rs.local);
            rp.setPos(world.x(), world.y(), world.z());
            float worldYaw = wrapDegrees((float) Math.toDegrees(currFrame.yawRadians()) + rs.localYaw);
            rp.setYRot(worldYaw);
            rp.yHeadRot = worldYaw;
            rp.setXRot(rs.pitch);
        }
    }

    // =========================================================================
    // Unmoved Entity Sweep & Static Head Shell Collision
    // =========================================================================

    private static void resolveUnmovedCarriageEntities(ClientLevel level, LocalPlayer local) {
        if (ACTIVE_CARRIAGES.isEmpty() || PRE_ENTITIES.isEmpty()) return;
        for (Entity e : PRE_ENTITIES.values()) {
            if (e == null || e.isRemoved() || e.level() != level || RESOLVED_IN_MOVE.contains(e.getId()) || !isCandidate(e)) {
                continue;
            }
            boolean isLocal = e == local;
            double colW = e instanceof Player ? effectivePlayerCarriageWidth(e.getBbWidth()) : e.getBbWidth();
            double colH = e instanceof Player ? effectivePlayerCarriageHeight(e.getBbHeight()) : e.getBbHeight();
            boolean preGround = PRE_GROUND.getOrDefault(e.getId(), e.onGround());
            Vec curr = toVec(e.position());
            Vec start = PRE_POS.getOrDefault(e.getId(), curr);
            Vec target = curr;
            Vec vel = toVec(e.getDeltaMovement());
            boolean anyCollided = false;
            boolean landed = false;
            boolean hitWall = false;
            ActiveCarriage owned = isLocal ? attachedCarriage(local) : null;
            UUID ownedId = owned != null ? owned.carriageId : null;
            List<ActiveCarriage> floorCandidates = null;

            AABB query = null;
            for (ActiveCarriage car : ACTIVE_CARRIAGES.values()) {
                if (query == null) query = entityQueryAabb(start, target, colW, colH, e.maxUpStep());
                if (!AabbCollisionSolver.intersects(query, car.queryWorldAabb)) continue;
                boolean carriedByThis = car.carriageId.equals(ownedId);
                var step = resolveAgainstSingleCarriage(car, carriedByThis ? null : owned, start, target, colW, colH,
                        carriedByThis, preGround || landed, e.maxUpStep(), isLocal && owned == null, false);
                if (step.collided()) {
                    anyCollided = true;
                    target = start.add(step.resolvedWorldMovement());
                    query = null;
                    landed |= step.landedOnFloor();
                    hitWall |= step.horizontalCollision();
                    vel = projectVelocity(vel, step.landedOnFloor(), step.hitCeiling(),
                            step.horizontalCollision(), step.contactWorldNormal());
                    if (isLocal && !carriedByThis && step.landedOnFloor()) {
                        if (floorCandidates == null) floorCandidates = new ArrayList<>(2);
                        floorCandidates.add(car);
                    }
                }
            }
            if (anyCollided) {
                if (isLocal) target = clipExtraPush(local, curr, target, Vec3.ZERO);
                e.setPos(target.x(), target.y(), target.z());
                e.setDeltaMovement(vel.x(), vel.y(), vel.z());
                if (landed) {
                    e.setOnGround(true);
                    e.resetFallDistance();
                    GROUNDED_ON_CARRIAGE.add(e.getId());
                }
                if (hitWall) e.horizontalCollision = true;
            }
            if (isLocal) transferToFloor(local, floorCandidates);
        }
    }

    /** Reuse the local player's swept search for the following walk and any contact correction. */
    static List<AABB> staticShellBoxes(ClientLevel level, AABB query, double margin) {
        if (STATIC_SHELL_PROVIDERS.isEmpty()) return List.of();
        AABB prior = shellQuery;
        if (prior != null && query.minX() >= prior.minX() && query.maxX() <= prior.maxX()
                && query.minY() >= prior.minY() && query.maxY() <= prior.maxY()
                && query.minZ() >= prior.minZ() && query.maxZ() <= prior.maxZ()) return shellBoxes;
        AABB search = margin > 0 ? AabbCollisionSolver.inflate(query, margin) : query;
        List<AABB> found = null;
        for (StaticShellProvider provider : STATIC_SHELL_PROVIDERS) {
            List<AABB> boxes = provider.collectWorldBoxes(level, search);
            if (boxes == null || boxes.isEmpty()) continue;
            if (found == null) found = new ArrayList<>(boxes.size());
            for (AABB b : boxes) if (b != null) found.add(b);
        }
        shellQuery = search;
        shellBoxes = found == null ? List.of() : found;
        return shellBoxes;
    }

    private static StaticShellStep resolveStaticHeadShellDelta(ClientLevel level, Entity e, Vec start, Vec target) {
        if (STATIC_SHELL_PROVIDERS.isEmpty() || e.isSpectator()) {
            return new StaticShellStep(target, false, null, false, false, Vec.ZERO);
        }
        double effW = e instanceof Player ? effectivePlayerCarriageWidth(e.getBbWidth()) : e.getBbWidth();
        double effH = e instanceof Player ? effectivePlayerCarriageHeight(e.getBbHeight()) : e.getBbHeight();
        double hw = effW * 0.5, h = effH, pad = CarriageEntityCollision.BROAD_PHASE_MARGIN + e.maxUpStep();
        AABB query = new AABB(
                Math.min(start.x(), target.x()) - hw - pad, Math.min(start.y(), target.y()) - pad, Math.min(start.z(), target.z()) - hw - pad,
                Math.max(start.x(), target.x()) + hw + pad, Math.max(start.y(), target.y()) + h + pad, Math.max(start.z(), target.z()) + hw + pad);
        List<AABB> collectedBoxes = staticShellBoxes(level, query, 0);
        if (collectedBoxes.isEmpty()) {
            return new StaticShellStep(target, false, null, false, false, Vec.ZERO);
        }
        long sig = 17L;
        for (AABB b : collectedBoxes) {
            sig = sig * 31L + Double.doubleToLongBits(b.min().x());
            sig = sig * 31L + Double.doubleToLongBits(b.min().y());
            sig = sig * 31L + Double.doubleToLongBits(b.min().z());
            sig = sig * 31L + Double.doubleToLongBits(b.max().x());
            sig = sig * 31L + Double.doubleToLongBits(b.max().y());
            sig = sig * 31L + Double.doubleToLongBits(b.max().z());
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
        var res = CarriageEntityCollision.resolveAgainstVolume(boundsFromFeet(start, effW, h),
                target.subtract(start), SupportFrame.IDENTITY, SupportFrame.IDENTITY, vol,
                false, PRE_GROUND.getOrDefault(e.getId(), e.onGround()), e.maxUpStep(), STATIC_SCRATCH);
        if (!res.collided()) {
            return new StaticShellStep(target, false, null, false, false, Vec.ZERO);
        }
        return new StaticShellStep(start.add(res.resolvedWorldMovement()), true, res.landedOnFloor() ? vol : null, res.hitCeiling(),
                res.horizontalCollision(), res.contactWorldNormal());
    }

    private static void resolveStaticHeadShells(ClientLevel level, LocalPlayer p) {
        if (STATIC_SHELL_PROVIDERS.isEmpty() || !isCandidate(p) || p.isSpectator()) return;
        Vec curr = toVec(p.position()), start = PRE_POS.getOrDefault(p.getId(), curr);
        StaticShellStep res = resolveStaticHeadShellDelta(level, p, start, curr);
        if (!res.collided()) return;
        Vec fin = clipExtraPush(p, curr, res.targetPos(), Vec3.ZERO);
        p.setPos(fin.x(), fin.y(), fin.z());
        Vec v = projectVelocity(toVec(p.getDeltaMovement()), res.landedOnFloor(), res.hitCeiling(),
                res.horizontalCollision(), res.contactWorldNormal());
        p.setDeltaMovement(v.x(), v.y(), v.z());
        if (res.horizontalCollision()) p.horizontalCollision = true;
        if (res.landedOnFloor()) {
            if (res.supports(p) && !supportedByCarriage(attachedCarriage(p))) localStanding = null;
            p.setOnGround(true);
            p.resetFallDistance();
            GROUNDED_ON_CARRIAGE.add(p.getId());
        }
    }

    // =========================================================================
    // Collision & World Helpers
    // =========================================================================

    private static CarriageEntityCollision.Resolution resolveAgainstSingleCarriage(
            ActiveCarriage car, ActiveCarriage carrierRef, Vec start, Vec target, double colW, double colH,
            boolean carriedByThis, boolean onGround, double maxUpStep, boolean exteriorPlayer, boolean replay) {
        if (replay) carrierRef = null;
        return CarriageEntityCollision.resolveAgainstVolume(
                boundsFromFeet(start, colW, colH),
                target.subtract(start),
                replay ? car.currFrame : car.prevFrame,
                car.currFrame,
                carrierRef != null ? carrierRef.prevFrame : null,
                carrierRef != null ? carrierRef.currFrame : null,
                car.volume,
                carriedByThis,
                onGround,
                maxUpStep,
                SCRATCH,
                exteriorPlayer);
    }

    /** A moving wall or ceiling can push beyond the motion already clipped by vanilla.
     * Avoid a second world query for the normal case of just shortening gravity or walking. */
    private static Vec clipExtraPush(LocalPlayer player, Vec start, Vec target, Vec3 allowed) {
        double x = target.x() - start.x(), y = target.y() - start.y(), z = target.z() - start.z();
        boolean sameX = Math.abs(x - allowed.x) <= AabbCollisionSolver.EPSILON;
        boolean sameZ = Math.abs(z - allowed.z) <= AabbCollisionSolver.EPSILON;
        if (sameX && sameZ && (Math.abs(y - allowed.y) <= AabbCollisionSolver.EPSILON
                || (allowed.y < 0 && within(y, allowed.y)))) return target;
        // Preserve a successful step over a static shell or a world block. A straight diagonal
        // recheck would collide with the very riser that the step just cleared.
        if (y > AabbCollisionSolver.EPSILON && (x != 0 || z != 0)) {
            Vec lifted = start.add(WORLD_COLLISION.clip(player, start, new Vec(0, y, 0)));
            return lifted.add(WORLD_COLLISION.clip(player, lifted, new Vec(x, 0, z)));
        }
        Vec motion = new Vec(x, y, z);
        Vec clipped = WORLD_COLLISION.clip(player, start, motion);
        return clipped == motion ? target : start.add(clipped);
    }

    private static boolean within(double value, double allowed) {
        return value >= Math.min(0, allowed) - AabbCollisionSolver.EPSILON
                && value <= Math.max(0, allowed) + AabbCollisionSolver.EPSILON;
    }

    private static boolean hasFloorAt(Vec feetWorld, double width) {
        if (localStanding != null && localStanding.missingTicks > 0
                && localStanding.support.volume.hasFloor(feetWorld, width, localStanding.frame, SCRATCH)) return true;
        for (ActiveCarriage car : ACTIVE_CARRIAGES.values()) {
            AABB q = car.queryWorldAabb;
            if (feetWorld.x() < q.minX() || feetWorld.x() > q.maxX()
                    || feetWorld.y() < q.minY() || feetWorld.y() > q.maxY()
                    || feetWorld.z() < q.minZ() || feetWorld.z() > q.maxZ()) {
                continue;
            }
            if (car.volume.hasFloor(feetWorld, width, car.currFrame, SCRATCH)) {
                return true;
            }
        }
        return false;
    }

    private static UUID findClimbableCarriage(AABB worldBox) {
        for (ActiveCarriage car : ACTIVE_CARRIAGES.values()) {
            if (!car.volume.hasClimbableCells()) continue;
            if (!AabbCollisionSolver.intersects(worldBox, car.queryWorldAabb)) continue;
            AABB localBox = ConvexShape.OrientedBox.fromWorldAabbInFrame(worldBox, car.currFrame).localBounds();
            if (car.volume.isClimbable(localBox)) {
                return car.carriageId;
            }
        }
        return null;
    }

    private static boolean hasWorldFloor(Player player) {
        return hasWorldFloor(player, 0, 0, WORLD_FLOOR_DEPTH);
    }

    private static boolean hasWorldFloor(Player player, double dx, double dz, double depth) {
        var box = player.getBoundingBox();
        var feet = new net.minecraft.world.phys.AABB(
                box.minX + dx, box.minY - depth, box.minZ + dz, box.maxX + dx, box.minY, box.maxZ + dz);
        return player.level().findSupportingBlock(player, feet).isPresent();
    }

    private static boolean eligible(Player player) {
        return player != null && player.isAlive() && !player.isRemoved()
                && !player.isSpectator() && !player.isPassenger()
                && !player.getAbilities().flying && !player.isFallFlying();
    }

    private static void refreshActiveCarriages() {
        var poses = NeoForgeConsistClientBridge.allCurrentPoses();
        if (poses.isEmpty()) {
            ACTIVE_CARRIAGES.clear();
            return;
        }
        Map<UUID, ActiveCarriage> next = new LinkedHashMap<>(poses.size());
        for (ClientCarriagePose pose : poses) {
            UUID cid = pose.carriageId();
            var volOpt = NeoForgeConsistClientBridge.collisionVolume(cid);
            var currOpt = NeoForgeConsistClientBridge.currentSupportFrame(cid);
            if (volOpt.isEmpty() || currOpt.isEmpty()) continue;
            CarriageCollisionVolume vol = volOpt.get();
            if (vol.isEmpty() || vol.localEnvelope() == null) continue;
            SupportFrame curr = currOpt.get();
            SupportFrame prev = NeoForgeConsistClientBridge.previousSupportFrame(cid).orElse(curr);
            ActiveCarriage cached = ACTIVE_CARRIAGES.get(cid);
            if (cached != null && cached.prevFrame == prev && cached.currFrame == curr && cached.volume == vol) {
                next.put(cid, cached);
            } else {
                next.put(cid, new ActiveCarriage(cid, prev, curr, vol));
            }
        }
        ACTIVE_CARRIAGES.clear();
        ACTIVE_CARRIAGES.putAll(next);
    }

    private static boolean isNearAnyActiveCarriage(double x, double y, double z, double margin) {
        for (ActiveCarriage car : ACTIVE_CARRIAGES.values()) {
            AABB q = car.queryWorldAabb;
            if (x >= q.minX() - margin && x <= q.maxX() + margin
                    && y >= q.minY() - margin && y <= q.maxY() + margin
                    && z >= q.minZ() - margin && z <= q.maxZ() + margin) {
                return true;
            }
        }
        return false;
    }

    private static boolean intersectsAnyActiveCarriage(Entity e) {
        net.minecraft.world.phys.AABB eb = e.getBoundingBox();
        for (ActiveCarriage car : ACTIVE_CARRIAGES.values()) {
            AABB qa = car.queryWorldAabb;
            if (eb.maxX > qa.minX() && eb.minX < qa.maxX()
                    && eb.maxY > qa.minY() && eb.minY < qa.maxY()
                    && eb.maxZ > qa.minZ() && eb.minZ < qa.maxZ()) {
                return true;
            }
        }
        return false;
    }

    private static List<net.minecraft.world.phys.AABB> computeNearbyCarriageClusters(double px, double py, double pz) {
        if (ACTIVE_CARRIAGES.isEmpty()) return List.of();
        List<net.minecraft.world.phys.AABB> clusters = null;
        final double mergeGap = 6.0;
        for (ActiveCarriage car : ACTIVE_CARRIAGES.values()) {
            double dx = car.worldCenter.x() - px;
            double dy = car.worldCenter.y() - py;
            double dz = car.worldCenter.z() - pz;
            double maxRange = car.radius + 48.0;
            if (dx * dx + dy * dy + dz * dz > maxRange * maxRange) continue;
            AABB qa = car.queryWorldAabb;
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

    private static AABB boundsFromFeet(Vec feet, double width, double height) {
        double hw = width * 0.5;
        return new AABB(feet.x() - hw, feet.y(), feet.z() - hw, feet.x() + hw, feet.y() + height, feet.z() + hw);
    }

    private static AABB entityQueryAabb(Vec start, Vec target, double width, double height, double stepUp) {
        double hw = width * 0.5 + 0.25;
        return new AABB(
                Math.min(start.x(), target.x()) - hw,
                Math.min(start.y(), target.y()) - 0.25,
                Math.min(start.z(), target.z()) - hw,
                Math.max(start.x(), target.x()) + hw,
                Math.max(start.y(), target.y()) + height + stepUp + 0.25,
                Math.max(start.z(), target.z()) + hw);
    }

    private static Vec projectVelocity(Vec vel, boolean landed, boolean ceiling, boolean horiz, Vec normal) {
        double vx = vel.x(), vy = vel.y(), vz = vel.z();
        if ((landed && vy < 0.0) || (ceiling && vy > 0.0)) vy = 0.0;
        if (horiz && normal != null && normal.lengthSquared() > 1.0e-6) {
            double into = vx * normal.x() + vy * normal.y() + vz * normal.z();
            if (into < 0.0) {
                vx -= normal.x() * into;
                vy -= normal.y() * into;
                vz -= normal.z() * into;
            }
        }
        return new Vec(vx, vy, vz);
    }

    private static double shrinkStep(double value) {
        if (Math.abs(value) <= CROUCH_EDGE_STEP) return 0.0;
        return value > 0.0 ? value - CROUCH_EDGE_STEP : value + CROUCH_EDGE_STEP;
    }

    private static boolean isCandidate(Entity e) {
        return !e.isRemoved() && !e.isPassenger() && !e.noPhysics && !(e instanceof RemotePlayer);
    }

    private static Vec lerpVec(Vec a, Vec b, double t) {
        return new Vec(
                a.x() + (b.x() - a.x()) * t,
                a.y() + (b.y() - a.y()) * t,
                a.z() + (b.z() - a.z()) * t);
    }

    private static float wrapDegrees(float deg) {
        float w = deg % 360.0f;
        if (w >= 180.0f) w -= 360.0f;
        if (w < -180.0f) w += 360.0f;
        return w;
    }

    private static double dot(Vec a, Vec b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    private static Vec toVec(Vec3 v) { return new Vec(v.x, v.y, v.z); }
    private static Vec3 toVec3(Vec v) { return new Vec3(v.x(), v.y(), v.z()); }
    private static AABB toHexieAabb(net.minecraft.world.phys.AABB b) { return new AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ); }
}
