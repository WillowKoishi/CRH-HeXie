package willow.train.hexie.world.paint;

import java.util.Collection;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import willow.train.hexie.bridge.paint.FreePaintBridge;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintPresetEntry;

/** Server-side {@link FreePaintBridge} implementation combining blob disk storage and SavedData lifecycle. */
public final class FreePaintWorldStore implements FreePaintBridge {
    @Override
    public SaveBlobResult saveBlob(MinecraftServer server, byte[] pngBytes) {
        if (server == null) return null;
        String hash = PaintImageServerStore.saveValidated(server, pngBytes);
        if (hash == null) return null;
        PaintRegistrySavedData data = PaintRegistrySavedData.get(server);
        boolean newlyAdded = data.registerBlobIfAbsent(hash);
        return new SaveBlobResult(hash, newlyAdded, data.manifestVersion());
    }

    @Override
    public byte[] loadBlob(MinecraftServer server, String hash) {
        return PaintImageServerStore.load(server, hash);
    }

    @Override
    public boolean hasBlob(MinecraftServer server, String hash) {
        if (server == null || !PaintLimits.isValidHash(hash)) return false;
        return PaintRegistrySavedData.get(server).containsBlob(hash)
                && PaintImageServerStore.exists(server, hash);
    }

    @Override
    public void onConfigApplied(Level level, FreePaintConfig previous, FreePaintConfig next) {
        if (level == null || level.isClientSide() || level.getServer() == null) return;
        PaintRegistrySavedData data = PaintRegistrySavedData.get(level.getServer());
        if (previous != null) data.releaseConfig(previous);
        if (next != null) data.retainConfig(next);
    }

    @Override
    public void retainConfig(MinecraftServer server, FreePaintConfig config) {
        if (server == null || config == null) return;
        PaintRegistrySavedData.get(server).retainConfig(config);
    }

    @Override
    public void releaseConfig(MinecraftServer server, FreePaintConfig config) {
        if (server == null || config == null) return;
        PaintRegistrySavedData.get(server).releaseConfig(config);
    }

    @Override
    public void onHashesApplied(Level level, Collection<String> previousHashes, Collection<String> nextHashes) {
        if (level == null || level.isClientSide() || level.getServer() == null) return;
        PaintRegistrySavedData data = PaintRegistrySavedData.get(level.getServer());
        if (previousHashes != null) data.releaseHashes(previousHashes);
        if (nextHashes != null) data.retainHashes(nextHashes);
    }

    @Override
    public void retainHashes(MinecraftServer server, Collection<String> hashes) {
        if (server == null || hashes == null) return;
        PaintRegistrySavedData.get(server).retainHashes(hashes);
    }

    @Override
    public void releaseHashes(MinecraftServer server, Collection<String> hashes) {
        if (server == null || hashes == null) return;
        PaintRegistrySavedData.get(server).releaseHashes(hashes);
    }

    @Override
    public long upsertPreset(MinecraftServer server, PaintPresetEntry preset) {
        if (server == null || preset == null) return -1L;
        return PaintRegistrySavedData.get(server).upsertPreset(preset);
    }

    @Override
    public long deletePreset(MinecraftServer server, String presetId) {
        if (server == null) return -1L;
        return PaintRegistrySavedData.get(server).deletePreset(presetId);
    }

    @Override
    public ManifestSnapshot manifestSnapshot(MinecraftServer server) {
        if (server == null) return new ManifestSnapshot(1L, java.util.Set.of(), List.of());
        PaintRegistrySavedData data = PaintRegistrySavedData.get(server);
        return new ManifestSnapshot(data.manifestVersion(), data.activeHashes(), data.presets());
    }

    @Override
    public EvictResult collectGarbage(MinecraftServer server) {
        if (server == null) return new EvictResult(List.of(), 1L);
        PaintRegistrySavedData data = PaintRegistrySavedData.get(server);
        List<String> evicted = data.collectExpiredBlobs(System.currentTimeMillis(), PaintLimits.GC_GRACE_PERIOD_MS);
        for (String hash : evicted) {
            PaintImageServerStore.delete(server, hash);
        }
        return new EvictResult(evicted, data.manifestVersion());
    }
}
