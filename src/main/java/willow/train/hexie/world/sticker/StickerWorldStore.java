package willow.train.hexie.world.sticker;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.sticker.StickerBridge;
import willow.train.hexie.core.sticker.StickerEntry;

/** Implements StickerBridge over LevelChunk attachments and StickerImageStore. */
public final class StickerWorldStore implements StickerBridge {
    // Buffers S2C chunk syncs that arrive before ClientChunkCache finishes registering the LevelChunk on rejoin.
    private static final Map<Long, List<StickerEntry>> PENDING_CLIENT_SYNCS = new ConcurrentHashMap<>();
    private static final Map<Long, Long> CLIENT_REVISIONS = new ConcurrentHashMap<>();
    private static volatile Level lastClientLevel;

    private static void syncClientLevelEpoch(Level level) {
        if (level != null && level.isClientSide() && level != lastClientLevel) {
            PENDING_CLIENT_SYNCS.clear();
            CLIENT_REVISIONS.clear();
            lastClientLevel = level;
        }
    }

    private static ChunkStickerData dataIfLoaded(Level level, int chunkX, int chunkZ) {
        if (level == null || !level.hasChunk(chunkX, chunkZ)) return null;
        if (level.isClientSide()) {
            syncClientLevelEpoch(level);
            List<StickerEntry> pending = PENDING_CLIENT_SYNCS.remove(ChunkPos.asLong(chunkX, chunkZ));
            if (pending != null) {
                LevelChunk chunk = level.getChunk(chunkX, chunkZ);
                if (!pending.isEmpty() || chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) {
                    dataOrCreate(chunk).replaceAll(pending);
                }
                var cutter = HexieBridges.Client.stickerMeshCutter();
                if (cutter != null) cutter.onChunkSynced(chunkX, chunkZ, pending);
            }
        }
        LevelChunk chunk = level.getChunk(chunkX, chunkZ);
        return chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())
                ? chunk.getData(StickerAttachments.CHUNK_STICKERS.get()) : null;
    }

    private static ChunkStickerData dataOrCreate(LevelChunk chunk) {
        return chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
    }

    @Override
    public Optional<StickerEntry> findExact(Level level, BlockPos anchorPos, Direction facing) {
        ChunkStickerData data = dataIfLoaded(level, anchorPos.getX() >> 4, anchorPos.getZ() >> 4);
        return data == null ? Optional.empty() : data.findExact(anchorPos, facing);
    }

    @Override
    public List<StickerEntry> entriesInChunk(Level level, int chunkX, int chunkZ) {
        ChunkStickerData data = dataIfLoaded(level, chunkX, chunkZ);
        return data == null ? List.of() : data.allEntries();
    }

    @Override
    public List<StickerEntry> entriesAffecting(Level level, BlockPos pos) {
        var result = new ArrayList<StickerEntry>();
        int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
        // Search 3x3 neighborhood chunks so cross-chunk windows/decals anchored nearby are found
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                ChunkStickerData data = dataIfLoaded(level, cx + dx, cz + dz);
                if (data != null) result.addAll(data.entriesAffecting(pos));
            }
        }
        return result;
    }

    @Override
    public boolean upsertServer(ServerLevel level, StickerEntry entry) {
        BlockPos pos = entry.anchorPos();
        if (!level.hasChunkAt(pos)) return false;
        LevelChunk chunk = level.getChunkAt(pos);
        ChunkStickerData data = dataOrCreate(chunk);
        data.put(entry);
        chunk.setUnsaved(true);
        HexieBridges.sync().sendStickerChunkToTracking(level, chunk.getPos(), data.allEntries());
        return true;
    }

    @Override
    public boolean removeAtServer(ServerLevel level, BlockPos pos, Direction facing) {
        int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
        boolean changed = false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!level.hasChunk(cx + dx, cz + dz)) continue;
                LevelChunk chunk = level.getChunk(cx + dx, cz + dz);
                if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) continue;
                ChunkStickerData data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
                if (!data.removeTouching(pos, facing).isEmpty()) {
                    chunk.setUnsaved(true);
                    HexieBridges.sync().sendStickerChunkToTracking(level, chunk.getPos(), data.allEntries());
                    changed = true;
                }
            }
        }
        return changed;
    }

    @Override
    public void applyChunkSyncClient(Level level, int chunkX, int chunkZ, List<StickerEntry> entries) {
        if (level == null) return;
        syncClientLevelEpoch(level);
        long key = ChunkPos.asLong(chunkX, chunkZ);
        if (!level.hasChunk(chunkX, chunkZ)) {
            PENDING_CLIENT_SYNCS.put(key, List.copyOf(entries));
            var cutter = HexieBridges.Client.stickerMeshCutter();
            if (cutter != null) cutter.onChunkSynced(chunkX, chunkZ, entries);
            return;
        }
        PENDING_CLIENT_SYNCS.remove(key);
        LevelChunk chunk = level.getChunk(chunkX, chunkZ);
        if (!entries.isEmpty() || chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) {
            dataOrCreate(chunk).replaceAll(entries);
        }
        var cutter = HexieBridges.Client.stickerMeshCutter();
        if (cutter != null) cutter.onChunkSynced(chunkX, chunkZ, entries);
    }

    @Override
    public long chunkRevision(Level level, int x, int z) {
        ChunkStickerData data = dataIfLoaded(level, x, z);
        return data == null ? 0L : data.revision();
    }

    @Override
    public void applyChunkSyncClient(Level level, int x, int z, long revision, List<StickerEntry> entries) {
        if (level == null || !level.isClientSide()) return;
        syncClientLevelEpoch(level);
        long key = ChunkPos.asLong(x, z);
        Long previous = CLIENT_REVISIONS.get(key);
        if (previous != null && revision < previous) return;
        CLIENT_REVISIONS.put(key, revision);
        applyChunkSyncClient(level, x, z, entries);
    }

    @Override
    public void forgetClientChunk(Level level, int x, int z) {
        if (level != lastClientLevel) return;
        long key = ChunkPos.asLong(x, z);
        PENDING_CLIENT_SYNCS.remove(key);
        CLIENT_REVISIONS.remove(key);
        var cutter = HexieBridges.Client.stickerMeshCutter();
        if (cutter != null) cutter.onChunkSynced(x, z, List.of());
    }

    @Override
    public boolean hasImageServer(ServerLevel level, String hash) {
        return StickerImageStore.hasServer(level, hash);
    }

    @Override
    public Optional<byte[]> loadImageServer(ServerLevel level, String hash) {
        return StickerImageStore.loadServer(level, hash);
    }

    @Override
    public String saveImageServer(ServerLevel level, byte[] pngBytes) {
        return StickerImageStore.saveServer(level, pngBytes);
    }

    @Override
    public Optional<byte[]> clientImage(String hash) {
        return StickerImageStore.getClient(hash);
    }

    @Override
    public void putClientImage(String hash, byte[] pngBytes) {
        StickerImageStore.putClient(hash, pngBytes);
    }
}
