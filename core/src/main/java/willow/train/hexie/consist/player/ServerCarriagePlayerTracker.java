package willow.train.hexie.consist.player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.RelativeMoveC2S;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.RelativeStateS2C;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.RestoreAckC2S;

/**
 * Pure-Java authoritative server tracker for player-carriage relative synchronization,
 * seat/dismount/login handoffs, settling observer broadcasts, boarding retention history,
 * and relative-position-first disconnect persistence.
 *
 * <h3>Critical Architectural Invariants (1:1 Parity with {@code H:\hexie} &amp; Turn 83)</h3>
 * <ul>
 *   <li><strong>ZERO server-side carriage collision or carry/movement validation</strong>:
 *       all moving-carriage collision and standing/walking resolution run strictly on the client.
 *       The server enforces ONLY lifecycle eligibility, exact dimension match, vanilla world
 *       coordinate bounds ({@code |x|,|z| <= 3.0E7}, {@code |y| <= 2.0E7}), and one-shot
 *       detach ownership ({@code owned || wasCarriedBy}).</li>
 *   <li><strong>Exact {@code CarriagePlayerSync} settling sync</strong>: observer broadcasts run
 *       at {@link #SYNC_UPDATE_INTERVAL_TICKS} ({@code 3} ticks), publish immediately on carriage
 *       change/detach, emit one final equal-state settling sample after walking stops, and emit
 *       zero idle traffic thereafter.</li>
 *   <li><strong>Relative-position-first logout &amp; login recovery</strong>: logout prioritizes
 *       seated carriage-relative anchors (preserving exact {@code eyeHeightOffset}), then standing
 *       or seat-dismount handoff anchors, without wiping an unfinished pending login restore.</li>
 *   <li><strong>Clean seat transitions</strong>: mounting a seat immediately detaches any standing
 *       anchor and broadcasts detach to observers; dismounting a seat arms
 *       {@code awaitingCarriageDismount} with identity-only carriage ownership until the client's
 *       first carriage report arrives.</li>
 * </ul>
 */
public final class ServerCarriagePlayerTracker {
    /** Verbatim {@code CarriagePlayerSync.UPDATE_INTERVAL = 3} ticks between moving sync samples. */
    public static final int SYNC_UPDATE_INTERVAL_TICKS = 3;

    /** Verbatim {@code CarriagePlayerMovePacket.worldPosition} horizontal vanilla world domain bound. */
    public static final double MAX_WORLD_HORIZONTAL = 3.0E7;

    /** Verbatim {@code CarriagePlayerMovePacket.worldPosition} vertical vanilla world domain bound. */
    public static final double MAX_WORLD_VERTICAL = 2.0E7;

    /** Default passenger seat eye height above seat feet (verbatim {@code RZSeatBlock}/{@code SeatYZBlock} = {@code 1.2} m). */
    public static final double DEFAULT_SEAT_EYE_HEIGHT = 1.2;

    // =========================================================================
    // Public Value Types & Lookup SPIs
    // =========================================================================

    /** Pure-Java snapshot of a server player's lifecycle flags (no collision or movement flags). */
    public record PlayerContext(
            String dimensionId,
            boolean alive,
            boolean removed,
            boolean passenger,
            boolean wonGame,
            boolean sleeping,
            boolean changingDimension,
            boolean spectator,
            boolean flying,
            boolean fallFlying,
            boolean awaitingVanillaTeleport
    ) {
        public PlayerContext {
            dimensionId = normalizeDimensionId(dimensionId);
        }

        /** Convenience factory for a normal alive standing player in {@code dimensionId}. */
        public static PlayerContext standing(String dimensionId) {
            return new PlayerContext(
                    dimensionId, true, false, false, false, false, false, false, false, false, false);
        }

        /** Base lifecycle gate matching {@code CarriagePlayerMovePacket.apply} lines 35-36. */
        public boolean isEligibleForMoveBase() {
            return alive && !removed && !passenger && !wonGame && !sleeping && !changingDimension;
        }

        /** Attached standing eligibility gate matching {@code CarriagePlayerMovePacket.apply} line 56. */
        public boolean isEligibleForAttached() {
            return isEligibleForMoveBase() && !spectator && !flying && !fallFlying;
        }

        /** Vanilla-move suppression gate matching {@code MixinCarriedPlayerConnection.waitingForClientHandoff}. */
        public boolean isEligibleForHandoff() {
            return alive && !removed && !passenger && !sleeping && !changingDimension;
        }
    }

    /** Finite world-space pose snapshot used for detach broadcasts and logout fallback persistence. */
    public record WorldPoseSnapshot(Vec worldPos, float worldYaw, float pitch) {
        public WorldPoseSnapshot {
            Objects.requireNonNull(worldPos, "worldPos");
            if (!isFinite(worldPos)) {
                throw new IllegalArgumentException("Non-finite worldPos: " + worldPos);
            }
            if (!Float.isFinite(worldYaw) || !Float.isFinite(pitch)) {
                throw new IllegalArgumentException("Non-finite world orientation: yaw=" + worldYaw + ", pitch=" + pitch);
            }
        }
    }

    /** Live carriage frame and ownership metadata resolved from consist/simulation state. */
    public record LiveCarriage(
            UUID carriageId,
            UUID trainId,
            String dimensionId,
            SupportFrame frame
    ) {
        public LiveCarriage {
            Objects.requireNonNull(carriageId, "carriageId");
            if (CarriagePlayerProtocol.isNilUuid(carriageId)) {
                throw new IllegalArgumentException("LiveCarriage requires non-nil carriageId");
            }
            dimensionId = normalizeDimensionId(dimensionId);
            Objects.requireNonNull(frame, "frame");
        }
    }

    /** Pure-Java read-only lookup for currently live carriages and their current {@link SupportFrame}. */
    @FunctionalInterface
    public interface CarriageLookup {
        Optional<LiveCarriage> find(UUID carriageId);

        static CarriageLookup from(ConsistManager consists, Function<UUID, Optional<SupportFrame>> frameProvider) {
            Objects.requireNonNull(consists, "consists");
            Objects.requireNonNull(frameProvider, "frameProvider");
            return carriageId -> {
                if (carriageId == null || CarriagePlayerProtocol.isNilUuid(carriageId)) {
                    return Optional.empty();
                }
                Optional<ConsistTopology> topoOpt = consists.consistOfCarriage(carriageId);
                if (topoOpt.isEmpty()) {
                    return Optional.empty();
                }
                Optional<SupportFrame> frameOpt = frameProvider.apply(carriageId);
                if (frameOpt == null || frameOpt.isEmpty()) {
                    return Optional.empty();
                }
                ConsistTopology topo = topoOpt.get();
                return Optional.of(new LiveCarriage(carriageId, topo.trainId(), topo.dimensionId(), frameOpt.get()));
            };
        }
    }

    /**
     * Extended carriage lookup for login restoration distinguishing between a live carriage with a
     * ready {@link SupportFrame}, a persistent carriage waiting for its frame/chunk to load, and a
     * removed carriage that should fall back to world coordinates.
     */
    public interface RestoreCarriageResolver extends CarriageLookup {
        /**
         * Returns the carriage's known dimension when it still exists in authoritative consist topology
         * even though {@link #find(UUID)} does not have a live {@link SupportFrame} yet.
         */
        default Optional<String> knownDimensionIfPending(UUID carriageId) {
            return Optional.empty();
        }

        static RestoreCarriageResolver from(
                ConsistManager consists, Function<UUID, Optional<SupportFrame>> frameProvider) {
            Objects.requireNonNull(consists, "consists");
            Objects.requireNonNull(frameProvider, "frameProvider");
            CarriageLookup live = CarriageLookup.from(consists, frameProvider);
            return new RestoreCarriageResolver() {
                @Override
                public Optional<LiveCarriage> find(UUID carriageId) {
                    return live.find(carriageId);
                }

                @Override
                public Optional<String> knownDimensionIfPending(UUID carriageId) {
                    if (carriageId == null || CarriagePlayerProtocol.isNilUuid(carriageId)) {
                        return Optional.empty();
                    }
                    return consists.consistOfCarriage(carriageId).map(ConsistTopology::dimensionId);
                }
            };
        }
    }

    /**
     * Active server standing or pending-dismount attachment for one player.
     *
     * <p>When {@code localPos == null} ({@link #hasClientLocal()} is {@code false}), the record represents
     * identity-only ownership right after leaving a seat ({@code CarriagePlayerSupport.beginDismount}):
     * the carriage stays owned/ticked and saved on premature logout, while the first client report is
     * treated as placement ({@code localMovement = Vec.ZERO}).</p>
     */
    public record ActiveAttachment(
            UUID carriageId,
            UUID trainId,
            String dimensionId,
            Vec localPos,
            Vec dismountHintLocalPos,
            float localYaw,
            float pitch,
            boolean onGround,
            long sampleTick
    ) {
        public ActiveAttachment {
            Objects.requireNonNull(carriageId, "carriageId");
            if (CarriagePlayerProtocol.isNilUuid(carriageId)) {
                throw new IllegalArgumentException("ActiveAttachment requires non-nil carriageId");
            }
            dimensionId = normalizeDimensionId(dimensionId);
            if (localPos != null && !isFinite(localPos)) {
                throw new IllegalArgumentException("Non-finite ActiveAttachment localPos: " + localPos);
            }
            if (dismountHintLocalPos != null && !isFinite(dismountHintLocalPos)) {
                throw new IllegalArgumentException("Non-finite ActiveAttachment dismountHintLocalPos: " + dismountHintLocalPos);
            }
            if (!Float.isFinite(localYaw) || !Float.isFinite(pitch)) {
                throw new IllegalArgumentException("Non-finite ActiveAttachment orientation");
            }
        }

        public boolean hasClientLocal() {
            return localPos != null;
        }

        static ActiveAttachment standing(
                UUID carriageId, UUID trainId, String dimensionId,
                Vec localPos, float localYaw, float pitch, boolean onGround, long sampleTick) {
            return new ActiveAttachment(
                    carriageId, trainId, dimensionId, Objects.requireNonNull(localPos, "localPos"),
                    null, wrapDegrees(localYaw), wrapDegrees(pitch), onGround, sampleTick);
        }

        static ActiveAttachment pendingDismount(
                UUID carriageId, UUID trainId, String dimensionId, Vec safeLocalFeetHint, long sampleTick) {
            return new ActiveAttachment(
                    carriageId, trainId, dimensionId, null, safeLocalFeetHint, 0.0f, 0.0f, true, sampleTick);
        }
    }

