package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.util.StringRepresentable;

/** Save-compatible slab/floor material enum for {@link TrainSpeedSignBlock}. */
public enum SlabTypes implements StringRepresentable {
    S25B("s25b"),
    D25B("d25b"),
    S25G("s25g"),
    D25G("d25g"),
    S25Z("s25z"),
    D25Z("d25z"),
    S25K("s25k"),
    D25K("d25k"),
    S25T("s25t"),
    D25T("d25t"),
    S25M("s25m"),
    CR200J("cr200j"),
    DCR200J("dcr200j");

    private final String serializedName;

    SlabTypes(String serializedName) {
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
