package willow.train.hexie.core.paint;

import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Immutable configuration for a Free Paint Omni Block (随心涂·万象方块):
 * a 6-face customizable cuboid with arbitrary size (1..32 sixteenths per axis),
 * arbitrary 3-axis offset (-16..+16 sixteenths per axis), dual UV modes (PIXEL_LOCK / STRETCH_FIT),
 * face linking modes, and optional no-collision decorative mode.
 */
public record FreePaintOmniConfig(
        String frontHash,
        String backHash,
        String topHash,
        String bottomHash,
        String leftHash,
        String rightHash,
        PaintResolution resolution,
        float sizeX,
        float sizeY,
        float sizeZ,
        float offsetX,
        float offsetY,
        float offsetZ,
        OmniUvMode uvMode,
        OmniFaceMode faceMode,
        boolean noCollision,
        int edgeColorRgb,
        String presetId,
        String presetName
) {
    public static final String NBT_KEY = "FreePaintOmni";
    public static final float MIN_SIZE = 1.0f;
    public static final float MAX_SIZE = 32.0f;
    public static final float DEFAULT_SIZE = 16.0f;
    public static final float MIN_OFFSET = -16.0f;
    public static final float MAX_OFFSET = 16.0f;
    public static final float DEFAULT_OFFSET = 0.0f;
    public static final int DEFAULT_EDGE_COLOR = 0xD2D6DC;

    public static final FreePaintOmniConfig DEFAULT = new FreePaintOmniConfig(
            "", "", "", "", "", "",
            PaintResolution.RES_16,
            DEFAULT_SIZE, DEFAULT_SIZE, DEFAULT_SIZE,
            DEFAULT_OFFSET, DEFAULT_OFFSET, DEFAULT_OFFSET,
            OmniUvMode.PIXEL_LOCK,
            OmniFaceMode.INDEPENDENT_6,
            false,
            DEFAULT_EDGE_COLOR,
            "",
            ""
    );

    public FreePaintOmniConfig {
        frontHash = validOrEmpty(frontHash);
        backHash = validOrEmpty(backHash);
        topHash = validOrEmpty(topHash);
        bottomHash = validOrEmpty(bottomHash);
        leftHash = validOrEmpty(leftHash);
        rightHash = validOrEmpty(rightHash);
        resolution = resolution != null ? resolution : PaintResolution.RES_16;
        sizeX = clampSize(sizeX);
        sizeY = clampSize(sizeY);
        sizeZ = clampSize(sizeZ);
        offsetX = clampOffset(offsetX);
        offsetY = clampOffset(offsetY);
        offsetZ = clampOffset(offsetZ);
        uvMode = uvMode != null ? uvMode : OmniUvMode.PIXEL_LOCK;
        faceMode = faceMode != null ? faceMode : OmniFaceMode.INDEPENDENT_6;
        edgeColorRgb = edgeColorRgb & 0xFFFFFF;
        presetId = presetId != null ? presetId.trim() : "";
        presetName = PaintLimits.sanitizePresetName(presetName);
    }

    public static float clampSize(float v) {
        return PaintLimits.quantizeTenth(Math.max(MIN_SIZE, Math.min(MAX_SIZE, v)));
    }

    public static float clampOffset(float v) {
        return PaintLimits.quantizeTenth(Math.max(MIN_OFFSET, Math.min(MAX_OFFSET, v)));
    }

    private static String validOrEmpty(String hash) {
        return hash != null && PaintLimits.isValidHash(hash) ? hash : "";
    }

    public String rawHash(PaintFace face) {
        if (face == null) return "";
        return switch (face) {
            case FRONT -> frontHash;
            case BACK -> backHash;
            case TOP -> topHash;
            case BOTTOM -> bottomHash;
            case LEFT -> leftHash;
            case RIGHT -> rightHash;
        };
    }

    /** Effective SHA-256 hash rendered on {@code face} after applying {@link #faceMode()}. */
    public String effectiveHash(PaintFace face) {
        PaintFace slot = faceMode.storageFace(face);
        return rawHash(slot);
    }

    public Map<PaintFace, String> faceHashesMap() {
        EnumMap<PaintFace, String> map = new EnumMap<>(PaintFace.class);
        for (PaintFace f : PaintFace.values()) {
            String h = rawHash(f);
            if (!h.isEmpty()) map.put(f, h);
        }
        return map;
    }

    public Set<String> allReferencedHashes() {
        Set<String> set = new LinkedHashSet<>(6);
        for (PaintFace f : PaintFace.values()) {
            String h = effectiveHash(f);
            if (!h.isEmpty()) set.add(h);
        }
        return set;
    }

    public boolean hasAnyTexture() {
        return !allReferencedHashes().isEmpty();
    }

    public FreePaintOmniConfig withPreset(String nextId, String nextName) {
        return new FreePaintOmniConfig(
                frontHash, backHash, topHash, bottomHash, leftHash, rightHash,
                resolution, sizeX, sizeY, sizeZ, offsetX, offsetY, offsetZ,
                uvMode, faceMode, noCollision, edgeColorRgb, nextId, nextName);
    }

    public FreePaintOmniConfig withGeometry(float sx, float sy, float sz, float ox, float oy, float oz) {
        return new FreePaintOmniConfig(
                frontHash, backHash, topHash, bottomHash, leftHash, rightHash,
                resolution, sx, sy, sz, ox, oy, oz,
                uvMode, faceMode, noCollision, edgeColorRgb, presetId, presetName);
    }

    /** Stable 64-bit signature for HexieRenderEngine / contraption dirty detection. */
    public long renderSignature() {
        long h = 17L;
        for (PaintFace f : PaintFace.values()) {
            h = h * 31L + effectiveHash(f).hashCode();
        }
        h = h * 31L + resolution.size();
        h = h * 31L + Math.round(sizeX * 10.0f);
        h = h * 31L + Math.round(sizeY * 10.0f);
        h = h * 31L + Math.round(sizeZ * 10.0f);
        h = h * 31L + (Math.round(offsetX * 10.0f) + 320);
        h = h * 31L + (Math.round(offsetY * 10.0f) + 320);
        h = h * 31L + (Math.round(offsetZ * 10.0f) + 320);
        h = h * 31L + uvMode.id();
        h = h * 31L + faceMode.id();
        h = h * 31L + (noCollision ? 1 : 0);
        h = h * 31L + edgeColorRgb;
        return h;
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        if (!frontHash.isEmpty()) tag.putString("FrontHash", frontHash);
        if (!backHash.isEmpty()) tag.putString("BackHash", backHash);
        if (!topHash.isEmpty()) tag.putString("TopHash", topHash);
        if (!bottomHash.isEmpty()) tag.putString("BottomHash", bottomHash);
        if (!leftHash.isEmpty()) tag.putString("LeftHash", leftHash);
        if (!rightHash.isEmpty()) tag.putString("RightHash", rightHash);
        tag.putInt("Resolution", resolution.size());
        tag.putFloat("SizeX", sizeX);
        tag.putFloat("SizeY", sizeY);
        tag.putFloat("SizeZ", sizeZ);
        tag.putFloat("OffsetX", offsetX);
        tag.putFloat("OffsetY", offsetY);
        tag.putFloat("OffsetZ", offsetZ);
        tag.putString("UvMode", uvMode.serializedName());
        tag.putString("FaceMode", faceMode.serializedName());
        if (noCollision) tag.putBoolean("NoCollision", true);
        tag.putInt("EdgeColor", edgeColorRgb);
        if (!presetId.isEmpty()) tag.putString("PresetId", presetId);
        if (!presetName.isEmpty()) tag.putString("PresetName", presetName);
        return tag;
    }

    public void writeIntoParent(CompoundTag parent) {
        parent.put(NBT_KEY, writeNbt());
    }

    public static FreePaintOmniConfig readNbt(CompoundTag parentOrSelf) {
        if (parentOrSelf == null) return DEFAULT;
        CompoundTag tag = parentOrSelf.contains(NBT_KEY, CompoundTag.TAG_COMPOUND)
                ? parentOrSelf.getCompound(NBT_KEY)
                : parentOrSelf;
        if (tag.isEmpty()) return DEFAULT;
        float sx = tag.contains("SizeX") ? tag.getFloat("SizeX") : DEFAULT_SIZE;
        float sy = tag.contains("SizeY") ? tag.getFloat("SizeY") : DEFAULT_SIZE;
        float sz = tag.contains("SizeZ") ? tag.getFloat("SizeZ") : DEFAULT_SIZE;
        float ox = tag.contains("OffsetX") ? tag.getFloat("OffsetX") : DEFAULT_OFFSET;
        float oy = tag.contains("OffsetY") ? tag.getFloat("OffsetY") : DEFAULT_OFFSET;
        float oz = tag.contains("OffsetZ") ? tag.getFloat("OffsetZ") : DEFAULT_OFFSET;
        int edge = tag.contains("EdgeColor") ? tag.getInt("EdgeColor") : DEFAULT_EDGE_COLOR;
        return new FreePaintOmniConfig(
                tag.getString("FrontHash"),
                tag.getString("BackHash"),
                tag.getString("TopHash"),
                tag.getString("BottomHash"),
                tag.getString("LeftHash"),
                tag.getString("RightHash"),
                PaintResolution.fromSize(tag.contains("Resolution") ? tag.getInt("Resolution") : 16),
                sx, sy, sz, ox, oy, oz,
                OmniUvMode.fromName(tag.getString("UvMode")),
                OmniFaceMode.fromName(tag.getString("FaceMode")),
                tag.getBoolean("NoCollision"),
                edge,
                tag.getString("PresetId"),
                tag.getString("PresetName")
        );
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(frontHash, 64);
        buf.writeUtf(backHash, 64);
        buf.writeUtf(topHash, 64);
        buf.writeUtf(bottomHash, 64);
        buf.writeUtf(leftHash, 64);
        buf.writeUtf(rightHash, 64);
        buf.writeByte(resolution.size());
        buf.writeFloat(sizeX);
        buf.writeFloat(sizeY);
        buf.writeFloat(sizeZ);
        buf.writeFloat(offsetX);
        buf.writeFloat(offsetY);
        buf.writeFloat(offsetZ);
        buf.writeByte(uvMode.id());
        buf.writeByte(faceMode.id());
        buf.writeBoolean(noCollision);
        buf.writeInt(edgeColorRgb);
        buf.writeUtf(presetId, 64);
        buf.writeUtf(presetName, PaintLimits.MAX_PRESET_NAME_LENGTH);
    }

    public static FreePaintOmniConfig decode(FriendlyByteBuf buf) {
        String fh = buf.readUtf(64);
        String bh = buf.readUtf(64);
        String th = buf.readUtf(64);
        String bth = buf.readUtf(64);
        String lh = buf.readUtf(64);
        String rh = buf.readUtf(64);
        PaintResolution res = PaintResolution.fromSize(buf.readByte());
        float sx = buf.readFloat();
        float sy = buf.readFloat();
        float sz = buf.readFloat();
        float ox = buf.readFloat();
        float oy = buf.readFloat();
        float oz = buf.readFloat();
        OmniUvMode uv = OmniUvMode.fromId(buf.readByte());
        OmniFaceMode fm = OmniFaceMode.fromId(buf.readByte());
        boolean noCol = buf.readBoolean();
        int edge = buf.readInt();
        String pid = buf.readUtf(64);
        String pname = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        return new FreePaintOmniConfig(
                fh, bh, th, bth, lh, rh,
                res, sx, sy, sz, ox, oy, oz,
                uv, fm, noCol, edge, pid, pname);
    }

    /** Generates a clean default procedural neutral-grid metallic cube canvas for unpainted omni faces. */
    public static int[] generateDefaultPixels(PaintFace face, int resSize) {
        int[] out = new int[resSize * resSize];
        int step = Math.max(1, resSize / 16);
        int base = switch (face) {
            case TOP -> 0xFFE4E7EC;
            case BOTTOM -> 0xFFC5CBD4;
            case FRONT -> 0xFFDDE2E8;
            case BACK -> 0xFFD4DAE2;
            case LEFT, RIGHT -> 0xFFD8DEE6;
        };
        int border = 0xFFB8C1CE;
        int grid = 0xFFCED5DF;
        for (int y = 0; y < resSize; y++) {
            for (int x = 0; x < resSize; x++) {
                boolean isEdge = x < step || y < step || x >= resSize - step || y >= resSize - step;
                boolean isGrid = ((x / step) + (y / step)) % 2 == 0;
                out[y * resSize + x] = isEdge ? border : (isGrid ? base : grid);
            }
        }
        return out;
    }

    /** Samples an average non-transparent color from face pixels for preset/item icon tinting. */
    public static int computeAverageEdgeColor(int[] argbPixels) {
        if (argbPixels == null || argbPixels.length == 0) return DEFAULT_EDGE_COLOR;
        long r = 0, g = 0, b = 0, count = 0;
        for (int c : argbPixels) {
            if (((c >>> 24) & 0xFF) < 32) continue;
            r += (c >>> 16) & 0xFF;
            g += (c >>> 8) & 0xFF;
            b += c & 0xFF;
            count++;
        }
        if (count == 0) return DEFAULT_EDGE_COLOR;
        return (((int) (r / count) & 0xFF) << 16)
                | (((int) (g / count) & 0xFF) << 8)
                | ((int) (b / count) & 0xFF);
    }
}
