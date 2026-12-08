package willow.train.hexie.mc.neoforge1211.custom;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy.EvictResult;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy.ManifestSnapshot;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy.OwnerKey;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy.PreparedPaintBlobs;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy.SaveBlobResult;
import willow.train.hexie.custom.asset.CustomAssetSyncPolicy;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 server-side facade unifying FreePaint PNGs, FreeSticker decals, and ModelWorkbench blobs
 * directly onto {@code :core} {@link CustomAssetLifecyclePolicy}, {@link CustomAssetSyncPolicy}, and
 * world-scoped {@link ContentAssetStore} (via {@link NeoForgeHexieServerState} — zero CWD fallback).
 *
 * <p>All world blocks, stickers, running carriages, and saved presets use idempotent owner-keyed leases
 * ({@code world:<dim>:<x>,<y>,<z>}, {@code sticker:<dim>:<uuid>}, {@code carriage:<uuid>}, {@code preset:<id>}).
 * Callers MUST NEVER release leases on chunk unload ({@code BlockEntity.setRemoved()}).
 */
public final class FreePaintServerStore {
    private FreePaintServerStore() {}

    // ---- Direct :core Policy & Store Accessors ----

    public static Optional<ContentAssetStore> assetStore() {
        return NeoForgeHexieServerState.assetStore();
    }

    public static Optional<CustomAssetLifecyclePolicy> lifecycle() {
        return NeoForgeHexieServerState.customAssetLifecycle();
    }

    public static CustomAssetSyncPolicy syncPolicy() {
        return NeoForgeHexieServerState.customAssetSync();
    }

    public static String dimensionId(Level level) {
        return level == null
                ? CustomAssetLifecyclePolicy.normalizeDimension(null)
                : level.dimension().location().toString();
    }

    // ---- Validated Content-Addressed Asset Storage (Delegates 100% to :core) ----

    public static Optional<SaveBlobResult> savePaintBlob(MinecraftServer server, byte[] pngBytes) {
        return savePaintBlob(server, null, pngBytes);
    }

    public static Optional<SaveBlobResult> savePaintBlob(
            MinecraftServer server, String expectedHash, byte[] pngBytes) {
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Optional.empty();
        Optional<SaveBlobResult> result = opt.get().savePaintPng(expectedHash, pngBytes);
        if (result.isPresent()) {
            MinecraftServer resolved = server != null ? server : ServerLifecycleHooks.getCurrentServer();
            if (resolved != null) {
                PaintRegistrySavedData.syncFromLifecycle(resolved);
            }
        }
        return result;
    }

    public static Optional<String> saveStickerPng(byte[] pngBytes) {
        return saveStickerPng(null, pngBytes);
    }

    public static Optional<String> saveStickerPng(String expectedHash, byte[] pngBytes) {
        Optional<String> stored = lifecycle().flatMap(l -> l.saveStickerPng(expectedHash, pngBytes));
        if (stored.isPresent()) {
            markRegistryDirty();
        }
        return stored;
    }

    public static Optional<String> saveWorkbenchAsset(String expectedHash, byte[] bytes) {
        Optional<String> stored = lifecycle().flatMap(l -> l.saveWorkbenchAsset(expectedHash, bytes));
        if (stored.isPresent()) {
            markRegistryDirty();
        }
        return stored;
    }

    public static Optional<String> saveWorkbenchAsset(AssetKind kind, String expectedHash, byte[] bytes) {
        Optional<String> stored = lifecycle().flatMap(l -> l.saveWorkbenchAsset(kind, expectedHash, bytes));
        if (stored.isPresent()) {
            markRegistryDirty();
        }
        return stored;
    }

    public static Optional<String> putAsset(AssetKind kind, byte[] bytes) {
        return putAsset(kind, null, bytes);
    }

    public static Optional<String> putAsset(AssetKind kind, String expectedHash, byte[] bytes) {
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Optional.empty();
        Optional<String> stored = opt.get().putAsset(kind, expectedHash, bytes);
        if (stored.isPresent()) {
            markRegistryDirty();
        }
        return stored;
    }

    public static Optional<byte[]> getAsset(String hex) {
        return lifecycle().flatMap(l -> l.getAsset(hex));
    }

    public static Optional<byte[]> getVerifiedPaintBlob(String hex) {
        return lifecycle().flatMap(l -> l.getVerifiedPaintPng(hex));
    }

