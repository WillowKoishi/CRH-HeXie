package willow.train.hexie.core.paint;

import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Immutable configuration for a placed or saved Free Paint panel (随心涂方块).
 * Geometry is modeled on the 25G carriage panel (1x1 sheet, default thickness 2/16 block)
 * with editable thickness (1..16 sixteenths) and translation along the thickness normal axis.
 */
public record FreePaintConfig(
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
    public static final String NBT_KEY = "FreePaint";
    public static final int DEFAULT_EDGE_COLOR = 0xD8D4C8; // Clean 25G metallic trim tone

    public static final FreePaintConfig DEFAULT = new FreePaintConfig(
            "",
            "",
            PaintResolution.RES_16,
            PaintBackMode.INDEPENDENT,
            PaintLimits.DEFAULT_THICKNESS,
            PaintLimits.DEFAULT_DEPTH_OFFSET,
            DEFAULT_EDGE_COLOR,
            "",
            ""
    );

    public FreePaintConfig {
        frontHash = frontHash != null && PaintLimits.isValidHash(frontHash) ? frontHash : "";
        backHash = backHash != null && PaintLimits.isValidHash(backHash) ? backHash : "";
        resolution = resolution != null ? resolution : PaintResolution.RES_16;
        backMode = backMode != null ? backMode : PaintBackMode.INDEPENDENT;
        thickness = PaintLimits.clampThickness(thickness);
        depthOffset = PaintLimits.clampDepthOffset(depthOffset);
        edgeColorRgb = edgeColorRgb & 0xFFFFFF;
        presetId = presetId != null ? presetId.trim() : "";
        presetName = PaintLimits.sanitizePresetName(presetName);
    }

    public boolean hasFrontTexture() {
        return !frontHash.isEmpty();
    }

    public boolean hasBackTexture() {
        return !backHash.isEmpty();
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
     * Returns [min, max] coordinates along the panel's local front-facing normal axis in [0..1] (clamped to [-0.5..1.5]
     * when translated along thickness so VoxelShape and rendering always agree).
     * At default thickness=2, depthOffset=0: slab occupies [0/16 .. 2/16] from the anchored back edge (matching 25G panel).
     */
    public float minAlongNormal() {
        float thick = thickness / 16.0f;
        float offset = depthOffset / 16.0f;
        // Anchor near the outer face like carriage25g_panel_bottom (0..2/16) plus user depthOffset
        float min = offset;
        float max = min + thick;
        if (min < 0.0f) {
            min = 0.0f;
        } else if (max > 1.0f) {
            min = Math.max(0.0f, 1.0f - thick);
        }
        return min;
    }

    public float maxAlongNormal() {
        return Math.min(1.0f, minAlongNormal() + thickness / 16.0f);
    }

    public FreePaintConfig withFrontHash(String hash) {
        return new FreePaintConfig(hash, backHash, resolution, backMode, thickness, depthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withBackHash(String hash) {
        return new FreePaintConfig(frontHash, hash, resolution, backMode, thickness, depthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withResolution(PaintResolution res) {
        return new FreePaintConfig(frontHash, backHash, res, backMode, thickness, depthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withBackMode(PaintBackMode mode) {
        return new FreePaintConfig(frontHash, backHash, resolution, mode, thickness, depthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withGeometry(int newThickness, int newDepthOffset) {
        return new FreePaintConfig(frontHash, backHash, resolution, backMode, newThickness, newDepthOffset, edgeColorRgb, presetId, presetName);
    }

    public FreePaintConfig withEdgeColor(int rgb) {
        return new FreePaintConfig(frontHash, backHash, resolution, backMode, thickness, depthOffset, rgb, presetId, presetName);
    }

    public FreePaintConfig withPreset(String id, String name) {
        return new FreePaintConfig(frontHash, backHash, resolution, backMode, thickness, depthOffset, edgeColorRgb, id, name);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        if (!frontHash.isEmpty()) tag.putString("FrontHash", frontHash);
        if (!backHash.isEmpty()) tag.putString("BackHash", backHash);
        tag.putInt("Res", resolution.size());
        tag.putString("BackMode", backMode.name());
        tag.putInt("Thickness", thickness);
        tag.putInt("DepthOffset", depthOffset);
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
        int thick = src.contains("Thickness") ? src.getInt("Thickness") : PaintLimits.DEFAULT_THICKNESS;
        int offset = src.contains("DepthOffset") ? src.getInt("DepthOffset") : PaintLimits.DEFAULT_DEPTH_OFFSET;
        int edge = src.contains("EdgeColor") ? src.getInt("EdgeColor") : DEFAULT_EDGE_COLOR;
        String pid = src.getString("PresetId");
        String pname = src.getString("PresetName");
        return new FreePaintConfig(front, back, PaintResolution.fromSize(res), mode, thick, offset, edge, pid, pname);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(frontHash, 64);
        buf.writeUtf(backHash, 64);
        buf.writeVarInt(resolution.size());
        buf.writeEnum(backMode);
        buf.writeVarInt(thickness);
        buf.writeVarInt(depthOffset);
        buf.writeInt(edgeColorRgb);
        buf.writeUtf(presetId, 64);
        buf.writeUtf(presetName, PaintLimits.MAX_PRESET_NAME_LENGTH);
    }

    public static FreePaintConfig decode(FriendlyByteBuf buf) {
        String front = buf.readUtf(64);
        String back = buf.readUtf(64);
        int res = buf.readVarInt();
        PaintBackMode mode = buf.readEnum(PaintBackMode.class);
        int thick = buf.readVarInt();
        int offset = buf.readVarInt();
        int edge = buf.readInt();
        String pid = buf.readUtf(64);
        String pname = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        return new FreePaintConfig(front, back, PaintResolution.fromSize(res), mode, thick, offset, edge, pid, pname);
    }

    /** Fast deterministic content hash for mesh & chunk signatures. */
    public long renderSignature() {
        long h = 17L;
        h = h * 31L + Objects.hashCode(frontHash);
        h = h * 31L + Objects.hashCode(backHash);
        h = h * 31L + resolution.ordinal();
        h = h * 31L + backMode.ordinal();
        h = h * 31L + thickness;
        h = h * 31L + depthOffset;
        h = h * 31L + edgeColorRgb;
        return h;
    }
}
