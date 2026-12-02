package willow.train.hexie.core.itrains.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.core.itrains.iTrainsPresets;

/** Speed limit sign data (TrainSpeedSignEntity). */
public record TrainSpeedData(
        String content,
        int color,
        boolean applyLayout,
        float xOffset,
        float yOffset,
        boolean xRevert,
        boolean yRevert) {

    public static final TrainSpeedData DEFAULT = new TrainSpeedData(
            "120 km/h", iTrainsPresets.RED, false, 0.0f, 0.0f, false, false);

    public TrainSpeedData sanitized() {
        float sx = Float.isFinite(xOffset) ? Math.max(-4.0f, Math.min(4.0f, xOffset)) : 0.0f;
        float sy = Float.isFinite(yOffset) ? Math.max(-4.0f, Math.min(4.0f, yOffset)) : 0.0f;
        return new TrainSpeedData(
                iTrainsPresets.clean(content, iTrainsPresets.MAX_SIGN_TEXT),
                color & 0xFFFFFF,
                applyLayout,
                sx,
                sy,
                xRevert,
                yRevert);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Content", content);
        tag.putInt("Color", color);
        tag.putBoolean("ApplyLayout", applyLayout);
        tag.putFloat("XOffset", xOffset);
        tag.putFloat("YOffset", yOffset);
        tag.putBoolean("XRevert", xRevert);
        tag.putBoolean("YRevert", yRevert);
        return tag;
    }

    public static TrainSpeedData readNbt(CompoundTag tag) {
        return new TrainSpeedData(
                tag.contains("Content", Tag.TAG_STRING) ? tag.getString("Content") : "120 km/h",
                tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : iTrainsPresets.RED,
                tag.getBoolean("ApplyLayout"),
                tag.contains("XOffset", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("XOffset") : 0.0f,
                tag.contains("YOffset", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("YOffset") : 0.0f,
                tag.getBoolean("XRevert"),
                tag.getBoolean("YRevert"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeUtf(content, iTrainsPresets.MAX_SIGN_TEXT);
        buf.writeInt(color);
        buf.writeBoolean(applyLayout);
        buf.writeFloat(xOffset);
        buf.writeFloat(yOffset);
        buf.writeBoolean(xRevert);
        buf.writeBoolean(yRevert);
    }

    public static TrainSpeedData readBuf(FriendlyByteBuf buf) {
        return new TrainSpeedData(
                buf.readUtf(iTrainsPresets.MAX_SIGN_TEXT),
                buf.readInt(),
                buf.readBoolean(),
                buf.readFloat(),
                buf.readFloat(),
                buf.readBoolean(),
                buf.readBoolean());
    }
}
