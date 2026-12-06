package willow.train.hexie.core.paint;

import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.Nullable;

/**
 * A saved custom livery preset registered on the server, synced to clients, and displayed in Creative Mode inventory.
 * Supports flat Free Paint panels ({@link FreePaintConfig}), Free Paint roofs ({@link FreePaintRoofConfig}),
 * and Free Paint omni blocks ({@link FreePaintOmniConfig}).
 */
public record PaintPresetEntry(
        String id,
        String name,
        FreePaintConfig config,
        @Nullable FreePaintRoofConfig roofConfig,
        @Nullable FreePaintOmniConfig omniConfig,
        String authorName,
        long updatedAtEpochMs
) {
    /** Backwards-compatible 5-arg constructor for flat panel presets. */
    public PaintPresetEntry(String id, String name, FreePaintConfig config, String authorName, long updatedAtEpochMs) {
        this(id, name, config, null, null, authorName, updatedAtEpochMs);
    }

    /** Backwards-compatible 6-arg constructor. */
    public PaintPresetEntry(String id, String name, FreePaintConfig config, @Nullable FreePaintRoofConfig roofConfig,
                            String authorName, long updatedAtEpochMs) {
        this(id, name, config, roofConfig, null, authorName, updatedAtEpochMs);
    }

    public static PaintPresetEntry ofRoof(String id, String name, FreePaintRoofConfig roofConfig,
                                          String authorName, long updatedAtEpochMs) {
        FreePaintRoofConfig safe = roofConfig != null ? roofConfig : FreePaintRoofConfig.DEFAULT;
        return new PaintPresetEntry(id, name, FreePaintConfig.DEFAULT, safe.withPreset(id, name), null, authorName, updatedAtEpochMs);
    }

    public static PaintPresetEntry ofOmni(String id, String name, FreePaintOmniConfig omniConfig,
                                          String authorName, long updatedAtEpochMs) {
        FreePaintOmniConfig safe = omniConfig != null ? omniConfig : FreePaintOmniConfig.DEFAULT;
        return new PaintPresetEntry(id, name, FreePaintConfig.DEFAULT, null, safe.withPreset(id, name), authorName, updatedAtEpochMs);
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

    public boolean isOmni() {
        return omniConfig != null;
    }

    public boolean isFlatPanel() {
        return roofConfig == null && omniConfig == null;
    }

    public Set<String> allReferencedHashes() {
        if (roofConfig != null) return roofConfig.allReferencedHashes();
        if (omniConfig != null) return omniConfig.allReferencedHashes();
        return config.allReferencedHashes();
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Id", id);
        tag.putString("Name", name);
        if (roofConfig != null) {
            tag.putString("PresetKind", "roof");
            tag.put(FreePaintRoofConfig.NBT_KEY, roofConfig.writeNbt());
        } else if (omniConfig != null) {
            tag.putString("PresetKind", "omni");
            tag.put(FreePaintOmniConfig.NBT_KEY, omniConfig.writeNbt());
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
        String kind = tag.getString("PresetKind");
        if ("roof".equals(kind) || tag.contains(FreePaintRoofConfig.NBT_KEY, CompoundTag.TAG_COMPOUND)) {
            FreePaintRoofConfig rcfg = FreePaintRoofConfig.readNbt(tag);
            return PaintPresetEntry.ofRoof(id, name, rcfg, author, ts);
        }
        if ("omni".equals(kind) || tag.contains(FreePaintOmniConfig.NBT_KEY, CompoundTag.TAG_COMPOUND)) {
            FreePaintOmniConfig ocfg = FreePaintOmniConfig.readNbt(tag);
            return PaintPresetEntry.ofOmni(id, name, ocfg, author, ts);
        }
        FreePaintConfig cfg = FreePaintConfig.readNbt(tag);
        return new PaintPresetEntry(id, name, cfg.withPreset(id, name), null, null, author, ts);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(id, 64);
        buf.writeUtf(name, PaintLimits.MAX_PRESET_NAME_LENGTH);
        int kind = roofConfig != null ? 1 : (omniConfig != null ? 2 : 0);
        buf.writeByte(kind);
        if (kind == 1) {
            roofConfig.encode(buf);
        } else if (kind == 2) {
            omniConfig.encode(buf);
        } else {
            config.encode(buf);
        }
        buf.writeUtf(authorName, 64);
        buf.writeLong(updatedAtEpochMs);
    }

    public static PaintPresetEntry decode(FriendlyByteBuf buf) {
        String id = buf.readUtf(64);
        String name = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        int kind = buf.readByte();
        if (kind == 1) {
            FreePaintRoofConfig rcfg = FreePaintRoofConfig.decode(buf);
            String author = buf.readUtf(64);
            long ts = buf.readLong();
            return PaintPresetEntry.ofRoof(id, name, rcfg, author, ts);
        }
        if (kind == 2) {
            FreePaintOmniConfig ocfg = FreePaintOmniConfig.decode(buf);
            String author = buf.readUtf(64);
            long ts = buf.readLong();
            return PaintPresetEntry.ofOmni(id, name, ocfg, author, ts);
        }
        FreePaintConfig cfg = FreePaintConfig.decode(buf);
        String author = buf.readUtf(64);
        long ts = buf.readLong();
        return new PaintPresetEntry(id, name, cfg.withPreset(id, name), null, null, author, ts);
    }
}
