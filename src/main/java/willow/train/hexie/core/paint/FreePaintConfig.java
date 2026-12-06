package willow.train.hexie.core.paint;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Immutable configuration for a placed or saved Free Paint panel (随心涂方块).
 * Geometry is modeled on the 25G carriage panel (1x1 sheet, default thickness 2/16 block)
 * with editable thickness (1..16 sixteenths), translation along the thickness normal axis,
 * and optional custom textures on all 6 faces (FRONT, BACK, TOP, BOTTOM, LEFT, RIGHT).
 */
public record FreePaintConfig(
        String frontHash,
        String backHash,
        PaintResolution resolution,
        PaintBackMode backMode,
        PaintSideMode sideMode,
        String topHash,
        String bottomHash,
        String leftHash,
        String rightHash,
        float thickness,
        float depthOffset,
        int edgeColorRgb,
        String presetId,
        String presetName
) {
    public static final String NBT_KEY = "FreePaint";
    public static final int DEFAULT_EDGE_COLOR = 0xD8D4C8; // Clean 25G metallic trim tone

    public static final FreePaintConfig DEFAULT = new FreePaintConfig(
            "",
            "",
            PaintResolution.RES_16,
            PaintBackMode.INDEPENDENT,
            PaintSideMode.AUTO_EDGE,
            "", "", "", "",
            PaintLimits.DEFAULT_THICKNESS,
            PaintLimits.DEFAULT_DEPTH_OFFSET,
            DEFAULT_EDGE_COLOR,
            "",
            ""
    );

    public FreePaintConfig {
        frontHash = validOrEmpty(frontHash);
        backHash = validOrEmpty(backHash);
        resolution = resolution != null ? resolution : PaintResolution.RES_16;
        backMode = backMode != null ? backMode : PaintBackMode.INDEPENDENT;
        sideMode = sideMode != null ? sideMode : PaintSideMode.AUTO_EDGE;
        topHash = validOrEmpty(topHash);
        bottomHash = validOrEmpty(bottomHash);
        leftHash = validOrEmpty(leftHash);
        rightHash = validOrEmpty(rightHash);
        thickness = PaintLimits.clampThickness(thickness);
        depthOffset = PaintLimits.clampDepthOffset(depthOffset);
        edgeColorRgb = edgeColorRgb & 0xFFFFFF;
        presetId = presetId != null ? presetId.trim() : "";
        presetName = PaintLimits.sanitizePresetName(presetName);
    }

    /** Backwards-compatible 9-arg constructor (defaults sideMode to AUTO_EDGE). */
    public FreePaintConfig(
            String frontHash,
            String backHash,
            PaintResolution resolution,
            PaintBackMode backMode,
            int thickness,
            int depthOffset,
            int edgeColorRgb,
            String presetId,
            String presetName
    ) {
        this(frontHash, backHash, resolution, backMode, PaintSideMode.AUTO_EDGE,
                "", "", "", "", thickness, depthOffset, edgeColorRgb, presetId, presetName);
    }

    private static String validOrEmpty(String hash) {
        return hash != null && PaintLimits.isValidHash(hash) ? hash : "";
    }

    public boolean hasFrontTexture() {
        return !frontHash.isEmpty();
    }

    public boolean hasBackTexture() {
        return !backHash.isEmpty();
    }

    public boolean hasAnyTexture() {
        return !allReferencedHashes().isEmpty();
    }

    /**
     * Effective hash used on the back face, or empty string if the built-in 25G panel back texture should be used.
     */
    public String effectiveBackHash() {
        return switch (backMode) {
            case INDEPENDENT -> backHash;
            case MIRROR_FRONT -> frontHash;
            case DEFAULT_25G_BACK -> "";
        };
    }

    /**
     * Effective texture hash for any of the 6 local faces, or empty string if default/solid fallback should be used.
     */
    public String effectiveHash(PaintFace face) {
        if (face == null) return "";
        return switch (face) {
            case FRONT -> frontHash;
            case BACK -> effectiveBackHash();
            case TOP -> sideMode == PaintSideMode.AUTO_EDGE ? "" : topHash;
            case BOTTOM -> switch (sideMode) {
                case AUTO_EDGE -> "";
                case UNIFIED_SIDE -> topHash;
                case INDEPENDENT_SIDES -> bottomHash;
            };
            case LEFT -> switch (sideMode) {
                case AUTO_EDGE -> "";
                case UNIFIED_SIDE -> topHash;
                case INDEPENDENT_SIDES -> leftHash;
            };
            case RIGHT -> switch (sideMode) {
                case AUTO_EDGE -> "";
                case UNIFIED_SIDE -> topHash;
                case INDEPENDENT_SIDES -> rightHash;
            };
        };
    }

    /**
     * Raw stored hash for a specific face slot (ignoring mode redirection).
     */
    public String rawHash(PaintFace face) {
        return switch (face) {
            case FRONT -> frontHash;
            case BACK -> backHash;
            case TOP -> topHash;
            case BOTTOM -> bottomHash;
            case LEFT -> leftHash;
            case RIGHT -> rightHash;
        };
    }

    /**
     * Returns the deduplicated set of all valid SHA-256 hashes referenced by this config across all 6 faces.
     */
    public Set<String> allReferencedHashes() {
        Set<String> set = new LinkedHashSet<>(6);
        if (!frontHash.isEmpty()) set.add(frontHash);
        if (!backHash.isEmpty()) set.add(backHash);
        if (!topHash.isEmpty()) set.add(topHash);
        if (!bottomHash.isEmpty()) set.add(bottomHash);
        if (!leftHash.isEmpty()) set.add(leftHash);
        if (!rightHash.isEmpty()) set.add(rightHash);
        return set;
    }

    /**
     * Returns [min, max] coordinates along the panel's local front-facing normal axis.
     * At default thickness=2, depthOffset=0: slab occupies [0/16 .. 2/16] (matching 25G panel).
     * Negative depthOffset translates backward past 0 (down to -8/16); positive depthOffset translates
     * forward up to flush with the +1.0 front boundary of the unit block.
     */
    public float minAlongNormal() {
        float thick = thickness / 16.0f;
        float offset = depthOffset / 16.0f;
        float maxAllowedMin = Math.max(0.0f, 1.0f - thick);
        return Math.min(offset, maxAllowedMin);
    }

    public float maxAlongNormal() {
        return minAlongNormal() + thickness / 16.0f;
    }

    public FreePaintConfig withFrontHash(String hash) {
        return new FreePaintConfig(hash, backHash, resolution, backMode, sideMode,
                topHash, bottomHash, leftHash, rightHash, thickness, depthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withBackHash(String hash) {
        return new FreePaintConfig(frontHash, hash, resolution, backMode, sideMode,
                topHash, bottomHash, leftHash, rightHash, thickness, depthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withFaceHash(PaintFace face, String hash) {
        return switch (face) {
            case FRONT -> withFrontHash(hash);
            case BACK -> withBackHash(hash);
            case TOP -> new FreePaintConfig(frontHash, backHash, resolution, backMode, sideMode,
                    hash, bottomHash, leftHash, rightHash, thickness, depthOffset, edgeColorRgb, presetId, presetName);
            case BOTTOM -> new FreePaintConfig(frontHash, backHash, resolution, backMode, sideMode,
                    topHash, hash, leftHash, rightHash, thickness, depthOffset, edgeColorRgb, presetId, presetName);
            case LEFT -> new FreePaintConfig(frontHash, backHash, resolution, backMode, sideMode,
                    topHash, bottomHash, hash, rightHash, thickness, depthOffset, edgeColorRgb, presetId, presetName);
            case RIGHT -> new FreePaintConfig(frontHash, backHash, resolution, backMode, sideMode,
                    topHash, bottomHash, leftHash, hash, thickness, depthOffset, edgeColorRgb, presetId, presetName);
        };
    }

    public FreePaintConfig withResolution(PaintResolution res) {
        return new FreePaintConfig(frontHash, backHash, res, backMode, sideMode,
                topHash, bottomHash, leftHash, rightHash, thickness, depthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withBackMode(PaintBackMode mode) {
        return new FreePaintConfig(frontHash, backHash, resolution, mode, sideMode,
                topHash, bottomHash, leftHash, rightHash, thickness, depthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withSideMode(PaintSideMode mode) {
        return new FreePaintConfig(frontHash, backHash, resolution, backMode, mode,
                topHash, bottomHash, leftHash, rightHash, thickness, depthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withGeometry(float newThickness, float newDepthOffset) {
        return new FreePaintConfig(frontHash, backHash, resolution, backMode, sideMode,
                topHash, bottomHash, leftHash, rightHash, newThickness, newDepthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withEdgeColor(int rgb) {
        return new FreePaintConfig(frontHash, backHash, resolution, backMode, sideMode,
                topHash, bottomHash, leftHash, rightHash, thickness, depthOffset, rgb, presetId, presetName);
    }

    public FreePaintConfig withPreset(String id, String name) {
        return new FreePaintConfig(frontHash, backHash, resolution, backMode, sideMode,
                topHash, bottomHash, leftHash, rightHash, thickness, depthOffset, edgeColorRgb, id, name);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        if (!frontHash.isEmpty()) tag.putString("FrontHash", frontHash);
        if (!backHash.isEmpty()) tag.putString("BackHash", backHash);
        tag.putInt("Res", resolution.size());
        tag.putString("BackMode", backMode.name());
        if (sideMode != PaintSideMode.AUTO_EDGE) tag.putString("SideMode", sideMode.name());
        if (!topHash.isEmpty()) tag.putString("TopHash", topHash);
        if (!bottomHash.isEmpty()) tag.putString("BottomHash", bottomHash);
        if (!leftHash.isEmpty()) tag.putString("LeftHash", leftHash);
        if (!rightHash.isEmpty()) tag.putString("RightHash", rightHash);
        tag.putFloat("Thickness", thickness);
        tag.putFloat("DepthOffset", depthOffset);
        tag.putInt("EdgeColor", edgeColorRgb);
        if (!presetId.isEmpty()) tag.putString("PresetId", presetId);
        if (!presetName.isEmpty()) tag.putString("PresetName", presetName);
        return tag;
    }

    public static FreePaintConfig readNbt(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return DEFAULT;
        CompoundTag src = tag.contains(NBT_KEY, CompoundTag.TAG_COMPOUND) ? tag.getCompound(NBT_KEY) : tag;
        if (src.isEmpty()) return DEFAULT;
        String front = src.getString("FrontHash");
        String back = src.getString("BackHash");
        int res = src.contains("Res") ? src.getInt("Res") : 16;
        PaintBackMode mode = PaintBackMode.byName(src.getString("BackMode"));
        PaintSideMode sMode = PaintSideMode.byName(src.getString("SideMode"));
        String top = src.getString("TopHash");
        String bottom = src.getString("BottomHash");
        String left = src.getString("LeftHash");
        String right = src.getString("RightHash");
        float thick = src.contains("Thickness") ? src.getFloat("Thickness") : PaintLimits.DEFAULT_THICKNESS;
        float offset = src.contains("DepthOffset") ? src.getFloat("DepthOffset") : PaintLimits.DEFAULT_DEPTH_OFFSET;
        int edge = src.contains("EdgeColor") ? src.getInt("EdgeColor") : DEFAULT_EDGE_COLOR;
        String pid = src.getString("PresetId");
        String pname = src.getString("PresetName");
        return new FreePaintConfig(front, back, PaintResolution.fromSize(res), mode, sMode,
                top, bottom, left, right, thick, offset, edge, pid, pname);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(frontHash, 64);
        buf.writeUtf(backHash, 64);
        buf.writeVarInt(resolution.size());
        buf.writeEnum(backMode);
        buf.writeEnum(sideMode);
        buf.writeUtf(topHash, 64);
        buf.writeUtf(bottomHash, 64);
        buf.writeUtf(leftHash, 64);
        buf.writeUtf(rightHash, 64);
        buf.writeFloat(thickness);
        buf.writeFloat(depthOffset);
        buf.writeInt(edgeColorRgb);
        buf.writeUtf(presetId, 64);
        buf.writeUtf(presetName, PaintLimits.MAX_PRESET_NAME_LENGTH);
    }

    public static FreePaintConfig decode(FriendlyByteBuf buf) {
        String front = buf.readUtf(64);
        String back = buf.readUtf(64);
        int res = buf.readVarInt();
        PaintBackMode mode = buf.readEnum(PaintBackMode.class);
        PaintSideMode sMode = buf.readEnum(PaintSideMode.class);
        String top = buf.readUtf(64);
        String bottom = buf.readUtf(64);
        String left = buf.readUtf(64);
        String right = buf.readUtf(64);
        float thick = buf.readFloat();
        float offset = buf.readFloat();
        int edge = buf.readInt();
        String pid = buf.readUtf(64);
        String pname = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        return new FreePaintConfig(front, back, PaintResolution.fromSize(res), mode, sMode,
                top, bottom, left, right, thick, offset, edge, pid, pname);
    }

    /** Fast deterministic content hash for mesh & chunk signatures. */
    public long renderSignature() {
        long h = 17L;
        h = h * 31L + Objects.hashCode(frontHash);
        h = h * 31L + Objects.hashCode(backHash);
        h = h * 31L + resolution.ordinal();
        h = h * 31L + backMode.ordinal();
        h = h * 31L + sideMode.ordinal();
        h = h * 31L + Objects.hashCode(topHash);
        h = h * 31L + Objects.hashCode(bottomHash);
        h = h * 31L + Objects.hashCode(leftHash);
        h = h * 31L + Objects.hashCode(rightHash);
        h = h * 31L + Math.round(thickness * 10.0f);
        h = h * 31L + Math.round(depthOffset * 10.0f);
        h = h * 31L + edgeColorRgb;
        return h;
    }
}
