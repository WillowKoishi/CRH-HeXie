package willow.train.hexie.traincontrol.cab;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.CaptureSession;
import willow.train.hexie.base.picking.ControlInput;
import willow.train.hexie.base.picking.ControlInputLayout;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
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
            this.trainId = target.trainId();
            this.blockState = target.blockState();
            this.kind = target.kind();
            this.facing = target.facing();
            this.directionRelativeToTrain = target.directionRelativeToTrain();
            this.lastKnownSpeedMps = target.speedMps();
            this.targetInstanceToken = target.targetInstanceToken();
            this.state = Objects.requireNonNull(state, "state");
            this.pendingTimetableOpaque = pendingTimetableOpaque == null
                    ? new byte[0] : pendingTimetableOpaque.clone();
            this.inputSequence = seq;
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
            this.facing = target.facing();
            this.directionRelativeToTrain = target.directionRelativeToTrain();
            this.lastKnownSpeedMps = target.key().inCarriage() ? target.speedMps() : 0.0;
            if (this.targetInstanceToken == 0L && target.targetInstanceToken() != 0L) {
                this.targetInstanceToken = target.targetInstanceToken();
            }
        }
    }

    private static final class ActiveSession {
        final UUID playerId;
        final ConsoleKey key;
        UUID trainId;
        final ConsoleKind kind;
        final BlockId blockId;
        final boolean seated;
        final int entryKey;
        final long requestId;
        final Vec anchorPoint;
        final boolean offhand;
        final long targetInstanceToken;
        long lastInputTick;

        ActiveSession(UUID playerId, ConsoleTarget target, CaptureActionMsg msg, long nowTick) {
            this.playerId = playerId;
            this.key = target.key();
            this.trainId = target.trainId();
            this.kind = target.kind();
            this.blockId = target.blockState().blockId();
            this.seated = msg.seated();
            this.entryKey = msg.entryKey();
            this.requestId = msg.requestId();
            this.anchorPoint = msg.hitPoint();
            this.offhand = msg.offhand();
            this.targetInstanceToken = target.targetInstanceToken();
            this.lastInputTick = nowTick;
        }

        boolean matches(CaptureActionMsg msg) {
            return key.inCarriage() == msg.inCarriage()
                    && key.targetId().equals(msg.targetId())
                    && key.cell().equals(msg.cell())
                    && seated == msg.seated();
        }

        boolean matchesTarget(ConsoleTarget target) {
            return target != null
                    && key.equals(target.key())
                    && blockId.equals(target.blockState().blockId())
                    && targetInstanceToken == target.targetInstanceToken();
        }

        ActiveSessionView toView() {
            return new ActiveSessionView(
                    playerId, key, trainId, kind, seated, entryKey, requestId,
                    anchorPoint, offhand, lastInputTick, targetInstanceToken, blockId);
        }
    }

    private static final class ActiveDrag {
        final UUID playerId;
        final ConsoleKey key;
        UUID trainId;
        final ConsoleKind kind;
        final BlockId blockId;
        final boolean seated;
        final String controlId;
        final Vec hitPoint;
        final boolean offhand;
        final long targetInstanceToken;
        long lastInputTick;

        ActiveDrag(UUID playerId, ConsoleTarget target, CaptureActionMsg msg, long nowTick) {
            this.playerId = playerId;
            this.key = target.key();
            this.trainId = target.trainId();
            this.kind = target.kind();
            this.blockId = target.blockState().blockId();
            this.seated = msg.seated();
            this.controlId = msg.input().controlId();
            this.hitPoint = msg.hitPoint();
            this.offhand = msg.offhand();
            this.targetInstanceToken = target.targetInstanceToken();
            this.lastInputTick = nowTick;
        }

        boolean matches(CaptureActionMsg msg) {
            return key.inCarriage() == msg.inCarriage()
                    && key.targetId().equals(msg.targetId())
                    && key.cell().equals(msg.cell())
                    && seated == msg.seated();
        }

        boolean matchesTarget(ConsoleTarget target) {
            return target != null
                    && key.equals(target.key())
                    && blockId.equals(target.blockState().blockId())
                    && targetInstanceToken == target.targetInstanceToken();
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
        return state != null && !state.isAir() && state.blockId().path().endsWith("_driving_console");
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

    /** Restores a normalized {@link CabState} from Z0 typed {@link ConsoleCellData}. */
    public static CabState fromConsoleCellData(ConsoleCellData data, ConsoleKind kind) {
        ConsoleKind effective = kind == null ? ConsoleKind.CRH2A_STANDARD : kind;
        if (data == null) {
            return defaultCabState(effective);
        }
        CabTrainControl desk = CabControlLayouts.trainControlFor(effective);
        boolean simple = desk == CabTrainControl.NONE || data.simple();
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
                desk != CabTrainControl.NONE && data.automatic() ? CabState.Mode.AUTOMATIC : CabState.Mode.MANUAL,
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

    /** Returns the live speed=0 DMI display state for a static world bench console (preserving MANUAL/AUTOMATIC). */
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
                    st.drivingMode() == CabState.Mode.AUTOMATIC, st.input().power(), st.input().brake());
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
            UUID playerId = auth.playerId();
            ActionPhase phase = msg.actionPhase();
            List<ReleaseEffect> releaseEffects = new ArrayList<>();

            // 1. CLOSE / EXIT: release active capture session, release spring handles, optional dismount on explicit EXIT.
            if (phase == ActionPhase.CLOSE || phase == ActionPhase.EXIT) {
                ActiveSession session = activeSessions.get(playerId);
                ReleaseEffect effect = null;
                if (session != null && session.matches(msg)) {
                    boolean explicit = phase == ActionPhase.EXIT && isCaptureValid(auth, session, target, nowTick);
                    effect = releaseSessionInternal(session, target, explicit);
                    releaseEffects.add(effect);
                }
                ActiveDrag drag = activeDrags.get(playerId);
                if (drag != null && drag.matches(msg)) {
                    activeDrags.remove(playerId);
                }
                if (effect == null) {
                    return ActionResult.rejected(null, releaseEffects);
                }
                List<HandleStateMsg> hs = effect.handleStatePacket() != null
                        ? List.of(effect.handleStatePacket()) : List.of();
                return new ActionResult(
                        true,
                        effect.revocationPacket(),
                        null,
                        effect.releasedState(),
                        effect.updatedCellData(),
                        hs,
                        releaseEffects,
                        effect.shouldDismount(),
                        !effect.key().inCarriage());
            }

            // 2. END: finish active handle drag and release spring-return handle against authoritative server state.
            if (phase == ActionPhase.END) {
                ActiveDrag drag = activeDrags.get(playerId);
                if (drag == null || !drag.matches(msg)
                        || !drag.controlId.equals(msg.input().controlId())
                        || drag.offhand != msg.offhand()) {
                    return ActionResult.rejected(null, releaseEffects);
                }
                activeDrags.remove(playerId);
                if (!isDragValid(auth, drag, target, nowTick)) {
                    return ActionResult.acceptedNoChange(releaseEffects, !drag.key.inCarriage());
                }
                CabControlHost host = hostFor(target.kind());
                BlockControl ctrl = host.control(target.blockState(), drag.controlId);
                if (ctrl instanceof BlockControl.Handle handle && handle.hasSpringReturn()) {
                    CabState currentState = peekState(target);
                    Set<String> held = msg.input().held();
                    ActiveSession session = activeSessions.get(playerId);
                    ControlInputLayout layout = CabControlLayouts.forConsole(target.kind(), target.facing(), currentState.simple());
                    if (!held.isEmpty() && (session == null || !session.matches(msg)
                            || !isCaptureValid(auth, session, target, nowTick)
                            || !layout.accepts(new ControlInput("", 0, ControlInput.Kind.NONE, held), drag.seated))) {
                        held = Set.of();
                    }
                    ControlInput release = CabControlLayouts.normalizeInput(
                            host, target.blockState(), currentState,
                            new ControlInput(handle.id(), 0, ControlInput.Kind.RELEASE_HANDLE, held));
                    if (release != null) {
                        return executeNormalizedInput(auth, target, drag.seated, release, nowTick, releaseEffects);
                    }
                }
                return ActionResult.acceptedNoChange(releaseEffects, !target.key().inCarriage());
            }

            // 3. Common authorization & target checks for OPEN, OPERATE, BEGIN, UPDATE (strictly side-effect-free!).
            boolean isOpen = phase == ActionPhase.OPEN;
            boolean validTarget = target != null
                    && msg.inCarriage() == target.key().inCarriage()
                    && msg.targetId().equals(target.key().targetId())
                    && msg.cell().equals(target.key().cell())
                    && isDrivingConsoleBlock(target.blockState());
            if (!auth.basicAuthorized() || !isFiniteVec(msg.hitPoint()) || !validTarget
                    || (!target.key().inCarriage() && !auth.chunkLoaded())) {
                clearPlayerInternal(playerId, validTarget ? target : null, releaseEffects);
                return isOpen
                        ? ActionResult.openRejected(msg, false, releaseEffects)
                        : ActionResult.rejected(null, releaseEffects);
            }

            CabControlHost host = hostFor(target.kind());
            CabState peekedState = peekState(target);
            ControlInputLayout layout = CabControlLayouts.forConsole(target.kind(), target.facing(), peekedState.simple());

            if (msg.seated()) {
                if (!auth.seatedOnTargetConsole() || !auth.matchesSeatedTarget(target.key())
                        || !layout.seatedCapture()) {
                    clearPlayerInternal(playerId, target, releaseEffects);
                    return isOpen
                            ? ActionResult.openRejected(msg, peekedState.simple(), releaseEffects)
                            : ActionResult.rejected(null, releaseEffects);
                }
            } else {
                if (!host.allowsWorldControl() || !auth.mayBuild()) {
                    clearPlayerInternal(playerId, target, releaseEffects);
                    return isOpen
                            ? ActionResult.openRejected(msg, peekedState.simple(), releaseEffects)
                            : ActionResult.rejected(null, releaseEffects);
                }
                if (isOccupiedSeatedByOtherPlayer(target.key(), playerId, nowTick)) {
                    return isOpen
                            ? ActionResult.openRejected(msg, peekedState.simple(), releaseEffects)
                            : ActionResult.rejected(null, releaseEffects);
                }
            }

            ActiveSession previous = activeSessions.get(playerId);
            if (previous != null && !previous.matches(msg) && (isOpen || msg.seated())) {
                ConsoleTarget prevLive = previous.key.equals(target.key()) ? target : null;
                releaseEffects.add(releaseSessionInternal(previous, prevLive, false));
            }

            // The client picked the visible control in its displayed pose.
            if (isOpen) {
                ActiveSession stillOpen = activeSessions.get(playerId);
                if (stillOpen != null) {
                    ConsoleTarget openLive = stillOpen.key.equals(target.key()) ? target : null;
                    releaseEffects.add(releaseSessionInternal(stillOpen, openLive, false));
                }
                ActiveDrag staleDrag = activeDrags.remove(playerId);
                if (staleDrag != null && (!staleDrag.key.equals(target.key()) || staleDrag.matchesTarget(target))) {
                    ReleaseEffect dragEffect = releaseDragSpringHandles(staleDrag);
                    if (dragEffect != null) {
                        releaseEffects.add(dragEffect);
                    }
                }
                CabState postReleaseState = peekState(target);
                if (!msg.seated() && !auth.interactionPermitted()) {
                    return ActionResult.openRejected(msg, postReleaseState.simple(), releaseEffects);
                }
                ConsoleRecord rec = ensureRecord(target);
                ActiveSession created = new ActiveSession(playerId, target, msg, nowTick);
                activeSessions.put(playerId, created);
                CaptureResultMsg acceptedReply = new CaptureResultMsg(
                        msg.targetId(), msg.cell(), msg.seated(), msg.requestId(), true, rec.state.simple());
                HandleStateMsg hsMsg = HandleStateMsg.fromCabState(
                        target.trainId(), target.key().targetId(), target.key().cell(), rec.state, rec.kind);
                return new ActionResult(
                        true,
                        acceptedReply,
                        null,
                        rec.state,
                        toConsoleCellData(rec.state, rec.pendingTimetableOpaque, rec.inputSequence),
                        List.of(hsMsg),
                        releaseEffects,
                        false,
                        !target.key().inCarriage());
            }

            // 5. OPERATE / BEGIN / UPDATE: verify active capture (never silently recreate a refused/revoked capture).
            ActiveSession captured = activeSessions.get(playerId);
            boolean capture = captured != null && captured.matches(msg)
                    && isCaptureValid(auth, captured, target, nowTick);
            if (captured != null && captured.matches(msg) && !capture) {
                releaseEffects.add(releaseSessionInternal(captured, target, false));
                captured = null;
            }

            CabState currentState = peekState(target);
            layout = CabControlLayouts.forConsole(target.kind(), target.facing(), currentState.simple());
            boolean bound = phase == ActionPhase.OPERATE && capture && layout.accepts(msg.input(), msg.seated());
            if (!bound) {
                if (!msg.input().held().isEmpty() && !(capture && layout.accepts(
                        new ControlInput("", 0, ControlInput.Kind.NONE, msg.input().held()), msg.seated()))) {
                    return ActionResult.rejected(null, releaseEffects);
                }
                if (!msg.input().hasCommand()) {
                    return ActionResult.rejected(null, releaseEffects);
                }
                BlockControl physical = host.control(target.blockState(), msg.input().controlId());
                if (physical == null) {
                    return ActionResult.rejected(null, releaseEffects);
                }
                if (phase == ActionPhase.UPDATE) {
                    ActiveDrag drag = activeDrags.get(playerId);
                    if (!(physical instanceof BlockControl.Handle)
                            || drag == null
                            || !drag.matches(msg)
                            || !drag.controlId.equals(msg.input().controlId())
                            || drag.offhand != msg.offhand()
                            || !isDragValid(auth, drag, target, nowTick)) {
                        return ActionResult.rejected(null, releaseEffects);
                    }
                } else {
                    if (phase != ActionPhase.OPERATE && phase != ActionPhase.BEGIN) {
                        return ActionResult.rejected(null, releaseEffects);
                    }
                    if (phase == ActionPhase.BEGIN && !(physical instanceof BlockControl.Handle)) {
                        return ActionResult.rejected(null, releaseEffects);
                    }
                    if (!msg.seated() && !auth.interactionPermitted()) {
                        return ActionResult.rejected(null, releaseEffects);
                    }
                    if (phase == ActionPhase.BEGIN
                            && CabControlLayouts.normalizeInput(host, target.blockState(), currentState, msg.input()) == null) {
                        return ActionResult.rejected(null, releaseEffects);
                    }
                    activeDrags.remove(playerId);
                    if (phase == ActionPhase.BEGIN) {
                        activeDrags.put(playerId, new ActiveDrag(playerId, target, msg, nowTick));
                        if (capture && activeSessions.get(playerId) == captured) {
                            captured.lastInputTick = nowTick;
                        }
                        return ActionResult.acceptedNoChange(releaseEffects, !target.key().inCarriage());
                    }
                }
            }

            // 6. Server-side normalize strictly against authoritative server surfaceState (never client state).
            ControlInput normalized = CabControlLayouts.normalizeInput(
                    host, target.blockState(), currentState, msg.input());
            if (normalized == null) {
                return ActionResult.rejected(null, releaseEffects);
            }
            ActionResult result = executeNormalizedInput(
                    auth, target, msg.seated(), normalized, nowTick, releaseEffects);
            if (phase == ActionPhase.UPDATE) {
                ActiveDrag drag = activeDrags.get(playerId);
                if (drag != null && drag.matches(msg)) {
                    drag.lastInputTick = nowTick;
                }
            }
            if (capture && activeSessions.get(playerId) == captured) {
                captured.lastInputTick = nowTick;
            }
            return result;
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
                    || target == null || !isDrivingConsoleBlock(target.blockState())
                    || !auth.basicAuthorized()
                    || !auth.seatedOnTargetConsole()
                    || !auth.matchesSeatedTarget(target.key())
                    || (!target.key().inCarriage() && !auth.chunkLoaded())) {
                return ActionResult.rejected(null, List.of());
            }
            CabControlHost host = hostFor(target.kind());
            BlockStateData block = target.blockState();
            BlockControl control = host.control(block, controlId);
            if (control == null || !control.accepts(value)) {
                return ActionResult.rejected(null, List.of());
            }
            if (control instanceof BlockControl.Handle handle && !handle.validNotches().contains(value)) {
                return ActionResult.rejected(null, List.of());
            }
            if (target.derailed() && !host.operatesWhenDerailed(block, control.id())) {
                return ActionResult.rejected(null, List.of());
            }

            CabState before = peekState(target);
            CabState operated = CabDeskControls.operateControls(
                    host, block, control.id(), value, before, target.speedMps());
            if (operated == null) {
                return ActionResult.rejected(null, List.of());
            }

            ConsoleRecord rec = ensureRecord(target);
            boolean modeChanged = before.automatic() != operated.automatic()
                    || before.simple() != operated.simple();
            if (modeChanged) {
                operated = operated.withApproach(false);
                rec.keyboardMask = 0;
            }
            rec.state = operated;
            rec.inputSequence = ++inputSequenceCounter;

            Set<CabTrainControl.Demand> operatedDemands = CabDeskControls.operatedDemands(host, block, control.id());
            List<HandleStateMsg> broadcasts = new ArrayList<>();
            broadcasts.add(HandleStateMsg.fromCabState(
                    target.trainId(), target.key().targetId(), target.key().cell(), rec.state, rec.kind));
            if (target.key().inCarriage()) {
                synchronizeSiblingCabs(target.trainId(), rec, before, rec.state, operatedDemands, broadcasts);
            }

            ActiveSession session = activeSessions.get(auth.playerId());
            if (session != null && session.matchesTarget(target)) {
                session.lastInputTick = nowTick;
            }
            return new ActionResult(
                    true,
                    null,
                    null,
                    rec.state,
                    toConsoleCellData(rec.state, rec.pendingTimetableOpaque, rec.inputSequence),
                    broadcasts,
                    List.of(),
                    false,
                    !target.key().inCarriage());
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
            if (target == null || !isDrivingConsoleBlock(target.blockState())
                    || target.derailed()
                    || msg.inCarriage() != target.key().inCarriage()
                    || !msg.targetId().equals(target.key().targetId())
                    || !msg.cell().equals(target.key().cell())
                    || !auth.basicAuthorized()
                    || !auth.seatedOnTargetConsole()
                    || !auth.matchesSeatedTarget(target.key())
                    || !SimpleCabControls.validMask(msg.keyboardMask())
                    || (!target.key().inCarriage() && !auth.chunkLoaded())) {
                return ActionResult.rejected(null, List.of());
            }

            CabControlHost host = hostFor(target.kind());
            ConsoleRecord existing = findMatchingRecord(target);
            CabState before = existing != null ? existing.state : readInitialState(target);
            byte[] existingTimetable = existing != null
                    ? existing.pendingTimetableOpaque
                    : target.blockState().payloadAs(ConsoleCellData.class)
                            .map(ConsoleCellData::pendingTimetableOpaque)
                            .orElseGet(() -> new byte[0]);
            TextSpec[] notice = {null};
            boolean[] blocked = {false};

            CabState next = SimpleCabControls.applyBindings(
                    host, target.blockState(), before, msg.toggleSimple(), msg.keyboardMask(),
                    target.speedMps(), readiness -> {
                        blocked[0] = true;
                        notice[0] = CabModeNotifications.shuntingBlockedNotice(readiness);
                    });

            if (next == null) {
                HandleStateMsg authoritative = HandleStateMsg.fromCabState(
                        target.trainId(), target.key().targetId(), target.key().cell(), before, target.kind());
                return new ActionResult(
                        false,
                        null,
                        notice[0],
                        before,
                        toConsoleCellData(before, existingTimetable),
                        blocked[0] ? List.of(authoritative) : List.of(),
                        List.of(),
                        false,
                        !target.key().inCarriage());
            }

            ConsoleRecord rec = ensureRecord(target);
            boolean modeFlipped = before.simple() != next.simple();
            if (modeFlipped) {
                notice[0] = CabModeNotifications.modeChangeNotice(before.simple(), next.simple()).orElse(null);
            }
            int effectiveMask = modeFlipped
                    ? (msg.keyboardMask() & SimpleCabControls.APPROACH) : msg.keyboardMask();
            boolean changed = !before.equals(next) || effectiveMask != rec.keyboardMask;
            rec.state = next;
            rec.keyboardMask = effectiveMask;
            rec.lastKeyboardTick = nowTick;
            if (changed) {
                rec.inputSequence = ++inputSequenceCounter;
            }

            ActiveSession session = activeSessions.get(auth.playerId());
            if (session != null && session.matchesTarget(target)) {
                session.lastInputTick = nowTick;
            }

            List<HandleStateMsg> broadcasts = new ArrayList<>();
            broadcasts.add(HandleStateMsg.fromCabState(
                    target.trainId(), target.key().targetId(), target.key().cell(), next, rec.kind));
            if (target.key().inCarriage()) {
                synchronizeSiblingCabs(target.trainId(), rec, before, rec.state, Set.of(), broadcasts);
            }
            return new ActionResult(
                    true,
                    null,
                    notice[0],
                    next,
                    toConsoleCellData(next, rec.pendingTimetableOpaque, rec.inputSequence),
                    broadcasts,
                    List.of(),
                    false,
                    !target.key().inCarriage());
        }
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
            List<ActiveSession> sessionsSnapshot = new ArrayList<>(activeSessions.values());
            for (ActiveSession session : sessionsSnapshot) {
                if (activeSessions.get(session.playerId) != session) {
                    continue;
                }
                boolean timedOut = !CaptureSession.isWithinTimeout(nowTick, session.lastInputTick);
                ConsoleTarget liveTarget = null;
                boolean invalid = timedOut;
                if (validator != null) {
                    SessionTickCheck check = validator.apply(session.toView());
                    liveTarget = check == null ? null : check.liveTarget();
                    if (!invalid) {
                        if (check == null || !check.valid()) {
                            invalid = true;
                        } else {
                            invalid = !isCaptureValid(check.auth(), session, liveTarget, nowTick);
                        }
                    }
                }
                if (invalid) {
                    effects.add(releaseSessionInternal(session, liveTarget, false));
                }
            }

            // 2. Expire timed-out standalone handle drags (> 30 ticks) & release spring handles.
            List<ActiveDrag> dragsSnapshot = new ArrayList<>(activeDrags.values());
            for (ActiveDrag drag : dragsSnapshot) {
                if (activeDrags.get(drag.playerId) != drag) {
                    continue;
                }
                if (!CaptureSession.isWithinTimeout(nowTick, drag.lastInputTick)) {
                    activeDrags.remove(drag.playerId);
                    ReleaseEffect dragRelease = releaseDragSpringHandles(drag);
                    if (dragRelease != null) {
                        effects.add(dragRelease);
                    }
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
            List<ActiveDrag> remainingDrags = new ArrayList<>(activeDrags.values());
            activeDrags.clear();
            for (ActiveDrag drag : remainingDrags) {
                ReleaseEffect dragRelease = releaseDragSpringHandles(drag);
                if (dragRelease != null) {
                    effects.add(dragRelease);
                }
            }
            activeSessions.clear();
            activeDrags.clear();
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

    /** Seeds or refreshes a carriage desk's persisted {@link ConsoleCellData} if not yet tracked in memory. */
    public CabState seedCarriageDesk(ConsoleTarget target, ConsoleCellData savedOrNull) {
        Objects.requireNonNull(target, "target");
        if (!target.key().inCarriage()) {
            throw new IllegalArgumentException("Expected carriage console target");
        }
        synchronized (lock) {
            LinkedHashMap<ConsoleKey, ConsoleRecord> desks =
                    trainDesks.computeIfAbsent(target.trainId(), k -> new LinkedHashMap<>());
            ConsoleRecord existing = desks.get(target.key());
            ConsoleCellData effectiveData = savedOrNull != null
                    ? savedOrNull : target.blockState().payloadAs(ConsoleCellData.class).orElse(null);
            long savedSeq = effectiveData != null ? effectiveData.persistedInputSequence() : 0L;
            if (savedSeq > inputSequenceCounter) {
                inputSequenceCounter = savedSeq;
            }
            if (existing != null && existing.sameInstance(target.blockState().blockId(), target.targetInstanceToken())) {
                existing.refreshMetadata(target);
                if (existing.inputSequence == 0L && savedSeq > 0L) {
                    existing.inputSequence = savedSeq;
                }
                return existing.state;
            }
            CabState initial = fromConsoleCellData(effectiveData, target.kind());
            byte[] timetable = effectiveData == null ? new byte[0] : effectiveData.pendingTimetableOpaque();
            ConsoleRecord created = new ConsoleRecord(target, initial, timetable, savedSeq);
            desks.put(target.key(), created);
            return created.state;
        }
    }

    /** Seeds or refreshes a static bench console's persisted {@link ConsoleCellData} if not yet tracked in memory. */
    public CabState seedBenchState(ConsoleTarget target, ConsoleCellData savedOrNull) {
        Objects.requireNonNull(target, "target");
        if (target.key().inCarriage()) {
            throw new IllegalArgumentException("Expected static bench console target");
        }
        synchronized (lock) {
            ConsoleRecord existing = benchRecords.get(target.key());
            if (existing != null && existing.sameInstance(target.blockState().blockId(), target.targetInstanceToken())) {
                existing.refreshMetadata(target);
                return existing.state;
            }
            ConsoleCellData effectiveData = savedOrNull != null
                    ? savedOrNull : target.blockState().payloadAs(ConsoleCellData.class).orElse(null);
            CabState initial = fromConsoleCellData(effectiveData, target.kind());
            byte[] timetable = effectiveData == null ? new byte[0] : effectiveData.pendingTimetableOpaque();
            ConsoleRecord created = new ConsoleRecord(target, initial, timetable, 0L);
            benchRecords.put(target.key(), created);
            return created.state;
        }
    }

    /**
     * Verbatim {@code H:\hexie} {@code AssembledVehicleCoupling.applyCouplingControlResets}:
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
                CabState prev = rec.state;
                CabState resetSource = prev.withDemands(new CabState.Input(0.0, brake, 0), brakes).withApproach(false);
                CabState synced = CabDeskControls.synchronize(
                        hostFor(rec.kind), rec.blockState, prev, resetSource, 1).withApproach(false);
                rec.state = synced;
                rec.keyboardMask = 0;
                broadcasts.add(HandleStateMsg.fromCabState(
                        trainId, rec.key.targetId(), rec.key.cell(), synced, rec.kind));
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
            List<ReleaseEffect> effects = new ArrayList<>();
            List<ActiveSession> toRelease = activeSessions.values().stream()
                    .filter(s -> trainId.equals(s.trainId))
                    .toList();
            for (ActiveSession s : toRelease) {
                activeSessions.remove(s.playerId);
                CaptureResultMsg rev = CaptureSession.shouldSendReleaseRejection(s.requestId)
                        ? new CaptureResultMsg(s.key.targetId(), s.key.cell(), s.seated, s.requestId, false, false)
                        : null;
                effects.add(new ReleaseEffect(s.playerId, s.key, s.trainId, s.kind, rev, null, null, null, false));
            }
            activeDrags.values().removeIf(d -> trainId.equals(d.trainId));
            trainDesks.remove(trainId);
            stopStates.remove(trainId);
            return List.copyOf(effects);
        }
    }

    /** Removes a broken/unloaded static bench console and revokes any session targeting it. */
    public List<ReleaseEffect> onBenchRemoved(ConsoleKey benchKey) {
        if (benchKey == null || benchKey.inCarriage()) {
            return List.of();
        }
        synchronized (lock) {
            List<ReleaseEffect> effects = new ArrayList<>();
            List<ActiveSession> toRelease = activeSessions.values().stream()
                    .filter(s -> benchKey.equals(s.key))
                    .toList();
            for (ActiveSession s : toRelease) {
                activeSessions.remove(s.playerId);
                CaptureResultMsg rev = CaptureSession.shouldSendReleaseRejection(s.requestId)
                        ? new CaptureResultMsg(s.key.targetId(), s.key.cell(), s.seated, s.requestId, false, false)
                        : null;
                effects.add(new ReleaseEffect(s.playerId, s.key, s.trainId, s.kind, rev, null, null, null, false));
            }
            activeDrags.values().removeIf(d -> benchKey.equals(d.key));
            benchRecords.remove(benchKey);
            return List.copyOf(effects);
        }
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
                    .sorted(CAB_ORDER)
                    .map(r -> {
                        boolean approach = r.state.approachHeld()
                                || (r.keyboardMask & SimpleCabControls.APPROACH) != 0;
                        return new TrainControlInput.DeskInput(
                                r.state,
                                CabControlLayouts.trainControlFor(r.kind),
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

    private static ConsoleRecord activeDesk(Map<ConsoleKey, ConsoleRecord> desks) {
        ConsoleRecord selected = null;
        for (var desk : desks.values()) {
            if (desk.state.enabled() && (selected == null || CAB_ORDER.compare(desk, selected) > 0))
                selected = desk;
        }
        return selected;
    }

    /** Returns the travel direction ({@code +1} or {@code -1}) of the most recently operated enabled desk on {@code trainId}. */
    public int activeDeskDirectionForTrain(UUID trainId) {
        if (trainId == null) {
            return 1;
        }
        synchronized (lock) {
            LinkedHashMap<ConsoleKey, ConsoleRecord> desks = trainDesks.get(trainId);
            if (desks == null || desks.isEmpty()) {
                return 1;
            }
            ConsoleRecord selected = activeDesk(desks);
            return selected == null ? 1 : selected.directionRelativeToTrain;
        }
    }

    /**
     * Returns the cab's effective forward direction in the route coordinate frame when stationary,
     * matching {@code H:\hexie}'s {@code AssembledVehicleCabControl.cabDirection}
     * ({@code (reverser == 0 ? 1 : reverser) * directionRelativeToTrain}).
     */
    public int activeTravelDirectionForTrain(UUID trainId) {
        if (trainId == null) {
            return 1;
        }
        synchronized (lock) {
            LinkedHashMap<ConsoleKey, ConsoleRecord> desks = trainDesks.get(trainId);
            if (desks == null || desks.isEmpty()) {
                return 1;
            }
            ConsoleRecord selected = activeDesk(desks);
            if (selected == null) {
                return 1;
            }
            int reverser = SimpleCabControls.effectiveInput(selected.state, selected.keyboardMask, 0.0).reverser();
            return (reverser == 0 ? 1 : reverser) * selected.directionRelativeToTrain;
        }
    }

    /**
     * Returns the manual turnout steering input ({@code -1} = left, {@code 0} = straight, {@code +1} = right)
     * expressed in the train's positive route direction from the most recently operated enabled desk.
     * Returns {@code 0} when in automatic mode or when no manual steer key ({@code A}/{@code D}) is held.
     */
    public int activeManualSteerForTrain(UUID trainId) {
        if (trainId == null) {
            return 0;
        }
        synchronized (lock) {
            LinkedHashMap<ConsoleKey, ConsoleRecord> desks = trainDesks.get(trainId);
            if (desks == null || desks.isEmpty()) {
                return 0;
            }
            ConsoleRecord selected = activeDesk(desks);
            if (selected == null || selected.state.drivingMode() == CabState.Mode.AUTOMATIC) {
                return 0;
            }
            int rawSteer = SimpleCabControls.steering(selected.keyboardMask);
            if (rawSteer == 0) {
                return 0;
            }
            return rawSteer * selected.directionRelativeToTrain;
        }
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
                out.add(HandleStateMsg.fromCabState(trainId, r.key.targetId(), r.key.cell(), r.state, r.kind));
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
            return rec == null ? Optional.empty() : Optional.of(toConsoleCellData(rec.state, rec.pendingTimetableOpaque, rec.inputSequence));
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
            List<CabState> states = ordered.stream().map(r -> r.state).toList();
            CabControlArbitration.Selection selection = CabControlArbitration.select(states);
            ConsoleKey selectedKey = null;
            if (selection.hasEnabledCab() && !selection.conflicting()) {
                for (int i = ordered.size() - 1; i >= 0; i--) {
                    if (ordered.get(i).state.enabled()) {
                        selectedKey = ordered.get(i).key;
                        break;
                    }
                }
            }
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
        if (trainId == null) return false;
        synchronized (lock) {
            LinkedHashMap<ConsoleKey, ConsoleRecord> desks = trainDesks.get(trainId);
            if (desks == null || desks.isEmpty()) return false;
            List<CabState> states = desks.values().stream()
                    .sorted(CAB_ORDER)
                    .map(r -> r.state)
                    .toList();
            return CabControlArbitration.select(states).conflicting();
        }
    }

    /** Updates the opaque pending timetable payload stored on {@code key} and returns the updated cell data. */
    public Optional<ConsoleCellData> updatePendingTimetable(ConsoleKey key, byte[] nextOpaque) {
        if (key == null) return Optional.empty();
        synchronized (lock) {
            ConsoleRecord rec = findRecord(key);
            if (rec == null) return Optional.empty();
            rec.pendingTimetableOpaque = nextOpaque == null ? new byte[0] : nextOpaque.clone();
            return Optional.of(toConsoleCellData(rec.state, rec.pendingTimetableOpaque, rec.inputSequence));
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

    private ActionResult executeNormalizedInput(
            PlayerAuthContext auth,
            ConsoleTarget target,
            boolean seated,
            ControlInput normalized,
            long nowTick,
            List<ReleaseEffect> releaseEffects) {
        CabControlHost host = hostFor(target.kind());
        BlockStateData block = target.blockState();
        ConsoleRecord existing = findMatchingRecord(target);
        CabState before = existing != null ? existing.state : readInitialState(target);
        int beforeMask = existing != null ? existing.keyboardMask : 0;
        byte[] existingTimetable = existing != null
                ? existing.pendingTimetableOpaque
                : target.blockState().payloadAs(ConsoleCellData.class)
                        .map(ConsoleCellData::pendingTimetableOpaque)
                        .orElseGet(() -> new byte[0]);
        boolean occupied = seated && auth.seatedOnTargetConsole() && auth.matchesSeatedTarget(target.key());

        CabState[] working = {before};
        @SuppressWarnings("unchecked")
        Set<CabTrainControl.Demand>[] operatedDemands = new Set[]{Set.of()};
        TextSpec[] notice = {null};
        boolean[] shuntingBlocked = {false};
        boolean[] physicalOperated = {false};
        int[] nextMask = {beforeMask};
        boolean[] keyboardUpdated = {false};

        CabControlLayouts.InputSink sink = new CabControlLayouts.InputSink() {
            @Override
            public CabState operateControl(BlockControl control, int value) {
                if (target.derailed() && !host.operatesWhenDerailed(block, control.id())) {
                    return null;
                }
                // Verbatim CabDeskControls.operateControls: resolves surface.owner(cid) so mounted
                // Ctcs2Panel.Button.DISPLAY_SWITCH dispatches directly to Ctcs2Panel.INSTANCE!
                CabState operated = CabDeskControls.operateControls(
                        host, block, control.id(), value, working[0], target.speedMps());
                if (operated == null) {
                    return null;
                }
                if (!occupied) {
                    operated = operated.withApproach(false);
                }
                operatedDemands[0] = CabDeskControls.operatedDemands(host, block, control.id());
                working[0] = operated;
                physicalOperated[0] = true;
                return operated;
            }

            @Override
            public void updateKeyboard(boolean toggleSimple, int keyboardMask) {
                if (target.derailed()) {
                    return;
                }
                if (occupied) {
                    CabState applied = SimpleCabControls.applyBindings(
                            host, block, working[0], toggleSimple, keyboardMask, target.speedMps(),
                            readiness -> {
                                shuntingBlocked[0] = true;
                                notice[0] = CabModeNotifications.shuntingBlockedNotice(readiness);
                            });
                    if (applied != null) {
                        boolean wasSimple = working[0].simple();
                        working[0] = applied;
                        if (wasSimple != applied.simple()) {
                            notice[0] = CabModeNotifications.modeChangeNotice(wasSimple, applied.simple()).orElse(null);
                        }
                        nextMask[0] = (wasSimple != applied.simple())
                                ? (keyboardMask & SimpleCabControls.APPROACH) : keyboardMask;
                        keyboardUpdated[0] = true;
                    }
                } else if (!target.key().inCarriage()) {
                    CabState applied = SimpleCabControls.applyBindings(host, block, working[0], false, 0, 0.0);
                    if (applied != null) {
                        working[0] = applied;
                    }
                    nextMask[0] = 0;
                    keyboardUpdated[0] = true;
                } else {
                    working[0] = working[0].withApproach(false);
                    nextMask[0] = 0;
                    keyboardUpdated[0] = true;
                }
            }
        };

        boolean ok = CabControlLayouts.operateInput(host, block, before, occupied, normalized, sink);
        if (!ok || (target.derailed() && !physicalOperated[0])) {
            return ActionResult.rejected(null, releaseEffects);
        }

        boolean automaticFlipped = before.automatic() != working[0].automatic();
        boolean simpleFlipped = before.simple() != working[0].simple();
        if (!occupied || automaticFlipped) {
            nextMask[0] = 0;
            if (automaticFlipped) {
                working[0] = working[0].withApproach(false);
                if (working[0].automatic() && working[0].simple()) {
                    working[0] = working[0].withSimple(false);
                }
            }
            keyboardUpdated[0] = true;
        } else if (simpleFlipped) {
            nextMask[0] &= SimpleCabControls.APPROACH;
        }

        if (shuntingBlocked[0] && !physicalOperated[0]) {
            HandleStateMsg authoritative = HandleStateMsg.fromCabState(
                    target.trainId(), target.key().targetId(), target.key().cell(), before, target.kind());
            return new ActionResult(
                    false,
                    null,
                    notice[0],
                    before,
                    toConsoleCellData(before, existingTimetable),
                    List.of(authoritative),
                    releaseEffects,
                    false,
                    !target.key().inCarriage());
        }

        ConsoleRecord rec = ensureRecord(target);
        boolean changed = !before.equals(working[0]) || (keyboardUpdated[0] && nextMask[0] != beforeMask);
        rec.state = working[0];
        if (keyboardUpdated[0]) {
            rec.keyboardMask = nextMask[0];
            rec.lastKeyboardTick = nowTick;
        }
        if (changed || physicalOperated[0]) {
            rec.inputSequence = ++inputSequenceCounter;
        }

        List<HandleStateMsg> broadcasts = new ArrayList<>();
        broadcasts.add(HandleStateMsg.fromCabState(
                target.trainId(), target.key().targetId(), target.key().cell(), rec.state, rec.kind));
        if (target.key().inCarriage() && (physicalOperated[0] || keyboardUpdated[0])) {
            synchronizeSiblingCabs(target.trainId(), rec, before, rec.state, operatedDemands[0], broadcasts);
        }

        return new ActionResult(
                !shuntingBlocked[0],
                null,
                notice[0],
                rec.state,
                toConsoleCellData(rec.state, rec.pendingTimetableOpaque, rec.inputSequence),
                broadcasts,
                releaseEffects,
                false,
                !target.key().inCarriage());
    }

    /** Verbatim {@code AssembledVehicleCabControl.synchronizeCabDemands}: propagate changed demands to sibling desks. */
    private void synchronizeSiblingCabs(UUID trainId, ConsoleRecord source, CabState before, CabState after,
                                        Set<CabTrainControl.Demand> operated, List<HandleStateMsg> broadcasts) {
        boolean powerChanged = operated.contains(CabTrainControl.Demand.POWER)
                || before.input().power() != after.input().power();
        boolean brakeChanged = operated.contains(CabTrainControl.Demand.BRAKE)
                || before.input().brake() != after.input().brake()
                || !before.brakes().equals(after.brakes());
        boolean directionChanged = operated.contains(CabTrainControl.Demand.REVERSER)
                || before.input().reverser() != after.input().reverser();
        if (!powerChanged && !brakeChanged && !directionChanged) {
            return;
        }
        LinkedHashMap<ConsoleKey, ConsoleRecord> desks = trainDesks.get(trainId);
        if (desks == null || desks.size() <= 1) {
            return;
        }
        int sourceDir = source.directionRelativeToTrain;
        for (ConsoleRecord other : desks.values()) {
            if (other.key.equals(source.key)) {
                continue;
            }
            CabState prev = other.state;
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
            broadcasts.add(HandleStateMsg.fromCabState(
                    trainId, other.key.targetId(), other.key.cell(), synced, other.kind));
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
            CaptureResultMsg rev = CaptureSession.shouldSendReleaseRejection(session.requestId)
                    ? new CaptureResultMsg(session.key.targetId(), session.key.cell(), session.seated,
                            session.requestId, false, false)
                    : null;
            return new ReleaseEffect(session.playerId, session.key, session.trainId, session.kind,
                    rev, null, null, null, false);
        }

        ConsoleRecord rec = findRecord(session.key);
        if (rec == null || !rec.sameInstance(session.blockId, session.targetInstanceToken)) {
            boolean replaced = rec != null;
            CaptureResultMsg rev = CaptureSession.shouldSendReleaseRejection(session.requestId)
                    ? new CaptureResultMsg(session.key.targetId(), session.key.cell(), session.seated,
                            session.requestId, false, false)
                    : null;
            return new ReleaseEffect(session.playerId, session.key, session.trainId, session.kind,
                    rev, null, null, null, !replaced && session.seated && explicit);
        }

        CabControlHost host = hostFor(rec.kind);
        BlockStateData block = liveTarget != null ? liveTarget.blockState() : rec.blockState;
        double speed = !rec.key.inCarriage() ? 0.0
                : (liveTarget != null ? liveTarget.speedMps() : rec.lastKnownSpeedMps);
        CabState before = rec.state;
        int beforeMask = rec.keyboardMask;
        CabState released = CabDeskControls.releaseSpringHandles(host, block, before, speed)
                .withApproach(false);
        rec.state = released;
        rec.keyboardMask = 0;
        if (!before.equals(released) || beforeMask != 0) {
            rec.inputSequence = ++inputSequenceCounter;
        }

        ConsoleCellData updatedCell = toConsoleCellData(released, rec.pendingTimetableOpaque, rec.inputSequence);
        HandleStateMsg hsMsg = HandleStateMsg.fromCabState(
                rec.trainId, rec.key.targetId(), rec.key.cell(), released, rec.kind);
        List<HandleStateMsg> siblingBroadcasts = new ArrayList<>();
        if (rec.key.inCarriage() && !before.equals(released)) {
            synchronizeSiblingCabs(rec.trainId, rec, before, released, Set.of(), siblingBroadcasts);
        }
        CaptureResultMsg rev = CaptureSession.shouldSendReleaseRejection(session.requestId)
                ? new CaptureResultMsg(session.key.targetId(), session.key.cell(), session.seated,
                        session.requestId, false, released.simple())
                : null;
        return new ReleaseEffect(
                session.playerId, session.key, rec.trainId, rec.kind,
                rev, released, updatedCell, hsMsg, session.seated && explicit, siblingBroadcasts);
    }

    private ReleaseEffect releaseDragSpringHandles(ActiveDrag drag) {
        ConsoleRecord rec = findRecord(drag.key);
        if (rec == null || !rec.sameInstance(drag.blockId, drag.targetInstanceToken)) {
            return null;
        }
        CabControlHost host = hostFor(rec.kind);
        double speed = rec.key.inCarriage() ? rec.lastKnownSpeedMps : 0.0;
        CabState before = rec.state;
        CabState released = CabDeskControls.releaseSpringHandles(host, rec.blockState, before, speed);
        if (released == null || released.equals(before)) {
            return null;
        }
        rec.state = released;
        rec.inputSequence = ++inputSequenceCounter;
        List<HandleStateMsg> siblingBroadcasts = new ArrayList<>();
        if (rec.key.inCarriage()) {
            synchronizeSiblingCabs(rec.trainId, rec, before, released, Set.of(), siblingBroadcasts);
        }
        return new ReleaseEffect(
                drag.playerId, drag.key, rec.trainId, rec.kind,
                null,
                released,
                toConsoleCellData(released, rec.pendingTimetableOpaque, rec.inputSequence),
                HandleStateMsg.fromCabState(rec.trainId, rec.key.targetId(), rec.key.cell(), released, rec.kind),
                false,
                siblingBroadcasts);
    }

    private void clearPlayerInternal(UUID playerId, ConsoleTarget liveTarget, List<ReleaseEffect> effects) {
        ActiveSession session = activeSessions.get(playerId);
        if (session != null) {
            ConsoleTarget sessionTarget = liveTarget != null && session.key.equals(liveTarget.key()) ? liveTarget : null;
            effects.add(releaseSessionInternal(session, sessionTarget, false));
        }
        ActiveDrag drag = activeDrags.remove(playerId);
        if (drag != null) {
            boolean replaced = liveTarget != null && drag.key.equals(liveTarget.key()) && !drag.matchesTarget(liveTarget);
            if (!replaced) {
                ReleaseEffect dragEffect = releaseDragSpringHandles(drag);
                if (dragEffect != null) {
                    effects.add(dragEffect);
                }
            }
        }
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

    private boolean isCaptureValid(PlayerAuthContext auth, ActiveSession session,
                                   ConsoleTarget target, long nowTick) {
        if (auth == null || session == null || !session.matchesTarget(target)
                || !auth.basicAuthorized()
                || !CaptureSession.isWithinTimeout(nowTick, session.lastInputTick)
                || (!target.key().inCarriage() && !auth.chunkLoaded())) {
            return false;
        }
        ConsoleRecord rec = findMatchingRecord(target);
        boolean simple = rec != null ? rec.state.simple() : readInitialState(target).simple();
        ControlInputLayout layout = CabControlLayouts.forConsole(target.kind(), target.facing(), simple);
        CabControlHost host = hostFor(target.kind());
        if (session.seated) {
            return auth.seatedOnTargetConsole()
                    && auth.matchesSeatedTarget(target.key())
                    && layout.seatedCapture();
        }
        return CaptureSession.allowsCapture(layout, false, auth.mayBuild(),
                host.allowsWorldControl(), session.entryKey)
                && auth.interactionPermitted()
                && !isOccupiedSeatedByOtherPlayer(target.key(), session.playerId, nowTick);
    }

    private boolean isDragValid(PlayerAuthContext auth, ActiveDrag drag, ConsoleTarget target, long nowTick) {
        if (auth == null || drag == null || !drag.matchesTarget(target)
                || !auth.basicAuthorized()
                || !CaptureSession.isWithinTimeout(nowTick, drag.lastInputTick)
                || (!target.key().inCarriage() && !auth.chunkLoaded())) {
            return false;
        }
        if (drag.seated) {
            return auth.seatedOnTargetConsole() && auth.matchesSeatedTarget(target.key());
        }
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
        ConsoleRecord existing = findMatchingRecord(target);
        return existing != null ? existing.state : readInitialState(target);
    }

    private static CabState readInitialState(ConsoleTarget target) {
        ConsoleCellData saved = target.blockState().payloadAs(ConsoleCellData.class).orElse(null);
        return fromConsoleCellData(saved, target.kind());
    }

    private ConsoleRecord findMatchingRecord(ConsoleTarget target) {
        if (target == null) {
            return null;
        }
        ConsoleRecord existing = findRecord(target.key());
        return existing != null && existing.sameInstance(target.blockState().blockId(), target.targetInstanceToken())
                ? existing : null;
    }

    private ConsoleRecord ensureRecord(ConsoleTarget target) {
        if (target.key().inCarriage()) {
            LinkedHashMap<ConsoleKey, ConsoleRecord> desks =
                    trainDesks.computeIfAbsent(target.trainId(), k -> new LinkedHashMap<>());
            ConsoleRecord existing = desks.get(target.key());
            if (existing != null && existing.sameInstance(target.blockState().blockId(), target.targetInstanceToken())) {
                existing.refreshMetadata(target);
                return existing;
            }
            ConsoleCellData saved = target.blockState().payloadAs(ConsoleCellData.class).orElse(null);
            CabState initial = fromConsoleCellData(saved, target.kind());
            byte[] timetable = saved == null ? new byte[0] : saved.pendingTimetableOpaque();
            ConsoleRecord created = new ConsoleRecord(target, initial, timetable, 0L);
            desks.put(target.key(), created);
            return created;
        }
        ConsoleRecord existing = benchRecords.get(target.key());
        if (existing != null && existing.sameInstance(target.blockState().blockId(), target.targetInstanceToken())) {
            existing.refreshMetadata(target);
            return existing;
        }
        ConsoleCellData saved = target.blockState().payloadAs(ConsoleCellData.class).orElse(null);
        CabState initial = fromConsoleCellData(saved, target.kind());
        byte[] timetable = saved == null ? new byte[0] : saved.pendingTimetableOpaque();
        ConsoleRecord created = new ConsoleRecord(target, initial, timetable, 0L);
        benchRecords.put(target.key(), created);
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
            map.put(kind, CabControlLayouts.hostFor(kind, () -> CabConsoleGeometry.surface(kind)));
        }
        return Map.copyOf(map);
    }
}
