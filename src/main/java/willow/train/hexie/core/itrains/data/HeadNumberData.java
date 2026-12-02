package willow.train.hexie.core.itrains.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.core.itrains.iTrainsPresets;

/** Head / locomotive plate numbers (CRH2 & SS7D). */
public record HeadNumberData(
        boolean applyCrh2,
        String crh2Number,
        boolean applySs7d,
        String ss7dDigits,
        String ss7dBureau,
        String ss7dDepot,
        boolean ss7dDepotVisible,
        boolean ss7dSecondEnd) {

    public static final HeadNumberData DEFAULT = new HeadNumberData(
            true, "", true, "0001", "", "", true, false);

    public HeadNumberData sanitized() {
        String digits = iTrainsPresets.validSs7dDigits(ss7dDigits) ? ss7dDigits : "0001";
        String bureau = iTrainsPresets.clean(ss7dBureau, iTrainsPresets.MAX_SS7D_UNIT).strip();
        String depot = iTrainsPresets.clean(ss7dDepot, iTrainsPresets.MAX_SS7D_UNIT).strip();
        return new HeadNumberData(
                applyCrh2,
                iTrainsPresets.clean(crh2Number, iTrainsPresets.MAX_HEAD_NUMBER),
                applySs7d,
                digits,
                bureau,
                depot,
                ss7dDepotVisible,
                ss7dSecondEnd);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("ApplyCrh2", applyCrh2);
        tag.putString("Crh2Number", crh2Number);
        tag.putBoolean("ApplySs7d", applySs7d);
        tag.putString("Ss7dDigits", ss7dDigits);
        tag.putString("Ss7dBureau", ss7dBureau);
        tag.putString("Ss7dDepot", ss7dDepot);
        tag.putBoolean("Ss7dDepotVisible", ss7dDepotVisible);
        tag.putBoolean("Ss7dSecondEnd", ss7dSecondEnd);
        return tag;
    }

    public static HeadNumberData readNbt(CompoundTag tag) {
        return new HeadNumberData(
                !tag.contains("ApplyCrh2", Tag.TAG_BYTE) || tag.getBoolean("ApplyCrh2"),
                tag.getString("Crh2Number"),
                !tag.contains("ApplySs7d", Tag.TAG_BYTE) || tag.getBoolean("ApplySs7d"),
                tag.contains("Ss7dDigits", Tag.TAG_STRING) ? tag.getString("Ss7dDigits") : "0001",
                tag.getString("Ss7dBureau"),
                tag.getString("Ss7dDepot"),
                !tag.contains("Ss7dDepotVisible", Tag.TAG_BYTE) || tag.getBoolean("Ss7dDepotVisible"),
                tag.getBoolean("Ss7dSecondEnd"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeBoolean(applyCrh2);
        buf.writeUtf(crh2Number, iTrainsPresets.MAX_HEAD_NUMBER);
        buf.writeBoolean(applySs7d);
        buf.writeUtf(ss7dDigits, 4);
        buf.writeUtf(ss7dBureau, iTrainsPresets.MAX_SS7D_UNIT);
        buf.writeUtf(ss7dDepot, iTrainsPresets.MAX_SS7D_UNIT);
        buf.writeBoolean(ss7dDepotVisible);
        buf.writeBoolean(ss7dSecondEnd);
    }

    public static HeadNumberData readBuf(FriendlyByteBuf buf) {
        return new HeadNumberData(
                buf.readBoolean(),
                buf.readUtf(iTrainsPresets.MAX_HEAD_NUMBER),
                buf.readBoolean(),
                buf.readUtf(4),
                buf.readUtf(iTrainsPresets.MAX_SS7D_UNIT),
                buf.readUtf(iTrainsPresets.MAX_SS7D_UNIT),
                buf.readBoolean(),
                buf.readBoolean());
    }
}
