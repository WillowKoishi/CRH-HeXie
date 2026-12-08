package willow.train.hexie.custom.paint;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;

/**
 * Verbatim Free Paint (随心涂) enums, panel type identifiers, and content-addressing limits.
 */
public final class PaintTypes {
    private PaintTypes() {}

    public enum PaintFace {
        FRONT, BACK, TOP, BOTTOM, LEFT, RIGHT;

        public boolean isSide() {
            return this == TOP || this == BOTTOM || this == LEFT || this == RIGHT;
        }

        public int effectiveWidth(int resSize, float thickness) {
            float t = PaintLimits.clampThickness(thickness);
            if (this == LEFT || this == RIGHT) {
                return Math.max(1, Math.min(resSize, Math.round(resSize * (t / 16.0f))));
            }
            return resSize;
        }

        public int effectiveHeight(int resSize, float thickness) {
            float t = PaintLimits.clampThickness(thickness);
            if (this == TOP || this == BOTTOM) {
                return Math.max(1, Math.min(resSize, Math.round(resSize * (t / 16.0f))));
            }
            return resSize;
        }

        public float maxU(float thickness) {
            return (this == LEFT || this == RIGHT) ? (PaintLimits.clampThickness(thickness) / 16.0f) : 1.0f;
        }

        public float maxV(float thickness) {
            return (this == TOP || this == BOTTOM) ? (PaintLimits.clampThickness(thickness) / 16.0f) : 1.0f;
        }

        public FreePaintPanelCellData.LocalFace toCellFace() {
            return switch (this) {
                case FRONT -> FreePaintPanelCellData.LocalFace.FRONT;
                case BACK -> FreePaintPanelCellData.LocalFace.BACK;
                case TOP -> FreePaintPanelCellData.LocalFace.TOP;
                case BOTTOM -> FreePaintPanelCellData.LocalFace.BOTTOM;
                case LEFT -> FreePaintPanelCellData.LocalFace.LEFT;
                case RIGHT -> FreePaintPanelCellData.LocalFace.RIGHT;
            };
        }

        public static PaintFace fromCellFace(FreePaintPanelCellData.LocalFace face) {
            if (face == null) return FRONT;
            return switch (face) {
                case FRONT -> FRONT;
                case BACK -> BACK;
                case TOP -> TOP;
                case BOTTOM -> BOTTOM;
                case LEFT -> LEFT;
                case RIGHT -> RIGHT;
            };
        }
    }

    public enum PaintBackMode {
        INDEPENDENT, MIRROR_FRONT, DEFAULT_25G_BACK;

        public static PaintBackMode byName(String name) {
            if (name != null && !name.isEmpty()) {
                for (PaintBackMode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) return m;
                }
            }
            return INDEPENDENT;
        }

        public PaintBackMode next() {
            PaintBackMode[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }

        public FreePaintPanelCellData.BackMode toCellBackMode() {
            return switch (this) {
                case INDEPENDENT -> FreePaintPanelCellData.BackMode.INDEPENDENT;
                case MIRROR_FRONT -> FreePaintPanelCellData.BackMode.MIRROR_FRONT;
                case DEFAULT_25G_BACK -> FreePaintPanelCellData.BackMode.DEFAULT_25G_BACK;
            };
        }

        public static PaintBackMode fromCellBackMode(FreePaintPanelCellData.BackMode mode) {
            if (mode == null) return INDEPENDENT;
            return switch (mode) {
                case INDEPENDENT -> INDEPENDENT;
                case MIRROR_FRONT -> MIRROR_FRONT;
                case DEFAULT_25G_BACK -> DEFAULT_25G_BACK;
            };
        }
    }

    public enum PaintSideMode {
        AUTO_EDGE, UNIFIED_SIDE, INDEPENDENT_SIDES;

        public static PaintSideMode byName(String name) {
            if (name != null && !name.isEmpty()) {
                for (PaintSideMode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) return m;
                }
            }
            return AUTO_EDGE;
        }

