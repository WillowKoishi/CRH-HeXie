package willow.train.hexie.traincontrol.cab;

import java.util.Map;
import java.util.Objects;

/**
 * Immutable readings for a cab display. Lamp keys belong to the selected display
 * layout; an absent key means that lamp has no connected source, not a signal aspect.
 */
public record CabDisplayState(double speedKmh, Map<String, Lamp> lamps, DmiState dmi, String selectedSignalSource) {
    public CabDisplayState(double speedKmh, Map<String, Lamp> lamps, DmiState dmi) {
        this(speedKmh, lamps, dmi, "");
    }

    public CabDisplayState(double speedKmh, Map<String, Lamp> lamps) {
        this(speedKmh, lamps, DmiState.unavailable());
    }

    public CabDisplayState {
        speedKmh = Double.isFinite(speedKmh) ? Math.abs(speedKmh) : 0;
        lamps = Map.copyOf(lamps);
        dmi = Objects.requireNonNull(dmi);
        Objects.requireNonNull(selectedSignalSource);
    }

    public static CabDisplayState speedOnly(double speedKmh) {
        return new CabDisplayState(speedKmh, Map.of());
    }

    /** Keep shared train readings, but show the local desk's own driving mode. */
    public CabDisplayState forDesk(double speed, boolean automatic) {
        return forDesk(speed, automatic, false);
    }

    public CabDisplayState forDesk(double speed, boolean automatic, boolean shunting) {
        return withReadings(speed, DmiState.Mode.forDesk(automatic, shunting), dmi.trainNumber());
    }

    public CabDisplayState withTrainNumber(String trainNumber) {
        if (Objects.equals(dmi.trainNumber(), trainNumber)) return this;
        return withReadings(speedKmh, dmi.mode(), trainNumber);
    }

    /** The saved choice remains visible even when the receiver has no code. */
    public CabDisplayState withSelectedSignalSource(String source) {
        return selectedSignalSource.equals(source) ? this : new CabDisplayState(speedKmh, lamps, dmi, source);
    }

    private CabDisplayState withReadings(double speed, DmiState.Mode mode, String trainNumber) {
        if (dmi.mode() == mode && Objects.equals(dmi.trainNumber(), trainNumber)) {
            return speedKmh == speed ? this : new CabDisplayState(speed, lamps, dmi, selectedSignalSource);
        }
        var readings = DmiSpeedReadings.forDesk(dmi, mode);
        var local = new DmiState(mode, dmi.target(), dmi.lineLimitKmh(),
                dmi.serviceDeceleration(), dmi.traction(), dmi.brake(), dmi.compatibilityStatus(),
                dmi.stationName(), trainNumber, dmi.time(), dmi.kilometerMarker(),
                dmi.ctcs(), readings, dmi.limits());
        return new CabDisplayState(speed, lamps, local, selectedSignalSource);
    }

    /** Explicit visual state of one connected lamp; colour is packed RGB. */
    public record Lamp(int rgb, boolean lit) {
        public Lamp {
            rgb &= 0x00ffffff;
        }
    }
}
