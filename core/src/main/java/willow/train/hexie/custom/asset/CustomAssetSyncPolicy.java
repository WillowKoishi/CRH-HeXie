package willow.train.hexie.custom.asset;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;

/**
 * Pure-Java server-side synchronization coordinator for FreePaint manifests/batches,
 * periodic 60-second GC sweep scheduling, per-player known-hash tracking, and 64 KiB
 * workbench asset chunk slicing.
 *
 * <p>Preserves exact original {@code PaintSyncEvents}, {@code PaintSyncAckC2SPacket},
 * {@code PaintBatchRequestC2SPacket}, {@code PaintBatchDataS2CPacket}, and
 * {@code ModelWorkbenchAssetRequestC2SPacket} semantics with zero Minecraft imports:
 * <ul>
 *   <li>Login manifest push sends active paint hash set + saved presets ONCE (zero bulk image flood).</li>
 *   <li>Client ACK records every server-active hash absent from {@code missingHashes} as known on client disk,
 *       and immediately returns only the requested missing hashes for lazy serving.</li>
 *   <li>Event-driven delta broadcast pushes newly added paint PNG blobs ONLY to players who do not
 *       already hold those hashes.</li>
 *   <li>60-second ({@value #GC_INTERVAL_TICKS} ticks) sweep runs {@link CustomAssetLifecyclePolicy#sweepExpired}
 *       and strips evicted hashes from all online players' known-hash tracking sets.</li>
 * </ul>
 */
public final class CustomAssetSyncPolicy {
    public static final int GC_INTERVAL_TICKS = CustomAssetLifecyclePolicy.GC_INTERVAL_TICKS; // 1200 ticks (60s)
    public static final int DEFAULT_MAX_BATCH_REQUEST = 16; // Original PaintLimits.MAX_BATCH_REQUEST
    public static final int WORKBENCH_CHUNK_SIZE = CustomAssetLifecyclePolicy.UPLOAD_CHUNK_SIZE; // 64 KiB
    public static final int MAX_CHUNKS = CustomAssetLifecyclePolicy.UPLOAD_MAX_CHUNKS; // 256

    public record ManifestDelta(
            long manifestVersion,
            List<String> addedHashes,
            List<String> removedHashes,
            List<PaintPresetEntry> upsertedPresets,
            List<String> removedPresetIds
    ) {
        public ManifestDelta {
            addedHashes = addedHashes == null ? List.of() : List.copyOf(addedHashes);
            removedHashes = removedHashes == null ? List.of() : List.copyOf(removedHashes);
            upsertedPresets = upsertedPresets == null ? List.of() : List.copyOf(upsertedPresets);
            removedPresetIds = removedPresetIds == null ? List.of() : List.copyOf(removedPresetIds);
        }

        public ManifestDelta(
                List<String> addedHashes,
                List<String> removedHashes,
                List<PaintPresetEntry> upsertedPresets,
                List<String> removedPresetIds) {
            this(0L, addedHashes, removedHashes, upsertedPresets, removedPresetIds);
        }

        public boolean isEmpty() {
            return addedHashes.isEmpty()
                    && removedHashes.isEmpty()
                    && upsertedPresets.isEmpty()
                    && removedPresetIds.isEmpty();
        }
    }

    public record LoginSyncPlan(long manifestVersion, Set<String> activeHashes, List<PaintPresetEntry> presets) {
        public LoginSyncPlan {
            activeHashes = activeHashes == null ? Set.of() : Set.copyOf(activeHashes);
            presets = presets == null ? List.of() : List.copyOf(presets);
        }
    }

    public record BroadcastPlan(ManifestDelta delta, Map<UUID, Map<String, byte[]>> perPlayerPushedBlobs) {
        public BroadcastPlan {
            Objects.requireNonNull(delta, "delta");
            perPlayerPushedBlobs = perPlayerPushedBlobs == null
                    ? Map.of()
                    : Collections.unmodifiableMap(perPlayerPushedBlobs);
        }
    }

    public record BlobChunkSlice(String hash, int chunkIndex, int totalChunks, byte[] data) {
        public BlobChunkSlice {
            Objects.requireNonNull(hash, "hash");
            Objects.requireNonNull(data, "data");
            data = data.clone();
        }

