package willow.train.hexie.render;

import java.util.Objects;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Channel C — Dynamic point or spotlight attached to an action group (headlights, marker lights, cab lamps, interior lamps).
 */
public record LightSubmission(
        long lightId,
        long ownerGroupId,
        long attachmentId,
        Vec localPosition,
        Vec linearRgb,
        double intensity,
        double radius,
        boolean enabled,
        LightKind kind,
        double innerConeRad,
        double outerConeRad,
        boolean ceilingDown
) {
    public enum LightKind { POINT, SPOT }

    public LightSubmission(
            long lightId,
            long ownerGroupId,
            long attachmentId,
            Vec localPosition,
            Vec linearRgb,
            double intensity,
            double radius,
            boolean enabled,
            LightKind kind,
            double innerConeRad,
            double outerConeRad
    ) {
        this(lightId, ownerGroupId, attachmentId, localPosition, linearRgb,
                intensity, radius, enabled, kind, innerConeRad, outerConeRad, false);
    }

    public LightSubmission {
        Objects.requireNonNull(localPosition, "localPosition");
        Objects.requireNonNull(linearRgb, "linearRgb");
        Objects.requireNonNull(kind, "kind");
        if (!Double.isFinite(localPosition.x()) || !Double.isFinite(localPosition.y()) || !Double.isFinite(localPosition.z())
                || !Double.isFinite(linearRgb.x()) || !Double.isFinite(linearRgb.y()) || !Double.isFinite(linearRgb.z())
                || !Double.isFinite(radius) || radius <= 0.0
                || !Double.isFinite(intensity) || intensity < 0.0
                || !Double.isFinite(innerConeRad) || !Double.isFinite(outerConeRad)) {
            throw new IllegalArgumentException("Invalid light parameters");
        }
        if (Math.min(linearRgb.x(), Math.min(linearRgb.y(), linearRgb.z())) < 0.0) {
            throw new IllegalArgumentException("Negative linear RGB component in light");
        }
    }

    public static LightSubmission point(long lightId, long ownerGroupId, long attachmentId,
                                        Vec localPosition, Vec linearRgb, double intensity, double radius, boolean enabled) {
        return point(lightId, ownerGroupId, attachmentId, localPosition, linearRgb, intensity, radius, enabled, false);
    }

    public static LightSubmission point(long lightId, long ownerGroupId, long attachmentId,
                                        Vec localPosition, Vec linearRgb, double intensity, double radius,
                                        boolean enabled, boolean ceilingDown) {
        return new LightSubmission(lightId, ownerGroupId, attachmentId, localPosition, linearRgb,
                intensity, radius, enabled, LightKind.POINT, 0.0, 0.0, ceilingDown);
    }

    public LightSubmission withCeilingDown(boolean ceilingDownFlag) {
        return new LightSubmission(lightId, ownerGroupId, attachmentId, localPosition, linearRgb,
                intensity, radius, enabled, kind, innerConeRad, outerConeRad, ceilingDownFlag);
    }
}
