package willow.train.hexie.base.space.payload;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import willow.train.hexie.base.math.MathClamp;

/**
 * Pure-Java SSOT payload for driving consoles ({@code DrivingConsoleEntity}).
 * Uses strictly pure Z0 primitives/maps/bytes with zero {@code traincontrol} imports,
 * preserving every field of {@code CabModuleNbt} v5 plus optional opaque timetable bytes.
 */
public record ConsoleCellData(
        boolean enabled,
        boolean automatic,
        boolean simple,
        double power,
        double brake,
        int reverser,
        double serviceBrake,
        boolean parking,
        boolean emergencyHandle,
        boolean emergencyLatched,
        boolean brakeReleased,
        Map<String, Integer> controlValues,
        byte[] pendingTimetableOpaque
) implements CellPayload {

    public static final int MAX_CONTROL_ENTRIES = 256;
    public static final int MAX_CONTROL_KEY_LENGTH = 256;
    public static final int MAX_TIMETABLE_BYTES = 2 * 1024 * 1024;
    /** Reserved persisted cab arbitration sequence key stored inside {@link #controlValues()}. */
    public static final String INPUT_SEQUENCE_KEY = "hexie:cab_input_sequence";
    public static final String INPUT_SEQUENCE_HIGH_KEY = "hexie:cab_input_sequence_high";

    /** Older payloads store one positive int. Keep that representation until the sequence overflows it. */
    public static void writeInputSequence(long sequence, java.util.function.BiConsumer<String, Integer> put) {
        if (sequence <= 0) return;
        put.accept(INPUT_SEQUENCE_KEY, (int) sequence);
        if (sequence > Integer.MAX_VALUE) put.accept(INPUT_SEQUENCE_HIGH_KEY, (int) (sequence >>> 32));
    }

    public static final ConsoleCellData NEUTRAL = new ConsoleCellData(
            false, false, false,
            0.0, 0.0, 0,
            0.0, false, false, false, false,
            Map.of(), new byte[0]);

    public ConsoleCellData {
        power = PayloadUtil.clampFinite(power, 0.0, 1.0, 0.0);
        brake = PayloadUtil.clampFinite(brake, 0.0, 1.0, 0.0);
        reverser = MathClamp.clamp(reverser, -1, 1);
        serviceBrake = PayloadUtil.clampFinite(serviceBrake, 0.0, 1.0, 0.0);
        if (controlValues == null || controlValues.isEmpty()) {
            controlValues = Map.of();
        } else {
            if (controlValues.size() > MAX_CONTROL_ENTRIES) {
                throw new IllegalArgumentException("Too many console control entries: " + controlValues.size());
            }
            Map<String, Integer> copy = new LinkedHashMap<>(controlValues.size());
            for (Map.Entry<String, Integer> entry : controlValues.entrySet()) {
                String k = Objects.requireNonNull(entry.getKey(), "control key");
                Integer v = Objects.requireNonNull(entry.getValue(), "control value");
                if (k.length() > MAX_CONTROL_KEY_LENGTH) {
                    throw new IllegalArgumentException("Control key too long: " + k.length());
                }
                copy.put(k, v);
            }
            controlValues = Collections.unmodifiableMap(copy);
        }
        if (pendingTimetableOpaque == null) {
            pendingTimetableOpaque = new byte[0];
        } else {
            if (pendingTimetableOpaque.length > MAX_TIMETABLE_BYTES) {
                throw new IllegalArgumentException(
                        "Pending timetable payload exceeds max bytes: " + pendingTimetableOpaque.length);
            }
            pendingTimetableOpaque = pendingTimetableOpaque.clone();
        }
    }

    /** Convenience constructor for handle-map + core mode flags + optional opaque timetable bytes. */
    public ConsoleCellData(
            Map<String, Integer> controlValues,
            boolean simple,
            boolean automatic,
            boolean enabled,
            byte[] pendingTimetableOpaque
    ) {
        this(enabled, automatic, simple,
                0.0, 0.0, 0,
                0.0, false, false, false, false,
                controlValues, pendingTimetableOpaque);
    }

    @Override
    public byte[] pendingTimetableOpaque() {
        return pendingTimetableOpaque.clone();
    }

    public boolean hasPendingTimetable() {
        return pendingTimetableOpaque.length > 0;
    }

    /** Returns the persisted cab input-arbitration sequence (0 if unset). */
    public long persistedInputSequence() {
        int low = controlValues.getOrDefault(INPUT_SEQUENCE_KEY, 0);
        Integer high = controlValues.get(INPUT_SEQUENCE_HIGH_KEY);
        if (high == null) return Math.max(0, low);
        return Math.max(0L, ((long) high << 32) | Integer.toUnsignedLong(low));
    }

    public ConsoleCellData withPendingTimetableOpaque(byte[] nextBytes) {
        return new ConsoleCellData(enabled, automatic, simple, power, brake, reverser,
                serviceBrake, parking, emergencyHandle, emergencyLatched, brakeReleased,
                controlValues, nextBytes);
    }

    public ConsoleCellData withControlValues(Map<String, Integer> nextControls) {
        return new ConsoleCellData(enabled, automatic, simple, power, brake, reverser,
                serviceBrake, parking, emergencyHandle, emergencyLatched, brakeReleased,
                nextControls, pendingTimetableOpaque);
    }

    @Override
    public int typeTag() {
        return TAG_CONSOLE;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof ConsoleCellData that
                && enabled == that.enabled
                && automatic == that.automatic
                && simple == that.simple
                && Double.compare(power, that.power) == 0
                && Double.compare(brake, that.brake) == 0
                && reverser == that.reverser
                && Double.compare(serviceBrake, that.serviceBrake) == 0
                && parking == that.parking
                && emergencyHandle == that.emergencyHandle
                && emergencyLatched == that.emergencyLatched
                && brakeReleased == that.brakeReleased
                && controlValues.equals(that.controlValues)
                && Arrays.equals(pendingTimetableOpaque, that.pendingTimetableOpaque);
    }

    @Override
    public int hashCode() {
        int h = Objects.hash(enabled, automatic, simple, power, brake, reverser,
                serviceBrake, parking, emergencyHandle, emergencyLatched, brakeReleased, controlValues);
        return 31 * h + Arrays.hashCode(pendingTimetableOpaque);
    }

    @Override
    public String toString() {
        return "ConsoleCellData[enabled=" + enabled + ", automatic=" + automatic + ", simple=" + simple
                + ", power=" + power + ", brake=" + brake + ", reverser=" + reverser
                + ", controls=" + controlValues.size()
                + ", pendingTimetable=" + pendingTimetableOpaque.length + "B]";
    }
}
