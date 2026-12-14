package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.saveddata.SavedData;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/**
 * Thin MC 1.21.1 {@link SavedData} persistence shell under {@code hexie_free_paints}, delegating all
 * manifest versioning, active paint hash tracking, and owner-keyed ({@code preset:<id>}) saved preset
 * lifecycle rules to {@code :core} {@link CustomAssetLifecyclePolicy}.
 *
 * <p>Preserves 100% original {@code H:\hexie} NBT schema ({@code ManifestVersion}, {@code Blobs}
 * [{@code Hash}, {@code RefCount}, {@code UnrefMs}], {@code Presets}) for lossless world saves/loads.
 */
public final class PaintRegistrySavedData extends SavedData {
    public static final String DATA_NAME = "hexie_free_paints";

    private long manifestVersion = 1L;
    private final Set<String> activeHashes = new LinkedHashSet<>();
    private final Map<String, PaintPresetEntry> presets = new LinkedHashMap<>();
    private CustomAssetLifecyclePolicy syncedLifecycle;
    private LegacyWorldAssets.Result legacyImport;

    /** Restore the old manifest before validating files. Re-running repairs newly supplied blobs. */
    public synchronized LegacyWorldAssets.Result importLegacyAssets(MinecraftServer server) {
        var lifecycle = lifecycleLocked().orElseThrow();
        legacyImport = LegacyWorldAssets.importAll(server.getWorldPath(LevelResource.ROOT).resolve("data"), lifecycle);
        if (mirrorFromSnapshotLocked(lifecycle.manifestSnapshot()) || legacyImport.imported() > 0) {
            setDirty();
        }
        return legacyImport;
    }

    public LegacyWorldAssets.Result lastLegacyImport() {
        return legacyImport;
    }

    public static PaintRegistrySavedData get(MinecraftServer server) {
        if (server == null) return null;
        ServerLevel overworld = server.overworld();
        if (overworld == null) return null;
        return overworld.getDataStorage().computeIfAbsent(
                new Factory<>(PaintRegistrySavedData::new, PaintRegistrySavedData::load),
                DATA_NAME);
    }

    /** Marks {@code hexie_free_paints} dirty so live {@link CustomAssetLifecyclePolicy} changes flush on save. */
    public static void markDirty(MinecraftServer server) {
        PaintRegistrySavedData data = get(server);
        if (data != null) {
            data.setDirty();
        }
    }

    /** Mirrors the current {@link CustomAssetLifecyclePolicy} manifest snapshot into SavedData and marks dirty if changed. */
    public static void syncFromLifecycle(MinecraftServer server) {
        PaintRegistrySavedData data = get(server);
        if (data != null) {
            data.syncFromLifecycle();
        }
    }

    public synchronized void syncFromLifecycle() {
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        if (lifecycleOpt.isEmpty()) return;
        if (mirrorFromSnapshotLocked(lifecycleOpt.get().manifestSnapshot())) {
            setDirty();
        }
    }

    public synchronized long manifestVersion() {
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        return lifecycleOpt.map(CustomAssetLifecyclePolicy::manifestVersion).orElse(manifestVersion);
    }

    public synchronized Set<String> activeHashes() {
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        return lifecycleOpt.map(CustomAssetLifecyclePolicy::activePaintHashes)
                .orElseGet(() -> Set.copyOf(activeHashes));
    }

    public synchronized boolean containsBlob(String hash) {
        if (!PaintLimits.isValidHash(hash)) return false;
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        return lifecycleOpt.map(l -> l.activePaintHashes().contains(hash))
                .orElseGet(() -> activeHashes.contains(hash));
    }

    public synchronized List<PaintPresetEntry> presets() {
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        if (lifecycleOpt.isPresent()) {
            return lifecycleOpt.get().presets();
        }
        List<PaintPresetEntry> list = new ArrayList<>(presets.values());
        list.sort(Comparator.comparingLong(PaintPresetEntry::updatedAtEpochMs).reversed()
                .thenComparing(PaintPresetEntry::name));
        return List.copyOf(list);
    }

