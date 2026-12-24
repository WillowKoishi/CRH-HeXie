package willow.train.hexie.compat.create.signal;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.spi.SignalState;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.SignalPoint;

/** A receiver belongs to one shadow train. Its reference moves by the actual signed travel distance. */
public final class KuayueCircuitReading {
    private static final Id SYSTEM = new Id("kuayue", "track_circuit");
    private int direction;
    private String band = "";
    private UUID stop;
    private double remaining;

    public void advance(double deltaM) {
        if (stop != null) remaining = Math.max(0, remaining - direction * deltaM);
    }

    public void reset() { stop = null; }

    SignalState sample(Map<?, ?> codes, String band, int direction, List<SignalPoint> points) {
        // CBI publishes a single carrier. Never guess between directional carriers
        // or substitute another carrier for an explicitly selected one.
        if (band.isBlank() && codes.size() == 1 && codes.keySet().iterator().next() instanceof String only) {
            band = only;
        }
        String rawCode = !band.isBlank() && codes.get(band) instanceof String value ? value : "";
        // An empty transmission is not a band change. Keep the last HU reference.
        if (direction != this.direction || !band.isBlank() && !band.equals(this.band)) reset();
        this.direction = direction;
        if (!band.isBlank()) this.band = band;
        String code = rawCode.strip().toUpperCase(Locale.ROOT);
        var clearance = switch (code) {
            case "H" -> SignalState.ClearanceKind.STOP;
            case "HU", "U", "US", "LU" -> SignalState.ClearanceKind.APPROACH_STOP;
            case "UU", "UUS", "U2", "U2S", "HB" -> SignalState.ClearanceKind.RESTRICTED_SPEED;
            case "L", "LS" -> SignalState.ClearanceKind.CLEAR;
            default -> SignalState.ClearanceKind.UNKNOWN;
        };
        // Count forward-facing main signals on the selected route, never joints or the preview end.
        int index = switch (code) {
            case "HU", "UU", "UUS", "HB" -> 0;
            case "U", "US", "U2", "U2S" -> 1;
            case "LU" -> 2;
            default -> -1;
        };
        SignalPoint point = index >= 0 && index < points.size() ? points.get(index) : null;
        double distance = point == null ? Double.NaN : point.distanceM();
        if (code.equals("H")) distance = 0;
        // The interlocking can send the literal "无码" as well as omit the selected band.
        boolean lost = switch (code) {
            case "", "无码", "NONE", "NO_CODE", "B" -> true;
            default -> false;
        };
        if (code.equals("HU")) {
            // A continuous HU must not jump to the following signal when the axle passes its anchor.
            if (point != null && (stop == null || remaining > 0 || point.id().equals(stop))) {
                stop = point.id();
                remaining = distance;
            }
        } else if (!lost) {
            reset();
        }
        if (stop != null) distance = remaining;
        boolean halt = stop != null || clearance == SignalState.ClearanceKind.STOP
                || clearance == SignalState.ClearanceKind.APPROACH_STOP;
        double authority = halt ? distance : Double.NaN;
        return new SignalState(-1, clearance, Double.NaN, Double.isFinite(authority) ? 0 : Double.NaN,
                distance, authority, SYSTEM, rawCode, Map.of("band", band, "codeFamily", "CN"));
    }
}
