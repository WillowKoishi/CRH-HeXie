package willow.train.hexie.core.itrains.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.core.itrains.iTrainsPresets;

/** Legacy carriage type/number sign data (CarriageTypeSignEntity). */
public record CarriageTypeData(
        String typeChs,
        String typePinyin,
        String typeAbbr,
        String subType,
        String number,
        int color,
        boolean applyMirror,
        boolean mirror) {

    public static final CarriageTypeData DEFAULT = new CarriageTypeData(
            "", "", "", "", "", iTrainsPresets.YELLOW, false, false);

    public CarriageTypeData sanitized() {
        return new CarriageTypeData(
                iTrainsPresets.clean(typeChs, iTrainsPresets.MAX_SIGN_TEXT),
                iTrainsPresets.clean(typePinyin, iTrainsPresets.MAX_SIGN_TEXT),
                iTrainsPresets.clean(typeAbbr, iTrainsPresets.MAX_SIGN_TEXT),
                iTrainsPresets.clean(subType, iTrainsPresets.MAX_SIGN_TEXT),
                iTrainsPresets.clean(number, iTrainsPresets.MAX_SIGN_TEXT),
                color & 0xFFFFFF,
                applyMirror,
                mirror);
    }

    public String[] toMessages() {
        return new String[] { typeChs, typePinyin, typeAbbr, subType, number };
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("a", typeChs);
        tag.putString("b", typePinyin);
        tag.putString("c", typeAbbr);
        tag.putString("d", subType);
        tag.putString("e", number);
        tag.putInt("Color", color);
        tag.putBoolean("ApplyMirror", applyMirror);
        tag.putBoolean("Mirror", mirror);
        return tag;
    }

    public static CarriageTypeData readNbt(CompoundTag tag) {
        return new CarriageTypeData(
                tag.getString("a"),
                tag.getString("b"),
                tag.getString("c"),
                tag.getString("d"),
                tag.getString("e"),
                tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : iTrainsPresets.YELLOW,
                tag.getBoolean("ApplyMirror"),
                tag.getBoolean("Mirror"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeUtf(typeChs, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(typePinyin, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(typeAbbr, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(subType, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(number, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeInt(color);
        buf.writeBoolean(applyMirror);
        buf.writeBoolean(mirror);
    }

    public static CarriageTypeData readBuf(FriendlyByteBuf buf) {
        return new CarriageTypeData(
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readInt(),
                buf.readBoolean(),
                buf.readBoolean());
    }
}
