package willow.train.hexie.core.itrains.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.core.itrains.iTrainsPresets;

/** Coach number plaque data (CarriageNoSignEntity). */
public record CarriageNoData(String message, int color, boolean applySide, boolean leftSide) {
    public static final CarriageNoData DEFAULT = new CarriageNoData("0", iTrainsPresets.RED, false, true);

    public CarriageNoData sanitized() {
        return new CarriageNoData(
                iTrainsPresets.clean(message, iTrainsPresets.MAX_SIGN_TEXT),
                color & 0xFFFFFF,
                applySide,
                leftSide);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Message", message);
        tag.putInt("Color", color);
        tag.putBoolean("ApplySide", applySide);
        tag.putBoolean("LeftSide", leftSide);
        return tag;
    }

    public static CarriageNoData readNbt(CompoundTag tag) {
        return new CarriageNoData(
                tag.contains("Message", Tag.TAG_STRING) ? tag.getString("Message") : "0",
                tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : iTrainsPresets.RED,
                tag.getBoolean("ApplySide"),
                !tag.contains("LeftSide", Tag.TAG_BYTE) || tag.getBoolean("LeftSide"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeUtf(message, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeInt(color);
        buf.writeBoolean(applySide);
        buf.writeBoolean(leftSide);
    }

    public static CarriageNoData readBuf(FriendlyByteBuf buf) {
        return new CarriageNoData(
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readInt(),
                buf.readBoolean(),
                buf.readBoolean());
    }
}
