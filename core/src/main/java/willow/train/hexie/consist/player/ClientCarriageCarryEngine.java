package willow.train.hexie.consist.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import willow.train.hexie.base.collision.CarriageCollisionVolume;
import willow.train.hexie.base.collision.CarriageEntityCollision;
import willow.train.hexie.base.collision.ConvexShape;
import willow.train.hexie.base.collision.PlayerCarrySolver;
import willow.train.hexie.base.collision.RemotePlayerInterpolation;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.RelativeMoveC2S;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.RelativeStateS2C;

/**
 * Pure-Java client-side carriage carrying, pure-client SAT entity collision/ladder resolution,
 * login restore handoff, seat dismount takeover, crouch-edge protection, carriage-local
 * walk-delta accumulation, C2S relative sync deduplication, and remote-player playback engine.
 *
 * <p>Faithfully preserves original HeXie's {@code CarriagePlayerSupport},
 * {@code CarriageClientPlacement}, {@code CarriageStandingClient}, and
 * {@code MixinCarriageLocalPlayer} state machines using zero Minecraft/NeoForge/JOML types.
 */
public final class ClientCarriageCarryEngine {
    /** Ticks to wait for both carriage pose and baked collision volume during login restore before aborting. */
    public static final int RESTORE_TIMEOUT_TICKS = 120;
    /** Grace window (ticks) to hold remote tracking before remote player entity spawns on the client. */
    public static final int REMOTE_MISSING_GRACE_TICKS = 100;
    /** Squared local-position dirty threshold ({@code MixinCarriageLocalPlayer}: {@code 1e-8}). */
    public static final double LOCAL_DIRTY_EPSILON_SQ = 1.0e-8;
    /** Local yaw / pitch dirty threshold in degrees. */
    public static final float ANGLE_DIRTY_EPSILON_DEG = 0.05f;
    /** Maximum idle ticks between keepalive {@link RelativeMoveC2S} heartbeats while attached. */
    public static final int IDLE_HEARTBEAT_TICKS = 20;
    /** Step increment for carriage-local crouch-edge backoff (matches vanilla {@code 0.05}). */
    public static final double CROUCH_EDGE_STEP = 0.05;
    /** Default downward floor probe depth for crouch-edge protection (matches player {@code maxUpStep = 0.6}). */
    public static final double DEFAULT_CROUCH_STEP_DOWN = 0.6;
    /** Vanilla remote-player world-space lerp step count on detach ({@code CarriageClientPlacement}). */
    public static final int REMOTE_DETACH_LERP_STEPS = 3;
    /** Airborne jump retention envelope margins around carriage local bounds (meters). */
    public static final double ENVELOPE_MARGIN_XZ = 1.5;
    public static final double ENVELOPE_MARGIN_DOWN_Y = 1.0;
    public static final double ENVELOPE_MARGIN_UP_Y = 3.0;
    /** Native carriage-local ladder climb speeds and horizontal damping. */
    public static final double LADDER_CLIMB_SPEED = 0.2;
    public static final double LADDER_HOLD_VY = 0.08;
    public static final double LADDER_SLIDE_MIN_VY = -0.15;
    public static final double LADDER_HORIZ_DAMPING = 0.85;
    /** Vanilla {@code Entity.move} scaling factor for {@code walkDist}/{@code moveDist}. */
    public static final double WALK_DIST_SCALE = 0.6;
    /** Shrunk player-vs-carriage horizontal collision width scale ({@code 0.60 m -> 0.36 m}, 40% narrower). */
    public static final double PLAYER_CARRIAGE_WIDTH_SCALE = 0.60;
    /** Minimum clamped player-vs-carriage horizontal collision width (meters, safely above camera near plane). */
    public static final double PLAYER_CARRIAGE_MIN_WIDTH = 0.24;
    /** Shrunk player-vs-carriage top height scale ({@code 1.80 m -> 1.65 m}, {@code 1.50 m -> 1.375 m}; feet minY unchanged). */
    public static final double PLAYER_CARRIAGE_HEIGHT_SCALE = 1.65 / 1.80;
    /** Minimum clamped player-vs-carriage collision height (meters). */
    public static final double PLAYER_CARRIAGE_MIN_HEIGHT = 0.50;

    /** Computes the shrunk player-vs-carriage horizontal collision width while preserving vanilla bounds elsewhere. */
    public static double effectivePlayerCarriageWidth(double vanillaWidth) {
        double safe = Double.isFinite(vanillaWidth) && vanillaWidth > 0.0 ? vanillaWidth : 0.6;
        return Math.min(safe, Math.max(PLAYER_CARRIAGE_MIN_WIDTH, safe * PLAYER_CARRIAGE_WIDTH_SCALE));
    }

    /** Computes the shrunk player-vs-carriage collision height (top inset only; feet minY remains exact). */
    public static double effectivePlayerCarriageHeight(double vanillaHeight) {
        double safe = Double.isFinite(vanillaHeight) && vanillaHeight > 0.0 ? vanillaHeight : 1.8;
        return Math.min(safe, Math.max(PLAYER_CARRIAGE_MIN_HEIGHT, safe * PLAYER_CARRIAGE_HEIGHT_SCALE));
    }

    private static final double YAW_APPLY_EPS_DEG = 1.0e-5;
    private static final int MAX_CROUCH_BACKOFF_ITERS = 256;

    // =========================================================================
    // Public Value Records
    // =========================================================================

    /** Per-tick snapshot of an active carriage with BOTH pose frames, baked collision volume, and tight swept world AABB. */
    public record ActiveCarriageView(
            UUID carriageId,
            SupportFrame prevFrame,
            SupportFrame currFrame,
            CarriageCollisionVolume volume,
            Vec worldCenter,
            double radius,
            double speedMps,
            AABB sweptWorldAabb
    ) {
        public ActiveCarriageView {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(prevFrame, "prevFrame");
            Objects.requireNonNull(currFrame, "currFrame");
            Objects.requireNonNull(volume, "volume");
            Objects.requireNonNull(worldCenter, "worldCenter");
            Objects.requireNonNull(sweptWorldAabb, "sweptWorldAabb");
            if (!isFinite(worldCenter)) {
                throw new IllegalArgumentException("Non-finite worldCenter: " + worldCenter);
            }
            if (!Double.isFinite(radius) || radius < 0.0) {
                throw new IllegalArgumentException("Invalid radius: " + radius);
            }
            if (!Double.isFinite(speedMps)) {
                throw new IllegalArgumentException("Non-finite speedMps: " + speedMps);
            }
        }

        public static ActiveCarriageView of(
                UUID carriageId,
                SupportFrame prevFrame,
                SupportFrame currFrame,
                CarriageCollisionVolume volume,
                double speedMps) {
            Objects.requireNonNull(currFrame, "currFrame");
            Objects.requireNonNull(volume, "volume");
            SupportFrame safePrev = prevFrame == null ? currFrame : prevFrame;
            Vec center = currFrame.world(volume.localCenter());
            double rad = volume.boundingRadius();
            double safeSpeed = Double.isFinite(speedMps) ? speedMps : 0.0;
            AABB swept = computeSweptWorldAabb(safePrev, currFrame, volume, center, rad, safeSpeed);
            return new ActiveCarriageView(
                    carriageId,
                    safePrev,
                    currFrame,
                    volume,
                    center,
                    rad,
                    safeSpeed,
                    swept);
        }

        private static AABB computeSweptWorldAabb(
                SupportFrame prevFrame,
                SupportFrame currFrame,
                CarriageCollisionVolume volume,
                Vec center,
                double radius,
                double speedMps) {
            AABB env = volume.localEnvelope();
            if (env == null) {
                double pad = radius + Math.min(4.0, Math.abs(speedMps) * 0.06) + 2.0;
                return new AABB(
                        center.x() - pad, center.y() - pad, center.z() - pad,
                        center.x() + pad, center.y() + pad, center.z() + pad);
            }
            double cx = (env.minX() + env.maxX()) * 0.5;
            double cy = (env.minY() + env.maxY()) * 0.5;
            double cz = (env.minZ() + env.maxZ()) * 0.5;
            double hx = (env.maxX() - env.minX()) * 0.5;
            double hy = (env.maxY() - env.minY()) * 0.5;
            double hz = (env.maxZ() - env.minZ()) * 0.5;

            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            int frames = (prevFrame == currFrame) ? 1 : 2;
            for (int f = 0; f < frames; f++) {
                SupportFrame frame = (f == 0) ? currFrame : prevFrame;
                Vec o = frame.origin(), ax = frame.x(), ay = frame.y(), az = frame.z();
                double wcx = o.x() + ax.x() * cx + ay.x() * cy + az.x() * cz;
                double wcy = o.y() + ax.y() * cx + ay.y() * cy + az.y() * cz;
                double wcz = o.z() + ax.z() * cx + ay.z() * cy + az.z() * cz;
                double ex = Math.abs(ax.x()) * hx + Math.abs(ay.x()) * hy + Math.abs(az.x()) * hz;
                double ey = Math.abs(ax.y()) * hx + Math.abs(ay.y()) * hy + Math.abs(az.y()) * hz;
                double ez = Math.abs(ax.z()) * hx + Math.abs(ay.z()) * hy + Math.abs(az.z()) * hz;
                if (wcx - ex < minX) minX = wcx - ex;
                if (wcy - ey < minY) minY = wcy - ey;
                if (wcz - ez < minZ) minZ = wcz - ez;
                if (wcx + ex > maxX) maxX = wcx + ex;
                if (wcy + ey > maxY) maxY = wcy + ey;
                if (wcz + ez > maxZ) maxZ = wcz + ez;
            }
            double margin = 2.5 + Math.min(4.0, Math.abs(speedMps) * 0.05);
            return new AABB(
                    minX - margin, minY - margin, minZ - margin,
                    maxX + margin, maxY + margin, maxZ + margin);
        }

        public boolean hasCollision() {
            return !volume.isEmpty() && volume.localEnvelope() != null;
        }

        /** Tight swept world AABB enclosing both previous and current carriage poses plus 1.75 m margin. */
        public AABB queryWorldAabb() {
            return sweptWorldAabb;
        }
    }

    /**
     * One-shot handoff marker ensuring login restore ({@code restoreToken != 0}) or seat exit
     * ({@code restoreToken == 0}) always emits its report even if detached on the same tick.
     */
    public record ClientPlacementReport(UUID carriageId, long restoreToken) {
        public ClientPlacementReport {
            Objects.requireNonNull(carriageId, "carriageId");
        }
    }

    /** Pure-Java snapshot of local player state supplied by the thin platform adapter. */
    public record LocalPlayerInput(
            UUID playerId,
            Vec worldPos,
            Vec velocity,
            AABB worldBounds,
            double width,
            double height,
            float worldYawDeg,
            float pitchDeg,
            boolean alive,
            boolean removed,
            boolean spectator,
            boolean passenger,
            UUID ridingCarriageId,
            boolean flying,
            boolean fallFlying,
            boolean onGround,
            boolean sneaking,
            boolean jumping,
            boolean pressingForward,
            boolean cameraControllingLook
    ) {
        public LocalPlayerInput {
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(worldPos, "worldPos");
            velocity = (velocity == null || !isFinite(velocity)) ? Vec.ZERO : velocity;
            double safeWidth = Double.isFinite(width) && width >= 0.0 ? width : 0.6;
            double safeHeight = Double.isFinite(height) && height >= 0.0 ? height : 1.8;
            width = safeWidth;
            height = safeHeight;
            worldBounds = worldBounds != null
                    ? worldBounds
                    : (isFinite(worldPos) ? boundsFromFeet(worldPos, safeWidth, safeHeight) : new AABB(Vec.ZERO, Vec.ZERO));
        }

        /** Verbatim {@code CarriagePlayerSupport.eligible} predicate. */
        public boolean isEligible() {
            return ClientCarriageCarryEngine.isEligible(alive, removed, spectator, passenger, flying, fallFlying);
        }

        public static AABB boundsFromFeet(Vec feet, double width, double height) {
            if (!isFinite(feet)) {
                return new AABB(Vec.ZERO, Vec.ZERO);
            }
            double halfW = Double.isFinite(width) && width > 0.0 ? width * 0.5 : 0.0;
            double h = Double.isFinite(height) && height > 0.0 ? height : 0.0;
            return new AABB(
                    feet.x() - halfW, feet.y(), feet.z() - halfW,
                    feet.x() + halfW, feet.y() + h, feet.z() + halfW);
        }
    }

