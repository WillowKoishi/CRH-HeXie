package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.util.StringRepresentable;

/** Save-compatible bottom-panel livery/material enum for {@link TrainPanelBlock} and {@link LacqueredBoardBlock}. */
public enum PanelTypes implements StringRepresentable {
    P25B("p25b"),
    P25G("p25g"),
    P25ZA("p25za"),
    P25ZB("p25zb"),
    P25ZC("p25zc"),
    P25TA("p25ta"),
    P25TB("p25tb"),
    P25KA("p25ka"),
    P25KB("p25kb"),
    P25KC("p25kc"),
    M25B("m25b"),
    M25G("m25g"),
    M25Z("m25z"),
    M25T("m25t"),
    M25KA("m25ka"),
    M25KB("m25kb"),
    P25BM("p25bm"),
    P25GM("p25gm"),
    P25KM("p25km"),
    P25TM("p25tm"),
    M25M("m25m");

    private final String serializedName;

    PanelTypes(String serializedName) {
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

    public static PanelTypes encode(String str) {
        if (str != null) {
            for (PanelTypes type : values()) {
                if (type.serializedName.equals(str)) {
                    return type;
                }
            }
        }
        return P25B;
    }
}