    /** Active server seat attachment inside a running carriage, preserving exact {@code eyeHeightOffset}. */
    public record SeatedAttachment(
            UUID carriageId,
            UUID trainId,
            String dimensionId,
            Vec localPos,
            Cell seatCell,
            int seatSlot,
            Optional<Cell> consoleCell,
            boolean cabMode,
            boolean simpleMode,
            double eyeHeightOffset
    ) {
        public SeatedAttachment {
            Objects.requireNonNull(carriageId, "carriageId");
            if (CarriagePlayerProtocol.isNilUuid(carriageId)) {
                throw new IllegalArgumentException("SeatedAttachment requires non-nil carriageId");
            }
            dimensionId = normalizeDimensionId(dimensionId);
            Objects.requireNonNull(localPos, "localPos");
            if (!isFinite(localPos)) {
                throw new IllegalArgumentException("Non-finite SeatedAttachment localPos: " + localPos);
            }
            consoleCell = consoleCell == null ? Optional.empty() : consoleCell;
            if (!Double.isFinite(eyeHeightOffset)) {
                throw new IllegalArgumentException("Non-finite SeatedAttachment eyeHeightOffset: " + eyeHeightOffset);
            }
        }
    }

    /**
     * Persisted relative-position-first disconnect anchor shared by {@code PlayerCarriageSavedData}
     * and player backup persistence, preserving exact {@code eyeHeightOffset} across relog.
     */
    public record SavedAnchor(
            UUID playerId,
            UUID carriageId,
            UUID trainId,
            String dimensionId,
            Vec localPos,
            float localYaw,
            float pitch,
            boolean seated,
            Cell seatCell,
            int seatSlot,
            Optional<Cell> consoleCell,
            boolean cabMode,
            boolean simpleMode,
            double eyeHeightOffset,
            Vec fallbackWorldPos
    ) {
        public SavedAnchor {
            Objects.requireNonNull(playerId, "playerId");
            if (CarriagePlayerProtocol.isNilUuid(playerId)) {
                throw new IllegalArgumentException("SavedAnchor requires non-nil playerId");
            }
            Objects.requireNonNull(carriageId, "carriageId");
            if (CarriagePlayerProtocol.isNilUuid(carriageId)) {
                throw new IllegalArgumentException("SavedAnchor requires non-nil carriageId");
            }
            dimensionId = normalizeDimensionId(dimensionId);
            Objects.requireNonNull(localPos, "localPos");
            if (!isFinite(localPos)) {
                throw new IllegalArgumentException("Non-finite SavedAnchor localPos: " + localPos);
            }
            if (!Float.isFinite(localYaw) || !Float.isFinite(pitch)) {
                throw new IllegalArgumentException("Non-finite SavedAnchor orientation");
            }
            localYaw = wrapDegrees(localYaw);
            pitch = wrapDegrees(pitch);
            consoleCell = consoleCell == null ? Optional.empty() : consoleCell;
            if (!Double.isFinite(eyeHeightOffset)) {
                throw new IllegalArgumentException("Non-finite SavedAnchor eyeHeightOffset: " + eyeHeightOffset);
            }
            if (fallbackWorldPos != null && !isFinite(fallbackWorldPos)) {
                throw new IllegalArgumentException("Non-finite SavedAnchor fallbackWorldPos: " + fallbackWorldPos);
            }
        }

        /** Compact constructor matching the 12-field core spec shape without a saved world fallback position. */
        public SavedAnchor(
                UUID playerId,
                UUID carriageId,
                String dimensionId,
                Vec localPos,
                float localYaw,
                float pitch,
                boolean seated,
                Cell seatCell,
                Optional<Cell> consoleCell,
                boolean cabMode,
                boolean simpleMode,
                double eyeHeightOffset) {
            this(playerId, carriageId, null, dimensionId, localPos, localYaw, pitch,
                    seated, seatCell, -1, consoleCell, cabMode, simpleMode, eyeHeightOffset, null);
        }
    }

    /** Lightweight rigid server-side idle pose projection for motionless standing players. */
    public record IdleProjection(
            UUID playerId,
            UUID carriageId,
            Vec worldPos,
            float worldYaw,
            float pitch
    ) {
        public IdleProjection {
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(worldPos, "worldPos");
        }
    }

    /** Lifecycle rejection reasons for {@link #handleMoveC2S} (zero collision/movement checks). */
    public enum RejectionReason {
        NULL_OR_INVALID_INPUT,
        INELIGIBLE_PLAYER_STATE,
        AWAITING_VANILLA_TELEPORT,
        AWAITING_RESTORE_ACK,
        NOT_CARRIED_BY_CARRIAGE,
        CARRIAGE_NOT_FOUND,
        DIMENSION_MISMATCH,
        WORLD_OUT_OF_BOUNDS,
        NON_FINITE_DELTA
    }

    /** Sealed outcome of {@link #handleMoveC2S}. */
    public sealed interface MoveResult permits
            MoveResult.Rejected,
            MoveResult.AcceptedAttached,
            MoveResult.AcceptedDetach {

        default boolean accepted() {
            return !(this instanceof Rejected);
        }

        record Rejected(RejectionReason reason) implements MoveResult {
            public Rejected {
                Objects.requireNonNull(reason, "reason");
            }
        }

        /**
         * Client-authoritative attached report accepted verbatim into world coordinates via the
         * carriage's current {@link SupportFrame}. {@code localMovement} and {@code worldMovement}
         * are {@link Vec#ZERO} on initial placement (seat handoff or carriage switch) and equal to
         * the client-local delta from the previous accepted sample on the same carriage.
         */
        record AcceptedAttached(
                UUID carriageId,
                UUID trainId,
                Vec worldPos,
                Vec localMovement,
                Vec worldMovement,
                float worldYaw,
                float pitch,
                boolean onGround
        ) implements MoveResult {}

        /**
         * Client-authoritative one-shot world-space exit report accepted; standing attachment and
         * remembered carriage identity have been cleared.
         */
        record AcceptedDetach(
                UUID carriageId,
                Vec worldPos,
                float worldYaw,
                float pitch,
                boolean onGround,
                Optional<RelativeStateS2C> detachBroadcast
        ) implements MoveResult {
            public AcceptedDetach {
                detachBroadcast = detachBroadcast == null ? Optional.empty() : detachBroadcast;
            }
        }
    }

    /** Outcome of vanilla {@code ServerboundMovePlayerPacket} arrival on a player connection. */
    public record VanillaMoveDecision(boolean suppressPacket, Optional<RelativeStateS2C> detachBroadcast) {
        public VanillaMoveDecision {
            detachBroadcast = detachBroadcast == null ? Optional.empty() : detachBroadcast;
        }
    }

    /** Outcome of player logout capture and session cleanup. */
    public record LogoutResult(
            boolean preserveExistingSavedAnchor,
            Optional<SavedAnchor> savedAnchor,
            Optional<RelativeStateS2C> detachBroadcast
    ) {
        public LogoutResult {
            savedAnchor = savedAnchor == null ? Optional.empty() : savedAnchor;
            detachBroadcast = detachBroadcast == null ? Optional.empty() : detachBroadcast;
        }
    }

    /** Sealed plan returned by two-phase login restoration ({@code CarriagePlayerPersistence}). */
    public sealed interface RestorePlan permits
            RestorePlan.None,
            RestorePlan.WaitForCarriage,
            RestorePlan.TeleportToCarriage,
            RestorePlan.FallbackWorld,
            RestorePlan.RestoreSeated,
            RestorePlan.RestoreStanding {

        record None() implements RestorePlan {}

        record WaitForCarriage(UUID carriageId, String dimensionId) implements RestorePlan {
            public WaitForCarriage {
                Objects.requireNonNull(carriageId, "carriageId");
                dimensionId = normalizeDimensionId(dimensionId);
            }
        }

        /**
         * Phase-1 login restoration action: teleport the player to the carriage's current world pose
         * (with {@code isRestoreTeleport = true}) and wait for vanilla teleport ACK before Phase-2
         * seated/standing handoff completes.
         */
        record TeleportToCarriage(
                UUID trainId,
                UUID carriageId,
                String dimensionId,
                Vec worldPos,
                float worldYaw,
                float pitch
        ) implements RestorePlan {
            public TeleportToCarriage {
                Objects.requireNonNull(carriageId, "carriageId");
                dimensionId = normalizeDimensionId(dimensionId);
                Objects.requireNonNull(worldPos, "worldPos");
            }
        }

        record FallbackWorld(String dimensionId, Vec worldPos, float pitch) implements RestorePlan {
            public FallbackWorld {
                dimensionId = normalizeDimensionId(dimensionId);
                Objects.requireNonNull(worldPos, "worldPos");
            }
        }

        record RestoreSeated(
                UUID trainId,
                UUID carriageId,
                String dimensionId,
                Vec worldPos,
                float worldYaw,
                float pitch,
                Vec localPos,
                Cell seatCell,
                int seatSlot,
                Optional<Cell> consoleCell,
                boolean cabMode,
                boolean simpleMode,
                double eyeHeightOffset,
                Vec fallbackWorldPos
        ) implements RestorePlan {
            public RestoreSeated {
                Objects.requireNonNull(carriageId, "carriageId");
                dimensionId = normalizeDimensionId(dimensionId);
                Objects.requireNonNull(worldPos, "worldPos");
                Objects.requireNonNull(localPos, "localPos");
                consoleCell = consoleCell == null ? Optional.empty() : consoleCell;
            }

            /** Backwards-compatible constructor defaulting {@code fallbackWorldPos} to {@code worldPos}. */
            public RestoreSeated(
                    UUID trainId,
                    UUID carriageId,
                    String dimensionId,
                    Vec worldPos,
                    float worldYaw,
                    float pitch,
                    Vec localPos,
                    Cell seatCell,
                    int seatSlot,
                    Optional<Cell> consoleCell,
                    boolean cabMode,
                    boolean simpleMode,
                    double eyeHeightOffset) {
                this(trainId, carriageId, dimensionId, worldPos, worldYaw, pitch,
                        localPos, seatCell, seatSlot, consoleCell, cabMode, simpleMode,
                        eyeHeightOffset, worldPos);
            }
        }

        record RestoreStanding(
                UUID trainId,
                UUID carriageId,
                String dimensionId,
                Vec worldPos,
                float worldYaw,
                float pitch,
                long restoreToken,
                RelativeStateS2C ownerRestorePacket,
                RelativeStateS2C observerStatePacket
        ) implements RestorePlan {
            public RestoreStanding {
                Objects.requireNonNull(carriageId, "carriageId");
                dimensionId = normalizeDimensionId(dimensionId);
                Objects.requireNonNull(worldPos, "worldPos");
                Objects.requireNonNull(ownerRestorePacket, "ownerRestorePacket");
                Objects.requireNonNull(observerStatePacket, "observerStatePacket");
            }
        }
    }

