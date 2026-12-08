package willow.train.hexie.base.space.payload;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData.LocalFace;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData.Resolution;

/**
 * Pure-Java SSOT payload for {@code free_paint_omni} (随心涂·万象方块):
 * 6 facing-local face texture hashes, resolution, 3-axis cuboid size (1..32 sixteenths, 0.1 steps),
 * 3-axis offset (-16..+16 sixteenths, 0.1 steps), UV mode, face-link mode, no-collision flag,
 * edge trim color, and preset metadata.
 */
public record FreePaintOmniCellData(
        String frontHash,
        String backHash,
        String topHash,
        String bottomHash,
        String leftHash,
        String rightHash,
        Resolution resolution,
        float sizeX,
        float sizeY,
        float sizeZ,
        float offsetX,
        float offsetY,
        float offsetZ,
        UvMode uvMode,
        FaceMode faceMode,
        boolean noCollision,
        int edgeColorRgb,
        String presetId,
        String presetName
) implements CellPayload {

    public static final float MIN_SIZE = 1.0f;
    public static final float MAX_SIZE = 32.0f;
    public static final float DEFAULT_SIZE = 16.0f;
    public static final float MIN_OFFSET = -16.0f;
    public static final float MAX_OFFSET = 16.0f;
    public static final float DEFAULT_OFFSET = 0.0f;
    public static final int DEFAULT_EDGE_COLOR = 0xD2D6DC;

    public static final FreePaintOmniCellData DEFAULT = new FreePaintOmniCellData(
            "", "", "", "", "", "",
            Resolution.RES_16,
            DEFAULT_SIZE, DEFAULT_SIZE, DEFAULT_SIZE,
            DEFAULT_OFFSET, DEFAULT_OFFSET, DEFAULT_OFFSET,
            UvMode.PIXEL_LOCK, FaceMode.INDEPENDENT_6, false,
            DEFAULT_EDGE_COLOR, "", "");

    public enum UvMode {
        PIXEL_LOCK(0, "pixel_lock"),
        STRETCH_FIT(1, "stretch_fit");

        private final int id;
        private final String serializedName;

        UvMode(int id, String serializedName) {
            this.id = id;
            this.serializedName = serializedName;
        }

        public int id() { return id; }
        public String serializedName() { return serializedName; }

        public static UvMode fromId(int id) {
            return id == 1 ? STRETCH_FIT : PIXEL_LOCK;
        }

        public static UvMode fromName(String name) {
            if ("stretch_fit".equalsIgnoreCase(name) || "stretch".equalsIgnoreCase(name)) return STRETCH_FIT;
            return PIXEL_LOCK;
        }
    }

    public enum FaceMode {
        INDEPENDENT_6(0, "independent_6"),
        ALL_SAME(1, "all_same"),
        TOP_BOTTOM_SIDES(2, "top_bottom_sides");

        private final int id;
        private final String serializedName;

        FaceMode(int id, String serializedName) {
            this.id = id;
            this.serializedName = serializedName;
        }

        public int id() { return id; }
        public String serializedName() { return serializedName; }

        public LocalFace storageFace(LocalFace face) {
            if (face == null) return LocalFace.FRONT;
            return switch (this) {
                case INDEPENDENT_6 -> face;
                case ALL_SAME -> LocalFace.FRONT;
                case TOP_BOTTOM_SIDES -> (face == LocalFace.TOP || face == LocalFace.BOTTOM) ? face : LocalFace.FRONT;
            };
        }

        public static FaceMode fromId(int id) {
            return switch (id) {
                case 1 -> ALL_SAME;
                case 2 -> TOP_BOTTOM_SIDES;
                default -> INDEPENDENT_6;
            };
        }

        public static FaceMode fromName(String name) {
            if ("all_same".equalsIgnoreCase(name)) return ALL_SAME;
            if ("top_bottom_sides".equalsIgnoreCase(name)) return TOP_BOTTOM_SIDES;
            return INDEPENDENT_6;
        }
    }

    public FreePaintOmniCellData {
        frontHash = PayloadUtil.validSha256OrEmpty(frontHash);
        backHash = PayloadUtil.validSha256OrEmpty(backHash);
        topHash = PayloadUtil.validSha256OrEmpty(topHash);
        bottomHash = PayloadUtil.validSha256OrEmpty(bottomHash);
        leftHash = PayloadUtil.validSha256OrEmpty(leftHash);
        rightHash = PayloadUtil.validSha256OrEmpty(rightHash);
        resolution = resolution == null ? Resolution.RES_16 : resolution;
        sizeX = clampSize(sizeX);
        sizeY = clampSize(sizeY);
        sizeZ = clampSize(sizeZ);
        offsetX = clampOffset(offsetX);
        offsetY = clampOffset(offsetY);
        offsetZ = clampOffset(offsetZ);
        uvMode = uvMode == null ? UvMode.PIXEL_LOCK : uvMode;
        faceMode = faceMode == null ? FaceMode.INDEPENDENT_6 : faceMode;
        edgeColorRgb = edgeColorRgb & 0xFFFFFF;
        presetId = FreePaintPanelCellData.sanitizePresetId(presetId);
        presetName = FreePaintPanelCellData.sanitizePresetName(presetName);
    }

    public static float clampSize(float v) {
        return FreePaintPanelCellData.quantizeTenth(MathClamp.clamp(v, MIN_SIZE, MAX_SIZE));
    }

    public static float clampOffset(float v) {
        return FreePaintPanelCellData.quantizeTenth(MathClamp.clamp(v, MIN_OFFSET, MAX_OFFSET));
    }

    public String rawHash(LocalFace face) {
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

    public String effectiveHash(LocalFace face) {
        return rawHash(faceMode.storageFace(face));
    }

    public boolean hasAnyTexture() {
        for (LocalFace f : LocalFace.values()) {
            if (!effectiveHash(f).isEmpty()) return true;
        }
        return false;
    }

    @Override
    public Set<AssetHash> referencedAssets() {
        Set<AssetHash> out = new LinkedHashSet<>(6);
        for (LocalFace f : LocalFace.values()) {
            String hex = effectiveHash(f);
            if (!hex.isEmpty() && AssetHash.isValidHex(hex)) {
                out.add(new AssetHash(hex));
            }
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    @Override
    public int typeTag() {
        return TAG_FREE_PAINT_OMNI;
    }
}