        public PaintSideMode next() {
            PaintSideMode[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }

        public FreePaintPanelCellData.SideMode toCellSideMode() {
            return switch (this) {
                case AUTO_EDGE -> FreePaintPanelCellData.SideMode.AUTO_EDGE;
                case UNIFIED_SIDE -> FreePaintPanelCellData.SideMode.UNIFIED_SIDE;
                case INDEPENDENT_SIDES -> FreePaintPanelCellData.SideMode.INDEPENDENT_SIDES;
            };
        }

        public static PaintSideMode fromCellSideMode(FreePaintPanelCellData.SideMode mode) {
            if (mode == null) return AUTO_EDGE;
            return switch (mode) {
                case AUTO_EDGE -> AUTO_EDGE;
                case UNIFIED_SIDE -> UNIFIED_SIDE;
                case INDEPENDENT_SIDES -> INDEPENDENT_SIDES;
            };
        }
    }

    public enum PaintResolution {
        RES_16(16), RES_32(32);

        private final int size;
        PaintResolution(int size) { this.size = size; }
        public int size() { return size; }

        public static boolean isAllowedSize(int w, int h) {
            return (w == 16 && h == 16) || (w == 32 && h == 32);
        }

        public static PaintResolution fromSize(int size) {
            return size >= 32 ? RES_32 : RES_16;
        }

        public FreePaintPanelCellData.Resolution toCellResolution() {
            return this == RES_32 ? FreePaintPanelCellData.Resolution.RES_32 : FreePaintPanelCellData.Resolution.RES_16;
        }

        public static PaintResolution fromCellResolution(FreePaintPanelCellData.Resolution res) {
            return res == FreePaintPanelCellData.Resolution.RES_32 ? RES_32 : RES_16;
        }
    }

    public enum RoofPaintSlot {
        WALL_OUTER(Zone.WALL, "WallOuter", 16.0f, true, false),
        WALL_INNER(Zone.WALL, "WallInner", 16.0f, true, false),
        EAVE_OUTER(Zone.EAVE, "EaveOuter", 7.0f, false, false),
        CEILING_SIDE(Zone.EAVE, "CeilingSide", 15.0f, false, false),
        CEILING_MID(Zone.EAVE, "CeilingMid", 8.0f, false, true),
        AC_DECK_SIDE(Zone.EAVE, "AcDeckSide", 14.0f, false, false),
        AC_DECK_MID(Zone.EAVE, "AcDeckMid", 8.0f, false, true),
        CROWN_SIDE(Zone.CROWN, "CrownSide", 16.0f, false, false),
        CROWN_MID(Zone.CROWN, "CrownMid", 8.0f, false, true);

        public enum Zone { WALL, EAVE, CROWN }

        private final Zone zone;
        private final String nbtKey;
        private final float baseArcPixels;
        private final boolean wallHeightSliced;
        private final boolean midHalf;

        RoofPaintSlot(Zone zone, String nbtKey, float baseArcPixels, boolean wallHeightSliced, boolean midHalf) {
            this.zone = zone;
            this.nbtKey = nbtKey;
            this.baseArcPixels = baseArcPixels;
            this.wallHeightSliced = wallHeightSliced;
            this.midHalf = midHalf;
        }

        public Zone zone() { return zone; }
        public String nbtKey() { return nbtKey; }
        public float baseArcPixels() { return baseArcPixels; }
        public boolean isWallHeightSliced() { return wallHeightSliced; }
        public boolean isMidHalf() { return midHalf; }

        public int effectiveHeight(int resSize, float wallHeight) {
            float px16 = wallHeightSliced ? Math.max(1.0f, wallHeight) : baseArcPixels;
            int scaled = Math.round(resSize * (px16 / 16.0f));
            return Math.max(1, Math.min(resSize, scaled));
        }

        public float maxV(float wallHeight) {
            float px16 = wallHeightSliced ? Math.max(0.0f, wallHeight) : baseArcPixels;
            return Math.max(0.0f, Math.min(1.0f, px16 / 16.0f));
        }

        public static RoofPaintSlot byName(String name) {
            if (name == null || name.isEmpty()) return null;
            for (RoofPaintSlot slot : values()) {
                if (slot.name().equalsIgnoreCase(name) || slot.nbtKey.equalsIgnoreCase(name)) {
                    return slot;
                }
            }
            return null;
        }

