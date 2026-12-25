package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.sticker.StickerData.AnchorKey;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;

/**
 * Pure-Java thread-safe spatial and chunk index for Free Stickers (parametric windows &amp; image decals).
 *
 * <p>Supports both single-chunk storage (backing {@code ChunkStickerData}) and multi-chunk world/client
 * caches (backing {@code StickerClientController} and {@code iTrains} 3D stage discovery):
 * <ul>
 *   <li>Maintains a primary map keyed by {@link AnchorKey}, a reverse index from every covered {@link Cell}
 *       to affecting {@link AnchorKey}s, and a chunk bucket index for O(chunkSize) sync/unload;</li>
 *   <li>{@link #upsert(StickerEntry)} / {@link #put(StickerEntry)} return any overwritten previous entry
 *       so callers can deterministically release superseded decal asset leases;</li>
 *   <li>{@link #allEntries()} and {@link #entriesInRegion(Cell, Cell)} always expose BOTH
 *       {@link StickerMode#WINDOW} and {@link StickerMode#DECAL} entries.</li>
 * </ul>
 */
public final class StickerChunkIndex {
    private final Map<AnchorKey, StickerEntry> entries = new LinkedHashMap<>();
    private final Map<Cell, Set<AnchorKey>> reverseIndex = new HashMap<>();
    private final Map<Long, Set<AnchorKey>> chunkIndex = new HashMap<>();
    private final Map<AnchorKey, Long> entryChunkKeys = new HashMap<>();
    private final Map<String, Integer> decalReferences = new HashMap<>();
    private final Map<UUID, AnchorKey> fragments = new HashMap<>();
    private long highestDecalLayer;

    // Entries and their parameters are immutable. Keep the same view until that mode changes.
    private List<StickerEntry> windows = List.of();
    private List<StickerEntry> decals = List.of();

