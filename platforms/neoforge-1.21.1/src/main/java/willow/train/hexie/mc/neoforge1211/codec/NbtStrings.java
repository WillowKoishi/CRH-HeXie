package willow.train.hexie.mc.neoforge1211.codec;

import java.nio.charset.StandardCharsets;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import willow.train.hexie.base.text.DisplayText;

/** Preserve ordinary NBT string tags, switching to UTF-8 byte arrays only for longer values. */
final class NbtStrings {
    private NbtStrings() {}

    static String read(CompoundTag tag, String key) {
        return tag.contains(key, Tag.TAG_BYTE_ARRAY)
                ? new String(tag.getByteArray(key), StandardCharsets.UTF_8) : tag.getString(key);
    }

    static void write(CompoundTag tag, String key, String value) {
        if (DisplayText.fitsModifiedUtf(value)) tag.putString(key, value);
        else tag.putByteArray(key, value.getBytes(StandardCharsets.UTF_8));
    }
}
