package willow.train.hexie.custom.asset;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintImageCodec;
import willow.train.hexie.custom.paint.PaintTypes.OmniFaceMode;
import willow.train.hexie.custom.paint.PaintTypes.OmniUvMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.PaintSideMode;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerImageValidation;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Pure-Java server-side asset lifecycle, owner-keyed lease coordinator, saved preset catalog,
 * and chunked upload staging policy for all Z9-B custom systems (FreePaint, FreeSticker,
 * ModelWorkbench), unified directly onto Z0 {@link ContentAssetStore}.
 *
 * <p>Critical architectural invariants:
 * <ul>
 *   <li>Builds canonical owner keys ({@code world:<dim>:<x>,<y>,<z>}, {@code sticker:<dim>:<uuid>},
 *       {@code carriage:<uuid>}, {@code preset:<id>}) and routes all lease updates/removals
 *       idempotently via {@link ContentAssetStore#upsertOwnerLeases(String, Set)} and
 *       {@link ContentAssetStore#releaseOwner(String)}.</li>
 *   <li>Chunk unload ({@code BlockEntity.setRemoved()}) MUST NEVER invoke {@link #releaseOwner};
 *       leases are released ONLY on explicit block break, config edit, sticker delete/overwrite,
 *       preset delete, or carriage delete.</li>
 *   <li>5-minute ({@value #GC_GRACE_PERIOD_MS} ms) GC sweeps strictly explicitly released,
 *       unreferenced, unpinned {@link AssetKind#PAINT_PNG} blobs via
 *       {@link ContentAssetStore#sweepExpired(long, long, Set)}; {@code STICKER_PNG},
 *       {@code WORKBENCH_MESH}, {@code WORKBENCH_PNG}, and {@code CRH_ARCHIVE} are never evicted.</li>
 *   <li>Dir #1 verbatim upload staging limits: {@code CHUNK_SIZE = 64 KiB}, {@code MAX_CHUNKS = 256},
 *       {@code 16 MiB} workbench / {@code 2 MiB} sticker / {@code 16 KiB} paint caps,
 *       {@code IDLE_EXPIRE_MS = 60_000L}, cleared cleanly on {@link #onPlayerDisconnect(UUID)} and
 *       {@link #onServerStopping()} — ZERO invented per-player byte/concurrency quotas.</li>
 *   <li>Pure {@link MiniJson} presets persistence with zero Gson or Minecraft NBT dependency.</li>
 * </ul>
 */
public final class CustomAssetLifecyclePolicy {
    public static final long GC_GRACE_PERIOD_MS = PaintLimits.GC_GRACE_PERIOD_MS; // 300_000L (5 minutes)
    public static final int GC_INTERVAL_TICKS = 20 * 60; // 1200 ticks (60 seconds)
    public static final int MAX_PRESETS = PaintLimits.MAX_PRESETS; // 256
    public static final int MAX_PRESET_NAME_LENGTH = PaintLimits.MAX_PRESET_NAME_LENGTH; // 32

    public static final int MAX_PAINT_PNG_BYTES = PaintLimits.MAX_PNG_BYTES; // 16 KiB
    public static final int MAX_STICKER_PNG_BYTES = AssetKind.STICKER_PNG.maxBytes(); // 2 MiB
    public static final int MAX_WORKBENCH_BLOB_BYTES = WorkbenchMeshData.MAX_BLOB_BYTES; // 16 MiB
    public static final int MAX_STICKER_IMAGE_DIM = 4096;

    public static final int UPLOAD_CHUNK_SIZE = 64 * 1024; // 64 KiB (ModelWorkbenchAssetChunkC2SPacket.CHUNK_SIZE)
    public static final int UPLOAD_MAX_CHUNK_WIRE_BYTES = UPLOAD_CHUNK_SIZE + 1024;
    public static final int UPLOAD_MAX_CHUNKS = 256; // ModelWorkbenchAssetChunkC2SPacket.MAX_CHUNKS
    public static final long UPLOAD_IDLE_EXPIRE_MS = 60_000L; // 60s stale staging expiry

    private static final String DEFAULT_DIMENSION = "minecraft:overworld";
    private static final int PRESETS_JSON_VERSION = 1;

    /**
     * Strongly-typed canonical owner key mapping every world block, world sticker, running carriage,
     * and saved preset to a stable, restart-safe lease identity in {@link ContentAssetStore}.
     */
    public sealed interface OwnerKey
            permits WorldCell, WorldSticker, Carriage, CarriageCell, CarriageSticker, Preset {
        String canonicalKey();
    }

    public record WorldCell(String dimension, Cell cell) implements OwnerKey {
        public WorldCell {
            dimension = normalizeDimension(dimension);
            Objects.requireNonNull(cell, "cell");
        }

        @Override
        public String canonicalKey() {
            return worldOwnerKey(dimension, cell.x(), cell.y(), cell.z());
        }
    }

    public record WorldSticker(String dimension, UUID stickerId) implements OwnerKey {
        public WorldSticker {
            dimension = normalizeDimension(dimension);
            Objects.requireNonNull(stickerId, "stickerId");
        }

        @Override
        public String canonicalKey() {
            return stickerOwnerKey(dimension, stickerId);
        }
    }

    public record Carriage(UUID carriageId) implements OwnerKey {
        public Carriage {
            Objects.requireNonNull(carriageId, "carriageId");
        }

        @Override
        public String canonicalKey() {
            return carriageOwnerKey(carriageId);
        }
    }

    public record CarriageCell(UUID carriageId, Cell cell) implements OwnerKey {
        public CarriageCell {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(cell, "cell");
        }

        @Override
        public String canonicalKey() {
            return carriageCellOwnerKey(carriageId, cell);
        }
    }

    public record CarriageSticker(UUID carriageId, UUID stickerId) implements OwnerKey {
        public CarriageSticker {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(stickerId, "stickerId");
        }

        @Override
        public String canonicalKey() {
            return carriageStickerOwnerKey(carriageId, stickerId);
        }
    }

    public record Preset(String presetId) implements OwnerKey {
        public Preset {
            Objects.requireNonNull(presetId, "presetId");
            presetId = presetId.trim();
            if (presetId.isEmpty()) {
                throw new IllegalArgumentException("presetId must not be blank");
            }
        }

        @Override
        public String canonicalKey() {
            return presetOwnerKey(presetId);
        }
    }

    public record SaveBlobResult(String hash, boolean newlyRegistered, long manifestVersion) {}

    public record ManifestSnapshot(long manifestVersion, Set<String> activePaintHashes, List<PaintPresetEntry> presets) {
        public ManifestSnapshot {
            activePaintHashes = activePaintHashes == null ? Set.of() : Set.copyOf(activePaintHashes);
            presets = presets == null ? List.of() : List.copyOf(presets);
        }
    }

    public record EvictResult(List<String> evictedHashes, long manifestVersion) {
        public EvictResult {
            evictedHashes = evictedHashes == null ? List.of() : List.copyOf(evictedHashes);
        }
    }

    public record PreparedPaintBlobs(
            List<String> addedHashes,
            Map<String, byte[]> pushedBlobs,
            long manifestVersion
    ) {
        public PreparedPaintBlobs {
            addedHashes = addedHashes == null ? List.of() : List.copyOf(addedHashes);
            if (pushedBlobs == null || pushedBlobs.isEmpty()) {
                pushedBlobs = Map.of();
            } else {
                Map<String, byte[]> copy = new LinkedHashMap<>(pushedBlobs.size());
                for (var e : pushedBlobs.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        copy.put(e.getKey(), e.getValue().clone());
                    }
                }
                pushedBlobs = Map.copyOf(copy);
            }
        }
    }

    public static final long PAINT_RECOVERY_COOLDOWN_MS = 30_000L;
    public static final long PAINT_RECOVERY_EXPIRY_MS = 300_000L;
    public static final int MAX_PAINT_RECOVERY_REQUESTS = 4096;

    private final ContentAssetStore store;
    private final LongSupplier clockMs;
    private final UploadStagingPolicy uploadStaging;
    private final ContentAddressedBlobStore paintBlobStore;
    private final ContentAddressedBlobStore stickerBlobStore;
    private final Set<String> activePaintHashes = new LinkedHashSet<>();
    private final Map<String, Long> pendingPaintRecovery = new LinkedHashMap<>();
    private final Map<String, PaintPresetEntry> presets = new LinkedHashMap<>();
    // Tracks seen carriage:<uuid>:* sub-owner keys so leases for not-yet-stored hashes are cleanly released too
    private final Map<String, Set<String>> trackedCarriageSubOwners = new LinkedHashMap<>();
    private long manifestVersion = 1L;

    public CustomAssetLifecyclePolicy(ContentAssetStore store) {
        this(store, System::currentTimeMillis);
    }

    public CustomAssetLifecyclePolicy(ContentAssetStore store, LongSupplier clockMs) {
        this.store = Objects.requireNonNull(store, "store");
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.uploadStaging = new UploadStagingPolicy(this.clockMs);
        Path root = store.rootDir().orElse(null);
        if (root != null) {
            // CRH archives deduplicate by hash. The same PNG can be referenced by several
            // consumers even when the archive stores it under just one of their kinds.
            Path paints = root.resolve(AssetKind.PAINT_PNG.subDir());
            Path stickers = root.resolve(AssetKind.STICKER_PNG.subDir());
            Path workbench = root.resolve(AssetKind.WORKBENCH_PNG.subDir());
            this.paintBlobStore = paintStore(paints, stickers, workbench);
            this.stickerBlobStore = new ContentAddressedBlobStore(
                    stickers, AssetKind.STICKER_PNG.extension(), MAX_STICKER_PNG_BYTES,
                    StickerImageValidation::isValid, paints, workbench);
        } else {
            this.paintBlobStore = null;
            this.stickerBlobStore = null;
        }
        if (!store.isClosed()) {
            this.manifestVersion = Math.max(1L, store.manifestVersion());
            for (AssetHash h : store.activeHashes(AssetKind.PAINT_PNG)) {
                this.activePaintHashes.add(h.hex());
            }
        }
    }

    // ---- Canonical Owner Key Builders ----

    public static String normalizeDimension(String dimension) {
        if (dimension == null || dimension.isBlank()) {
            return DEFAULT_DIMENSION;
        }
        return dimension.trim();
    }

    public static String worldOwnerKey(String dimension, int x, int y, int z) {
        return "world:" + normalizeDimension(dimension) + ":" + x + "," + y + "," + z;
    }

    public static String worldOwnerKey(String dimension, Cell cell) {
        Objects.requireNonNull(cell, "cell");
        return worldOwnerKey(dimension, cell.x(), cell.y(), cell.z());
    }

    public static String stickerOwnerKey(String dimension, UUID stickerId) {
        Objects.requireNonNull(stickerId, "stickerId");
        return "sticker:" + normalizeDimension(dimension) + ":" + stickerId;
    }

    public static String carriageOwnerKey(UUID carriageId) {
        Objects.requireNonNull(carriageId, "carriageId");
        return "carriage:" + carriageId;
    }

    public static String carriageCellOwnerKey(UUID carriageId, Cell cell) {
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(cell, "cell");
        return "carriage:" + carriageId + ":cell:" + cell.x() + "," + cell.y() + "," + cell.z();
    }

    public static String carriageStickerOwnerKey(UUID carriageId, UUID stickerId) {
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(stickerId, "stickerId");
        return "carriage:" + carriageId + ":sticker:" + stickerId;
    }

    public static String presetOwnerKey(String presetId) {
        Objects.requireNonNull(presetId, "presetId");
        String trimmed = presetId.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("presetId must not be blank");
        }
        return "preset:" + trimmed;
    }

    // ---- Store & Staging Accessors ----

    public ContentAssetStore store() {
        return store;
    }

    public UploadStagingPolicy uploadStaging() {
        return uploadStaging;
    }

    public boolean isClosed() {
        return store.isClosed();
    }

    public void onPlayerDisconnect(UUID playerId) {
        uploadStaging.onPlayerDisconnect(playerId);
    }

    public synchronized void onServerStopping() {
        uploadStaging.onServerStopping();
        pendingPaintRecovery.clear();
        if (paintBlobStore != null) {
            paintBlobStore.clearMemory();
        }
        if (stickerBlobStore != null) {
            stickerBlobStore.clearMemory();
        }
    }

    // ---- Content-Addressed Asset Storage (Verified & Self-Healing) ----

    private static ContentAddressedBlobStore paintStore(Path directory, Path... alternateDirectories) {
        return new ContentAddressedBlobStore(directory, AssetKind.PAINT_PNG.extension(), MAX_PAINT_PNG_BYTES,
                bytes -> PaintImageCodec.decodeAndValidate(bytes) != null, alternateDirectories);
    }

    /**
     * Validates a FreePaint 16x16 or 32x32 PNG (&lt;= 16 KiB), durably stores/repairs it in
     * {@link ContentAddressedBlobStore} and {@link ContentAssetStore}, and registers its SHA-256 hash
     * in the active paint manifest.
     */
    public synchronized Optional<SaveBlobResult> savePaintPng(byte[] pngBytes) {
        return savePaintPng(null, pngBytes);
    }

    public synchronized Optional<SaveBlobResult> savePaintPng(String expectedHash, byte[] pngBytes) {
        return savePaintPng(expectedHash, pngBytes, paintBlobStore);
    }

    private Optional<SaveBlobResult> savePaintPng(String expectedHash, byte[] pngBytes,
                                                  ContentAddressedBlobStore destination) {
        if (pngBytes == null || pngBytes.length == 0 || pngBytes.length > MAX_PAINT_PNG_BYTES) {
            return Optional.empty();
        }
        PaintImageCodec.DecodedPaint decoded = PaintImageCodec.decodeAndValidate(pngBytes);
        if (decoded == null) {
            return Optional.empty();
        }
        String actualHex = decoded.sha256();
        if (expectedHash != null && !expectedHash.isEmpty() && !actualHex.equals(expectedHash)) {
            return Optional.empty();
        }
        try {
            if (destination != null) {
                String stored = destination.put(actualHex, pngBytes);
                if (!actualHex.equals(stored)) {
                    return Optional.empty();
                }
            }
            AssetHash hash = new AssetHash(actualHex);
            store.putVerified(AssetKind.PAINT_PNG, hash, pngBytes);
            boolean newlyRegistered = registerPaintHashIfAbsentLocked(actualHex);
            pendingPaintRecovery.remove(actualHex);
            return Optional.of(new SaveBlobResult(actualHex, newlyRegistered, manifestVersion));
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * Validates a custom sticker decal PNG (&lt;= 2 MiB) via {@link StickerImageValidation} and
     * durably stores/repairs it persistently (never GC-deleted).
     */
    // These operations use only the final, thread-safe byte stores. Do not hold the world
    // lifecycle monitor while doing disk I/O or validating an image on a transfer worker.
    public Optional<String> saveStickerPng(byte[] pngBytes) {
        return saveStickerPng(null, pngBytes);
    }

    public Optional<String> saveStickerPng(String expectedHash, byte[] pngBytes) {
        if (pngBytes == null || pngBytes.length == 0 || pngBytes.length > MAX_STICKER_PNG_BYTES) {
            return Optional.empty();
        }
        if (!StickerImageValidation.isValid(pngBytes, MAX_STICKER_PNG_BYTES)) {
            return Optional.empty();
        }
        AssetHash actual = AssetHash.ofBytes(pngBytes);
        if (expectedHash != null && !expectedHash.isEmpty() && !actual.hex().equals(expectedHash)) {
            return Optional.empty();
        }
        try {
            if (stickerBlobStore != null) {
                String stored = stickerBlobStore.put(actual.hex(), pngBytes);
                if (!actual.hex().equals(stored)) {
                    return Optional.empty();
                }
            }
            store.putVerified(AssetKind.STICKER_PNG, actual, pngBytes);
            return Optional.of(actual.hex());
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * Validates and stores a ModelWorkbench mesh ({@code .hxmb}) or texture ({@code .png}) blob
     * (&lt;= 16 MiB) persistently in {@link ContentAssetStore}.
     */
    public Optional<String> saveWorkbenchAsset(String expectedHash, byte[] bytes) {
        AssetKind inferred = isPngMagic(bytes) ? AssetKind.WORKBENCH_PNG : AssetKind.WORKBENCH_MESH;
        return saveWorkbenchAsset(inferred, expectedHash, bytes);
    }

    public Optional<String> saveWorkbenchAsset(AssetKind kind, String expectedHash, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_WORKBENCH_BLOB_BYTES) {
            return Optional.empty();
        }
        AssetKind resolvedKind = kind != null ? kind : (isPngMagic(bytes) ? AssetKind.WORKBENCH_PNG : AssetKind.WORKBENCH_MESH);
        if (resolvedKind != AssetKind.WORKBENCH_MESH && resolvedKind != AssetKind.WORKBENCH_PNG) {
            return Optional.empty();
        }
        AssetHash actual = AssetHash.ofBytes(bytes);
        if (expectedHash != null && !expectedHash.isEmpty() && !actual.hex().equals(expectedHash)) {
            return Optional.empty();
        }
        try {
            store.putVerified(resolvedKind, actual, bytes);
            return Optional.of(actual.hex());
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Unified dispatcher for storing validated assets of any supported {@link AssetKind}. */
    public synchronized Optional<String> putAsset(AssetKind kind, String expectedHash, byte[] bytes) {
        if (kind == null || bytes == null || bytes.length == 0 || bytes.length > kind.maxBytes()) {
            return Optional.empty();
        }
        return switch (kind) {
            case PAINT_PNG -> savePaintPng(expectedHash, bytes).map(SaveBlobResult::hash);
            case STICKER_PNG -> saveStickerPng(expectedHash, bytes);
            case WORKBENCH_MESH, WORKBENCH_PNG -> saveWorkbenchAsset(kind, expectedHash, bytes);
            case CRH_ARCHIVE -> {
                AssetHash actual = AssetHash.ofBytes(bytes);
                if (expectedHash != null && !expectedHash.isEmpty() && !actual.hex().equals(expectedHash)) {
                    yield Optional.empty();
                }
                try {
                    store.putVerified(AssetKind.CRH_ARCHIVE, actual, bytes);
                    yield Optional.of(actual.hex());
                } catch (IOException | IllegalArgumentException e) {
                    yield Optional.empty();
                }
            }
        };
    }

    /** Reads a verified FreePaint PNG (SHA-256 + decode check on disk when disk-backed). */
    public Optional<byte[]> getVerifiedPaintPng(String hash) {
        if (!AssetHash.isValidHex(hash)) {
            return Optional.empty();
        }
        if (paintBlobStore != null) {
            return Optional.ofNullable(paintBlobStore.getVerified(hash));
        }
        try {
            Optional<byte[]> raw = store.get(new AssetHash(hash));
            if (raw.isPresent()) {
                byte[] bytes = raw.get();
                if (bytes.length <= MAX_PAINT_PNG_BYTES
                        && hash.equals(ContentAddressedBlobStore.sha256(bytes))
                        && PaintImageCodec.decodeAndValidate(bytes) != null) {
                    return Optional.of(bytes);
                }
            }
            return Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public synchronized boolean hasVerifiedPaintPng(String hash) {
        if (!AssetHash.isValidHex(hash)) {
            return false;
        }
        if (paintBlobStore != null) {
            return paintBlobStore.hasVerified(hash);
        }
        return getVerifiedPaintPng(hash).isPresent();
    }

    /** Reads a verified sticker decal PNG (SHA-256 + {@link StickerImageValidation} on disk when disk-backed). */
    public Optional<byte[]> getVerifiedStickerPng(String hash) {
        if (!AssetHash.isValidHex(hash)) {
            return Optional.empty();
        }
        if (stickerBlobStore != null) {
            return Optional.ofNullable(stickerBlobStore.getVerified(hash));
        }
        try {
            Optional<byte[]> raw = store.get(new AssetHash(hash));
            if (raw.isPresent()) {
                byte[] bytes = raw.get();
                if (bytes.length <= MAX_STICKER_PNG_BYTES
                        && hash.equals(ContentAddressedBlobStore.sha256(bytes))
                        && StickerImageValidation.isValid(bytes, MAX_STICKER_PNG_BYTES)) {
                    return Optional.of(bytes);
                }
            }
            return Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public synchronized boolean hasVerifiedStickerPng(String hash) {
        if (!AssetHash.isValidHex(hash)) {
            return false;
        }
        if (stickerBlobStore != null) {
            return stickerBlobStore.hasVerified(hash);
        }
        return getVerifiedStickerPng(hash).isPresent();
    }

    public synchronized boolean hasAllVerifiedPaintBlobs(Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) {
            return true;
        }
        for (String h : hashes) {
            if (h == null || h.isEmpty()) {
                continue;
            }
            if (!hasVerifiedPaintPng(h)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Validates every referenced paint dependency and persists/repairs any supplied inline PNGs BEFORE
     * committing a config or preset. Succeeds only after all referenced blobs are verified on disk/memory.
     */
    public synchronized Optional<PreparedPaintBlobs> preparePaintBlobs(
            Collection<String> referencedHashes, Map<String, byte[]> suppliedBlobs) {
        Set<String> referenced = new LinkedHashSet<>();
        if (referencedHashes != null) {
            for (String h : referencedHashes) {
                if (h == null || h.isEmpty()) {
                    continue;
                }
                if (!AssetHash.isValidHex(h)) {
                    return Optional.empty();
                }
                referenced.add(h);
            }
        }
        Map<String, byte[]> supplied = suppliedBlobs == null ? Map.of() : suppliedBlobs;
        for (var entry : supplied.entrySet()) {
            String key = entry.getKey();
            byte[] bytes = entry.getValue();
            if (key == null || !referenced.contains(key) || bytes == null
                    || bytes.length == 0 || bytes.length > MAX_PAINT_PNG_BYTES
                    || !key.equals(ContentAddressedBlobStore.sha256(bytes))
                    || PaintImageCodec.decodeAndValidate(bytes) == null) {
                return Optional.empty();
            }
        }
        for (String hash : referenced) {
            if (!hasVerifiedPaintPng(hash) && !supplied.containsKey(hash)) {
                return Optional.empty();
            }
        }
        List<String> added = new ArrayList<>();
        Map<String, byte[]> pushed = new LinkedHashMap<>();
        long version = manifestVersion;
        for (var entry : supplied.entrySet()) {
            String key = entry.getKey();
            byte[] bytes = entry.getValue();
            boolean wasMissing = !hasVerifiedPaintPng(key);
            Optional<SaveBlobResult> resOpt = savePaintPng(key, bytes);
            if (resOpt.isEmpty() || !key.equals(resOpt.get().hash())) {
                return Optional.empty();
            }
            SaveBlobResult res = resOpt.get();
            if (res.newlyRegistered()) {
                added.add(res.hash());
            }
            if (res.newlyRegistered() || wasMissing) {
                // Both brand-new and repaired existing blobs must reach other online clients.
                pushed.put(res.hash(), bytes);
            }
            version = res.manifestVersion();
        }
        if (!hasAllVerifiedPaintBlobs(referenced)) {
            return Optional.empty();
        }
        return Optional.of(new PreparedPaintBlobs(added, pushed, version));
    }

    public synchronized boolean isRegisteredPaintHash(String hash) {
        return AssetHash.isValidHex(hash) && activePaintHashes.contains(hash);
    }

    /** A paint request can refer to a PNG indexed under another kind by a blueprint. */
    public synchronized boolean isPaintRecoveryCandidate(String hash) {
        return AssetHash.isValidHex(hash) && (activePaintHashes.contains(hash)
                || store.indexedPngKind(new AssetHash(hash), MAX_PAINT_PNG_BYTES).isPresent());
    }

    /**
     * Tracks registered-but-missing paint hashes awaiting peer restoration with bounded cooldown so only
     * registered hashes are requested from clients without spamming broadcasts.
     */
    public synchronized List<String> beginPaintRecoveryRequests(Collection<String> missingHashes) {
        if (missingHashes == null || missingHashes.isEmpty()) {
            return List.of();
        }
        long now = clockMs.getAsLong();
        pendingPaintRecovery.entrySet().removeIf(e -> now - e.getValue() > PAINT_RECOVERY_EXPIRY_MS);
        List<String> toBroadcast = new ArrayList<>();
        for (String hash : missingHashes) {
            if (pendingPaintRecovery.size() >= MAX_PAINT_RECOVERY_REQUESTS) {
                break;
            }
            if (!isPaintRecoveryCandidate(hash) || hasVerifiedPaintPng(hash)) {
                continue;
            }
            Long prev = pendingPaintRecovery.get(hash);
            if (prev != null && now - prev < PAINT_RECOVERY_COOLDOWN_MS) {
                continue;
            }
            pendingPaintRecovery.put(hash, now);
            toBroadcast.add(hash);
        }
        return toBroadcast.isEmpty() ? List.of() : List.copyOf(toBroadcast);
    }

    /** A new connection may have the only good copy, even during the broadcast cooldown. */
    public List<String> missingRegisteredPaints(Collection<String> hashes) {
        List<String> missing = new ArrayList<>();
        for (String hash : hashes) {
            if (isPaintRecoveryCandidate(hash) && !hasVerifiedPaintPng(hash)) missing.add(hash);
        }
        return List.copyOf(missing);
    }

    public synchronized boolean canAcceptPaintRestore(String hash) {
        return isPaintRecoveryCandidate(hash) && !hasVerifiedPaintPng(hash);
    }

    /** Repairs a registered-but-missing paint PNG from a verified client copy. */
    public synchronized Optional<SaveBlobResult> restorePaintPng(String expectedHash, byte[] pngBytes) {
        if (!canAcceptPaintRestore(expectedHash) || pngBytes == null) {
            return Optional.empty();
        }
        // Repair the file used by the content index so that subsequent CRH exports
        // and restarts see the recovered bytes under the original persistent kind.
        ContentAddressedBlobStore destination = paintBlobStore;
        AssetKind kind = store.indexedPngKind(new AssetHash(expectedHash), MAX_PAINT_PNG_BYTES)
                .orElse(AssetKind.PAINT_PNG);
        if (paintBlobStore != null && kind != AssetKind.PAINT_PNG) {
            destination = paintStore(store.rootDir().orElseThrow().resolve(kind.subDir()));
        }
        return savePaintPng(expectedHash, pngBytes, destination);
    }

    public Optional<byte[]> getAsset(String hash) {
        if (!AssetHash.isValidHex(hash)) {
            return Optional.empty();
        }
        AssetHash ah = new AssetHash(hash);
        AssetKind kind = store.isClosed() ? null : store.kindOf(ah).orElse(null);
        if (kind == null) return Optional.empty();
        if (paintBlobStore != null && kind == AssetKind.PAINT_PNG) {
            return Optional.ofNullable(paintBlobStore.getVerified(hash));
        }
        if (stickerBlobStore != null && kind == AssetKind.STICKER_PNG) {
            return Optional.ofNullable(stickerBlobStore.getVerified(hash));
        }
        try {
            return store.get(ah);
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public synchronized boolean hasAsset(String hash) {
        if (!AssetHash.isValidHex(hash)) {
            return false;
        }
        AssetHash ah = new AssetHash(hash);
        AssetKind kind = store.isClosed() ? null : store.kindOf(ah).orElse(null);
        if (kind == null) return false;
        if (paintBlobStore != null && kind == AssetKind.PAINT_PNG) {
            return paintBlobStore.hasVerified(hash);
        }
        if (stickerBlobStore != null && kind == AssetKind.STICKER_PNG) {
            return stickerBlobStore.hasVerified(hash);
        }
        return store.exists(ah);
    }

    public synchronized boolean hasPaintBlob(String hash) {
        return hasVerifiedPaintPng(hash);
    }

    // ---- Idempotent Owner-Keyed Lease Management ----

    /**
     * Idempotently replaces the set of content hashes leased by {@code owner} in {@link ContentAssetStore}.
     * Repeated calls with identical {@code (owner, nextHashes)} (e.g., on chunk load) are zero-write no-ops.
     *
     * @return immutable set of SHA-256 hex digests whose total reference count dropped to zero
     */
    public synchronized Set<String> upsertOwnerHashes(OwnerKey owner, Collection<String> nextHashes) {
        Objects.requireNonNull(owner, "owner");
        return upsertOwnerHashes(owner.canonicalKey(), nextHashes);
    }

    /** Alias matching Z9B-C02 spec naming. */
    public synchronized Set<String> setOwnerHashes(OwnerKey owner, Set<String> nextHashes) {
        return upsertOwnerHashes(owner, nextHashes);
    }

    public synchronized Set<String> upsertOwnerHashes(String canonicalOwnerKey, Collection<String> nextHashes) {
        Objects.requireNonNull(canonicalOwnerKey, "canonicalOwnerKey");
        if (canonicalOwnerKey.isBlank()) {
            throw new IllegalArgumentException("canonicalOwnerKey must not be blank");
        }
        requireStoreOpen();
        Set<AssetHash> assetHashes = toAssetHashSet(nextHashes);
        Set<AssetHash> dropped = store.upsertOwnerLeases(canonicalOwnerKey, assetHashes);
        updateTrackedCarriageSubOwnerLocked(canonicalOwnerKey, !assetHashes.isEmpty());
        for (AssetHash h : assetHashes) {
            if (store.kindOf(h).orElse(null) == AssetKind.PAINT_PNG) {
                registerPaintHashIfAbsentLocked(h.hex());
            }
        }
        return toHexSet(dropped);
    }

    /**
     * Idempotently releases ALL leases held by {@code owner}.
     * MUST ONLY be invoked on explicit block break ({@code Block.onRemove} when block type changes),
     * sticker deletion, preset deletion, or carriage deletion — NEVER on chunk unload!
     */
    public synchronized Set<String> releaseOwner(OwnerKey owner) {
        Objects.requireNonNull(owner, "owner");
        return releaseOwner(owner.canonicalKey());
    }

    /** Alias matching Z9B-C02 spec naming. */
    public synchronized Set<String> removeOwner(OwnerKey owner) {
        return releaseOwner(owner);
    }

    public synchronized Set<String> releaseOwner(String canonicalOwnerKey) {
        Objects.requireNonNull(canonicalOwnerKey, "canonicalOwnerKey");
        if (canonicalOwnerKey.isBlank()) {
            throw new IllegalArgumentException("canonicalOwnerKey must not be blank");
        }
        requireStoreOpen();
        Set<AssetHash> dropped = store.releaseOwner(canonicalOwnerKey);
        updateTrackedCarriageSubOwnerLocked(canonicalOwnerKey, false);
        return toHexSet(dropped);
    }

    /**
     * Releases the canonical {@code carriage:<uuid>} owner lease AND any per-cell or per-sticker
     * sub-owner leases prefixed with {@code carriage:<uuid>:} (combining in-memory tracked sub-owners
     * and restart-safe {@link ContentAssetStore#activeHashes()} lookup).
     */
    public synchronized Set<String> releaseCarriage(UUID carriageId) {
        Objects.requireNonNull(carriageId, "carriageId");
        requireStoreOpen();
        String primaryKey = carriageOwnerKey(carriageId);
        String subPrefix = primaryKey + ":";
        Set<String> targets = new LinkedHashSet<>();
        targets.add(primaryKey);
        Set<String> tracked = trackedCarriageSubOwners.get(primaryKey);
        if (tracked != null) {
            targets.addAll(tracked);
        }
        for (AssetHash h : store.activeHashes()) {
            for (String owner : store.ownersOf(h)) {
                if (owner.startsWith(subPrefix)) {
                    targets.add(owner);
                }
            }
        }
        Set<String> dropped = new LinkedHashSet<>();
        for (String ownerKey : targets) {
            dropped.addAll(toHexSet(store.releaseOwner(ownerKey)));
        }
        trackedCarriageSubOwners.remove(primaryKey);
        return Set.copyOf(dropped);
    }

    public synchronized Set<String> upsertWorldPanel(String dimension, Cell cell, PanelConfig config) {
        return upsertWorldPaint(dimension, cell, config);
    }

    public synchronized Set<String> upsertWorldRoof(String dimension, Cell cell, RoofConfig config) {
        return upsertWorldPaint(dimension, cell, config);
    }

    public synchronized Set<String> upsertWorldOmni(String dimension, Cell cell, OmniConfig config) {
        return upsertWorldPaint(dimension, cell, config);
    }

    // The block already identifies these as paint. Register missing images for recovery
    // without resolving any file or copying the other blocks that share each image.
    public synchronized Set<String> upsertWorldPaint(String dimension, Cell cell, PaintConfig config) {
        Set<String> hashes = config != null ? config.allReferencedHashes() : Set.of();
        requireStoreOpen();
        Set<AssetHash> dropped = store.upsertIndexedOwnerLeases(worldOwnerKey(dimension, cell), toAssetHashSet(hashes));
        for (String h : hashes) {
            registerPaintHashIfAbsentLocked(h);
        }
        return toHexSet(dropped);
    }

    public synchronized Set<String> upsertWorldWorkbench(String dimension, Cell cell, SceneConfig config) {
        Set<String> hashes = config != null ? config.referencedAssetHashes() : Set.of();
        return upsertOwnerHashes(worldOwnerKey(dimension, cell), hashes);
    }

    public synchronized Set<String> releaseWorldCell(String dimension, Cell cell) {
        return releaseOwner(worldOwnerKey(dimension, cell));
    }

    public synchronized Set<String> upsertWorldSticker(String dimension, StickerEntry entry) {
        Objects.requireNonNull(entry, "entry");
        String ownerKey = stickerOwnerKey(dimension, entry.id());
        if (entry.mode() == StickerMode.DECAL && entry.decal().hasImage()
                && AssetHash.isValidHex(entry.decal().imageHash())) {
            return upsertOwnerHashes(ownerKey, Set.of(entry.decal().imageHash()));
        }
        return releaseOwner(ownerKey);
    }

    public synchronized Set<String> releaseWorldSticker(String dimension, UUID stickerId) {
        return releaseOwner(stickerOwnerKey(dimension, stickerId));
    }

    public synchronized Set<String> upsertCarriageHashes(UUID carriageId, Collection<String> hashes) {
        return upsertOwnerHashes(carriageOwnerKey(carriageId), hashes);
    }

    public synchronized Set<String> leasesOf(OwnerKey owner) {
        Objects.requireNonNull(owner, "owner");
        return toHexSet(store.leasesOf(owner.canonicalKey()));
    }

    public synchronized Set<String> leasesOf(String canonicalOwnerKey) {
        return toHexSet(store.leasesOf(canonicalOwnerKey));
    }

    // ---- Active Paint Manifest & Saved Presets Catalog ----

    public synchronized long manifestVersion() {
        return manifestVersion;
    }

    public synchronized Set<String> activePaintHashes() {
        return Set.copyOf(activePaintHashes);
    }

    /** Alias matching Z9B-C02 spec naming. */
    public synchronized Set<String> activeHashes() {
        return activePaintHashes();
    }

    public synchronized boolean registerPaintHashIfAbsent(String hash) {
        return registerPaintHashIfAbsentLocked(hash);
    }

    private boolean registerPaintHashIfAbsentLocked(String hash) {
        if (!AssetHash.isValidHex(hash)) {
            return false;
        }
        if (activePaintHashes.add(hash)) {
            manifestVersion++;
            return true;
        }
        return false;
    }

    public synchronized List<PaintPresetEntry> presets() {
        List<PaintPresetEntry> list = new ArrayList<>(presets.values());
        list.sort(Comparator.comparingLong(PaintPresetEntry::updatedAtEpochMs).reversed()
                .thenComparing(PaintPresetEntry::name));
        return List.copyOf(list);
    }

    public synchronized Optional<PaintPresetEntry> preset(String presetId) {
        if (presetId == null || presetId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(presets.get(presetId.trim()));
    }

    /**
     * Upserts a saved FreePaint preset (up to {@value #MAX_PRESETS} entries, name capped at
     * {@value #MAX_PRESET_NAME_LENGTH} chars), idempotently updating its {@code preset:<id>} lease
     * in {@link ContentAssetStore}.
     */
    public synchronized long upsertPreset(PaintPresetEntry entry) {
        requireStoreOpen();
        if (entry == null || entry.id().isEmpty()) {
            return manifestVersion;
        }
        PaintPresetEntry prev = presets.get(entry.id());
        if (prev == null && presets.size() >= MAX_PRESETS) {
            return manifestVersion;
        }
        PaintPresetEntry normalized = normalizePreset(entry);
        Set<String> refHashes = normalized.allReferencedHashes();
        // Mutate store FIRST so in-memory preset/manifest state remains atomic on failure
        store.upsertOwnerLeases(presetOwnerKey(normalized.id()), toAssetHashSet(refHashes));
        presets.put(normalized.id(), normalized);
        for (String h : refHashes) {
            if (AssetHash.isValidHex(h)) {
                activePaintHashes.add(h);
            }
        }
        manifestVersion++;
        return manifestVersion;
    }

    /** Alias matching Z9B-C02 spec naming. */
    public synchronized long savePreset(PaintPresetEntry entry) {
        return upsertPreset(entry);
    }

    /**
     * Deletes a saved preset by id and releases its {@code preset:<id>} lease in {@link ContentAssetStore}.
     * Returns the updated {@code manifestVersion}, or {@code -1L} if the preset did not exist.
     */
    public synchronized long deletePreset(String presetId) {
        requireStoreOpen();
        if (presetId == null || presetId.isBlank()) {
            return -1L;
        }
        String key = presetId.trim();
        if (!presets.containsKey(key)) {
            return -1L;
        }
        // Mutate store FIRST so in-memory preset/manifest state remains atomic on failure
        store.releaseOwner(presetOwnerKey(key));
        presets.remove(key);
        manifestVersion++;
        return manifestVersion;
    }

    public synchronized Set<AssetHash> protectedPresetAssetHashes() {
        if (presets.isEmpty()) {
            return Set.of();
        }
        Set<AssetHash> out = new HashSet<>();
        for (PaintPresetEntry p : presets.values()) {
            for (String h : p.allReferencedHashes()) {
                if (AssetHash.isValidHex(h)) {
                    out.add(new AssetHash(h));
                }
            }
        }
        return Set.copyOf(out);
    }

    public synchronized ManifestSnapshot manifestSnapshot() {
        return new ManifestSnapshot(manifestVersion, Set.copyOf(activePaintHashes), presets());
    }

    // ---- Grace-Period GC Sweep (Delegates to ContentAssetStore) ----

    public synchronized EvictResult sweepExpired() throws IOException {
        return sweepExpired(clockMs.getAsLong(), GC_GRACE_PERIOD_MS);
    }

    public synchronized EvictResult sweepExpired(long nowMs) throws IOException {
        return sweepExpired(nowMs, GC_GRACE_PERIOD_MS);
    }

    /**
     * Compatibility hook; add-only content-addressed storage never automatically deletes registered
     * paint or sticker blobs so unloaded chunks, carriages, and saves never lose referenced images.
     */
    public synchronized EvictResult sweepExpired(long nowMs, long graceMs) throws IOException {
        return new EvictResult(List.of(), manifestVersion);
    }

    // ---- Pure MiniJson Presets & Manifest Persistence ----

    /** Restores manifest version, active paint hashes, and presets from an external store (e.g. legacy MC SavedData). */
    public synchronized void restoreState(
            long restoredManifestVersion,
            Collection<String> restoredActiveHashes,
            Collection<PaintPresetEntry> restoredPresets) {
        this.manifestVersion = Math.max(this.manifestVersion, Math.max(1L, restoredManifestVersion));
        if (restoredActiveHashes != null) {
            for (String h : restoredActiveHashes) {
                if (AssetHash.isValidHex(h)) {
                    activePaintHashes.add(h);
                }
            }
        }
        Set<String> previousPresetIds = new HashSet<>(presets.keySet());
        presets.clear();
        if (restoredPresets != null) {
            for (PaintPresetEntry raw : restoredPresets) {
                if (raw == null || raw.id().isEmpty()) {
                    continue;
                }
                if (presets.size() >= MAX_PRESETS && !presets.containsKey(raw.id())) {
                    break;
                }
                PaintPresetEntry normalized = normalizePreset(raw);
                presets.put(normalized.id(), normalized);
                Set<String> refHashes = normalized.allReferencedHashes();
                for (String h : refHashes) {
                    if (AssetHash.isValidHex(h)) {
                        activePaintHashes.add(h);
                    }
                }
                if (!store.isClosed()) {
                    store.upsertOwnerLeases(presetOwnerKey(normalized.id()), toAssetHashSet(refHashes));
                }
            }
        }
        if (!store.isClosed()) {
            for (String prevId : previousPresetIds) {
                if (!presets.containsKey(prevId)) {
                    store.releaseOwner(presetOwnerKey(prevId));
                }
            }
        }
    }

    /** Serializes manifest metadata and all saved presets to compact RFC 8259 JSON (pure Java, ZERO Gson). */
    public synchronized String serializePresetsJson() {
        StringBuilder sb = new StringBuilder(Math.max(256, presets.size() * 256));
        sb.append("{\n");
        sb.append("  \"version\": ").append(PRESETS_JSON_VERSION).append(",\n");
        sb.append("  \"manifestVersion\": ").append(manifestVersion).append(",\n");
        sb.append("  \"activeHashes\": [");
        int hi = 0;
        for (String h : activePaintHashes) {
            if (hi++ > 0) sb.append(", ");
            appendJsonString(sb, h);
        }
        sb.append("],\n");
        sb.append("  \"presets\": [");
        List<PaintPresetEntry> ordered = presets();
        for (int i = 0; i < ordered.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('\n');
            appendPresetJson(sb, ordered.get(i));
        }
        if (!ordered.isEmpty()) {
            sb.append('\n').append("  ");
        }
        sb.append("]\n");
        sb.append("}\n");
        return sb.toString();
    }

    /** Deserializes manifest metadata and saved presets from RFC 8259 JSON via {@link MiniJson}. */
    public synchronized void deserializePresetsJson(String json) throws IOException {
        if (json == null || json.isBlank()) {
            return;
        }
        MiniJson.Obj root = MiniJson.parseObject(json);
        long parsedVer = Math.max(1L, getLong(root, "manifestVersion", 1L));
        List<String> parsedHashes = new ArrayList<>();
        MiniJson.Arr hashArr = root.getArr("activeHashes");
        if (hashArr != null) {
            for (MiniJson.Value v : hashArr.items()) {
                if (v != null && v.isPrimitive()) {
                    String h = v.asString();
                    if (AssetHash.isValidHex(h)) {
                        parsedHashes.add(h);
                    }
                }
            }
        }
        List<PaintPresetEntry> parsedPresets = new ArrayList<>();
        MiniJson.Arr presetArr = root.getArr("presets");
        if (presetArr != null) {
            for (MiniJson.Value v : presetArr.items()) {
                if (parsedPresets.size() >= MAX_PRESETS) {
                    break;
                }
                if (v instanceof MiniJson.Obj obj) {
                    PaintPresetEntry entry = parsePresetJson(obj);
                    if (entry != null) {
                        parsedPresets.add(entry);
                    }
                }
            }
        }
        restoreState(parsedVer, parsedHashes, parsedPresets);
    }

    /** Atomically saves presets JSON to disk (temp file + atomic move). */
    public synchronized void savePresetsJson(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        Path normalized = file.toAbsolutePath().normalize();
        Path parent = normalized.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = (parent != null ? parent : Path.of("."))
                .resolve(".tmp-presets-" + UUID.randomUUID() + ".json");
        try {
            Files.writeString(tmp, serializePresetsJson(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                Files.move(tmp, normalized, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, normalized, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** Loads presets JSON from disk via {@link MiniJson} if the file exists. */
    public synchronized void loadPresetsJson(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        if (!Files.isRegularFile(file)) {
            return;
        }
        String text = Files.readString(file, StandardCharsets.UTF_8);
        deserializePresetsJson(text);
    }

    public synchronized byte[] serializeState() {
        return serializePresetsJson().getBytes(StandardCharsets.UTF_8);
    }

    public synchronized void deserializeState(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0) {
            return;
        }
        deserializePresetsJson(new String(bytes, StandardCharsets.UTF_8));
    }

    // ---- Verbatim Chunked Upload Staging Policy (Dir #1: exact original limits) ----

    /**
     * Server-side in-flight chunked upload reassembler matching original
     * {@code ModelWorkbenchAssetChunkC2SPacket} exact limits:
     * <ul>
     *   <li>{@code CHUNK_SIZE = 64 KiB} ({@value #UPLOAD_CHUNK_SIZE} bytes; wire tolerance {@code +1024})</li>
     *   <li>{@code MAX_CHUNKS = 256}</li>
     *   <li>Exact per-kind asset caps: {@code 16 MiB} workbench, {@code 2 MiB} sticker, {@code 16 KiB} paint</li>
     *   <li>{@code IDLE_EXPIRE_MS = 60_000L} (60s idle expiry)</li>
     *   <li>Cleanly cleared on {@link #onPlayerDisconnect(UUID)} and {@link #onServerStopping()}</li>
     *   <li>Verifies SHA-256 on completion before returning assembled bytes</li>
     * </ul>
     */
    public static final class UploadStagingPolicy {
        public static final int CHUNK_SIZE = UPLOAD_CHUNK_SIZE;
        public static final int MAX_CHUNK_WIRE_BYTES = UPLOAD_MAX_CHUNK_WIRE_BYTES;
        public static final int MAX_CHUNKS = UPLOAD_MAX_CHUNKS;
        public static final int MAX_WORKBENCH_BYTES = MAX_WORKBENCH_BLOB_BYTES;
        public static final int MAX_STICKER_BYTES = MAX_STICKER_PNG_BYTES;
        public static final int MAX_PAINT_BYTES = MAX_PAINT_PNG_BYTES;
        public static final long IDLE_EXPIRE_MS = UPLOAD_IDLE_EXPIRE_MS;
        public static final int STALE_PRUNE_THRESHOLD = 64;

        public record ChunkIngestResult(
                boolean accepted,
                boolean completed,
                String verifiedHash,
                byte[] assembled,
                String rejectReason
        ) {
            public ChunkIngestResult {
                assembled = assembled == null ? null : assembled.clone();
            }

            @Override
            public byte[] assembled() {
                return assembled == null ? null : assembled.clone();
            }

            public static ChunkIngestResult rejected(String reason) {
                return new ChunkIngestResult(false, false, "", null, reason);
            }

            public static ChunkIngestResult staged(String hash) {
                return new ChunkIngestResult(true, false, hash == null ? "" : hash, null, null);
            }

            public static ChunkIngestResult done(String verifiedHash, byte[] bytes) {
                return new ChunkIngestResult(true, true, verifiedHash, bytes, null);
            }
        }

        private record UploadKey(UUID playerId, String hash) {}

        private static final class Assembly {
            final int totalChunks;
            final int maxTotalBytes;
            final byte[][] parts;
            int received;
            long accumulatedBytes;
            long lastTouchedMs;

            Assembly(int totalChunks, int maxTotalBytes, long nowMs) {
                this.totalChunks = totalChunks;
                this.maxTotalBytes = maxTotalBytes;
                this.parts = new byte[totalChunks][];
                this.lastTouchedMs = nowMs;
            }
        }

        private final LongSupplier clockMs;
        private final Map<UploadKey, Assembly> inFlight = new HashMap<>();
        private final int maxAssemblies;

        public UploadStagingPolicy() {
            this(System::currentTimeMillis);
        }

        public UploadStagingPolicy(LongSupplier clockMs) {
            this(clockMs, Integer.MAX_VALUE);
        }

        public UploadStagingPolicy(LongSupplier clockMs, int maxAssemblies) {
            this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
            if (maxAssemblies <= 0) throw new IllegalArgumentException("Invalid assembly limit");
            this.maxAssemblies = maxAssemblies;
        }

        public ChunkIngestResult acceptChunk(
                UUID playerId, String claimedHash, int chunkIndex, int totalChunks, byte[] chunk, long nowMs) {
            return acceptChunk(playerId, AssetKind.WORKBENCH_MESH, claimedHash, chunkIndex, totalChunks, chunk, nowMs);
        }

        public ChunkIngestResult acceptChunk(
                UUID playerId, AssetKind kind, String claimedHash, int chunkIndex, int totalChunks, byte[] chunk) {
            return acceptChunk(playerId, kind, claimedHash, chunkIndex, totalChunks, chunk, clockMs.getAsLong());
        }

        public synchronized ChunkIngestResult acceptChunk(
                UUID playerId,
                AssetKind kind,
                String claimedHash,
                int chunkIndex,
                int totalChunks,
                byte[] chunk,
                long nowMs) {
            if (playerId == null) {
                return ChunkIngestResult.rejected("Missing playerId");
            }
            if (totalChunks <= 0 || totalChunks > MAX_CHUNKS) {
                return ChunkIngestResult.rejected("Invalid totalChunks: " + totalChunks);
            }
            if (chunkIndex < 0 || chunkIndex >= totalChunks) {
                return ChunkIngestResult.rejected("Invalid chunkIndex: " + chunkIndex + "/" + totalChunks);
            }
            if (chunk == null || chunk.length == 0 || chunk.length > MAX_CHUNK_WIRE_BYTES) {
                return ChunkIngestResult.rejected("Invalid chunk length");
            }
            int maxTotalBytes = kind != null ? kind.maxBytes() : MAX_WORKBENCH_BYTES;
            String normalizedClaimed = claimedHash == null ? "" : claimedHash.trim();
            if (!normalizedClaimed.isEmpty() && !AssetHash.isValidHex(normalizedClaimed)) {
                return ChunkIngestResult.rejected("Invalid SHA-256 hash format");
            }

            if (totalChunks == 1) {
                if (chunk.length > maxTotalBytes) {
                    return ChunkIngestResult.rejected("Payload exceeds max bytes " + maxTotalBytes);
                }
                String actual = AssetHash.ofBytes(chunk).hex();
                if (!normalizedClaimed.isEmpty() && !actual.equals(normalizedClaimed)) {
                    return ChunkIngestResult.rejected("SHA-256 mismatch");
                }
                return ChunkIngestResult.done(actual, chunk);
            }

            if (normalizedClaimed.isEmpty()) {
                return ChunkIngestResult.rejected("Multi-chunk upload requires claimed SHA-256 hash");
            }

            UploadKey key = new UploadKey(playerId, normalizedClaimed);
            Assembly asm = inFlight.get(key);
            if (asm == null) {
                if (inFlight.size() >= maxAssemblies) {
                    purgeExpiredLocked(nowMs);
                    if (inFlight.size() >= maxAssemblies) return ChunkIngestResult.rejected("Too many partial transfers");
                }
                asm = new Assembly(totalChunks, maxTotalBytes, nowMs);
                inFlight.put(key, asm);
            } else if (asm.totalChunks != totalChunks || asm.maxTotalBytes != maxTotalBytes) {
                inFlight.remove(key);
                return ChunkIngestResult.rejected("Conflicting chunk header");
            }

            asm.lastTouchedMs = nowMs;
            if (asm.parts[chunkIndex] == null) {
                long nextAccum = asm.accumulatedBytes + chunk.length;
                if (nextAccum > asm.maxTotalBytes) {
                    inFlight.remove(key);
                    return ChunkIngestResult.rejected("Assembled payload exceeds max bytes " + asm.maxTotalBytes);
                }
                asm.parts[chunkIndex] = chunk.clone();
                asm.received++;
                asm.accumulatedBytes = nextAccum;
            }

            if (asm.received >= asm.totalChunks) {
                inFlight.remove(key);
                int totalLen = 0;
                for (byte[] part : asm.parts) {
                    if (part == null) {
                        return ChunkIngestResult.rejected("Missing chunk part");
                    }
                    totalLen += part.length;
                }
                if (totalLen <= 0 || totalLen > asm.maxTotalBytes) {
                    return ChunkIngestResult.rejected("Assembled payload exceeds max bytes " + asm.maxTotalBytes);
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream(totalLen);
                for (byte[] part : asm.parts) {
                    baos.writeBytes(part);
                }
                byte[] full = baos.toByteArray();
                String actual = AssetHash.ofBytes(full).hex();
                if (!actual.equals(normalizedClaimed)) {
                    return ChunkIngestResult.rejected("SHA-256 mismatch");
                }
                return ChunkIngestResult.done(actual, full);
            }

            if (inFlight.size() > STALE_PRUNE_THRESHOLD) {
                purgeExpiredLocked(nowMs);
            }
            return ChunkIngestResult.staged(normalizedClaimed);
        }

        /** Clears all in-flight upload buffers belonging to {@code playerId} (called on PlayerLoggedOutEvent). */
        public synchronized void onPlayerDisconnect(UUID playerId) {
            if (playerId == null) {
                return;
            }
            inFlight.keySet().removeIf(k -> playerId.equals(k.playerId()));
        }

        /** Alias for {@link #onPlayerDisconnect(UUID)}. */
        public synchronized void clearPlayer(UUID playerId) {
            onPlayerDisconnect(playerId);
        }

        /** Clears ALL in-flight upload buffers (called on ServerStoppingEvent). */
        public synchronized void onServerStopping() {
            inFlight.clear();
        }

        /** Alias for {@link #onServerStopping()}. */
        public synchronized void clearAll() {
            onServerStopping();
        }

        /** Purges any in-flight upload idle for {@value #IDLE_EXPIRE_MS} ms or longer. */
        public synchronized int purgeExpired(long nowMs) {
            return purgeExpiredLocked(nowMs);
        }

        public synchronized int inFlightCount() {
            return inFlight.size();
        }

        public synchronized int inFlightCount(UUID playerId) {
            if (playerId == null) {
                return 0;
            }
            int count = 0;
            for (UploadKey k : inFlight.keySet()) {
                if (playerId.equals(k.playerId())) {
                    count++;
                }
            }
            return count;
        }

        private int purgeExpiredLocked(long nowMs) {
            int before = inFlight.size();
            inFlight.entrySet().removeIf(e -> nowMs - e.getValue().lastTouchedMs >= IDLE_EXPIRE_MS);
            return before - inFlight.size();
        }
    }

    // ---- Internal Helpers ----

    private static PaintPresetEntry normalizePreset(PaintPresetEntry entry) {
        String id = entry.id().trim();
        String name = PaintLimits.sanitizePresetName(entry.name());
        if (entry.isOmni()) {
            return PaintPresetEntry.ofOmni(id, name, entry.omniConfig(), entry.authorName(), entry.updatedAtEpochMs());
        }
        if (entry.isRoof()) {
            return PaintPresetEntry.ofRoof(id, name, entry.roofConfig(), entry.authorName(), entry.updatedAtEpochMs());
        }
        return PaintPresetEntry.ofPanel(id, name, entry.panelConfig(), entry.authorName(), entry.updatedAtEpochMs());
    }

    private static Set<AssetHash> toAssetHashSet(Collection<String> hexes) {
        if (hexes == null || hexes.isEmpty()) {
            return Set.of();
        }
        Set<AssetHash> out = new LinkedHashSet<>(hexes.size());
        for (String h : hexes) {
            if (AssetHash.isValidHex(h)) {
                out.add(new AssetHash(h));
            }
        }
        return out;
    }

    private static Set<String> toHexSet(Collection<AssetHash> hashes) {
        if (hashes == null || hashes.isEmpty()) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>(hashes.size());
        for (AssetHash h : hashes) {
            if (h != null) {
                out.add(h.hex());
            }
        }
        return Set.copyOf(out);
    }

    private void requireStoreOpen() {
        if (store.isClosed()) {
            throw new IllegalStateException("ContentAssetStore is closed");
        }
    }

    private void updateTrackedCarriageSubOwnerLocked(String canonicalOwnerKey, boolean active) {
        String primaryKey = extractCarriagePrimaryKey(canonicalOwnerKey);
        if (primaryKey == null) {
            return;
        }
        if (active) {
            trackedCarriageSubOwners.computeIfAbsent(primaryKey, k -> new LinkedHashSet<>()).add(canonicalOwnerKey);
        } else {
            Set<String> subs = trackedCarriageSubOwners.get(primaryKey);
            if (subs != null) {
                subs.remove(canonicalOwnerKey);
                if (subs.isEmpty()) {
                    trackedCarriageSubOwners.remove(primaryKey);
                }
            }
        }
    }

    private static String extractCarriagePrimaryKey(String canonicalOwnerKey) {
        final String prefix = "carriage:";
        if (canonicalOwnerKey == null || !canonicalOwnerKey.startsWith(prefix)) {
            return null;
        }
        int secondColon = canonicalOwnerKey.indexOf(':', prefix.length());
        if (secondColon <= prefix.length()) {
            return null;
        }
        return canonicalOwnerKey.substring(0, secondColon);
    }

    private static boolean isPngMagic(byte[] bytes) {
        return bytes != null && bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 0x50
                && bytes[2] == 0x4E
                && bytes[3] == 0x47
                && bytes[4] == 0x0D
                && bytes[5] == 0x0A
                && bytes[6] == 0x1A
                && bytes[7] == 0x0A;
    }

    private static void appendPresetJson(StringBuilder sb, PaintPresetEntry p) {
        sb.append("    {\n");
        sb.append("      \"id\": "); appendJsonString(sb, p.id()); sb.append(",\n");
        sb.append("      \"name\": "); appendJsonString(sb, p.name()); sb.append(",\n");
        sb.append("      \"kind\": "); appendJsonString(sb, p.isOmni() ? "omni" : (p.isRoof() ? "roof" : "panel")); sb.append(",\n");
        sb.append("      \"authorName\": "); appendJsonString(sb, p.authorName()); sb.append(",\n");
        sb.append("      \"updatedAtEpochMs\": ").append(p.updatedAtEpochMs()).append(",\n");
        if (p.isOmni()) {
            OmniConfig oc = p.omniConfig();
            sb.append("      \"omni\": {\n");
            sb.append("        \"frontHash\": "); appendJsonString(sb, oc.frontHash()); sb.append(",\n");
            sb.append("        \"backHash\": "); appendJsonString(sb, oc.backHash()); sb.append(",\n");
            sb.append("        \"topHash\": "); appendJsonString(sb, oc.topHash()); sb.append(",\n");
            sb.append("        \"bottomHash\": "); appendJsonString(sb, oc.bottomHash()); sb.append(",\n");
            sb.append("        \"leftHash\": "); appendJsonString(sb, oc.leftHash()); sb.append(",\n");
            sb.append("        \"rightHash\": "); appendJsonString(sb, oc.rightHash()); sb.append(",\n");
            sb.append("        \"resolution\": ").append(oc.resolution().size()).append(",\n");
            sb.append("        \"sizeX\": ").append(oc.sizeX()).append(",\n");
            sb.append("        \"sizeY\": ").append(oc.sizeY()).append(",\n");
            sb.append("        \"sizeZ\": ").append(oc.sizeZ()).append(",\n");
            sb.append("        \"offsetX\": ").append(oc.offsetX()).append(",\n");
            sb.append("        \"offsetY\": ").append(oc.offsetY()).append(",\n");
            sb.append("        \"offsetZ\": ").append(oc.offsetZ()).append(",\n");
            sb.append("        \"uvMode\": "); appendJsonString(sb, oc.uvMode().serializedName()); sb.append(",\n");
            sb.append("        \"faceMode\": "); appendJsonString(sb, oc.faceMode().serializedName()); sb.append(",\n");
            sb.append("        \"noCollision\": ").append(oc.noCollision()).append(",\n");
            sb.append("        \"edgeColorRgb\": ").append(oc.edgeColorRgb()).append('\n');
            sb.append("      }\n");
        } else if (p.isRoof()) {
            RoofConfig rc = p.roofConfig();
            sb.append("      \"roof\": {\n");
            sb.append("        \"resolution\": ").append(rc.resolution().size()).append(",\n");
            sb.append("        \"wallHeight\": ").append(rc.wallHeight()).append(",\n");
            sb.append("        \"verticalOffset\": ").append(rc.verticalOffset()).append(",\n");
            sb.append("        \"gutterEnabled\": ").append(rc.gutterEnabled()).append(",\n");
            sb.append("        \"gutterColorRgb\": ").append(rc.gutterColorRgb()).append(",\n");
            sb.append("        \"edgeColorRgb\": ").append(rc.edgeColorRgb()).append(",\n");
            sb.append("        \"slotHashes\": {");
            int si = 0;
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                String h = rc.hash(slot);
                if (!h.isEmpty()) {
                    if (si++ > 0) sb.append(", ");
                    appendJsonString(sb, slot.name());
                    sb.append(": ");
                    appendJsonString(sb, h);
                }
            }
            sb.append("}\n");
            sb.append("      }\n");
        } else {
            PanelConfig pc = p.panelConfig();
            sb.append("      \"panel\": {\n");
            sb.append("        \"frontHash\": "); appendJsonString(sb, pc.frontHash()); sb.append(",\n");
            sb.append("        \"backHash\": "); appendJsonString(sb, pc.backHash()); sb.append(",\n");
            sb.append("        \"resolution\": ").append(pc.resolution().size()).append(",\n");
            sb.append("        \"backMode\": "); appendJsonString(sb, pc.backMode().name()); sb.append(",\n");
            sb.append("        \"sideMode\": "); appendJsonString(sb, pc.sideMode().name()); sb.append(",\n");
            sb.append("        \"topHash\": "); appendJsonString(sb, pc.topHash()); sb.append(",\n");
            sb.append("        \"bottomHash\": "); appendJsonString(sb, pc.bottomHash()); sb.append(",\n");
            sb.append("        \"leftHash\": "); appendJsonString(sb, pc.leftHash()); sb.append(",\n");
            sb.append("        \"rightHash\": "); appendJsonString(sb, pc.rightHash()); sb.append(",\n");
            sb.append("        \"thickness\": ").append(pc.thickness()).append(",\n");
            sb.append("        \"depthOffset\": ").append(pc.depthOffset()).append(",\n");
            sb.append("        \"edgeColorRgb\": ").append(pc.edgeColorRgb()).append('\n');
            sb.append("      }\n");
        }
        sb.append("    }");
    }

    private static PaintPresetEntry parsePresetJson(MiniJson.Obj obj) {
        String id = obj.getString("id", "").trim();
        if (id.isEmpty()) {
            return null;
        }
        String name = PaintLimits.sanitizePresetName(obj.getString("name", ""));
        String kind = obj.getString("kind", "panel");
        String author = obj.getString("authorName", "");
        long updatedAt = getLong(obj, "updatedAtEpochMs", 0L);

        MiniJson.Obj omniObj = obj.getObj("omni");
        if ("omni".equalsIgnoreCase(kind) || omniObj != null) {
            if (omniObj == null) {
                return PaintPresetEntry.ofOmni(id, name, OmniConfig.DEFAULT, author, updatedAt);
            }
            OmniConfig oc = new OmniConfig(
                    omniObj.getString("frontHash", ""),
                    omniObj.getString("backHash", ""),
                    omniObj.getString("topHash", ""),
                    omniObj.getString("bottomHash", ""),
                    omniObj.getString("leftHash", ""),
                    omniObj.getString("rightHash", ""),
                    PaintResolution.fromSize(omniObj.getInt("resolution", 16)),
                    getFloat(omniObj, "sizeX", OmniConfig.DEFAULT_SIZE),
                    getFloat(omniObj, "sizeY", OmniConfig.DEFAULT_SIZE),
                    getFloat(omniObj, "sizeZ", OmniConfig.DEFAULT_SIZE),
                    getFloat(omniObj, "offsetX", OmniConfig.DEFAULT_OFFSET),
                    getFloat(omniObj, "offsetY", OmniConfig.DEFAULT_OFFSET),
                    getFloat(omniObj, "offsetZ", OmniConfig.DEFAULT_OFFSET),
                    OmniUvMode.fromName(omniObj.getString("uvMode", OmniUvMode.PIXEL_LOCK.serializedName())),
                    OmniFaceMode.fromName(omniObj.getString("faceMode", OmniFaceMode.INDEPENDENT_6.serializedName())),
                    omniObj.getBoolean("noCollision", false),
                    omniObj.getInt("edgeColorRgb", OmniConfig.DEFAULT_EDGE_COLOR),
                    id, name);
            return PaintPresetEntry.ofOmni(id, name, oc, author, updatedAt);
        }

        MiniJson.Obj roofObj = obj.getObj("roof");
        if ("roof".equalsIgnoreCase(kind) || roofObj != null) {
            if (roofObj == null) {
                return PaintPresetEntry.ofRoof(id, name, RoofConfig.DEFAULT, author, updatedAt);
            }
            Map<RoofPaintSlot, String> slots = new EnumMap<>(RoofPaintSlot.class);
            MiniJson.Obj slotMap = roofObj.getObj("slotHashes");
            if (slotMap != null) {
                for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                    String h = slotMap.getString(slot.name(), "");
                    if (AssetHash.isValidHex(h)) {
                        slots.put(slot, h);
                    }
                }
            }
            PaintResolution res = PaintResolution.fromSize(roofObj.getInt("resolution", 16));
            float wallHeight = getFloat(roofObj, "wallHeight", RoofConfig.DEFAULT_WALL_HEIGHT);
            float verticalOffset = getFloat(roofObj, "verticalOffset", RoofConfig.DEFAULT_VERTICAL_OFFSET);
            boolean gutterEnabled = roofObj.getBoolean("gutterEnabled", true);
            int gutterColor = roofObj.getInt("gutterColorRgb", RoofConfig.DEFAULT_GUTTER_COLOR);
            int edgeColor = roofObj.getInt("edgeColorRgb", RoofConfig.DEFAULT_EDGE_COLOR);
            RoofConfig rc = new RoofConfig(slots, res, wallHeight, verticalOffset,
                    gutterEnabled, gutterColor, edgeColor, id, name);
            return PaintPresetEntry.ofRoof(id, name, rc, author, updatedAt);
        }

        MiniJson.Obj panelObj = obj.getObj("panel");
        if (panelObj == null) {
            return PaintPresetEntry.ofPanel(id, name, PanelConfig.DEFAULT, author, updatedAt);
        }
        PanelConfig pc = new PanelConfig(
                panelObj.getString("frontHash", ""),
                panelObj.getString("backHash", ""),
                PaintResolution.fromSize(panelObj.getInt("resolution", 16)),
                PaintBackMode.byName(panelObj.getString("backMode", PaintBackMode.INDEPENDENT.name())),
                PaintSideMode.byName(panelObj.getString("sideMode", PaintSideMode.AUTO_EDGE.name())),
                panelObj.getString("topHash", ""),
                panelObj.getString("bottomHash", ""),
                panelObj.getString("leftHash", ""),
                panelObj.getString("rightHash", ""),
                getFloat(panelObj, "thickness", PaintLimits.DEFAULT_THICKNESS),
                getFloat(panelObj, "depthOffset", PaintLimits.DEFAULT_DEPTH_OFFSET),
                panelObj.getInt("edgeColorRgb", PaintLimits.DEFAULT_EDGE_COLOR),
                id,
                name);
        return PaintPresetEntry.ofPanel(id, name, pc, author, updatedAt);
    }

    private static float getFloat(MiniJson.Obj obj, String key, float fallback) {
        MiniJson.Value v = obj.get(key);
        if (v == null || v.isNull()) return fallback;
        try {
            if (v instanceof MiniJson.Num n) return (float) n.value();
            if (v instanceof MiniJson.Str s) return Float.parseFloat(s.value().trim());
        } catch (Exception ignored) {
            // Fall through
        }
        return fallback;
    }

    private static long getLong(MiniJson.Obj obj, String key, long fallback) {
        MiniJson.Value v = obj.get(key);
        if (v == null || v.isNull()) {
            return fallback;
        }
        try {
            if (v instanceof MiniJson.Num n) {
                try {
                    return Long.parseLong(n.raw());
                } catch (NumberFormatException ignored) {
                    return (long) n.value();
                }
            }
            if (v instanceof MiniJson.Str s) {
                return Long.parseLong(s.value().trim());
            }
        } catch (Exception ignored) {
            // Fall through to fallback
        }
        return fallback;
    }

    static void appendJsonString(StringBuilder sb, String s) {
        sb.append('"');
        if (s != null) {
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\b' -> sb.append("\\b");
                    case '\f' -> sb.append("\\f");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            sb.append("\\u00")
                                    .append(Character.forDigit((c >>> 4) & 0xF, 16))
                                    .append(Character.forDigit(c & 0xF, 16));
                        } else {
                            sb.append(c);
                        }
                    }
                }
            }
        }
        sb.append('"');
    }
}
