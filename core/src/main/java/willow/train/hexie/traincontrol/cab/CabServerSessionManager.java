package willow.train.hexie.traincontrol.cab;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.CaptureSession;
import willow.train.hexie.base.picking.ControlInput;
import willow.train.hexie.base.picking.ControlInputLayout;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.space.payload.OmniConsoleCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.ActionPhase;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.CaptureActionMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.CaptureResultMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.HandleStateMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.KeyboardStateMsg;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost;
import willow.train.hexie.traincontrol.spi.CabTerminalModule;
import willow.train.hexie.traincontrol.spi.TrainControlInput;

/**
 * Pure-Java server-side session, authorization, arbitration, and static-bench state manager for driving
 * consoles, porting verbatim:
 * <ul>
 *   <li>{@code ControlCaptureSessions} (30-tick capture/drag timeout, target-replacement revocation, disconnect cleanup)</li>
 *   <li>{@code ControlInputPacket} ({@code OPEN}..{@code EXIT}/{@code BEGIN}..{@code END}, server-side {@code normalize}
 *       against authoritative {@code surfaceState}, {@code canEnter} {@code bounds.inflate(1e-5)}, {@code OPEN} always
 *       replying {@link CaptureResultMsg})</li>
 *   <li>{@code CabControlPacket} &amp; {@code CabKeyboardPacket} (seated console validation, {@code MAX_ID_LENGTH = 256},
 *       {@code SimpleCabControls.validMask}, carriage + static bench dispatch)</li>
 *   <li>{@code CabBlockInteract}, {@code EmuBlockInteract}, {@code CabDeskControls} ({@code surface.owner(cid)} module
 *       ownership dispatch for {@code Ctcs2Panel.Button.DISPLAY_SWITCH}), {@code DrivingConsoleEntity} (static bench
 *       {@code speed = 0}, ZERO fake bench physics), and {@code AssembledVehicleCabControl} (multi-cab demand sync
 *       and oldest-to-newest desk ordering).</li>
 * </ul>
 */
public final class CabServerSessionManager {
    /** Verbatim {@code ControlCaptureSessions} capture/drag idle timeout (30 game ticks inclusive). */
    public static final long SESSION_TIMEOUT_TICKS = CaptureSession.TIMEOUT_TICKS;
    /** Verbatim {@code AssembledVehicleCabControl} held-keyboard expiration window (20 game ticks inclusive). */
    public static final long KEYBOARD_TIMEOUT_TICKS = 20L;

    private static final Map<ConsoleKind, CabControlHost> HOSTS = buildHosts();

    /** Stable identity of a driving console (moving carriage local cell or static world bench cell). */
    public record ConsoleKey(boolean inCarriage, String dimensionId, UUID targetId, Cell cell) {
        public ConsoleKey {
            if (dimensionId == null || dimensionId.isBlank()) {
                throw new IllegalArgumentException("dimensionId must be non-blank");
            }
            dimensionId = dimensionId.trim();
            Objects.requireNonNull(targetId, "targetId");
            Objects.requireNonNull(cell, "cell");
        }

        public static ConsoleKey carriage(String dimensionId, UUID carriageId, Cell localCell) {
            return new ConsoleKey(true, dimensionId, carriageId, localCell);
        }

        public static ConsoleKey bench(String dimensionId, UUID spaceId, Cell worldCell) {
            return new ConsoleKey(false, dimensionId, spaceId, worldCell);
        }