    /** Actions to apply to the local player at the end of {@link #tickPre}. */
    public record TickPreResult(
            boolean teleported,
            boolean carried,
            boolean detached,
            Vec newWorldPos,
            Vec prevWorldAnchor,
            Vec newVelocity,
            boolean hasRotationOverride,
            float worldYawDeg,
            float pitchDeg,
            float deltaYawDeg,
            boolean applyBodyYawOnly,
            boolean setOnGround,
            boolean onGroundValue,
            boolean resetFallDistance,
            Vec postCarryWorldPos
    ) {
        public static TickPreResult noOp(Vec postCarryWorldPos) {
            return new TickPreResult(
                    false, false, false,
                    null, null, null,
                    false, 0.0f, 0.0f,
                    0.0f, false,
                    false, false, false,
                    postCarryWorldPos);
        }
    }

    /** Pure-Java per-entity input for post-tick pure-client SAT collision and native ladder checks. */
    public record EntityStepInput(
            boolean isLocalPlayer,
            boolean isLiving,
            Vec preTickWorldPos,
            Vec postTickWorldPos,
            Vec currentVelocity,
            double width,
            double height,
            boolean preTickOnGround,
            boolean currentHorizontalCollision,
            double maxUpStep,
            boolean jumping,
            boolean sneaking,
            boolean pressingForward
    ) {
        public EntityStepInput {
            Objects.requireNonNull(preTickWorldPos, "preTickWorldPos");
            Objects.requireNonNull(postTickWorldPos, "postTickWorldPos");
            currentVelocity = currentVelocity == null ? Vec.ZERO : currentVelocity;
        }
    }

    /** Resolved movement, velocity, ground, and climbable flags for one entity after SAT collision. */
    public record EntityStepResult(
            boolean collided,
            Vec finalWorldPos,
            Vec newVelocity,
            boolean landedOnFloor,
            boolean hitCeiling,
            boolean horizontalCollision,
            boolean resetFallDistance,
            boolean onClimbable,
            UUID landedCarriageId,
            UUID climbCarriageId
    ) {}

    /** Result of post-collision local sync evaluation ({@link #tickPostSync}). */
    public record SyncFlushResult(
            Optional<RelativeMoveC2S> packetToSend,
            boolean sendDeferredVanillaPacket,
            long acknowledgedRestoreToken,
            Vec renderPrevWorldAnchor,
            Vec localWalkDelta,
            double localHorizontalWalkDistance
    ) {}

    /** World-space detach handoff for a remote player leaving carriage support. */
    public record RemoteDetachAction(
            UUID playerId,
            Vec worldPos,
            float worldYawDeg,
            float pitchDeg,
            int lerpSteps
    ) {
        public RemoteDetachAction {
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(worldPos, "worldPos");
        }
    }

    /** Result of handling an incoming {@link RelativeStateS2C} packet. */
    public record S2CHandleResult(
            boolean handledForLocalPlayer,
            Optional<RemoteDetachAction> remoteDetach
    ) {
        public S2CHandleResult {
            remoteDetach = remoteDetach == null ? Optional.empty() : remoteDetach;
        }
    }

    /** Minimal client-side presence snapshot for a tracked remote player entity. */
    public record RemoteEntityState(boolean present, boolean removed, boolean passenger) {
        public static final RemoteEntityState MISSING = new RemoteEntityState(false, false, false);
    }

    /** Computed world pose and local walk delta for one attached remote player on the current tick. */
    public record RemotePlacement(
            UUID playerId,
            UUID carriageId,
            Vec prevWorldPos,
            Vec currWorldPos,
            float prevWorldYawDeg,
            float currWorldYawDeg,
            float pitchDeg,
            Vec localWalkDelta
    ) {}

    // =========================================================================
    // Internal State Records
    // =========================================================================

    private record PendingRestore(
            UUID carriageId,
            Vec localPos,
            float localYawDeg,
            float pitchDeg,
            long token,
            int waitTicks
    ) {}

    private record PendingDismount(
            UUID playerId,
            UUID carriageId,
            Vec localFeet
    ) {}

    private static final class RemoteTrack {
        final UUID carriageId;
        final RemotePlayerInterpolation interp;
        Vec prevLocal;
        Vec currLocal;
        float localYawDeg;
        float pitchDeg;
        int missingTicks;

        RemoteTrack(UUID carriageId, Vec startLocal, long sampleTick, float localYawDeg, float pitchDeg) {
            this.carriageId = carriageId;
            this.interp = new RemotePlayerInterpolation(startLocal, sampleTick);
            this.prevLocal = startLocal;
            this.currLocal = startLocal;
            this.localYawDeg = localYawDeg;
            this.pitchDeg = pitchDeg;
            this.missingTicks = 0;
        }
    }

    // =========================================================================
    // Engine Fields (Client-Thread Isolated; Zero Class Locks)
    // =========================================================================

    private final CarriageCollisionVolume.QueryScratch queryScratch = new CarriageCollisionVolume.QueryScratch();
    private final List<Vec> scratchHorizNormals = new ArrayList<>(4);
    private final List<ActiveCarriageView> activeCarriages = new ArrayList<>(16);
    private final Map<UUID, ActiveCarriageView> activeById = new HashMap<>(16);

    // Local player standing/carry state
    private UUID carriedCarriageId;
    private SupportFrame carriedPrevFrame;
    private SupportFrame carriedFrame;
    private Vec carriedLocalPos;
    private Vec carriedPrevLocalPos;
    private Vec localPostCarryWorldPos;
    private boolean placedThisTick;
    private boolean placingFromLocal;
    private boolean localGroundedOnCarriage;
    private boolean localOnClimbable;
    private Vec lastLocalWalkDelta = Vec.ZERO;
    private double accumulatedLocalWalkDistance;

    // Login restore, seat dismount, placement handoff & teleport epoch
    private PendingRestore pendingRestore;
    private PendingDismount pendingDismount;
    private ClientPlacementReport pendingPlacementReport;
    private long pendingRestoreAckToken;
    private long movementEpoch;
    private long sentMovementEpoch;

    // Last-sent C2S deduplication state
    private UUID lastSentCarriageId;
    private Vec lastSentLocal;
    private float lastSentYawDeg;
    private float lastSentPitchDeg;
    private boolean lastSentOnGround;
    private int idleHeartbeatTicks;

    // Remote players attached to carriages
    private final Map<UUID, RemoteTrack> remoteTracks = new ConcurrentHashMap<>();

    public ClientCarriageCarryEngine() {}

    // =========================================================================
    // Eligibility & Lifecycle State Queries / Mutators
    // =========================================================================

    /** Verbatim {@code CarriagePlayerSupport.eligible} check. */
    public static boolean isEligible(
            boolean alive,
            boolean removed,
            boolean spectator,
            boolean passenger,
            boolean flying,
            boolean fallFlying) {
        return alive && !removed && !spectator && !passenger && !flying && !fallFlying;
    }

    public boolean isLocalAttachedOrPending() {
        return carriedCarriageId != null || pendingRestore != null || pendingDismount != null;
    }

    public boolean isLocalCarried() {
        return carriedCarriageId != null;
    }

    public Optional<UUID> localCarriageId() {
        return Optional.ofNullable(carriedCarriageId);
    }

    public Optional<Vec> localPosition() {
        return Optional.ofNullable(carriedLocalPos);
    }

    public Optional<Vec> previousLocalPosition() {
        return Optional.ofNullable(carriedPrevLocalPos);
    }

    public Optional<SupportFrame> localFrame() {
        return Optional.ofNullable(carriedFrame);
    }

    public Optional<SupportFrame> previousLocalFrame() {
        return Optional.ofNullable(carriedPrevFrame);
    }

    public Optional<Vec> localPostCarryWorldPos() {
        return Optional.ofNullable(localPostCarryWorldPos);
    }

    public boolean isLocalGroundedOnCarriage() {
        return carriedCarriageId != null && localGroundedOnCarriage;
    }

    public boolean isLocalOnClimbable() {
        return localOnClimbable;
    }

    public boolean hasFloorAt(Vec feetWorld, double entityWidth) {
        if (feetWorld == null || !isFinite(feetWorld) || activeCarriages.isEmpty()) {
            return false;
        }
        double safeWidth = Double.isFinite(entityWidth) && entityWidth >= 0.0 ? entityWidth : 0.6;
        double fx = feetWorld.x(), fy = feetWorld.y(), fz = feetWorld.z();
        double pad = safeWidth + 2.0;
        if (!isNearAnyActiveCarriage(fx, fy, fz, pad)) {
            return false;
        }
        for (int i = 0; i < activeCarriages.size(); i++) {
            ActiveCarriageView car = activeCarriages.get(i);
            if (!car.hasCollision()) continue;
            Vec c = car.worldCenter();
            double dx = fx - c.x(), dy = fy - c.y(), dz = fz - c.z();
            double maxR = car.radius() + pad;
            if (dx * dx + dy * dy + dz * dz > maxR * maxR) continue;
            if (car.volume().hasFloor(feetWorld, safeWidth, car.currFrame(), queryScratch)) {
                return true;
            }
        }
        return false;
    }

    public boolean isClimbableAt(AABB worldBox) {
        if (worldBox == null || activeCarriages.isEmpty()
                || !isFinite(worldBox.min()) || !isFinite(worldBox.max())) {
            return false;
        }
        double bx = (worldBox.min().x() + worldBox.max().x()) * 0.5;
        double by = (worldBox.min().y() + worldBox.max().y()) * 0.5;
        double bz = (worldBox.min().z() + worldBox.max().z()) * 0.5;
        double hx = (worldBox.max().x() - worldBox.min().x()) * 0.5;
        double hy = (worldBox.max().y() - worldBox.min().y()) * 0.5;
        double hz = (worldBox.max().z() - worldBox.min().z()) * 0.5;
        double boxR = Math.sqrt(hx * hx + hy * hy + hz * hz) + 1.5;
        if (!isNearAnyActiveCarriage(bx, by, bz, boxR)) {
            return false;
        }
        for (int i = 0; i < activeCarriages.size(); i++) {
            ActiveCarriageView car = activeCarriages.get(i);
            if (!car.hasCollision() || !car.volume().hasClimbableCells()) continue;
            Vec c = car.worldCenter();
            double dx = bx - c.x(), dy = by - c.y(), dz = bz - c.z();
            double maxR = car.radius() + boxR;
            if (dx * dx + dy * dy + dz * dz > maxR * maxR) continue;
            ConvexShape.OrientedBox obb = ConvexShape.OrientedBox.fromWorldAabbInFrame(worldBox, car.currFrame());
            if (car.volume().isClimbable(obb.localBounds())) {
                return true;
            }
        }
        return false;
    }

    public boolean hasPendingRestore() {
        return pendingRestore != null;
    }

    public boolean hasPendingDismount() {
        return pendingDismount != null;
    }

    public long movementEpoch() {
        return movementEpoch;
    }

    private double unionMinX = Double.POSITIVE_INFINITY, unionMinY = Double.POSITIVE_INFINITY, unionMinZ = Double.POSITIVE_INFINITY;
    private double unionMaxX = Double.NEGATIVE_INFINITY, unionMaxY = Double.NEGATIVE_INFINITY, unionMaxZ = Double.NEGATIVE_INFINITY;
    private double[] carQueryBounds = new double[0];
    private int carQueryCount = 0;

