package willow.train.hexie.custom.paint;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;

/**
 * Free Paint editor controls, panel type identifiers and content limits.
 */
public final class PaintTypes {
    private PaintTypes() {}

    public enum PaintFace {
        FRONT, BACK, TOP, BOTTOM, LEFT, RIGHT;

        public boolean isSide() {
            return toCellFace().isSide();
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
            return fromCellBackMode(FreePaintPanelCellData.BackMode.byName(name));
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
            return fromCellSideMode(FreePaintPanelCellData.SideMode.byName(name));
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
        RES_16, RES_32;

        public int size() { return toCellResolution().size(); }

        public static boolean isAllowedSize(int w, int h) {
            return FreePaintPanelCellData.Resolution.isAllowedSize(w, h);
        }

        public static PaintResolution fromSize(int size) {
            return fromCellResolution(FreePaintPanelCellData.Resolution.fromSize(size));
        }

        public FreePaintPanelCellData.Resolution toCellResolution() {
            return this == RES_32 ? FreePaintPanelCellData.Resolution.RES_32 : FreePaintPanelCellData.Resolution.RES_16;
        }

        public static PaintResolution fromCellResolution(FreePaintPanelCellData.Resolution res) {
            return res == FreePaintPanelCellData.Resolution.RES_32 ? RES_32 : RES_16;
        }
    }

    public enum RoofPaintSlot {
        WALL_OUTER(FreePaintRoofCellData.RoofSlot.WALL_OUTER),
        WALL_INNER(FreePaintRoofCellData.RoofSlot.WALL_INNER),
        EAVE_OUTER(FreePaintRoofCellData.RoofSlot.EAVE_OUTER),
        CEILING_SIDE(FreePaintRoofCellData.RoofSlot.CEILING_SIDE),
        CEILING_MID(FreePaintRoofCellData.RoofSlot.CEILING_MID),
        AC_DECK_SIDE(FreePaintRoofCellData.RoofSlot.AC_DECK_SIDE),
        AC_DECK_MID(FreePaintRoofCellData.RoofSlot.AC_DECK_MID),
        CROWN_SIDE(FreePaintRoofCellData.RoofSlot.CROWN_SIDE),
        CROWN_MID(FreePaintRoofCellData.RoofSlot.CROWN_MID);

        public enum Zone { WALL, EAVE, CROWN }

        private final FreePaintRoofCellData.RoofSlot slot;

        RoofPaintSlot(FreePaintRoofCellData.RoofSlot slot) {
            this.slot = slot;
        }

        public Zone zone() {
            return switch (slot.zone()) {
                case WALL -> Zone.WALL;
                case EAVE -> Zone.EAVE;
                case CROWN -> Zone.CROWN;
            };
        }

        public String nbtKey() { return slot.nbtKey(); }
        public float baseArcPixels() { return slot.baseArcPixels(); }
        public boolean isWallHeightSliced() { return slot.isWallHeightSliced(); }
        public boolean isMidHalf() { return slot.isMidHalf(); }

        public int effectiveHeight(int resSize, float wallHeight) {
            float px16 = isWallHeightSliced() ? Math.max(1.0f, wallHeight) : baseArcPixels();
            int scaled = Math.round(resSize * (px16 / 16.0f));
            return Math.max(1, Math.min(resSize, scaled));
        }

        public float maxV(float wallHeight) {
            float px16 = isWallHeightSliced() ? Math.max(0.0f, wallHeight) : baseArcPixels();
            return Math.max(0.0f, Math.min(1.0f, px16 / 16.0f));
        }

        public static RoofPaintSlot byName(String name) {
            return fromCellSlot(FreePaintRoofCellData.RoofSlot.byName(name));
        }

