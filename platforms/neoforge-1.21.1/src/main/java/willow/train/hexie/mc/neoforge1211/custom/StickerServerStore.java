package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.protocol.CustomNetOps;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerTransform;
import willow.train.hexie.mc.neoforge1211.signage.PanelAttachmentRemoval;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Server-authoritative chunk sticker store and append-only sticker image facade:
 * <ul>
 *   <li>Routes all sticker upsert/overwrite/remove mutations through {@code :core} owner-keyed lease policy
 *       via {@link FreePaintServerStore#upsertWorldSticker} and {@link FreePaintServerStore#releaseWorldSticker};</li>
 *   <li>NEVER registers {@code ChunkEvent.Unload} eviction or deletes persistent sticker blobs;</li>
 *   <li>Sends only sticker placement data on {@link ChunkWatchEvent.Sent}. Clients request missing PNGs.</li>
 *   <li>Hooks Z8 White Brush removal via {@link PanelAttachmentRemoval#setStickerRemoveHook}.</li>
 * </ul>
 */
public final class StickerServerStore {
    private static volatile boolean eventsRegistered;

    private StickerServerStore() {}

    public static synchronized void registerEvents() {
        if (eventsRegistered) return;
        eventsRegistered = true;
        NeoForge.EVENT_BUS.addListener(StickerServerStore::onChunkSent);
        DecalStore.register();
        PanelAttachmentRemoval.setStickerRemoveHook(StickerServerStore::tryRemoveAt);
    }

    // ---- Chunk Queries (1:1 StickerWorldStore Parity) ----

    public static Optional<StickerEntry> findExact(Level level, BlockPos anchorPos, Direction facing) {
        if (level == null || anchorPos == null || facing == null) return Optional.empty();
        int cx = anchorPos.getX() >> 4;
        int cz = anchorPos.getZ() >> 4;
        if (!level.hasChunk(cx, cz)) return Optional.empty();
        LevelChunk chunk = level.getChunk(cx, cz);
        if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) return Optional.empty();
        return chunk.getData(StickerAttachments.CHUNK_STICKERS.get()).findExact(anchorPos, facing);
    }

    public static List<StickerEntry> entriesInChunk(Level level, int chunkX, int chunkZ) {
        if (level == null || !level.hasChunk(chunkX, chunkZ)) return List.of();
        LevelChunk chunk = level.getChunk(chunkX, chunkZ);
        if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) return List.of();
        return chunk.getData(StickerAttachments.CHUNK_STICKERS.get()).allEntries();
    }

    public static long chunkRevision(Level level, int chunkX, int chunkZ) {
        if (level == null || !level.hasChunk(chunkX, chunkZ)) return 0L;
        LevelChunk chunk = level.getChunk(chunkX, chunkZ);
        if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) return 0L;
        return chunk.getData(StickerAttachments.CHUNK_STICKERS.get()).revision();
    }

    public static List<StickerEntry> entriesAffecting(Level level, BlockPos pos) {
        if (level == null || pos == null) return List.of();
        Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
        int[] bounds = StickerTransform.affectedChunkBounds(cell, cell);
        List<StickerEntry> out = new ArrayList<>();
        for (int cx = bounds[0]; cx <= bounds[1]; cx++) {
            for (int cz = bounds[2]; cz <= bounds[3]; cz++) {
                if (!level.hasChunk(cx, cz)) continue;
                LevelChunk chunk = level.getChunk(cx, cz);
                if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) continue;
                out.addAll(chunk.getData(StickerAttachments.CHUNK_STICKERS.get()).entriesAffecting(pos));
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    // ---- Append-Only Verified Decal Image Storage Facade (ContentAddressedBlobStore-backed) ----

    public static boolean hasImage(String hash) {
        return FreePaintServerStore.hasVerifiedStickerPng(hash);
    }

    public static Optional<byte[]> loadImage(String hash) {
        return FreePaintServerStore.getVerifiedStickerPng(hash);
    }

    public static Optional<String> saveImage(byte[] pngBytes) {
        return FreePaintServerStore.saveStickerPng(pngBytes);
    }

    public static Optional<String> saveImage(String expectedHash, byte[] pngBytes) {
        return FreePaintServerStore.saveStickerPng(expectedHash, pngBytes);
    }

    // ---- Server-Authoritative Mutations (Owner-Keyed Lease Lifecycle) ----

    public static void upsert(ServerLevel level, StickerEntry entry) {
        if (level == null || entry == null) return;
        BlockPos anchor = NeoForgeLevelBlockSpace.toBlockPos(entry.anchorCell());
        if (!level.isLoaded(anchor)) return;
        LevelChunk chunk = level.getChunkAt(anchor);
        ChunkStickerData data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
        Optional<StickerEntry> prevOpt = data.put(entry);
        chunk.setUnsaved(true);
        // Upsert new owner lease FIRST, then release superseded distinct sticker UUID so shared hashes never dip to 0.
        FreePaintServerStore.upsertWorldSticker(level, entry);
        if (prevOpt.isPresent() && !prevOpt.get().id().equals(entry.id())) {
            FreePaintServerStore.releaseWorldSticker(level, prevOpt.get().id());
        }
        if (entry.fragment() != null) DecalStore.changed(chunk);
        else syncChunkToAll(level, chunk.getPos(), data.revision(), data.allEntries());
    }

    public static void moveAnchor(LevelChunk source, LevelChunk target, BlockPos from, Cell to,
                                  int turns, List<StickerEntry> entries) {
        var oldData = source.getData(StickerAttachments.CHUNK_STICKERS.get());
        var newData = target.getData(StickerAttachments.CHUNK_STICKERS.get());
        for (StickerEntry entry : entries) {
            oldData.removeById(entry.id());
            StickerEntry moved = StickerTransform.rotateCW(entry, turns, to);
            var replaced = newData.put(moved);
            // A sticker lease is keyed by dimension and UUID, independent of position.
            if (source.getLevel() != target.getLevel()) {
                FreePaintServerStore.upsertWorldSticker(target.getLevel(), moved);
                FreePaintServerStore.releaseWorldSticker(source.getLevel(), entry.id());
            }
            if (replaced.isPresent() && !replaced.get().id().equals(entry.id())) {
                FreePaintServerStore.releaseWorldSticker(target.getLevel(), replaced.get().id());
            }
        }
    }

    public static void syncChangedChunk(LevelChunk chunk) {
        var data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
        DecalStore.track(chunk, data);
        chunk.setUnsaved(true);
        syncChunkToAll((ServerLevel) chunk.getLevel(), chunk.getPos(), data.revision(), data.allEntries());
    }

    public static boolean removeExact(ServerLevel level, BlockPos anchorPos, Direction facing) {
        if (level == null || anchorPos == null || facing == null) return false;
        if (!level.isLoaded(anchorPos)) return false;
        LevelChunk chunk = level.getChunkAt(anchorPos);
        if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) return false;
        ChunkStickerData data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
        Optional<StickerEntry> removedOpt = data.removeExact(anchorPos, facing);
        if (removedOpt.isEmpty()) return false;
        chunk.setUnsaved(true);
        FreePaintServerStore.releaseWorldSticker(level, removedOpt.get().id());
        syncChunkToAll(level, chunk.getPos(), data.revision(), data.allEntries());
        return true;
    }

    public static boolean removeById(ServerLevel level, BlockPos anchorPos, UUID stickerId) {
        if (level == null || anchorPos == null || stickerId == null) return false;
        if (!level.isLoaded(anchorPos)) return false;
        LevelChunk chunk = level.getChunkAt(anchorPos);
        if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) return false;
        ChunkStickerData data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
        Optional<StickerEntry> removedOpt = data.removeById(stickerId);
        if (removedOpt.isEmpty()) return false;
        chunk.setUnsaved(true);
        FreePaintServerStore.releaseWorldSticker(level, removedOpt.get().id());
        if (removedOpt.get().fragment() != null) DecalStore.changed(chunk);
        else syncChunkToAll(level, chunk.getPos(), data.revision(), data.allEntries());
        return true;
    }

    public static boolean removeTouching(ServerLevel level, BlockPos pos, Direction face) {
        if (level == null || pos == null) return false;
        Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
        int[] bounds = StickerTransform.affectedChunkBounds(cell, cell);
        boolean anyRemoved = false;
        for (int cx = bounds[0]; cx <= bounds[1]; cx++) {
            for (int cz = bounds[2]; cz <= bounds[3]; cz++) {
                if (!level.hasChunk(cx, cz)) continue;
                LevelChunk chunk = level.getChunk(cx, cz);
                if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) continue;
                ChunkStickerData data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
                List<StickerEntry> removed = data.removeTouching(pos, face);
                if (!removed.isEmpty()) {
                    anyRemoved = true;
                    chunk.setUnsaved(true);
                    for (StickerEntry e : removed) {
                        FreePaintServerStore.releaseWorldSticker(level, e.id());
                    }
                    syncChunkToAll(level, chunk.getPos(), data.revision(), data.allEntries());
                }
            }
        }
        return anyRemoved;
    }

    private static boolean tryRemoveAt(Level level, BlockPos pos, Direction face) {
        if (level instanceof ServerLevel sl) {
            return removeTouching(sl, pos, face);
        }
        // On client, check if local chunk cache knows a sticker here so hand swings accurately.
        return CustomNetworkHandlers.clientHasStickerTouching(pos, face);
    }

    private static void onChunkSent(ChunkWatchEvent.Sent event) {
        byte[] payload = initialChunkPayload(event.getChunk());
        if (payload != null) {
            AttachmentSnapshots.send(event.getPlayer().getUUID(), CustomNetOps.STICKER_CHUNK_SYNC_S2C, payload);
        }
    }

    public static byte[] initialChunkPayload(LevelChunk chunk) {
        if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) return null;
        var data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
        if (data.isEmpty() || !(chunk.getLevel() instanceof ServerLevel level)) return null;
        return CustomNetworkHandlers.stickerChunkPayload(FreePaintServerStore.dimensionId(level),
                chunk.getPos(), data.revision(), data.allEntries());
    }

    private static void syncChunkToAll(ServerLevel level, ChunkPos cpos, long revision, List<StickerEntry> entries) {
        var players = level.getChunkSource().chunkMap.getPlayers(cpos, false);
        if (players.isEmpty()) return;
        byte[] snapshot = CustomNetworkHandlers.stickerChunkPayload(
                FreePaintServerStore.dimensionId(level), cpos, revision, entries);
        for (ServerPlayer player : players) {
            AttachmentSnapshots.send(player.getUUID(), CustomNetOps.STICKER_CHUNK_SYNC_S2C, snapshot);
        }
    }
}
