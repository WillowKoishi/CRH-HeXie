package willow.train.hexie.mc.neoforge1211.running;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.common.util.INBTSerializable;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Persistent per-chunk table of arbitrary-block {@link BogeyAttachmentPayload} attachments
 * created by {@link BogeyToolItem}. Stored via {@link BogeyAttachments#CHUNK_BOGEYS}.
 */
public final class ChunkBogeyData implements INBTSerializable<CompoundTag> {
    private static final String KEY_ENTRIES = "Entries";
    private final Map<BlockPos, BogeyAttachmentPayload> byPos = new LinkedHashMap<>();

    public synchronized Optional<BogeyAttachmentPayload> get(BlockPos pos) {
        return pos == null ? Optional.empty() : Optional.ofNullable(byPos.get(pos));
    }

    public synchronized List<BogeyAttachmentPayload> allEntries() {
        return byPos.isEmpty() ? List.of() : List.copyOf(byPos.values());
    }

    public synchronized boolean isEmpty() {
        return byPos.isEmpty();
    }

    public synchronized Optional<BogeyAttachmentPayload> put(BogeyAttachmentPayload payload) {
        if (payload == null) return Optional.empty();
        BlockPos pos = new BlockPos(payload.anchorCell().x(), payload.anchorCell().y(), payload.anchorCell().z());
        return Optional.ofNullable(byPos.put(pos, payload));
    }

    public synchronized Optional<BogeyAttachmentPayload> remove(BlockPos pos) {
        return pos == null ? Optional.empty() : Optional.ofNullable(byPos.remove(pos));
    }

    public synchronized boolean removeById(BlockPos pos, UUID id) {
        if (pos == null || id == null) return false;
        BogeyAttachmentPayload existing = byPos.get(pos);
        if (existing != null && id.equals(existing.id())) {
            byPos.remove(pos);
            return true;
        }
        return false;
    }

    public synchronized void replaceAll(List<BogeyAttachmentPayload> entries) {
        byPos.clear();
        if (entries == null) return;
        for (BogeyAttachmentPayload bp : entries) {
            if (bp == null) continue;
            BlockPos pos = new BlockPos(bp.anchorCell().x(), bp.anchorCell().y(), bp.anchorCell().z());
            byPos.put(pos, bp);
        }
    }

    @Override
    public synchronized CompoundTag serializeNBT(HolderLookup.Provider provider) {
        CompoundTag root = new CompoundTag();
        ListTag list = new ListTag();
        for (BogeyAttachmentPayload bp : byPos.values()) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Id", bp.id());
            tag.putInt("X", bp.anchorCell().x());
            tag.putInt("Y", bp.anchorCell().y());
            tag.putInt("Z", bp.anchorCell().z());
            tag.putBoolean("XAxis", bp.xAxis());
            BogeyCellData bd = bp.bogey();
            tag.putString("Type", bd.bogeyTypeId());
            tag.putInt("FloorHeight", bd.floorHeight());
            tag.putInt("Longitudinal", bd.longitudinal());
            tag.putBoolean("Reversed", bd.reversed());
            list.add(tag);
        }
        root.put(KEY_ENTRIES, list);
        return root;
    }

    @Override
    public synchronized void deserializeNBT(HolderLookup.Provider provider, CompoundTag nbt) {
        byPos.clear();
        if (nbt == null || !nbt.contains(KEY_ENTRIES, Tag.TAG_LIST)) return;
        ListTag list = nbt.getList(KEY_ENTRIES, Tag.TAG_COMPOUND);
        List<BogeyAttachmentPayload> loaded = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            UUID id = tag.hasUUID("Id") ? tag.getUUID("Id") : UUID.randomUUID();
            Cell anchor = new Cell(tag.getInt("X"), tag.getInt("Y"), tag.getInt("Z"));
            boolean xAxis = tag.getBoolean("XAxis");
            String type = tag.getString("Type");
            int floorHeight = tag.contains("FloorHeight", Tag.TAG_INT)
                    ? tag.getInt("FloorHeight")
                    : BogeyCellData.defaultFloorHeightFor(type);
            int longitudinal = tag.getInt("Longitudinal");
            boolean reversed = tag.getBoolean("Reversed");
            BogeyCellData bd = new BogeyCellData(type, floorHeight, longitudinal, reversed, false, false);
            loaded.add(new BogeyAttachmentPayload(id, anchor, bd, xAxis));
        }
        replaceAll(loaded);
    }
}