        @Override
        public byte[] data() {
            return data.clone();
        }
    }

    private final Map<UUID, Set<String>> playerKnownHashes = new ConcurrentHashMap<>();
    private int gcTickCounter = 0;

    // ---- Player & Server Lifecycle ----

    public void onPlayerJoin(UUID playerId) {
        if (playerId == null) {
            return;
        }
        playerKnownHashes.put(playerId, ConcurrentHashMap.newKeySet());
    }

    public LoginSyncPlan onPlayerJoin(UUID playerId, CustomAssetLifecyclePolicy lifecycle) {
        Objects.requireNonNull(lifecycle, "lifecycle");
        onPlayerJoin(playerId);
        CustomAssetLifecyclePolicy.ManifestSnapshot snap = lifecycle.manifestSnapshot();
        return new LoginSyncPlan(snap.manifestVersion(), snap.activePaintHashes(), snap.presets());
    }

    public void onPlayerLogout(UUID playerId) {
        if (playerId == null) {
            return;
        }
        playerKnownHashes.remove(playerId);
    }

    public synchronized void onServerStopping() {
        playerKnownHashes.clear();
        gcTickCounter = 0;
    }

    public void clearAll() {
        onServerStopping();
    }

    // ---- Known-Hash Tracking ----

    public void markPlayerKnown(UUID playerId, Collection<String> hashes) {
        if (playerId == null || hashes == null || hashes.isEmpty()) {
            return;
        }
        Set<String> known = playerKnownHashes.computeIfAbsent(playerId, k -> ConcurrentHashMap.newKeySet());
        for (String h : hashes) {
            if (AssetHash.isValidHex(h)) {
                known.add(h);
            }
        }
    }

    public void markPlayerKnown(UUID playerId, String... hashes) {
        if (playerId == null || hashes == null || hashes.length == 0) {
            return;
        }
        Set<String> known = playerKnownHashes.computeIfAbsent(playerId, k -> ConcurrentHashMap.newKeySet());
        for (String h : hashes) {
            if (AssetHash.isValidHex(h)) {
                known.add(h);
            }
        }
    }

    public boolean playerKnowsHash(UUID playerId, String hash) {
        if (playerId == null || !AssetHash.isValidHex(hash)) {
            return false;
        }
        Set<String> known = playerKnownHashes.get(playerId);
        return known != null && known.contains(hash);
    }

    public Set<String> knownHashesOf(UUID playerId) {
        if (playerId == null) {
            return Set.of();
        }
        Set<String> known = playerKnownHashes.get(playerId);
        return known == null ? Set.of() : Set.copyOf(known);
    }

    public void onHashesEvicted(Collection<String> evictedHashes) {
        if (evictedHashes == null || evictedHashes.isEmpty()) {
            return;
        }
        for (Set<String> known : playerKnownHashes.values()) {
            known.removeAll(evictedHashes);
        }
    }

    public List<UUID> playersMissingHash(Collection<UUID> onlinePlayers, String hash) {
        if (onlinePlayers == null || onlinePlayers.isEmpty() || !AssetHash.isValidHex(hash)) {
            return List.of();
        }
        List<UUID> missing = new ArrayList<>();
        for (UUID playerId : onlinePlayers) {
            if (playerId == null) {
                continue;
            }
            Set<String> known = playerKnownHashes.get(playerId);
            if (known == null || !known.contains(hash)) {
                missing.add(playerId);
            }
        }
        return List.copyOf(missing);
    }

    // ---- Client ACK & Lazy Batch Planning ----

    /**
     * Processes a client login manifest ACK matching {@code PaintSyncEvents.onClientAck}:
     * marks every hash in {@code serverActiveHashes} not listed in {@code missingHashes} as already
     * present in the player's local disk cache, and returns the bounded list of valid missing hashes
     * to serve immediately.
     */
    public List<String> onClientAck(
            UUID playerId,
            long manifestVersion,
            List<String> missingHashes,
            Set<String> serverActiveHashes) {
        return onClientAck(playerId, manifestVersion, missingHashes, serverActiveHashes, DEFAULT_MAX_BATCH_REQUEST);
    }

