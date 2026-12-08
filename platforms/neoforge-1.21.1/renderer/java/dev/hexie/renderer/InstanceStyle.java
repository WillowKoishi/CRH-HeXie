package dev.hexie.renderer;

import java.nio.ByteBuffer;

/**
 * Channel B — Immutable, compact per-instance visual style packed into exactly 64 bytes
 * ({@code 4 x vec4} in {@code std430} / instanced vertex attribute bindings):
 * <ul>
 *   <li>{@code vec4 s0}: {@code (tintR, tintG, tintB, tintA)} in {@code [0, 1]}</li>
 *   <li>{@code vec4 s1}: {@code (uvOffU, uvOffV, uvScaleU, uvScaleV)}</li>
 *   <li>{@code vec4 s2}: {@code (emissive, blockLightNormOrNeg1, skyLightNormOrNeg1, cutoutAlphaThresholdOrNeg1)}</li>
 *   <li>{@code vec4 s3}: {@code (shaderParam0, shaderParam1, shaderParam2, shaderParam3)}</li>
 * </ul>
 */
public record InstanceStyle(
        int argbTint,
        float uvOffU,
        float uvOffV,
        float uvScaleU,
        float uvScaleV,
        float emissive,
        int blockLightOverride,
        int skyLightOverride,
        float cutoutAlphaThreshold,
        float shaderParam0,
        float shaderParam1,
        float shaderParam2,
        float shaderParam3
) {
    /** Exact GPU {@code std430} / instanced attribute stride: 4 x vec4 = 64 bytes. */
    public static final int STD430_BYTES = 64;
    /** Exact float count packed by {@link #writeStd430(ByteBuffer)} and {@link #writeFloats(float[], int)}. */
    public static final int STD430_FLOATS = 16;

    public static final InstanceStyle DEFAULT = new InstanceStyle(
            0xFFFFFFFF,
            0.0f, 0.0f, 1.0f, 1.0f,
            0.0f,
            -1, -1,
            -1.0f,
            0.0f, 0.0f, 0.0f, 0.0f
    );

    public InstanceStyle {
        if (!Float.isFinite(uvOffU) || !Float.isFinite(uvOffV)
                || !Float.isFinite(uvScaleU) || !Float.isFinite(uvScaleV)) {
            throw new IllegalArgumentException("non-finite UV transform");
        }
        if (!Float.isFinite(emissive)) {
            throw new IllegalArgumentException("non-finite emissive");
        }
        if (emissive < 0.0f) emissive = 0.0f;
        if (blockLightOverride < -1 || blockLightOverride > 15) {
            throw new IllegalArgumentException("blockLightOverride out of range [-1, 15]: " + blockLightOverride);
        }
        if (skyLightOverride < -1 || skyLightOverride > 15) {
            throw new IllegalArgumentException("skyLightOverride out of range [-1, 15]: " + skyLightOverride);
        }
        if (!Float.isFinite(cutoutAlphaThreshold) || cutoutAlphaThreshold > 1.0f) {
            throw new IllegalArgumentException("invalid cutoutAlphaThreshold: " + cutoutAlphaThreshold);
        }
        if (cutoutAlphaThreshold < 0.0f) cutoutAlphaThreshold = -1.0f;
        if (!Float.isFinite(shaderParam0) || !Float.isFinite(shaderParam1)
                || !Float.isFinite(shaderParam2) || !Float.isFinite(shaderParam3)) {
            throw new IllegalArgumentException("non-finite shaderParam");
        }
    }

    /** Convenience 6-argument constructor for tint, UV rect, and emissive with default light/cutout/shader overrides. */
    public InstanceStyle(int argbTint, float uvOffU, float uvOffV,
                         float uvScaleU, float uvScaleV, float emissive) {
        this(argbTint, uvOffU, uvOffV, uvScaleU, uvScaleV, emissive,
                -1, -1, -1.0f, 0.0f, 0.0f, 0.0f, 0.0f);
    }

    public boolean isDefault() {
        return argbTint == 0xFFFFFFFF
                && uvOffU == 0.0f && uvOffV == 0.0f
                && uvScaleU == 1.0f && uvScaleV == 1.0f
                && emissive == 0.0f
                && blockLightOverride < 0 && skyLightOverride < 0
                && cutoutAlphaThreshold < 0.0f
                && shaderParam0 == 0.0f && shaderParam1 == 0.0f
                && shaderParam2 == 0.0f && shaderParam3 == 0.0f;
    }

    public boolean hasTint() {
        return argbTint != 0xFFFFFFFF;
    }

    public boolean isTranslucentTint() {
        return ((argbTint >>> 24) & 0xFF) < 255;
    }

    public boolean hasUvTransform() {
        return uvOffU != 0.0f || uvOffV != 0.0f || uvScaleU != 1.0f || uvScaleV != 1.0f;
    }

    public boolean isEmissive() {
        return emissive > 0.0f;
    }

    public boolean hasLightOverride() {
        return blockLightOverride >= 0 || skyLightOverride >= 0;
    }

    public boolean hasCutoutOverride() {
        return cutoutAlphaThreshold >= 0.0f;
    }

    public float effectiveCutoutThreshold() {
        return cutoutAlphaThreshold >= 0.0f ? cutoutAlphaThreshold : 0.5f;
    }

    public boolean hasShaderParams() {
        return shaderParam0 != 0.0f || shaderParam1 != 0.0f
                || shaderParam2 != 0.0f || shaderParam3 != 0.0f;
    }

    public InstanceStyle withTint(int argb) {
        return argb == argbTint ? this : new InstanceStyle(
                argb, uvOffU, uvOffV, uvScaleU, uvScaleV, emissive,
                blockLightOverride, skyLightOverride, cutoutAlphaThreshold,
                shaderParam0, shaderParam1, shaderParam2, shaderParam3);
    }

    public InstanceStyle withUv(float offU, float offV, float scaleU, float scaleV) {
        return new InstanceStyle(
                argbTint, offU, offV, scaleU, scaleV, emissive,
                blockLightOverride, skyLightOverride, cutoutAlphaThreshold,
                shaderParam0, shaderParam1, shaderParam2, shaderParam3);
    }

    public InstanceStyle withEmissive(float value) {
        return new InstanceStyle(
                argbTint, uvOffU, uvOffV, uvScaleU, uvScaleV, value,
                blockLightOverride, skyLightOverride, cutoutAlphaThreshold,
                shaderParam0, shaderParam1, shaderParam2, shaderParam3);
    }

    public InstanceStyle withLightOverrides(int blockLight, int skyLight) {
        return new InstanceStyle(
                argbTint, uvOffU, uvOffV, uvScaleU, uvScaleV, emissive,
                blockLight, skyLight, cutoutAlphaThreshold,
                shaderParam0, shaderParam1, shaderParam2, shaderParam3);
    }

    public InstanceStyle withCutoutAlphaThreshold(float threshold) {
        return new InstanceStyle(
                argbTint, uvOffU, uvOffV, uvScaleU, uvScaleV, emissive,
                blockLightOverride, skyLightOverride, threshold,
                shaderParam0, shaderParam1, shaderParam2, shaderParam3);
    }

    public InstanceStyle withShaderParams(float p0, float p1, float p2, float p3) {
        return new InstanceStyle(
                argbTint, uvOffU, uvOffV, uvScaleU, uvScaleV, emissive,
                blockLightOverride, skyLightOverride, cutoutAlphaThreshold,
                p0, p1, p2, p3);
    }

    /**
     * Returns the residual runtime style after {@code argbTint} and UV transform have been baked into
     * geometry, preserving emissive, light overrides, cutout threshold, and shader parameters.
     */
    public InstanceStyle withoutTintAndUv() {
        if (emissive == 0.0f && blockLightOverride < 0 && skyLightOverride < 0
                && cutoutAlphaThreshold < 0.0f
                && shaderParam0 == 0.0f && shaderParam1 == 0.0f
                && shaderParam2 == 0.0f && shaderParam3 == 0.0f) {
            return DEFAULT;
        }
        if (argbTint == 0xFFFFFFFF && !hasUvTransform()) {
            return this;
        }
        return new InstanceStyle(
                0xFFFFFFFF, 0.0f, 0.0f, 1.0f, 1.0f, emissive,
                blockLightOverride, skyLightOverride, cutoutAlphaThreshold,
                shaderParam0, shaderParam1, shaderParam2, shaderParam3);
    }

    /** Composes parent ({@code this}) style with a child/part style without rebaking geometry. */
    public InstanceStyle compose(InstanceStyle child) {
        if (child == null || child.isDefault()) return this;
        if (this.isDefault()) return child;
        return new InstanceStyle(
                multiplyArgb(this.argbTint, child.argbTint),
                this.uvOffU + child.uvOffU * this.uvScaleU,
                this.uvOffV + child.uvOffV * this.uvScaleV,
                this.uvScaleU * child.uvScaleU,
                this.uvScaleV * child.uvScaleV,
                Math.max(this.emissive, child.emissive),
                child.blockLightOverride >= 0 ? child.blockLightOverride : this.blockLightOverride,
                child.skyLightOverride >= 0 ? child.skyLightOverride : this.skyLightOverride,
                child.cutoutAlphaThreshold >= 0.0f ? child.cutoutAlphaThreshold : this.cutoutAlphaThreshold,
                child.shaderParam0 != 0.0f ? child.shaderParam0 : this.shaderParam0,
                child.shaderParam1 != 0.0f ? child.shaderParam1 : this.shaderParam1,
                child.shaderParam2 != 0.0f ? child.shaderParam2 : this.shaderParam2,
                child.shaderParam3 != 0.0f ? child.shaderParam3 : this.shaderParam3
        );
    }

    /** Component-wise normalized ARGB channel multiply with exact rounding. */
    public static int multiplyArgb(int a, int b) {
        if (a == 0xFFFFFFFF) return b;
        if (b == 0xFFFFFFFF) return a;
        int aa = (((a >>> 24) & 0xFF) * ((b >>> 24) & 0xFF) + 127) / 255;
        int rr = (((a >>> 16) & 0xFF) * ((b >>> 16) & 0xFF) + 127) / 255;
        int gg = (((a >>> 8) & 0xFF) * ((b >>> 8) & 0xFF) + 127) / 255;
        int bb = ((a & 0xFF) * (b & 0xFF) + 127) / 255;
        return (aa << 24) | (rr << 16) | (gg << 8) | bb;
    }

    /** Writes the compact 64-byte ({@code 4 x vec4 std430}) representation into {@code out}. */
    public void writeStd430(ByteBuffer out) {
        float a = ((argbTint >>> 24) & 0xFF) / 255.0f;
        float r = ((argbTint >>> 16) & 0xFF) / 255.0f;
        float g = ((argbTint >>> 8) & 0xFF) / 255.0f;
        float b = (argbTint & 0xFF) / 255.0f;
        float blk = blockLightOverride >= 0 ? (blockLightOverride / 15.0f) : -1.0f;
        float sky = skyLightOverride >= 0 ? (skyLightOverride / 15.0f) : -1.0f;
        out.putFloat(r).putFloat(g).putFloat(b).putFloat(a);
        out.putFloat(uvOffU).putFloat(uvOffV).putFloat(uvScaleU).putFloat(uvScaleV);
        out.putFloat(emissive).putFloat(blk).putFloat(sky).putFloat(cutoutAlphaThreshold);
        out.putFloat(shaderParam0).putFloat(shaderParam1).putFloat(shaderParam2).putFloat(shaderParam3);
    }

    /** Writes the compact 16-float ({@code 4 x vec4 std430}) representation into {@code out[offset..offset+15]}. */
    public void writeFloats(float[] out, int offset) {
        out[offset]      = ((argbTint >>> 16) & 0xFF) / 255.0f;
        out[offset + 1]  = ((argbTint >>> 8) & 0xFF) / 255.0f;
        out[offset + 2]  = (argbTint & 0xFF) / 255.0f;
        out[offset + 3]  = ((argbTint >>> 24) & 0xFF) / 255.0f;
        out[offset + 4]  = uvOffU;
        out[offset + 5]  = uvOffV;
        out[offset + 6]  = uvScaleU;
        out[offset + 7]  = uvScaleV;
        out[offset + 8]  = emissive;
        out[offset + 9]  = blockLightOverride >= 0 ? (blockLightOverride / 15.0f) : -1.0f;
        out[offset + 10] = skyLightOverride >= 0 ? (skyLightOverride / 15.0f) : -1.0f;
        out[offset + 11] = cutoutAlphaThreshold;
        out[offset + 12] = shaderParam0;
        out[offset + 13] = shaderParam1;
        out[offset + 14] = shaderParam2;
        out[offset + 15] = shaderParam3;
    }
}
