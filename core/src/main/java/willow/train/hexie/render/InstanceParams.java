package willow.train.hexie.render;

import java.util.Map;
import java.util.Objects;

/**
 * Channel B — Per-instance tint, light override, UV transform, and shader parameter overrides.
 */
public record InstanceParams(
        int argbTint,
        int blockLightOverride,
        int skyLightOverride,
        boolean emissive,
        float cutoutAlphaThreshold,
        float uvOffsetU,
        float uvOffsetV,
        float uvScaleU,
        float uvScaleV,
        Map<String, Float> shaderParams
) {
    public static final InstanceParams DEFAULT = new InstanceParams(
            0xFFFFFFFF, -1, -1, false, 0.5f, 0.0f, 0.0f, 1.0f, 1.0f, Map.of());

    public InstanceParams {
        if (blockLightOverride < -1 || blockLightOverride > 15) {
            throw new IllegalArgumentException("blockLightOverride out of range [-1, 15]: " + blockLightOverride);
        }
        if (skyLightOverride < -1 || skyLightOverride > 15) {
            throw new IllegalArgumentException("skyLightOverride out of range [-1, 15]: " + skyLightOverride);
        }
        if (!Float.isFinite(cutoutAlphaThreshold) || cutoutAlphaThreshold < 0.0f || cutoutAlphaThreshold > 1.0f) {
            throw new IllegalArgumentException("Invalid cutoutAlphaThreshold: " + cutoutAlphaThreshold);
        }
        if (!Float.isFinite(uvOffsetU) || !Float.isFinite(uvOffsetV)
                || !Float.isFinite(uvScaleU) || !Float.isFinite(uvScaleV)) {
            throw new IllegalArgumentException("Non-finite UV transform");
        }
        shaderParams = shaderParams == null ? Map.of() : Map.copyOf(shaderParams);
        for (var e : shaderParams.entrySet()) {
            Objects.requireNonNull(e.getKey(), "shaderParam key");
            if (e.getValue() == null || !Float.isFinite(e.getValue())) {
                throw new IllegalArgumentException("Non-finite shader param for " + e.getKey());
            }
        }
    }

    public InstanceParams withTint(int argb) {
        return new InstanceParams(argb, blockLightOverride, skyLightOverride, emissive,
                cutoutAlphaThreshold, uvOffsetU, uvOffsetV, uvScaleU, uvScaleV, shaderParams);
    }

    public InstanceParams withEmissive(boolean emissiveFlag) {
        return new InstanceParams(argbTint, blockLightOverride, skyLightOverride, emissiveFlag,
                cutoutAlphaThreshold, uvOffsetU, uvOffsetV, uvScaleU, uvScaleV, shaderParams);
    }

    public InstanceParams withUvRect(float u0, float v0, float su, float sv) {
        return new InstanceParams(argbTint, blockLightOverride, skyLightOverride, emissive,
                cutoutAlphaThreshold, u0, v0, su, sv, shaderParams);
    }

    public InstanceParams withLightOverrides(int blockLight, int skyLight) {
        return new InstanceParams(argbTint, blockLight, skyLight, emissive,
                cutoutAlphaThreshold, uvOffsetU, uvOffsetV, uvScaleU, uvScaleV, shaderParams);
    }

    public InstanceParams withCutoutAlphaThreshold(float threshold) {
        return new InstanceParams(argbTint, blockLightOverride, skyLightOverride, emissive,
                threshold, uvOffsetU, uvOffsetV, uvScaleU, uvScaleV, shaderParams);
    }

    public InstanceParams withShaderParams(Map<String, Float> params) {
        return new InstanceParams(argbTint, blockLightOverride, skyLightOverride, emissive,
                cutoutAlphaThreshold, uvOffsetU, uvOffsetV, uvScaleU, uvScaleV, params);
    }
}
