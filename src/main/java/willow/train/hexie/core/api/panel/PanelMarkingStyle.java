package willow.train.hexie.core.api.panel;

/** Layout style for in-place editable carriage panel markings. */
public enum PanelMarkingStyle {
    EMU_3("emu3", 3),
    SERIES_25("series25", 5);

    private final String serializedName;
    private final int fieldCount;

    PanelMarkingStyle(String serializedName, int fieldCount) {
        this.serializedName = serializedName;
        this.fieldCount = fieldCount;
    }

    public String serializedName() {
        return serializedName;
    }

    public int fieldCount() {
        return fieldCount;
    }

    public static PanelMarkingStyle fromName(String name, PanelMarkingStyle fallback) {
        if (name != null) {
            for (PanelMarkingStyle style : values()) {
                if (style.serializedName.equalsIgnoreCase(name)) {
                    return style;
                }
            }
        }
        return fallback == null ? EMU_3 : fallback;
    }
}