    /** Combined login output: remote player states for the joining observer plus own restore plan. */
    public record LoginResult(List<RelativeStateS2C> initialOtherPlayerStates, RestorePlan restorePlan) {
        public LoginResult {
            initialOtherPlayerStates = initialOtherPlayerStates == null
                    ? List.of() : List.copyOf(initialOtherPlayerStates);
            Objects.requireNonNull(restorePlan, "restorePlan");
        }
    }

    /** Combined per-tick server sync output: idle rigid projections plus throttled settling broadcasts. */
    public record TickSyncResult(List<IdleProjection> idleProjections, List<RelativeStateS2C> observerBroadcasts) {
        public TickSyncResult {
            idleProjections = idleProjections == null ? List.of() : List.copyOf(idleProjections);
            observerBroadcasts = observerBroadcasts == null ? List.of() : List.copyOf(observerBroadcasts);
        }
    }

    // =========================================================================
    // Internal Mutable State (Guarded by lock)
    // =========================================================================

    private static final class ConnectionState {
        UUID rememberedCarriageId;
        boolean awaitingCarriageDismount;
        long awaitingCarriageRestore;

        void rememberCarriage(UUID carriageId) {
            this.awaitingCarriageDismount = false;
            this.awaitingCarriageRestore = 0L;
            this.rememberedCarriageId = carriageId;
        }

        void beginDismount(UUID carriageId) {
            rememberCarriage(carriageId);
            this.awaitingCarriageDismount = true;
        }

        void beginRestore(UUID carriageId, long token) {
            rememberCarriage(carriageId);
            this.awaitingCarriageRestore = token;
        }

        boolean acknowledgeRestore(long token) {
            if (token != 0L && token == awaitingCarriageRestore) {
                awaitingCarriageRestore = 0L;
                return true;
            }
            return false;
        }

        boolean wasCarriedBy(UUID carriageId) {
            return carriageId != null && carriageId.equals(rememberedCarriageId);
        }

        void forget() {
            this.awaitingCarriageDismount = false;
            this.awaitingCarriageRestore = 0L;
            this.rememberedCarriageId = null;
        }
    }

    private static final class PendingLoginRestore {
        final SavedAnchor anchor;
        boolean teleported;

        PendingLoginRestore(SavedAnchor anchor, boolean teleported) {
            this.anchor = anchor;
            this.teleported = teleported;
        }
    }

    private record SentSync(RelativeStateS2C packet, boolean settling, WorldPoseSnapshot lastWorldPose) {}

    private final Object lock = new Object();
    private final Map<UUID, ActiveAttachment> standingByPlayer = new LinkedHashMap<>();
    private final Map<UUID, SeatedAttachment> seatedByPlayer = new LinkedHashMap<>();
    private final Map<UUID, ConnectionState> connectionByPlayer = new HashMap<>();
    private final Map<UUID, SentSync> lastPublishedByPlayer = new LinkedHashMap<>();
    private final Map<UUID, WorldPoseSnapshot> lastWorldPoseByPlayer = new HashMap<>();
    private final Map<UUID, PendingLoginRestore> pendingLoginRestores = new LinkedHashMap<>();
    private final Map<UUID, CarriageBoardingHistory> boardingHistoryByCarriage = new HashMap<>();
    private long restoreSequence = 0L;

    public ServerCarriagePlayerTracker() {}

    // =========================================================================
    // 1. Client -> Server Packet Handling (Zero Server Collision / Carry Validation)
    // =========================================================================

