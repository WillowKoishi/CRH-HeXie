package willow.train.hexie.base.space.payload;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.math.MathClamp;

/**
 * Pure-Java SSOT payload for {@code free_paint_panel} ({@code FreePaintPanelBlockEntity} / {@code FreePaintConfig}):
 * 6 panel-local face texture hashes, resolution, back/side modes, thickness (1..16), depth offset (-8..15),
 * edge RGB trim color, and preset metadata.
 */
public record FreePaintPanelCellData(
        String frontHash,
        String backHash,
        Resolution resolution,
        BackMode backMode,
        SideMode sideMode,
        String topHash,
        String bottomHash,
        String leftHash,
        String rightHash,
        float thickness,
        float depthOffset,
        int edgeColorRgb,
        String presetId,
        String presetName
) implements CellPayload {

    public static final float MIN_THICKNESS = 1.0f;
    public static final float MAX_THICKNESS = 16.0f;
    public static final float DEFAULT_THICKNESS = 2.0f;
    public static final float MIN_DEPTH_OFFSET = -8.0f;
    public static final float MAX_DEPTH_OFFSET = 15.0f;
    public static final float DEFAULT_DEPTH_OFFSET = 0.0f;
    public static final int DEFAULT_EDGE_COLOR = 0xD8D4C8;
    public static final int MAX_PRESET_ID_LENGTH = 64;
    public static final int MAX_PRESET_NAME_LENGTH = 32;

    public static final FreePaintPanelCellData DEFAULT = new FreePaintPanelCellData(
            "", "", Resolution.RES_16, BackMode.INDEPENDENT, SideMode.AUTO_EDGE,
            "", "", "", "",
            DEFAULT_THICKNESS, DEFAULT_DEPTH_OFFSET, DEFAULT_EDGE_COLOR,
            "", "");

    /** Supported pixel canvas resolutions verbatim to {@code PaintResolution}. */
    public enum Resolution {
        RES_16(16),
        RES_32(32);

        private final int size;

        Resolution(int size) {
            this.size = size;
        }

        public int size() {
            return size;
        }

        public static Resolution fromSize(int size) {
            return size >= 32 ? RES_32 : RES_16;
        }

        public static boolean isAllowedSize(int width, int height) {
            return (width == 16 && height == 16) || (width == 32 && height == 32);
        }
    }

    /** Back-face rendering mode verbatim to {@code PaintBackMode}. */
    public enum BackMode {
        INDEPENDENT,
        MIRROR_FRONT,
        DEFAULT_25G_BACK;

        public static BackMode byName(String name) {
            if (name == null || name.isEmpty()) return INDEPENDENT;
            for (BackMode m : values()) {
                if (m.name().equalsIgnoreCase(name)) return m;
            }
            return INDEPENDENT;
        }
    }

    /** Thickness side-edge mode verbatim to {@code PaintSideMode}. */
    public enum SideMode {
        AUTO_EDGE,
        UNIFIED_SIDE,
        INDEPENDENT_SIDES;

        public static SideMode byName(String name) {
            if (name == null || name.isEmpty()) return AUTO_EDGE;
            for (SideMode m : values()) {
                if (m.name().equalsIgnoreCase(name)) return m;
            }
            return AUTO_EDGE;
        }
    }

    /** The 6 local panel faces relative to block {@code FACING}, verbatim to {@code PaintFace}. */
    public enum LocalFace {
        FRONT(false),
        BACK(false),
        TOP(true),
        BOTTOM(true),
        LEFT(true),
        RIGHT(true);

        private final boolean side;

        LocalFace(boolean side) {
            this.side = side;
        }

        public boolean isSide() {
            return side;
        }
    }

    public FreePaintPanelCellData {
        frontHash = PayloadUtil.validSha256OrEmpty(frontHash);
        backHash = PayloadUtil.validSha256OrEmpty(backHash);
        resolution = resolution == null ? Resolution.RES_16 : resolution;
        backMode = backMode == null ? BackMode.INDEPENDENT : backMode;
        sideMode = sideMode == null ? SideMode.AUTO_EDGE : sideMode;
        topHash = PayloadUtil.validSha256OrEmpty(topHash);
        bottomHash = PayloadUtil.validSha256OrEmpty(bottomHash);
        leftHash = PayloadUtil.validSha256OrEmpty(leftHash);
        rightHash = PayloadUtil.validSha256OrEmpty(rightHash);
        thickness = quantizeTenth(MathClamp.clamp(thickness, MIN_THICKNESS, MAX_THICKNESS));
        depthOffset = quantizeTenth(MathClamp.clamp(depthOffset, MIN_DEPTH_OFFSET, MAX_DEPTH_OFFSET));
        edgeColorRgb = edgeColorRgb & 0xFFFFFF;
        presetId = sanitizePresetId(presetId);
        presetName = sanitizePresetName(presetName);
    }

    public static float quantizeTenth(float value) {
        if (!Float.isFinite(value)) return 0.0f;
        int tenths = Math.round(value * 10.0f);
        return tenths == 0 ? 0.0f : (tenths / 10.0f);
    }

    public static String sanitizePresetId(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        return t.length() > MAX_PRESET_ID_LENGTH ? t.substring(0, MAX_PRESET_ID_LENGTH) : t;
    }

    public static String sanitizePresetName(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        return t.length() > MAX_PRESET_NAME_LENGTH ? t.substring(0, MAX_PRESET_NAME_LENGTH) : t;
    }

    public String effectiveBackHash() {
        return switch (backMode) {
            case INDEPENDENT -> backHash;
            case MIRROR_FRONT -> frontHash;
            case DEFAULT_25G_BACK -> "";
        };
    }

    public String effectiveHash(LocalFace face) {
        if (face == null) return "";
        return switch (face) {
            case FRONT -> frontHash;
            case BACK -> effectiveBackHash();
            case TOP -> sideMode == SideMode.AUTO_EDGE ? "" : topHash;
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

    public float minAlongNormal() {
        float thick = thickness / 16.0f;
        float offset = depthOffset / 16.0f;
        float maxAllowedMin = Math.max(0.0f, 1.0f - thick);
        return Math.min(offset, maxAllowedMin);
    }

    public float maxAlongNormal() {
        return minAlongNormal() + thickness / 16.0f;
    }

    public boolean hasAnyTexture() {
        return !frontHash.isEmpty() || !backHash.isEmpty()
                || !topHash.isEmpty() || !bottomHash.isEmpty()
                || !leftHash.isEmpty() || !rightHash.isEmpty();
    }

    @Override
    public Set<AssetHash> referencedAssets() {
        if (!hasAnyTexture()) return Set.of();
        Set<AssetHash> out = new LinkedHashSet<>(6);
        addIfValid(out, frontHash);
        addIfValid(out, backHash);
        addIfValid(out, topHash);
        addIfValid(out, bottomHash);
        addIfValid(out, leftHash);
        addIfValid(out, rightHash);
        return Collections.unmodifiableSet(out);
    }

    private static void addIfValid(Set<AssetHash> out, String hex) {
        if (!hex.isEmpty() && AssetHash.isValidHex(hex)) {
            out.add(new AssetHash(hex));
        }
    }

    @Override
    public int typeTag() {
        return TAG_FREE_PAINT_PANEL;
    }
}
