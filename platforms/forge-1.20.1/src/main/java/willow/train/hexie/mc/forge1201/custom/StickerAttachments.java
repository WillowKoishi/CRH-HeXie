package willow.train.hexie.mc.forge1201.custom;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.eventbus.api.IEventBus;

/**
 * Persistent MC 1.20.1 Forge per-dimension {@link SavedData} store for {@link ChunkStickerData}
 * keyed by {@link ChunkPos#toLong()}, mirroring NeoForge 1.21.1's {@code hexie:chunk_stickers} attachment.
 */
public final class StickerAttachments extends SavedData {
    private static final String DATA_NAME = "hexie_chunk_stickers";
    private final Map<Long, ChunkStickerData> chunks = new HashMap<>();

    public StickerAttachments() {}

    public static void register(IEventBus bus) {
        // SavedData loads lazily per ServerLevel in MC 1.20.1; no DeferredRegister needed.
    }

    public static StickerAttachments get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(StickerAttachments::load, StickerAttachments::new, DATA_NAME);
    }

    public synchronized ChunkStickerData getOrCreate(ChunkPos pos) {
        return chunks.computeIfAbsent(pos.toLong(), k -> new ChunkStickerData());
    }

    public synchronized ChunkStickerData getExisting(ChunkPos pos) {
        return chunks.get(pos.toLong());
    }

    public synchronized void pruneIfEmpty(ChunkPos pos) {
        ChunkStickerData data = chunks.get(pos.toLong());
        if (data != null && data.isEmpty()) {
            chunks.remove(pos.toLong());
        }
        setDirty();
    }

    public static StickerAttachments load(CompoundTag tag) {
        StickerAttachments store = new StickerAttachments();
        if (tag != null && tag.contains("Chunks", Tag.TAG_LIST)) {
            ListTag list = tag.getList("Chunks", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag ct = list.getCompound(i);
                long key = ct.getLong("ChunkPos");
                ChunkStickerData data = new ChunkStickerData();
                data.deserializeNBT(ct.getCompound("Data"));
                if (!data.isEmpty()) store.chunks.put(key, data);
            }
        }
        return store;
    }

    @Override
    public synchronized CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (var e : chunks.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            CompoundTag ct = new CompoundTag();
            ct.putLong("ChunkPos", e.getKey());
            ct.put("Data", e.getValue().serializeNBT());
            list.add(ct);
        }
        tag.put("Chunks", list);
        return tag;
    }
}
