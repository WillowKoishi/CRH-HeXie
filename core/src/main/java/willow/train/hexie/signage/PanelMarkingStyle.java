package willow.train.hexie.signage;

/** Pure-Java panel exterior marking layout mode (3-field EMU vs 5-field 25-series), verbatim to {@code H:\hexie}. */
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