    private void recomputeActiveUnionBounds() {
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        int n = activeCarriages.size();
        if (carQueryBounds.length < n * 6) {
            carQueryBounds = new double[Math.max(n * 6, 48)];
        }
        carQueryCount = n;
        for (int i = 0; i < n; i++) {
            ActiveCarriageView car = activeCarriages.get(i);
            AABB q = car.queryWorldAabb();
            double bx0, by0, bz0, bx1, by1, bz1;
            if (q != null) {
                bx0 = q.min().x(); by0 = q.min().y(); bz0 = q.min().z();
                bx1 = q.max().x(); by1 = q.max().y(); bz1 = q.max().z();
            } else {
                Vec c = car.worldCenter();
                double r = car.radius();
                bx0 = c.x() - r; by0 = c.y() - r; bz0 = c.z() - r;
                bx1 = c.x() + r; by1 = c.y() + r; bz1 = c.z() + r;
            }
            int off = i * 6;
            carQueryBounds[off] = bx0;
            carQueryBounds[off + 1] = by0;
            carQueryBounds[off + 2] = bz0;
            carQueryBounds[off + 3] = bx1;
            carQueryBounds[off + 4] = by1;
            carQueryBounds[off + 5] = bz1;
            if (bx0 < minX) minX = bx0;
            if (by0 < minY) minY = by0;
            if (bz0 < minZ) minZ = bz0;
            if (bx1 > maxX) maxX = bx1;
            if (by1 > maxY) maxY = by1;
            if (bz1 > maxZ) maxZ = bz1;
        }
        this.unionMinX = minX; this.unionMinY = minY; this.unionMinZ = minZ;
        this.unionMaxX = maxX; this.unionMaxY = maxY; this.unionMaxZ = maxZ;
    }

    /** Zero-allocation check replacing {@code !activeCarriages().isEmpty()} on hot entity-move/tick paths. */
    public boolean hasActiveCarriages() {
        return !activeCarriages.isEmpty();
    }

    /**
     * Zero-allocation broad-phase rejection for non-train entities (mobs/items/projectiles):
     * rejects outside global union in O(1), then verifies against tight per-carriage flat bounds
     * so entities located in empty space between distant trains NEVER enter {@code resolveEntityStep}.
     */
    public boolean isNearAnyActiveCarriage(double x, double y, double z, double margin) {
        if (carQueryCount <= 0) return false;
        if (x < unionMinX - margin || x > unionMaxX + margin
                || y < unionMinY - margin || y > unionMaxY + margin
                || z < unionMinZ - margin || z > unionMaxZ + margin) {
            return false;
        }
        double[] b = this.carQueryBounds;
        for (int i = 0, limit = carQueryCount * 6; i < limit; i += 6) {
            if (x >= b[i] - margin && x <= b[i + 3] + margin
                    && y >= b[i + 1] - margin && y <= b[i + 4] + margin
                    && z >= b[i + 2] - margin && z <= b[i + 5] + margin) {
                return true;
            }
        }
        return false;
    }

    public List<ActiveCarriageView> activeCarriages() {
        return Collections.unmodifiableList(activeCarriages);
    }

    public Optional<ActiveCarriageView> findActiveCarriage(UUID carriageId) {
        return carriageId == null ? Optional.empty() : Optional.ofNullable(activeById.get(carriageId));
    }

    public boolean isRemoteAttached(UUID playerId) {
        return playerId != null && remoteTracks.containsKey(playerId);
    }

    public Optional<UUID> remoteCarriageId(UUID playerId) {
        if (playerId == null) return Optional.empty();
        RemoteTrack track = remoteTracks.get(playerId);
        return track == null ? Optional.empty() : Optional.of(track.carriageId);
    }

    public Optional<UUID> standingCarriageId(UUID playerId, boolean isLocalPlayer) {
        if (isLocalPlayer) {
            return Optional.ofNullable(carriedCarriageId);
        }
        return remoteCarriageId(playerId);
    }

    /** Verbatim {@code CarriageClientPlacement.remoteMovement}: remote player's local delta this tick. */
    public Vec remoteLocalWalkDelta(UUID playerId) {
        if (playerId == null) return Vec.ZERO;
        RemoteTrack track = remoteTracks.get(playerId);
        if (track == null || track.currLocal == null || track.prevLocal == null) {
            return Vec.ZERO;
        }
        return track.currLocal.subtract(track.prevLocal);
    }

    /** Local player's carriage-local displacement vector on the most recently resolved tick. */
    public Vec localWalkDelta() {
        return lastLocalWalkDelta;
    }

    public double accumulatedLocalWalkDistance() {
        return accumulatedLocalWalkDistance;
    }

    public void resetAccumulatedLocalWalkDistance() {
        accumulatedLocalWalkDistance = 0.0;
        lastLocalWalkDelta = Vec.ZERO;
    }

    /**
     * Accumulates carriage-local horizontal walking distance (meters) from {@code prevLocal -> currLocal},
     * driving local footsteps and view-bobbing strictly from carriage-local movement instead of train speed.
     *
     * @return this step's carriage-local horizontal walk distance (meters), or {@code 0.0} if invalid
     */
    public double accumulateLocalWalkDistance(Vec prevLocal, Vec currLocal) {
        if (prevLocal == null || currLocal == null || !isFinite(prevLocal) || !isFinite(currLocal)) {
            lastLocalWalkDelta = Vec.ZERO;
            return 0.0;
        }
        Vec delta = currLocal.subtract(prevLocal);
        lastLocalWalkDelta = delta;
        double horiz = Math.hypot(delta.x(), delta.z());
        if (!Double.isFinite(horiz)) {
            lastLocalWalkDelta = Vec.ZERO;
            return 0.0;
        }
        accumulatedLocalWalkDistance += horiz;
        return horiz;
    }

    /** Pure stateless horizontal walk distance between two carriage-local positions. */
    public static double horizontalLocalWalkDistance(Vec prevLocal, Vec currLocal) {
        if (prevLocal == null || currLocal == null || !isFinite(prevLocal) || !isFinite(currLocal)) {
            return 0.0;
        }
        double dist = Math.hypot(currLocal.x() - prevLocal.x(), currLocal.z() - prevLocal.z());
        return Double.isFinite(dist) ? dist : 0.0;
    }

    /** Pure stateless 3D local walk distance between two carriage-local positions. */
    public static double fullLocalWalkDistance(Vec prevLocal, Vec currLocal) {
        if (prevLocal == null || currLocal == null || !isFinite(prevLocal) || !isFinite(currLocal)) {
            return 0.0;
        }
        double dist = currLocal.subtract(prevLocal).length();
        return Double.isFinite(dist) ? dist : 0.0;
    }

    /** Vanilla {@code walkDist} increment ({@code horizontalDelta * 0.6f}) for the latest local tick. */
    public float vanillaWalkDistDelta() {
        return (float) (Math.hypot(lastLocalWalkDelta.x(), lastLocalWalkDelta.z()) * WALK_DIST_SCALE);
    }

    /** Vanilla {@code moveDist} increment ({@code fullDelta * 0.6f}) for the latest local tick. */
    public float vanillaMoveDistDelta() {
        return (float) (lastLocalWalkDelta.length() * WALK_DIST_SCALE);
    }

    /** Replaces the engine's active carriage snapshot list for the current client tick. */
    public void updateActiveCarriages(List<ActiveCarriageView> carriages) {
        activeCarriages.clear();
        activeById.clear();
        if (carriages == null || carriages.isEmpty()) {
            recomputeActiveUnionBounds();
            return;
        }
        for (int i = 0; i < carriages.size(); i++) {
            ActiveCarriageView car = carriages.get(i);
            if (car == null || !car.hasCollision()) continue;
            activeCarriages.add(car);
            activeById.put(car.carriageId(), car);
        }
        recomputeActiveUnionBounds();
    }

    /**
     * Captures a client dismount from a moving carriage seat so standing carry seamlessly takes over
     * once vanilla's passenger list finishes ejecting the local player ({@code CarriageStandingClient.dismount}).
     * {@code localFeet} may be {@code null} when the seat was missing/removed; the handoff still emits
     * a single exit report to the server.
     */
    public void beginDismountToStanding(UUID playerId, UUID carriageId, Vec localFeet) {
        if (playerId == null || carriageId == null) return;
        Vec validFeet = (localFeet != null && isFinite(localFeet)) ? localFeet : null;
        pendingDismount = new PendingDismount(playerId, carriageId, validFeet);
    }

    /** Explicit login restore queueing ({@code CarriageClientPlacement.queueClientRestore}). */
    public void queueClientRestore(UUID carriageId, Vec localPos, float localYawDeg, float pitchDeg, long restoreToken) {
        if (carriageId == null || localPos == null || !isFinite(localPos)
                || !Float.isFinite(localYawDeg) || !Float.isFinite(pitchDeg)) {
            return;
        }
        pendingRestore = new PendingRestore(carriageId, localPos, localYawDeg, pitchDeg, restoreToken, 0);
    }

    /**
     * Records a one-shot handoff report ({@code CarriageClientPlacement.reportClientPlacement}).
     */
    public void reportClientPlacement(UUID carriageId, long restoreToken) {
        if (carriageId == null) return;
        pendingPlacementReport = new ClientPlacementReport(carriageId, restoreToken);
    }

    /**
     * Consumes and clears any pending one-shot placement report
     * ({@code CarriageClientPlacement.takeClientPlacementReport}).
     */
    public ClientPlacementReport takeClientPlacementReport() {
        ClientPlacementReport report = pendingPlacementReport;
        pendingPlacementReport = null;
        return report;
    }

    /**
     * Immediately places the local player standing at {@code localPos} on {@code car} without counting
     * the placement as local walking movement ({@code CarriagePlayerSupport.placeStanding}).
     */
    public Vec placeLocalStanding(ActiveCarriageView car, Vec localPos) {
        Objects.requireNonNull(car, "car");
        Objects.requireNonNull(localPos, "localPos");
        if (!isFinite(localPos)) {
            throw new IllegalArgumentException("Non-finite localPos: " + localPos);
        }
        carriedCarriageId = car.carriageId();
        carriedPrevFrame = car.currFrame();
        carriedFrame = car.currFrame();
        carriedLocalPos = localPos;
        carriedPrevLocalPos = localPos;
        placedThisTick = true;
        Vec world = car.currFrame().world(localPos);
        localPostCarryWorldPos = world;
        return world;
    }

    /**
     * Places the local player standing at {@code car}'s current pose and arms a one-shot placement report
     * ({@code CarriageClientPlacement.startClientFollowing}).
     */
    public Vec startClientFollowing(ActiveCarriageView car, Vec localPos, long restoreToken) {
        Vec world = placeLocalStanding(car, localPos);
        reportClientPlacement(car.carriageId(), restoreToken);
        return world;
    }

    public void detachLocal() {
        carriedCarriageId = null;
        carriedPrevFrame = null;
        carriedFrame = null;
        carriedLocalPos = null;
        carriedPrevLocalPos = null;
        placedThisTick = false;
        localGroundedOnCarriage = false;
        localOnClimbable = false;
        lastLocalWalkDelta = Vec.ZERO;
    }

    /**
     * A real world teleport supersedes standing carry, pending restore, pending dismount,
     * queued placement report, and sent cache ({@code CarriagePlayerSupport.worldTeleport} +
     * {@code CarriageStandingClient.resetMovement}).
     */
    public void onWorldTeleport() {
        detachLocal();
        localPostCarryWorldPos = null;
        pendingRestore = null;
        pendingDismount = null;
        pendingPlacementReport = null;
        pendingRestoreAckToken = 0L;
        clearSentCache();
        movementEpoch++;
    }

