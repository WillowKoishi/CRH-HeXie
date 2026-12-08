package willow.train.hexie.track.spi;

import java.util.Map;
import java.util.Objects;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.Id;

/**
 * Point-mounted track event triggered when a train passes {@code sM} in {@code facing} direction
 * (e.g., PZB 1000/500/2000Hz inductors, AWS magnets, CTCS balises, TASC stop markers) (SPI #3).
 */
public record TrackPointEvent(
        long eventId,
        Id systemId,
        long edgeId,
        double sM,
        Direction facing,
        String eventType,
        Map<String, String> payload) {

    public TrackPointEvent {
        Objects.requireNonNull(systemId, "systemId");
        if (!Double.isFinite(sM) || sM < 0.0) {
            throw new IllegalArgumentException("sM must be finite and non-negative: " + sM);
        }
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(eventType, "eventType");
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }
}