        public FreePaintRoofCellData.RoofSlot toCellSlot() {
            return switch (this) {
                case WALL_OUTER -> FreePaintRoofCellData.RoofSlot.WALL_OUTER;
                case WALL_INNER -> FreePaintRoofCellData.RoofSlot.WALL_INNER;
                case EAVE_OUTER -> FreePaintRoofCellData.RoofSlot.EAVE_OUTER;
                case CEILING_SIDE -> FreePaintRoofCellData.RoofSlot.CEILING_SIDE;
                case CEILING_MID -> FreePaintRoofCellData.RoofSlot.CEILING_MID;
                case AC_DECK_SIDE -> FreePaintRoofCellData.RoofSlot.AC_DECK_SIDE;
                case AC_DECK_MID -> FreePaintRoofCellData.RoofSlot.AC_DECK_MID;
                case CROWN_SIDE -> FreePaintRoofCellData.RoofSlot.CROWN_SIDE;
                case CROWN_MID -> FreePaintRoofCellData.RoofSlot.CROWN_MID;
            };
        }

        public static RoofPaintSlot fromCellSlot(FreePaintRoofCellData.RoofSlot slot) {
            if (slot == null) return null;
            return switch (slot) {
                case WALL_OUTER -> WALL_OUTER;
                case WALL_INNER -> WALL_INNER;
                case EAVE_OUTER -> EAVE_OUTER;
                case CEILING_SIDE -> CEILING_SIDE;
                case CEILING_MID -> CEILING_MID;
                case AC_DECK_SIDE -> AC_DECK_SIDE;
                case AC_DECK_MID -> AC_DECK_MID;
                case CROWN_SIDE -> CROWN_SIDE;
                case CROWN_MID -> CROWN_MID;
            };
        }
    }

    /** Face texture linking mode for Free Paint Omni Block (随心涂·万象方块). */
    public enum OmniFaceMode {
        INDEPENDENT_6(0, "independent_6"),
        ALL_SAME(1, "all_same"),
        TOP_BOTTOM_SIDES(2, "top_bottom_sides");

        private final int id;
        private final String serializedName;

        OmniFaceMode(int id, String serializedName) {
            this.id = id;
            this.serializedName = serializedName;
        }

        public int id() { return id; }
        public String serializedName() { return serializedName; }

        public OmniFaceMode next() {
            return switch (this) {
                case INDEPENDENT_6 -> ALL_SAME;
                case ALL_SAME -> TOP_BOTTOM_SIDES;
                case TOP_BOTTOM_SIDES -> INDEPENDENT_6;
            };
        }

        public PaintFace storageFace(PaintFace face) {
            if (face == null) return PaintFace.FRONT;
            return switch (this) {
                case INDEPENDENT_6 -> face;
                case ALL_SAME -> PaintFace.FRONT;
                case TOP_BOTTOM_SIDES -> (face == PaintFace.TOP || face == PaintFace.BOTTOM) ? face : PaintFace.FRONT;
            };
        }

        public static OmniFaceMode fromId(int id) {
            return switch (id) {
                case 1 -> ALL_SAME;
                case 2 -> TOP_BOTTOM_SIDES;
                default -> INDEPENDENT_6;
            };
        }

        public static OmniFaceMode fromName(String name) {
            if ("all_same".equalsIgnoreCase(name)) return ALL_SAME;
            if ("top_bottom_sides".equalsIgnoreCase(name)) return TOP_BOTTOM_SIDES;
            return INDEPENDENT_6;
        }

        public FreePaintOmniCellData.FaceMode toCellFaceMode() {
            return switch (this) {
                case INDEPENDENT_6 -> FreePaintOmniCellData.FaceMode.INDEPENDENT_6;
                case ALL_SAME -> FreePaintOmniCellData.FaceMode.ALL_SAME;
                case TOP_BOTTOM_SIDES -> FreePaintOmniCellData.FaceMode.TOP_BOTTOM_SIDES;
            };
        }