    /** Cleans up state when a player entity leaves the client level ({@code CarriagePlayerSupport.leave}). */
    public void onPlayerRemoved(UUID playerId, boolean isLocalPlayer) {
        if (isLocalPlayer) {
            detachLocal();
            localPostCarryWorldPos = null;
            pendingRestore = null;
            pendingDismount = null;
            pendingPlacementReport = null;
            pendingRestoreAckToken = 0L;
            clearSentCache();
        } else if (playerId != null) {
            remoteTracks.remove(playerId);
        }
    }

    /**
     * Cleans up standing/remote tracks when a carriage disappears. If a pending login restore or
     * dismount targeted this carriage, releases a one-shot placement report so the server does not
     * wait forever ({@code CarriagePlayerSupport.leave}).
     */
    public void onCarriageRemoved(UUID carriageId) {
        if (carriageId == null) return;
        activeById.remove(carriageId);
        activeCarriages.removeIf(car -> carriageId.equals(car.carriageId()));
        recomputeActiveUnionBounds();
        if (carriageId.equals(carriedCarriageId)) {
            detachLocal();
        }
        if (pendingRestore != null && carriageId.equals(pendingRestore.carriageId())) {
            reportClientPlacement(pendingRestore.carriageId(), pendingRestore.token());
            pendingRestore = null;
        }
        if (pendingDismount != null && carriageId.equals(pendingDismount.carriageId())) {
            reportClientPlacement(pendingDismount.carriageId(), 0L);
            pendingDismount = null;
        }
        remoteTracks.entrySet().removeIf(e -> carriageId.equals(e.getValue().carriageId));
    }

    /** Resets all client carry/remote state on level unload or disconnect. */
    public void clear() {
        activeCarriages.clear();
        activeById.clear();
        recomputeActiveUnionBounds();
        detachLocal();
        localPostCarryWorldPos = null;
        placedThisTick = false;
        placingFromLocal = false;
        accumulatedLocalWalkDistance = 0.0;
        pendingRestore = null;
        pendingDismount = null;
        pendingPlacementReport = null;
        pendingRestoreAckToken = 0L;
        clearSentCache();
        movementEpoch++;
        sentMovementEpoch = movementEpoch;
        remoteTracks.clear();
    }

    // =========================================================================
    // 1. Pre-Tick: Pending Dismount, Login Restore & Rigid Carry Advance
    // =========================================================================

    /**
     * Runs the pre-tick client carry lifecycle:
     * <ol>
     *   <li>Refreshes active carriages (with BOTH pose and baked collision volume);</li>
     *   <li>Completes any {@link PendingDismount} once vanilla finishes clearing passenger status;</li>
     *   <li>Applies any {@link PendingRestore} once BOTH pose and baked volume are ready (120-tick timeout);</li>
     *   <li>Rigidly advances a carried local player across {@code prevFrame -> currFrame} via
     *       {@link PlayerCarrySolver#advanceCarriedPlayer} (sweeping static world with {@code 1e-12} detach).</li>
     * </ol>
     */
    public TickPreResult tickPre(
            LocalPlayerInput player,
            List<ActiveCarriageView> carriages,
            boolean touchesStaticWorld,
            Function<Vec, Vec> worldSweepCollider) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(worldSweepCollider, "worldSweepCollider");

        localPostCarryWorldPos = null;
        placedThisTick = false;
        updateActiveCarriages(carriages);

        // 1. Finish pending seat dismount first
        TickPreResult dismountResult = finishPendingDismount(player);
        if (dismountResult != null) {
            return dismountResult;
        }

        if (activeCarriages.isEmpty() && pendingRestore == null && carriedCarriageId == null) {
            localGroundedOnCarriage = false;
            localOnClimbable = false;
            localPostCarryWorldPos = player.worldPos();
            return TickPreResult.noOp(player.worldPos());
        }

        // 2. Apply pending login restore once both pose and baked collision volume exist
        TickPreResult restoreResult = applyPendingRestoreIfReady(player);
        if (restoreResult != null) {
            return restoreResult;
        }