    public synchronized CustomAssetLifecyclePolicy.ManifestSnapshot manifestSnapshot() {
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        if (lifecycleOpt.isPresent()) {
            return lifecycleOpt.get().manifestSnapshot();
        }
        return new CustomAssetLifecyclePolicy.ManifestSnapshot(manifestVersion, Set.copyOf(activeHashes), presets());
    }

    public synchronized boolean registerHashIfAbsent(String hash) {
        if (!PaintLimits.isValidHash(hash)) return false;
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        if (lifecycleOpt.isPresent()) {
            CustomAssetLifecyclePolicy lifecycle = lifecycleOpt.get();
            boolean addedLifecycle = lifecycle.registerPaintHashIfAbsent(hash);
            boolean addedMirror = activeHashes.add(hash);
            if (addedLifecycle || addedMirror) {
                manifestVersion = lifecycle.manifestVersion();
                setDirty();
                return true;
            }
            return false;
        }
        if (activeHashes.add(hash)) {
            manifestVersion++;
            setDirty();
            return true;
        }
        return false;
    }

    /** Alias matching original {@code H:\hexie} {@code PaintRegistrySavedData.registerBlobIfAbsent} naming. */
    public synchronized boolean registerBlobIfAbsent(String hash) {
        return registerHashIfAbsent(hash);
    }