    public static boolean hasVerifiedPaintBlob(String hex) {
        return lifecycle().map(l -> l.hasVerifiedPaintPng(hex)).orElse(false);
    }

    /** Verifies every referenced paint hash is genuinely persisted and valid on disk/memory. */
    public static boolean hasAllVerifiedPaintBlobs(Collection<String> hashes) {
        return lifecycle().map(l -> l.hasAllVerifiedPaintBlobs(hashes)).orElse(false);
    }

    public static Optional<byte[]> getVerifiedStickerPng(String hex) {
        return lifecycle().flatMap(l -> l.getVerifiedStickerPng(hex));
    }

    public static boolean hasVerifiedStickerPng(String hex) {
        return lifecycle().map(l -> l.hasVerifiedStickerPng(hex)).orElse(false);
    }

    public static Optional<PreparedPaintBlobs> preparePaintBlobs(
            MinecraftServer server, Collection<String> referencedHashes, Map<String, byte[]> suppliedBlobs) {
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Optional.empty();
        MinecraftServer resolved = server != null ? server : ServerLifecycleHooks.getCurrentServer();
        if (resolved != null) {
            PaintRegistrySavedData reg = PaintRegistrySavedData.get(resolved);
            if (reg != null) reg.manifestVersion(); // ensure SavedData is synced into lifecycle
        }
        Optional<PreparedPaintBlobs> prepared = opt.get().preparePaintBlobs(referencedHashes, suppliedBlobs);
        if (prepared.isPresent() && resolved != null && !prepared.get().pushedBlobs().isEmpty()) {
            PaintRegistrySavedData.syncFromLifecycle(resolved);
        }
        return prepared;
    }

    public static List<String> beginPaintRecoveryRequests(MinecraftServer server, Collection<String> missingHashes) {
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return List.of();
        MinecraftServer resolved = server != null ? server : ServerLifecycleHooks.getCurrentServer();
        if (resolved != null) {
            PaintRegistrySavedData reg = PaintRegistrySavedData.get(resolved);
            if (reg != null) reg.manifestVersion(); // ensure SavedData activeHashes are synced into lifecycle
        }
        return opt.get().beginPaintRecoveryRequests(missingHashes);
    }

    public static Optional<SaveBlobResult> restorePaintBlob(
            MinecraftServer server, String expectedHash, byte[] pngBytes) {
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Optional.empty();
        MinecraftServer resolved = server != null ? server : ServerLifecycleHooks.getCurrentServer();
        if (resolved != null) {
            PaintRegistrySavedData reg = PaintRegistrySavedData.get(resolved);
            if (reg != null) reg.manifestVersion();
        }
        Optional<SaveBlobResult> restored = opt.get().restorePaintPng(expectedHash, pngBytes);
        if (restored.isPresent() && resolved != null) {
            PaintRegistrySavedData.syncFromLifecycle(resolved);
        }
        return restored;
    }

    public static boolean hasAsset(String hex) {
        return lifecycle().map(l -> l.hasAsset(hex)).orElse(false);
    }

    public static boolean hasPaintBlob(String hex) {
        return hasVerifiedPaintBlob(hex);
    }

    /** Verifies actual persisted & valid paint blob on disk/memory. */
    public static boolean hasBlob(MinecraftServer server, String hash) {
        if (server == null || !PaintLimits.isValidHash(hash)) return false;
        PaintRegistrySavedData reg = PaintRegistrySavedData.get(server);
        if (reg != null) {
            reg.manifestVersion(); // ensure SavedData is synced into lifecycle
        }
        return hasVerifiedPaintBlob(hash);
    }

    // ---- Idempotent Owner-Keyed Lease Management (ADAPT-08 / Turn 89-92) ----

