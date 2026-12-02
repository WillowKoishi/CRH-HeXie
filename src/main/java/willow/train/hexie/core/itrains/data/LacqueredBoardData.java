package willow.train.hexie.core.itrains.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.core.itrains.iTrainsPresets;

/** Route / destination board data (LacqueredBoardEntity). */
public record LacqueredBoardData(
        String leftChs,
        String rightChs,
        String leftPinyin,
        String rightPinyin,
        String trainType,
        String trainNo,
        int beltColor,
        int textColor,
        int pinyinColor,
        boolean applyXOffset,
        double xOffset) {

    public static final LacqueredBoardData DEFAULT = new LacqueredBoardData(
            "", "", "", "", "", "", iTrainsPresets.RED, 0x000000, 0xFFFFFF, false, 0.0);

    public LacqueredBoardData sanitized() {
        double safeOffset = Double.isFinite(xOffset) ? Math.max(-4.0, Math.min(4.0, xOffset)) : 0.0;
        return new LacqueredBoardData(
                iTrainsPresets.clean(leftChs, iTrainsPresets.MAX_SIGN_TEXT),
                iTrainsPresets.clean(rightChs, iTrainsPresets.MAX_SIGN_TEXT),
                iTrainsPresets.clean(leftPinyin, iTrainsPresets.MAX_SIGN_TEXT),
                iTrainsPresets.clean(rightPinyin, iTrainsPresets.MAX_SIGN_TEXT),
                iTrainsPresets.clean(trainType, iTrainsPresets.MAX_SIGN_TEXT),
                iTrainsPresets.clean(trainNo, iTrainsPresets.MAX_SIGN_TEXT),
                beltColor & 0xFFFFFF,
                textColor & 0xFFFFFF,
                pinyinColor & 0xFFFFFF,
                applyXOffset,
                safeOffset);
    }

    public String[] toMessages() {
        return new String[] { leftChs, rightChs, leftPinyin, rightPinyin, trainType, trainNo };
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("LeftChs", leftChs);
        tag.putString("RightChs", rightChs);
        tag.putString("LeftPinyin", leftPinyin);
        tag.putString("RightPinyin", rightPinyin);
        tag.putString("TrainType", trainType);
        tag.putString("TrainNo", trainNo);
        tag.putInt("BeltColor", beltColor);
        tag.putInt("TextColor", textColor);
        tag.putInt("PinyinColor", pinyinColor);
        tag.putBoolean("ApplyXOffset", applyXOffset);
        tag.putDouble("XOffset", xOffset);
        return tag;
    }

    public static LacqueredBoardData readNbt(CompoundTag tag) {
        return new LacqueredBoardData(
                tag.getString("LeftChs"),
                tag.getString("RightChs"),
                tag.getString("LeftPinyin"),
                tag.getString("RightPinyin"),
                tag.getString("TrainType"),
                tag.getString("TrainNo"),
                tag.contains("BeltColor", Tag.TAG_ANY_NUMERIC) ? tag.getInt("BeltColor") : iTrainsPresets.RED,
                tag.contains("TextColor", Tag.TAG_ANY_NUMERIC) ? tag.getInt("TextColor") : 0x000000,
                tag.contains("PinyinColor", Tag.TAG_ANY_NUMERIC) ? tag.getInt("PinyinColor") : 0xFFFFFF,
                tag.getBoolean("ApplyXOffset"),
                tag.contains("XOffset", Tag.TAG_ANY_NUMERIC) ? tag.getDouble("XOffset") : 0.0);
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeUtf(leftChs, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(rightChs, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(leftPinyin, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(rightPinyin, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(trainType, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(trainNo, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeInt(beltColor);
        buf.writeInt(textColor);
        buf.writeInt(pinyinColor);
        buf.writeBoolean(applyXOffset);
        buf.writeDouble(xOffset);
    }

    public static LacqueredBoardData readBuf(FriendlyByteBuf buf) {
        return new LacqueredBoardData(
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readInt(),
                buf.readInt(),
                buf.readInt(),
                buf.readBoolean(),
                buf.readDouble());
    }
}