        // 3. Advance carried local player across (previousFrame -> currFrame)
        return advanceCarriedLocalPlayer(player, touchesStaticWorld, worldSweepCollider);
    }

    private TickPreResult finishPendingDismount(LocalPlayerInput player) {
        PendingDismount exit = pendingDismount;
        if (exit == null) return null;

        if (!player.playerId().equals(exit.playerId()) || !player.alive() || player.removed()
                || (player.passenger() && !exit.carriageId().equals(player.ridingCarriageId()))) {
            pendingDismount = null;
            return null;
        }
        // Vanilla's passenger packet temporarily ejects and remounts other passengers;
        // wait until passenger state clears before completing explicit seat exit.
        if (player.passenger()) {
            return null;
        }

        pendingDismount = null;
        ActiveCarriageView car = activeById.get(exit.carriageId());
        if (car != null && exit.localFeet() != null) {
            Vec world = startClientFollowing(car, exit.localFeet(), 0L);
            boolean grounded = car.volume().hasFloor(world, player.width(), car.currFrame(), queryScratch);
            localGroundedOnCarriage = grounded;
            localOnClimbable = isClimbableAt(LocalPlayerInput.boundsFromFeet(world, player.width(), player.height()));
            return new TickPreResult(
                    true, false, false,
                    world, world, Vec.ZERO,
                    false, 0.0f, 0.0f,
                    0.0f, false,
                    true, grounded, true,
                    world);
        }

        // Carriage vanished or seat had no resolved exit coordinates: still emit one exit report.
        detachLocal();
        reportClientPlacement(exit.carriageId(), 0L);
        localPostCarryWorldPos = player.worldPos();
        return new TickPreResult(
                false, false, true,
                null, null, null,
                false, 0.0f, 0.0f,
                0.0f, false,
                false, false, false,
                player.worldPos());
    }

    private TickPreResult applyPendingRestoreIfReady(LocalPlayerInput player) {
        PendingRestore restore = pendingRestore;
        if (restore == null) return null;

        if (!player.alive() || player.removed() || player.spectator()) {
            if (restore.token() != 0L) {
                reportClientPlacement(restore.carriageId(), restore.token());
            }
            pendingRestore = null;
            return null;
        }

        // Native passenger-list packet may arrive after restore placement; wait while mounted.
        if (player.passenger()) {
            if (restore.waitTicks() >= RESTORE_TIMEOUT_TICKS) {
                if (restore.token() != 0L) {
                    reportClientPlacement(restore.carriageId(), restore.token());
                }
                pendingRestore = null;
            } else {
                pendingRestore = new PendingRestore(
                        restore.carriageId(), restore.localPos(), restore.localYawDeg(),
                        restore.pitchDeg(), restore.token(), restore.waitTicks() + 1);
            }
            return null;
        }

        // Wait for BOTH pose AND baked collision volume (presence in activeById guarantees both).
        ActiveCarriageView readyCar = activeById.get(restore.carriageId());
        if (readyCar == null) {
            if (restore.waitTicks() >= RESTORE_TIMEOUT_TICKS) {
                // Carriage disappeared or never streamed: release handoff so vanilla movement resumes.
                reportClientPlacement(restore.carriageId(), restore.token());
                pendingRestore = null;
            } else {
                pendingRestore = new PendingRestore(
                        restore.carriageId(), restore.localPos(), restore.localYawDeg(),
                        restore.pitchDeg(), restore.token(), restore.waitTicks() + 1);
            }
            return null;
        }

        SupportFrame frame = readyCar.currFrame();
        Vec world = startClientFollowing(readyCar, restore.localPos(), restore.token());
        float worldYaw = wrapDegrees((float) Math.toDegrees(frame.yawRadians()) + restore.localYawDeg());
        pendingRestore = null;
        boolean grounded = readyCar.volume().hasFloor(world, player.width(), frame, queryScratch);
        localGroundedOnCarriage = grounded;
        localOnClimbable = isClimbableAt(LocalPlayerInput.boundsFromFeet(world, player.width(), player.height()));
        return new TickPreResult(
                true, false, false,
                world, world, Vec.ZERO,
                true, worldYaw, restore.pitchDeg(),
                0.0f, false,
                true, grounded, true,
                world);
    }

    private TickPreResult advanceCarriedLocalPlayer(
            LocalPlayerInput player,
            boolean touchesStaticWorld,
            Function<Vec, Vec> worldSweepCollider) {
        if (carriedCarriageId == null) {
            localGroundedOnCarriage = false;
            localOnClimbable = isClimbableAt(player.worldBounds());
            localPostCarryWorldPos = player.worldPos();
            return TickPreResult.noOp(player.worldPos());
        }
        if (!player.isEligible() || !isFinite(player.worldPos())) {
            detachLocal();
            localPostCarryWorldPos = player.worldPos();
            return new TickPreResult(
                    false, false, true,
                    null, null, null,
                    false, 0.0f, 0.0f,
                    0.0f, false,
                    false, false, false,
                    player.worldPos());
        }

        ActiveCarriageView car = activeById.get(carriedCarriageId);
        if (car == null) {
            detachLocal();
            localPostCarryWorldPos = player.worldPos();
            return new TickPreResult(
                    false, false, true,
                    null, null, null,
                    false, 0.0f, 0.0f,
                    0.0f, false,
                    false, false, false,
                    player.worldPos());
        }

        SupportFrame previousFrame = carriedFrame != null ? carriedFrame : car.prevFrame();
        boolean currentHasFloor = car.volume().hasFloor(player.worldPos(), player.width(), previousFrame, queryScratch);
        if (touchesStaticWorld && !currentHasFloor) {
            detachLocal();
            localPostCarryWorldPos = player.worldPos();
            return new TickPreResult(
                    false, false, true,
                    null, null, null,
                    false, 0.0f, 0.0f,
                    0.0f, false,
                    false, false, false,
                    player.worldPos());
        }

        Vec local = carriedLocalPos != null ? carriedLocalPos : previousFrame.local(player.worldPos());
        if (!isFinite(local)) {
            detachLocal();
            localPostCarryWorldPos = player.worldPos();
            return new TickPreResult(
                    false, false, true,
                    null, null, null,
                    false, 0.0f, 0.0f,
                    0.0f, false,
                    false, false, false,
                    player.worldPos());
        }
        // Shift interpolation baseline once per tick so partial=0 matches prior tick's partial=1.
        carriedPrevLocalPos = local;
        carriedLocalPos = local;

        if (car.currFrame().equals(previousFrame)) {
            carriedPrevFrame = previousFrame;
            carriedFrame = car.currFrame();
            localPostCarryWorldPos = player.worldPos();
            boolean hasFloor = car.volume().hasFloor(player.worldPos(), player.width(), car.currFrame(), queryScratch);
            localGroundedOnCarriage = hasFloor;
            localOnClimbable = isClimbableAt(player.worldBounds());
            return new TickPreResult(
                    false, false, false,
                    null, null, null,
                    false, 0.0f, 0.0f,
                    0.0f, false,
                    hasFloor, hasFloor, hasFloor,
                    player.worldPos());
        }

        // Sweep static world; when standing solidly on a carriage floor allow 2 cm micro-brush tolerance
        // so sleepers/tight clearances do not prematurely fling the player off a high-speed train.
        double detachThresholdSq = currentHasFloor
                ? PlayerCarrySolver.CARRIED_WORLD_BLOCK_DETACH_SQ
                : PlayerCarrySolver.WORLD_HIT_EPSILON_SQ;
        PlayerCarrySolver.CarryStepResult step = PlayerCarrySolver.advanceCarriedPlayer(
                previousFrame, car.currFrame(), local, player.worldPos(), player.velocity(),
                worldSweepCollider, detachThresholdSq);

        Vec prevWorld = previousFrame.world(local);
        carriedPrevFrame = previousFrame;
        carriedFrame = car.currFrame();
        localPostCarryWorldPos = step.newWorldPos();

        if (step.detachedByWorldHit()) {
            detachLocal();
            return new TickPreResult(
                    false, false, true,
                    step.newWorldPos(), prevWorld, null,
                    false, 0.0f, 0.0f,
                    0.0f, false,
                    false, false, false,
                    step.newWorldPos());
        }

        double deltaYaw = car.currFrame().deltaYawDegreesFrom(previousFrame);
        float dy = Math.abs(deltaYaw) > YAW_APPLY_EPS_DEG ? (float) deltaYaw : 0.0f;
        boolean hasFloor = car.volume().hasFloor(step.newWorldPos(), player.width(), car.currFrame(), queryScratch);
        localGroundedOnCarriage = hasFloor;
        localOnClimbable = isClimbableAt(
                LocalPlayerInput.boundsFromFeet(step.newWorldPos(), player.width(), player.height()));
        return new TickPreResult(
                false, true, false,
                step.newWorldPos(), prevWorld, step.newVelocity(),
                false, 0.0f, 0.0f,
                dy, player.cameraControllingLook(),
                hasFloor, hasFloor, hasFloor,
                step.newWorldPos());
    }

    // =========================================================================
    // 2. Local Move Projection & Crouch-Edge Protection
    // =========================================================================

    /** Guards local-displacement integration during programmatic carriage-to-world placement. */
    public void setPlacingFromLocal(boolean placing) {
        this.placingFromLocal = placing;
    }

    public boolean isPlacingFromLocal() {
        return placingFromLocal;
    }

    /**
     * Integrates ONLY the local player's own resolved world displacement into carriage-local
     * coordinates ({@code CarriagePlayerSupport.moved}), ignoring programmatic carry placements.
     */
    public void onLocalWorldDisplacement(Vec worldDisplacement) {
        if (placingFromLocal || carriedCarriageId == null || carriedFrame == null
                || carriedLocalPos == null || worldDisplacement == null || !isFinite(worldDisplacement)) {
            return;
        }
        carriedLocalPos = PlayerCarrySolver.integrateLocalDisplacement(
                carriedLocalPos, carriedFrame, worldDisplacement);
    }

    /**
     * Crouch-edge protection inside a carriage at arbitrary 3D yaw/pitch/roll:
     * clamps a sneaking player's desired world movement along carriage-local X and Z in
     * {@value #CROUCH_EDGE_STEP}-block increments so they cannot sneak off an open doorway or floor edge.
     */
    public Vec clampCrouchEdgeLocalMove(
            ActiveCarriageView car,
            Vec feetWorld,
            Vec desiredWorldDelta,
            double entityWidth) {
        return clampCrouchEdgeLocalMove(car, List.of(), feetWorld, desiredWorldDelta, entityWidth, DEFAULT_CROUCH_STEP_DOWN);
    }

    /**
     * Convenience crouch-edge clamp for the currently carried local player, checking floor continuity
     * across ALL active carriages so crouching across a coupled gangway never catches on the seam.
     */
    public Vec clampCrouchEdgeForLocalPlayer(
            Vec feetWorld,
            Vec desiredWorldDelta,
            double entityWidth,
            double maxStepDown) {
        ActiveCarriageView car = carriedCarriageId == null ? null : activeById.get(carriedCarriageId);
        if (car == null) {
            return desiredWorldDelta;
        }
        return clampCrouchEdgeLocalMove(
                car, activeCarriages, feetWorld, desiredWorldDelta,
                effectivePlayerCarriageWidth(entityWidth), maxStepDown);
    }

    /**
     * Full crouch-edge clamp supporting multi-carriage gangway floor continuity and configurable
     * downward step allowance ({@code maxStepDown}, typically player's {@code maxUpStep = 0.6}).
     */
    public Vec clampCrouchEdgeLocalMove(
            ActiveCarriageView car,
            List<ActiveCarriageView> adjacentCarriages,
            Vec feetWorld,
            Vec desiredWorldDelta,
            double entityWidth,
            double maxStepDown) {
        if (car == null || !car.hasCollision() || feetWorld == null || desiredWorldDelta == null
                || !isFinite(feetWorld) || !isFinite(desiredWorldDelta)) {
            return desiredWorldDelta;
        }
        // Vanilla maybeBackOffFromEdge never restricts upward motion (jumps).
        if (desiredWorldDelta.y() > 0.0) {
            return desiredWorldDelta;
        }
        double safeWidth = Double.isFinite(entityWidth) && entityWidth >= 0.0 ? entityWidth : 0.6;
        double safeStepDown = Double.isFinite(maxStepDown) && maxStepDown >= 0.0
                ? maxStepDown : DEFAULT_CROUCH_STEP_DOWN;

        SupportFrame frame = car.currFrame();
        Vec horizWorld = new Vec(desiredWorldDelta.x(), 0.0, desiredWorldDelta.z());
        Vec localHoriz = CarriageEntityCollision.worldVectorToLocal(frame, horizWorld);
        double origDx = localHoriz.x();
        double origDz = localHoriz.z();
        if (Math.abs(origDx) < 1.0e-12 && Math.abs(origDz) < 1.0e-12) {
            return desiredWorldDelta;
        }

        // Only protect ledges when currently standing over a carriage floor (never freeze mid-air).
        if (!hasCrouchFloorSupport(car, adjacentCarriages, feetWorld, safeWidth, safeStepDown)) {
            return desiredWorldDelta;
        }

        Vec localFeet = frame.local(feetWorld);
        double dx = origDx;
        double dz = origDz;

        int iters = 0;
        while (dx != 0.0
                && !hasCrouchFloorSupport(car, adjacentCarriages,
                        frame.world(new Vec(localFeet.x() + dx, localFeet.y(), localFeet.z())), safeWidth, safeStepDown)
                && iters++ < MAX_CROUCH_BACKOFF_ITERS) {
            dx = stepTowardZero(dx, CROUCH_EDGE_STEP);
        }
        if (iters >= MAX_CROUCH_BACKOFF_ITERS
                && !hasCrouchFloorSupport(car, adjacentCarriages,
                        frame.world(new Vec(localFeet.x() + dx, localFeet.y(), localFeet.z())), safeWidth, safeStepDown)) {
            dx = 0.0;
        }

        iters = 0;
        while (dz != 0.0
                && !hasCrouchFloorSupport(car, adjacentCarriages,
                        frame.world(new Vec(localFeet.x(), localFeet.y(), localFeet.z() + dz)), safeWidth, safeStepDown)
                && iters++ < MAX_CROUCH_BACKOFF_ITERS) {
            dz = stepTowardZero(dz, CROUCH_EDGE_STEP);
        }
        if (iters >= MAX_CROUCH_BACKOFF_ITERS
                && !hasCrouchFloorSupport(car, adjacentCarriages,
                        frame.world(new Vec(localFeet.x(), localFeet.y(), localFeet.z() + dz)), safeWidth, safeStepDown)) {
            dz = 0.0;
        }

        iters = 0;
        while (dx != 0.0 && dz != 0.0
                && !hasCrouchFloorSupport(car, adjacentCarriages,
                        frame.world(new Vec(localFeet.x() + dx, localFeet.y(), localFeet.z() + dz)), safeWidth, safeStepDown)
                && iters++ < MAX_CROUCH_BACKOFF_ITERS) {
            dx = stepTowardZero(dx, CROUCH_EDGE_STEP);
            dz = stepTowardZero(dz, CROUCH_EDGE_STEP);
        }
        if (iters >= MAX_CROUCH_BACKOFF_ITERS
                && !hasCrouchFloorSupport(car, adjacentCarriages,
                        frame.world(new Vec(localFeet.x() + dx, localFeet.y(), localFeet.z() + dz)), safeWidth, safeStepDown)) {
            dx = 0.0;
            dz = 0.0;
        }

        if (dx == origDx && dz == origDz) {
            return desiredWorldDelta;
        }
        Vec clampedSlide = frame.rotateVectorToWorld(new Vec(dx, 0.0, dz));
        return new Vec(clampedSlide.x(), desiredWorldDelta.y(), clampedSlide.z());
    }

    private boolean hasCrouchFloorSupport(
            ActiveCarriageView primary,
            List<ActiveCarriageView> adjacent,
            Vec candidateFeetWorld,
            double entityWidth,
            double maxStepDown) {
        if (hasFloorWithinDrop(primary, candidateFeetWorld, entityWidth, maxStepDown)) {
            return true;
        }
        if (adjacent != null && !adjacent.isEmpty()) {
            for (int i = 0; i < adjacent.size(); i++) {
                ActiveCarriageView other = adjacent.get(i);
                if (other == null || other == primary || other.carriageId().equals(primary.carriageId())) continue;
                if (hasFloorWithinDrop(other, candidateFeetWorld, entityWidth, maxStepDown)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean hasFloorWithinDrop(
            ActiveCarriageView car,
            Vec feetWorld,
            double entityWidth,
            double maxStepDown) {
        if (!car.hasCollision()) return false;
        double minDrop = -PlayerCarrySolver.FLOOR_PROBE_END_Y;
        if (maxStepDown <= minDrop + 1.0e-9) {
            return car.volume().hasFloor(feetWorld, entityWidth, car.currFrame(), queryScratch);
        }
        SupportFrame frame = car.currFrame();
        double probeEndY = -maxStepDown;
        double radius = Math.max(0.0, entityWidth * 0.5 - PlayerCarrySolver.FLOOR_PROBE_INSET);
        Vec localFeet = frame.local(feetWorld);
        for (int i = 0; i < 5; i++) {
            double ox = i == 0 ? 0.0 : (i <= 2 ? -radius : radius);
            double oz = i == 0 ? 0.0 : (i % 2 == 0 ? -radius : radius);
            Vec start = new Vec(
                    localFeet.x() + ox, localFeet.y() + PlayerCarrySolver.FLOOR_PROBE_START_Y, localFeet.z() + oz);
            Vec end = new Vec(
                    localFeet.x() + ox, localFeet.y() + probeEndY, localFeet.z() + oz);
            AABB probeBox = new AABB(
                    Math.min(start.x(), end.x()), Math.min(start.y(), end.y()), Math.min(start.z(), end.z()),
                    Math.max(start.x(), end.x()), Math.max(start.y(), end.y()), Math.max(start.z(), end.z()));
            List<ConvexShape> hits = car.volume().queryShapes(probeBox, queryScratch);
            for (int j = 0; j < hits.size(); j++) {
                Vec hitNormalLocal = hits.get(j).rayEntryNormal(start, end);
                if (hitNormalLocal != null) {
                    if (hitNormalLocal.y() > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y
                            || frame.rotateVectorToWorld(hitNormalLocal).y() > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static double stepTowardZero(double value, double step) {
        if (Math.abs(value) <= step) {
            return 0.0;
        }
        return value > 0.0 ? value - step : value + step;
    }

    // =========================================================================
    // 3. Post-Tick Pure-Client SAT Collision, Ladder Climbing & Support Refresh
    // =========================================================================

    /**
     * Resolves one entity's world movement against all active carriages using O(1) bounding-sphere
     * rejection, zero-allocation 3D SAT MTV + continuous Swept SAT + world-up step-up, contact
     * velocity projection, and native climbable ladder vertical motion.
     */
    public EntityStepResult resolveEntityStep(EntityStepInput input) {
        Objects.requireNonNull(input, "input");
        Vec startPos = input.preTickWorldPos();
        Vec currPos = input.postTickWorldPos();
        Vec safeVel = isFinite(input.currentVelocity()) ? input.currentVelocity() : Vec.ZERO;
        if (activeCarriages.isEmpty() || !isFinite(startPos) || !isFinite(currPos)) {
            if (input.isLocalPlayer()) {
                localGroundedOnCarriage = false;
                localOnClimbable = false;
            }
            return new EntityStepResult(
                    false, currPos, safeVel,
                    false, false, false, false, false, null, null);
        }

        Vec tickDelta = currPos.subtract(startPos);
        double rawWidth = Double.isFinite(input.width()) && input.width() >= 0.0 ? input.width() : 0.6;
        double rawHeight = Double.isFinite(input.height()) && input.height() >= 0.0 ? input.height() : 1.8;
        double safeWidth = input.isLocalPlayer() ? effectivePlayerCarriageWidth(rawWidth) : rawWidth;
        double halfW = safeWidth * 0.5;
        double height = input.isLocalPlayer() ? effectivePlayerCarriageHeight(rawHeight) : rawHeight;
        double safeMaxUpStep = Double.isFinite(input.maxUpStep()) && input.maxUpStep() >= 0.0
                ? input.maxUpStep() : 0.0;
        double entityRadius = Math.sqrt(halfW * halfW * 2.0 + height * height * 0.25)
                + Math.sqrt(tickDelta.lengthSquared()) + 1.0;
        double entityCenterY = currPos.y() + height * 0.5;
        AABB startBox = LocalPlayerInput.boundsFromFeet(startPos, safeWidth, height);

        Vec resolvedDelta = tickDelta;
        boolean anyCollided = false;
        boolean anyLanded = false;
        boolean anyCeiling = false;
        boolean anyHoriz = false;
        scratchHorizNormals.clear();
        UUID landedCarriageId = null;
        UUID climbCarriageId = null;

        // Evaluate the currently carried carriage FIRST so its floor resolves gravity and walking
        // plane before adjacent gangway carriages are checked on curved tracks.
        int carriedIdx = -1;
        if (input.isLocalPlayer() && carriedCarriageId != null) {
            for (int i = 0; i < activeCarriages.size(); i++) {
                if (carriedCarriageId.equals(activeCarriages.get(i).carriageId())) {
                    carriedIdx = i;
                    break;
                }
            }
        }
        int totalCars = activeCarriages.size();
        for (int pass = 0; pass < totalCars; pass++) {
            int i;
            if (carriedIdx >= 0) {
                i = pass == 0 ? carriedIdx : (pass <= carriedIdx ? pass - 1 : pass);
            } else {
                i = pass;
            }
            ActiveCarriageView car = activeCarriages.get(i);
            boolean carriedByThis = input.isLocalPlayer() && car.carriageId().equals(carriedCarriageId);
            double sdx = currPos.x() - car.worldCenter().x();
            double sdy = entityCenterY - car.worldCenter().y();
            double sdz = currPos.z() - car.worldCenter().z();
            double distSq = sdx * sdx + sdy * sdy + sdz * sdz;
            // Fast coarse bounding-sphere reject BEFORE computing prevFrame transforms & sqrts
            double coarseR = car.radius() + entityRadius + Math.abs(car.speedMps()) * 0.12 + 4.0;
            if (!carriedByThis && distSq > coarseR * coarseR) {
                continue;
            }
            SupportFrame effectivePrevFrame = effectivePrevFrameForEntity(input.isLocalPlayer(), carriedByThis, car);

            double originDelta = effectivePrevFrame.origin().subtract(car.currFrame().origin()).length();
            double centerDelta = effectivePrevFrame.world(car.volume().localCenter())
                    .subtract(car.worldCenter()).length();
            double sweepMargin = Math.max(
                    Math.max(Double.isFinite(originDelta) ? originDelta : 0.0,
                            Double.isFinite(centerDelta) ? centerDelta : 0.0),
                    Math.abs(car.speedMps()) * 0.08);

            double maxR = car.radius() + entityRadius + sweepMargin;
            if (distSq > maxR * maxR) {
                continue;
            }

            CarriageEntityCollision.Resolution res = CarriageEntityCollision.resolveAgainstVolume(
                    startBox, resolvedDelta, effectivePrevFrame, car.currFrame(), car.volume(),
                    carriedByThis, input.preTickOnGround(), safeMaxUpStep, queryScratch);

            if (res.collided() && isFinite(res.resolvedWorldMovement())) {
                resolvedDelta = res.resolvedWorldMovement();
                anyCollided = true;
                if (res.landedOnFloor()) {
                    anyLanded = true;
                    landedCarriageId = car.carriageId();
                }
                if (res.hitCeiling()) {
                    anyCeiling = true;
                }
                if (res.horizontalCollision()) {
                    anyHoriz = true;
                    Vec n = res.contactWorldNormal();
                    if (isFinite(n) && n.lengthSquared() > 1.0e-6) {
                        scratchHorizNormals.add(n);
                    }
                }
            }

            if (climbCarriageId == null && input.isLiving() && car.volume().hasClimbableCells()) {
                Vec testPos = startPos.add(resolvedDelta);
                if (isFinite(testPos)) {
                    AABB testBox = LocalPlayerInput.boundsFromFeet(testPos, safeWidth, height);
                    ConvexShape.OrientedBox obb = ConvexShape.OrientedBox.fromWorldAabbInFrame(testBox, car.currFrame());
                    if (car.volume().isClimbable(obb.localBounds())) {
                        climbCarriageId = car.carriageId();
                    }
                }
            }
        }

        Vec finalPos = anyCollided ? startPos.add(resolvedDelta) : currPos;
        if (!isFinite(finalPos)) {
            finalPos = currPos;
        }
        // When stepping across a gangway seam in one tick, the first carriage in list order may have
        // resolved vertical fall at startPos even though finalPos is now exclusively over the adjacent carriage.
        if (anyLanded && landedCarriageId != null) {
            ActiveCarriageView landedCar = activeById.get(landedCarriageId);
            if (landedCar == null || !landedCar.volume().hasFloor(finalPos, safeWidth, landedCar.currFrame(), queryScratch)) {
                for (int i = 0; i < activeCarriages.size(); i++) {
                    ActiveCarriageView other = activeCarriages.get(i);
                    if (other.carriageId().equals(landedCarriageId)) continue;
                    if (other.volume().hasFloor(finalPos, safeWidth, other.currFrame(), queryScratch)) {
                        landedCarriageId = other.carriageId();
                        break;
                    }
                }
            }
        }
        double vx = safeVel.x();
        double vy = safeVel.y();
        double vz = safeVel.z();

        if (anyCollided) {
            if (anyLanded && vy < 0.0) vy = 0.0;
            if (anyCeiling && vy > 0.0) vy = 0.0;
            if (anyHoriz) {
                for (int ni = 0; ni < scratchHorizNormals.size(); ni++) {
                    Vec n = scratchHorizNormals.get(ni);
                    double into = vx * n.x() + vy * n.y() + vz * n.z();
                    if (into < 0.0) {
                        vx -= n.x() * into;
                        vy -= n.y() * into;
                        vz -= n.z() * into;
                    }
                }
            }
        }

        boolean onClimbable = climbCarriageId != null && input.isLiving();
        boolean resetFall = anyLanded || onClimbable;
        if (onClimbable && input.isLocalPlayer()) {
            boolean pushingWall = (anyHoriz || input.currentHorizontalCollision()) && input.pressingForward();
            if (input.jumping() || pushingWall) {
                vy = LADDER_CLIMB_SPEED;
            } else if (input.sneaking()) {
                vy = LADDER_HOLD_VY;
            } else {
                vy = Math.max(vy, LADDER_SLIDE_MIN_VY);
            }
            vx *= LADDER_HORIZ_DAMPING;
            vz *= LADDER_HORIZ_DAMPING;
        }

        if (input.isLocalPlayer()) {
            localGroundedOnCarriage = anyLanded || (carriedCarriageId != null && hasFloorAt(finalPos, safeWidth));
            localOnClimbable = onClimbable;
        }

        return new EntityStepResult(
                anyCollided,
                finalPos,
                new Vec(vx, vy, vz),
                anyLanded,
                anyCeiling,
                anyHoriz,
                resetFall,
                onClimbable,
                landedCarriageId,
                climbCarriageId);
    }

    /**
     * Expresses {@code car.prevFrame()} in the carried player's post-carry frame
     * ({@code carriedPrevFrame -> carriedFrame}), matching {@code MixinCarriagePlayerCollision}
     * ({@code carMotion - supportMotion}): coupled gangways have ~zero relative sweep at 144–350 km/h
     * while oncoming trains retain full closing-speed sweep.
     */
    private SupportFrame effectivePrevFrameForEntity(
            boolean isLocalPlayer,
            boolean carriedByThis,
            ActiveCarriageView car) {
        if (carriedByThis) {
            return car.currFrame();
        }
        if (isLocalPlayer && carriedCarriageId != null) {
            if (placedThisTick) {
                return car.currFrame();
            }
            if (carriedPrevFrame != null && carriedFrame != null && !carriedPrevFrame.equals(carriedFrame)) {
                return transformFrame(car.prevFrame(), carriedPrevFrame, carriedFrame);
            }
        }
        return car.prevFrame();
    }

    private static SupportFrame transformFrame(SupportFrame target, SupportFrame from, SupportFrame to) {
        Vec origin = to.world(from.local(target.origin()));
        Vec x = to.rotateVectorToWorld(CarriageEntityCollision.worldVectorToLocal(from, target.x()));
        Vec y = to.rotateVectorToWorld(CarriageEntityCollision.worldVectorToLocal(from, target.y()));
        Vec z = to.rotateVectorToWorld(CarriageEntityCollision.worldVectorToLocal(from, target.z()));
        return new SupportFrame(origin, x, y, z);
    }

    /**
     * Direct carriage-contact attachment / gangway handoff matching {@code CarriagePlayerSupport.contact}:
     * keeps the existing carriage while it is still touching the player, and preserves
     * {@code previousLocal} across adjacent carriage frames on handoff.
     */
    public void onCarriageContact(UUID carriageId, LocalPlayerInput player, boolean touchesStaticWorld) {
        if (carriageId == null || player == null || !player.isEligible()
                || touchesStaticWorld || !isFinite(player.worldPos())) {
            return;
        }
        ActiveCarriageView nextCar = activeById.get(carriageId);
        if (nextCar == null) return;
        if (carriageId.equals(carriedCarriageId)) {
            Vec local = nextCar.currFrame().local(player.worldPos());
            if (!isFinite(local)) {
                detachLocal();
                return;
            }
            carriedLocalPos = local;
            carriedFrame = nextCar.currFrame();
            return;
        }
        if (carriedCarriageId != null) {
            ActiveCarriageView oldCar = activeById.get(carriedCarriageId);
            if (oldCar != null && oldCar.volume().touches(player.worldBounds(), oldCar.currFrame(), queryScratch)) {
                return;
            }
        }
        attachOrTransferLocal(nextCar, player.worldPos());
    }

    /**
     * Updates local player carry ownership and gangway transfer immediately after post-tick SAT collision.
     */
    public void updateLocalSupportAfterCollision(
            LocalPlayerInput player,
            UUID landedCarriageId,
            UUID climbCarriageId,
            boolean touchesStaticWorld) {
        Objects.requireNonNull(player, "player");
        if (!player.isEligible() || !isFinite(player.worldPos())) {
            detachLocal();
            return;
        }
        UUID preferredId = landedCarriageId != null ? landedCarriageId : climbCarriageId;
        ActiveCarriageView preferred = preferredId == null ? null : activeById.get(preferredId);
        if (preferred != null) {
            if (carriedCarriageId != null && !preferred.carriageId().equals(carriedCarriageId)) {
                ActiveCarriageView current = activeById.get(carriedCarriageId);
                // At a gangway where both bodies report support in the same tick, keep the current
                // body until it actually stops supporting the player to avoid tick-to-tick oscillation.
                if (current != null && hasSupport(current, player.worldBounds(), player.worldPos(), player.width())) {
                    Vec local = current.currFrame().local(player.worldPos());
                    if (!isFinite(local)) {
                        detachLocal();
                        return;
                    }
                    carriedLocalPos = local;
                    carriedFrame = current.currFrame();
                    localGroundedOnCarriage = landedCarriageId != null || hasFloorAt(player.worldPos(), player.width());
                    localOnClimbable = climbCarriageId != null || isClimbableAt(player.worldBounds());
                    return;
                }
            }
            attachOrTransferLocal(preferred, player.worldPos());
            localGroundedOnCarriage = carriedCarriageId != null
                    && (landedCarriageId != null || hasFloorAt(player.worldPos(), player.width()));
            localOnClimbable = climbCarriageId != null || isClimbableAt(player.worldBounds());
        } else if (touchesStaticWorld) {
            if (carriedCarriageId != null && hasFloorAt(player.worldPos(), player.width())) {
                refreshLocalSupportAfterTick(player, true);
                localGroundedOnCarriage = carriedCarriageId != null && hasFloorAt(player.worldPos(), player.width());
                localOnClimbable = isClimbableAt(player.worldBounds());
            } else {
                detachLocal();
            }
        } else if (carriedCarriageId != null) {
            refreshLocalSupportAfterTick(player, false);
            localGroundedOnCarriage = carriedCarriageId != null && hasFloorAt(player.worldPos(), player.width());
            localOnClimbable = isClimbableAt(player.worldBounds());
        } else {
            localGroundedOnCarriage = false;
            localOnClimbable = isClimbableAt(player.worldBounds());
        }
    }

    private void refreshLocalSupportAfterTick(LocalPlayerInput player, boolean touchesStaticWorld) {
        AABB worldBox = player.worldBounds();
        Vec feet = player.worldPos();
        if (!isFinite(feet)) {
            detachLocal();
            return;
        }
        double width = player.width();

        // 1. Retain current carriage if still supported by floor or climbable ladder
        ActiveCarriageView current = activeById.get(carriedCarriageId);
        if (current != null && hasSupport(current, worldBox, feet, width)) {
            Vec local = current.currFrame().local(feet);
            if (!isFinite(local)) {
                detachLocal();
                return;
            }
            carriedLocalPos = local;
            carriedFrame = current.currFrame();
            return;
        }

        // 2. Seamless gangway transfer to any adjacent supporting carriage
        for (int i = 0; i < activeCarriages.size(); i++) {
            ActiveCarriageView other = activeCarriages.get(i);
            if (other.carriageId().equals(carriedCarriageId)) continue;
            if (hasSupport(other, worldBox, feet, width)) {
                attachOrTransferLocal(other, feet);
                return;
            }
        }

        // 3. Airborne inside/near carriage envelope (e.g. jumping while moving) vs detach
        if (touchesStaticWorld || current == null || current.volume().localEnvelope() == null) {
            detachLocal();
            return;
        }
        AABB env = current.volume().localEnvelope();
        Vec local = current.currFrame().local(feet);
        if (!isFinite(local)
                || local.x() < env.min().x() - ENVELOPE_MARGIN_XZ || local.x() > env.max().x() + ENVELOPE_MARGIN_XZ
                || local.y() < env.min().y() - ENVELOPE_MARGIN_DOWN_Y || local.y() > env.max().y() + ENVELOPE_MARGIN_UP_Y
                || local.z() < env.min().z() - ENVELOPE_MARGIN_XZ || local.z() > env.max().z() + ENVELOPE_MARGIN_XZ) {
            detachLocal();
        } else {
            carriedLocalPos = local;
            carriedFrame = current.currFrame();
        }
    }

    private boolean hasSupport(ActiveCarriageView car, AABB worldBox, Vec feet, double width) {
        if (!car.hasCollision() || !isFinite(feet)) return false;
        if (car.volume().hasFloor(feet, width, car.currFrame(), queryScratch)) {
            return true;
        }
        if (car.volume().hasClimbableCells()) {
            ConvexShape.OrientedBox obb = ConvexShape.OrientedBox.fromWorldAabbInFrame(worldBox, car.currFrame());
            return car.volume().isClimbable(obb.localBounds());
        }
        return false;
    }

    private void attachOrTransferLocal(ActiveCarriageView nextCar, Vec feetWorld) {
        if (!isFinite(feetWorld)) {
            detachLocal();
            return;
        }
        Vec nextLocal = nextCar.currFrame().local(feetWorld);
        if (!isFinite(nextLocal)) {
            detachLocal();
            return;
        }
        if (nextCar.carriageId().equals(carriedCarriageId)) {
            carriedLocalPos = nextLocal;
            carriedFrame = nextCar.currFrame();
            return;
        }
        boolean transferredFromOldCar = false;
        if (carriedCarriageId != null && carriedPrevLocalPos != null) {
            ActiveCarriageView oldCar = activeById.get(carriedCarriageId);
            if (oldCar != null) {
                Vec transferred = PlayerCarrySolver.transferPreviousLocal(
                        oldCar.prevFrame(), nextCar.prevFrame(), carriedPrevLocalPos);
                if (isFinite(transferred)) {
                    carriedPrevLocalPos = transferred;
                    transferredFromOldCar = true;
                } else {
                    carriedPrevLocalPos = nextLocal;
                }
            } else {
                carriedPrevLocalPos = nextLocal;
            }
        } else {
            carriedPrevLocalPos = nextLocal;
        }
        carriedCarriageId = nextCar.carriageId();
        carriedPrevFrame = transferredFromOldCar ? nextCar.prevFrame() : nextCar.currFrame();
        carriedFrame = nextCar.currFrame();
        carriedLocalPos = nextLocal;
    }

    // =========================================================================
    // 4. Post-Collision C2S Relative Movement Flush
    // =========================================================================

    /**
     * Evaluates whether a {@link RelativeMoveC2S} packet (attached or one-shot world-space detach),
     * a deferred vanilla movement packet, or nothing should be sent on this tick.
     *
     * <p>Preserves {@code MixinCarriageLocalPlayer} epoch reset, one-shot placement/restore-ACK
     * handoff, {@value #LOCAL_DIRTY_EPSILON_SQ} local dirty threshold, {@value #ANGLE_DIRTY_EPSILON_DEG}°
     * angle threshold, {@value #IDLE_HEARTBEAT_TICKS}-tick heartbeat, floor-verified {@code onGround},
     * and carriage-local walk-distance accumulation.
     */
    public SyncFlushResult tickPostSync(LocalPlayerInput player, boolean hasDeferredVanillaPacket) {
        Objects.requireNonNull(player, "player");

        if (sentMovementEpoch != movementEpoch) {
            clearSentCache();
            sentMovementEpoch = movementEpoch;
        }

        ClientPlacementReport placement = takeClientPlacementReport();
        if (placement != null) {
            if (placement.restoreToken() != 0L) {
                pendingRestoreAckToken = placement.restoreToken();
            }
            lastSentCarriageId = placement.carriageId();
            lastSentLocal = null;
        }

        // Still awaiting login restore target pose+volume: suppress vanilla movement until resolved.
        if (pendingRestore != null) {
            lastLocalWalkDelta = Vec.ZERO;
            return new SyncFlushResult(Optional.empty(), false, 0L, null, Vec.ZERO, 0.0);
        }

        if (player.passenger()) {
            long ackToken = pendingRestoreAckToken;
            detachLocal();
            clearSentCache();
            pendingRestoreAckToken = 0L;
            return new SyncFlushResult(Optional.empty(), false, ackToken, null, Vec.ZERO, 0.0);
        }

        if (carriedCarriageId != null && !player.isEligible()) {
            detachLocal();
        }

        UUID cid = carriedCarriageId;
        ActiveCarriageView car = cid == null ? null : activeById.get(cid);
        if (cid == null || car == null) {
            UUID removedCid = cid;
            if (cid != null) {
                detachLocal();
            }
            lastLocalWalkDelta = Vec.ZERO;
            if (lastSentCarriageId != null || pendingRestoreAckToken != 0L) {
                UUID detachCarId = lastSentCarriageId != null ? lastSentCarriageId : removedCid;
                long ackToken = pendingRestoreAckToken;
                pendingRestoreAckToken = 0L;
                clearSentCache();
                if (!isFinite(player.worldPos())
                        || !Float.isFinite(player.worldYawDeg())
                        || !Float.isFinite(player.pitchDeg())) {
                    return new SyncFlushResult(Optional.empty(), false, ackToken, null, Vec.ZERO, 0.0);
                }
                RelativeMoveC2S detach = new RelativeMoveC2S(
                        false,
                        detachCarId,
                        player.worldPos(),
                        player.worldYawDeg(),
                        player.pitchDeg(),
                        player.onGround(),
                        Vec.ZERO,
                        ackToken);
                return new SyncFlushResult(Optional.of(detach), false, ackToken, null, Vec.ZERO, 0.0);
            }
            return new SyncFlushResult(Optional.empty(), hasDeferredVanillaPacket, 0L, null, Vec.ZERO, 0.0);
        }

        if (!isFinite(player.worldPos())) {
            detachLocal();
            long ackToken = pendingRestoreAckToken;
            pendingRestoreAckToken = 0L;
            clearSentCache();
            lastLocalWalkDelta = Vec.ZERO;
            return new SyncFlushResult(Optional.empty(), false, ackToken, null, Vec.ZERO, 0.0);
        }

        Vec local = carriedLocalPos != null ? carriedLocalPos : car.currFrame().local(player.worldPos());
        if (!isFinite(local)) {
            detachLocal();
            long ackToken = pendingRestoreAckToken;
            pendingRestoreAckToken = 0L;
            clearSentCache();
            lastLocalWalkDelta = Vec.ZERO;
            return new SyncFlushResult(Optional.empty(), false, ackToken, null, Vec.ZERO, 0.0);
        }
        Vec prevLoc = carriedPrevLocalPos != null ? carriedPrevLocalPos : local;
        Vec localDelta = (localPostCarryWorldPos != null && isFinite(localPostCarryWorldPos))
                ? CarriageEntityCollision.worldVectorToLocal(
                        car.currFrame(), player.worldPos().subtract(localPostCarryWorldPos))
                : local.subtract(prevLoc);
        if (!isFinite(localDelta)) {
            localDelta = Vec.ZERO;
        }
        double horizWalk = accumulateLocalWalkDistance(Vec.ZERO, localDelta);

        Vec prevWorldAnchor = carriedPrevLocalPos == null ? null
                : (placedThisTick ? car.currFrame().world(carriedPrevLocalPos) : car.prevFrame().world(carriedPrevLocalPos));

        if (!Float.isFinite(player.worldYawDeg()) || !Float.isFinite(player.pitchDeg())) {
            long ackToken = pendingRestoreAckToken;
            pendingRestoreAckToken = 0L;
            return new SyncFlushResult(Optional.empty(), false, ackToken, prevWorldAnchor, localDelta, horizWalk);
        }

        float localYaw = wrapDegrees(player.worldYawDeg() - (float) Math.toDegrees(car.currFrame().yawRadians()));
        float pitch = player.pitchDeg();
        boolean effectiveOnGround = player.onGround()
                && car.volume().hasFloor(player.worldPos(), player.width(), car.currFrame(), queryScratch);

        boolean changedCarriage = !cid.equals(lastSentCarriageId) || lastSentLocal == null;
        boolean hasAck = pendingRestoreAckToken != 0L;
        boolean localMoved = !changedCarriage
                && local.subtract(lastSentLocal).lengthSquared() > LOCAL_DIRTY_EPSILON_SQ;
        boolean angleChanged = Math.abs(wrapDegrees(localYaw - lastSentYawDeg)) > ANGLE_DIRTY_EPSILON_DEG
                || Math.abs(pitch - lastSentPitchDeg) > ANGLE_DIRTY_EPSILON_DEG;
        boolean groundChanged = effectiveOnGround != lastSentOnGround;
        boolean heartbeat = ++idleHeartbeatTicks >= IDLE_HEARTBEAT_TICKS;

        if (!changedCarriage && !hasAck && !localMoved && !angleChanged && !groundChanged && !heartbeat) {
            return new SyncFlushResult(Optional.empty(), false, 0L, prevWorldAnchor, localDelta, horizWalk);
        }

        long ackToken = pendingRestoreAckToken;
        RelativeMoveC2S msg = new RelativeMoveC2S(
                true, cid, local, localYaw, pitch, effectiveOnGround, localDelta, ackToken);
        lastSentCarriageId = cid;
        lastSentLocal = local;
        lastSentYawDeg = localYaw;
        lastSentPitchDeg = pitch;
        lastSentOnGround = effectiveOnGround;
        pendingRestoreAckToken = 0L;
        idleHeartbeatTicks = 0;

        return new SyncFlushResult(Optional.of(msg), false, ackToken, prevWorldAnchor, localDelta, horizWalk);
    }

    /** Convenience shorthand returning only the emitted {@link RelativeMoveC2S} if one is due. */
    public Optional<RelativeMoveC2S> buildPostSyncPacket(LocalPlayerInput player, boolean hasDeferredVanillaPacket) {
        return tickPostSync(player, hasDeferredVanillaPacket).packetToSend();
    }

    private void clearSentCache() {
        lastSentCarriageId = null;
        lastSentLocal = null;
        idleHeartbeatTicks = 0;
    }

    // =========================================================================
    // 5. Remote Players Relative-Position Playback & Sub-Tick Render Offsets
    // =========================================================================

    /**
     * Handles an incoming {@link RelativeStateS2C} for either the local player (login restore/detach)
     * or a remote player (smooth {@link RemotePlayerInterpolation} playback &amp; gangway rebasing).
     */
    public S2CHandleResult onRelativeStateS2C(UUID localPlayerId, RelativeStateS2C msg) {
        return onRelativeStateS2C(localPlayerId, msg, this::currentFrameOf);
    }

    public S2CHandleResult onRelativeStateS2C(
            UUID localPlayerId,
            RelativeStateS2C msg,
            Function<UUID, Optional<SupportFrame>> currFrameLookup) {
        Objects.requireNonNull(msg, "msg");
        if (!isFinite(msg.position()) || !Float.isFinite(msg.yaw()) || !Float.isFinite(msg.pitch())) {
            return new S2CHandleResult(false, Optional.empty());
        }

        if (localPlayerId != null && msg.playerId().equals(localPlayerId)) {
            if (msg.restore() && msg.attached()) {
                queueClientRestore(msg.carriageId(), msg.position(), msg.yaw(), msg.pitch(), msg.restoreToken());
            } else if (msg.restore() && !msg.attached()) {
                pendingRestore = null;
                detachLocal();
            }
            return new S2CHandleResult(true, Optional.empty());
        }

        if (!msg.attached()) {
            remoteTracks.remove(msg.playerId());
            return new S2CHandleResult(false, Optional.of(new RemoteDetachAction(
                    msg.playerId(), msg.position(), msg.yaw(), msg.pitch(), REMOTE_DETACH_LERP_STEPS)));
        }

        Function<UUID, Optional<SupportFrame>> lookup = currFrameLookup != null ? currFrameLookup : this::currentFrameOf;
        RemoteTrack existing = remoteTracks.get(msg.playerId());
        if (existing == null || !msg.carriageId().equals(existing.carriageId)) {
            Vec startLocal = msg.position();
            long startTick = msg.sampleTick();
            if (existing != null && existing.currLocal != null) {
                Optional<SupportFrame> oldF = lookup.apply(existing.carriageId);
                Optional<SupportFrame> newF = lookup.apply(msg.carriageId());
                if (oldF.isPresent() && newF.isPresent()) {
                    // Exact CarriageClientPlacement.acceptRemote gangway rebase: keep continuous
                    // start position in new carriage frame over one SAMPLE_INTERVAL (3 ticks).
                    startLocal = newF.get().local(oldF.get().world(existing.currLocal));
                    startTick = msg.sampleTick() - RemotePlayerInterpolation.SAMPLE_INTERVAL;
                }
            }
            RemoteTrack next = new RemoteTrack(msg.carriageId(), startLocal, startTick, msg.yaw(), msg.pitch());
            next.interp.accept(msg.position(), msg.sampleTick());
            remoteTracks.put(msg.playerId(), next);
        } else {
            existing.localYawDeg = msg.yaw();
            existing.pitchDeg = msg.pitch();
            existing.interp.accept(msg.position(), msg.sampleTick());
        }
        return new S2CHandleResult(false, Optional.empty());
    }

    /** Advances all attached remote players using frames from the current tick's {@link ActiveCarriageView}s. */
    public List<RemotePlacement> tickRemotePlayers(Function<UUID, RemoteEntityState> entityLookup) {
        return tickRemotePlayers(entityLookup, this::currentFrameOf, this::previousFrameOf);
    }

    /**
     * Advances all attached remote players by one client tick strictly in carriage-local coordinates,
     * preserving the {@value #REMOTE_MISSING_GRACE_TICKS}-tick spawn grace window and pausing while
     * a remote player is still flagged as a passenger.
     */
    public List<RemotePlacement> tickRemotePlayers(
            Function<UUID, RemoteEntityState> entityLookup,
            Function<UUID, Optional<SupportFrame>> currFrameLookup,
            Function<UUID, Optional<SupportFrame>> prevFrameLookup) {
        Objects.requireNonNull(entityLookup, "entityLookup");
        if (remoteTracks.isEmpty()) {
            return List.of();
        }
        Function<UUID, Optional<SupportFrame>> currLookup = currFrameLookup != null ? currFrameLookup : this::currentFrameOf;
        Function<UUID, Optional<SupportFrame>> prevLookup = prevFrameLookup != null ? prevFrameLookup : this::previousFrameOf;

        List<RemotePlacement> placements = new ArrayList<>(remoteTracks.size());
        for (Iterator<Map.Entry<UUID, RemoteTrack>> it = remoteTracks.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, RemoteTrack> entry = it.next();
            UUID playerId = entry.getKey();
            RemoteTrack track = entry.getValue();
            RemoteEntityState state = entityLookup.apply(playerId);
            if (state == null || !state.present() || state.removed()) {
                if (++track.missingTicks > REMOTE_MISSING_GRACE_TICKS) {
                    it.remove();
                }
                continue;
            }
            if (state.passenger()) {
                track.missingTicks = 0;
                continue;
            }
            track.missingTicks = 0;

            Optional<SupportFrame> currOpt = currLookup.apply(track.carriageId);
            if (currOpt.isEmpty()) {
                continue;
            }
            SupportFrame currFrame = currOpt.get();
            SupportFrame prevFrame = prevLookup.apply(track.carriageId).orElse(currFrame);

            track.prevLocal = track.currLocal;
            track.currLocal = track.interp.tick();

            Vec prevWorld = prevFrame.world(track.prevLocal);
            Vec currWorld = currFrame.world(track.currLocal);
            float prevYaw = wrapDegrees((float) Math.toDegrees(prevFrame.yawRadians()) + track.localYawDeg);
            float currYaw = wrapDegrees((float) Math.toDegrees(currFrame.yawRadians()) + track.localYawDeg);
            Vec localWalkDelta = track.currLocal.subtract(track.prevLocal);

            placements.add(new RemotePlacement(
                    playerId, track.carriageId,
                    prevWorld, currWorld,
                    prevYaw, currYaw,
                    track.pitchDeg,
                    localWalkDelta));
        }
        return placements;
    }

    /**
     * Computes exact sub-tick render offset eliminating chordal jitter between vanilla linear
     * tick-to-tick interpolation and curved/rotating carriage poses ({@code CarriageClientPlacement.renderOffset}).
     */
    public Vec interpolatedRenderOffset(
            UUID playerId,
            boolean isLocalPlayer,
            float partialTick,
            Vec vanillaInterpolatedPos,
            Function<UUID, Optional<SupportFrame>> interpolatedFrameLookup) {
        if (vanillaInterpolatedPos == null || interpolatedFrameLookup == null) {
            return Vec.ZERO;
        }
        UUID cid;
        Vec prevLoc;
        Vec currLoc;
        if (isLocalPlayer) {
            cid = carriedCarriageId;
            prevLoc = carriedPrevLocalPos;
            currLoc = carriedLocalPos;
        } else {
            RemoteTrack track = playerId == null ? null : remoteTracks.get(playerId);
            if (track == null) return Vec.ZERO;
            cid = track.carriageId;
            prevLoc = track.prevLocal;
            currLoc = track.currLocal;
        }
        if (cid == null || currLoc == null) {
            return Vec.ZERO;
        }
        Optional<SupportFrame> frameOpt = interpolatedFrameLookup.apply(cid);
        if (frameOpt.isEmpty()) {
            return Vec.ZERO;
        }
        return computeRenderOffset(prevLoc, currLoc, partialTick, vanillaInterpolatedPos, frameOpt.get());
    }

    /** Direct overload when the caller has already resolved the interpolated {@link SupportFrame}. */
    public Vec interpolatedRenderOffset(
            UUID playerId,
            boolean isLocalPlayer,
            float partialTick,
            Vec vanillaInterpolatedPos,
            SupportFrame interpolatedFrame) {
        if (vanillaInterpolatedPos == null || interpolatedFrame == null) {
            return Vec.ZERO;
        }
        Vec prevLoc;
        Vec currLoc;
        if (isLocalPlayer) {
            if (carriedCarriageId == null) return Vec.ZERO;
            prevLoc = carriedPrevLocalPos;
            currLoc = carriedLocalPos;
        } else {
            RemoteTrack track = playerId == null ? null : remoteTracks.get(playerId);
            if (track == null) return Vec.ZERO;
            prevLoc = track.prevLocal;
            currLoc = track.currLocal;
        }
        if (currLoc == null) {
            return Vec.ZERO;
        }
        return computeRenderOffset(prevLoc, currLoc, partialTick, vanillaInterpolatedPos, interpolatedFrame);
    }

    private static Vec computeRenderOffset(
            Vec prevLocal,
            Vec currLocal,
            float partialTick,
            Vec vanillaInterpolatedPos,
            SupportFrame frame) {
        float t = MathClamp.clamp(partialTick, 0.0f, 1.0f);
        Vec local = prevLocal != null ? lerp(prevLocal, currLocal, t) : currLocal;
        return frame.world(local).subtract(vanillaInterpolatedPos);
    }

    // =========================================================================
    // Pure-Java Math & Frame Helpers
    // =========================================================================

    private Optional<SupportFrame> currentFrameOf(UUID carriageId) {
        ActiveCarriageView car = carriageId == null ? null : activeById.get(carriageId);
        return car == null ? Optional.empty() : Optional.of(car.currFrame());
    }

    private Optional<SupportFrame> previousFrameOf(UUID carriageId) {
        ActiveCarriageView car = carriageId == null ? null : activeById.get(carriageId);
        return car == null ? Optional.empty() : Optional.of(car.prevFrame());
    }

    /** Wraps an angle in degrees to {@code [-180, 180)} matching Minecraft's {@code Mth.wrapDegrees}. */
    public static float wrapDegrees(float value) {
        if (!Float.isFinite(value)) return 0.0f;
        float f = value % 360.0f;
        if (f >= 180.0f) {
            f -= 360.0f;
        }
        if (f < -180.0f) {
            f += 360.0f;
        }
        return f;
    }

    private static Vec lerp(Vec a, Vec b, double t) {
        return new Vec(
                a.x() + (b.x() - a.x()) * t,
                a.y() + (b.y() - a.y()) * t,
                a.z() + (b.z() - a.z()) * t);
    }

    private static boolean isFinite(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }
}