    public synchronized long removeHashes(Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) return manifestVersion();
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        if (lifecycleOpt.isPresent()) {
            CustomAssetLifecyclePolicy lifecycle = lifecycleOpt.get();
            boolean removedFromMirror = false;
            for (String h : hashes) {
                if (activeHashes.remove(h)) removedFromMirror = true;
            }
            boolean snapshotChanged = mirrorFromSnapshotLocked(lifecycle.manifestSnapshot());
            if (removedFromMirror || snapshotChanged) {
                setDirty();
            }
            return lifecycle.manifestVersion();
        }
        boolean changed = false;
        for (String h : hashes) {
            if (activeHashes.remove(h)) changed = true;
        }
        if (changed) {
            manifestVersion++;
            setDirty();
        }
        return manifestVersion;
    }

    public synchronized long upsertPreset(PaintPresetEntry entry) {
        if (entry == null || entry.id().isEmpty()) return manifestVersion();
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        if (lifecycleOpt.isPresent()) {
            CustomAssetLifecyclePolicy lifecycle = lifecycleOpt.get();
            long before = lifecycle.manifestVersion();
            long after = lifecycle.upsertPreset(entry);
            boolean changed = mirrorFromSnapshotLocked(lifecycle.manifestSnapshot());
            if (after != before || changed) {
                setDirty();
            }
            return after;
        }
        PaintPresetEntry prev = presets.get(entry.id());
        if (prev == null && presets.size() >= PaintLimits.MAX_PRESETS) {
            return manifestVersion;
        }
        presets.put(entry.id(), entry);
        for (String h : entry.allReferencedHashes()) {
            if (PaintLimits.isValidHash(h)) activeHashes.add(h);
        }
        manifestVersion++;
        setDirty();
        return manifestVersion;
    }

    public synchronized long deletePreset(String presetId) {
        if (presetId == null || presetId.isBlank()) return -1L;
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        if (lifecycleOpt.isPresent()) {
            CustomAssetLifecyclePolicy lifecycle = lifecycleOpt.get();
            long ver = lifecycle.deletePreset(presetId);
            if (ver >= 0L) {
                mirrorFromSnapshotLocked(lifecycle.manifestSnapshot());
                setDirty();
            }
            return ver;
        }
        PaintPresetEntry prev = presets.remove(presetId.trim());
        if (prev == null) return -1L;
        manifestVersion++;
        setDirty();
        return manifestVersion;
    }

    public synchronized Set<AssetHash> protectedPresetAssetHashes() {
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        if (lifecycleOpt.isPresent()) {
            return lifecycleOpt.get().protectedPresetAssetHashes();
        }
        if (presets.isEmpty()) return Set.of();
        Set<AssetHash> out = new HashSet<>();
        for (PaintPresetEntry p : presets.values()) {
            for (String h : p.allReferencedHashes()) {
                if (PaintLimits.isValidHash(h)) out.add(new AssetHash(h));
            }
        }
        return Set.copyOf(out);
    }

    @Override
    public synchronized CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = lifecycleLocked();
        if (lifecycleOpt.isPresent()) {
            mirrorFromSnapshotLocked(lifecycleOpt.get().manifestSnapshot());
        }
        tag.putLong("ManifestVersion", manifestVersion);

        Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
        ListTag blobList = new ListTag();
        for (String h : activeHashes) {
            CompoundTag bt = new CompoundTag();
            bt.putString("Hash", h);
            if (storeOpt.isPresent() && AssetHash.isValidHex(h)) {
                try {
                    storeOpt.get().meta(new AssetHash(h)).ifPresent(meta -> {
                        bt.putInt("RefCount", meta.refCount());
                        bt.putLong("UnrefMs", meta.unreferencedSinceMs());
                    });
                } catch (IllegalStateException ignored) {
                    // Store closed during shutdown; Hash entry remains valid
                }
            }
            blobList.add(bt);
        }
        tag.put("Blobs", blobList);

        ListTag presetList = new ListTag();
        for (PaintPresetEntry p : presets.values()) {
            presetList.add(FreePaintNbtCodec.writePreset(p));
        }
        tag.put("Presets", presetList);
        return tag;
    }

    public static PaintRegistrySavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        PaintRegistrySavedData data = new PaintRegistrySavedData();
        data.manifestVersion = Math.max(1L, tag.getLong("ManifestVersion"));
        ListTag blobList = tag.getList("Blobs", Tag.TAG_COMPOUND);
        for (int i = 0; i < blobList.size(); i++) {
            String hash = blobList.getCompound(i).getString("Hash");
            if (PaintLimits.isValidHash(hash)) data.activeHashes.add(hash);
        }
        ListTag presetList = tag.getList("Presets", Tag.TAG_COMPOUND);
        for (int i = 0; i < presetList.size(); i++) {
            if (data.presets.size() >= PaintLimits.MAX_PRESETS) break;
            PaintPresetEntry entry = FreePaintNbtCodec.readPreset(presetList.getCompound(i));
            if (entry != null) {
                data.presets.put(entry.id(), entry);
                for (String h : entry.allReferencedHashes()) {
                    if (PaintLimits.isValidHash(h)) data.activeHashes.add(h);
                }
            }
        }
        return data;
    }

    private Optional<CustomAssetLifecyclePolicy> lifecycleLocked() {
        Optional<CustomAssetLifecyclePolicy> opt = NeoForgeHexieServerState.customAssetLifecycle();
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        CustomAssetLifecyclePolicy lifecycle = opt.get();
        if (syncedLifecycle != lifecycle) {
            lifecycle.restoreState(this.manifestVersion, this.activeHashes, this.presets.values());
            syncedLifecycle = lifecycle;
            if (mirrorFromSnapshotLocked(lifecycle.manifestSnapshot())) {
                setDirty();
            }
        }
        return opt;
    }

    private boolean mirrorFromSnapshotLocked(CustomAssetLifecyclePolicy.ManifestSnapshot snap) {
        boolean changed = snap.manifestVersion() != this.manifestVersion
                || !this.activeHashes.equals(snap.activePaintHashes())
                || this.presets.size() != snap.presets().size();
        if (!changed) {
            for (PaintPresetEntry entry : snap.presets()) {
                if (!entry.equals(this.presets.get(entry.id()))) {
                    changed = true;
                    break;
                }
            }
        }
        this.manifestVersion = snap.manifestVersion();
        this.activeHashes.clear();
        this.activeHashes.addAll(snap.activePaintHashes());
        this.presets.clear();
        for (PaintPresetEntry entry : snap.presets()) {
            this.presets.put(entry.id(), entry);
        }
        return changed;
    }
}
