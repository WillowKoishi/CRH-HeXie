package willow.train.hexie.luggage;

import java.util.Objects;
import willow.train.hexie.base.spatial.model.AABB;

/**
 * Pure-Java specification of a suitcase/luggage variant.
 *
 * <p>Designed for future multi-variant &amp; multi-model expansion: each style independently declares
 * its body/handle/wheel/rack model paths, physical upright &amp; rack dimensions, storage capacity,
 * and whether it has a retractable handle (e.g., rolling suitcases vs future soft travel bags).</p>
 */
public record SuitcaseStyle(
        String id,
        String bodyModelPath,
        String handleModelPath,
        String wheelModelPath,
        String rackFlatModelPath,
        double uprightWidth,
        double uprightHeight,
        double uprightDepth,
        double rackLength,
        double rackDepth,
        double rackHeight,
        int containerSlots,
        boolean hasRetractableHandle,
        double handleMaxExtension,
        double wheelRadius
) {
    public SuitcaseStyle {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(bodyModelPath, "bodyModelPath");
        handleModelPath = handleModelPath == null ? "" : handleModelPath;
        wheelModelPath = wheelModelPath == null ? "" : wheelModelPath;
        rackFlatModelPath = (rackFlatModelPath == null || rackFlatModelPath.isBlank()) ? bodyModelPath : rackFlatModelPath;
        if (id.isBlank()) throw new IllegalArgumentException("Suitcase style id cannot be blank");
        if (uprightWidth <= 0 || uprightHeight <= 0 || uprightDepth <= 0) {
            throw new IllegalArgumentException("Suitcase upright dimensions must be positive");
        }
        if (rackLength <= 0 || rackDepth <= 0 || rackHeight <= 0) {
            throw new IllegalArgumentException("Suitcase rack dimensions must be positive");
        }
        if (containerSlots < 0 || containerSlots > 54) {
            throw new IllegalArgumentException("Suitcase slot count out of range: " + containerSlots);
        }
    }

    /** Tight local selection box for a standing suitcase centered at {@code (0.5 + ox, 0, 0.5 + oz)} rotated by {@code yawDeg}. */
    public AABB standingSelectionBounds(float yawDeg, float offsetX, float offsetZ) {
        double rad = Math.toRadians(yawDeg);
        double c = Math.abs(Math.cos(rad));
        double s = Math.abs(Math.sin(rad));
        double halfX = (uprightWidth * c + uprightDepth * s) * 0.5;
        double halfZ = (uprightWidth * s + uprightDepth * c) * 0.5;
        double cx = 0.5 + offsetX;
        double cz = 0.5 + offsetZ;
        return new AABB(cx - halfX, 0.0, cz - halfZ, cx + halfX, uprightHeight, cz + halfZ);
    }
}
