package willow.train.hexie.mc.forge1201.custom;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ChunkWatchEvent;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.mc.forge1201.signage.PanelAttachmentRemoval;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;

/**
 * MC 1.20.1 Forge server-authoritative chunk sticker store: manages upsert/removal, broadcasts
 * chunk sync over V3 network, cleans up stickers when host blocks break, and hooks Z8 White Brush.
 */
public final class StickerServerStore {
    private StickerServerStore() {}

    public static void registerEvents() {
        MinecraftForge.EVENT_BUS.addListener(StickerServerStore::onChunkWatch);
        MinecraftForge.EVENT_BUS.addListener(StickerServerStore::onBlockBroken);
        PanelAttachmentRemoval.setStickerRemoveHook(StickerServerStore::tryRemoveAt);
    }

    public static void upsert(ServerLevel level, StickerEntry entry) {
        BlockPos anchor = ForgeLevelBlockSpace.toBlockPos(entry.anchorCell());
        ChunkPos cpos = new ChunkPos(anchor);
        StickerAttachments store = StickerAttachments.get(level);
        ChunkStickerData data = store.getOrCreate(cpos);
        data.put(entry);
        store.setDirty();
        if (entry.decal().hasImage()) {
            FreePaintServerStore.retainHashes(Set.of(entry.decal().imageHash()));
        }
        syncChunkToAll(level, cpos, data.allEntries());
    }

    public static boolean removeTouching(ServerLevel level, BlockPos pos, Direction face) {
        ChunkPos center = new ChunkPos(pos);
        StickerAttachments store = StickerAttachments.get(level);
        boolean anyRemoved = false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                ChunkPos cp = new ChunkPos(center.x + dx, center.z + dz);
                ChunkStickerData data = store.getExisting(cp);
                if (data == null || data.isEmpty()) continue;
                List<StickerEntry> removed = data.removeTouching(pos, face);
                if (!removed.isEmpty()) {
                    anyRemoved = true;
                    store.pruneIfEmpty(cp);
                    Set<String> hashes = new LinkedHashSet<>();
                    for (StickerEntry e : removed) {
                        if (e.decal().hasImage()) hashes.add(e.decal().imageHash());
                    }
                    FreePaintServerStore.releaseHashes(hashes);
                    syncChunkToAll(level, cp, data.allEntries());
                }
            }
        }
        return anyRemoved;
    }

    private static boolean tryRemoveAt(Level level, BlockPos pos, Direction face) {
        if (level instanceof ServerLevel sl) {
            return removeTouching(sl, pos, face);
        }
        return CustomNetworkHandlers.clientHasStickerTouching(pos, face);
    }

    private static void onChunkWatch(ChunkWatchEvent.Watch event) {
        ServerLevel level = event.getLevel();
        ChunkPos cpos = event.getPos();
        ChunkStickerData data = StickerAttachments.get(level).getExisting(cpos);
        if (data != null && !data.isEmpty()) {
            CustomNetworkHandlers.sendStickerChunkSync(event.getPlayer(), cpos, data.allEntries());
        }
    }

    private static void onBlockBroken(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel sl) {
            removeTouching(sl, event.getPos(), null);
        }
    }

    private static void syncChunkToAll(ServerLevel level, ChunkPos cpos, List<StickerEntry> entries) {
        for (ServerPlayer player : level.getChunkSource().chunkMap.getPlayers(cpos, false)) {
            CustomNetworkHandlers.sendStickerChunkSync(player, cpos, entries);
        }
    }
}
