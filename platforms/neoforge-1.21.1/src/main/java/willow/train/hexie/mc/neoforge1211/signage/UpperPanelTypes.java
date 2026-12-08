package willow.train.hexie.mc.neoforge1211.signage;

import net.minecraft.util.StringRepresentable;
import willow.train.hexie.signage.SignagePanelEnums;

/**
 * Save-compatible Minecraft {@link StringRepresentable} shim for {@code :core}
 * {@link SignagePanelEnums.UpperPanelTypes} (exact 12 upper-panel types for {@link TrainNoBlock}).
 */
public enum UpperPanelTypes implements StringRepresentable {
    P25BA(SignagePanelEnums.UpperPanelTypes.P25BA),
    P25BB(SignagePanelEnums.UpperPanelTypes.P25BB),
    P25G(SignagePanelEnums.UpperPanelTypes.P25G),
    P25Z(SignagePanelEnums.UpperPanelTypes.P25Z),
    P25K(SignagePanelEnums.UpperPanelTypes.P25K),
    P25TA(SignagePanelEnums.UpperPanelTypes.P25TA),
    P25TB(SignagePanelEnums.UpperPanelTypes.P25TB),
    P25TC(SignagePanelEnums.UpperPanelTypes.P25TC),
    M25A(SignagePanelEnums.UpperPanelTypes.M25A),
    M25B(SignagePanelEnums.UpperPanelTypes.M25B),
    CR200J(SignagePanelEnums.UpperPanelTypes.CR200J),
    CR200J_3(SignagePanelEnums.UpperPanelTypes.CR200J_3);

    private static final UpperPanelTypes[] VALUES = values();
    private final SignagePanelEnums.UpperPanelTypes core;

    UpperPanelTypes(SignagePanelEnums.UpperPanelTypes core) {
        this.core = core;
    }

    public SignagePanelEnums.UpperPanelTypes core() {
        return core;
    }

    @Override
    public String getSerializedName() {
        return core.serializedName();
    }

    @Override
    public String toString() {
        return core.serializedName();
    }

    public static UpperPanelTypes fromCore(SignagePanelEnums.UpperPanelTypes core) {
        return core == null ? P25BA : VALUES[core.ordinal()];
    }

    public static UpperPanelTypes encode(String str) {
        return fromCore(SignagePanelEnums.UpperPanelTypes.encode(str));
    }
}