        public static OmniFaceMode fromCellFaceMode(FreePaintOmniCellData.FaceMode mode) {
            if (mode == null) return INDEPENDENT_6;
            return switch (mode) {
                case INDEPENDENT_6 -> INDEPENDENT_6;
                case ALL_SAME -> ALL_SAME;
                case TOP_BOTTOM_SIDES -> TOP_BOTTOM_SIDES;
            };
        }
    }

    /** Texture UV mapping mode for Free Paint Omni Block (随心涂·万象方块). */
    public enum OmniUvMode {
        PIXEL_LOCK(0, "pixel_lock"),
        STRETCH_FIT(1, "stretch_fit");

        private final int id;
        private final String serializedName;

        OmniUvMode(int id, String serializedName) {
            this.id = id;
            this.serializedName = serializedName;
        }

        public int id() { return id; }
        public String serializedName() { return serializedName; }

        public OmniUvMode next() {
            return this == PIXEL_LOCK ? STRETCH_FIT : PIXEL_LOCK;
        }

        public static OmniUvMode fromId(int id) {
            return id == 1 ? STRETCH_FIT : PIXEL_LOCK;
        }

        public static OmniUvMode fromName(String name) {
            if ("stretch_fit".equalsIgnoreCase(name) || "stretch".equalsIgnoreCase(name)) return STRETCH_FIT;
            return PIXEL_LOCK;
        }

        public FreePaintOmniCellData.UvMode toCellUvMode() {
            return this == STRETCH_FIT ? FreePaintOmniCellData.UvMode.STRETCH_FIT : FreePaintOmniCellData.UvMode.PIXEL_LOCK;
        }

        public static OmniUvMode fromCellUvMode(FreePaintOmniCellData.UvMode mode) {
            return mode == FreePaintOmniCellData.UvMode.STRETCH_FIT ? STRETCH_FIT : PIXEL_LOCK;
        }
    }

    public record CrhPanelType(int typeId, int subVersion, String customId) {
        public static final int ID_CUSTOM = 0;
        public static final int ID_FLAT_PANEL = 1;
        public static final int ID_ROOF_PANEL = 2;
        public static final int ID_OMNI_BLOCK = 3;
        public static final int CURRENT_FLAT_SUB_VERSION = 1;
        public static final int CURRENT_ROOF_SUB_VERSION = 1;
        public static final int CURRENT_OMNI_SUB_VERSION = 1;

        public static final CrhPanelType FLAT_PANEL = new CrhPanelType(ID_FLAT_PANEL, CURRENT_FLAT_SUB_VERSION, "");
        public static final CrhPanelType ROOF_PANEL = new CrhPanelType(ID_ROOF_PANEL, CURRENT_ROOF_SUB_VERSION, "");
        public static final CrhPanelType OMNI_BLOCK = new CrhPanelType(ID_OMNI_BLOCK, CURRENT_OMNI_SUB_VERSION, "");
        public static final CrhPanelType OMNI = OMNI_BLOCK;

        public CrhPanelType {
            if (typeId < 0) throw new IllegalArgumentException("typeId must be >= 0");
            subVersion = Math.max(1, subVersion);
            customId = customId != null ? customId.trim() : "";
            if (typeId == ID_CUSTOM && customId.isEmpty()) {
                throw new IllegalArgumentException("Custom panel type requires non-empty customId");
            }
        }

        public static CrhPanelType ofBuiltIn(int typeId, int subVersion) {
            if (typeId == ID_FLAT_PANEL && subVersion == CURRENT_FLAT_SUB_VERSION) return FLAT_PANEL;
            if (typeId == ID_ROOF_PANEL && subVersion == CURRENT_ROOF_SUB_VERSION) return ROOF_PANEL;
            if (typeId == ID_OMNI_BLOCK && subVersion == CURRENT_OMNI_SUB_VERSION) return OMNI_BLOCK;
            return new CrhPanelType(typeId, subVersion, "");
        }

        public static CrhPanelType ofCustom(String customId, int subVersion) {
            return new CrhPanelType(ID_CUSTOM, subVersion, Objects.requireNonNull(customId));
        }