    public List<String> onClientAck(
            UUID playerId,
            long manifestVersion,
            List<String> missingHashes,
            Set<String> serverActiveHashes,
            int maxBatch) {
        if (playerId == null) {
            return List.of();
        }
        Set<String> missingSet = new HashSet<>();
        if (missingHashes != null) {
            for (String h : missingHashes) {
                if (AssetHash.isValidHex(h)) {
                    missingSet.add(h);
                }
            }
        }
        Set<String> known = playerKnownHashes.computeIfAbsent(playerId, k -> ConcurrentHashMap.newKeySet());
        if (serverActiveHashes != null) {
            for (String h : serverActiveHashes) {
                if (AssetHash.isValidHex(h) && !missingSet.contains(h)) {
                    known.add(h);
                }
            }
        }
        if (missingHashes == null || missingHashes.isEmpty()) {
            return List.of();
        }
        return filterBatchRequest(playerId, missingHashes, maxBatch, serverActiveHashes);
    }

    /**
     * Validates, deduplicates, and bounds a C2S lazy paint batch request against currently available
     * server hashes (preserving request order).
     */
    public List<String> filterBatchRequest(
            UUID playerId,
            List<String> requestedHashes,
            int maxCount,
            Set<String> availableHashes) {
        if (requestedHashes == null || requestedHashes.isEmpty() || maxCount <= 0) {
            return List.of();
        }
        Set<String> selected = new LinkedHashSet<>(Math.min(maxCount, requestedHashes.size()));
        for (String hash : requestedHashes) {
            if (selected.size() >= maxCount) {
                break;
            }
            if (!AssetHash.isValidHex(hash) || selected.contains(hash)) {
                continue;
            }
            if (availableHashes != null && !availableHashes.contains(hash)) {
                continue;
            }
            selected.add(hash);
        }
        return List.copyOf(selected);
    }

    /**
     * Resolves a C2S paint batch request into validated PNG bytes (&lt;= 16 KiB) and marks every
     * served hash as known by {@code playerId} (exact parity with {@code PaintSyncEvents.handleBatchRequest}).
     */
    public Map<String, byte[]> planBatchServe(
            UUID playerId,
            List<String> requestedHashes,
            int maxCount,
            Function<String, Optional<byte[]>> blobLoader) {
        if (playerId == null || requestedHashes == null || requestedHashes.isEmpty()
                || maxCount <= 0 || blobLoader == null) {
            return Map.of();
        }
        Map<String, byte[]> batch = new LinkedHashMap<>();
        int count = 0;
        for (String hash : requestedHashes) {
            if (count >= maxCount) {
                break;
            }
            if (!AssetHash.isValidHex(hash) || batch.containsKey(hash)) {
                continue;
            }
            Optional<byte[]> opt = blobLoader.apply(hash);
            if (opt != null && opt.isPresent()) {
                byte[] bytes = opt.get();
                if (bytes != null && bytes.length > 0 && bytes.length <= PaintLimits.MAX_PNG_BYTES) {
                    batch.put(hash, bytes.clone());
                    count++;
                }
            }
        }
        if (!batch.isEmpty()) {
            markPlayerKnown(playerId, batch.keySet());
        }
        return Collections.unmodifiableMap(batch);
    }

    // ---- Event-Driven Delta Broadcast Planning ----

