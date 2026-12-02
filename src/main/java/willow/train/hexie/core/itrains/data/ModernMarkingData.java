package willow.train.hexie.core.itrains.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.core.itrains.iTrainsPresets;

/**
 * Supports both 5-field 25Z-style carriage lettering (type25zMode=true) and
 * legacy 3-field EMU lettering (type25zMode=false) on VehicleMarkings panels.
 */
public record ModernMarkingData(
        boolean type25zMode,
        String typeChs,
        String typePinyin,
        String typeAbbr,
        String subType,
        String number,
        String legacyNumber,
        String legacyChinese,
        String legacyEnglish,
        int color,
        boolean descriptionLeft) {

    public static final ModernMarkingData DEFAULT = new ModernMarkingData(
            true, "", "", "", "", "", "", "", "", iTrainsPresets.RED, false);

    public ModernMarkingData sanitized() {
        return new ModernMarkingData(
                type25zMode,
                iTrainsPresets.clean(typeChs, iTrainsPresets.MAX_MARKING_TEXT),
                iTrainsPresets.clean(typePinyin, iTrainsPresets.MAX_MARKING_TEXT),
                iTrainsPresets.clean(typeAbbr, iTrainsPresets.MAX_MARKING_TEXT),
                iTrainsPresets.clean(subType, iTrainsPresets.MAX_MARKING_TEXT),
                iTrainsPresets.clean(number, iTrainsPresets.MAX_MARKING_TEXT),
                iTrainsPresets.clean(legacyNumber, iTrainsPresets.MAX_MARKING_TEXT),
                iTrainsPresets.clean(legacyChinese, iTrainsPresets.MAX_MARKING_TEXT),
                iTrainsPresets.clean(legacyEnglish, iTrainsPresets.MAX_MARKING_TEXT),
                color & 0xFFFFFF,
                descriptionLeft);
    }

    public String[] toLegacyFields() {
        return new String[] { legacyNumber, legacyChinese, legacyEnglish };
    }

    public String[] to25zFields() {
        return new String[] { typeChs, typePinyin, typeAbbr, subType, number };
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("Type25ZMode", type25zMode);
        tag.putString("TypeChs", typeChs);
        tag.putString("TypePinyin", typePinyin);
        tag.putString("TypeAbbr", typeAbbr);
        tag.putString("SubType", subType);
        tag.putString("Number", number);
        tag.putString("LegacyNumber", legacyNumber);
        tag.putString("LegacyChinese", legacyChinese);
        tag.putString("LegacyEnglish", legacyEnglish);
        tag.putInt("Color", color);
        tag.putBoolean("DescriptionLeft", descriptionLeft);
        return tag;
    }

    public static ModernMarkingData readNbt(CompoundTag tag) {
        return new ModernMarkingData(
                !tag.contains("Type25ZMode", Tag.TAG_BYTE) || tag.getBoolean("Type25ZMode"),
                tag.getString("TypeChs"),
                tag.getString("TypePinyin"),
                tag.getString("TypeAbbr"),
                tag.getString("SubType"),
                tag.getString("Number"),
                tag.getString("LegacyNumber"),
                tag.getString("LegacyChinese"),
                tag.getString("LegacyEnglish"),
                tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : iTrainsPresets.RED,
                tag.getBoolean("DescriptionLeft"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeBoolean(type25zMode);
        buf.writeUtf(typeChs, iTrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(typePinyin, iTrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(typeAbbr, iTrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(subType, iTrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(number, iTrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(legacyNumber, iTrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(legacyChinese, iTrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(legacyEnglish, iTrainsPresets.MAX_MARKING_TEXT);
        buf.writeInt(color);
        buf.writeBoolean(descriptionLeft);
    }

    public static ModernMarkingData readBuf(FriendlyByteBuf buf) {
        return new ModernMarkingData(
                buf.readBoolean(),
                buf.readUtf(iTrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(iTrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(iTrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(iTrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(iTrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(iTrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(iTrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(iTrainsPresets.MAX_MARKING_TEXT),
                buf.readInt(),
                buf.readBoolean());
    }
}
