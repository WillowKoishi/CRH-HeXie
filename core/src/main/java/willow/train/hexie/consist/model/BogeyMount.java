package willow.train.hexie.consist.model;

import java.util.Objects;
import willow.train.hexie.base.math.Point3;

/**
 * A registered attachment between a carriage and a bogey. Both frames face north (-Z).
 * The body point stays fixed in the carriage; the track pivot is relative to the bogey's
 * track-following base. For a bolsterless end support, lateralLimit bounds the suspension
 * offset used while solving the rigid body pose.
 */
public record BogeyMount(Point3 bodyPoint, Point3 trackPivot, MountType type, double lateralLimit) {

    /** Legacy direct attachment behaviour, not a claim about the real bogey's construction. */
    public BogeyMount(Point3 bodyPoint, Point3 trackPivot) {
        this(bodyPoint, trackPivot, MountType.BOLSTERED, 0);
    }

    public BogeyMount {
        Objects.requireNonNull(bodyPoint, "bodyPoint");
        Objects.requireNonNull(trackPivot, "trackPivot");
        Objects.requireNonNull(type, "type");
        if (!Double.isFinite(lateralLimit) || lateralLimit < 0) {
            throw new IllegalArgumentException("Lateral limit must be finite and non-negative");
        }
    }
}
