package willow.train.hexie.core.itrains.data;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Unified carriage floor height (10..30, tenths of a block; 24 = original rail height)
 * plus independent per-bogey longitudinal offset (-8..8) and reverse flags.
 */
public record BogeyData(
        int floorHeight,
        List<BogeyEntryData> entries) {

    public static final int MIN_HEIGHT = 10;
    public static final int DEFAULT_HEIGHT = 20;
    public static final int ORIGINAL_HEIGHT = 24;
    public static final int MAX_HEIGHT = 30;
    public static final int MAX_BOGEYS = 16;

    public static final BogeyData DEFAULT = new BogeyData(DEFAULT_HEIGHT, List.of());

    public BogeyData {
        floorHeight = Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, floorHeight));
        if (entries == null || entries.isEmpty()) {
            entries = List.of();
        } else {
            int cap = Math.min(MAX_BOGEYS, entries.size());
            List<BogeyEntryData> copy = new ArrayList<>(cap);
            for (int i = 0; i < cap; i++) {
                BogeyEntryData entry = entries.get(i);
                copy.add(entry == null ? BogeyEntryData.DEFAULT : entry.sanitized());
            }
            entries = List.copyOf(copy);
        }
    }

    public BogeyData sanitized() {
        return new BogeyData(floorHeight, entries);
    }

    public BogeyData withFloorHeight(int height) {
        return new BogeyData(height, entries);
    }

    public BogeyData withEntry(int index, BogeyEntryData updated) {
        if (index < 0 || index >= entries.size()) return this;
        List<BogeyEntryData> next = new ArrayList<>(entries);
        next.set(index, updated == null ? BogeyEntryData.DEFAULT : updated.sanitized());
        return new BogeyData(floorHeight, next);
    }

    /** Merges saved template bogey settings onto the current carriage's actual bogey slots. */
    public BogeyData mergeTemplateOntoCurrent(BogeyData template) {
        if (template == null) return this;
        List<BogeyEntryData> merged = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            BogeyEntryData cur = entries.get(i);
            if (i < template.entries.size()) {
                BogeyEntryData tpl = template.entries.get(i);
                merged.add(new BogeyEntryData(tpl.longitudinal(), tpl.reversed(), cur.sideKey(), cur.nearest()));
            } else {
                merged.add(cur);
            }
        }
        return new BogeyData(template.floorHeight(), merged);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("FloorHeight", floorHeight);
        ListTag list = new ListTag();
        for (BogeyEntryData entry : entries) {
            list.add(entry.writeNbt());
        }
        tag.put("Entries", list);
        return tag;
    }

    public static BogeyData readNbt(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return DEFAULT;
        int height = tag.contains("FloorHeight", Tag.TAG_ANY_NUMERIC)
                ? tag.getInt("FloorHeight") : DEFAULT_HEIGHT;
        List<BogeyEntryData> list = new ArrayList<>();
        if (tag.contains("Entries", Tag.TAG_LIST)) {
            ListTag raw = tag.getList("Entries", Tag.TAG_COMPOUND);
            int cap = Math.min(MAX_BOGEYS, raw.size());
            for (int i = 0; i < cap; i++) {
                list.add(BogeyEntryData.readNbt(raw.getCompound(i)));
            }
        }
        return new BogeyData(height, list);
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeVarInt(floorHeight);
        buf.writeVarInt(entries.size());
        for (BogeyEntryData entry : entries) {
            entry.writeBuf(buf);
        }
    }

    public static BogeyData readBuf(FriendlyByteBuf buf) {
        int height = buf.readVarInt();
        int count = Math.max(0, Math.min(MAX_BOGEYS, buf.readVarInt()));
        List<BogeyEntryData> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(BogeyEntryData.readBuf(buf));
        }
        return new BogeyData(height, list);
    }
}