    public static Set<String> upsertWorldPanel(Level level, BlockPos pos, PanelConfig config) {
        if (level == null || level.isClientSide() || pos == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().upsertWorldPanel(
                    dimensionId(level), NeoForgeLevelBlockSpace.toCell(pos), config);
            markRegistryDirty(level);
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> upsertWorldRoof(Level level, BlockPos pos, RoofConfig config) {
        if (level == null || level.isClientSide() || pos == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().upsertWorldRoof(
                    dimensionId(level), NeoForgeLevelBlockSpace.toCell(pos), config);
            markRegistryDirty(level);
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> upsertWorldOmni(Level level, BlockPos pos, OmniConfig config) {
        if (level == null || level.isClientSide() || pos == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().upsertWorldOmni(
                    dimensionId(level), NeoForgeLevelBlockSpace.toCell(pos), config);
            markRegistryDirty(level);
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> upsertWorldWorkbench(Level level, BlockPos pos, SceneConfig config) {
        if (level == null || level.isClientSide() || pos == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().upsertWorldWorkbench(
                    dimensionId(level), NeoForgeLevelBlockSpace.toCell(pos), config);
            markRegistryDirty(level);
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> upsertWorldCellHashes(Level level, BlockPos pos, Collection<String> hashes) {
        if (level == null || level.isClientSide() || pos == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            String key = CustomAssetLifecyclePolicy.worldOwnerKey(
                    dimensionId(level), pos.getX(), pos.getY(), pos.getZ());
            Set<String> dropped = opt.get().upsertOwnerHashes(key, hashes);
            markRegistryDirty(level);
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    /**
     * Releases all asset leases held by the block at {@code (level, pos)}.
     * MUST ONLY be invoked on explicit {@code Block.onRemove} when {@code !state.is(newState.getBlock())},
     * NEVER from {@code BlockEntity.setRemoved()} on chunk unload.
     */
    public static Set<String> releaseWorldCell(Level level, BlockPos pos) {
        if (level == null || level.isClientSide() || pos == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().releaseWorldCell(dimensionId(level), NeoForgeLevelBlockSpace.toCell(pos));
            markRegistryDirty(level);
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> upsertWorldSticker(Level level, StickerEntry entry) {
        if (level == null || level.isClientSide() || entry == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().upsertWorldSticker(dimensionId(level), entry);
            markRegistryDirty(level);
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> releaseWorldSticker(Level level, UUID stickerId) {
        if (level == null || level.isClientSide() || stickerId == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().releaseWorldSticker(dimensionId(level), stickerId);
            markRegistryDirty(level);
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> upsertOwnerHashes(OwnerKey owner, Collection<String> hashes) {
        if (owner == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().upsertOwnerHashes(owner, hashes);
            markRegistryDirty();
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> upsertOwnerHashes(String canonicalOwnerKey, Collection<String> hashes) {
        if (canonicalOwnerKey == null || canonicalOwnerKey.isBlank()) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().upsertOwnerHashes(canonicalOwnerKey, hashes);
            markRegistryDirty();
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> releaseOwner(OwnerKey owner) {
        if (owner == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().releaseOwner(owner);
            markRegistryDirty();
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> releaseOwner(String canonicalOwnerKey) {
        if (canonicalOwnerKey == null || canonicalOwnerKey.isBlank()) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().releaseOwner(canonicalOwnerKey);
            markRegistryDirty();
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> upsertCarriageCellHashes(UUID carriageId, Cell cell, Collection<String> hashes) {
        if (carriageId == null || cell == null) return Set.of();
        return upsertOwnerHashes(new CustomAssetLifecyclePolicy.CarriageCell(carriageId, cell), hashes);
    }

    public static Set<String> upsertCarriageStickerHashes(UUID carriageId, UUID stickerId, Collection<String> hashes) {
        if (carriageId == null || stickerId == null) return Set.of();
        return upsertOwnerHashes(new CustomAssetLifecyclePolicy.CarriageSticker(carriageId, stickerId), hashes);
    }

    public static Set<String> releaseCarriageSticker(UUID carriageId, UUID stickerId) {
        if (carriageId == null || stickerId == null) return Set.of();
        return releaseOwner(new CustomAssetLifecyclePolicy.CarriageSticker(carriageId, stickerId));
    }

    public static Set<String> upsertCarriageHashes(UUID carriageId, Collection<String> hashes) {
        if (carriageId == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().upsertCarriageHashes(carriageId, hashes);
            markRegistryDirty();
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    public static Set<String> releaseCarriage(UUID carriageId) {
        if (carriageId == null) return Set.of();
        Optional<CustomAssetLifecyclePolicy> opt = lifecycle();
        if (opt.isEmpty()) return Set.of();
        try {
            Set<String> dropped = opt.get().releaseCarriage(carriageId);
            markRegistryDirty();
            return dropped;
        } catch (IllegalStateException ignored) {
            return Set.of();
        }
    }

    // ---- Saved Presets, Manifest Snapshot & Grace-Period GC Sweep (1:1 FreePaintWorldStore Parity) ----

    public static long upsertPreset(MinecraftServer server, PaintPresetEntry preset) {
        if (server == null || preset == null) return -1L;
        PaintRegistrySavedData reg = PaintRegistrySavedData.get(server);
        return reg != null ? reg.upsertPreset(preset) : -1L;
    }

    public static long deletePreset(MinecraftServer server, String presetId) {
        if (server == null || presetId == null || presetId.isBlank()) return -1L;
        PaintRegistrySavedData reg = PaintRegistrySavedData.get(server);
        return reg != null ? reg.deletePreset(presetId) : -1L;
    }

    public static ManifestSnapshot manifestSnapshot(MinecraftServer server) {
        if (server == null) return new ManifestSnapshot(1L, Set.of(), List.of());
        PaintRegistrySavedData reg = PaintRegistrySavedData.get(server);
        if (reg != null) {
            return reg.manifestSnapshot();
        }
        return lifecycle()
                .map(CustomAssetLifecyclePolicy::manifestSnapshot)
                .orElseGet(() -> new ManifestSnapshot(1L, Set.of(), List.of()));
    }

    /** Compatibility hook; append-only server blob storage never auto-deletes referenced/registered images. */
    public static EvictResult collectGarbage(MinecraftServer server) {
        long ver = server == null ? 1L : manifestSnapshot(server).manifestVersion();
        return new EvictResult(List.of(), ver);
    }

    // ---- Legacy Ref-Count Bridge (Prefer Idempotent Owner-Keyed Lease Methods Above) ----

    /**
     * Legacy non-idempotent ref-count retain kept strictly for backward compatibility with callers
     * not yet migrated to owner-keyed {@link #upsertWorldCellHashes} / {@link #upsertOwnerHashes}.
     */
    public static void retainHashes(Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) return;
        Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
        if (storeOpt.isEmpty()) return;
        ContentAssetStore store = storeOpt.get();
        boolean mutated = false;
        for (String hex : hashes) {
            if (!PaintLimits.isValidHash(hex)) continue;
            AssetHash h = new AssetHash(hex);
            try {
                if (store.exists(h)) {
                    store.retain(h);
                    mutated = true;
                }
            } catch (IllegalStateException ignored) {
                break;
            }
        }
        if (mutated) {
            markRegistryDirty();
        }
    }

    /**
     * Legacy non-idempotent ref-count release kept strictly for backward compatibility with callers
     * not yet migrated to owner-keyed {@link #releaseWorldCell} / {@link #releaseOwner}.
     */
    public static void releaseHashes(Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) return;
        Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
        if (storeOpt.isEmpty()) return;
        ContentAssetStore store = storeOpt.get();
        boolean mutated = false;
        for (String hex : hashes) {
            if (!PaintLimits.isValidHash(hex)) continue;
            try {
                store.release(new AssetHash(hex));
                mutated = true;
            } catch (IllegalStateException ignored) {
                break;
            }
        }
        if (mutated) {
            markRegistryDirty();
        }
    }

    /**
     * Legacy diff-based ref-count helper; prefer idempotent {@link #upsertWorldPanel}, {@link #upsertWorldRoof},
     * {@link #upsertWorldCellHashes}, or {@link #upsertOwnerHashes}.
     */
    public static void onHashesApplied(Collection<String> prev, Collection<String> next) {
        if (prev != null) {
            for (String h : prev) {
                if (next == null || !next.contains(h)) releaseHashes(Set.of(h));
            }
        }
        if (next != null) {
            for (String h : next) {
                if (prev == null || !prev.contains(h)) retainHashes(Set.of(h));
            }
        }
    }

    private static void markRegistryDirty(Level level) {
        MinecraftServer server = level != null ? level.getServer() : null;
        if (server == null) {
            server = ServerLifecycleHooks.getCurrentServer();
        }
        if (server != null) {
            PaintRegistrySavedData.markDirty(server);
        }
    }

    private static void markRegistryDirty() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            PaintRegistrySavedData.markDirty(server);
        }
    }
}
