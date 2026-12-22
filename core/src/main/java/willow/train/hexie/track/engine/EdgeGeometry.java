package willow.train.hexie.track.engine;

import java.util.List;
import willow.train.hexie.base.math.Point3;

/**
 * Ordered polyline samples run from fromNode to toNode in world metres.
 * Optional {@code rollRad} supplies per-sample superelevation/cant in radians around the local
 * forward (+Z) axis (empty list when flat, zero overhead).
 */
public record EdgeGeometry(
        long edgeId,
        long fromNode,
        long toNode,
        long geometryRevision,
        List<Point3> samples,
        List<Float> rollRad) {
    /** Target chord error in world metres for converting native curves to polylines. */
    public static final double CHORD_TOLERANCE_M = 1.0 / 1024.0;

    public EdgeGeometry {
        samples = List.copyOf(samples);
        if (samples.size() < 2) {
            throw new IllegalArgumentException("An edge needs at least two samples");
        }
        if (rollRad == null || rollRad.isEmpty()) {
            rollRad = List.of();
        } else {
            rollRad = List.copyOf(rollRad);
            if (rollRad.size() != samples.size()) {
                throw new IllegalArgumentException(
                        "rollRad size (" + rollRad.size() + ") must match samples size (" + samples.size() + ")");
            }
            for (Float r : rollRad) {
                if (!Float.isFinite(r)) {
                    throw new IllegalArgumentException("Non-finite rollRad sample: " + r);
                }
            }
        }
    }

    /** Source-compatible flat (zero-cant) constructor. */
    public EdgeGeometry(long edgeId, long fromNode, long toNode, long geometryRevision, List<Point3> samples) {
        this(edgeId, fromNode, toNode, geometryRevision, samples, List.of());
    }

    /** Returns {@code true} when this edge carries non-empty superelevation/cant samples. */
    public boolean hasCant() {
        return !rollRad.isEmpty();
    }
}
