package willow.train.hexie.mc.neoforge1211.signage;

import net.minecraft.util.StringRepresentable;
import willow.train.hexie.signage.SignagePanelEnums;

/**
 * Save-compatible Minecraft {@link StringRepresentable} shim for {@code :core}
 * {@link SignagePanelEnums.SlabTypes} (exact 13 slab/floor types for {@link TrainSpeedSignBlock}).
 */
public enum SlabTypes implements StringRepresentable {
    S25B(SignagePanelEnums.SlabTypes.S25B),
    D25B(SignagePanelEnums.SlabTypes.D25B),
    S25G(SignagePanelEnums.SlabTypes.S25G),
    D25G(SignagePanelEnums.SlabTypes.D25G),
    S25Z(SignagePanelEnums.SlabTypes.S25Z),
    D25Z(SignagePanelEnums.SlabTypes.D25Z),
    S25K(SignagePanelEnums.SlabTypes.S25K),
    D25K(SignagePanelEnums.SlabTypes.D25K),
    S25T(SignagePanelEnums.SlabTypes.S25T),
    D25T(SignagePanelEnums.SlabTypes.D25T),
    S25M(SignagePanelEnums.SlabTypes.S25M),
    CR200J(SignagePanelEnums.SlabTypes.CR200J),
    DCR200J(SignagePanelEnums.SlabTypes.DCR200J);

    private static final SlabTypes[] VALUES = values();
    private final SignagePanelEnums.SlabTypes core;

    SlabTypes(SignagePanelEnums.SlabTypes core) {
        this.core = core;
    }

    public SignagePanelEnums.SlabTypes core() {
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

    public static SlabTypes fromCore(SignagePanelEnums.SlabTypes core) {
        return core == null ? S25B : VALUES[core.ordinal()];
    }

    public static SlabTypes encode(String str) {
        return fromCore(SignagePanelEnums.SlabTypes.encode(str));
    }
}