        /** Deterministic synthetic train/display UUID for static world bench consoles (per dimension + cell). */
        public static UUID benchTrainId(String dimensionId, Cell worldCell) {
            String dim = dimensionId == null || dimensionId.isBlank()
                    ? ConsistTopology.DEFAULT_DIMENSION_ID : dimensionId.trim();
            Objects.requireNonNull(worldCell, "worldCell");
            String key = "hexie:bench:" + dim + ":" + worldCell.x() + "," + worldCell.y() + "," + worldCell.z();
            return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Authoritative MC server player permission &amp; occupancy snapshot supplied by the thin platform bridge
     * (never trusting client-claimed dimension, seat occupancy, or loaded chunks).
     */
    public record PlayerAuthContext(
            UUID playerId,
            boolean alive,
            boolean spectator,
            boolean mayBuild,
            boolean chunkLoaded,
            boolean mayInteract,
            boolean sameDimension,
            String dimensionId,
            boolean seatedOnTargetConsole,
            UUID seatedTrainId,
            UUID seatedCarriageId,
            Cell seatedConsoleCell,
            long targetInstanceToken
    ) {
        public PlayerAuthContext {
            Objects.requireNonNull(playerId, "playerId");
            dimensionId = (dimensionId == null || dimensionId.isBlank())
                    ? ConsistTopology.DEFAULT_DIMENSION_ID : dimensionId.trim();
        }

        /** Convenience constructor matching standard Z4 server auth parameters with default dimension/token. */
        public PlayerAuthContext(
                UUID playerId,
                boolean alive,
                boolean spectator,
                boolean mayBuild,
                boolean chunkLoaded,
                boolean mayInteract,
                boolean sameDimension,
                boolean seatedOnTargetConsole,
                UUID seatedTrainId,
                UUID seatedCarriageId,
                Cell seatedConsoleCell) {
            this(playerId, alive, spectator, mayBuild, chunkLoaded, mayInteract, sameDimension,
                    ConsistTopology.DEFAULT_DIMENSION_ID,
                    seatedOnTargetConsole, seatedTrainId, seatedCarriageId, seatedConsoleCell, 0L);
        }

        public boolean basicAuthorized() {
            return alive && !spectator && sameDimension;
        }

        public boolean interactionPermitted() {
            return basicAuthorized() && mayInteract;
        }

        public boolean matchesSeatedTarget(ConsoleKey key) {
            if (!seatedOnTargetConsole || key == null || !Objects.equals(seatedConsoleCell, key.cell())) {
                return false;
            }
            if (key.inCarriage()) {
                return seatedCarriageId != null && seatedCarriageId.equals(key.targetId());
            }
            return seatedCarriageId == null || seatedCarriageId.equals(key.targetId());
        }
    }

    /**
     * Authoritative server-resolved driving console block target.
     * Static bench targets strictly clamp {@code speedMps = 0.0} and {@code derailed = false} (ZERO fake bench physics).
     */
    public record ConsoleTarget(
            ConsoleKey key,
            UUID trainId,
            BlockStateData blockState,
            ConsoleKind kind,
            Face facing,
            int directionRelativeToTrain,
            double speedMps,
            boolean derailed,
            long targetInstanceToken
    ) {
        public ConsoleTarget {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(blockState, "blockState");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(facing, "facing");
            if (!key.inCarriage()) {
                directionRelativeToTrain = 1;
                speedMps = 0.0;
                derailed = false;
            } else {
                if (Math.abs(directionRelativeToTrain) != 1) {
                    throw new IllegalArgumentException("directionRelativeToTrain must be -1 or +1");
                }
                if (!Double.isFinite(speedMps)) {
                    throw new IllegalArgumentException("Non-finite speedMps");
                }
            }
        }

        /** Resolves a moving-carriage driving console target directly from Z2 {@link ConsistTopology} &amp; {@link CarriageBlockSpace}. */
        public static Optional<ConsoleTarget> fromCarriage(
                ConsistTopology topology, CarriageBlockSpace space, UUID carriageId, Cell localCell) {
            return fromCarriage(topology, space, carriageId, localCell, 0L);
        }

        /** Resolves a moving-carriage driving console target with an explicit container/BE instance token. */
        public static Optional<ConsoleTarget> fromCarriage(
                ConsistTopology topology, CarriageBlockSpace space, UUID carriageId,
                Cell localCell, long targetInstanceToken) {
            if (topology == null || space == null || carriageId == null || localCell == null
                    || !topology.containsCarriage(carriageId)) {
                return Optional.empty();
            }
            BlockStateData state = space.getBlock(localCell);
            if (!isDrivingConsoleBlock(state)) {
                return Optional.empty();
            }
            ConsoleKind kind = ConsoleKind.fromBlockPath(state.blockId().path());
            Face facing = hostFor(kind).cabFacing(state);
            int baseDir = (facing == Face.SOUTH || facing == Face.WEST) ? -1 : 1;
            if (topology.isCarriageReversed(carriageId)) {
                baseDir = -baseDir;
            }
            ConsoleKey key = ConsoleKey.carriage(topology.dimensionId(), carriageId, localCell);
            return Optional.of(new ConsoleTarget(
                    key, topology.trainId(), state, kind, facing, baseDir,
                    topology.speedMps(), topology.derailState().isDerailed(), targetInstanceToken));
        }

        /** Resolves a static world bench driving console target (strictly {@code speedMps = 0.0}). */
        public static Optional<ConsoleTarget> fromBench(
                String dimensionId, UUID worldSpaceId, Cell worldCell,
                BlockStateData blockState, long beInstanceToken) {
            if (dimensionId == null || dimensionId.isBlank() || worldSpaceId == null
                    || worldCell == null || !isDrivingConsoleBlock(blockState)) {
                return Optional.empty();
            }
            ConsoleKind kind = ConsoleKind.fromBlockPath(blockState.blockId().path());
            Face facing = hostFor(kind).cabFacing(blockState);
            ConsoleKey key = ConsoleKey.bench(dimensionId, worldSpaceId, worldCell);
            UUID benchId = ConsoleKey.benchTrainId(dimensionId, worldCell);
            return Optional.of(new ConsoleTarget(
                    key, benchId, blockState, kind, facing, 1, 0.0, false, beInstanceToken));
        }
    }

    /** Immutable read-only view of a player's active capture session (for per-tick platform validation). */
    public record ActiveSessionView(
            UUID playerId,
            ConsoleKey key,
            UUID trainId,
            ConsoleKind kind,
            boolean seated,
            int entryKey,
            long requestId,
            Vec anchorPoint,
            boolean offhand,
            long lastInputTick,
            long targetInstanceToken,
            BlockId blockId
    ) {}

    /** Result of per-tick platform validation for one active capture session. */
    public record SessionTickCheck(boolean valid, PlayerAuthContext auth, ConsoleTarget liveTarget) {
        public static SessionTickCheck invalid() {
            return new SessionTickCheck(false, null, null);
        }

        public static SessionTickCheck valid(PlayerAuthContext auth, ConsoleTarget liveTarget) {
            Objects.requireNonNull(auth, "auth");
            Objects.requireNonNull(liveTarget, "liveTarget");
            return new SessionTickCheck(true, auth, liveTarget);
        }
    }

    /** Side effects emitted when a capture session or drag ends, times out, or disconnects. */
    public record ReleaseEffect(
            UUID playerId,
            ConsoleKey key,
            UUID trainId,
            ConsoleKind kind,
            CaptureResultMsg revocationPacket,
            CabState releasedState,
            ConsoleCellData updatedCellData,
            HandleStateMsg handleStatePacket,
            boolean shouldDismount,
            List<HandleStateMsg> siblingHandleStates
    ) {
        public ReleaseEffect {
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(kind, "kind");
            siblingHandleStates = siblingHandleStates == null ? List.of() : List.copyOf(siblingHandleStates);
        }

        public ReleaseEffect(
                UUID playerId,
                ConsoleKey key,
                UUID trainId,
                ConsoleKind kind,
                CaptureResultMsg revocationPacket,
                CabState releasedState,
                ConsoleCellData updatedCellData,
                HandleStateMsg handleStatePacket,
                boolean shouldDismount) {
            this(playerId, key, trainId, kind, revocationPacket, releasedState, updatedCellData,
                    handleStatePacket, shouldDismount, List.of());
        }
    }

    /** Structured outcome of handling a C2S cab interaction packet. */
    public record ActionResult(
            boolean accepted,
            CaptureResultMsg captureResult,
            TextSpec actionBarNotice,
            CabState updatedState,
            ConsoleCellData updatedCellData,
            List<HandleStateMsg> handleStateBroadcasts,
            List<ReleaseEffect> releaseEffects,
            boolean shouldDismount,
            boolean benchStaticSpeedZero
    ) {
        public ActionResult {
            handleStateBroadcasts = handleStateBroadcasts == null ? List.of() : List.copyOf(handleStateBroadcasts);
            releaseEffects = releaseEffects == null ? List.of() : List.copyOf(releaseEffects);
        }

        static ActionResult rejected(CaptureResultMsg captureResult, List<ReleaseEffect> releaseEffects) {
            return new ActionResult(false, captureResult, null, null, null, List.of(), releaseEffects, false, false);
        }

        // A rejected switch may need to correct the client's handles. It never changes the saved desk.
        static ActionResult rejectedInput(ConsoleTarget target, CabState before, TextSpec notice,
                                          boolean resyncHandles, List<ReleaseEffect> releases) {
            List<HandleStateMsg> corrections = resyncHandles
                    ? List.of(HandleStateMsg.fromCabState(target.trainId(), target.key().targetId(),
                            target.key().cell(), before, target.kind()))
                    : List.of();
            return new ActionResult(false, null, notice, before, null, corrections, releases,
                    false, !target.key().inCarriage());
        }

        static ActionResult openRejected(CaptureActionMsg msg, boolean simple, List<ReleaseEffect> releaseEffects) {
            CaptureResultMsg reply = new CaptureResultMsg(
                    msg.targetId(), msg.cell(), msg.seated(), msg.requestId(), false, simple);
            return new ActionResult(false, reply, null, null, null, List.of(), releaseEffects, false, !msg.inCarriage());
        }

        static ActionResult acceptedNoChange(List<ReleaseEffect> releaseEffects, boolean benchStaticSpeedZero) {
            return new ActionResult(true, null, null, null, null, List.of(), releaseEffects, false, benchStaticSpeedZero);
        }
    }

    private static final class ConsoleRecord {
        final ConsoleKey key;
        UUID trainId;
        BlockStateData blockState;
        ConsoleKind kind;
        boolean trainControls;
        Face facing;
        int directionRelativeToTrain;
        double lastKnownSpeedMps;
        long targetInstanceToken;
        CabState state;
        int keyboardMask;
        long lastKeyboardTick;
        long inputSequence;
        byte[] pendingTimetableOpaque;

        ConsoleRecord(ConsoleTarget target, CabState state, byte[] pendingTimetableOpaque, long seq) {
            this.key = target.key();
            refreshMetadata(target);
            this.state = Objects.requireNonNull(state, "state");
            setPendingTimetable(pendingTimetableOpaque);
            this.inputSequence = seq;
        }

        void setPendingTimetable(byte[] opaque) {
            pendingTimetableOpaque = opaque == null ? new byte[0] : opaque.clone();
        }

        ConsoleCellData cellData() {
            return toConsoleCellData(state, pendingTimetableOpaque, inputSequence);
        }

        HandleStateMsg handleState() {
            return HandleStateMsg.fromCabState(trainId, key.targetId(), key.cell(), state, kind);
        }

        /** Moving an auxiliary switch or releasing a horn must not take over a sibling's cruise control. */
        boolean surfaceOnly(CabState before) {
            return kind == ConsoleKind.OMNI && before.simple() == state.simple()
                    && before.input().equals(state.input()) && before.request().equals(state.request())
                    && before.brakes().emergencyLatched() == state.brakes().emergencyLatched();
        }

        boolean sameInstance(BlockId otherBlockId, long otherToken) {
            if (otherBlockId == null || !blockState.blockId().equals(otherBlockId)) {
                return false;
            }
            return targetInstanceToken == 0L || otherToken == 0L || targetInstanceToken == otherToken;
        }

        void refreshMetadata(ConsoleTarget target) {
            this.trainId = target.trainId();
            this.blockState = target.blockState();
            this.kind = target.kind();
            // A redstone panel still has an interactive surface and its own handle broadcasts.
            this.trainControls = kind != ConsoleKind.OMNI
                    || OmniConsoleCabHost.INSTANCE.compiled(blockState).config().isTrainMode();
            this.facing = target.facing();
            this.directionRelativeToTrain = target.directionRelativeToTrain();
            this.lastKnownSpeedMps = target.key().inCarriage() ? target.speedMps() : 0.0;
            if (this.targetInstanceToken == 0L && target.targetInstanceToken() != 0L) {
                this.targetInstanceToken = target.targetInstanceToken();
            }
        }
    }

    private static boolean matchesAddress(ConsoleKey key, CaptureActionMsg msg) {
        return key.inCarriage() == msg.inCarriage() && key.targetId().equals(msg.targetId())
                && key.cell().equals(msg.cell());
    }

    private abstract static class ActiveInteraction {
        final UUID playerId;
        final ConsoleKey key;
        UUID trainId;
        final ConsoleKind kind;
        final BlockId blockId;
        final boolean seated;
        final boolean offhand;
        final long targetInstanceToken;
        long lastInputTick;

        ActiveInteraction(UUID playerId, ConsoleTarget target, CaptureActionMsg msg, long nowTick) {
            this.playerId = playerId;
            this.key = target.key();
            this.trainId = target.trainId();
            this.kind = target.kind();
            this.blockId = target.blockState().blockId();
            this.seated = msg.seated();
            this.offhand = msg.offhand();
            this.targetInstanceToken = target.targetInstanceToken();
            this.lastInputTick = nowTick;
        }

        boolean matches(CaptureActionMsg msg) {
            return matchesAddress(key, msg) && seated == msg.seated();
        }

        boolean valid(PlayerAuthContext auth, ConsoleTarget target, long nowTick) {
            return matchesTarget(target) && usable(auth, target)
                    && CaptureSession.isWithinTimeout(nowTick, lastInputTick);
        }

        boolean matchesTarget(ConsoleTarget target) {
            return target != null
                    && key.equals(target.key())
                    && blockId.equals(target.blockState().blockId())
                    && targetInstanceToken == target.targetInstanceToken();
        }
    }

    private static final class ActiveSession extends ActiveInteraction {
        final int entryKey;
        final long requestId;
        final Vec anchorPoint;

        ActiveSession(UUID playerId, ConsoleTarget target, CaptureActionMsg msg, long nowTick) {
            super(playerId, target, msg, nowTick);
            this.entryKey = msg.entryKey();
            this.requestId = msg.requestId();
            this.anchorPoint = msg.hitPoint();
        }

        CaptureResultMsg revocation(boolean simple) {
            return CaptureSession.shouldSendReleaseRejection(requestId)
                    ? new CaptureResultMsg(key.targetId(), key.cell(), seated, requestId, false, simple) : null;
        }

        ReleaseEffect revoke(boolean dismount) {
            return new ReleaseEffect(playerId, key, trainId, kind, revocation(false), null, null, null, dismount);
        }

        ActiveSessionView toView() {
            return new ActiveSessionView(
                    playerId, key, trainId, kind, seated, entryKey, requestId,
                    anchorPoint, offhand, lastInputTick, targetInstanceToken, blockId);
        }
    }

    private static final class ActiveDrag extends ActiveInteraction {
        final String controlId;

        ActiveDrag(UUID playerId, ConsoleTarget target, CaptureActionMsg msg, long nowTick) {
            super(playerId, target, msg, nowTick);
            this.controlId = msg.input().controlId();
        }

        boolean matchesHandle(CaptureActionMsg msg) {
            return matches(msg) && offhand == msg.offhand() && controlId.equals(msg.input().controlId());
        }
    }

    private final Object lock = new Object();
    private final Map<UUID, ActiveSession> activeSessions = new HashMap<>();
    private final Map<UUID, ActiveDrag> activeDrags = new HashMap<>();
    private final Map<UUID, LinkedHashMap<ConsoleKey, ConsoleRecord>> trainDesks = new HashMap<>();
    private final Map<ConsoleKey, ConsoleRecord> benchRecords = new HashMap<>();
    private final Map<UUID, StationStopControl.State> stopStates = new HashMap<>();
    private long inputSequenceCounter = 0L;

    // =========================================================================
    // 1. Static Helpers & Typed ConsoleCellData <-> CabState Conversion
    // =========================================================================

    /** Returns the canonical pure-Java {@link CabControlHost} backed by {@link CabConsoleGeometry} for {@code kind}. */
    public static CabControlHost hostFor(ConsoleKind kind) {
        ConsoleKind effective = kind == null ? ConsoleKind.CRH2A_STANDARD : kind;
        return HOSTS.get(effective);
    }

    /** Returns {@code true} iff {@code state} is a Hexie driving console block. */
    public static boolean isDrivingConsoleBlock(BlockStateData state) {
        return state != null && !state.isAir()
                && DrivingConsoleVisualEmitter.isConsoleBlockPath(state.blockId().path());
    }

    /** Returns the default initialized {@link CabState} for {@code kind} (matching {@code CabControlHost.createCabModule}). */
    public static CabState defaultCabState(ConsoleKind kind) {
        ConsoleKind effective = kind == null ? ConsoleKind.CRH2A_STANDARD : kind;
        if (effective == ConsoleKind.CRH2A_STANDARD) {
            return new CabState(new CabState.Input(0.0, 0.0, 0),
                    CabState.Mode.MANUAL, CabState.BrakeState.NORMAL, false, false, true);
        }
        CabControlHost host = hostFor(effective);
        CabState base = host.createCabModule().state();
        CabTrainControl desk = CabControlLayouts.trainControlFor(effective);
        CabState normalized = CabDeskControls.normalize(desk, base);
        return new CabState(normalized.input(), normalized.mode(), normalized.brakes(),
                false, normalized.deskEnabled(), false, normalized.surface(desk).positions());
    }

    /** Extracts {@link ConsoleCellData} from either a standard console or a {@link OmniConsoleCellData} block. */
    public static Optional<ConsoleCellData> extractConsoleCellData(BlockStateData state) {
        if (state == null) return Optional.empty();
        var cc = state.payloadAs(OmniConsoleCellData.class);
        if (cc.isPresent()) return Optional.of(cc.get().cabState());
        return state.payloadAs(ConsoleCellData.class);
    }

    /** Updates a console block's cab state while preserving any {@link OmniConsoleCellData} config &amp; asset hashes. */
    public static BlockStateData mergeConsolePayload(BlockStateData existing, ConsoleCellData cabData) {
        if (existing == null || cabData == null) return existing;
        var cc = existing.payloadAs(OmniConsoleCellData.class);
        if (cc.isPresent()) {
            return existing.withPayload(cc.get().withCabState(cabData));
        }
        return existing.withPayload(cabData);
    }

    /** Restores a normalized {@link CabState} from Z0 typed {@link ConsoleCellData}. */
    public static CabState fromConsoleCellData(ConsoleCellData data, ConsoleKind kind) {
        return fromConsoleCellData(data, kind, null);
    }

    /** Restores a normalized {@link CabState} using the block's live {@link CabControlHost#trainControl(BlockStateData)}. */
    public static CabState fromConsoleCellData(ConsoleCellData data, ConsoleKind kind, BlockStateData blockState) {
        ConsoleKind effective = kind == null ? ConsoleKind.CRH2A_STANDARD : kind;
        if (data == null) {
            if (effective == ConsoleKind.OMNI && blockState != null) {
                CabTrainControl desk = OmniConsoleCabHost.INSTANCE.trainControl(blockState);
                CabState base = hostFor(effective).createCabModule().state();
                CabState normalized = CabDeskControls.normalize(desk, base);
                return new CabState(normalized.input(), normalized.mode(), normalized.brakes(),
                        false, normalized.deskEnabled(), false, normalized.surface(desk).positions());
            }
            return defaultCabState(effective);
        }
        CabTrainControl desk = (effective == ConsoleKind.OMNI && blockState != null)
                ? OmniConsoleCabHost.INSTANCE.trainControl(blockState)
                : CabControlLayouts.trainControlFor(effective);
        boolean simple = (effective == ConsoleKind.CRH2A_STANDARD) || data.simple();
        Map<String, Integer> rawControls = data.controlValues();
        Map<String, Integer> handlePositions = rawControls;
        if (rawControls.containsKey(ConsoleCellData.INPUT_SEQUENCE_KEY)
                || rawControls.containsKey(ConsoleCellData.INPUT_SEQUENCE_HIGH_KEY)) {
            Map<String, Integer> filtered = new LinkedHashMap<>(rawControls);
            filtered.remove(ConsoleCellData.INPUT_SEQUENCE_KEY);
            filtered.remove(ConsoleCellData.INPUT_SEQUENCE_HIGH_KEY);
            handlePositions = filtered;
        }
        CabState raw = new CabState(
                new CabState.Input(data.power(), data.brake(), data.reverser()),
                effective != ConsoleKind.CRH2A_STANDARD && data.automatic() ? CabState.Mode.AUTOMATIC : CabState.Mode.MANUAL,
                new CabState.BrakeState(
                        data.serviceBrake(),
                        data.emergencyHandle(),
                        data.emergencyLatched(),
                        data.parking(),
                        data.brakeReleased()),
                false,
                data.enabled(),
                simple,
                handlePositions);
        return CabDeskControls.normalize(desk, raw);
    }

    /** Serializes a {@link CabState} into Z0 typed {@link ConsoleCellData}, preserving opaque timetable bytes. */
    public static ConsoleCellData toConsoleCellData(CabState state, ConsoleCellData existingOrNull) {
        byte[] timetable = existingOrNull == null ? new byte[0] : existingOrNull.pendingTimetableOpaque();
        long seq = existingOrNull == null ? 0L : existingOrNull.persistedInputSequence();
        return toConsoleCellData(state, timetable, seq);
    }

    /** Serializes a {@link CabState} into Z0 typed {@link ConsoleCellData} with explicit opaque timetable bytes. */
    public static ConsoleCellData toConsoleCellData(CabState state, byte[] pendingTimetableOpaque) {
        return toConsoleCellData(state, pendingTimetableOpaque, 0L);
    }

    /** Serializes a {@link CabState} into Z0 typed {@link ConsoleCellData}, preserving cab arbitration sequence. */
    public static ConsoleCellData toConsoleCellData(CabState state, byte[] pendingTimetableOpaque, long inputSequence) {
        Objects.requireNonNull(state, "state");
        Map<String, Integer> positions = state.handlePositions();
        if (inputSequence > 0L) {
            Map<String, Integer> withSeq = new LinkedHashMap<>(positions.size() + 1);
            withSeq.putAll(positions);
            ConsoleCellData.writeInputSequence(inputSequence, withSeq::put);
            positions = withSeq;
        }
        return new ConsoleCellData(
                state.deskEnabled(),
                state.automatic(),
                state.simple(),
                state.input().power(),
                state.input().brake(),
                state.input().reverser(),
                state.brakes().serviceBrake(),
                state.brakes().parking(),
                state.brakes().emergencyHandle(),
                state.brakes().emergencyLatched(),
                state.brakes().released(),
                positions,
                pendingTimetableOpaque);
    }

    /** Verbatim {@code DrivingConsoleEntity} static bench display state ({@code speed = 0}, ZERO fake physics). */
    public static CabDisplayState staticBenchDisplayState() {
        return DrivingConsoleVisualEmitter.staticBenchDisplayState();
    }

    /** A stationary bench has no track signal and retains its own desk mode. */
    public CabDisplayState benchDisplayState(ConsoleKey benchKey) {
        if (benchKey == null) {
            return staticBenchDisplayState();
        }
        synchronized (lock) {
            ConsoleRecord rec = benchRecords.get(benchKey);
            if (rec == null) {
                return staticBenchDisplayState();
            }
            CabState st = rec.state;
            return DrivingConsoleVisualEmitter.staticBenchDisplayState(
                    st.automatic(), st.simple(), st.input().power(), st.input().brake());
        }
    }

    // =========================================================================
    // 2. C2S Packet Handlers (ControlInputPacket, CabControlPacket, CabKeyboardPacket)
    // =========================================================================

    /**
     * Authoritative pure-Java handler for {@link CabInteractionProtocol#CAPTURE_ACTION_C2S}
     * (1:1 port of original {@code ControlInputPacket} + {@code ControlCaptureSessions}).
     *
     * <p>For {@link ActionPhase#OPEN}, {@link ActionResult#captureResult()} is ALWAYS non-null (whether accepted
     * or rejected) and carries the authoritative server {@code simple} flag.
     */
    public ActionResult handleCaptureAction(PlayerAuthContext auth, ConsoleTarget target,
                                            CaptureActionMsg msg, long nowTick) {
        Objects.requireNonNull(auth, "auth");
        Objects.requireNonNull(msg, "msg");
        synchronized (lock) {
            return new CaptureAction(auth, target, msg, nowTick).handle();
        }
    }

    /** One packet under the manager lock. Releases are delivered even when its next command fails. */
    private final class CaptureAction {
        private final PlayerAuthContext auth;
        private final UUID playerId;
        private final ConsoleTarget target;
        private final CaptureActionMsg msg;
        private final long nowTick;
        private final List<ReleaseEffect> releases = new ArrayList<>(2);

        CaptureAction(PlayerAuthContext auth, ConsoleTarget target, CaptureActionMsg msg, long nowTick) {
            this.auth = auth;
            this.playerId = auth.playerId();
            this.target = target;
            this.msg = msg;
            this.nowTick = nowTick;
        }

        ActionResult handle() {
            return switch (msg.actionPhase()) {
                case CLOSE, EXIT -> close();
                case END -> endDrag();
                case OPEN, OPERATE, BEGIN, UPDATE -> handleLiveTarget();
            };
        }

        private ActionResult close() {
            ActiveSession session = activeSessions.get(playerId);
            if (session == null || !session.matches(msg)) {
                ActiveDrag drag = activeDrags.get(playerId);
                if (drag != null && drag.matches(msg)) clearDrag(playerId, target, releases);
                return reject();
            }
            boolean explicit = msg.actionPhase() == ActionPhase.EXIT && isCaptureValid(auth, session, target, nowTick);
            ReleaseEffect effect = releaseSessionInternal(session, target, explicit);
            HandleStateMsg packet = effect.handleStatePacket();
            return new ActionResult(true, effect.revocationPacket(), null, effect.releasedState(),
                    effect.updatedCellData(), packet == null ? List.of() : List.of(packet),
                    List.of(effect), effect.shouldDismount(), !effect.key().inCarriage());
        }

        private ActionResult endDrag() {
            ActiveDrag drag = activeDrags.get(playerId);
            if (drag == null || !drag.matchesHandle(msg)) return reject();

            if (!isDragValid(auth, drag, target, nowTick)) {
                // The END packet can arrive before tick() expires a lost or timed-out drag.
                clearDrag(playerId, target, releases);
                return noChange();
            }
            activeDrags.remove(playerId);
            CabControlHost host = hostFor(target.kind());
            BlockControl control = host.control(target.blockState(), drag.controlId);
            if (!(control instanceof BlockControl.Handle handle) || !handle.hasSpringReturn()) return noChange();

            CabState state = peekState(target);
            Set<String> held = acceptsHeld(validSession(), layout(state), host) ? msg.input().held() : Set.of();
            ControlInput release = CabControlLayouts.normalizeInput(host, target.blockState(), state,
                    new ControlInput(handle.id(), 0, ControlInput.Kind.RELEASE_HANDLE, held));
            return release == null ? noChange() : execute(release, state);
        }

        private ActionResult handleLiveTarget() {
            boolean matching = target != null && matchesAddress(target.key(), msg)
                    && isDrivingConsoleBlock(target.blockState());
            if (!matching || !usable(auth, target) || !isFiniteVec(msg.hitPoint())) {
                clearPlayerInternal(playerId, matching ? target : null, releases);
                return rejectEntry(false);
            }

            CabState state = peekState(target);
            ControlInputLayout layout = layout(state);
            CabControlHost host = hostFor(target.kind());
            boolean allowed = msg.seated() ? auth.matchesSeatedTarget(target.key()) && layout.seatedCapture()
                    : host.allowsWorldControl() && auth.mayBuild();
            if (!allowed) {
                clearPlayerInternal(playerId, target, releases);
                return rejectEntry(state.simple());
            }
            if (!msg.seated() && isOccupiedSeatedByOtherPlayer(target.key(), playerId, nowTick)) {
                return rejectEntry(state.simple());
            }
            if (msg.actionPhase() == ActionPhase.OPEN) return open(layout);

            ActiveSession previous = activeSessions.get(playerId);
            ActiveSession current = validSession();
            if (previous != null && current == null && (previous.matches(msg) || msg.seated())) {
                ConsoleTarget live = previous.key.equals(target.key()) ? target : null;
                releases.add(releaseSessionInternal(previous, live, false));
                state = peekState(target);
            }
            return operate(host, state, current);
        }

        private ActionResult open(ControlInputLayout layout) {
            clearPlayerInternal(playerId, target, releases);
            if (!msg.seated() && (!auth.interactionPermitted()
                    || !CabControlLayouts.canEnter(layout, msg.entryKey(), msg.cell(), msg.hitPoint()))) {
                return rejectEntry(peekState(target).simple());
            }
            ConsoleRecord record = ensureRecord(target);
            activeSessions.put(playerId, new ActiveSession(playerId, target, msg, nowTick));
            CaptureResultMsg reply = new CaptureResultMsg(
                    msg.targetId(), msg.cell(), msg.seated(), msg.requestId(), true, record.state.simple());
            return new ActionResult(true, reply, null, record.state, record.cellData(),
                    List.of(record.handleState()), releases, false, !msg.inCarriage());
        }

        private ActionResult operate(CabControlHost host, CabState state, ActiveSession session) {
            ActionPhase phase = msg.actionPhase();
            ControlInput input = msg.input();
            ControlInputLayout layout = layout(state);
            boolean bound = phase == ActionPhase.OPERATE && session != null
                    && (layout.accepts(input, msg.seated())
                            || (!input.hasCommand() && acceptsHeld(session, layout, host)));
            if (!bound && (!acceptsHeld(session, layout, host) || !allowsPhysical(host))) return reject();

            ControlInput normalized = CabControlLayouts.normalizeInput(host, target.blockState(), state, input);
            if (normalized == null) return reject();
            if (!bound && phase != ActionPhase.UPDATE) {
                int previousReleases = releases.size();
                clearDrag(playerId, target, releases);
                if (releases.size() != previousReleases) {
                    state = peekState(target);
                    normalized = CabControlLayouts.normalizeInput(host, target.blockState(), state, input);
                    if (normalized == null) return reject();
                }
            }
            if (session != null) session.lastInputTick = nowTick;
            if (phase == ActionPhase.BEGIN) {
                activeDrags.put(playerId, new ActiveDrag(playerId, target, msg, nowTick));
                return noChange();
            }
            if (phase == ActionPhase.UPDATE) activeDrags.get(playerId).lastInputTick = nowTick;
            return execute(normalized, state);
        }

        private boolean allowsPhysical(CabControlHost host) {
            if (!msg.input().hasCommand()) return false;
            BlockControl control = host.control(target.blockState(), msg.input().controlId());
            if (control == null) return false;
            if (msg.actionPhase() == ActionPhase.UPDATE) {
                ActiveDrag drag = activeDrags.get(playerId);
                return control instanceof BlockControl.Handle && drag != null && drag.matchesHandle(msg)
                        && isDragValid(auth, drag, target, nowTick);
            }
            return (msg.actionPhase() != ActionPhase.BEGIN || control instanceof BlockControl.Handle)
                    && (msg.seated() || auth.interactionPermitted());
        }

        private ActiveSession validSession() {
            ActiveSession session = activeSessions.get(playerId);
            return session != null && session.matches(msg) && isCaptureValid(auth, session, target, nowTick)
                    ? session : null;
        }

        private ControlInputLayout layout(CabState state) {
            return layoutFor(target, state.simple());
        }

        private boolean acceptsHeld(ActiveSession session, ControlInputLayout layout, CabControlHost host) {
            Set<String> held = msg.input().held();
            if (held.isEmpty()) return true;
            for (String id : held) {
                if (session != null
                        && layout.accepts(new ControlInput("", 0, ControlInput.Kind.NONE, Set.of(id)), msg.seated())) {
                    continue;
                }
                BlockControl control = host.control(target.blockState(), id);
                if (!(control instanceof BlockControl.Button btn) || !btn.isMomentary()) {
                    return false;
                }
            }
            return true;
        }

        private ActionResult execute(ControlInput input, CabState before) {
            CabInputChange change = new CabInputChange(target, before, msg.seated());
            if (!change.apply(input)) return reject();
            if (change.shuntingBlocked && !change.physical) {
                return ActionResult.rejectedInput(target, before, change.notice, true, releases);
            }
            return commit(change, nowTick, releases);
        }

        private ActionResult rejectEntry(boolean simple) {
            return msg.actionPhase() == ActionPhase.OPEN ? ActionResult.openRejected(msg, simple, releases) : reject();
        }

        private ActionResult reject() {
            return ActionResult.rejected(null, releases);
        }

        private ActionResult noChange() {
            return ActionResult.acceptedNoChange(releases, !msg.inCarriage());
        }
    }

    /**
     * Authoritative pure-Java handler for direct seated cab control operations
     * (1:1 port of original {@code CabControlPacket}: {@code MAX_ID_LENGTH = 256}, seated match,
     * {@code !spectator}, {@code control.accepts(value)}, preserving active held keyboard mask unless
     * mode flips).
     */
    public ActionResult handleCabControl(PlayerAuthContext auth, ConsoleTarget target,
                                         String controlId, int value, long nowTick) {
        Objects.requireNonNull(auth, "auth");
        synchronized (lock) {
            if (controlId == null || controlId.isEmpty()
                    || controlId.length() > CabInteractionProtocol.MAX_ID_LENGTH
                    || !usableSeated(auth, target)) {
                return ActionResult.rejected(null, List.of());
            }
            CabInputChange change = new CabInputChange(target, peekState(target), true);
            if (!change.applyDirect(controlId, value)) return ActionResult.rejected(null, List.of());
            return commitSeated(auth, change, nowTick);
        }
    }

    /**
     * Authoritative pure-Java handler for {@link CabInteractionProtocol#KEYBOARD_STATE_C2S}
     * (1:1 port of original {@code CabKeyboardPacket}: {@code !spectator}, seated console match,
     * {@code !derailed}, {@code SimpleCabControls.validMask}, dispatching to moving carriage OR
     * static bench {@code ConsoleCellData}).
     */
    public ActionResult handleKeyboardState(PlayerAuthContext auth, ConsoleTarget target,
                                            KeyboardStateMsg msg, long nowTick) {
        Objects.requireNonNull(auth, "auth");
        Objects.requireNonNull(msg, "msg");
        synchronized (lock) {
            if (!usableSeated(auth, target) || target.derailed()
                    || msg.inCarriage() != target.key().inCarriage()
                    || !msg.targetId().equals(target.key().targetId())
                    || !msg.cell().equals(target.key().cell())
                    || !SimpleCabControls.validMask(msg.keyboardMask())) {
                return ActionResult.rejected(null, List.of());
            }
            CabInputChange change = new CabInputChange(target, peekState(target), true);
            change.updateKeyboard(msg.toggleSimple(), msg.keyboardMask());
            if (!change.keyboardUpdated) {
                return ActionResult.rejectedInput(target, change.before, change.notice, change.shuntingBlocked, List.of());
            }
            return commitSeated(auth, change, nowTick);
        }
    }

    private static boolean usable(PlayerAuthContext auth, ConsoleTarget target) {
        return auth != null && auth.basicAuthorized() && (target.key().inCarriage() || auth.chunkLoaded());
    }

    private static boolean usableSeated(PlayerAuthContext auth, ConsoleTarget target) {
        return target != null && isDrivingConsoleBlock(target.blockState()) && usable(auth, target)
                && auth.matchesSeatedTarget(target.key());
    }

    private ActionResult commitSeated(PlayerAuthContext auth, CabInputChange change, long nowTick) {
        ActiveSession session = activeSessions.get(auth.playerId());
        if (session != null && session.matchesTarget(change.target)) session.lastInputTick = nowTick;
        return commit(change, nowTick, List.of());
    }

    // =========================================================================
    // 3. Server Tick, Timeout, Disconnect & Shutdown Lifecycle
    // =========================================================================

    /**
     * Sweeps idle capture sessions (&gt; 30 ticks), idle drags (&gt; 30 ticks), and idle held keyboards (&gt; 20 ticks),
     * releasing spring-return handles cleanly.
     */
    public List<ReleaseEffect> tick(long nowTick) {
        return tick(nowTick, null);
    }

    /**
     * Sweeps idle capture sessions (&gt; 30 ticks), optional platform-validated active sessions (alive, non-spectator,
     * still valid target/seat/permissions — 1:1 {@code ControlCaptureSessions.tick}), idle drags (&gt; 30 ticks), and
     * idle desk held-keyboard masks (&gt; 20 ticks).
     */
    public List<ReleaseEffect> tick(long nowTick, Function<ActiveSessionView, SessionTickCheck> validator) {
        synchronized (lock) {
            List<ReleaseEffect> effects = new ArrayList<>();

            // 1. Validate & expire active capture sessions.
            for (ActiveSession session : new ArrayList<>(activeSessions.values())) {
                if (activeSessions.get(session.playerId) != session) continue;
                SessionTickCheck check = validator == null ? null : validator.apply(session.toView());
                ConsoleTarget liveTarget = check == null ? null : check.liveTarget();
                boolean valid = validator == null
                        ? CaptureSession.isWithinTimeout(nowTick, session.lastInputTick)
                        : check != null && check.valid() && isCaptureValid(check.auth(), session, liveTarget, nowTick);
                if (!valid && activeSessions.get(session.playerId) == session) {
                    effects.add(releaseSessionInternal(session, liveTarget, false));
                }
            }

            // 2. Expire timed-out standalone handle drags (> 30 ticks) & release spring handles.
            for (ActiveDrag drag : new ArrayList<>(activeDrags.values())) {
                if (!CaptureSession.isWithinTimeout(nowTick, drag.lastInputTick)) {
                    clearDrag(drag.playerId, null, effects);
                }
            }

            // 3. Expire stale held keyboard / approach inputs (> 20 ticks), leaving handles & enablement intact.
            expireIdleKeyboards(nowTick);
            return List.copyOf(effects);
        }
    }

    /**
     * Cleans up all active capture sessions and standalone drags for a disconnecting player,
     * returning every {@link ReleaseEffect} without dropping separate drag spring-return releases.
     */
    public List<ReleaseEffect> onPlayerDisconnect(UUID playerId) {
        if (playerId == null) {
            return List.of();
        }
        synchronized (lock) {
            List<ReleaseEffect> effects = new ArrayList<>(2);
            clearPlayerInternal(playerId, null, effects);
            return List.copyOf(effects);
        }
    }

    /** Releases all active sessions and drags with spring-return cleanup and clears all server cab state on stop. */
    public List<ReleaseEffect> onServerStopping() {
        synchronized (lock) {
            List<ReleaseEffect> effects = new ArrayList<>();
            List<UUID> players = new ArrayList<>(activeSessions.keySet());
            for (UUID playerId : players) {
                clearPlayerInternal(playerId, null, effects);
            }
            for (UUID playerId : new ArrayList<>(activeDrags.keySet())) {
                clearDrag(playerId, null, effects);
            }
            trainDesks.clear();
            benchRecords.clear();
            stopStates.clear();
            inputSequenceCounter = 0L;
            return List.copyOf(effects);
        }
    }

    /** Alias for {@link #onServerStopping()} matching Z4 lifecycle naming. */
    public void clearAll() {
        onServerStopping();
    }

    // =========================================================================
    // 4. Consist / Bench State Registry & Multi-Cab Arbitration Queries
    // =========================================================================

    /** Drop the old handles even if a different console now occupies the same cell. */
    public record DeskRefresh(Set<ConsoleKey> invalidated, List<ReleaseEffect> releases, boolean lostLastDesk) {
        public DeskRefresh {
            invalidated = Set.copyOf(invalidated);
            releases = List.copyOf(releases);
        }
    }

    /** Reconcile one complete consist after an edit. Unchanged desks keep their live controls and timetables. */
    public DeskRefresh refreshCarriageDesks(UUID trainId, List<ConsoleTarget> current) {
        Objects.requireNonNull(trainId, "trainId");
        var keys = new HashSet<ConsoleKey>();
        for (var target : current) {
            if (!target.key().inCarriage() || !trainId.equals(target.trainId()) || !keys.add(target.key())) {
                throw new IllegalArgumentException("Expected unique carriage consoles for " + trainId);
            }
        }
        synchronized (lock) {
            // Deskless trains can still have a station stop, so include them in removal notifications.
            var desks = trainDesks.computeIfAbsent(trainId, id -> new LinkedHashMap<>());
            boolean hadDesk = desks.values().stream().anyMatch(r -> r.trainControls);
            var invalidated = new HashSet<ConsoleKey>();
            for (var key : desks.keySet()) {
                if (!keys.contains(key)) invalidated.add(key);
            }
            desks.keySet().removeAll(invalidated);
            for (var target : current) {
                var previous = desks.get(target.key());
                var next = ensureRecord(target);
                if (previous != null && previous != next) invalidated.add(target.key());
            }
            var released = revokeMatching(active -> {
                if (!active.key.inCarriage() || !trainId.equals(active.trainId)) return false;
                var desk = desks.get(active.key);
                return desk == null || !desk.sameInstance(active.blockId, active.targetInstanceToken);
            });
            return new DeskRefresh(invalidated, released, hadDesk && desks.values().stream().noneMatch(r -> r.trainControls));
        }
    }

    /** Seeds or refreshes a carriage desk's persisted {@link ConsoleCellData} if not yet tracked in memory. */
    public CabState seedCarriageDesk(ConsoleTarget target, ConsoleCellData savedOrNull) {
        Objects.requireNonNull(target, "target");
        if (!target.key().inCarriage()) {
            throw new IllegalArgumentException("Expected carriage console target");
        }
        synchronized (lock) {
            return ensureRecord(target, savedOrNull).state;
        }
    }

    /** Seeds or refreshes a static bench console's persisted {@link ConsoleCellData} if not yet tracked in memory. */
    public CabState seedBenchState(ConsoleTarget target, ConsoleCellData savedOrNull) {
        Objects.requireNonNull(target, "target");
        if (target.key().inCarriage()) {
            throw new IllegalArgumentException("Expected static bench console target");
        }
        synchronized (lock) {
            return ensureRecord(target, savedOrNull).state;
        }
    }

    /**
     * Legacy HeXie {@code AssembledVehicleCoupling.applyCouplingControlResets}:
     * synchronizes every driving console in a newly coupled consist to zero traction, neutral reverser,
     * and the strongest brake demand across all coupled cabs, clearing held keyboard &amp; approach state.
     *
     * @return authoritative {@link HandleStateMsg} snapshots for every synchronized desk in {@code trainId}.
     */
    public List<HandleStateMsg> applyCouplingControlReset(UUID trainId, double minBrake) {
        if (trainId == null) return List.of();
        synchronized (lock) {
            LinkedHashMap<ConsoleKey, ConsoleRecord> desks = trainDesks.get(trainId);
            if (desks == null || desks.isEmpty()) {
                return List.of();
            }
            double brake = Double.isFinite(minBrake) ? Math.max(0.0, minBrake) : 0.0;
            CabState.BrakeState brakes = new CabState.BrakeState(brake, false, false, false, false);
            boolean matchedCabBrake = false;
            for (ConsoleRecord rec : desks.values()) {
                if (!rec.trainControls) continue;
                CabState st = rec.state;
                if (st.input().brake() > brake || (st.input().brake() == brake && !matchedCabBrake)) {
                    brake = st.input().brake();
                    brakes = st.brakes();
                    matchedCabBrake = true;
                } else if (st.input().brake() == brake) {
                    CabState.BrakeState other = st.brakes();
                    brakes = new CabState.BrakeState(
                            Math.max(brakes.serviceBrake(), other.serviceBrake()),
                            brakes.emergencyHandle() || other.emergencyHandle(),
                            brakes.emergencyLatched() || other.emergencyLatched(),
                            brakes.parking() || other.parking(),
                            false);
                }
            }
            List<HandleStateMsg> broadcasts = new ArrayList<>(desks.size());
            for (ConsoleRecord rec : desks.values()) {
                if (!rec.trainControls) continue;
                CabState prev = rec.state;
                CabState resetSource = prev.withDemands(new CabState.Input(0.0, brake, 0), brakes).withApproach(false);
                CabState synced = CabDeskControls.synchronize(
                        hostFor(rec.kind), rec.blockState, prev, resetSource, 1).withApproach(false);
                rec.state = synced;
                rec.keyboardMask = 0;
                broadcasts.add(rec.handleState());
            }
            return List.copyOf(broadcasts);
        }
    }

    /** Move controls with their carriage before either half evaluates its next driving command. */
    public void onConsistSplit(ConsistTopology head, ConsistTopology tail) {
        synchronized (lock) {
            var desks = trainDesks.get(head.trainId());
            if (desks == null) return;
            var iterator = desks.values().iterator();
            while (iterator.hasNext()) {
                ConsoleRecord desk = iterator.next();
                if (head.containsCarriage(desk.key.targetId())) continue;
                iterator.remove();
                // An interior pickup can also remove a desk entirely.
                if (tail.containsCarriage(desk.key.targetId())) {
                    desk.trainId = tail.trainId();
                    trainDesks.computeIfAbsent(tail.trainId(), k -> new LinkedHashMap<>()).put(desk.key, desk);
                }
            }
            for (ActiveSession session : activeSessions.values()) {
                if (head.trainId().equals(session.trainId) && tail.containsCarriage(session.key.targetId())) {
                    session.trainId = tail.trainId();
                }
            }
            for (ActiveDrag drag : activeDrags.values()) {
                if (head.trainId().equals(drag.trainId) && tail.containsCarriage(drag.key.targetId())) {
                    drag.trainId = tail.trainId();
                }
            }
        }
    }

    /** Removes all tracked desks, stop state, and active sessions belonging to a removed/disassembled consist. */
    public List<ReleaseEffect> onConsistRemoved(UUID trainId) {
        if (trainId == null) {
            return List.of();
        }
        synchronized (lock) {
            List<ReleaseEffect> effects = revokeMatching(active -> trainId.equals(active.trainId));
            trainDesks.remove(trainId);
            stopStates.remove(trainId);
            return effects;
        }
    }

    /** Removes a broken/unloaded static bench console and revokes any session targeting it. */
    public List<ReleaseEffect> onBenchRemoved(ConsoleKey benchKey) {
        if (benchKey == null || benchKey.inCarriage()) {
            return List.of();
        }
        synchronized (lock) {
            List<ReleaseEffect> effects = revokeMatching(active -> benchKey.equals(active.key));
            benchRecords.remove(benchKey);
            return effects;
        }
    }

    private List<ReleaseEffect> revokeMatching(Predicate<ActiveInteraction> removed) {
        List<ReleaseEffect> effects = new ArrayList<>();
        activeSessions.values().removeIf(session -> {
            if (!removed.test(session)) return false;
            effects.add(session.revoke(false));
            return true;
        });
        activeDrags.values().removeIf(removed);
        return List.copyOf(effects);
    }

    /** Builds oldest-to-most-recently-operated {@link TrainControlInput.DeskInput}s for {@code trainId}. */
    public List<TrainControlInput.DeskInput> deskInputsForTrain(UUID trainId) {
        if (trainId == null) {
            return List.of();
        }
        synchronized (lock) {
            LinkedHashMap<ConsoleKey, ConsoleRecord> desks = trainDesks.get(trainId);
            if (desks == null || desks.isEmpty()) {
                return List.of();
            }
            return desks.values().stream()
                    .filter(r -> r.trainControls)
                    .sorted(CAB_ORDER)
                    .map(r -> {
                        boolean approach = r.state.approachHeld()
                                || (r.keyboardMask & SimpleCabControls.APPROACH) != 0;
                        return new TrainControlInput.DeskInput(
                                r.state,
                                hostFor(r.kind).trainControl(r.blockState),
                                r.directionRelativeToTrain,
                                r.keyboardMask,
                                approach);
                    })
                    .toList();
        }
    }

    // Match legacy cab arbitration when two desks have the same saved input sequence.
    private static final Comparator<ConsoleRecord> CAB_ORDER = Comparator
            .comparingLong((ConsoleRecord r) -> r.inputSequence)
            .thenComparing(r -> r.key.targetId())
            .thenComparingLong(r -> {
                Cell pos = r.key.cell();
                return ((long) pos.x() << 38) | ((pos.z() & 0x3ffffffL) << 12) | (pos.y() & 0xfffL);
            });

    /** One consistent snapshot of the enabled desk, without serialized timetables for every cab. */
    public record DeskActivity(CabControlArbitration.Selection selection, ConsoleKey key, CabState state,
                               int keyboardMask, int directionRelativeToTrain) {
        private static final DeskActivity NONE = new DeskActivity(
                new CabControlArbitration.Selection(0, null), null, CabState.NEUTRAL, 0, 1);

        public boolean approachingStation() {
            return state.approachHeld() || (keyboardMask & SimpleCabControls.APPROACH) != 0;
        }

        public int travelDirection() {
            int reverser = SimpleCabControls.effectiveInput(state, keyboardMask, 0.0).reverser();
            return (reverser == 0 ? 1 : reverser) * directionRelativeToTrain;
        }

        public int manualSteer() {
            if (state.drivingMode() == CabState.Mode.AUTOMATIC) return 0;
            return SimpleCabControls.steering(keyboardMask) * directionRelativeToTrain;
        }
    }

    public DeskActivity deskActivity(UUID trainId) {
        synchronized (lock) {
            var desks = trainDesks.get(trainId);
            if (desks == null || desks.isEmpty()) return DeskActivity.NONE;
            int enabled = 0;
            ConsoleRecord selected = null;
            for (var desk : desks.values()) {
                if (!desk.trainControls || !desk.state.enabled()) continue;
                enabled++;
                if (selected == null || CAB_ORDER.compare(desk, selected) >= 0) selected = desk;
            }
            if (selected == null) return DeskActivity.NONE;
            var selection = new CabControlArbitration.Selection(enabled, selected.state.drivingMode());
            return new DeskActivity(selection, selected.key, selected.state, selected.keyboardMask,
                    selected.directionRelativeToTrain);
        }
    }

    public int activeDeskDirectionForTrain(UUID trainId) {
        return deskActivity(trainId).directionRelativeToTrain();
    }

    public int activeTravelDirectionForTrain(UUID trainId) {
        return deskActivity(trainId).travelDirection();
    }

    public int activeManualSteerForTrain(UUID trainId) {
        return deskActivity(trainId).manualSteer();
    }
    /** Builds authoritative S2C {@link HandleStateMsg} snapshots (with {@code boolean simple}) for every desk on {@code trainId}. */
    public List<HandleStateMsg> handleStatesForTrain(UUID trainId) {
        if (trainId == null) {
            return List.of();
        }
        synchronized (lock) {
            LinkedHashMap<ConsoleKey, ConsoleRecord> desks = trainDesks.get(trainId);
            if (desks == null || desks.isEmpty()) {
                return List.of();
            }
            List<HandleStateMsg> out = new ArrayList<>(desks.size());
            for (ConsoleRecord r : desks.values()) {
                out.add(r.handleState());
            }
            return List.copyOf(out);
        }
    }

    public Optional<CabState> currentState(ConsoleKey key) {
        if (key == null) return Optional.empty();
        synchronized (lock) {
            ConsoleRecord rec = findRecord(key);
            return rec == null ? Optional.empty() : Optional.of(rec.state);
        }
    }

    public Optional<ConsoleCellData> currentCellData(ConsoleKey key) {
        if (key == null) return Optional.empty();
        synchronized (lock) {
            ConsoleRecord rec = findRecord(key);
            return rec == null ? Optional.empty() : Optional.of(rec.cellData());
        }
    }

    /** Read-only snapshot of one carriage console desk for external timetable/dispatch layers. */
    public record DeskTimetableView(
            ConsoleKey key,
            UUID carriageId,
            Cell cell,
            int directionRelativeToTrain,
            CabState state,
            boolean approachingStation,
            boolean activeSelected,
            byte[] pendingTimetableOpaque
    ) {
        public DeskTimetableView {
            pendingTimetableOpaque = pendingTimetableOpaque == null ? new byte[0] : pendingTimetableOpaque.clone();
        }
    }

    /** Returns every seeded carriage console desk on {@code trainId} in input-sequence order. */
    public List<DeskTimetableView> carriageConsoleViews(UUID trainId) {
        if (trainId == null) return List.of();
        synchronized (lock) {
            LinkedHashMap<ConsoleKey, ConsoleRecord> desks = trainDesks.get(trainId);
            if (desks == null || desks.isEmpty()) return List.of();
            List<ConsoleRecord> ordered = desks.values().stream()
                    .sorted(CAB_ORDER)
                    .toList();
            DeskActivity active = deskActivity(trainId);
            ConsoleKey selectedKey = active.selection().conflicting() ? null : active.key();
            List<DeskTimetableView> out = new ArrayList<>(ordered.size());
            for (ConsoleRecord r : ordered) {
                boolean approach = r.state.approachHeld()
                        || (r.keyboardMask & SimpleCabControls.APPROACH) != 0;
                out.add(new DeskTimetableView(
                        r.key,
                        r.key.targetId(),
                        r.key.cell(),
                        r.directionRelativeToTrain,
                        r.state,
                        approach,
                        r.key.equals(selectedKey),
                        r.pendingTimetableOpaque));
            }
            return List.copyOf(out);
        }
    }

    /** Returns {@code true} if {@code trainId} has conflicting enabled cab modes. */
    public boolean hasConflictingCabs(UUID trainId) {
        return deskActivity(trainId).selection().conflicting();
    }

    /**
     * Seated and direct clicks can address the same bench with different target IDs.
     * Keep all live records in sync so the next input or release cannot undo an item exchange.
     */
    public void updateBenchTimetable(String dimensionId, Cell cell, byte[] nextOpaque) {
        synchronized (lock) {
            for (ConsoleRecord rec : benchRecords.values()) {
                if (rec.key.dimensionId().equals(dimensionId) && rec.key.cell().equals(cell)) {
                    rec.setPendingTimetable(nextOpaque);
                }
            }
        }
    }

    /** Updates the opaque pending timetable payload stored on {@code key} and returns the updated cell data. */
    public Optional<ConsoleCellData> updatePendingTimetable(ConsoleKey key, byte[] nextOpaque) {
        if (key == null) return Optional.empty();
        synchronized (lock) {
            ConsoleRecord rec = findRecord(key);
            if (rec == null) return Optional.empty();
            rec.setPendingTimetable(nextOpaque);
            return Optional.of(rec.cellData());
        }
    }

    public Set<UUID> activeTrainIds() {
        synchronized (lock) {
            return Set.copyOf(trainDesks.keySet());
        }
    }

    public Set<ConsoleKey> activeBenchKeys() {
        synchronized (lock) {
            return Set.copyOf(benchRecords.keySet());
        }
    }

    public StationStopControl.State stationStopState(UUID trainId) {
        if (trainId == null) return StationStopControl.State.RUNNING;
        synchronized (lock) {
            return stopStates.getOrDefault(trainId, StationStopControl.State.RUNNING);
        }
    }

    public void setStationStopState(UUID trainId, StationStopControl.State state) {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(state, "state");
        synchronized (lock) {
            stopStates.put(trainId, state);
        }
    }

    public Optional<ActiveSessionView> activeSession(UUID playerId) {
        if (playerId == null) return Optional.empty();
        synchronized (lock) {
            ActiveSession s = activeSessions.get(playerId);
            return s == null ? Optional.empty() : Optional.of(s.toView());
        }
    }

    public int activeSessionCount() {
        synchronized (lock) {
            return activeSessions.size();
        }
    }

    public int activeDragCount() {
        synchronized (lock) {
            return activeDrags.size();
        }
    }

    // =========================================================================
    // 5. Internal Execution, Synchronization & Validation Helpers
    // =========================================================================

    private ActionResult commit(CabInputChange change, long nowTick, List<ReleaseEffect> releases) {
        ConsoleRecord record = ensureRecord(change.target);
        boolean keysChanged = change.keyboardUpdated && record.keyboardMask != change.mask;
        record.state = change.state;
        if (change.keyboardUpdated) {
            record.keyboardMask = change.mask;
            record.lastKeyboardTick = nowTick;
        }
        boolean driving = keysChanged || !change.demands.isEmpty() || !record.surfaceOnly(change.before);
        if (driving && (keysChanged || change.physical || !change.before.equals(change.state))) {
            record.inputSequence = ++inputSequenceCounter;
        }

        List<HandleStateMsg> broadcasts = new ArrayList<>();
        broadcasts.add(record.handleState());
        if (driving && record.key.inCarriage() && (change.physical || change.keyboardUpdated)) {
            synchronizeSiblingCabs(record.trainId, record, change.before, record.state, change.demands, broadcasts);
        }
        return new ActionResult(!change.shuntingBlocked, null, change.notice, record.state, record.cellData(),
                broadcasts, releases, false, !record.key.inCarriage());
    }

    /** Propagate changed demands to sibling desks. */
    private void synchronizeSiblingCabs(UUID trainId, ConsoleRecord source, CabState before, CabState after,
                                        Set<CabTrainControl.Demand> operated, List<HandleStateMsg> broadcasts) {
        if (!source.trainControls) return;
        boolean automaticChanged = before.automatic() != after.automatic();
        boolean shuntingChanged = before.simple() != after.simple();
        boolean powerChanged = operated.contains(CabTrainControl.Demand.POWER)
                || before.input().power() != after.input().power();
        boolean brakeChanged = operated.contains(CabTrainControl.Demand.BRAKE)
                || before.input().brake() != after.input().brake()
                || !before.brakes().equals(after.brakes());
        boolean directionChanged = operated.contains(CabTrainControl.Demand.REVERSER)
                || before.input().reverser() != after.input().reverser();
        boolean demandsChanged = powerChanged || brakeChanged || directionChanged;
        if (!automaticChanged && !shuntingChanged && !demandsChanged) {
            return;
        }
        LinkedHashMap<ConsoleKey, ConsoleRecord> desks = trainDesks.get(trainId);
        if (desks == null || desks.size() <= 1) {
            return;
        }
        int sourceDir = source.directionRelativeToTrain;
        for (ConsoleRecord other : desks.values()) {
            if (!other.trainControls || other.key.equals(source.key)) {
                continue;
            }
            CabState prev = other.state;
            if (shuntingChanged) {
                if (prev.simple() == after.simple() || !hostFor(other.kind).keyboardActions(other.blockState, prev.simple())
                        .contains(CabControlHost.KeyboardAction.TOGGLE_SIMPLE)) continue;
                // Match the local toggle without carrying directional keys across layouts.
                other.state = prev.withSimple(after.simple());
                other.keyboardMask &= SimpleCabControls.APPROACH;
                broadcasts.add(other.handleState());
                continue;
            }
            if (automaticChanged && prev.mode() != after.mode() && CabConsoleGeometry.hasDmi(other.kind)) {
                // A pure DMI switch preserves detents and cruise. A mixed handle may also change power.
                var surface = new ControlState(prev.handlePositions());
                var request = prev.request().withAutomatic(after.automatic());
                for (var mount : hostFor(other.kind).surfaceGeometry(other.blockState).mounts()) {
                    if (mount.module() instanceof CabTerminalModule terminal) {
                        surface = terminal.restore(surface, request);
                    }
                }
                prev = new CabState(prev.input(), after.mode(), prev.brakes(), prev.approachHeld(),
                        prev.deskEnabled(), prev.simple(), surface.positions());
                if (!demandsChanged) {
                    other.state = prev;
                    broadcasts.add(other.handleState());
                }
            }
            if (!demandsChanged) continue;
            int relDir = sourceDir * other.directionRelativeToTrain;
            CabState.Input demand = new CabState.Input(
                    powerChanged ? after.input().power() : prev.input().power(),
                    brakeChanged ? after.input().brake() : prev.input().brake(),
                    directionChanged ? after.input().reverser() * relDir : prev.input().reverser());
            CabState syncedSource = prev.withDemands(demand, brakeChanged ? after.brakes() : prev.brakes());
            CabState synced = CabDeskControls.synchronize(
                    hostFor(other.kind), other.blockState, prev, syncedSource, 1);
            if (directionChanged && demand.reverser() == 0) {
                synced = synced.withApproach(false);
                other.keyboardMask &= ~SimpleCabControls.APPROACH;
            }
            other.state = synced;
            broadcasts.add(other.handleState());
        }
    }

    private ReleaseEffect releaseSessionInternal(ActiveSession session, ConsoleTarget liveTarget, boolean explicit) {
        activeSessions.remove(session.playerId, session);
        ActiveDrag drag = activeDrags.get(session.playerId);
        if (drag != null && drag.key.equals(session.key)) {
            activeDrags.remove(session.playerId);
        }

        // If the console block/BE was replaced, revoke capture without mutating the new block.
        if (liveTarget != null && !session.matchesTarget(liveTarget)) {
            return session.revoke(false);
        }

        ConsoleRecord rec = findRecord(session.key);
        if (rec == null || !rec.sameInstance(session.blockId, session.targetInstanceToken)) {
            return session.revoke(rec == null && session.seated && explicit);
        }

        CabControlHost host = hostFor(rec.kind);
        BlockStateData block = liveTarget != null ? liveTarget.blockState() : rec.blockState;
        double speed = !rec.key.inCarriage() ? 0.0
                : (liveTarget != null ? liveTarget.speedMps() : rec.lastKnownSpeedMps);
        CabState before = rec.state;
        int beforeMask = rec.keyboardMask;
        CabState released = CabDeskControls.releaseSpringHandles(host, block, before, speed)
                .withApproach(false);
        CabState clearedHeld = CabDeskControls.applyHeldUpdate(host, block, released, Set.of(), speed);
        if (clearedHeld != null) {
            released = clearedHeld;
        }
        rec.state = released;
        rec.keyboardMask = 0;
        if (beforeMask != 0 || (!before.equals(released) && !rec.surfaceOnly(before))) {
            rec.inputSequence = ++inputSequenceCounter;
        }

        return releaseEffect(session, rec, before, session.revocation(released.simple()), session.seated && explicit);
    }

    private void clearDrag(UUID playerId, ConsoleTarget liveTarget, List<ReleaseEffect> effects) {
        ActiveDrag drag = activeDrags.remove(playerId);
        if (drag == null) return;
        if (liveTarget != null && drag.key.equals(liveTarget.key()) && !drag.matchesTarget(liveTarget)) return;
        ConsoleRecord rec = findRecord(drag.key);
        if (rec == null || !rec.sameInstance(drag.blockId, drag.targetInstanceToken)) {
            return;
        }
        CabControlHost host = hostFor(rec.kind);
        double speed = rec.key.inCarriage() ? rec.lastKnownSpeedMps : 0.0;
        CabState before = rec.state;
        CabState released = CabDeskControls.releaseSpringHandles(host, rec.blockState, before, speed);
        if (released == null || released.equals(before)) {
            return;
        }
        rec.state = released;
        if (!rec.surfaceOnly(before)) rec.inputSequence = ++inputSequenceCounter;
        effects.add(releaseEffect(drag, rec, before, null, false));
    }

    private ReleaseEffect releaseEffect(ActiveInteraction source, ConsoleRecord rec, CabState before,
                                        CaptureResultMsg revocation, boolean dismount) {
        List<HandleStateMsg> siblings = new ArrayList<>();
        if (rec.key.inCarriage() && !before.equals(rec.state) && !rec.surfaceOnly(before)) {
            synchronizeSiblingCabs(rec.trainId, rec, before, rec.state, Set.of(), siblings);
        }
        return new ReleaseEffect(source.playerId, source.key, rec.trainId, rec.kind, revocation, rec.state,
                rec.cellData(), rec.handleState(), dismount, siblings);
    }

    private void clearPlayerInternal(UUID playerId, ConsoleTarget liveTarget, List<ReleaseEffect> effects) {
        ActiveSession session = activeSessions.get(playerId);
        if (session != null) {
            ConsoleTarget sessionTarget = liveTarget != null && session.key.equals(liveTarget.key()) ? liveTarget : null;
            effects.add(releaseSessionInternal(session, sessionTarget, false));
        }
        clearDrag(playerId, liveTarget, effects);
    }

    private void expireIdleKeyboards(long nowTick) {
        for (LinkedHashMap<ConsoleKey, ConsoleRecord> desks : trainDesks.values()) {
            for (ConsoleRecord rec : desks.values()) {
                expireRecordKeyboard(rec, nowTick);
            }
        }
        for (ConsoleRecord rec : benchRecords.values()) {
            expireRecordKeyboard(rec, nowTick);
        }
    }

    private static void expireRecordKeyboard(ConsoleRecord rec, long nowTick) {
        if ((rec.keyboardMask != 0 || rec.state.approachHeld())
                && nowTick - rec.lastKeyboardTick > KEYBOARD_TIMEOUT_TICKS) {
            rec.keyboardMask = 0;
            if (rec.state.approachHeld()) {
                rec.state = rec.state.withApproach(false);
            }
        }
    }

    private static ControlInputLayout layoutFor(ConsoleTarget target, boolean simple) {
        if (target.kind() == ConsoleKind.OMNI) {
            ControlInputLayout custom = CabControlLayouts.createInputLayout(
                    OmniConsoleCabHost.INSTANCE, target.blockState(), simple);
            if (custom != ControlInputLayout.EMPTY) {
                return custom;
            }
        }
        return CabControlLayouts.forConsole(target.kind(), target.facing(), simple);
    }

    private boolean isCaptureValid(PlayerAuthContext auth, ActiveSession session,
                                   ConsoleTarget target, long nowTick) {
        if (session == null || !session.valid(auth, target, nowTick)) return false;
        ControlInputLayout layout = layoutFor(target, peekState(target).simple());
        if (session.seated) return auth.matchesSeatedTarget(target.key()) && layout.seatedCapture();
        return CaptureSession.allowsCapture(layout, false, auth.mayBuild(),
                hostFor(target.kind()).allowsWorldControl(), session.entryKey)
                && auth.interactionPermitted()
                && !isOccupiedSeatedByOtherPlayer(target.key(), session.playerId, nowTick);
    }

    private boolean isDragValid(PlayerAuthContext auth, ActiveDrag drag, ConsoleTarget target, long nowTick) {
        if (!drag.valid(auth, target, nowTick)) return false;
        if (drag.seated) return auth.matchesSeatedTarget(target.key());
        CabControlHost host = hostFor(target.kind());
        return host.allowsWorldControl() && auth.mayBuild() && auth.interactionPermitted()
                && !isOccupiedSeatedByOtherPlayer(target.key(), drag.playerId, nowTick);
    }

    private boolean isOccupiedSeatedByOtherPlayer(ConsoleKey key, UUID actingPlayerId, long nowTick) {
        for (ActiveSession s : activeSessions.values()) {
            if (s.seated && s.key.equals(key) && !s.playerId.equals(actingPlayerId)
                    && CaptureSession.isWithinTimeout(nowTick, s.lastInputTick)) {
                return true;
            }
        }
        return false;
    }

    /** Side-effect-free state read used during pre-auth checks so rejected packets never create records. */
    private CabState peekState(ConsoleTarget target) {
        var desks = target.key().inCarriage() ? trainDesks.get(target.trainId()) : benchRecords;
        ConsoleRecord record = desks == null ? null : desks.get(target.key());
        if (record != null && record.sameInstance(target.blockState().blockId(), target.targetInstanceToken())) {
            return record.state;
        }
        return fromConsoleCellData(extractConsoleCellData(target.blockState()).orElse(null),
                target.kind(), target.blockState());
    }

    private ConsoleRecord ensureRecord(ConsoleTarget target) {
        return ensureRecord(target, null);
    }

    /** Seeding and the first packet can arrive in either order. Both must retain the saved desk priority. */
    private ConsoleRecord ensureRecord(ConsoleTarget target, ConsoleCellData saved) {
        boolean carriage = target.key().inCarriage();
        Map<ConsoleKey, ConsoleRecord> desks = carriage
                ? trainDesks.computeIfAbsent(target.trainId(), k -> new LinkedHashMap<>()) : benchRecords;
        ConsoleRecord existing = desks.get(target.key());
        boolean known = existing != null
                && existing.sameInstance(target.blockState().blockId(), target.targetInstanceToken());
        if (saved == null && (!known || (carriage && existing.inputSequence == 0L))) {
            saved = extractConsoleCellData(target.blockState()).orElse(null);
        }
        long sequence = carriage && saved != null ? saved.persistedInputSequence() : 0L;
        inputSequenceCounter = Math.max(inputSequenceCounter, sequence);
        if (known) {
            existing.refreshMetadata(target);
            if (existing.inputSequence == 0L) existing.inputSequence = sequence;
            return existing;
        }

        ConsoleRecord created = new ConsoleRecord(target, fromConsoleCellData(saved, target.kind(), target.blockState()),
                saved == null ? null : saved.pendingTimetableOpaque(), sequence);
        desks.put(target.key(), created);
        return created;
    }

    private ConsoleRecord findRecord(ConsoleKey key) {
        if (key.inCarriage()) {
            for (LinkedHashMap<ConsoleKey, ConsoleRecord> desks : trainDesks.values()) {
                ConsoleRecord found = desks.get(key);
                if (found != null) {
                    return found;
                }
            }
            return null;
        }
        return benchRecords.get(key);
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null
                && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z())
                && Double.isFinite(v.lengthSquared());
    }

    private static Map<ConsoleKind, CabControlHost> buildHosts() {
        EnumMap<ConsoleKind, CabControlHost> map = new EnumMap<>(ConsoleKind.class);
        for (ConsoleKind kind : ConsoleKind.values()) {
            if (kind == ConsoleKind.OMNI) {
                map.put(kind, OmniConsoleCabHost.INSTANCE);
            } else {
                map.put(kind, CabControlLayouts.hostFor(kind, () -> CabConsoleGeometry.surface(kind)));
            }
        }
        return Map.copyOf(map);
    }
}