    /**
     * Handles {@link CarriagePlayerProtocol#PLAYER_RELATIVE_MOVE_C2S} with verbatim
     * {@code CarriagePlayerMovePacket} lifecycle and coordinate-domain semantics and ZERO server
     * collision or carry/movement validation.
     */
    public MoveResult handleMoveC2S(
            UUID playerId,
            PlayerContext player,
            RelativeMoveC2S msg,
            CarriageLookup carriages,
            long serverTick) {
        if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId)
                || player == null || msg == null || carriages == null) {
            return new MoveResult.Rejected(RejectionReason.NULL_OR_INVALID_INPUT);
        }
        if (!isFinite(msg.position()) || !Float.isFinite(msg.yaw()) || !Float.isFinite(msg.pitch())
                || !isFinite(msg.localDelta())) {
            return new MoveResult.Rejected(RejectionReason.NULL_OR_INVALID_INPUT);
        }
        if (!player.isEligibleForMoveBase()) {
            return new MoveResult.Rejected(RejectionReason.INELIGIBLE_PLAYER_STATE);
        }
        if (player.awaitingVanillaTeleport()) {
            return new MoveResult.Rejected(RejectionReason.AWAITING_VANILLA_TELEPORT);
        }

        synchronized (lock) {
            ConnectionState conn = connectionByPlayer.get(playerId);
            UUID restoreRemembered = conn != null ? conn.rememberedCarriageId : null;
            boolean matchedRestoreAck = false;
            if (conn != null && conn.awaitingCarriageRestore != 0L) {
                if (msg.restoreToken() != 0L && conn.acknowledgeRestore(msg.restoreToken())) {
                    matchedRestoreAck = true;
                } else {
                    return new MoveResult.Rejected(RejectionReason.AWAITING_RESTORE_ACK);
                }
            }

            ActiveAttachment active = standingByPlayer.get(playerId);
            if (!msg.attached()) {
                // Verbatim CarriagePlayerMovePacket lines 40-54:
                // Sync or lifecycle cleanup can already have removed Standing. The last
                // accepted identity still permits exactly one world-space exit report,
                // until any vanilla movement or server teleport revokes it.
                boolean owned = active != null && active.carriageId().equals(msg.carriageId());
                boolean remembered = conn != null && conn.wasCarriedBy(msg.carriageId());
                boolean restoreAbortWithNil = matchedRestoreAck && CarriagePlayerProtocol.isNilUuid(msg.carriageId());
                if (!owned && !remembered && !restoreAbortWithNil) {
                    return new MoveResult.Rejected(RejectionReason.NOT_CARRIED_BY_CARRIAGE);
                }
                if (!isValidWorldPosition(msg.position())) {
                    return new MoveResult.Rejected(RejectionReason.WORLD_OUT_OF_BOUNDS);
                }

                UUID detachedCarId = !CarriagePlayerProtocol.isNilUuid(msg.carriageId())
                        ? msg.carriageId()
                        : (active != null ? active.carriageId()
                                : (restoreRemembered != null ? restoreRemembered : CarriagePlayerProtocol.NIL_UUID));
                standingByPlayer.remove(playerId);
                forgetConnectionLocked(playerId);
                float worldYaw = wrapDegrees(msg.yaw());
                float pitch = wrapDegrees(msg.pitch());
                Optional<RelativeStateS2C> detachBroadcast = emitDetachIfPublishedLocked(
                        playerId, new WorldPoseSnapshot(msg.position(), worldYaw, pitch), serverTick);
                return new MoveResult.AcceptedDetach(
                        detachedCarId, msg.position(), worldYaw, pitch, msg.onGround(), detachBroadcast);
            }

            // Attached branch (verbatim CarriagePlayerMovePacket lines 56-80; zero collision/carry checks!)
            if (!player.isEligibleForAttached()) {
                return new MoveResult.Rejected(RejectionReason.INELIGIBLE_PLAYER_STATE);
            }
            Optional<LiveCarriage> carOpt = carriages.find(msg.carriageId());
            if (carOpt == null || carOpt.isEmpty()) {
                return new MoveResult.Rejected(RejectionReason.CARRIAGE_NOT_FOUND);
            }
            LiveCarriage car = carOpt.get();
            if (!car.dimensionId().equals(player.dimensionId())) {
                return new MoveResult.Rejected(RejectionReason.DIMENSION_MISMATCH);
            }

            SupportFrame frame = car.frame();
            Vec worldPos = frame.world(msg.position());
            if (!isValidWorldPosition(worldPos)) {
                return new MoveResult.Rejected(RejectionReason.WORLD_OUT_OF_BOUNDS);
            }

            // A seat handoff owns the carriage identity but has no earlier client-local feet.
            // Its first position (and any carriage switch) is placement, not a walking/jumping delta.
            boolean hadStandingLocalOnSameCar = active != null
                    && active.hasClientLocal()
                    && active.carriageId().equals(car.carriageId());
            Vec localMovement = hadStandingLocalOnSameCar
                    ? msg.position().subtract(active.localPos())
                    : Vec.ZERO;
            Vec worldMovement = frame.rotateVectorToWorld(localMovement);
            if (!isFinite(localMovement) || !isFinite(worldMovement)) {
                return new MoveResult.Rejected(RejectionReason.NON_FINITE_DELTA);
            }

            float localYaw = wrapDegrees(msg.yaw());
            float pitch = wrapDegrees(msg.pitch());
            float worldYaw = wrapDegrees((float) Math.toDegrees(frame.yawRadians()) + localYaw);

            standingByPlayer.put(playerId, ActiveAttachment.standing(
                    car.carriageId(), car.trainId(), car.dimensionId(),
                    msg.position(), localYaw, pitch, msg.onGround(), serverTick));
            recordLastWorldPoseLocked(playerId, worldPos, worldYaw, pitch);
            connectionForLocked(playerId).rememberCarriage(car.carriageId());

            return new MoveResult.AcceptedAttached(
                    car.carriageId(), car.trainId(), worldPos,
                    localMovement, worldMovement, worldYaw, pitch, msg.onGround());
        }
    }

    /**
     * Handles standalone {@link CarriagePlayerProtocol#PLAYER_RESTORE_ACK_C2S}
     * (1:1 parity with {@code CarriageRestoreAckPacket}).
     */
    public boolean handleRestoreAck(UUID playerId, RestoreAckC2S msg) {
        if (msg == null) {
            return false;
        }
        return handleRestoreAck(playerId, msg.restoreToken());
    }

    /**
     * Completes a pending login restore handoff when {@code token != 0} matches the player's
     * armed restore sequence token.
     */
    public boolean handleRestoreAck(UUID playerId, long token) {
        if (playerId == null || token == 0L) {
            return false;
        }
        synchronized (lock) {
            ConnectionState conn = connectionByPlayer.get(playerId);
            return conn != null && conn.acknowledgeRestore(token);
        }
    }

    // =========================================================================
    // 2. Seat Mount / Dismount Lifecycle Transitions (ADAPT-07)
    // =========================================================================

    /**
     * Records that {@code playerId} mounted a running-carriage seat, IMMEDIATELY detaching any
     * standing anchor and clearing standing handoff grants so observers stop standing interpolation.
     */
    public Optional<RelativeStateS2C> onPlayerMountedSeat(
            UUID playerId,
            SeatedAttachment seat,
            WorldPoseSnapshot detachWorldPose,
            long serverTick) {
        if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId)) {
            return Optional.empty();
        }
        synchronized (lock) {
            standingByPlayer.remove(playerId);
            forgetConnectionLocked(playerId);
            if (seat != null) {
                seatedByPlayer.put(playerId, seat);
            } else {
                seatedByPlayer.remove(playerId);
            }
            return emitDetachIfPublishedLocked(playerId, detachWorldPose, serverTick);
        }
    }

    /** Convenience overload detaching any standing anchor when a player mounts any seat/vehicle. */
    public Optional<RelativeStateS2C> onPlayerMountedSeat(
            UUID playerId, WorldPoseSnapshot detachWorldPose, long serverTick) {
        return onPlayerMountedSeat(playerId, null, detachWorldPose, serverTick);
    }

    /**
     * Records that {@code playerId} dismounted from a seat on {@code carriageId}:
     * removes seated state, installs identity-only carriage ownership ({@code localPos == null})
     * with an optional {@code safeLocalFeetHint} (for premature-logout saving only), and arms
     * {@code awaitingCarriageDismount} so stale vanilla {@code MovePlayer} / seated {@code Rot}
     * packets cannot overtake the client's first post-dismount carriage report.
     */
    public void onPlayerDismountedSeat(
            UUID playerId,
            UUID carriageId,
            UUID trainId,
            String dimensionId,
            Vec safeLocalFeetHint,
            long serverTick) {
        if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId)) {
            return;
        }
        synchronized (lock) {
            seatedByPlayer.remove(playerId);
            if (carriageId == null || CarriagePlayerProtocol.isNilUuid(carriageId)) {
                standingByPlayer.remove(playerId);
                forgetConnectionLocked(playerId);
                if (!lastPublishedByPlayer.containsKey(playerId)) {
                    lastWorldPoseByPlayer.remove(playerId);
                }
                return;
            }
            Vec validHint = (safeLocalFeetHint != null && isFinite(safeLocalFeetHint)) ? safeLocalFeetHint : null;
            standingByPlayer.put(playerId, ActiveAttachment.pendingDismount(
                    carriageId, trainId, dimensionId, validHint, serverTick));
            connectionForLocked(playerId).beginDismount(carriageId);
        }
    }

    /** Convenience overload without a precomputed local-feet hint. */
    public void onPlayerDismountedSeat(
            UUID playerId, UUID carriageId, UUID trainId, String dimensionId, long serverTick) {
        onPlayerDismountedSeat(playerId, carriageId, trainId, dimensionId, null, serverTick);
    }

    // =========================================================================
    // 3. Connection Handoff, Vanilla Movement, Teleport & Lifecycle Cleanup
    // =========================================================================

    /** Verbatim {@code MixinCarriedPlayerConnection.hexie$canCarry()}. */
    public boolean canCarry(UUID playerId, boolean awaitingVanillaTeleport) {
        if (playerId == null || awaitingVanillaTeleport) {
            return false;
        }
        synchronized (lock) {
            ConnectionState conn = connectionByPlayer.get(playerId);
            return conn == null || conn.awaitingCarriageRestore == 0L;
        }
    }

    public boolean isAwaitingCarriageDismount(UUID playerId) {
        if (playerId == null) return false;
        synchronized (lock) {
            ConnectionState conn = connectionByPlayer.get(playerId);
            return conn != null && conn.awaitingCarriageDismount;
        }
    }

    public boolean isAwaitingCarriageRestore(UUID playerId) {
        if (playerId == null) return false;
        synchronized (lock) {
            ConnectionState conn = connectionByPlayer.get(playerId);
            return conn != null && conn.awaitingCarriageRestore != 0L;
        }
    }

    public long awaitingRestoreToken(UUID playerId) {
        if (playerId == null) return 0L;
        synchronized (lock) {
            ConnectionState conn = connectionByPlayer.get(playerId);
            return conn != null ? conn.awaitingCarriageRestore : 0L;
        }
    }

    /** Verbatim {@code MixinCarriedPlayerConnection.hexie$wasCarriedBy}. */
    public boolean wasCarriedBy(UUID playerId, UUID carriageId) {
        if (playerId == null || carriageId == null || CarriagePlayerProtocol.isNilUuid(carriageId)) {
            return false;
        }
        synchronized (lock) {
            ConnectionState conn = connectionByPlayer.get(playerId);
            return conn != null && conn.wasCarriedBy(carriageId);
        }
    }

    /**
     * Verbatim {@code MixinCarriedPlayerConnection.hexie$ordinaryMovement} &amp;
     * {@code hexie$waitingForClientHandoff}: suppresses stale vanilla {@code MovePlayer} packets
     * during an active seat-dismount or login-restore handoff; otherwise ends carriage following
     * and revokes the remembered carriage exit grant so it can never be reused.
     */
    public VanillaMoveDecision onVanillaMovePacket(
            UUID playerId,
            PlayerContext player,
            boolean rememberedCarriageAlive,
            WorldPoseSnapshot currentWorldPose,
            long serverTick) {
        if (playerId == null || player == null) {
            return new VanillaMoveDecision(false, Optional.empty());
        }
        synchronized (lock) {
            if (isWaitingForClientHandoffLocked(playerId, player, rememberedCarriageAlive)) {
                return new VanillaMoveDecision(true, Optional.empty());
            }
            forgetConnectionLocked(playerId);
            standingByPlayer.remove(playerId);
            Optional<RelativeStateS2C> detach = emitDetachIfPublishedLocked(playerId, currentWorldPose, serverTick);
            return new VanillaMoveDecision(false, detach);
        }
    }

    /**
     * Verbatim {@code MixinCarriedPlayerConnection.hexie$endCarriageMovement}: any non-restore
     * server teleport immediately cancels carriage following, pending handoffs, and exit grants.
     */
    public Optional<RelativeStateS2C> onServerTeleport(
            UUID playerId,
            boolean isRestoreTeleport,
            WorldPoseSnapshot currentWorldPose,
            long serverTick) {
        if (playerId == null || isRestoreTeleport) {
            return Optional.empty();
        }
        synchronized (lock) {
            forgetConnectionLocked(playerId);
            standingByPlayer.remove(playerId);
            pendingLoginRestores.remove(playerId);
            return emitDetachIfPublishedLocked(playerId, currentWorldPose, serverTick);
        }
    }

    /** Cleans up all active/pending carriage state on player death. */
    public Optional<RelativeStateS2C> onPlayerDeath(
            UUID playerId, WorldPoseSnapshot currentWorldPose, long serverTick) {
        if (playerId == null) {
            return Optional.empty();
        }
        synchronized (lock) {
            forgetConnectionLocked(playerId);
            standingByPlayer.remove(playerId);
            seatedByPlayer.remove(playerId);
            pendingLoginRestores.remove(playerId);
            return emitDetachIfPublishedLocked(playerId, currentWorldPose, serverTick);
        }
    }

    /**
     * Cleans up active/pending carriage state on external dimension change while ignoring
     * only tracker-initiated restore teleports ({@code isRestoreTeleport == true}).
     */
    public Optional<RelativeStateS2C> onPlayerChangedDimension(
            UUID playerId,
            boolean isRestoreTeleport,
            WorldPoseSnapshot currentWorldPose,
            long serverTick) {
        if (playerId == null || isRestoreTeleport) {
            return Optional.empty();
        }
        synchronized (lock) {
            forgetConnectionLocked(playerId);
            standingByPlayer.remove(playerId);
            seatedByPlayer.remove(playerId);
            pendingLoginRestores.remove(playerId);
            return emitDetachIfPublishedLocked(playerId, currentWorldPose, serverTick);
        }
    }

    /** Verbatim {@code CarriagePlayerPersistence.cloned}: discards pending restore on player clone/respawn. */
    public void onPlayerCloned(UUID playerId) {
        if (playerId == null) {
            return;
        }
        synchronized (lock) {
            forgetConnectionLocked(playerId);
            standingByPlayer.remove(playerId);
            seatedByPlayer.remove(playerId);
            pendingLoginRestores.remove(playerId);
            lastPublishedByPlayer.remove(playerId);
            lastWorldPoseByPlayer.remove(playerId);
        }
    }

    /** Explicit detach helper for external lifecycle callers. */
    public Optional<RelativeStateS2C> detachPlayer(
            UUID playerId, WorldPoseSnapshot currentWorldPose, long serverTick) {
        if (playerId == null) {
            return Optional.empty();
        }
        synchronized (lock) {
            standingByPlayer.remove(playerId);
            forgetConnectionLocked(playerId);
            return emitDetachIfPublishedLocked(playerId, currentWorldPose, serverTick);
        }
    }

    // =========================================================================
    // 4. Relative-Position-First Logout Persistence & Login Restoration
    // =========================================================================

    public boolean hasPendingLoginRestore(UUID playerId) {
        if (playerId == null) return false;
        synchronized (lock) {
            return pendingLoginRestores.containsKey(playerId);
        }
    }

    public Optional<UUID> pendingRestoreCarriageId(UUID playerId) {
        if (playerId == null) return Optional.empty();
        synchronized (lock) {
            PendingLoginRestore pending = pendingLoginRestores.get(playerId);
            return pending == null ? Optional.empty() : Optional.of(pending.anchor.carriageId());
        }
    }

    public boolean isPendingLoginRestoreTeleported(UUID playerId) {
        if (playerId == null) return false;
        synchronized (lock) {
            PendingLoginRestore pending = pendingLoginRestores.get(playerId);
            return pending != null && pending.teleported;
        }
    }

    public void cancelPendingLoginRestore(UUID playerId) {
        if (playerId == null) return;
        synchronized (lock) {
            pendingLoginRestores.remove(playerId);
        }
    }

    /**
     * Captures a player's logout anchor with relative-position priority:
     * <ol>
     *   <li>If a login restore is still pending, returns {@link Optional#empty()} so callers preserve
     *       the existing persisted anchor (check {@link #hasPendingLoginRestore(UUID)} or use
     *       {@link #onPlayerLogout}).</li>
     *   <li>Priority 1: seated inside a running carriage (using {@code liveSeatOverride} when provided,
     *       else tracked {@link SeatedAttachment}), preserving exact {@code eyeHeightOffset}.</li>
     *   <li>Priority 2: standing inside a running carriage, OR identity-only pending seat dismount
     *       (using its local hint or save-only {@code frame.local(fallbackWorldPos)}).</li>
     *   <li>Priority 3: not attached -> {@link Optional#empty()}.</li>
     * </ol>
     */
    public Optional<SavedAnchor> captureLogoutAnchor(
            UUID playerId,
            SeatedAttachment liveSeatOverride,
            WorldPoseSnapshot currentWorldPose,
            String playerDimensionId,
            CarriageLookup carriages) {
        if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId) || currentWorldPose == null) {
            return Optional.empty();
        }
        synchronized (lock) {
            return captureLogoutAnchorLocked(playerId, liveSeatOverride, currentWorldPose, playerDimensionId, carriages);
        }
    }

    /**
     * Captures the logout anchor (preserving any already-persisted anchor during server shutdown or
     * while a login restore is still pending), clears all session tracking maps for {@code playerId},
     * and returns any detach broadcast needed for observers.
     */
    public LogoutResult onPlayerLogout(
            UUID playerId,
            SeatedAttachment liveSeatOverride,
            WorldPoseSnapshot currentWorldPose,
            String playerDimensionId,
            CarriageLookup carriages,
            boolean serverShuttingDown,
            long serverTick) {
        if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId)) {
            return new LogoutResult(false, Optional.empty(), Optional.empty());
        }
        synchronized (lock) {
            if (serverShuttingDown) {
                clearPlayerSessionLocked(playerId);
                return new LogoutResult(true, Optional.empty(), Optional.empty());
            }
            if (pendingLoginRestores.containsKey(playerId)) {
                Optional<RelativeStateS2C> detach = emitDetachIfPublishedLocked(playerId, currentWorldPose, serverTick);
                clearPlayerSessionLocked(playerId);
                return new LogoutResult(true, Optional.empty(), detach);
            }
            Optional<SavedAnchor> anchor = currentWorldPose != null
                    ? captureLogoutAnchorLocked(playerId, liveSeatOverride, currentWorldPose, playerDimensionId, carriages)
                    : Optional.empty();
            Optional<RelativeStateS2C> detach = emitDetachIfPublishedLocked(playerId, currentWorldPose, serverTick);
            clearPlayerSessionLocked(playerId);
            return new LogoutResult(false, anchor, detach);
        }
    }

    /**
     * Handles player login (Phase 1 of {@code CarriagePlayerPersistence}): snapshots all other
     * currently standing players for the joining observer, parks {@code savedAnchor} in
     * {@code pendingLoginRestores} ({@code teleported = false}), and resolves ONLY Phase-1
     * ({@link RestorePlan.WaitForCarriage}, {@link RestorePlan.TeleportToCarriage},
     * {@link RestorePlan.FallbackWorld}, or {@link RestorePlan.None}) — never completing
     * {@link RestorePlan.RestoreStanding} or {@link RestorePlan.RestoreSeated} before vanilla
     * teleport ACK.
     */
    public LoginResult onPlayerLogin(
            UUID playerId,
            Optional<SavedAnchor> savedAnchor,
            RestoreCarriageResolver resolver,
            long serverTick) {
        if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId)) {
            return new LoginResult(List.of(), new RestorePlan.None());
        }
        synchronized (lock) {
            List<RelativeStateS2C> others = snapshotStandingStatesLocked(playerId, serverTick);
            if (savedAnchor == null || savedAnchor.isEmpty() || resolver == null) {
                pendingLoginRestores.remove(playerId);
                return new LoginResult(others, new RestorePlan.None());
            }
            PendingLoginRestore pending = new PendingLoginRestore(savedAnchor.get(), false);
            pendingLoginRestores.put(playerId, pending);
            RestorePlan plan = evaluateRestorePhase1Locked(playerId, pending, resolver);
            return new LoginResult(others, plan);
        }
    }

    /**
     * Advances a parked two-phase login restoration (convenience overload defaulting
     * {@code carriageTracked = true}).
     */
    public RestorePlan tickPendingLoginRestore(
            UUID playerId,
            PlayerContext player,
            RestoreCarriageResolver resolver,
            long serverTick) {
        return tickPendingLoginRestore(playerId, player, resolver, true, serverTick);
    }

    /**
     * Advances a parked two-phase login restoration matching {@code CarriagePlayerPersistence.restore}:
     * <ul>
     *   <li>Phase 1 ({@code !teleported}): waits for the carriage to become live and returns
     *       {@link RestorePlan.TeleportToCarriage} (setting {@code teleported = true} while keeping
     *       the entry in {@code pendingLoginRestores}).</li>
     *   <li>Phase 2 ({@code teleported == true}): waits until {@code !player.awaitingVanillaTeleport()}
     *       (and {@code carriageTracked == true} for seated anchors), then removes
     *       {@code pendingLoginRestores} and returns {@link RestorePlan.RestoreSeated} or
     *       {@link RestorePlan.RestoreStanding} (allocating {@code restoreToken} and arming
     *       {@code awaitingCarriageRestore}).</li>
     * </ul>
     */
    public RestorePlan tickPendingLoginRestore(
            UUID playerId,
            PlayerContext player,
            RestoreCarriageResolver resolver,
            boolean carriageTracked,
            long serverTick) {
        if (playerId == null || resolver == null) {
            return new RestorePlan.None();
        }
        synchronized (lock) {
            PendingLoginRestore pending = pendingLoginRestores.get(playerId);
            if (pending == null) {
                return new RestorePlan.None();
            }
            if (player == null || !player.alive() || player.removed()) {
                pendingLoginRestores.remove(playerId);
                return new RestorePlan.None();
            }
            return evaluateRestoreTickLocked(playerId, pending, player, resolver, carriageTracked, serverTick);
        }
    }

    /**
     * Verbatim {@code CarriagePlayerPersistence.java:164,193} fallback: when a Phase-2
     * {@link RestorePlan.RestoreSeated} cannot mount its saved seat (block missing/changed or
     * occupied by another player), cleanly clears the speculative seated entry and completes
     * standing restoration at the saved local coordinates with a fresh {@code restoreToken}.
     */
    public RestorePlan fallbackSeatedRestoreToStanding(
            UUID playerId,
            RestorePlan.RestoreSeated failedSeated,
            CarriageLookup carriages,
            long serverTick) {
        if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId)
                || failedSeated == null || carriages == null) {
            return new RestorePlan.None();
        }
        synchronized (lock) {
            seatedByPlayer.remove(playerId);
            pendingLoginRestores.remove(playerId);
            Optional<LiveCarriage> liveOpt = carriages.find(failedSeated.carriageId());
            if (liveOpt == null || liveOpt.isEmpty()) {
                return fallbackWorldPlan(failedSeated);
            }
            LiveCarriage car = liveOpt.get();
            Vec worldPos = car.frame().world(failedSeated.localPos());
            if (!isValidWorldPosition(worldPos)) {
                return fallbackWorldPlan(failedSeated);
            }
            if (!Float.isFinite(failedSeated.worldYaw()) || !Float.isFinite(failedSeated.pitch())) {
                return new RestorePlan.None();
            }
            UUID liveTrainId = car.trainId() != null ? car.trainId() : failedSeated.trainId();
            float localYaw = wrapDegrees(failedSeated.worldYaw() - (float) Math.toDegrees(car.frame().yawRadians()));
            float worldYaw = wrapDegrees((float) Math.toDegrees(car.frame().yawRadians()) + localYaw);
            return completeStandingRestoreLocked(
                    playerId, car, liveTrainId, failedSeated.localPos(),
                    localYaw, wrapDegrees(failedSeated.pitch()), worldPos, worldYaw, serverTick);
        }
    }

    /**
     * SavedAnchor overload of {@link #fallbackSeatedRestoreToStanding(UUID, RestorePlan.RestoreSeated, CarriageLookup, long)}.
     */
    public RestorePlan fallbackSeatedRestoreToStanding(
            UUID playerId,
            SavedAnchor anchor,
            CarriageLookup carriages,
            long serverTick) {
        if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId)
                || anchor == null || carriages == null) {
            return new RestorePlan.None();
        }
        synchronized (lock) {
            seatedByPlayer.remove(playerId);
            pendingLoginRestores.remove(playerId);
            Optional<LiveCarriage> liveOpt = carriages.find(anchor.carriageId());
            if (liveOpt == null || liveOpt.isEmpty()) {
                return fallbackWorldPlan(anchor);
            }
            LiveCarriage car = liveOpt.get();
            Vec worldPos = car.frame().world(anchor.localPos());
            if (!isValidWorldPosition(worldPos)) {
                return fallbackWorldPlan(anchor);
            }
            UUID liveTrainId = car.trainId() != null ? car.trainId() : anchor.trainId();
            float worldYaw = wrapDegrees((float) Math.toDegrees(car.frame().yawRadians()) + anchor.localYaw());
            return completeStandingRestoreLocked(
                    playerId, car, liveTrainId, anchor.localPos(),
                    anchor.localYaw(), anchor.pitch(), worldPos, worldYaw, serverTick);
        }
    }

    // =========================================================================
    // 5. Server Tick: Idle Projection & Exact CarriagePlayerSync Settling Sync
    // =========================================================================

    /**
     * Computes rigid server-side idle pose projections for motionless standing players (keeping
     * server world coordinates and chunk tracking aligned with moving trains without any collision
     * or movement validation). Removes standing entries whose carriage disappeared while preserving
     * their remembered carriage identity for one final world-exit report.
     */
    public List<IdleProjection> projectIdlePoses(CarriageLookup carriages) {
        if (carriages == null) {
            return List.of();
        }
        synchronized (lock) {
            if (standingByPlayer.isEmpty()) {
                return List.of();
            }
            List<IdleProjection> out = new ArrayList<>(standingByPlayer.size());
            for (Iterator<Map.Entry<UUID, ActiveAttachment>> it = standingByPlayer.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<UUID, ActiveAttachment> entry = it.next();
                UUID playerId = entry.getKey();
                ActiveAttachment att = entry.getValue();
                Optional<LiveCarriage> carOpt = carriages.find(att.carriageId());
                if (carOpt == null || carOpt.isEmpty()) {
                    // Carriage disappeared: remove standing record (sync tick will publish detach),
                    // leaving rememberedCarriageId intact for one final client world-exit report.
                    it.remove();
                    if (!lastPublishedByPlayer.containsKey(playerId)) {
                        lastWorldPoseByPlayer.remove(playerId);
                    }
                    continue;
                }
                LiveCarriage car = carOpt.get();
                if (!car.dimensionId().equals(att.dimensionId())) {
                    // Carriage dimension no longer matches standing attachment (CarriagePlayerSupport.java:130).
                    it.remove();
                    if (!lastPublishedByPlayer.containsKey(playerId)) {
                        lastWorldPoseByPlayer.remove(playerId);
                    }
                    continue;
                }
                if (!att.hasClientLocal()) {
                    // Identity-only seat dismount handoff: never place or advance server player yet.
                    continue;
                }
                ConnectionState conn = connectionByPlayer.get(playerId);
                if (conn != null && conn.awaitingCarriageRestore != 0L) {
                    continue;
                }
                Vec worldPos = car.frame().world(att.localPos());
                if (!isValidWorldPosition(worldPos)) {
                    continue;
                }
                float worldYaw = wrapDegrees((float) Math.toDegrees(car.frame().yawRadians()) + att.localYaw());
                recordLastWorldPoseLocked(playerId, worldPos, worldYaw, att.pitch());
                out.add(new IdleProjection(playerId, att.carriageId(), worldPos, worldYaw, att.pitch()));
            }
            return List.copyOf(out);
        }
    }

    /**
     * Runs the exact {@code CarriagePlayerSync.tick} publishing algorithm:
     * <ul>
     *   <li>Publishes immediately on carriage attach, gangway switch, or detach.</li>
     *   <li>Throttles continuing motion on the same carriage to {@link #SYNC_UPDATE_INTERVAL_TICKS} (3 ticks).</li>
     *   <li>Emits one final equal-state settling sample after movement stops, then zero idle traffic.</li>
     * </ul>
     */
    public List<RelativeStateS2C> collectSyncBroadcasts(
            long serverTick, Function<UUID, WorldPoseSnapshot> worldPoseLookup) {
        synchronized (lock) {
            if (standingByPlayer.isEmpty() && lastPublishedByPlayer.isEmpty()) {
                return List.of();
            }
            Set<UUID> candidates = new HashSet<>(standingByPlayer.size() + lastPublishedByPlayer.size());
            candidates.addAll(standingByPlayer.keySet());
            candidates.addAll(lastPublishedByPlayer.keySet());

            List<RelativeStateS2C> broadcasts = new ArrayList<>();
            for (UUID playerId : candidates) {
                SentSync previous = lastPublishedByPlayer.get(playerId);
                ActiveAttachment att = standingByPlayer.get(playerId);
                ActiveAttachment standing = (att != null && att.hasClientLocal()) ? att : null;
                if (standing == null && previous == null) {
                    continue;
                }

                if (standing == null) {
                    // Detached from carriage -> publish immediate detach sample and forget sent state.
                    WorldPoseSnapshot fallback = worldPoseLookup != null ? worldPoseLookup.apply(playerId) : null;
                    emitDetachIfPublishedLocked(playerId, fallback, serverTick).ifPresent(broadcasts::add);
                    continue;
                }

                boolean changedCar = previous == null
                        || !previous.packet().attached()
                        || !previous.packet().carriageId().equals(standing.carriageId());
                boolean moved = !changedCar && (
                        !previous.packet().position().equals(standing.localPos())
                                || Float.compare(previous.packet().yaw(), standing.localYaw()) != 0
                                || Float.compare(previous.packet().pitch(), standing.pitch()) != 0);
                if (!changedCar) {
                    long elapsed = serverTick - previous.packet().sampleTick();
                    if ((elapsed >= 0L && elapsed < SYNC_UPDATE_INTERVAL_TICKS)
                            || (!moved && !previous.settling())) {
                        continue;
                    }
                }

                RelativeStateS2C packet = new RelativeStateS2C(
                        playerId, true, standing.carriageId(),
                        standing.localPos(), standing.localYaw(), standing.pitch(),
                        false, serverTick, 0L);
                broadcasts.add(packet);
                WorldPoseSnapshot worldPose = lastWorldPoseByPlayer.get(playerId);
                if (worldPose == null && previous != null) {
                    worldPose = previous.lastWorldPose();
                }
                lastPublishedByPlayer.put(playerId, new SentSync(packet, moved, worldPose));
            }
            return broadcasts.isEmpty() ? List.of() : List.copyOf(broadcasts);
        }
    }

    /**
     * Combined post-simulation server tick helper: prunes standing records whose players became
     * ineligible or switched dimensions, projects idle server poses for motionless attached players,
     * and emits {@link #SYNC_UPDATE_INTERVAL_TICKS}-throttled settling observer broadcasts.
     */
    public TickSyncResult tickServer(
            long serverTick,
            CarriageLookup carriages,
            Function<UUID, PlayerContext> playerContextLookup,
            Function<UUID, WorldPoseSnapshot> worldPoseLookup) {
        synchronized (lock) {
            if (playerContextLookup != null && !standingByPlayer.isEmpty()) {
                for (Iterator<Map.Entry<UUID, ActiveAttachment>> it = standingByPlayer.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<UUID, ActiveAttachment> entry = it.next();
                    UUID playerId = entry.getKey();
                    ActiveAttachment att = entry.getValue();
                    PlayerContext ctx = playerContextLookup.apply(playerId);
                    if (ctx == null || !ctx.alive() || ctx.removed()) {
                        it.remove();
                        seatedByPlayer.remove(playerId);
                        forgetConnectionLocked(playerId);
                        if (!lastPublishedByPlayer.containsKey(playerId)) {
                            lastWorldPoseByPlayer.remove(playerId);
                        }
                        continue;
                    }
                    if (!ctx.isEligibleForAttached() || !att.dimensionId().equals(ctx.dimensionId())) {
                        it.remove();
                        if (!lastPublishedByPlayer.containsKey(playerId)) {
                            lastWorldPoseByPlayer.remove(playerId);
                        }
                    }
                }
            }
            List<IdleProjection> projections = carriages != null ? projectIdlePoses(carriages) : List.of();
            List<RelativeStateS2C> broadcasts = collectSyncBroadcasts(serverTick, worldPoseLookup);
            return new TickSyncResult(projections, broadcasts);
        }
    }

    /** Verbatim {@code CarriagePlayerSync.startTracking} (observer begins tracking another player). */
    public Optional<RelativeStateS2C> onObserverStartTrackingPlayer(
            UUID observerId, UUID targetPlayerId, long serverTick) {
        if (targetPlayerId == null || targetPlayerId.equals(observerId)) {
            return Optional.empty();
        }
        synchronized (lock) {
            ActiveAttachment att = standingByPlayer.get(targetPlayerId);
            if (att == null || !att.hasClientLocal()) {
                return Optional.empty();
            }
            return Optional.of(new RelativeStateS2C(
                    targetPlayerId, true, att.carriageId(),
                    att.localPos(), att.localYaw(), att.pitch(),
                    false, serverTick, 0L));
        }
    }

    /** Verbatim {@code CarriagePlayerSync.startTracking} (observer begins tracking a carriage). */
    public List<RelativeStateS2C> onObserverStartTrackingCarriage(
            UUID observerId, UUID carriageId, long serverTick) {
        if (carriageId == null || CarriagePlayerProtocol.isNilUuid(carriageId)) {
            return List.of();
        }
        synchronized (lock) {
            List<RelativeStateS2C> out = new ArrayList<>();
            for (Map.Entry<UUID, ActiveAttachment> entry : standingByPlayer.entrySet()) {
                UUID pid = entry.getKey();
                if (pid.equals(observerId)) continue;
                ActiveAttachment att = entry.getValue();
                if (att.hasClientLocal() && carriageId.equals(att.carriageId())) {
                    out.add(new RelativeStateS2C(
                            pid, true, att.carriageId(),
                            att.localPos(), att.localYaw(), att.pitch(),
                            false, serverTick, 0L));
                }
            }
            return out.isEmpty() ? List.of() : List.copyOf(out);
        }
    }

    /** Returns current standing states of all other online players for a joining observer. */
    public List<RelativeStateS2C> snapshotStandingStatesForObserver(UUID observerId, long serverTick) {
        synchronized (lock) {
            return snapshotStandingStatesLocked(observerId, serverTick);
        }
    }

    // =========================================================================
    // 6. Carriage Removal & Boarding History Retention (GAP-C02)
    // =========================================================================

    /**
     * Cleans up boarding history and active attachments when a carriage is removed or picked up.
     * Remembered standing carriage identities are retained so clients can send one clean world-exit
     * report until superseded by vanilla movement.
     */
    public List<RelativeStateS2C> onCarriageRemoved(
            UUID carriageId, Function<UUID, WorldPoseSnapshot> worldPoseLookup, long serverTick) {
        if (carriageId == null || CarriagePlayerProtocol.isNilUuid(carriageId)) {
            return List.of();
        }
        synchronized (lock) {
            boardingHistoryByCarriage.remove(carriageId);
            seatedByPlayer.entrySet().removeIf(e -> carriageId.equals(e.getValue().carriageId()));
            List<RelativeStateS2C> detachBroadcasts = new ArrayList<>();
            for (Iterator<Map.Entry<UUID, ActiveAttachment>> it = standingByPlayer.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<UUID, ActiveAttachment> entry = it.next();
                if (!carriageId.equals(entry.getValue().carriageId())) {
                    continue;
                }
                UUID pid = entry.getKey();
                it.remove();
                WorldPoseSnapshot fallback = worldPoseLookup != null ? worldPoseLookup.apply(pid) : null;
                emitDetachIfPublishedLocked(pid, fallback, serverTick).ifPresent(detachBroadcasts::add);
            }
            return detachBroadcasts.isEmpty() ? List.of() : List.copyOf(detachBroadcasts);
        }
    }

    /** Records a carriage pose sample into its {@link CarriageBoardingHistory} (no player physics). */
    public long recordCarriageBoardingSample(
            UUID carriageId, long tick, Point3 position, Point3 velocity, Quat rotation) {
        Objects.requireNonNull(carriageId, "carriageId");
        synchronized (lock) {
            return boardingHistoryByCarriage
                    .computeIfAbsent(carriageId, ignored -> new CarriageBoardingHistory())
                    .record(tick, position, velocity, rotation);
        }
    }

    /** Vec overload of {@link #recordCarriageBoardingSample(UUID, long, Point3, Point3, Quat)}. */
    public long recordCarriageBoardingSample(
            UUID carriageId, long tick, Vec position, Vec velocity, Quat rotation) {
        Objects.requireNonNull(carriageId, "carriageId");
        synchronized (lock) {
            return boardingHistoryByCarriage
                    .computeIfAbsent(carriageId, ignored -> new CarriageBoardingHistory())
                    .record(tick, position, velocity, rotation);
        }
    }

    /**
     * Verbatim {@code SnapshotCarriageBoarding.retainTrackingForBoarding}: keeps a carriage tracked
     * for {@code playerId} while they are attached (seated, standing, or awaiting dismount) OR while
     * the carriage was within {@code trackingRange} during the {@value CarriageBoardingHistory#MAX_AGE_TICKS}-tick
     * boarding grace window.
     */
    public boolean retainTrackingForBoarding(
            UUID playerId,
            UUID carriageId,
            String playerDimensionId,
            String carriageDimensionId,
            Vec playerPos,
            double trackingRange,
            long nowTick) {
        if (playerId == null || carriageId == null || CarriagePlayerProtocol.isNilUuid(carriageId)) {
            return false;
        }
        if (playerPos == null || !isFinite(playerPos)) {
            return false;
        }
        String normPlayerDim = normalizeDimensionId(playerDimensionId);
        String normCarDim = normalizeDimensionId(carriageDimensionId);
        if (!normPlayerDim.equals(normCarDim)) {
            return false;
        }
        synchronized (lock) {
            if (isAttachedToCarriageLocked(playerId, carriageId)) {
                return true;
            }
            CarriageBoardingHistory history = boardingHistoryByCarriage.get(carriageId);
            return history != null && history.wasInTrackingRange(playerPos, trackingRange, nowTick);
        }
    }

    /** Prunes expired boarding-history samples across all tracked carriages. */
    public void pruneBoardingHistory(long nowTick) {
        synchronized (lock) {
            for (Iterator<Map.Entry<UUID, CarriageBoardingHistory>> it = boardingHistoryByCarriage.entrySet().iterator();
                 it.hasNext(); ) {
                CarriageBoardingHistory history = it.next().getValue();
                history.prune(nowTick);
                if (history.isEmpty()) {
                    it.remove();
                }
            }
        }
    }

    // =========================================================================
    // 7. Read-Only Queries & Lifecycle Reset
    // =========================================================================

    /** True iff {@code playerId} has a client-resolved standing local position on a carriage. */
    public boolean isStanding(UUID playerId) {
        if (playerId == null) return false;
        synchronized (lock) {
            ActiveAttachment att = standingByPlayer.get(playerId);
            return att != null && att.hasClientLocal();
        }
    }

    /**
     * True iff the client owns {@code playerId}'s travel (both while standing on a carriage and
     * during seat-dismount handoff — matching {@code MixinCarriagePlayerTravel}).
     */
    public boolean isCarried(UUID playerId) {
        if (playerId == null) return false;
        synchronized (lock) {
            return standingByPlayer.containsKey(playerId);
        }
    }

    /** True iff {@code playerId} is seated on, standing on, or awaiting dismount from any carriage. */
    public boolean isAttached(UUID playerId) {
        return attachedCarriageId(playerId).isPresent();
    }

    /** Returns the carriage UUID iff {@code playerId} is standing with a client-resolved local position. */
    public Optional<UUID> standingCarriageId(UUID playerId) {
        if (playerId == null) return Optional.empty();
        synchronized (lock) {
            ActiveAttachment att = standingByPlayer.get(playerId);
            return (att != null && att.hasClientLocal()) ? Optional.of(att.carriageId()) : Optional.empty();
        }
    }

    /**
     * Ownership-only lookup matching {@code CarriagePlayerSupport.attachedCarriage}: returns the
     * carriage UUID when the player is seated on, standing on, or awaiting seat-dismount handoff
     * from a carriage.
     */
    public Optional<UUID> attachedCarriageId(UUID playerId) {
        if (playerId == null) return Optional.empty();
        synchronized (lock) {
            SeatedAttachment seated = seatedByPlayer.get(playerId);
            if (seated != null) {
                return Optional.of(seated.carriageId());
            }
            ActiveAttachment standing = standingByPlayer.get(playerId);
            return standing != null ? Optional.of(standing.carriageId()) : Optional.empty();
        }
    }

    public Optional<Vec> localPosition(UUID playerId) {
        if (playerId == null) return Optional.empty();
        synchronized (lock) {
            ActiveAttachment att = standingByPlayer.get(playerId);
            return (att != null && att.hasClientLocal()) ? Optional.of(att.localPos()) : Optional.empty();
        }
    }

    public Optional<ActiveAttachment> activeAttachment(UUID playerId) {
        if (playerId == null) return Optional.empty();
        synchronized (lock) {
            return Optional.ofNullable(standingByPlayer.get(playerId));
        }
    }

    public Optional<SeatedAttachment> seatedAttachment(UUID playerId) {
        if (playerId == null) return Optional.empty();
        synchronized (lock) {
            return Optional.ofNullable(seatedByPlayer.get(playerId));
        }
    }

    /** Verbatim {@code CarriagePlayerSupport.hasSupportedPlayers}: true iff any player is seated or standing on {@code carriageId}. */
    public boolean hasSupportedPlayers(UUID carriageId) {
        if (carriageId == null || CarriagePlayerProtocol.isNilUuid(carriageId)) {
            return false;
        }
        synchronized (lock) {
            for (SeatedAttachment seat : seatedByPlayer.values()) {
                if (carriageId.equals(seat.carriageId())) return true;
            }
            for (ActiveAttachment att : standingByPlayer.values()) {
                if (carriageId.equals(att.carriageId())) return true;
            }
            return false;
        }
    }

    /** Clears all tracked server player/carriage sync state on server stop or world reload. */
    public void clearAll() {
        synchronized (lock) {
            standingByPlayer.clear();
            seatedByPlayer.clear();
            connectionByPlayer.clear();
            lastPublishedByPlayer.clear();
            lastWorldPoseByPlayer.clear();
            pendingLoginRestores.clear();
            boardingHistoryByCarriage.clear();
            restoreSequence = 0L;
        }
    }

    // =========================================================================
    // 8. Pure-Java Coordinate & Angle Utilities
    // =========================================================================

    public static boolean isFinite(Vec value) {
        return CarriagePlayerProtocol.isFinite(value);
    }

    /**
     * Verbatim {@code CarriagePlayerMovePacket.worldPosition}: keeps only the vanilla coordinate
     * domain without performing movement or collision validation.
     */
    public static boolean isValidWorldPosition(Vec value) {
        return isFinite(value)
                && Math.abs(value.x()) <= MAX_WORLD_HORIZONTAL
                && Math.abs(value.y()) <= MAX_WORLD_VERTICAL
                && Math.abs(value.z()) <= MAX_WORLD_HORIZONTAL;
    }

    /** Exact pure-Java equivalent of Minecraft's {@code Mth.wrapDegrees(float)}. */
    public static float wrapDegrees(float degrees) {
        float wrapped = degrees % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        }
        if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }

    // =========================================================================
    // Internal Helpers (Must Hold lock)
    // =========================================================================

    private ConnectionState connectionForLocked(UUID playerId) {
        return connectionByPlayer.computeIfAbsent(playerId, ignored -> new ConnectionState());
    }

    private void forgetConnectionLocked(UUID playerId) {
        ConnectionState conn = connectionByPlayer.remove(playerId);
        if (conn != null) {
            conn.forget();
        }
    }

    private void clearPlayerSessionLocked(UUID playerId) {
        standingByPlayer.remove(playerId);
        seatedByPlayer.remove(playerId);
        forgetConnectionLocked(playerId);
        lastPublishedByPlayer.remove(playerId);
        lastWorldPoseByPlayer.remove(playerId);
        pendingLoginRestores.remove(playerId);
    }

    private long nextRestoreTokenLocked() {
        if (++restoreSequence == 0L) {
            ++restoreSequence;
        }
        return restoreSequence;
    }

    private boolean isAttachedToCarriageLocked(UUID playerId, UUID carriageId) {
        SeatedAttachment seat = seatedByPlayer.get(playerId);
        if (seat != null && carriageId.equals(seat.carriageId())) {
            return true;
        }
        ActiveAttachment standing = standingByPlayer.get(playerId);
        return standing != null && carriageId.equals(standing.carriageId());
    }

    private boolean isWaitingForClientHandoffLocked(
            UUID playerId, PlayerContext player, boolean rememberedCarriageAlive) {
        ConnectionState conn = connectionByPlayer.get(playerId);
        if (conn == null || (conn.awaitingCarriageRestore == 0L && !conn.awaitingCarriageDismount)) {
            return false;
        }
        if (!player.isEligibleForHandoff()) {
            return false;
        }
        // Verbatim MixinCarriedPlayerConnection lines 58-60: keep exit identity during seat dismount
        // even if the carriage disappears before the client's final report arrives.
        if (conn.awaitingCarriageDismount) {
            return true;
        }
        if (rememberedCarriageAlive) {
            return true;
        }
        UUID remembered = conn.rememberedCarriageId;
        return remembered != null && isAttachedToCarriageLocked(playerId, remembered);
    }

    private void recordLastWorldPoseLocked(UUID playerId, Vec worldPos, float worldYaw, float pitch) {
        if (!isFinite(worldPos) || !Float.isFinite(worldYaw) || !Float.isFinite(pitch)) {
            return;
        }
        WorldPoseSnapshot snapshot = new WorldPoseSnapshot(worldPos, wrapDegrees(worldYaw), wrapDegrees(pitch));
        lastWorldPoseByPlayer.put(playerId, snapshot);
        SentSync published = lastPublishedByPlayer.get(playerId);
        if (published != null) {
            lastPublishedByPlayer.put(playerId, new SentSync(published.packet(), published.settling(), snapshot));
        }
    }

    private Optional<RelativeStateS2C> emitDetachIfPublishedLocked(
            UUID playerId, WorldPoseSnapshot pose, long serverTick) {
        SentSync previous = lastPublishedByPlayer.remove(playerId);
        WorldPoseSnapshot cachedWorldPose = lastWorldPoseByPlayer.remove(playerId);
        if (previous == null) {
            return Optional.empty();
        }
        WorldPoseSnapshot resolved = pose != null ? pose
                : (previous.lastWorldPose() != null ? previous.lastWorldPose() : cachedWorldPose);
        if (resolved == null) {
            return Optional.of(new RelativeStateS2C(
                    playerId, false, CarriagePlayerProtocol.NIL_UUID,
                    Vec.ZERO, 0.0f, 0.0f, false, serverTick, 0L));
        }
        return Optional.of(new RelativeStateS2C(
                playerId, false, CarriagePlayerProtocol.NIL_UUID,
                resolved.worldPos(), wrapDegrees(resolved.worldYaw()), wrapDegrees(resolved.pitch()),
                false, serverTick, 0L));
    }

    private List<RelativeStateS2C> snapshotStandingStatesLocked(UUID observerId, long serverTick) {
        if (standingByPlayer.isEmpty()) {
            return List.of();
        }
        List<RelativeStateS2C> out = new ArrayList<>(standingByPlayer.size());
        for (Map.Entry<UUID, ActiveAttachment> entry : standingByPlayer.entrySet()) {
            UUID pid = entry.getKey();
            if (pid.equals(observerId)) continue;
            ActiveAttachment att = entry.getValue();
            if (!att.hasClientLocal()) continue;
            out.add(new RelativeStateS2C(
                    pid, true, att.carriageId(),
                    att.localPos(), att.localYaw(), att.pitch(),
                    false, serverTick, 0L));
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private Optional<SavedAnchor> captureLogoutAnchorLocked(
            UUID playerId,
            SeatedAttachment liveSeatOverride,
            WorldPoseSnapshot currentWorldPose,
            String playerDimensionId,
            CarriageLookup carriages) {
        if (pendingLoginRestores.containsKey(playerId)) {
            return Optional.empty();
        }
        String fallbackDim = normalizeDimensionId(playerDimensionId);

        // Priority 1: Player seated inside a running carriage -> save carriage-relative seat anchor!
        SeatedAttachment seat = liveSeatOverride != null ? liveSeatOverride : seatedByPlayer.get(playerId);
        if (seat != null) {
            UUID trainId = seat.trainId();
            String dim = seat.dimensionId();
            float localYaw = wrapDegrees(currentWorldPose.worldYaw());
            if (carriages != null) {
                Optional<LiveCarriage> carOpt = carriages.find(seat.carriageId());
                if (carOpt != null && carOpt.isPresent()) {
                    LiveCarriage car = carOpt.get();
                    if (trainId == null) trainId = car.trainId();
                    dim = car.dimensionId();
                    localYaw = wrapDegrees(currentWorldPose.worldYaw() - (float) Math.toDegrees(car.frame().yawRadians()));
                }
            }
            return Optional.of(new SavedAnchor(
                    playerId, seat.carriageId(), trainId, dim,
                    seat.localPos(), localYaw, wrapDegrees(currentWorldPose.pitch()),
                    true, seat.seatCell(), seat.seatSlot(), seat.consoleCell(),
                    seat.cabMode(), seat.simpleMode(), seat.eyeHeightOffset(),
                    currentWorldPose.worldPos()));
        }

        // Priority 2: Standing inside a running carriage OR pending seat-dismount handoff!
        ActiveAttachment standing = standingByPlayer.get(playerId);
        if (standing != null) {
            if (standing.hasClientLocal()) {
                return Optional.of(new SavedAnchor(
                        playerId, standing.carriageId(), standing.trainId(), standing.dimensionId(),
                        standing.localPos(), standing.localYaw(), standing.pitch(),
                        false, null, -1, Optional.empty(), false, false,
                        DEFAULT_SEAT_EYE_HEIGHT, currentWorldPose.worldPos()));
            }
            // Verbatim CarriagePlayerPersistence lines 62-67: disconnect preceded first post-dismount
            // client report; preserve carriage identity with local hint or save-only frame conversion.
            Vec savedLocal = standing.dismountHintLocalPos();
            float localYaw = wrapDegrees(currentWorldPose.worldYaw());
            String dim = standing.dimensionId();
            UUID trainId = standing.trainId();
            if (carriages != null) {
                Optional<LiveCarriage> carOpt = carriages.find(standing.carriageId());
                if (carOpt != null && carOpt.isPresent()) {
                    LiveCarriage car = carOpt.get();
                    if (trainId == null) trainId = car.trainId();
                    dim = car.dimensionId();
                    if (savedLocal == null) {
                        savedLocal = car.frame().local(currentWorldPose.worldPos());
                    }
                    localYaw = wrapDegrees(currentWorldPose.worldYaw() - (float) Math.toDegrees(car.frame().yawRadians()));
                }
            }
            if (savedLocal != null && isFinite(savedLocal)) {
                return Optional.of(new SavedAnchor(
                        playerId, standing.carriageId(), trainId, dim != null ? dim : fallbackDim,
                        savedLocal, localYaw, wrapDegrees(currentWorldPose.pitch()),
                        false, null, -1, Optional.empty(), false, false,
                        DEFAULT_SEAT_EYE_HEIGHT, currentWorldPose.worldPos()));
            }
        }

        return Optional.empty();
    }

    private RestorePlan evaluateRestorePhase1Locked(
            UUID playerId,
            PendingLoginRestore pending,
            RestoreCarriageResolver resolver) {
        SavedAnchor anchor = pending.anchor;
        Optional<LiveCarriage> liveOpt = resolver.find(anchor.carriageId());
        if (liveOpt == null || liveOpt.isEmpty()) {
            Optional<String> pendingDim = resolver.knownDimensionIfPending(anchor.carriageId());
            if (pendingDim != null && pendingDim.isPresent()) {
                return new RestorePlan.WaitForCarriage(anchor.carriageId(), pendingDim.get());
            }
            pendingLoginRestores.remove(playerId);
            return fallbackWorldPlan(anchor);
        }

        LiveCarriage car = liveOpt.get();
        Vec worldPos = car.frame().world(anchor.localPos());
        if (!isValidWorldPosition(worldPos)) {
            pendingLoginRestores.remove(playerId);
            return fallbackWorldPlan(anchor);
        }

        UUID liveTrainId = car.trainId() != null ? car.trainId() : anchor.trainId();
        float worldYaw = wrapDegrees((float) Math.toDegrees(car.frame().yawRadians()) + anchor.localYaw());
        pending.teleported = true;
        return new RestorePlan.TeleportToCarriage(
                liveTrainId, car.carriageId(), car.dimensionId(),
                worldPos, worldYaw, anchor.pitch());
    }

    private RestorePlan evaluateRestoreTickLocked(
            UUID playerId,
            PendingLoginRestore pending,
            PlayerContext player,
            RestoreCarriageResolver resolver,
            boolean carriageTracked,
            long serverTick) {
        SavedAnchor anchor = pending.anchor;
        Optional<LiveCarriage> liveOpt = resolver.find(anchor.carriageId());
        if (liveOpt == null || liveOpt.isEmpty()) {
            Optional<String> pendingDim = resolver.knownDimensionIfPending(anchor.carriageId());
            if (pendingDim != null && pendingDim.isPresent()) {
                return new RestorePlan.WaitForCarriage(anchor.carriageId(), pendingDim.get());
            }
            // Carriage no longer exists -> fall back gracefully to saved world coordinates if present.
            pendingLoginRestores.remove(playerId);
            return fallbackWorldPlan(anchor);
        }

        LiveCarriage car = liveOpt.get();
        UUID liveTrainId = car.trainId() != null ? car.trainId() : anchor.trainId();
        String liveDim = car.dimensionId();
        Vec worldPos = car.frame().world(anchor.localPos());
        if (!isValidWorldPosition(worldPos)) {
            pendingLoginRestores.remove(playerId);
            return fallbackWorldPlan(anchor);
        }
        float worldYaw = wrapDegrees((float) Math.toDegrees(car.frame().yawRadians()) + anchor.localYaw());

        // Phase 1: teleport player to carriage first and keep pending entry until teleport ACK arrives.
        if (!pending.teleported) {
            pending.teleported = true;
            return new RestorePlan.TeleportToCarriage(
                    liveTrainId, car.carriageId(), liveDim,
                    worldPos, worldYaw, anchor.pitch());
        }

        // Phase 2 gates (CarriagePlayerPersistence.java:158-161): wait for vanilla teleport ACK and
        // (for seated anchors) carriage tracking before completing seat mount or standing restore.
        if (player.awaitingVanillaTeleport()) {
            return new RestorePlan.WaitForCarriage(car.carriageId(), liveDim);
        }
        if (anchor.seated() && !carriageTracked) {
            return new RestorePlan.WaitForCarriage(car.carriageId(), liveDim);
        }

        pendingLoginRestores.remove(playerId);

        if (anchor.seated()) {
            standingByPlayer.remove(playerId);
            forgetConnectionLocked(playerId);
            lastPublishedByPlayer.remove(playerId);
            lastWorldPoseByPlayer.remove(playerId);
            seatedByPlayer.put(playerId, new SeatedAttachment(
                    car.carriageId(), liveTrainId, liveDim,
                    anchor.localPos(), anchor.seatCell(), anchor.seatSlot(),
                    anchor.consoleCell(), anchor.cabMode(), anchor.simpleMode(),
                    anchor.eyeHeightOffset()));
            return new RestorePlan.RestoreSeated(
                    liveTrainId, car.carriageId(), liveDim,
                    worldPos, worldYaw, anchor.pitch(),
                    anchor.localPos(), anchor.seatCell(), anchor.seatSlot(),
                    anchor.consoleCell(), anchor.cabMode(), anchor.simpleMode(),
                    anchor.eyeHeightOffset(), anchor.fallbackWorldPos());
        }

        return completeStandingRestoreLocked(
                playerId, car, liveTrainId, anchor.localPos(),
                anchor.localYaw(), anchor.pitch(), worldPos, worldYaw, serverTick);
    }

    private RestorePlan.RestoreStanding completeStandingRestoreLocked(
            UUID playerId,
            LiveCarriage car,
            UUID liveTrainId,
            Vec localPos,
            float localYaw,
            float pitch,
            Vec worldPos,
            float worldYaw,
            long serverTick) {
        long token = nextRestoreTokenLocked();
        String liveDim = car.dimensionId();
        float wrappedLocalYaw = wrapDegrees(localYaw);
        float wrappedPitch = wrapDegrees(pitch);
        float wrappedWorldYaw = wrapDegrees(worldYaw);
        seatedByPlayer.remove(playerId);
        connectionForLocked(playerId).beginRestore(car.carriageId(), token);
        standingByPlayer.put(playerId, ActiveAttachment.standing(
                car.carriageId(), liveTrainId, liveDim,
                localPos, wrappedLocalYaw, wrappedPitch, true, serverTick));

        RelativeStateS2C ownerPacket = new RelativeStateS2C(
                playerId, true, car.carriageId(),
                localPos, wrappedLocalYaw, wrappedPitch,
                true, serverTick, token);
        RelativeStateS2C observerPacket = new RelativeStateS2C(
                playerId, true, car.carriageId(),
                localPos, wrappedLocalYaw, wrappedPitch,
                false, serverTick, 0L);
        WorldPoseSnapshot worldPose = new WorldPoseSnapshot(worldPos, wrappedWorldYaw, wrappedPitch);
        lastWorldPoseByPlayer.put(playerId, worldPose);
        lastPublishedByPlayer.put(playerId, new SentSync(observerPacket, false, worldPose));

        return new RestorePlan.RestoreStanding(
                liveTrainId, car.carriageId(), liveDim,
                worldPos, wrappedWorldYaw, wrappedPitch,
                token, ownerPacket, observerPacket);
    }

    private static RestorePlan fallbackWorldPlan(SavedAnchor anchor) {
        if (anchor.fallbackWorldPos() != null && isValidWorldPosition(anchor.fallbackWorldPos())) {
            return new RestorePlan.FallbackWorld(
                    anchor.dimensionId(), anchor.fallbackWorldPos(), anchor.pitch());
        }
        return new RestorePlan.None();
    }

    private static RestorePlan fallbackWorldPlan(RestorePlan.RestoreSeated seated) {
        Vec fallback = seated.fallbackWorldPos();
        if (fallback != null && isValidWorldPosition(fallback)) {
            float pitch = Float.isFinite(seated.pitch()) ? wrapDegrees(seated.pitch()) : 0.0f;
            return new RestorePlan.FallbackWorld(seated.dimensionId(), fallback, pitch);
        }
        return new RestorePlan.None();
    }

    private static String normalizeDimensionId(String dimensionId) {
        return (dimensionId == null || dimensionId.isBlank())
                ? ConsistTopology.DEFAULT_DIMENSION_ID
                : dimensionId.trim();
    }
}
