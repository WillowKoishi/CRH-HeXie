package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.util.StringRepresentable;

/** Save-compatible upper-panel livery/material enum for {@link TrainNoBlock}. */
public enum UpperPanelTypes implements StringRepresentable {
    P25BA("p25ba"),
    P25BB("p25bb"),
    P25G("p25g"),
    P25Z("p25z"),
    P25K("p25k"),
    P25TA("p25ta"),
    P25TB("p25tb"),
    P25TC("p25tc"),
    M25A("m25a"),
    M25B("m25b"),
    CR200J("cr200j"),
    CR200J_3("cr200j_3");

    private final String serializedName;

    UpperPanelTypes(String serializedName) {
        this.serializedName = serializedName;
    }

    @Override
    public String getSerializedName() {
        return serializedName;
    }

    @Override
    public String toString() {
        return serializedName;
    }
}
