package willow.train.hexie.world.paint;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintPresetEntry;

/**
 * World-level server-authoritative metadata store for Free Paint:
 * - Tracks monotonic {@code manifestVersion} for event-driven client cache sync.
 * - Tracks active blob hashes, reference counts, and unreferenced timestamps for grace-period GC.
 * - Stores named saved livery presets that appear in Creative Mode inventory.
 */
public final class PaintRegistrySavedData extends SavedData {
    private static final String DATA_NAME = "hexie_free_paints";

    private static final class BlobMeta {
        int refCount;
        long unreferencedSinceMs;
    }

    private long manifestVersion = 1L;
    private final Map<String, BlobMeta> blobs = new LinkedHashMap<>();
    private final Map<String, PaintPresetEntry> presets = new LinkedHashMap<>();

    public static PaintRegistrySavedData get(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld.getDataStorage().computeIfAbsent(
                new Factory<>(PaintRegistrySavedData::new, PaintRegistrySavedData::load),
                DATA_NAME);
    }

    public synchronized long manifestVersion() {
        return manifestVersion;
    }

    public synchronized Set<String> activeHashes() {
        return Set.copyOf(blobs.keySet());
    }

    public synchronized boolean containsBlob(String hash) {
        return blobs.containsKey(hash);
    }

    public synchronized List<PaintPresetEntry> presets() {
        var list = new ArrayList<>(presets.values());
        list.sort(Comparator.comparingLong(PaintPresetEntry::updatedAtEpochMs).reversed()
                .thenComparing(PaintPresetEntry::name));
        return List.copyOf(list);
    }

    public synchronized boolean registerBlobIfAbsent(String hash) {
        if (!PaintLimits.isValidHash(hash)) return false;
        BlobMeta existing = blobs.get(hash);
        if (existing != null) {
            // Refresh grace timer if freshly re-uploaded while unreferenced
            if (existing.refCount <= 0) {
                existing.unreferencedSinceMs = System.currentTimeMillis();
                setDirty();
            }
            return false;
        }
        BlobMeta meta = new BlobMeta();
        meta.refCount = 0;
        meta.unreferencedSinceMs = System.currentTimeMillis();
        blobs.put(hash, meta);
        manifestVersion++;
        setDirty();
        return true;
    }

    public synchronized void retainHash(String hash) {
        if (!PaintLimits.isValidHash(hash)) return;
        BlobMeta meta = blobs.computeIfAbsent(hash, k -> new BlobMeta());
        meta.refCount = Math.max(0, meta.refCount) + 1;
        meta.unreferencedSinceMs = 0L;
        setDirty();
    }

    public synchronized void releaseHash(String hash) {
        if (!PaintLimits.isValidHash(hash)) return;
        BlobMeta meta = blobs.get(hash);
        if (meta == null) return;
        meta.refCount = Math.max(0, meta.refCount - 1);
        if (meta.refCount == 0 && !isReferencedByAnyPreset(hash)) {
            meta.unreferencedSinceMs = System.currentTimeMillis();
        }
        setDirty();
    }

    public synchronized void retainHashes(java.util.Collection<String> hashes) {
        if (hashes == null) return;
        for (String hash : hashes) {
            retainHash(hash);
        }
    }

    public synchronized void releaseHashes(java.util.Collection<String> hashes) {
        if (hashes == null) return;
        for (String hash : hashes) {
            releaseHash(hash);
        }
    }

    public synchronized void retainConfig(FreePaintConfig cfg) {
        if (cfg == null) return;
        retainHashes(cfg.allReferencedHashes());
    }

    public synchronized void releaseConfig(FreePaintConfig cfg) {
        if (cfg == null) return;
        releaseHashes(cfg.allReferencedHashes());
    }

    public synchronized long upsertPreset(PaintPresetEntry entry) {
        if (entry == null || entry.id().isEmpty()) return manifestVersion;
        PaintPresetEntry prev = presets.get(entry.id());
        if (prev == null && presets.size() >= PaintLimits.MAX_PRESETS) {
            return manifestVersion;
        }
        if (prev != null) {
            releaseHashes(prev.allReferencedHashes());
        }
        presets.put(entry.id(), entry);
        retainHashes(entry.allReferencedHashes());
        manifestVersion++;
        setDirty();
        return manifestVersion;
    }

    public synchronized long deletePreset(String presetId) {
        if (presetId == null || presetId.isEmpty()) return -1L;
        PaintPresetEntry prev = presets.remove(presetId);
        if (prev == null) return -1L;
        releaseHashes(prev.allReferencedHashes());
        manifestVersion++;
        setDirty();
        return manifestVersion;
    }

    public synchronized List<String> collectExpiredBlobs(long nowMs, long graceMs) {
        List<String> evicted = new ArrayList<>();
        Set<String> presetHashes = collectPresetHashes();
        var it = blobs.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            String hash = e.getKey();
            BlobMeta meta = e.getValue();
            if (meta.refCount > 0 || presetHashes.contains(hash)) {
                meta.unreferencedSinceMs = 0L;
                continue;
            }
            if (meta.unreferencedSinceMs <= 0L) {
                meta.unreferencedSinceMs = nowMs;
                setDirty();
                continue;
            }
            if (nowMs - meta.unreferencedSinceMs >= graceMs) {
                evicted.add(hash);
                it.remove();
            }
        }
        if (!evicted.isEmpty()) {
            manifestVersion++;
            setDirty();
        }
        return evicted;
    }

    private boolean isReferencedByAnyPreset(String hash) {
        for (PaintPresetEntry p : presets.values()) {
            if (p.allReferencedHashes().contains(hash)) {
                return true;
            }
        }
        return false;
    }

    private Set<String> collectPresetHashes() {
        Set<String> set = new HashSet<>();
        for (PaintPresetEntry p : presets.values()) {
            set.addAll(p.allReferencedHashes());
        }
        return set;
    }

    @Override
    public synchronized CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong("ManifestVersion", manifestVersion);

        ListTag blobList = new ListTag();
        for (var e : blobs.entrySet()) {
            CompoundTag bt = new CompoundTag();
            bt.putString("Hash", e.getKey());
            bt.putInt("RefCount", e.getValue().refCount);
            bt.putLong("UnrefMs", e.getValue().unreferencedSinceMs);
            blobList.add(bt);
        }
        tag.put("Blobs", blobList);

        ListTag presetList = new ListTag();
        for (PaintPresetEntry p : presets.values()) {
            presetList.add(p.writeNbt());
        }
        tag.put("Presets", presetList);
        return tag;
    }

    public static PaintRegistrySavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        PaintRegistrySavedData data = new PaintRegistrySavedData();
        data.manifestVersion = Math.max(1L, tag.getLong("ManifestVersion"));
        ListTag blobList = tag.getList("Blobs", Tag.TAG_COMPOUND);
        for (int i = 0; i < blobList.size(); i++) {
            CompoundTag bt = blobList.getCompound(i);
            String hash = bt.getString("Hash");
            if (!PaintLimits.isValidHash(hash)) continue;
            BlobMeta meta = new BlobMeta();
            meta.refCount = Math.max(0, bt.getInt("RefCount"));
            meta.unreferencedSinceMs = bt.getLong("UnrefMs");
            data.blobs.put(hash, meta);
        }
        ListTag presetList = tag.getList("Presets", Tag.TAG_COMPOUND);
        for (int i = 0; i < presetList.size(); i++) {
            PaintPresetEntry entry = PaintPresetEntry.readNbt(presetList.getCompound(i));
            if (entry != null) {
                data.presets.put(entry.id(), entry);
            }
        }
        return data;
    }
}
