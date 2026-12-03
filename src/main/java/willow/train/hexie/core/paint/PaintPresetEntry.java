package willow.train.hexie.core.paint;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * A saved custom livery preset registered on the server, synced to clients, and displayed in Creative Mode inventory.
 */
public record PaintPresetEntry(
        String id,
        String name,
        FreePaintConfig config,
        String authorName,
        long updatedAtEpochMs
) {
    public PaintPresetEntry {
        id = id != null ? id.trim() : "";
        name = PaintLimits.sanitizePresetName(name);
        config = config != null ? config : FreePaintConfig.DEFAULT;
        authorName = authorName != null ? authorName.trim() : "";
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Id", id);
        tag.putString("Name", name);
        tag.put(FreePaintConfig.NBT_KEY, config.writeNbt());
        tag.putString("Author", authorName);
        tag.putLong("UpdatedAt", updatedAtEpochMs);
        return tag;
    }

    public static PaintPresetEntry readNbt(CompoundTag tag) {
        if (tag == null) return null;
        String id = tag.getString("Id");
        if (id.isEmpty()) return null;
        String name = tag.getString("Name");
        FreePaintConfig cfg = FreePaintConfig.readNbt(tag);
        String author = tag.getString("Author");
        long ts = tag.getLong("UpdatedAt");
        return new PaintPresetEntry(id, name, cfg.withPreset(id, name), author, ts);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(id, 64);
        buf.writeUtf(name, PaintLimits.MAX_PRESET_NAME_LENGTH);
        config.encode(buf);
        buf.writeUtf(authorName, 64);
        buf.writeLong(updatedAtEpochMs);
    }

    public static PaintPresetEntry decode(FriendlyByteBuf buf) {
        String id = buf.readUtf(64);
        String name = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        FreePaintConfig cfg = FreePaintConfig.decode(buf);
        String author = buf.readUtf(64);
        long ts = buf.readLong();
        return new PaintPresetEntry(id, name, cfg.withPreset(id, name), author, ts);
    }
}