    /**
     * Builds an immutable {@link BroadcastPlan} matching {@code PaintSyncEvents.broadcastDelta}:
     * emits the lightweight {@link ManifestDelta} for all online players and computes minimal
     * per-player pushed PNG maps containing ONLY hashes each player does not already know.
     */
    public BroadcastPlan planBroadcastDelta(
            Collection<UUID> onlinePlayers,
            long manifestVersion,
            List<String> addedHashes,
            List<String> removedHashes,
            List<PaintPresetEntry> upsertedPresets,
            List<String> removedPresetIds,
            Map<String, byte[]> pushedBlobs) {
        ManifestDelta delta = new ManifestDelta(
                manifestVersion,
                addedHashes == null ? List.of() : List.copyOf(addedHashes),
                removedHashes == null ? List.of() : List.copyOf(removedHashes),
                upsertedPresets == null ? List.of() : List.copyOf(upsertedPresets),
                removedPresetIds == null ? List.of() : List.copyOf(removedPresetIds));
        if (!delta.removedHashes().isEmpty()) {
            onHashesEvicted(delta.removedHashes());
        }
        if (onlinePlayers == null || onlinePlayers.isEmpty() || pushedBlobs == null || pushedBlobs.isEmpty()) {
            return new BroadcastPlan(delta, Map.of());
        }
        Map<UUID, Map<String, byte[]>> perPlayer = new LinkedHashMap<>();
        for (UUID playerId : onlinePlayers) {
            if (playerId == null) {
                continue;
            }
            Set<String> known = playerKnownHashes.computeIfAbsent(playerId, k -> ConcurrentHashMap.newKeySet());
            Map<String, byte[]> toSend = null;
            for (var entry : pushedBlobs.entrySet()) {
                String hash = entry.getKey();
                byte[] bytes = entry.getValue();
                if (!AssetHash.isValidHex(hash) || bytes == null || bytes.length == 0) {
                    continue;
                }
                if (!known.contains(hash)) {
                    if (toSend == null) {
                        toSend = new LinkedHashMap<>();
                    }
                    toSend.put(hash, bytes.clone());
                }
            }
            if (toSend != null && !toSend.isEmpty()) {
                known.addAll(toSend.keySet());
                perPlayer.put(playerId, Collections.unmodifiableMap(toSend));
            }
        }
        return new BroadcastPlan(delta, perPlayer);
    }

    // ---- Periodic 60-Second GC Sweep Tick ----

    /** Advances the 20 Hz server tick counter; returns {@code true} every 1200 ticks (60 seconds). */
    public synchronized boolean tickGcCounter() {
        if (++gcTickCounter < GC_INTERVAL_TICKS) {
            return false;
        }
        gcTickCounter = 0;
        return true;
    }

    /**
     * Advances the 60-second GC sweep timer and, when due, executes
     * {@link CustomAssetLifecyclePolicy#sweepExpired(long)}. If any paint blobs are evicted,
     * removes them from all online players' known sets and returns the eviction {@link ManifestDelta}.
     */
    public Optional<ManifestDelta> tickServerGc(CustomAssetLifecyclePolicy lifecycle, long nowMs) throws IOException {
        Objects.requireNonNull(lifecycle, "lifecycle");
        if (!tickGcCounter()) {
            return Optional.empty();
        }
        CustomAssetLifecyclePolicy.EvictResult res = lifecycle.sweepExpired(nowMs);
        if (res.evictedHashes().isEmpty()) {
            return Optional.empty();
        }
        onHashesEvicted(res.evictedHashes());
        return Optional.of(new ManifestDelta(
                res.manifestVersion(),
                List.of(),
                res.evictedHashes(),
                List.of(),
                List.of()));
    }

    // ---- 64 KiB Workbench Chunk Slicing ----

    public static List<BlobChunkSlice> sliceForDownload(String hash, byte[] bytes) {
        return sliceForTransfer(hash, bytes, WORKBENCH_CHUNK_SIZE);
    }

    public static List<BlobChunkSlice> sliceForUpload(String hash, byte[] bytes) {
        return sliceForTransfer(hash, bytes, WORKBENCH_CHUNK_SIZE);
    }

    public static List<BlobChunkSlice> sliceForTransfer(String hash, byte[] bytes, int chunkSize) {
        if (!AssetHash.isValidHex(hash) || bytes == null || bytes.length == 0
                || bytes.length > CustomAssetLifecyclePolicy.MAX_WORKBENCH_BLOB_BYTES
                || chunkSize <= 0) {
            return List.of();
        }
        int total = (bytes.length + chunkSize - 1) / chunkSize;
        if (total > MAX_CHUNKS) {
            throw new IllegalArgumentException("Payload requires " + total + " chunks (max " + MAX_CHUNKS + ")");
        }
        List<BlobChunkSlice> slices = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            int start = i * chunkSize;
            int end = Math.min(bytes.length, start + chunkSize);
            slices.add(new BlobChunkSlice(hash, i, total, Arrays.copyOfRange(bytes, start, end)));
        }
        return List.copyOf(slices);
    }
}
