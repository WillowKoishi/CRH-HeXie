package willow.train.hexie.traincontrol.cab;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.picking.CaptureSession;
import willow.train.hexie.base.picking.ControlInput;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2Panel;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java API-1 network protocol bridging client {@link CaptureSession} input,
 * server cab control arbitration ({@link CabServerSessionManager}), and live CTCS2-200H
 * DMI display synchronization.
 *
 * <p>Auto/Manual switching flows strictly through the 3D {@code Ctcs2Panel.Button.DISPLAY_SWITCH}
 * ({@code "ctcs2_display_switch"}) control via {@link #CAPTURE_ACTION_C2S}; there is no standalone
 * popup toggle-mode or planning-range toggle packet.
 */
public final class CabInteractionProtocol {
    public static final PacketId CAPTURE_ACTION_C2S = PacketId.hexie("cab_capture_action");
    public static final PacketId CAPTURE_RESULT_S2C = PacketId.hexie("cab_capture_result");
    public static final PacketId DMI_STATE_S2C = PacketId.hexie("cab_dmi_state");
    public static final PacketId HANDLE_STATE_S2C = PacketId.hexie("cab_handle_state");
    public static final PacketId KEYBOARD_STATE_C2S = PacketId.hexie("cab_keyboard_state");

    /** Verbatim {@code CabControlPacket.MAX_ID_LENGTH} and {@code ControlInputPacket} UTF limit. */
    public static final int MAX_ID_LENGTH = 256;
    /** Verbatim {@code ControlInputPacket} held-control cap ({@code 0..64}). */
    public static final int MAX_HELD_CONTROLS = 64;
    /** Maximum speed targets accepted in one {@link DmiSnapshotMsg}. */
    public static final int MAX_SPEED_TARGETS = 1024;
    /** Maximum character length for individual text fields in {@link DmiSnapshotMsg}. */
    public static final int MAX_DMI_STRING_LENGTH = 1024;

    private CabInteractionProtocol() {}

    /**
     * Complete C2S phase set matching original {@code ControlInputPacketPhase} 1:1:
     * capture lifecycle ({@link #OPEN}, {@link #OPERATE}, {@link #CLOSE}, {@link #EXIT})
     * and direct handle drag lifecycle ({@link #BEGIN}, {@link #UPDATE}, {@link #END}).
     */
    public enum ActionPhase {
        OPEN,
        OPERATE,
        CLOSE,
        EXIT,
        BEGIN,
        UPDATE,
        END;

        public static ActionPhase fromCapturePhase(CaptureSession.Phase phase) {
            Objects.requireNonNull(phase, "phase");
            return switch (phase) {
                case OPEN -> OPEN;
                case OPERATE -> OPERATE;
                case CLOSE -> CLOSE;
                case EXIT -> EXIT;
            };
        }

        public CaptureSession.Phase toCapturePhaseOrNull() {
            return switch (this) {
                case OPEN -> CaptureSession.Phase.OPEN;
                case OPERATE -> CaptureSession.Phase.OPERATE;
                case CLOSE -> CaptureSession.Phase.CLOSE;
                case EXIT -> CaptureSession.Phase.EXIT;
                case BEGIN, UPDATE, END -> null;
            };
        }
    }

    /**
     * C2S live simple-mode directional/steering/approach held-key bitmask &amp; optional simple-mode toggle
     * (matches original {@code CabKeyboardPacket} for both moving carriages and static bench consoles).
     */
    public record KeyboardStateMsg(
            boolean inCarriage,
            UUID targetId,
            Cell cell,
            boolean toggleSimple,
            int keyboardMask
    ) {
        public KeyboardStateMsg {
            Objects.requireNonNull(targetId, "targetId");
            Objects.requireNonNull(cell, "cell");
            if (!SimpleCabControls.validMask(keyboardMask)) {
                throw new IllegalArgumentException("Invalid cab keyboard mask: " + keyboardMask);
            }
        }

        public KeyboardStateMsg(UUID targetId, Cell cell, int keyboardMask) {
            this(true, targetId, cell, false, keyboardMask & SimpleCabControls.ALL);
        }

        public KeyboardStateMsg(boolean inCarriage, UUID targetId, Cell cell, int keyboardMask) {
            this(inCarriage, targetId, cell, false, keyboardMask & SimpleCabControls.ALL);
        }
    }

    /**
     * S2C per-cab live 3D console handle snapshot with exact discrete notches and authoritative
     * {@code simple} driving/shunting mode state.
     */
    public record HandleStateMsg(
            UUID trainId,
            UUID carriageId,
            Cell cell,
            double power,
            double brake,
            int reverser,
            boolean emergency,
            double crh1Notch,
            double crh2PowerNotch,
            double crh2BrakeNotch,
            double crh2ReverserNotch,
            boolean simple,
            boolean automatic,
            Map<String, Integer> controlValues
    ) {
        public static final UUID NO_CARRIAGE = new UUID(0L, 0L);

        public HandleStateMsg {
            Objects.requireNonNull(trainId, "trainId");
            carriageId = carriageId == null ? NO_CARRIAGE : carriageId;
            cell = cell == null ? new Cell(0, 0, 0) : cell;
            requireFinite(power, "power");
            requireFinite(brake, "brake");
            requireFinite(crh1Notch, "crh1Notch");
            requireFinite(crh2PowerNotch, "crh2PowerNotch");
            requireFinite(crh2BrakeNotch, "crh2BrakeNotch");
            requireFinite(crh2ReverserNotch, "crh2ReverserNotch");
            if (controlValues == null || controlValues.isEmpty()) {
                controlValues = Map.of();
            } else {
                Map<String, Integer> copy = new LinkedHashMap<>();
                for (Map.Entry<String, Integer> e : controlValues.entrySet()) {
                    String k = e.getKey();
                    Integer v = e.getValue();
                    if (k != null && !k.isEmpty() && v != null
                            && !ConsoleCellData.INPUT_SEQUENCE_KEY.equals(k)
                            && !ConsoleCellData.INPUT_SEQUENCE_HIGH_KEY.equals(k)
                            && copy.size() < ConsoleCellData.MAX_CONTROL_ENTRIES) {
                        copy.put(k, v);
                    }
                }
                if (!copy.isEmpty() && (copy.containsKey(Ctcs2Panel.AUTOMATIC_KEY)
                        || copy.size() < ConsoleCellData.MAX_CONTROL_ENTRIES)) {
                    copy.put(Ctcs2Panel.AUTOMATIC_KEY, automatic && !simple ? 1 : 0);
                }
                controlValues = copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
            }
        }

        public HandleStateMsg(UUID trainId, UUID carriageId, Cell cell,
                              double power, double brake, int reverser, boolean emergency,
                              double crh1Notch, double crh2PowerNotch,
                              double crh2BrakeNotch, double crh2ReverserNotch,
                              boolean simple, boolean automatic) {
            this(trainId, carriageId, cell, power, brake, reverser, emergency,
                    crh1Notch, crh2PowerNotch, crh2BrakeNotch, crh2ReverserNotch,
                    simple, automatic, Map.of());
        }

        public HandleStateMsg(UUID trainId, double power, double brake, int reverser, boolean emergency) {
            this(trainId, NO_CARRIAGE, new Cell(0, 0, 0), power, brake, reverser, emergency, false);
        }

        public HandleStateMsg(UUID trainId, UUID carriageId, Cell cell,
                              double power, double brake, int reverser, boolean emergency,
                              double crh1Notch, double crh2PowerNotch,
                              double crh2BrakeNotch, double crh2ReverserNotch,
                              boolean simple) {
            this(trainId, carriageId, cell, power, brake, reverser, emergency,
                    crh1Notch, crh2PowerNotch, crh2BrakeNotch, crh2ReverserNotch, simple, false, Map.of());
        }

        public HandleStateMsg(UUID trainId, UUID carriageId, Cell cell,
                              double power, double brake, int reverser, boolean emergency,
                              boolean simple) {
            this(trainId, carriageId, cell, power, brake, reverser, emergency,
                    new DrivingConsoleVisualEmitter.HandleState(power, brake, reverser, emergency).crh1Notch(),
                    new DrivingConsoleVisualEmitter.HandleState(power, brake, reverser, emergency).crh2PowerNotch(),
                    new DrivingConsoleVisualEmitter.HandleState(power, brake, reverser, emergency).crh2BrakeNotch(),
                    new DrivingConsoleVisualEmitter.HandleState(power, brake, reverser, emergency).crh2ReverserNotch(),
                    simple, false, Map.of());
        }

        public HandleStateMsg(UUID trainId, UUID carriageId, Cell cell,
                              double power, double brake, int reverser, boolean emergency,
                              double crh1Notch, double crh2PowerNotch,
                              double crh2BrakeNotch, double crh2ReverserNotch) {
            this(trainId, carriageId, cell, power, brake, reverser, emergency,
                    crh1Notch, crh2PowerNotch, crh2BrakeNotch, crh2ReverserNotch, false, false, Map.of());
        }

        public HandleStateMsg(UUID trainId, UUID carriageId, Cell cell,
                              DrivingConsoleVisualEmitter.HandleState hs) {
            this(trainId, carriageId, cell, hs, false);
        }

        public HandleStateMsg(UUID trainId, UUID carriageId, Cell cell,
                              DrivingConsoleVisualEmitter.HandleState hs, boolean simple) {
            this(trainId, carriageId, cell, hs.power(), hs.brake(), hs.reverser(), hs.emergency(),
                    hs.crh1Notch(), hs.crh2PowerNotch(), hs.crh2BrakeNotch(), hs.crh2ReverserNotch(),
                    simple, hs.automatic(), Map.of());
        }

        public HandleStateMsg(UUID trainId, UUID carriageId, Cell cell,
                              DrivingConsoleVisualEmitter.HandleState hs, boolean simple,
                              Map<String, Integer> controlValues) {
            this(trainId, carriageId, cell, hs.power(), hs.brake(), hs.reverser(), hs.emergency(),
                    hs.crh1Notch(), hs.crh2PowerNotch(), hs.crh2BrakeNotch(), hs.crh2ReverserNotch(),
                    simple, hs.automatic(), controlValues);
        }

        public static HandleStateMsg fromCabState(UUID trainId, UUID carriageId, Cell cell,
                                                  CabState cabState,
                                                  DrivingConsoleVisualEmitter.ConsoleKind kind) {
            Objects.requireNonNull(cabState, "cabState");
            DrivingConsoleVisualEmitter.HandleState hs =
                    DrivingConsoleVisualEmitter.HandleState.fromCabState(cabState, kind);
            return new HandleStateMsg(trainId, carriageId, cell, hs, cabState.simple(), cabState.handlePositions());
        }

        public boolean hasCabKey() {
            return !NO_CARRIAGE.equals(carriageId);
        }

        public DrivingConsoleVisualEmitter.HandleState toHandleState() {
            return new DrivingConsoleVisualEmitter.HandleState(
                    power, brake, reverser, emergency,
                    crh1Notch, crh2PowerNotch, crh2BrakeNotch, crh2ReverserNotch, automatic);
        }

        public ControlState toControlState(DrivingConsoleVisualEmitter.ConsoleKind kind) {
            if (!controlValues.isEmpty()) {
                return new ControlState(controlValues);
            }
            return toHandleState().toControlState(kind);
        }
    }

    /**
     * C2S message emitted by {@link CaptureSession.Target#send} and direct 3D handle drags for static
     * bench consoles or carriage-mounted cabs (matches original {@code ControlInputPacket} 1:1).
     *
     * <p>{@code hitPoint} is expressed in the console's host space coordinates (world coordinates for a
     * static bench console; carriage-local coordinates for a moving carriage console).
     */
    public record CaptureActionMsg(
            boolean inCarriage,
            UUID targetId,
            Cell cell,
            boolean seated,
            ActionPhase actionPhase,
            int entryKey,
            long requestId,
            ControlInput input,
            Vec hitPoint,
            boolean offhand
    ) {
        public static final Vec DEFAULT_HIT_POINT = new Vec(0.5, 0.5, 0.5);

        public CaptureActionMsg {
            Objects.requireNonNull(targetId, "targetId");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(actionPhase, "actionPhase");
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(hitPoint, "hitPoint");
            requireFiniteVec(hitPoint, "hitPoint");
        }

        /** Compatibility constructor accepting {@link CaptureSession.Phase} with default finite hit point and main hand. */
        public CaptureActionMsg(
                boolean inCarriage,
                UUID targetId,
                Cell cell,
                boolean seated,
                CaptureSession.Phase phase,
                int entryKey,
                long requestId,
                ControlInput input) {
            this(inCarriage, targetId, cell, seated, ActionPhase.fromCapturePhase(phase),
                    entryKey, requestId, input, DEFAULT_HIT_POINT, false);
        }

        /** Full constructor accepting {@link CaptureSession.Phase} plus explicit host-space hit point and hand. */
        public CaptureActionMsg(
                boolean inCarriage,
                UUID targetId,
                Cell cell,
                boolean seated,
                CaptureSession.Phase phase,
                int entryKey,
                long requestId,
                ControlInput input,
                Vec hitPoint,
                boolean offhand) {
            this(inCarriage, targetId, cell, seated, ActionPhase.fromCapturePhase(phase),
                    entryKey, requestId, input, hitPoint, offhand);
        }

        /** Returns the {@link CaptureSession.Phase} for OPEN/OPERATE/CLOSE/EXIT, or {@code null} for drag BEGIN/UPDATE/END. */
        public CaptureSession.Phase phase() {
            return actionPhase.toCapturePhaseOrNull();
        }
    }

    /**
     * S2C confirmation / rejection for {@link CaptureSession#onCaptureResult}, carrying server-authoritative
     * {@code simple} driving/shunting mode state.
     */
    public record CaptureResultMsg(
            UUID targetId,
            Cell cell,
            boolean seated,
            long requestId,
            boolean accepted,
            boolean simple
    ) {
        public CaptureResultMsg {
            Objects.requireNonNull(targetId, "targetId");
            Objects.requireNonNull(cell, "cell");
        }

        public CaptureResultMsg(UUID targetId, Cell cell, boolean seated, long requestId, boolean accepted) {
            this(targetId, cell, seated, requestId, accepted, false);
        }
    }

    /** S2C full live telemetry snapshot driving client 800x600 CTCS2-200H 3D DMI, HUD &amp; PIS. */
    public record DmiSnapshotMsg(
            UUID trainId,
            double speedKmh,
            DmiState.Mode mode,
            double lineLimitKmh,
            double serviceDecel,
            double traction,
            double brake,
            String stationName,
            String trainNumber,
            String clockTime,
            String kilometerMarker,
            CtcsProfile.Code ctcsCode,
            boolean hasTarget,
            DmiState.TargetKind targetKind,
            String targetName,
            double targetDistanceM,
            double targetSpeedKmh,
            List<CtcsProfile.SpeedTarget> speedTargets,
            String originName,
            String destinationName,
            int planningRangeM,
            String compatibilityStatus,
            DmiSpeedReadings speedReadings,
            TrainControlLimits limits
    ) {
        public DmiSnapshotMsg {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(ctcsCode, "ctcsCode");
            Objects.requireNonNull(targetKind, "targetKind");
            requireFinite(speedKmh, "speedKmh");
            requireFinite(lineLimitKmh, "lineLimitKmh");
            requireFinite(serviceDecel, "serviceDecel");
            requireFinite(traction, "traction");
            requireFinite(brake, "brake");
            requireFinite(targetDistanceM, "targetDistanceM");
            requireFinite(targetSpeedKmh, "targetSpeedKmh");
            stationName = stationName == null ? "" : stationName;
            trainNumber = trainNumber == null ? "" : trainNumber;
            clockTime = clockTime == null ? "" : clockTime;
            kilometerMarker = kilometerMarker == null ? "" : kilometerMarker;
            targetName = targetName == null ? "" : targetName;
            speedTargets = speedTargets == null ? List.of() : List.copyOf(speedTargets);
            originName = originName == null ? "" : originName;
            destinationName = destinationName == null ? "" : destinationName;
            planningRangeM = (planningRangeM == 8000) ? 8000 : 16000;
            compatibilityStatus = compatibilityStatus == null ? "" : compatibilityStatus;
        }

        public DmiSnapshotMsg(
                UUID trainId, double speedKmh, DmiState.Mode mode, double lineLimitKmh,
                double serviceDecel, double traction, double brake, String stationName,
                String trainNumber, String clockTime, String kilometerMarker, CtcsProfile.Code ctcsCode,
                boolean hasTarget, DmiState.TargetKind targetKind, String targetName,
                double targetDistanceM, double targetSpeedKmh) {
            this(trainId, speedKmh, mode, lineLimitKmh, serviceDecel, traction, brake,
                    stationName, trainNumber, clockTime, kilometerMarker, ctcsCode,
                    hasTarget, targetKind, targetName, targetDistanceM, targetSpeedKmh,
                    List.of(), "", "", 16000, "", null, null);
        }

        public DmiSnapshotMsg(
                UUID trainId, double speedKmh, DmiState.Mode mode, double lineLimitKmh,
                double serviceDecel, double traction, double brake, String stationName,
                String trainNumber, String clockTime, String kilometerMarker, CtcsProfile.Code ctcsCode,
                boolean hasTarget, DmiState.TargetKind targetKind, String targetName,
                double targetDistanceM, double targetSpeedKmh,
                List<CtcsProfile.SpeedTarget> speedTargets,
                String originName, String destinationName) {
            this(trainId, speedKmh, mode, lineLimitKmh, serviceDecel, traction, brake,
                    stationName, trainNumber, clockTime, kilometerMarker, ctcsCode,
                    hasTarget, targetKind, targetName, targetDistanceM, targetSpeedKmh,
                    speedTargets, originName, destinationName, 16000, "", null, null);
        }

        public CabDisplayState toDisplayState() {
            DmiState.Target target = hasTarget
                    ? new DmiState.Target(targetKind, targetName, targetDistanceM, targetSpeedKmh)
                    : null;
            CtcsProfile.Profile profile = new CtcsProfile.Profile(ctcsCode, speedTargets);
            DmiState dmi = new DmiState(mode, target, lineLimitKmh, serviceDecel, traction, brake,
                    compatibilityStatus, stationName, trainNumber, clockTime, kilometerMarker,
                    profile, speedReadings, limits);
            return new CabDisplayState(speedKmh, java.util.Map.of(), dmi);
        }

        public static DmiSnapshotMsg fromDisplayState(UUID trainId, CabDisplayState state) {
            return fromDisplayState(trainId, state, "", "", 16000);
        }

        public static DmiSnapshotMsg fromDisplayState(UUID trainId, CabDisplayState state,
                                                      String originName, String destinationName) {
            return fromDisplayState(trainId, state, originName, destinationName, 16000);
        }

        public static DmiSnapshotMsg fromDisplayState(UUID trainId, CabDisplayState state,
                                                      String originName, String destinationName,
                                                      int planningRangeM) {
            Objects.requireNonNull(state, "state");
            DmiState dmi = state.dmi();
            DmiState.Target t = dmi.target();
            return new DmiSnapshotMsg(
                    trainId, state.speedKmh(), dmi.mode(), dmi.lineLimitKmh(), dmi.serviceDeceleration(),
                    dmi.traction(), dmi.brake(), dmi.stationName(), dmi.trainNumber(), dmi.time(),
                    dmi.kilometerMarker(), dmi.ctcs().code(),
                    t != null, t == null ? DmiState.TargetKind.SIGNAL : t.kind(),
                    t == null ? "" : t.name(), t == null ? 0.0 : t.distanceM(), t == null ? 0.0 : t.speedKmh(),
                    dmi.ctcs().targets(), originName, destinationName,
                    planningRangeM, dmi.compatibilityStatus(), dmi.speedReadings(), dmi.limits());
        }
    }

    public static final PacketCodec<KeyboardStateMsg> KEYBOARD_STATE_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(KeyboardStateMsg msg) {
            Objects.requireNonNull(msg, "msg");
            return writeBytes(out -> {
                out.writeBoolean(msg.inCarriage());
                writeUuid(out, msg.targetId());
                out.writeInt(msg.cell().x());
                out.writeInt(msg.cell().y());
                out.writeInt(msg.cell().z());
                out.writeBoolean(msg.toggleSimple());
                out.writeInt(msg.keyboardMask());
            });
        }

        @Override
        public KeyboardStateMsg decode(byte[] bytes) {
            return readBytes(bytes, in -> {
                boolean inCarriage = in.readBoolean();
                UUID id = readUuid(in);
                Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
                boolean toggleSimple = in.readBoolean();
                int mask = in.readInt();
                if (!SimpleCabControls.validMask(mask)) {
                    throw new IOException("Invalid cab keyboard mask: " + mask);
                }
                return new KeyboardStateMsg(inCarriage, id, cell, toggleSimple, mask);
            });
        }
    };

    public static final PacketCodec<HandleStateMsg> HANDLE_STATE_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(HandleStateMsg msg) {
            Objects.requireNonNull(msg, "msg");
            return writeBytes(out -> {
                writeUuid(out, msg.trainId());
                writeUuid(out, msg.carriageId());
                out.writeInt(msg.cell().x());
                out.writeInt(msg.cell().y());
                out.writeInt(msg.cell().z());
                out.writeDouble(msg.power());
                out.writeDouble(msg.brake());
                out.writeInt(msg.reverser());
                out.writeBoolean(msg.emergency());
                out.writeDouble(msg.crh1Notch());
                out.writeDouble(msg.crh2PowerNotch());
                out.writeDouble(msg.crh2BrakeNotch());
                out.writeDouble(msg.crh2ReverserNotch());
                out.writeBoolean(msg.simple());
                out.writeBoolean(msg.automatic());
                Map<String, Integer> controls = msg.controlValues();
                out.writeInt(controls.size());
                for (Map.Entry<String, Integer> e : controls.entrySet()) {
                    writeBoundedString(out, e.getKey(), MAX_ID_LENGTH);
                    out.writeInt(e.getValue());
                }
            });
        }

        @Override
        public HandleStateMsg decode(byte[] bytes) {
            return readBytes(bytes, in -> {
                UUID trainId = readUuid(in);
                UUID carriageId = readUuid(in);
                Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
                double power = readFiniteDouble(in, "power");
                double brake = readFiniteDouble(in, "brake");
                int reverser = in.readInt();
                boolean emergency = in.readBoolean();
                double crh1Notch = readFiniteDouble(in, "crh1Notch");
                double crh2PowerNotch = readFiniteDouble(in, "crh2PowerNotch");
                double crh2BrakeNotch = readFiniteDouble(in, "crh2BrakeNotch");
                double crh2ReverserNotch = readFiniteDouble(in, "crh2ReverserNotch");
                boolean simple = in.readBoolean();
                boolean automatic = in.readBoolean();
                Map<String, Integer> controls = Map.of();
                if (in.available() > 0) {
                    int count = in.readInt();
                    if (count < 0 || count > ConsoleCellData.MAX_CONTROL_ENTRIES) {
                        throw new IllegalArgumentException("HandleStateMsg control count out of range: " + count);
                    }
                    if (count > 0) {
                        Map<String, Integer> map = new LinkedHashMap<>(count);
                        for (int i = 0; i < count; i++) {
                            String key = readBoundedString(in, MAX_ID_LENGTH);
                            int val = in.readInt();
                            map.put(key, val);
                        }
                        controls = map;
                    }
                }
                return new HandleStateMsg(
                        trainId, carriageId, cell,
                        power, brake, reverser, emergency,
                        crh1Notch, crh2PowerNotch, crh2BrakeNotch, crh2ReverserNotch,
                        simple, automatic, controls);
            });
        }
    };

    public static final PacketCodec<CaptureActionMsg> CAPTURE_ACTION_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(CaptureActionMsg m) {
            Objects.requireNonNull(m, "msg");
            return writeBytes(out -> {
                out.writeBoolean(m.inCarriage());
                writeUuid(out, m.targetId());
                out.writeInt(m.cell().x());
                out.writeInt(m.cell().y());
                out.writeInt(m.cell().z());
                out.writeBoolean(m.seated());
                out.writeByte(m.actionPhase().ordinal());
                out.writeInt(m.entryKey());
                out.writeLong(m.requestId());
                writeBoundedString(out, m.input().controlId(), MAX_ID_LENGTH);
                out.writeInt(m.input().value());
                out.writeByte(m.input().kind().ordinal());
                List<String> sortedHeld = m.input().held().stream().sorted().toList();
                if (sortedHeld.size() > MAX_HELD_CONTROLS) {
                    throw new IOException("Too many held controls: " + sortedHeld.size());
                }
                out.writeInt(sortedHeld.size());
                for (String h : sortedHeld) {
                    writeBoundedString(out, h, MAX_ID_LENGTH);
                }
                out.writeDouble(m.hitPoint().x());
                out.writeDouble(m.hitPoint().y());
                out.writeDouble(m.hitPoint().z());
                out.writeBoolean(m.offhand());
            });
        }

        @Override
        public CaptureActionMsg decode(byte[] bytes) {
            return readBytes(bytes, in -> {
                boolean inCar = in.readBoolean();
                UUID target = readUuid(in);
                Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
                boolean seated = in.readBoolean();
                ActionPhase phase = readEnum(in, ActionPhase.values(), "ActionPhase");
                int entryKey = in.readInt();
                long reqId = in.readLong();
                String controlId = readBoundedString(in, MAX_ID_LENGTH);
                int val = in.readInt();
                ControlInput.Kind kind = readEnum(in, ControlInput.Kind.values(), "ControlInput.Kind");
                int heldCount = in.readInt();
                if (heldCount < 0 || heldCount > MAX_HELD_CONTROLS) {
                    throw new IOException("Invalid held control count: " + heldCount);
                }
                Set<String> held = new LinkedHashSet<>(heldCount);
                for (int i = 0; i < heldCount; i++) {
                    String id = readBoundedString(in, MAX_ID_LENGTH);
                    if (id.isEmpty()) {
                        throw new IOException("Empty held control ID");
                    }
                    if (!held.add(id)) {
                        throw new IOException("Duplicate held control: " + id);
                    }
                }
                Vec hitPoint = readFiniteVec(in, "hitPoint");
                boolean offhand = in.readBoolean();
                return new CaptureActionMsg(inCar, target, cell, seated, phase, entryKey, reqId,
                        new ControlInput(controlId, val, kind, held), hitPoint, offhand);
            });
        }
    };

    public static final PacketCodec<CaptureResultMsg> CAPTURE_RESULT_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(CaptureResultMsg m) {
            Objects.requireNonNull(m, "msg");
            return writeBytes(out -> {
                writeUuid(out, m.targetId());
                out.writeInt(m.cell().x());
                out.writeInt(m.cell().y());
                out.writeInt(m.cell().z());
                out.writeBoolean(m.seated());
                out.writeLong(m.requestId());
                out.writeBoolean(m.accepted());
                out.writeBoolean(m.simple());
            });
        }

        @Override
        public CaptureResultMsg decode(byte[] bytes) {
            return readBytes(bytes, in -> new CaptureResultMsg(
                    readUuid(in),
                    new Cell(in.readInt(), in.readInt(), in.readInt()),
                    in.readBoolean(),
                    in.readLong(),
                    in.readBoolean(),
                    in.readBoolean()));
        }
    };

    public static final PacketCodec<DmiSnapshotMsg> DMI_SNAPSHOT_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(DmiSnapshotMsg m) {
            Objects.requireNonNull(m, "msg");
            return writeBytes(out -> {
                writeUuid(out, m.trainId());
                out.writeDouble(m.speedKmh());
                out.writeByte(m.mode().ordinal());
                out.writeDouble(m.lineLimitKmh());
                out.writeDouble(m.serviceDecel());
                out.writeDouble(m.traction());
                out.writeDouble(m.brake());
                writeBoundedString(out, m.stationName(), MAX_DMI_STRING_LENGTH);
                writeBoundedString(out, m.trainNumber(), MAX_DMI_STRING_LENGTH);
                writeBoundedString(out, m.clockTime(), MAX_DMI_STRING_LENGTH);
                writeBoundedString(out, m.kilometerMarker(), MAX_DMI_STRING_LENGTH);
                out.writeByte(m.ctcsCode().ordinal());
                out.writeBoolean(m.hasTarget());
                out.writeByte(m.targetKind().ordinal());
                writeBoundedString(out, m.targetName(), MAX_DMI_STRING_LENGTH);
                out.writeDouble(m.targetDistanceM());
                out.writeDouble(m.targetSpeedKmh());
                if (m.speedTargets().size() > MAX_SPEED_TARGETS) {
                    throw new IOException("Too many speed targets: " + m.speedTargets().size());
                }
                out.writeInt(m.speedTargets().size());
                for (CtcsProfile.SpeedTarget st : m.speedTargets()) {
                    out.writeDouble(st.distanceM());
                    out.writeDouble(st.speedKmh());
                }
                writeBoundedString(out, m.originName(), MAX_DMI_STRING_LENGTH);
                writeBoundedString(out, m.destinationName(), MAX_DMI_STRING_LENGTH);
                out.writeInt(m.planningRangeM());
                writeBoundedString(out, m.compatibilityStatus(), MAX_DMI_STRING_LENGTH);
                boolean hasSr = m.speedReadings() != null;
                out.writeBoolean(hasSr);
                if (hasSr) {
                    DmiSpeedReadings sr = m.speedReadings();
                    out.writeByte(sr.monitor().ordinal());
                    out.writeDouble(sr.permittedKmh());
                    out.writeDouble(sr.targetKmh());
                    out.writeDouble(sr.serviceInterventionKmh());
                    out.writeDouble(sr.emergencyInterventionKmh());
                }
                boolean hasLim = m.limits() != null;
                out.writeBoolean(hasLim);
                if (hasLim) {
                    TrainControlLimits lim = m.limits();
                    out.writeDouble(lim.massKg());
                    out.writeDouble(lim.serviceBrakeForceN());
                    out.writeDouble(lim.resistanceA());
                    out.writeDouble(lim.resistanceB());
                    out.writeDouble(lim.resistanceC());
                    out.writeDouble(lim.brakingMultiplier());
                }
            });
        }

        @Override
        public DmiSnapshotMsg decode(byte[] bytes) {
            return readBytes(bytes, in -> {
                UUID tid = readUuid(in);
                double speed = readFiniteDouble(in, "speedKmh");
                DmiState.Mode mode = readEnum(in, DmiState.Mode.values(), "DmiState.Mode");
                double lineLimit = readFiniteDouble(in, "lineLimitKmh");
                double decel = readFiniteDouble(in, "serviceDecel");
                double traction = readFiniteDouble(in, "traction");
                double brake = readFiniteDouble(in, "brake");
                String station = readBoundedString(in, MAX_DMI_STRING_LENGTH);
                String trainNo = readBoundedString(in, MAX_DMI_STRING_LENGTH);
                String clock = readBoundedString(in, MAX_DMI_STRING_LENGTH);
                String km = readBoundedString(in, MAX_DMI_STRING_LENGTH);
                CtcsProfile.Code code = readEnum(in, CtcsProfile.Code.values(), "CtcsProfile.Code");
                boolean hasTarget = in.readBoolean();
                DmiState.TargetKind targetKind = readEnum(in, DmiState.TargetKind.values(), "DmiState.TargetKind");
                String targetName = readBoundedString(in, MAX_DMI_STRING_LENGTH);
                double targetDist = readFiniteDouble(in, "targetDistanceM");
                double targetSpeed = readFiniteDouble(in, "targetSpeedKmh");
                if (hasTarget && (targetDist < 0.0 || targetSpeed < 0.0)) {
                    throw new IOException("Negative DMI target metric");
                }
                int targetCount = in.readInt();
                if (targetCount < 0 || targetCount > MAX_SPEED_TARGETS) {
                    throw new IOException("Invalid speed target count: " + targetCount);
                }
                List<CtcsProfile.SpeedTarget> targets = new ArrayList<>(targetCount);
                for (int i = 0; i < targetCount; i++) {
                    targets.add(new CtcsProfile.SpeedTarget(
                            readFiniteDouble(in, "speedTarget.distanceM"),
                            readFiniteDouble(in, "speedTarget.speedKmh")));
                }
                String origin = readBoundedString(in, MAX_DMI_STRING_LENGTH);
                String dest = readBoundedString(in, MAX_DMI_STRING_LENGTH);
                int planningRange = in.readInt();
                String compat = readBoundedString(in, MAX_DMI_STRING_LENGTH);
                DmiSpeedReadings sr = null;
                if (in.readBoolean()) {
                    DmiSpeedReadings.Monitor monitor =
                            readEnum(in, DmiSpeedReadings.Monitor.values(), "DmiSpeedReadings.Monitor");
                    sr = new DmiSpeedReadings(
                            monitor,
                            readFiniteDouble(in, "permittedKmh"),
                            readFiniteDouble(in, "targetKmh"),
                            readFiniteDouble(in, "serviceInterventionKmh"),
                            readFiniteDouble(in, "emergencyInterventionKmh"));
                }
                TrainControlLimits lim = null;
                if (in.readBoolean()) {
                    lim = new TrainControlLimits(
                            readFiniteDouble(in, "massKg"),
                            readFiniteDouble(in, "serviceBrakeForceN"),
                            readFiniteDouble(in, "resistanceA"),
                            readFiniteDouble(in, "resistanceB"),
                            readFiniteDouble(in, "resistanceC"),
                            readFiniteDouble(in, "brakingMultiplier"));
                }
                return new DmiSnapshotMsg(
                        tid, speed, mode, lineLimit, decel, traction, brake,
                        station, trainNo, clock, km, code,
                        hasTarget, targetKind, targetName, targetDist, targetSpeed,
                        targets, origin, dest, planningRange, compat, sr, lim);
            });
        }
    };

    @FunctionalInterface
    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    @FunctionalInterface
    private interface Reader<T> {
        T read(DataInputStream in) throws IOException;
    }

    private static byte[] writeBytes(Writer writer) {
        var baos = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(baos)) {
            writer.write(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return baos.toByteArray();
    }

    private static <T> T readBytes(byte[] bytes, Reader<T> reader) {
        Objects.requireNonNull(bytes, "bytes");
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            T value = reader.read(in);
            if (in.read() != -1) {
                throw new IOException("Trailing cab packet bytes");
            }
            return value;
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid cab protocol packet", e);
        }
    }

    private static <E extends Enum<E>> E readEnum(DataInputStream in, E[] values, String name) throws IOException {
        int ordinal = in.readUnsignedByte();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IOException("Invalid " + name + " ordinal: " + ordinal);
        }
        return values[ordinal];
    }

    private static void writeUuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void writeBoundedString(DataOutputStream out, String text, int maxChars) throws IOException {
        String safe = text == null ? "" : text;
        if (safe.length() > maxChars) {
            throw new IOException("String exceeds max length " + maxChars + ": " + safe.length());
        }
        byte[] b = safe.getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
    }

    private static String readBoundedString(DataInputStream in, int maxChars) throws IOException {
        int byteLen = in.readInt();
        long maxBytes = (long) maxChars * 4L;
        if (byteLen < 0 || byteLen > maxBytes || byteLen > in.available()) {
            throw new EOFException("Invalid bounded string byte length: " + byteLen);
        }
        String decoded = new String(in.readNBytes(byteLen), StandardCharsets.UTF_8);
        if (decoded.length() > maxChars) {
            throw new IOException("String exceeds max char length " + maxChars + ": " + decoded.length());
        }
        return decoded;
    }

    private static double readFiniteDouble(DataInputStream in, String field) throws IOException {
        double value = in.readDouble();
        if (!Double.isFinite(value)) {
            throw new IOException("Non-finite " + field + ": " + value);
        }
        return value;
    }

    private static Vec readFiniteVec(DataInputStream in, String field) throws IOException {
        double x = readFiniteDouble(in, field + ".x");
        double y = readFiniteDouble(in, field + ".y");
        double z = readFiniteDouble(in, field + ".z");
        Vec v = new Vec(x, y, z);
        if (!Double.isFinite(v.lengthSquared())) {
            throw new IOException("Non-finite " + field + " lengthSquared");
        }
        return v;
    }

    private static void requireFinite(double value, String field) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Non-finite " + field + ": " + value);
        }
    }

    private static void requireFiniteVec(Vec v, String field) {
        if (!Double.isFinite(v.x()) || !Double.isFinite(v.y()) || !Double.isFinite(v.z())
                || !Double.isFinite(v.lengthSquared())) {
            throw new IllegalArgumentException("Non-finite " + field + ": " + v);
        }
    }
}
