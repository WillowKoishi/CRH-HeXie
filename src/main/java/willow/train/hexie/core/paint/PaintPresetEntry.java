package willow.train.hexie.core.paint;

import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.Nullable;

/**
 * A saved custom livery preset registered on the server, synced to clients, and displayed in Creative Mode inventory.
 * Supports both flat Free Paint panels ({@link FreePaintConfig}) and Free Paint roofs ({@link FreePaintRoofConfig}).
 */
public record PaintPresetEntry(
        String id,
        String name,
        FreePaintConfig config,
        @Nullable FreePaintRoofConfig roofConfig,
        String authorName,
        long updatedAtEpochMs
) {
    /** Backwards-compatible 5-arg constructor for flat panel presets. */
    public PaintPresetEntry(String id, String name, FreePaintConfig config, String authorName, long updatedAtEpochMs) {
        this(id, name, config, null, authorName, updatedAtEpochMs);
    }

    public static PaintPresetEntry ofRoof(String id, String name, FreePaintRoofConfig roofConfig,
                                          String authorName, long updatedAtEpochMs) {
        FreePaintRoofConfig safe = roofConfig != null ? roofConfig : FreePaintRoofConfig.DEFAULT;
        return new PaintPresetEntry(id, name, FreePaintConfig.DEFAULT, safe.withPreset(id, name), authorName, updatedAtEpochMs);
    }

    public PaintPresetEntry {
        id = id != null ? id.trim() : "";
        name = PaintLimits.sanitizePresetName(name);
        config = config != null ? config : FreePaintConfig.DEFAULT;
        authorName = authorName != null ? authorName.trim() : "";
    }

    public boolean isRoof() {
        return roofConfig != null;
    }

    public Set<String> allReferencedHashes() {
        return roofConfig != null ? roofConfig.allReferencedHashes() : config.allReferencedHashes();
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Id", id);
        tag.putString("Name", name);
        if (roofConfig != null) {
            tag.putString("PresetKind", "roof");
            tag.put(FreePaintRoofConfig.NBT_KEY, roofConfig.writeNbt());
        } else {
            tag.put(FreePaintConfig.NBT_KEY, config.writeNbt());
        }
        tag.putString("Author", authorName);
        tag.putLong("UpdatedAt", updatedAtEpochMs);
        return tag;
    }

    public static PaintPresetEntry readNbt(CompoundTag tag) {
        if (tag == null) return null;
        String id = tag.getString("Id");
        if (id.isEmpty()) return null;
        String name = tag.getString("Name");
        String author = tag.getString("Author");
        long ts = tag.getLong("UpdatedAt");
        if ("roof".equals(tag.getString("PresetKind")) || tag.contains(FreePaintRoofConfig.NBT_KEY, CompoundTag.TAG_COMPOUND)) {
            FreePaintRoofConfig rcfg = FreePaintRoofConfig.readNbt(tag);
            return PaintPresetEntry.ofRoof(id, name, rcfg, author, ts);
        }
        FreePaintConfig cfg = FreePaintConfig.readNbt(tag);
        return new PaintPresetEntry(id, name, cfg.withPreset(id, name), null, author, ts);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(id, 64);
        buf.writeUtf(name, PaintLimits.MAX_PRESET_NAME_LENGTH);
        buf.writeBoolean(roofConfig != null);
        if (roofConfig != null) {
            roofConfig.encode(buf);
        } else {
            config.encode(buf);
        }
        buf.writeUtf(authorName, 64);
        buf.writeLong(updatedAtEpochMs);
    }

    public static PaintPresetEntry decode(FriendlyByteBuf buf) {
        String id = buf.readUtf(64);
        String name = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        boolean roof = buf.readBoolean();
        if (roof) {
            FreePaintRoofConfig rcfg = FreePaintRoofConfig.decode(buf);
            String author = buf.readUtf(64);
            long ts = buf.readLong();
            return PaintPresetEntry.ofRoof(id, name, rcfg, author, ts);
        }
        FreePaintConfig cfg = FreePaintConfig.decode(buf);
        String author = buf.readUtf(64);
        long ts = buf.readLong();
        return new PaintPresetEntry(id, name, cfg.withPreset(id, name), null, author, ts);
    }
}