        public FreePaintRoofCellData.RoofSlot toCellSlot() {
            return slot;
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
        INDEPENDENT_6(FreePaintOmniCellData.FaceMode.INDEPENDENT_6),
        ALL_SAME(FreePaintOmniCellData.FaceMode.ALL_SAME),
        TOP_BOTTOM_SIDES(FreePaintOmniCellData.FaceMode.TOP_BOTTOM_SIDES);

        private final FreePaintOmniCellData.FaceMode cell;

        OmniFaceMode(FreePaintOmniCellData.FaceMode cell) {
            this.cell = cell;
        }

        public int id() { return cell.id(); }
        public String serializedName() { return cell.serializedName(); }

        public OmniFaceMode next() {
            return switch (this) {
                case INDEPENDENT_6 -> ALL_SAME;
                case ALL_SAME -> TOP_BOTTOM_SIDES;
                case TOP_BOTTOM_SIDES -> INDEPENDENT_6;
            };
        }

        public PaintFace storageFace(PaintFace face) {
            var stored = cell.storageFace(face == null ? null : face.toCellFace());
            return PaintFace.fromCellFace(stored);
        }

        public static OmniFaceMode fromId(int id) {
            return fromCellFaceMode(FreePaintOmniCellData.FaceMode.fromId(id));
        }

        public static OmniFaceMode fromName(String name) {
            return fromCellFaceMode(FreePaintOmniCellData.FaceMode.fromName(name));
        }

        public FreePaintOmniCellData.FaceMode toCellFaceMode() {
            return cell;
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
        PIXEL_LOCK(FreePaintOmniCellData.UvMode.PIXEL_LOCK),
        STRETCH_FIT(FreePaintOmniCellData.UvMode.STRETCH_FIT);

        private final FreePaintOmniCellData.UvMode cell;

        OmniUvMode(FreePaintOmniCellData.UvMode cell) {
            this.cell = cell;
        }

        public int id() { return cell.id(); }
        public String serializedName() { return cell.serializedName(); }

        public OmniUvMode next() {
            return this == PIXEL_LOCK ? STRETCH_FIT : PIXEL_LOCK;
        }

        public static OmniUvMode fromId(int id) {
            return fromCellUvMode(FreePaintOmniCellData.UvMode.fromId(id));
        }

        public static OmniUvMode fromName(String name) {
            return fromCellUvMode(FreePaintOmniCellData.UvMode.fromName(name));
        }

        public FreePaintOmniCellData.UvMode toCellUvMode() {
            return cell;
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
        public static final float MIN_THICKNESS = FreePaintPanelCellData.MIN_THICKNESS;
        public static final float MAX_THICKNESS = FreePaintPanelCellData.MAX_THICKNESS;
        public static final float DEFAULT_THICKNESS = FreePaintPanelCellData.DEFAULT_THICKNESS;
        public static final float MIN_DEPTH_OFFSET = FreePaintPanelCellData.MIN_DEPTH_OFFSET;
        public static final float MAX_DEPTH_OFFSET = FreePaintPanelCellData.MAX_DEPTH_OFFSET;
        public static final float DEFAULT_DEPTH_OFFSET = FreePaintPanelCellData.DEFAULT_DEPTH_OFFSET;
        public static final int MAX_PRESET_NAME_LENGTH = FreePaintPanelCellData.MAX_PRESET_NAME_LENGTH;
        public static final int MAX_PRESETS = 256;
        public static final long GC_GRACE_PERIOD_MS = 5L * 60L * 1000L;
        public static final int DEFAULT_EDGE_COLOR = FreePaintPanelCellData.DEFAULT_EDGE_COLOR;
        public static final String DEFAULT_25G_PANEL_TEXTURE = "hexie:textures/block/carriage25/25g/carriage25g_panel_bottom.png";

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
            return AssetHash.isValidHex(hash);
        }

        public static float quantizeTenth(float value) {
            return FreePaintPanelCellData.quantizeTenth(value);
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
            return FreePaintPanelCellData.clampThickness(thickness);
        }

        public static float clampDepthOffset(float offset) {
            return FreePaintPanelCellData.clampDepthOffset(offset);
        }

        public static String sanitizePresetName(String raw) {
            return FreePaintPanelCellData.sanitizePresetName(raw);
        }
    }
}
