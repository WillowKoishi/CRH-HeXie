package willow.train.hexie.core.paint;

import java.util.Objects;

/**
 * Explicit panel type identifier stored in the {@code PTYP} critical chunk of {@code .crhpanel} files.
 * Allows future panel shapes (curved roofs, sloped nose panels, doors, windows, corner trims, or
 * third-party add-on panel types) to coexist inside the same binary container format without breaking
 * existing files.
 */
public record CrhPanelType(int typeId, int subVersion, String customId) {
    /** Reserved ID for namespaced third-party / custom panel types (accompanied by {@link #customId}). */
    public static final int ID_CUSTOM = 0;
    /** Standard Free Paint flat carriage panel (1x1 sheet, 6 faces, configurable thickness & depth offset). */
    public static final int ID_FLAT_PANEL = 1;
    /** Free Paint carriage roof (随心涂·车棚: 3-zone parametric roof, 9 split slots, wall height & vertical offset). */
    public static final int ID_ROOF_PANEL = 2;
    /** Free Paint omni cuboid block (随心涂·万象方块: 6 faces, custom 3-axis size & 3-axis offset). */
    public static final int ID_OMNI_BLOCK = 3;

    public static final int CURRENT_FLAT_SUB_VERSION = 1;
    public static final int CURRENT_ROOF_SUB_VERSION = 1;
    public static final int CURRENT_OMNI_SUB_VERSION = 1;

    public static final CrhPanelType FLAT_PANEL = new CrhPanelType(ID_FLAT_PANEL, CURRENT_FLAT_SUB_VERSION, "");
    public static final CrhPanelType ROOF_PANEL = new CrhPanelType(ID_ROOF_PANEL, CURRENT_ROOF_SUB_VERSION, "");
    public static final CrhPanelType OMNI_BLOCK = new CrhPanelType(ID_OMNI_BLOCK, CURRENT_OMNI_SUB_VERSION, "");

    public CrhPanelType {
        if (typeId < 0) {
            throw new IllegalArgumentException("typeId must be >= 0");
        }
        subVersion = Math.max(1, subVersion);
        customId = customId != null ? customId.trim() : "";
        if (typeId == ID_CUSTOM && customId.isEmpty()) {
            throw new IllegalArgumentException("Custom panel type requires non-empty customId");
        }
    }

    public static CrhPanelType ofBuiltIn(int typeId, int subVersion) {
        if (typeId == ID_FLAT_PANEL && subVersion == CURRENT_FLAT_SUB_VERSION) {
            return FLAT_PANEL;
        }
        if (typeId == ID_ROOF_PANEL && subVersion == CURRENT_ROOF_SUB_VERSION) {
            return ROOF_PANEL;
        }
        if (typeId == ID_OMNI_BLOCK && subVersion == CURRENT_OMNI_SUB_VERSION) {
            return OMNI_BLOCK;
        }
        return new CrhPanelType(typeId, subVersion, "");
    }

    public static CrhPanelType ofCustom(String customId, int subVersion) {
        return new CrhPanelType(ID_CUSTOM, subVersion, Objects.requireNonNull(customId));
    }

    public boolean isFlatPanel() {
        return typeId == ID_FLAT_PANEL;
    }

    public boolean isRoofPanel() {
        return typeId == ID_ROOF_PANEL;
    }

    public boolean isOmniBlock() {
        return typeId == ID_OMNI_BLOCK;
    }

    public String displayKey() {
        if (typeId == ID_FLAT_PANEL) {
            return "gui.hexie.free_paint.panel_type.flat";
        }
        if (typeId == ID_ROOF_PANEL) {
            return "gui.hexie.free_paint.panel_type.roof";
        }
        if (typeId == ID_OMNI_BLOCK) {
            return "gui.hexie.free_paint.panel_type.omni";
        }
        return "gui.hexie.free_paint.panel_type.unknown";
    }

    public String wireLabel() {
        if (typeId == ID_FLAT_PANEL) return "FLAT_PANEL";
        if (typeId == ID_ROOF_PANEL) return "ROOF_PANEL";
        if (typeId == ID_OMNI_BLOCK) return "OMNI_BLOCK";
        if (typeId == ID_CUSTOM) return "CUSTOM(" + customId + ")";
        return "TYPE#" + typeId;
    }
}
