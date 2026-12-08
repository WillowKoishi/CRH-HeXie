package willow.train.hexie.mc.neoforge1211.signage;

import net.minecraft.util.StringRepresentable;
import willow.train.hexie.signage.SignagePanelEnums;

/**
 * Save-compatible Minecraft {@link StringRepresentable} shim for {@code :core}
 * {@link SignagePanelEnums.PanelTypes} (exact 21 bottom/mid panel livery types for
 * {@link TrainPanelBlock} and {@link LacqueredBoardBlock}).
 */
public enum PanelTypes implements StringRepresentable {
    P25B(SignagePanelEnums.PanelTypes.P25B),
    P25G(SignagePanelEnums.PanelTypes.P25G),
    P25ZA(SignagePanelEnums.PanelTypes.P25ZA),
    P25ZB(SignagePanelEnums.PanelTypes.P25ZB),
    P25ZC(SignagePanelEnums.PanelTypes.P25ZC),
    P25TA(SignagePanelEnums.PanelTypes.P25TA),
    P25TB(SignagePanelEnums.PanelTypes.P25TB),
    P25KA(SignagePanelEnums.PanelTypes.P25KA),
    P25KB(SignagePanelEnums.PanelTypes.P25KB),
    P25KC(SignagePanelEnums.PanelTypes.P25KC),
    M25B(SignagePanelEnums.PanelTypes.M25B),
    M25G(SignagePanelEnums.PanelTypes.M25G),
    M25Z(SignagePanelEnums.PanelTypes.M25Z),
    M25T(SignagePanelEnums.PanelTypes.M25T),
    M25KA(SignagePanelEnums.PanelTypes.M25KA),
    M25KB(SignagePanelEnums.PanelTypes.M25KB),
    P25BM(SignagePanelEnums.PanelTypes.P25BM),
    P25GM(SignagePanelEnums.PanelTypes.P25GM),
    P25KM(SignagePanelEnums.PanelTypes.P25KM),
    P25TM(SignagePanelEnums.PanelTypes.P25TM),
    M25M(SignagePanelEnums.PanelTypes.M25M);

    private static final PanelTypes[] VALUES = values();
    private final SignagePanelEnums.PanelTypes core;

    PanelTypes(SignagePanelEnums.PanelTypes core) {
        this.core = core;
    }

    public SignagePanelEnums.PanelTypes core() {
        return core;
    }

    public int defaultSignColor() {
        return core.defaultSignColor();
    }

    public PanelTypes next() {
        return fromCore(core.next());
    }

    @Override
    public String getSerializedName() {
        return core.serializedName();
    }

    @Override
    public String toString() {
        return core.serializedName();
    }

    public static PanelTypes fromCore(SignagePanelEnums.PanelTypes core) {
        return core == null ? P25B : VALUES[core.ordinal()];
    }

    public static PanelTypes encode(String str) {
        return fromCore(SignagePanelEnums.PanelTypes.encode(str));
    }
}