        public boolean isFlatPanel() { return typeId == ID_FLAT_PANEL; }
        public boolean isRoofPanel() { return typeId == ID_ROOF_PANEL; }
        public boolean isOmniBlock() { return typeId == ID_OMNI_BLOCK; }

        public String wireLabel() {
            if (typeId == ID_FLAT_PANEL) return "FLAT_PANEL";
            if (typeId == ID_ROOF_PANEL) return "ROOF_PANEL";
            if (typeId == ID_OMNI_BLOCK) return "OMNI_BLOCK";
            if (typeId == ID_CUSTOM) return "CUSTOM(" + customId + ")";
            return "TYPE#" + typeId;
        }

        public String displayKey() {
            if (typeId == ID_FLAT_PANEL) return "gui.hexie.free_paint.panel_type.flat";
            if (typeId == ID_ROOF_PANEL) return "gui.hexie.free_paint.panel_type.roof";
            if (typeId == ID_OMNI_BLOCK) return "gui.hexie.free_paint.panel_type.omni";
            return "gui.hexie.free_paint.panel_type.unknown";
        }
    }

    public static final class PaintLimits {
        public static final int MAX_PNG_BYTES = 16 * 1024;
        public static final int MAX_BATCH_REQUEST = 16;
        public static final float MIN_THICKNESS = 1.0f;
        public static final float MAX_THICKNESS = 16.0f;
        public static final float DEFAULT_THICKNESS = 2.0f;
        public static final float MIN_DEPTH_OFFSET = -8.0f;
        public static final float MAX_DEPTH_OFFSET = 15.0f;
        public static final float DEFAULT_DEPTH_OFFSET = 0.0f;
        public static final int MAX_PRESET_NAME_LENGTH = 32;
        public static final int MAX_PRESETS = 256;
        public static final long GC_GRACE_PERIOD_MS = 5L * 60L * 1000L;
        public static final int DEFAULT_EDGE_COLOR = 0xD8D4C8;
        public static final String DEFAULT_25G_PANEL_TEXTURE = "hexie:textures/block/carriage25/25g/carriage25g_panel_bottom.png";

        private static final Pattern HEX_SHA256 = Pattern.compile("^[0-9a-f]{64}$");

        private PaintLimits() {}

        public static String sha256Hex(byte[] data) {
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                return HexFormat.of().formatHex(md.digest(data));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 unavailable", e);
            }
        }

        public static boolean isValidHash(String hash) {
            return hash != null && HEX_SHA256.matcher(hash).matches();
        }

        public static float quantizeTenth(float value) {
            if (!Float.isFinite(value)) return 0.0f;
            int tenths = Math.round(value * 10.0f);
            return tenths == 0 ? 0.0f : (tenths / 10.0f);
        }

        public static String formatTenth(float value) {
            int tenths = Math.round(value * 10.0f);
            if (tenths == 0) return "0";
            if (tenths % 10 == 0) return Integer.toString(tenths / 10);
            boolean neg = tenths < 0;
            int abs = Math.abs(tenths);
            return (neg ? "-" : "") + (abs / 10) + "." + (abs % 10);
        }

        public static String formatSignedTenth(float value) {
            int tenths = Math.round(value * 10.0f);
            if (tenths == 0) return "0";
            String body = formatTenth(Math.abs(tenths) / 10.0f);
            return tenths > 0 ? ("+" + body) : ("-" + body);
        }

        public static float clampThickness(float thickness) {
            return quantizeTenth(Math.max(MIN_THICKNESS, Math.min(MAX_THICKNESS, thickness)));
        }

        public static float clampDepthOffset(float offset) {
            return quantizeTenth(Math.max(MIN_DEPTH_OFFSET, Math.min(MAX_DEPTH_OFFSET, offset)));
        }

        public static String sanitizePresetName(String raw) {
            if (raw == null) return "";
            String trimmed = raw.trim();
            return trimmed.length() > MAX_PRESET_NAME_LENGTH ? trimmed.substring(0, MAX_PRESET_NAME_LENGTH) : trimmed;
        }
    }
}
