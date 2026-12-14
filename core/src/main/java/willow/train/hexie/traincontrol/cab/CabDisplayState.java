package willow.train.hexie.traincontrol.cab;

import java.util.Map;
import java.util.Objects;

/**
 * Immutable readings for a cab display. Lamp keys belong to the selected display
 * layout; an absent key means that lamp has no connected source, not a signal aspect.
 */
public record CabDisplayState(double speedKmh, Map<String, Lamp> lamps, DmiState dmi) {
    public CabDisplayState(double speedKmh, Map<String, Lamp> lamps) {
        this(speedKmh, lamps, DmiState.unavailable());
    }

    public CabDisplayState {
        speedKmh = Double.isFinite(speedKmh) ? Math.abs(speedKmh) : 0;
        lamps = Map.copyOf(lamps);
        dmi = Objects.requireNonNull(dmi);
    }

    public static CabDisplayState speedOnly(double speedKmh) {
        return new CabDisplayState(speedKmh, Map.of());
    }

    /** Keep shared train readings, but show the local desk's own driving mode. */
    public CabDisplayState forDesk(double speed, boolean automatic) {
        var mode = automatic ? DmiState.Mode.AUTOMATIC : DmiState.Mode.MANUAL;
        return withReadings(speed, mode, dmi.trainNumber());
    }

    public CabDisplayState withTrainNumber(String trainNumber) {
        if (Objects.equals(dmi.trainNumber(), trainNumber)) return this;
        return withReadings(speedKmh, dmi.mode(), trainNumber);
    }

    private CabDisplayState withReadings(double speed, DmiState.Mode mode, String trainNumber) {
        var local = dmi.mode() == mode && Objects.equals(dmi.trainNumber(), trainNumber)
                ? dmi : new DmiState(mode, dmi.target(), dmi.lineLimitKmh(),
                dmi.serviceDeceleration(), dmi.traction(), dmi.brake(), dmi.compatibilityStatus(),
                dmi.stationName(), trainNumber, dmi.time(), dmi.kilometerMarker(),
                dmi.ctcs(), dmi.speedReadings(), dmi.limits());
        return new CabDisplayState(speed, lamps, local);
    }

    /** Explicit visual state of one connected lamp; colour is packed RGB. */
    public record Lamp(int rgb, boolean lit) {
        public Lamp {
            rgb &= 0x00ffffff;
        }
    }
}