    /** Packs integer chunk coordinates into a single deterministic 64-bit key. */
    public static long packChunk(int chunkX, int chunkZ) {
        return (((long) chunkX) << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    /** Computes the chunk key owning a block cell via {@code (x >> 4, z >> 4)}. */
    public static long chunkKeyForCell(Cell cell) {
        Objects.requireNonNull(cell, "cell");
        return packChunk(cell.x() >> 4, cell.z() >> 4);
    }

    public synchronized Optional<StickerEntry> findExact(Cell anchor, Face facing) {
        if (anchor == null || facing == null) return Optional.empty();
        return Optional.ofNullable(entries.get(new AnchorKey(anchor, facing)));
    }

    public synchronized Optional<StickerEntry> findById(UUID id) {
        if (id == null) return Optional.empty();
        AnchorKey fragment = fragments.get(id);
        if (fragment != null) return Optional.ofNullable(entries.get(fragment));
        for (StickerEntry e : entries.values()) {
            if (id.equals(e.id())) return Optional.of(e);
        }
        return Optional.empty();
    }

    /** Returns all indexed stickers — BOTH {@link StickerMode#WINDOW} and {@link StickerMode#DECAL}. */
    public synchronized List<StickerEntry> allEntries() {
        return entries.isEmpty() ? List.of() : List.copyOf(entries.values());
    }

    /** Returns all indexed {@link StickerMode#WINDOW} stickers. */
    public synchronized List<StickerEntry> allWindows() {
        if (windows == null) windows = matching(StickerMode.WINDOW);
        return windows;
    }

    /** Returns all indexed {@link StickerMode#DECAL} stickers that carry a non-empty image hash. */
    public synchronized List<StickerEntry> allDecals() {
        if (decals == null) decals = decalReferences.isEmpty() ? List.of() : matching(StickerMode.DECAL);
        return decals;
    }

    private List<StickerEntry> matching(StickerMode mode) {
        List<StickerEntry> out = new ArrayList<>();
        for (StickerEntry e : entries.values()) {
            if (e.mode() == mode && (mode != StickerMode.DECAL || e.decal().hasImage())) out.add(e);
        }
        return List.copyOf(out);
    }

    public synchronized boolean hasAnyWindows() {
        return !allWindows().isEmpty();
    }

    private void invalidateView(StickerEntry entry) {
        if (entry.mode() == StickerMode.WINDOW) windows = null;
        if (entry.mode() == StickerMode.DECAL && entry.decal().hasImage()) decals = null;
    }

    /** Query host chunks, including roots of multi-cell models that extend past the ray. */
    public synchronized List<StickerEntry> fragmentsInChunks(int minX, int minZ, int maxX, int maxZ) {
        if (fragments.isEmpty()) return List.of();
        var result = new ArrayList<StickerEntry>();
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            var keys = chunkIndex.get(packChunk(x, z));
            if (keys == null) continue;
            for (var key : keys) {
                var e = entries.get(key);
                if (e != null && e.fragment() != null) result.add(e);
            }
        }
        return result;
    }

    /** Returns all entries stored in chunk {@code (chunkX, chunkZ)} (both WINDOW and DECAL). */
    public synchronized List<StickerEntry> entriesInChunk(int chunkX, int chunkZ) {
        Set<AnchorKey> keys = chunkIndex.get(packChunk(chunkX, chunkZ));
        if (keys == null || keys.isEmpty()) return List.of();
        List<StickerEntry> out = new ArrayList<>(keys.size());
        for (AnchorKey key : keys) {
            StickerEntry e = entries.get(key);
            if (e != null) out.add(e);
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    /** Returns all entries (both WINDOW and DECAL) anchored at or overlapping {@code pos}. */
    public synchronized List<StickerEntry> entriesAffecting(Cell pos) {
        if (pos == null) return List.of();
        Set<AnchorKey> keys = reverseIndex.get(pos);
        if (keys == null || keys.isEmpty()) return List.of();
        List<StickerEntry> out = new ArrayList<>(keys.size());
        for (AnchorKey key : keys) {
            StickerEntry e = entries.get(key);
            if (e != null) out.add(e);
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    /** Returns all entries affecting {@code pos} matching {@code facing} (or any face when {@code facing == null}). */
    public synchronized List<StickerEntry> entriesAffecting(Cell pos, Face facing) {
        if (pos == null) return List.of();
        Set<AnchorKey> keys = reverseIndex.get(pos);
        if (keys == null || keys.isEmpty()) return List.of();
        List<StickerEntry> out = new ArrayList<>(keys.size());
        for (AnchorKey key : keys) {
            if (facing != null && key.facing() != facing) continue;
            StickerEntry e = entries.get(key);
            if (e != null) out.add(e);
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    /**
     * Returns all entries affecting {@code pos} filtered by {@code filterMode} (nullable for both modes),
     * seamlessly replacing any matching anchor with {@code liveOverride} (e.g. active Free-Camera edit entry).
     */
    public synchronized List<StickerEntry> entriesAffecting(Cell pos, StickerEntry liveOverride, StickerMode filterMode) {
        if (pos == null) return List.of();
        AnchorKey ovKey = liveOverride != null ? liveOverride.anchorKey() : null;
        List<StickerEntry> out = null;
        Set<AnchorKey> keys = reverseIndex.get(pos);
        if (keys != null && !keys.isEmpty()) {
            for (AnchorKey key : keys) {
                if (ovKey != null && ovKey.equals(key)) continue;
                StickerEntry e = entries.get(key);
                if (e == null) continue;
                if (filterMode != null && e.mode() != filterMode) continue;
                if (out == null) out = new ArrayList<>(2);
                out.add(e);
            }
        }
        if (liveOverride != null && (filterMode == null || liveOverride.mode() == filterMode)) {
            if (pos.equals(liveOverride.anchorCell()) || liveOverride.footprint().contains(pos)) {
                if (out == null) out = new ArrayList<>(2);
                out.add(liveOverride);
            }
        }
        return out == null ? List.of() : List.copyOf(out);
    }

    /**
     * Finds the first entry anchored at or overlapping {@code pos}, optionally filtered by {@code facing}
     * and {@code filterMode} (either may be {@code null} to match all).
     */
    public synchronized Optional<StickerEntry> findTouching(Cell pos, Face facing, StickerMode filterMode) {
        if (pos == null) return Optional.empty();
        if (facing != null) {
            StickerEntry exact = entries.get(new AnchorKey(pos, facing));
            if (exact != null && (filterMode == null || exact.mode() == filterMode)) {
                return Optional.of(exact);
            }
        }
        Set<AnchorKey> keys = reverseIndex.get(pos);
        if (keys == null || keys.isEmpty()) return Optional.empty();
        for (AnchorKey key : keys) {
            if (facing != null && key.facing() != facing) continue;
            StickerEntry e = entries.get(key);
            if (e != null && e.fragment() == null && (filterMode == null || e.mode() == filterMode)) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }

    public synchronized boolean hasStickerTouching(Cell pos, Face facing) {
        return findTouching(pos, facing, null).isPresent();
    }

    /**
     * Returns all distinct stickers — BOTH {@link StickerMode#WINDOW} and {@link StickerMode#DECAL} —
     * whose anchor cell OR any affected footprint cell lies within the inclusive region {@code [min, max]}.
     */
    public synchronized List<StickerEntry> entriesInRegion(Cell min, Cell max) {
        if (min == null || max == null || entries.isEmpty()) return List.of();
        int minX = Math.min(min.x(), max.x());
        int minY = Math.min(min.y(), max.y());
        int minZ = Math.min(min.z(), max.z());
        int maxX = Math.max(min.x(), max.x());
        int maxY = Math.max(min.y(), max.y());
        int maxZ = Math.max(min.z(), max.z());
        long reach = StickerData.MAX_STICKER_REACH;

        List<StickerEntry> out = new ArrayList<>();
        for (StickerEntry e : entries.values()) {
            Cell anchor = e.anchorCell();
            if (inside(anchor, minX, minY, minZ, maxX, maxY, maxZ)) {
                out.add(e);
                continue;
            }
            if ((long) anchor.x() < (long) minX - reach || (long) anchor.x() > (long) maxX + reach
                    || (long) anchor.y() < (long) minY - reach || (long) anchor.y() > (long) maxY + reach
                    || (long) anchor.z() < (long) minZ - reach || (long) anchor.z() > (long) maxZ + reach) {
                continue;
            }
            for (Cell aff : e.footprint()) {
                if (inside(aff, minX, minY, minZ, maxX, maxY, maxZ)) {
                    out.add(e);
                    break;
                }
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    /**
     * Inserts or replaces the sticker at {@code entry.anchorKey()}, updating all reverse and chunk indices.
     *
     * @return the overwritten previous entry if one existed at the same {@link AnchorKey}, enabling
     *         deterministic asset lease release for superseded decals.
     */
    public synchronized Optional<StickerEntry> upsert(StickerEntry entry) {
        Objects.requireNonNull(entry, "entry");
        AnchorKey key = entry.anchorKey();
        StickerEntry prev = entries.put(key, entry);
        if (prev != null) {
            unindexReverseAndChunk(prev);
        }
        indexReverseAndChunk(entry, chunkKeyForCell(entry.anchorCell()));
        return Optional.ofNullable(prev);
    }

    /** Alias for {@link #upsert(StickerEntry)}. */
    public synchronized Optional<StickerEntry> put(StickerEntry entry) {
        return upsert(entry);
    }

    /** Removes the exact sticker anchored at {@code (anchor, facing)}, returning it if present. */
    public synchronized Optional<StickerEntry> removeExact(Cell anchor, Face facing) {
        if (anchor == null || facing == null) return Optional.empty();
        AnchorKey key = new AnchorKey(anchor, facing);
        StickerEntry removed = entries.remove(key);
        if (removed != null) {
            unindexReverseAndChunk(removed);
        }
        return Optional.ofNullable(removed);
    }

    /** Removes the first sticker matching {@code id}, returning it if present. */
    public synchronized Optional<StickerEntry> removeById(UUID id) {
        if (id == null) return Optional.empty();
        AnchorKey fragment = fragments.get(id);
        if (fragment != null) {
            StickerEntry removed = entries.remove(fragment);
            unindexReverseAndChunk(removed);
            return Optional.of(removed);
        }
        for (Iterator<Map.Entry<AnchorKey, StickerEntry>> it = entries.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<AnchorKey, StickerEntry> pair = it.next();
            if (id.equals(pair.getValue().id())) {
                StickerEntry removed = pair.getValue();
                it.remove();
                unindexReverseAndChunk(removed);
                return Optional.of(removed);
            }
        }
        return Optional.empty();
    }

    /**
     * Removes every entry anchored at or covering {@code pos} on {@code facing} (or on any face when
     * {@code facing == null}), returning all removed entries for asset lease release and sync.
     */
    public synchronized List<StickerEntry> removeTouching(Cell pos, Face facing) {
        if (pos == null) return List.of();
        List<StickerEntry> removed = new ArrayList<>();
        if (facing != null) {
            removeExact(pos, facing).ifPresent(removed::add);
        } else {
            for (Face f : Face.values()) {
                removeExact(pos, f).ifPresent(removed::add);
            }
        }
        Set<AnchorKey> keys = reverseIndex.get(pos);
        if (keys != null && !keys.isEmpty()) {
            for (AnchorKey key : List.copyOf(keys)) {
                // The brush picks frozen triangles by ray and removes their shared placement separately.
                if (key.fragmentId() == null && (facing == null || key.facing() == facing)) {
                    StickerEntry e = entries.remove(key);
                    if (e != null) {
                        unindexReverseAndChunk(e);
                        removed.add(e);
                    }
                }
            }
        }
        return removed.isEmpty() ? List.of() : List.copyOf(removed);
    }

    /**
     * Replaces the entire contents of this index with {@code next}, returning the previous entries.
     */
    public synchronized List<StickerEntry> replaceAll(Collection<StickerEntry> next) {
        List<StickerEntry> previous = clear();
        if (next != null) {
            for (StickerEntry e : next) {
                if (e != null) upsert(e);
            }
        }
        return previous;
    }

    /**
     * Replaces all entries registered under chunk {@code (chunkX, chunkZ)} with {@code next},
     * leaving all other chunks untouched, and returns all previously stored entries removed or
     * overwritten (including any cross-chunk key overwrites, for deterministic decal lease release).
     */
    public synchronized List<StickerEntry> replaceChunk(int chunkX, int chunkZ, Collection<StickerEntry> next) {
        long ck = packChunk(chunkX, chunkZ);
        List<StickerEntry> removed = new ArrayList<>(removeChunkInternal(ck));
        if (next != null && !next.isEmpty()) {
            Set<AnchorKey> insertedThisCall = new HashSet<>(next.size());
            for (StickerEntry e : next) {
                if (e == null) continue;
                AnchorKey key = e.anchorKey();
                StickerEntry overwritten = entries.put(key, e);
                if (overwritten != null) {
                    unindexReverseAndChunk(overwritten);
                    if (!insertedThisCall.contains(key)) {
                        removed.add(overwritten);
                    }
                }
                insertedThisCall.add(key);
                indexReverseAndChunk(e, ck);
            }
        }
        return removed.isEmpty() ? List.of() : List.copyOf(removed);
    }

    /** Removes all entries registered under chunk {@code (chunkX, chunkZ)}, returning them. */
    public synchronized List<StickerEntry> removeChunk(int chunkX, int chunkZ) {
        return removeChunkInternal(packChunk(chunkX, chunkZ));
    }

    /** Clears all entries and indices, returning all previously stored entries. */
    public synchronized List<StickerEntry> clear() {
        List<StickerEntry> previous = entries.isEmpty() ? List.of() : List.copyOf(entries.values());
        entries.clear();
        fragments.clear();
        highestDecalLayer = 0;
        reverseIndex.clear();
        chunkIndex.clear();
        entryChunkKeys.clear();
        decalReferences.clear();
        windows = List.of();
        decals = List.of();
        return previous;
    }

    public synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized boolean hasFragments() {
        return !fragments.isEmpty();
    }

    /** Includes imported layers. Removal need not lower the next placement's starting point. */
    public synchronized long highestDecalLayer() {
        return highestDecalLayer;
    }

    public synchronized int chunkCount() {
        return chunkIndex.size();
    }

    public synchronized boolean referencesDecal(String hash) {
        return hash != null && decalReferences.containsKey(hash.toLowerCase(Locale.ROOT));
    }

    /** Returns all distinct non-empty decal image hashes referenced by {@link StickerMode#DECAL} entries. */
    public synchronized Set<String> allReferencedHashes() {
        if (entries.isEmpty()) return Set.of();
        Set<String> hashes = new LinkedHashSet<>();
        for (StickerEntry e : entries.values()) {
            if (e.mode() == StickerMode.DECAL && e.decal().hasImage()) {
                hashes.add(e.decal().imageHash());
            }
        }
        return hashes.isEmpty() ? Set.of() : Collections.unmodifiableSet(hashes);
    }

    /** Returns all valid SHA-256 {@link AssetHash}es referenced by {@link StickerMode#DECAL} entries. */
    public synchronized Set<AssetHash> allReferencedAssetHashes() {
        if (entries.isEmpty()) return Set.of();
        Set<AssetHash> hashes = new LinkedHashSet<>();
        for (StickerEntry e : entries.values()) {
            if (e.mode() == StickerMode.DECAL && AssetHash.isValidHex(e.decal().imageHash())) {
                hashes.add(new AssetHash(e.decal().imageHash()));
            }
        }
        return hashes.isEmpty() ? Set.of() : Collections.unmodifiableSet(hashes);
    }

    private List<StickerEntry> removeChunkInternal(long ck) {
        Set<AnchorKey> keys = chunkIndex.remove(ck);
        if (keys == null || keys.isEmpty()) return List.of();
        List<StickerEntry> removed = new ArrayList<>(keys.size());
        for (AnchorKey key : List.copyOf(keys)) {
            entryChunkKeys.remove(key);
            StickerEntry e = entries.remove(key);
            if (e != null) {
                unindexReverseOnly(e);
                removed.add(e);
            }
        }
        return removed.isEmpty() ? List.of() : List.copyOf(removed);
    }

    private void indexReverseAndChunk(StickerEntry entry, long ck) {
        invalidateView(entry);
        if (entry.mode() == StickerMode.DECAL && entry.decal().hasImage()) {
            decalReferences.merge(entry.decal().imageHash().toLowerCase(Locale.ROOT), 1, Integer::sum);
        }
        AnchorKey key = entry.anchorKey();
        if (entry.fragment() != null) {
            fragments.put(entry.id(), key);
            highestDecalLayer = Math.max(highestDecalLayer, entry.fragment().layer());
        }
        reverseIndex.computeIfAbsent(entry.anchorCell(), c -> new LinkedHashSet<>()).add(key);
        if (entry.fragment() == null) for (Cell affected : entry.footprint()) {
            reverseIndex.computeIfAbsent(affected, c -> new LinkedHashSet<>()).add(key);
        }
        chunkIndex.computeIfAbsent(ck, k -> new LinkedHashSet<>()).add(key);
        entryChunkKeys.put(key, ck);
    }

    private void unindexReverseAndChunk(StickerEntry entry) {
        AnchorKey key = entry.anchorKey();
        unindexReverseOnly(entry);
        Long ck = entryChunkKeys.remove(key);
        if (ck != null) {
            Set<AnchorKey> bucket = chunkIndex.get(ck);
            if (bucket != null) {
                bucket.remove(key);
                if (bucket.isEmpty()) chunkIndex.remove(ck);
            }
        }
    }

    private void unindexReverseOnly(StickerEntry entry) {
        invalidateView(entry);
        if (entry.mode() == StickerMode.DECAL && entry.decal().hasImage()) {
            decalReferences.computeIfPresent(entry.decal().imageHash().toLowerCase(Locale.ROOT),
                    (hash, count) -> count == 1 ? null : count - 1);
        }
        AnchorKey key = entry.anchorKey();
        if (entry.fragment() != null) fragments.remove(entry.id(), key);
        removeReverse(entry.anchorCell(), key);
        if (entry.fragment() == null) for (Cell affected : entry.footprint()) {
            removeReverse(affected, key);
        }
    }

    private void removeReverse(Cell pos, AnchorKey key) {
        Set<AnchorKey> set = reverseIndex.get(pos);
        if (set != null) {
            set.remove(key);
            if (set.isEmpty()) reverseIndex.remove(pos);
        }
    }

    private static boolean inside(Cell cell, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        return cell.x() >= minX && cell.x() <= maxX
                && cell.y() >= minY && cell.y() <= maxY
                && cell.z() >= minZ && cell.z() <= maxZ;
    }
}
