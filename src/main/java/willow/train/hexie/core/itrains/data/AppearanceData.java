package willow.train.hexie.core.itrains.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/** Brush-toggleable carriage appearance variants (25Z mid, 25Z level window, SS7D carport). */
public record AppearanceData(
        boolean applyMid25z,
        int mid25zType,
        boolean applyWindow25z,
        int window25zType,
        boolean applySs7dCarport,
        boolean ss7dCarportAlternate) {

    public static final AppearanceData DEFAULT = new AppearanceData(
            false, 0, false, 0, false, false);

    public AppearanceData sanitized() {
        return new AppearanceData(
                applyMid25z,
                Math.max(0, Math.min(2, mid25zType)),
                applyWindow25z,
                Math.max(0, Math.min(1, window25zType)),
                applySs7dCarport,
                ss7dCarportAlternate);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("ApplyMid25z", applyMid25z);
        tag.putInt("Mid25zType", mid25zType);
        tag.putBoolean("ApplyWindow25z", applyWindow25z);
        tag.putInt("Window25zType", window25zType);
        tag.putBoolean("ApplySs7dCarport", applySs7dCarport);
        tag.putBoolean("Ss7dCarportAlternate", ss7dCarportAlternate);
        return tag;
    }

    public static AppearanceData readNbt(CompoundTag tag) {
        return new AppearanceData(
                tag.getBoolean("ApplyMid25z"),
                tag.getInt("Mid25zType"),
                tag.getBoolean("ApplyWindow25z"),
                tag.getInt("Window25zType"),
                tag.getBoolean("ApplySs7dCarport"),
                tag.getBoolean("Ss7dCarportAlternate"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeBoolean(applyMid25z);
        buf.writeVarInt(mid25zType);
        buf.writeBoolean(applyWindow25z);
        buf.writeVarInt(window25zType);
        buf.writeBoolean(applySs7dCarport);
        buf.writeBoolean(ss7dCarportAlternate);
    }

    public static AppearanceData readBuf(FriendlyByteBuf buf) {
        return new AppearanceData(
                buf.readBoolean(),
                buf.readVarInt(),
                buf.readBoolean(),
                buf.readVarInt(),
                buf.readBoolean(),
                buf.readBoolean());
    }
}
