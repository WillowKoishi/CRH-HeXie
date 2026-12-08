package willow.train.hexie.render;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Channel F — Single unified opening/cutout and decal projection contract bridging
 * {@code base.spatial} parametric windows / decals into the renderer's {@code StructureRevision.OpeningRequest}
 * and world cutout controller.
 */
public record OpeningCutoutSubmission(
        long ownerGroupId,
        long openingId,
        CutoutKind kind,
        RenderPose placement,
        Vec inwardNormal,
        String maskOrImageId,
        Map<String, Double> parameters,
        Set<Cell> externallyRenderedCuts
) {
    /**
     * Parameter key marking a transient drag/preview cutout ({@code value > 0.5}) that MUST skip
     * persistent disk/RAM cutout cache writes until confirmed.
     */
    public static final String PARAM_TRANSIENT = "transient";

    public enum CutoutKind {
        PARAMETRIC_WINDOW,
        DECAL,
        DECAL_OVERLAY
    }

    public OpeningCutoutSubmission(
            long ownerGroupId,
            long openingId,
            CutoutKind kind,
            RenderPose placement,
            Vec inwardNormal,
            String maskOrImageId,
            Map<String, Double> parameters
    ) {
        this(ownerGroupId, openingId, kind, placement, inwardNormal, maskOrImageId, parameters, Set.of());
    }

    public OpeningCutoutSubmission {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(inwardNormal, "inwardNormal");
        if (!Double.isFinite(inwardNormal.x()) || !Double.isFinite(inwardNormal.y())
                || !Double.isFinite(inwardNormal.z()) || inwardNormal.length() < 1e-9) {
            throw new IllegalArgumentException("Invalid inwardNormal on OpeningCutoutSubmission");
        }
        maskOrImageId = maskOrImageId == null ? "" : maskOrImageId;
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
        for (var e : parameters.entrySet()) {
            Objects.requireNonNull(e.getKey(), "parameter key");
            if (e.getValue() == null || !Double.isFinite(e.getValue())) {
                throw new IllegalArgumentException("Non-finite parameter for " + e.getKey());
            }
        }
        externallyRenderedCuts = externallyRenderedCuts == null ? Set.of() : Set.copyOf(externallyRenderedCuts);
    }

    /** True when this cutout represents an in-progress Gizmo drag/preview that must skip persistent cache writes. */
    public boolean isTransient() {
        Double v = parameters.get(PARAM_TRANSIENT);
        return v != null && v > 0.5;
    }

    /** Returns a copy with the {@link #PARAM_TRANSIENT} flag set or cleared. */
    public OpeningCutoutSubmission withTransient(boolean transientFlag) {
        if (transientFlag == isTransient()) {
            return this;
        }
        Map<String, Double> copy = new LinkedHashMap<>(parameters);
        if (transientFlag) {
            copy.put(PARAM_TRANSIENT, 1.0);
        } else {
            copy.remove(PARAM_TRANSIENT);
        }
        return new OpeningCutoutSubmission(
                ownerGroupId, openingId, kind, placement, inwardNormal, maskOrImageId, copy, externallyRenderedCuts);
    }

    /** Returns a copy declaring the world block cells rendered externally as a unified cut cluster. */
    public OpeningCutoutSubmission withExternallyRenderedCuts(Set<Cell> cuts) {
        return new OpeningCutoutSubmission(
                ownerGroupId, openingId, kind, placement, inwardNormal, maskOrImageId, parameters, cuts);
    }

    /** Formats the mask string understood by the standalone renderer's CoplanarLayerCutter / DecalProjector. */
    public String formattedCutMask() {
        return switch (kind) {
            case PARAMETRIC_WINDOW -> maskOrImageId;
            case DECAL -> maskOrImageId.startsWith("decal:") ? maskOrImageId : "decal:" + maskOrImageId;
            case DECAL_OVERLAY -> maskOrImageId.startsWith("decal_overlay:") ? maskOrImageId : "decal_overlay:" + maskOrImageId;
        };
    }
}
