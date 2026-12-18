package willow.train.hexie.custom.asset;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintImageCodec;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.custom.paint.RoofDefaultTextures;
import willow.train.hexie.custom.sticker.StickerImageValidation;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.render.DynamicTextureSpec;

/**
 * Pure-Java client-side dynamic asset manager unifying FreePaint ({@code hexie_cache/paints/}),
 * ModelWorkbench ({@code hexie_workbench_cache/}), and FreeSticker ({@code hexie_cache/stickers/})
 * caching, S2C chunked download reassembly, rate-limited batch fetching, saved preset catalog,
 * and default 25G/roof procedural textures with ZERO Minecraft/OpenGL/Gson dependencies.
 *
 * <p>Critical architectural invariants (Dir #3 &amp; P1-31):
 * <ul>
 *   <li><strong>Strict Append-Only Client Disk Cache (ZERO Eviction)</strong>:
 *       Removing hashes from a manifest cancels downloads and never deletes a file from
 *       {@code hexie_cache/paints/}, {@code hexie_workbench_cache/}, or {@code hexie_cache/stickers/}.</li>
 *   <li><strong>Append-Only Atomic Blob Writes</strong>: content-addressed blob files are written via
 *       {@code CREATE_NEW} temp file + atomic move WITHOUT {@code REPLACE_EXISTING}; existing immutable
 *       digests are never overwritten.</li>
 *   <li><strong>Clean Reload vs Disconnect Separation</strong>:
 *       {@link #onResourceReload()} ({@code F3+T}) invalidates ONLY pack-derived {@code default25GFront}
 *       and bumps {@link #generation()}, preserving {@code savedPresets} and {@code serverKnownHashes}.
 *       {@link #onServerDisconnect()} ({@code LoggingOut}) clears session-only tracking state while
 *       preserving all persistent disk caches.</li>
 *   <li><strong>Pure {@link MiniJson} Index Persistence</strong>: loads/writes
 *       {@code hexie_cache/paints/index.json} using {@link MiniJson} with zero Gson dependency.</li>
 * </ul>
 */
public final class CustomClientAssetManager {
    public static final long REQUEST_COOLDOWN_MS = 3000L; // Verbatim FreePaintClientController & ModelWorkbenchClientController
    public static final int DEFAULT_MAX_BATCH_REQUEST = 16; // Verbatim PaintLimits.MAX_BATCH_REQUEST
    public static final int DEFAULT_MAX_MEM_BLOBS = 4096;
    public static final int DEFAULT_MAX_DECODED_IMAGES = 4096;
    public static final int DEFAULT_MAX_DECODED_MESHES = 2048;
    public static final int MAX_DOWNLOAD_CHUNKS = CustomAssetLifecyclePolicy.UPLOAD_MAX_CHUNKS; // 256
    public static final int MAX_DOWNLOAD_CHUNK_WIRE_BYTES = CustomAssetLifecyclePolicy.UPLOAD_MAX_CHUNK_WIRE_BYTES;
    public static final long DOWNLOAD_IDLE_EXPIRE_MS = CustomAssetLifecyclePolicy.UPLOAD_IDLE_EXPIRE_MS; // 60_000L
    public static final int MAX_DECODED_IMAGE_DIM = 8192;

    private static final AtomicInteger ON_DEMAND_THREAD_SEQ = new AtomicInteger(1);
    private static final ExecutorService ON_DEMAND_DISK_POOL = Executors.newFixedThreadPool(
            2,
            r -> {
                Thread t = new Thread(r, "hexie-custom-asset-load-" + ON_DEMAND_THREAD_SEQ.getAndIncrement());
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY);
                return t;
            });

    /**
     * Top-down SRGB8_ALPHA8 decoded pixel buffer suitable for direct upload into API-6 Channel B
     * ({@link DynamicTextureSpec}).
     */
    public record RgbaImage(int width, int height, byte[] rgba, long revision) {
        public RgbaImage {
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Invalid RgbaImage dimensions: " + width + "x" + height);
            }
            Objects.requireNonNull(rgba, "rgba");
            long expected = (long) width * (long) height * 4L;
            if (rgba.length < expected) {
                throw new IllegalArgumentException("RGBA buffer too small: " + rgba.length + " < " + expected);
            }
            rgba = rgba.clone();
        }

        public RgbaImage(int width, int height, byte[] rgba) {
            this(width, height, rgba, 1L);
        }

        public byte[] rgbaCopy() {
            return rgba.clone();
        }

        public DynamicTextureSpec toTextureSpec(String textureId) {
            return DynamicTextureSpec.tightTopDown(textureId, revision, width, height, rgba);
        }
    }

    private record CachePaths(Path paintDir, Path workbenchDir, Path stickerDir, Path legacyShardedDir) {}

    private static final class DownloadAssembly {
        final int totalChunks;
        final int maxTotalBytes;
        final byte[][] parts;
        int received;
        long accumulatedBytes;
        long lastTouchedMs;

        DownloadAssembly(int totalChunks, int maxTotalBytes, long nowMs) {
            this.totalChunks = totalChunks;
            this.maxTotalBytes = maxTotalBytes;
            this.parts = new byte[totalChunks][];
            this.lastTouchedMs = nowMs;
        }
    }

    private final LongSupplier clockMs;

    // ---- Disk cache configuration (strictly append-only; ZERO blob eviction/deletion) ----
    private final Object diskConfigLock = new Object();
    private volatile CachePaths cachePaths = new CachePaths(null, null, null, null);
    private volatile ContentAddressedBlobStore paintDiskStore;
    private volatile ContentAddressedBlobStore stickerDiskStore;
    private volatile boolean paintIndexLoaded = false;
    private final Set<String> indexedPaintHashes = ConcurrentHashMap.newKeySet();
    // Tracks hashes whose on-disk files failed SHA-256/size/IO checks so server re-fetch never livelocks under Dir #3
    private final Set<String> unusableDiskHashes = ConcurrentHashMap.newKeySet();
    // O(1) RAM presence/absence mirrors so Render Thread hasCachedBlob()/rawBlob() NEVER hit NTFS every frame!
    private final Set<String> knownPresentDiskHashes = ConcurrentHashMap.newKeySet();
    private final Set<String> knownMissingDiskHashes = ConcurrentHashMap.newKeySet();
    // Keep probes for different formats independent. An unsuccessful image probe must not
    // swallow a mesh request for the same content (and vice versa).
    private final Set<String> loadingImages = ConcurrentHashMap.newKeySet();
    private final Set<String> loadingMeshes = ConcurrentHashMap.newKeySet();
    private final Map<String, byte[]> incomingAssets = new ConcurrentHashMap<>();

    // ---- Bounded in-memory LRU caches (persistent immutable SHA-256 content) ----
    private final Object blobCacheLock = new Object();
    private final Map<String, byte[]> rawBlobCache;
    private final Object decodedImageLock = new Object();
    private final Map<String, RgbaImage> decodedImages;
    private final Object decodedMeshLock = new Object();
    private final Map<String, WorkbenchMeshData> decodedMeshes;

    // Negative decode caches prevent 20 Hz ImageIO / GZIP retry thrashing on mismatched blob types
    private final Set<String> negativeImageHashes = ConcurrentHashMap.newKeySet();
    private final Set<String> negativeMeshHashes = ConcurrentHashMap.newKeySet();

    // ---- Session-scoped server manifest, preset catalog, lazy request queue, & S2C staging ----
    private final Set<String> serverKnownHashes = ConcurrentHashMap.newKeySet();
    private final Object presetsLock = new Object();
    private final Map<String, PaintPresetEntry> savedPresets = new LinkedHashMap<>();
    private final List<Runnable> presetListeners = new CopyOnWriteArrayList<>();

    // Only the client tick and packet handlers own this work. Workers read a snapshot
    // and never modify the live session, even if the player switches servers mid-read.
    private static final int PAINT_CHECK_BATCH = DEFAULT_MAX_BATCH_REQUEST * 4;
    private final Set<String> pendingPaintChecks = new LinkedHashSet<>();
    private final Set<String> renderPaints = ConcurrentHashMap.newKeySet();
    private final Set<String> geometryPaints = ConcurrentHashMap.newKeySet();
    private final Set<String> renderStickers = ConcurrentHashMap.newKeySet();
    private CompletableFuture<Map<String, Boolean>> paintCheck;
    private long pendingPaintAck = -1L;
    private Object playConnection;
    private int connectedTicks;
    private boolean manifestReceived;
    private volatile long sessionId;
    private final Set<String> recoveryChecks = new LinkedHashSet<>();
    private CompletableFuture<Map<String, byte[]>> recoveryRead;
    private CompletableFuture<Void> paintWrites = CompletableFuture.completedFuture(null);
    private long paintWriteSession = -1L;
    private final ImageRequestQueue paintRequestQueue = new ImageRequestQueue();
    private final ImageRequestQueue stickerRequestQueue = new ImageRequestQueue();
    private final BlobRequestQueue assetRequestQueue = new BlobRequestQueue();
    private final Map<String, Long> pendingRequests = new ConcurrentHashMap<>();

    private final Object downloadLock = new Object();
    private final Map<String, DownloadAssembly> downloadStaging = new HashMap<>();

    private final AtomicLong generation = new AtomicLong(1L);
    // Independent readers (world tick and train render) can observe the same publication.
    // A missed history window, pack reload or disconnect requires a full refresh.
    private final String[] publications = new String[2048];
    private long historyFloor = 1;
    private final AtomicLong pendingIndexChanges = new AtomicLong();

    public record AssetChanges(long generation, boolean full, Set<String> hashes) {
        public boolean affects(Collection<String> dependencies) {
            return full || !Collections.disjoint(hashes, dependencies);
        }
    }

    public AssetChanges changesSince(long previous) {
        synchronized (publications) {
            long current = generation.get();
            if (previous < historyFloor) return new AssetChanges(current, true, Set.of());
            Set<String> changed = new LinkedHashSet<>();
            for (long i = previous + 1; i <= current; i++) {
                changed.add(publications[(int) (i % publications.length)]);
            }
            return new AssetChanges(current, false, Set.copyOf(changed));
        }
    }

    private void publish(String key) {
        synchronized (publications) {
            long version = generation.get() + 1;
            recordPublication(version, key);
            generation.set(version);
        }
    }

    private void publishPaintBatch(List<String> changed) {
        synchronized (publications) {
            long version = generation.get();
            for (String key : changed) recordPublication(++version, key);
            generation.set(version);
        }
    }

    private void recordPublication(long version, String key) {
        publications[(int) (version % publications.length)] = key;
        historyFloor = key == null ? version : Math.max(historyFloor, version - publications.length);
    }

    private final AtomicLong presetRevision = new AtomicLong(1L);
    private volatile long serverManifestVersion = 0L;

    // ---- Default textures & active studio stamp configs ----
    private volatile RgbaImage packDefault25GFront;
    private volatile RgbaImage fallbackDefault25GFront;
    private volatile RgbaImage default25GBack;
    private final Map<RoofPaintSlot, RgbaImage> defaultRoofSlots = new EnumMap<>(RoofPaintSlot.class);
    private final Map<PaintFace, RgbaImage> defaultOmniFaces = new EnumMap<>(PaintFace.class);
    private volatile PanelConfig activeStampConfig = PanelConfig.DEFAULT;
    private volatile RoofConfig activeRoofStampConfig = RoofConfig.DEFAULT;
    private volatile OmniConfig activeOmniStampConfig = OmniConfig.DEFAULT;

    public CustomClientAssetManager() {
        this(System::currentTimeMillis, DEFAULT_MAX_MEM_BLOBS, DEFAULT_MAX_DECODED_IMAGES, DEFAULT_MAX_DECODED_MESHES);
    }

    public CustomClientAssetManager(LongSupplier clockMs) {
        this(clockMs, DEFAULT_MAX_MEM_BLOBS, DEFAULT_MAX_DECODED_IMAGES, DEFAULT_MAX_DECODED_MESHES);
    }

    public CustomClientAssetManager(
            LongSupplier clockMs, int maxMemBlobs, int maxDecodedImages, int maxDecodedMeshes) {
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        if (maxMemBlobs < 1 || maxDecodedImages < 1 || maxDecodedMeshes < 1) {
            throw new IllegalArgumentException("Cache capacities must be >= 1");
        }
        this.rawBlobCache = createLruMap(maxMemBlobs);
        this.decodedImages = createLruMap(maxDecodedImages);
        this.decodedMeshes = createLruMap(maxDecodedMeshes);
    }

    private static <V> Map<String, V> createLruMap(int maxEntries) {
        return new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
                return size() > maxEntries;
            }
        };
    }

    // ---- Directory Configuration ----

    /**
     * Configures standard Minecraft game-directory cache layout preserving verbatim legacy folders:
     * <ul>
     *   <li>{@code <gameDir>/hexie_cache/paints/} ({@code blobs/<sha256>.png} + {@code index.json})</li>
     *   <li>{@code <gameDir>/hexie_workbench_cache/} ({@code <sha256>.bin})</li>
     *   <li>{@code <gameDir>/hexie_cache/stickers/} ({@code <sha256>.png})</li>
     * </ul>
     */
    public void configureGameDir(Path gameDir) {
        if (gameDir == null) {
            configureCacheDirsInternal(null, null, null, null);
            return;
        }
        Path root = gameDir.toAbsolutePath().normalize();
        Path hexieCache = root.resolve("hexie_cache");
        configureCacheDirsInternal(
                hexieCache.resolve("paints"),
                root.resolve("hexie_workbench_cache"),
                hexieCache.resolve("stickers"),
                hexieCache);
    }

    /**
     * Configures a single root cache directory containing {@code paints/}, {@code hexie_workbench_cache/},
     * and {@code stickers/} subdirectories (keeps all files inside {@code dir} for tests and custom roots).
     */
    public void configureCacheDir(Path dir) {
        if (dir == null) {
            configureCacheDirsInternal(null, null, null, null);
            return;
        }
        Path root = dir.toAbsolutePath().normalize();
        configureCacheDirsInternal(
                root.resolve("paints"),
                root.resolve("hexie_workbench_cache"),
                root.resolve("stickers"),
                root);
    }

    public void configureCacheDirs(Path paintCacheDir, Path workbenchCacheDir, Path stickerCacheDir) {
        configureCacheDirsInternal(
                paintCacheDir == null ? null : paintCacheDir.toAbsolutePath().normalize(),
                workbenchCacheDir == null ? null : workbenchCacheDir.toAbsolutePath().normalize(),
                stickerCacheDir == null ? null : stickerCacheDir.toAbsolutePath().normalize(),
                null);
    }

    private void configureCacheDirsInternal(
            Path paintDir, Path workbenchDir, Path stickerDir, Path legacyShardedDir) {
        synchronized (diskConfigLock) {
            this.cachePaths = new CachePaths(paintDir, workbenchDir, stickerDir, legacyShardedDir);
            this.paintDiskStore = paintDir == null ? null : new ContentAddressedBlobStore(
                    paintDir.resolve("blobs"),
                    ".png",
                    CustomAssetLifecyclePolicy.MAX_PAINT_PNG_BYTES,
                    this::validateAndCachePaintPng);
            this.stickerDiskStore = stickerDir == null ? null : new ContentAddressedBlobStore(
                    stickerDir,
                    ".png",
                    CustomAssetLifecyclePolicy.MAX_STICKER_PNG_BYTES,
                    StickerImageValidation::isValid);
            this.indexedPaintHashes.clear();
            this.unusableDiskHashes.clear();
            this.knownPresentDiskHashes.clear();
            this.knownMissingDiskHashes.clear();
            this.loadingImages.clear();
            this.loadingMeshes.clear();
            this.paintIndexLoaded = false;
        }
    }

    /**
     * Validates a FreePaint PNG and immediately caches its decoded RGBA buffer so disk verification
     * and rendering never run {@code ImageIO.read} twice on the same PNG.
     */
    private boolean validateAndCachePaintPng(byte[] bytes) {
        PaintImageCodec.DecodedPaint dp = PaintImageCodec.decodeAndValidate(bytes);
        if (dp == null) {
            return false;
        }
        String key = normalizeHash(dp.sha256());
        if (key != null) {
            RgbaImage img = new RgbaImage(dp.width(), dp.height(), argbToRgba(dp.argbPixels()), generation());
            synchronized (decodedImageLock) {
                decodedImages.putIfAbsent(key, img);
            }
            negativeImageHashes.remove(key);
        }
        return true;
    }

    /** Preload the local index independently of the server manifest. */
    public void loadPaintIndexAsync() {
        if (cachePaths.paintDir() != null && !paintIndexLoaded) {
            ON_DEMAND_DISK_POOL.execute(this::ensurePaintIndexLoaded);
        }
    }

    public Optional<Path> paintCacheDir() {
        return Optional.ofNullable(cachePaths.paintDir());
    }

    public Optional<Path> workbenchCacheDir() {
        return Optional.ofNullable(cachePaths.workbenchDir());
    }

    public Optional<Path> stickerCacheDir() {
        return Optional.ofNullable(cachePaths.stickerDir());
    }

    // ---- Revisions & Lifecycle (Split onResourceReload vs onServerDisconnect) ----

    public long generation() {
        return generation.get();
    }

    public long presetRevision() {
        return presetRevision.get();
    }

    public long serverManifestVersion() {
        return serverManifestVersion;
    }

    /**
     * Resource-pack reload hook ({@code F3+T}):
     * invalidates ONLY the pack-derived default 25G front texture and bumps {@link #generation()}.
     * STRICTLY preserves {@code savedPresets}, {@code serverKnownHashes}, request queues, and all
     * memory/disk asset caches (fixes P1-31 / Dir #3).
     */
    public void onResourceReload() {
        packDefault25GFront = null;
        publish(null);
    }

    /**
     * Server disconnect hook ({@code ClientPlayerNetworkEvent.LoggingOut}):
     * clears ONLY per-session manifest/preset/request/download tracking state.
     * NEVER deletes or evicts any file from persistent disk caches (Dir #3).
     */
    public void onServerDisconnect() {
        sessionId++;
        playConnection = null;
        connectedTicks = 0;
        manifestReceived = false;
        recoveryChecks.clear();
        if (recoveryRead != null) recoveryRead.cancel(false);
        recoveryRead = null;
        serverKnownHashes.clear();
        pendingRequests.clear();
        resetPaintSync();
        renderPaints.clear();
        geometryPaints.clear();
        renderStickers.clear();
        paintRequestQueue.clear();
        incomingAssets.clear();
        stickerRequestQueue.clear();
        assetRequestQueue.clear();
        synchronized (downloadLock) {
            downloadStaging.clear();
        }
        serverManifestVersion = 0L;
        synchronized (presetsLock) {
            savedPresets.clear();
        }
        presetRevision.incrementAndGet();
        publish(null);
        notifyPresetListeners();
    }

    /** Clears RAM-only caches (primarily for unit tests); NEVER touches persistent disk files. */
    public void clearMemoryCachesForTest() {
        synchronized (blobCacheLock) {
            rawBlobCache.clear();
        }
        synchronized (decodedImageLock) {
            decodedImages.clear();
        }
        synchronized (decodedMeshLock) {
            decodedMeshes.clear();
        }
        ContentAddressedBlobStore ps = paintDiskStore;
        if (ps != null) {
            ps.clearMemory();
        }
        ContentAddressedBlobStore ss = stickerDiskStore;
        if (ss != null) {
            ss.clearMemory();
        }
        negativeImageHashes.clear();
        negativeMeshHashes.clear();
        knownPresentDiskHashes.clear();
        knownMissingDiskHashes.clear();
        publish(null);
    }

    // ---- Blob Storage, Verification & Append-Only Disk Cache ----

    /**
     * Verifies SHA-256 and stores a raw asset blob in memory (and append-only on disk if
     * {@code persistToDisk == true}), automatically selecting the target cache directory by format.
     */
    public boolean putBlob(String hash, byte[] rawBytes, boolean persistToDisk) {
        AssetKind inferred = inferKind(rawBytes);
        return putBlob(inferred, hash, rawBytes, persistToDisk);
    }

    public boolean putBlob(AssetKind kind, String hash, byte[] rawBytes, boolean persistToDisk) {
        return putBlob(kind, hash, rawBytes, persistToDisk, null);
    }

    private boolean putBlob(AssetKind kind, String hash, byte[] rawBytes, boolean persistToDisk, List<String> staged) {
        String key = normalizeHash(hash);
        if (key == null || rawBytes == null || rawBytes.length == 0) {
            return false;
        }
        AssetKind resolvedKind = kind != null ? kind : inferKind(rawBytes);
        int maxBytes = resolvedKind.maxBytes();
        if (rawBytes.length > maxBytes) {
            return false;
        }
        if (!AssetHash.ofBytes(rawBytes).hex().equals(key)) {
            return false;
        }
        // A hash identifies immutable content. Still validate the requested kind and honour
        // persistence (including repair of a missing file) on a repeated delivery.
        BufferedImage sticker = null;
        PaintImageCodec.DecodedPaint paint = null;
        if (resolvedKind == AssetKind.PAINT_PNG) {
            paint = PaintImageCodec.decodeAndValidate(rawBytes);
            if (paint == null) return false;
        } else if (resolvedKind == AssetKind.STICKER_PNG) {
            sticker = StickerImageValidation.decodeAndValidate(rawBytes, CustomAssetLifecyclePolicy.MAX_STICKER_PNG_BYTES);
            if (sticker == null) return false;
        }

        byte[] copy;
        synchronized (blobCacheLock) {
            copy = rawBlobCache.get(key);
        }
        boolean changed = copy == null;
        if (changed) copy = rawBytes.clone();
        if (persistToDisk) persistBlobAppendOnly(resolvedKind, key, copy);
        synchronized (blobCacheLock) {
            rawBlobCache.put(key, copy);
        }
        unusableDiskHashes.remove(key);
        knownMissingDiskHashes.remove(key);
        if (paint != null || sticker != null) {
            boolean needsPixels;
            synchronized (decodedImageLock) {
                needsPixels = decodedImages.get(key) == null;
            }
            if (needsPixels) {
                int w = paint != null ? paint.width() : sticker.getWidth();
                int h = paint != null ? paint.height() : sticker.getHeight();
                byte[] rgba = paint != null ? argbToRgba(paint.argbPixels()) : readRgba(sticker);
                RgbaImage image = new RgbaImage(w, h, rgba, generation() + 1);
                synchronized (decodedImageLock) {
                    changed |= decodedImages.putIfAbsent(key, image) == null;
                }
            }
        }
        negativeImageHashes.remove(key);
        negativeMeshHashes.remove(key);
        if (changed) {
            if (staged == null) publish(key);
            else staged.add(key);
        }
        finishRequests(key);
        return true;
    }

    private void finishRequests(String key) {
        pendingRequests.remove(key);
        paintRequestQueue.onReceived(key);
        stickerRequestQueue.onReceived(key);
        assetRequestQueue.onReceived(key);
    }

    public boolean hasCachedBlob(String hash) {
        String key = normalizeHash(hash);
        if (key == null) {
            return false;
        }
        synchronized (blobCacheLock) {
            if (rawBlobCache.containsKey(key)) {
                return true;
            }
        }
        if (knownPresentDiskHashes.contains(key)) {
            return true;
        }
        if (knownMissingDiskHashes.contains(key) || unusableDiskHashes.contains(key)) {
            return false;
        }
        ContentAddressedBlobStore ps = paintDiskStore;
        if (ps != null && ps.hasVerified(key)) {
            knownPresentDiskHashes.add(key);
            return true;
        }
        ContentAddressedBlobStore ss = stickerDiskStore;
        if (ss != null && ss.hasVerified(key)) {
            knownPresentDiskHashes.add(key);
            return true;
        }
        if (existsOnDiskNonImageCategory(key)) {
            knownPresentDiskHashes.add(key);
            return true;
        }
        knownMissingDiskHashes.add(key);
        return false;
    }

    /** Returns verified local paint PNG bytes (SHA-256 + PaintImageCodec), or {@code null}. */
    public byte[] getVerifiedPaintBlob(String hash) {
        String key = normalizeHash(hash);
        if (key == null) {
            return null;
        }
        ContentAddressedBlobStore ps = paintDiskStore;
        if (ps != null) {
            byte[] verified = ps.getVerified(key);
            if (verified != null) {
                return verified;
            }
        }
        byte[] raw = rawBlob(key);
        if (raw != null && raw.length <= CustomAssetLifecyclePolicy.MAX_PAINT_PNG_BYTES
                && key.equals(ContentAddressedBlobStore.sha256(raw))
                && PaintImageCodec.decodeAndValidate(raw) != null) {
            return raw;
        }
        return null;
    }

    /** Returns verified local sticker PNG bytes (SHA-256 + StickerImageValidation), or {@code null}. */
    public byte[] getVerifiedStickerBlob(String hash) {
        String key = normalizeHash(hash);
        if (key == null) {
            return null;
        }
        ContentAddressedBlobStore ss = stickerDiskStore;
        if (ss != null) {
            byte[] verified = ss.getVerified(key);
            if (verified != null) {
                return verified;
            }
        }
        byte[] raw = rawBlob(key);
        if (raw != null && raw.length <= CustomAssetLifecyclePolicy.MAX_STICKER_PNG_BYTES
                && key.equals(ContentAddressedBlobStore.sha256(raw))
                && StickerImageValidation.isValid(raw, CustomAssetLifecyclePolicy.MAX_STICKER_PNG_BYTES)) {
            return raw;
        }
        return null;
    }

    public Set<String> indexedPaintHashesSnapshot() {
        ensurePaintIndexLoaded();
        return Set.copyOf(indexedPaintHashes);
    }

    /** Returns raw verified bytes from RAM or disk cache without issuing a network request, or {@code null}. */
    public byte[] rawBlob(String hash) {
        byte[] bytes = cachedBytes(normalizeHash(hash));
        return bytes == null ? null : bytes.clone();
    }

    /** Internal read-only view. Do not expose to callers or mutate cached bytes. */
    private byte[] cachedBytes(String key) {
        if (key == null) {
            return null;
        }
        synchronized (blobCacheLock) {
            byte[] mem = rawBlobCache.get(key);
            if (mem != null) {
                return mem;
            }
        }
        byte[] disk = readDiskVerified(key);
        if (disk != null) {
            synchronized (blobCacheLock) {
                rawBlobCache.put(key, disk);
            }
            finishRequests(key);
            return disk;
        }
        return null;
    }

    /** Alias for {@link #rawBlob(String)}. */
    public byte[] getCachedBlob(String hash) {
        return rawBlob(hash);
    }

    /** Returns cached blob bytes or queues a rate-limited request on miss. */
    public byte[] rawBlobOrRequest(String hash) {
        return rawBlobOrRequest(hash, clockMs.getAsLong());
    }

    public byte[] rawBlobOrRequest(String hash, long nowMs) {
        byte[] hit = rawBlob(hash);
        if (hit != null) {
            return hit;
        }
        requestMissing(hash, nowMs);
        return null;
    }

    /** Decodes a cached image blob to top-down RGBA bytes (bounded LRU + negative decode cache). */
    public RgbaImage rgbaForHash(String hash) {
        return findImage(normalizeHash(hash), false, null);
    }

    /** Keep the render intent even when a different caller already started the disk read. */
    public RgbaImage paintForRender(String hash) {
        String key = normalizeHash(hash);
        if (key == null) return null;
        RgbaImage image = findImage(key, true, null);
        if (image == null) renderPaints.add(key);
        return image;
    }

    /** Prioritize already demanded images which change clipped panels when they arrive. */
    public void prioritizePaintForRender(String hash) {
        String key = normalizeHash(hash);
        if (key != null && renderPaints.contains(key)) geometryPaints.add(key);
    }

    /** Decals use the sticker channel even on carriages without a world chunk entry. */
    public RgbaImage stickerForRender(String hash) {
        String key = normalizeHash(hash);
        if (key == null) return null;
        RgbaImage image = findImage(key, true, null);
        if (image == null) renderStickers.add(key);
        return image;
    }

    /**
     * Render-thread lookup. Return decoded pixels immediately or schedule one background
     * decode, including when the compressed bytes are already in RAM.
     */
    public RgbaImage rgbaForHashNonBlocking(String hash, Consumer<String> onDiskMiss) {
        return findImage(normalizeHash(hash), true, onDiskMiss);
    }

    private RgbaImage findImage(String key, boolean async, Consumer<String> onDiskMiss) {
        if (key == null) return null;
        synchronized (decodedImageLock) {
            RgbaImage cached = decodedImages.get(key);
            if (cached != null) return cached;
        }
        if (negativeImageHashes.contains(key)) return null;
        if (async) {
            if (!incomingAssets.containsKey(key)) scheduleBackgroundLoad(key, true, onDiskMiss);
            return null;
        }
        byte[] raw = cachedBytes(key);
        return raw == null ? null : decodeAndCacheImageIfAbsent(key, raw);
    }

    private void scheduleBackgroundLoad(String key, boolean image, Consumer<String> onDiskMiss) {
        byte[] compressed;
        synchronized (blobCacheLock) {
            compressed = rawBlobCache.get(key);
        }
        if (compressed == null && (knownMissingDiskHashes.contains(key) || unusableDiskHashes.contains(key))) {
            if (onDiskMiss != null) onDiskMiss.accept(key);
            return;
        }
        Set<String> loading = image ? loadingImages : loadingMeshes;
        if (!loading.add(key)) return;
        long session = sessionId;
        ON_DEMAND_DISK_POOL.submit(() -> {
            boolean missing = false;
            try {
                byte[] bytes = compressed != null ? compressed : cachedBytes(key);
                if (bytes == null) {
                    missing = true;
                } else if (image ? decodeAndCacheImageIfAbsent(key, bytes) != null
                                 : decodeAndCacheMeshIfAbsent(key, bytes) != null) {
                    publish(key);
                }
            } finally {
                loading.remove(key);
            }
            if (missing && onDiskMiss != null && sessionId == session) onDiskMiss.accept(key);
        });
    }

    private RgbaImage decodeAndCacheImageIfAbsent(String key, byte[] raw) {
        synchronized (decodedImageLock) {
            RgbaImage cached = decodedImages.get(key);
            if (cached != null) {
                return cached;
            }
        }
        if (negativeImageHashes.contains(key)) {
            return null;
        }
        if (isGzipMagic(raw)) {
            negativeImageHashes.add(key);
            return null;
        }
        ImageReader reader = null;
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(raw))) {
            if (iis == null) {
                negativeImageHashes.add(key);
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                negativeImageHashes.add(key);
                return null;
            }
            reader = readers.next();
            reader.setInput(iis, true, true);
            int w = reader.getWidth(0);
            int h = reader.getHeight(0);
            if (w <= 0 || h <= 0 || w > MAX_DECODED_IMAGE_DIM || h > MAX_DECODED_IMAGE_DIM
                    || (long) w * (long) h > (long) MAX_DECODED_IMAGE_DIM * MAX_DECODED_IMAGE_DIM) {
                negativeImageHashes.add(key);
                return null;
            }
            BufferedImage img = reader.read(0);
            if (img == null) {
                negativeImageHashes.add(key);
                return null;
            }
            int imgW = img.getWidth();
            int imgH = img.getHeight();
            if (imgW <= 0 || imgH <= 0 || imgW > MAX_DECODED_IMAGE_DIM || imgH > MAX_DECODED_IMAGE_DIM
                    || (long) imgW * (long) imgH > (long) MAX_DECODED_IMAGE_DIM * MAX_DECODED_IMAGE_DIM) {
                negativeImageHashes.add(key);
                return null;
            }
            RgbaImage decoded = new RgbaImage(imgW, imgH, readRgba(img), generation());
            synchronized (decodedImageLock) {
                RgbaImage existing = decodedImages.putIfAbsent(key, decoded);
                if (existing != null) return existing;
            }
            return decoded;
        } catch (Throwable ignored) {
            negativeImageHashes.add(key);
            return null;
        } finally {
            if (reader != null) {
                reader.dispose();
            }
        }
    }

    public RgbaImage rgbaForHashOrRequest(String hash) {
        RgbaImage img = rgbaForHash(hash);
        if (img == null) {
            String key = normalizeHash(hash);
            if (key != null && !negativeImageHashes.contains(key)) {
                requestMissing(key, clockMs.getAsLong());
            }
        }
        return img;
    }

    public WorkbenchMeshData meshForHashOrRequest(String hash) {
        WorkbenchMeshData mesh = meshForHash(hash);
        if (mesh.isEmpty()) {
            String key = normalizeHash(hash);
            if (key != null && !negativeMeshHashes.contains(key)) {
                requestMissing(key, clockMs.getAsLong());
            }
        }
        return mesh;
    }

    /** Resolves a cached {@link WorkbenchMeshData} by SHA-256 hash or {@code builtin:cube}. */
    public WorkbenchMeshData meshForHash(String hash) {
        return findMesh(hash, false, null);
    }

    /** Compressed RAM hits still need background decompression. */
    public WorkbenchMeshData meshForHashNonBlocking(String hash, Consumer<String> onDiskMiss) {
        return findMesh(hash, true, onDiskMiss);
    }

    private WorkbenchMeshData findMesh(String hash, boolean async, Consumer<String> onDiskMiss) {
        if (WorkbenchModels.Node.BUILTIN_CUBE_HASH.equals(hash)) return WorkbenchMeshData.BUILTIN_CUBE;
        String key = normalizeHash(hash);
        if (key == null) return WorkbenchMeshData.EMPTY;
        synchronized (decodedMeshLock) {
            WorkbenchMeshData cached = decodedMeshes.get(key);
            if (cached != null) return cached;
        }
        if (negativeMeshHashes.contains(key)) return WorkbenchMeshData.EMPTY;
        if (async) {
            scheduleBackgroundLoad(key, false, onDiskMiss);
            return WorkbenchMeshData.EMPTY;
        }
        byte[] raw = cachedBytes(key);
        WorkbenchMeshData decoded = raw == null ? null : decodeAndCacheMeshIfAbsent(key, raw);
        return decoded != null ? decoded : WorkbenchMeshData.EMPTY;
    }

    private WorkbenchMeshData decodeAndCacheMeshIfAbsent(String key, byte[] raw) {
        synchronized (decodedMeshLock) {
            WorkbenchMeshData cached = decodedMeshes.get(key);
            if (cached != null) {
                return cached;
            }
        }
        if (negativeMeshHashes.contains(key)) {
            return null;
        }
        if (!isGzipMagic(raw)) {
            negativeMeshHashes.add(key);
            return null;
        }
        try {
            WorkbenchMeshData decoded = WorkbenchMeshData.decodeGzip(raw);
            if (decoded == null || decoded.isEmpty()) {
                negativeMeshHashes.add(key);
                return null;
            }
            synchronized (decodedMeshLock) {
                WorkbenchMeshData existing = decodedMeshes.putIfAbsent(key, decoded);
                if (existing != null) return existing;
            }
            return decoded;
        } catch (IOException ignored) {
            negativeMeshHashes.add(key);
            return null;
        }
    }

    private boolean isLoading(String key) {
        return loadingImages.contains(key) || loadingMeshes.contains(key) || incomingAssets.containsKey(key);
    }

    public boolean isDiskLoadInFlight(String hash) {
        String key = normalizeHash(hash);
        return key != null && isLoading(key);
    }

    // ---- S2C Chunked Download Reassembly (ModelWorkbenchAssetChunkS2CPacket) ----

    /**
     * Ingests one S2C download chunk. On final chunk completion, verifies SHA-256 digest, persists
     * append-only to disk, caches in memory, and returns the verified byte array (or {@code null}
     * while still incomplete or if validation fails).
     */
    public byte[] acceptDownloadChunk(String hash, int idx, int total, byte[] chunk) {
        return acceptDownloadChunk(null, hash, idx, total, chunk, true);
    }

    public byte[] acceptDownloadChunk(
            AssetKind kind, String hash, int idx, int total, byte[] chunk, boolean persistToDisk) {
        String key = normalizeHash(hash);
        if (key == null || total <= 0 || total > MAX_DOWNLOAD_CHUNKS || idx < 0 || idx >= total) {
            return null;
        }
        if (chunk == null || chunk.length == 0 || chunk.length > MAX_DOWNLOAD_CHUNK_WIRE_BYTES) {
            return null;
        }
        int maxTotalBytes = kind != null ? kind.maxBytes() : CustomAssetLifecyclePolicy.MAX_WORKBENCH_BLOB_BYTES;

        if (total == 1) {
            if (chunk.length > maxTotalBytes) {
                return null;
            }
            AssetKind resolved = kind != null ? kind : inferWorkbenchOrGenericKind(chunk);
            return putBlob(resolved, key, chunk, persistToDisk) ? chunk.clone() : null;
        }

        long nowMs = clockMs.getAsLong();
        byte[] assembled = null;
        synchronized (downloadLock) {
            DownloadAssembly asm = downloadStaging.get(key);
            if (asm == null) {
                asm = new DownloadAssembly(total, maxTotalBytes, nowMs);
                downloadStaging.put(key, asm);
            } else if (asm.totalChunks != total || asm.maxTotalBytes != maxTotalBytes) {
                downloadStaging.remove(key);
                return null;
            }
            asm.lastTouchedMs = nowMs;
            if (asm.parts[idx] == null) {
                long nextAccum = asm.accumulatedBytes + chunk.length;
                if (nextAccum > asm.maxTotalBytes) {
                    downloadStaging.remove(key);
                    return null;
                }
                asm.parts[idx] = chunk.clone();
                asm.received++;
                asm.accumulatedBytes = nextAccum;
            }
            if (asm.received >= asm.totalChunks) {
                downloadStaging.remove(key);
                int totalLen = 0;
                for (byte[] p : asm.parts) {
                    if (p == null) {
                        return null;
                    }
                    totalLen += p.length;
                }
                if (totalLen <= 0 || totalLen > asm.maxTotalBytes) {
                    return null;
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream(totalLen);
                for (byte[] p : asm.parts) {
                    baos.writeBytes(p);
                }
                assembled = baos.toByteArray();
            } else if (downloadStaging.size() > 64) {
                downloadStaging.entrySet().removeIf(e -> nowMs - e.getValue().lastTouchedMs >= DOWNLOAD_IDLE_EXPIRE_MS);
            }
        }
        if (assembled == null) {
            return null;
        }
        AssetKind resolved = kind != null ? kind : inferWorkbenchOrGenericKind(assembled);
        return putBlob(resolved, key, assembled, persistToDisk) ? assembled : null;
    }

    public int pendingDownloadCount() {
        synchronized (downloadLock) {
            return downloadStaging.size();
        }
    }

    // ---- Exponential-Backoff Missing Blob Request Queues (BlobRequestQueue) ----

    public void requestMissing(String hash) {
        requestMissing(hash, clockMs.getAsLong());
    }

    public void requestMissing(String hash, long nowMs) {
        String key = normalizeHash(hash);
        if (key == null || isLoading(key) || hasCachedBlob(key)) {
            return;
        }
        paintRequestQueue.markMissing(key);
    }

    public void requestMissingAll(Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) {
            return;
        }
        long now = clockMs.getAsLong();
        for (String h : hashes) {
            requestMissing(h, now);
        }
    }

    public List<String> drainPendingRequests(int maxPerTick) {
        return drainPendingRequests(clockMs.getAsLong(), maxPerTick);
    }

    /**
     * Drains new paint requests. Only renewed render demand can retry them.
     */
    public List<String> drainPendingRequests(long nowMs, int maxPerTick) {
        return paintRequestQueue.pollDue(nowMs, paintRequestQueue.paintSlots(nowMs, maxPerTick), this::hasCachedBlob);
    }

    public void requestMissingSticker(String hash) {
        String key = normalizeHash(hash);
        if (key == null || isLoading(key) || hasCachedBlob(key)) {
            return;
        }
        stickerRequestQueue.requestSticker(key, clockMs.getAsLong());
    }

    /** The last referencing chunk is gone. Keep in-flight replies, retry timers and persistent files. */
    public void cancelQueuedSticker(String hash) {
        String key = normalizeHash(hash);
        if (key == null) return;
        renderStickers.remove(key);
        stickerRequestQueue.cancelQueued(key);
    }

    public List<String> drainPendingStickerRequests(int maxPerTick) {
        return drainPendingStickerRequests(clockMs.getAsLong(), maxPerTick);
    }

    public List<String> drainPendingStickerRequests(long nowMs, int maxPerTick) {
        for (String key : renderStickers) {
            if (loadingImages.contains(key) || incomingAssets.containsKey(key)) continue;
            renderStickers.remove(key);
            if (!knownMissingDiskHashes.contains(key) && !unusableDiskHashes.contains(key)) continue;
            assetRequestQueue.onReceived(key);
            stickerRequestQueue.requestSticker(key, nowMs);
        }
        return stickerRequestQueue.pollSticker(nowMs, maxPerTick,
                hash -> incomingAssets.containsKey(hash) || hasCachedBlob(hash));
    }

    public void requestMissingAsset(String hash) {
        String key = normalizeHash(hash);
        if (key == null || isLoading(key) || hasCachedBlob(key)) {
            return;
        }
        assetRequestQueue.markMissing(key);
    }

    public List<String> drainPendingAssetRequests(int maxPerTick) {
        return drainPendingAssetRequests(clockMs.getAsLong(), maxPerTick);
    }

    public List<String> drainPendingAssetRequests(long nowMs, int maxPerTick) {
        return assetRequestQueue.pollDue(nowMs, maxPerTick, this::hasCachedBlob);
    }

    /**
     * Direct single-asset cooldown check for ModelWorkbench / generic lazy requests:
     * returns {@code true} ONLY when {@code hash} is valid, absent locally, and past
     * {@value #REQUEST_COOLDOWN_MS} ms since the last request.
     */
    public boolean tryBeginAssetRequest(String hash) {
        return tryBeginAssetRequest(hash, clockMs.getAsLong());
    }

    public boolean tryBeginAssetRequest(String hash, long nowMs) {
        String key = normalizeHash(hash);
        if (key == null || hasCachedBlob(key)) {
            return false;
        }
        Long lastReq = pendingRequests.get(key);
        if (lastReq != null && nowMs - lastReq < REQUEST_COOLDOWN_MS) {
            return false;
        }
        pendingRequests.put(key, nowMs);
        return true;
    }

    /**
     * Handles {@code PAINT_MISSING_S2C}: drops reported hashes from {@code serverKnownHashes}
     * (never deleting local disk files!) and, when {@code requestRecovery} is true, returns any
     * locally verified paint PNG copies ready to send back via {@code PAINT_RESTORE_C2S}.
     */
    public Map<String, byte[]> onServerReportedMissingPaint(Collection<String> missingHashes) {
        return onServerReportedMissingPaint(missingHashes, true);
    }

    public Map<String, byte[]> onServerReportedMissingPaint(
            Collection<String> missingHashes, boolean requestRecovery) {
        if (missingHashes == null || missingHashes.isEmpty()) {
            return Map.of();
        }
        Map<String, byte[]> toRestore = null;
        for (String h : missingHashes) {
            String key = normalizeHash(h);
            if (key == null) {
                continue;
            }
            serverKnownHashes.remove(key);
            paintRequestQueue.unavailable(key, clockMs.getAsLong());
            if (requestRecovery) {
                byte[] verified = getVerifiedPaintBlob(key);
                if (verified != null && verified.length > 0) {
                    if (toRestore == null) {
                        toRestore = new LinkedHashMap<>();
                    }
                    toRestore.put(key, verified);
                }
            }
        }
        return toRestore == null ? Map.of() : Collections.unmodifiableMap(toRestore);
    }

    /** Apply the reply on the play thread before dispatching the optional cache lookup. */
    public void pauseMissingSticker(String hash) {
        stickerRequestQueue.unavailable(normalizeHash(hash), clockMs.getAsLong());
    }

    public Optional<byte[]> onServerReportedMissingSticker(String hash) {
        pauseMissingSticker(hash);
        byte[] verified = getVerifiedStickerBlob(hash);
        return verified != null && verified.length > 0 ? Optional.of(verified) : Optional.empty();
    }

    // ---- Server Manifest & Delta Sync (Dir #3: ZERO Disk Eviction!) ----

    public enum LoginAction { WAIT, REQUEST_MANIFEST, READY }

    /**
     * Use the play connection itself as the identity. A player UUID or a server address
     * can be identical across a disconnect. No logout event is required to reset.
     */
    public void observeConnection(Object connection) {
        if (playConnection == connection) return;
        if (playConnection != null) onServerDisconnect();
        playConnection = connection;
    }

    public boolean isCurrentConnection(Object connection) {
        return playConnection == connection;
    }

    public LoginAction tickPaintLogin(Object connection) {
        observeConnection(connection);
        if (connection == null || ++connectedTicks < 20) return LoginAction.WAIT;
        if (manifestReceived) return LoginAction.READY;
        // Retry a missed login message. Keep ordinary on-demand requests available
        // if a peer does not support requesting a manifest.
        if ((connectedTicks - 20) % 100 == 0) return LoginAction.REQUEST_MANIFEST;
        return LoginAction.READY;
    }

    public void applyManifest(Collection<String> serverHashes, List<PaintPresetEntry> presets) {
        applyManifest(serverManifestVersion + 1L, serverHashes, presets);
    }

    /** Stage metadata only. The first connected client tick starts the cache comparison. */
    public void applyManifest(
            long manifestVersion, Collection<String> serverHashes, List<PaintPresetEntry> presets) {
        if (manifestVersion < serverManifestVersion) return;
        resetPaintSync();
        manifestReceived = true;
        serverManifestVersion = manifestVersion;
        pendingPaintAck = manifestVersion;
        Set<String> previous = Set.copyOf(serverKnownHashes);
        serverKnownHashes.clear();
        // Check presets before the rest of the world, including unrendered cells.
        updatePresets(true, presets, null);
        stagePaintHashes(serverHashes);
        for (String key : previous) {
            if (!pendingPaintChecks.contains(key)) paintRequestQueue.onReceived(key);
        }
        publishPresets();
    }

    private void stagePaintHashes(Collection<String> hashes) {
        if (hashes == null) return;
        for (String hash : hashes) {
            String key = normalizeHash(hash);
            if (key == null) continue;
            serverKnownHashes.add(key);
            pendingPaintChecks.add(key);
            paintRequestQueue.availableAgain(key);
            // The renderer may have requested an unclassified asset before its manifest page arrived.
            assetRequestQueue.onReceived(key);
        }
    }

    private void resetPaintSync() {
        if (paintCheck != null) paintCheck.cancel(false);
        paintCheck = null;
        pendingPaintChecks.clear();
        pendingPaintAck = -1L;
    }

    /** A nonnegative version denotes the one login ACK. Subsequent requests use the batch packet. */
    public record PaintRequest(long ackVersion, List<String> hashes) {}

    public Optional<PaintRequest> pollPaintSync(boolean connected, int limit) {
        if (!connected || limit <= 0) return Optional.empty();
        // Throttle this login's downloads without waiting for writes from an old connection.
        if (paintWriteSession == sessionId && !paintWrites.isDone()) return Optional.empty();
        int max = Math.min(limit, DEFAULT_MAX_BATCH_REQUEST);
        if (advancePaintChecks() && pendingPaintAck >= 0) {
            long version = pendingPaintAck;
            pendingPaintAck = -1L;
            long now = clockMs.getAsLong();
            List<String> missing = paintRequestQueue.pollDue(now, paintRequestQueue.paintSlots(now, max),
                    this::hasCachedBlob, serverKnownHashes::contains);
            return Optional.of(new PaintRequest(version, missing));
        }
        // Rendered paints may be absent from the login snapshot. Use a normal paint
        // request for them, since the server filters the ACK against that snapshot.
        List<String> due = drainRenderPaints(max);
        if (due.isEmpty()) due = drainPendingRequests(max);
        return due.isEmpty() ? Optional.empty() : Optional.of(new PaintRequest(-1L, due));
    }

    private List<String> drainRenderPaints(int limit) {
        if (renderPaints.isEmpty()) return List.of();
        long now = clockMs.getAsLong();
        limit = paintRequestQueue.paintSlots(now, limit);
        if (limit <= 0) return List.of();
        List<String> due = new ArrayList<>(limit);
        if (!geometryPaints.isEmpty()) drainPaints(geometryPaints, due, limit, now);
        if (due.size() < limit) drainPaints(renderPaints, due, limit, now);
        return List.copyOf(due);
    }

    private void drainPaints(Set<String> pending, List<String> due, int limit, long now) {
        for (String key : pending) {
            if (loadingImages.contains(key) || incomingAssets.containsKey(key)) continue;
            geometryPaints.remove(key);
            if (!renderPaints.remove(key)) continue;
            if (!knownMissingDiskHashes.contains(key) && !unusableDiskHashes.contains(key)) continue;
            assetRequestQueue.onReceived(key);
            if (paintRequestQueue.claimMissing(key, now)) due.add(key);
            if (due.size() == limit) break;
        }
    }

    private boolean advancePaintChecks() {
        boolean completed = false;
        if (paintCheck != null) {
            if (!paintCheck.isDone()) return false;
            for (var entry : paintCheck.getNow(Map.of()).entrySet()) {
                String key = entry.getKey();
                if (!pendingPaintChecks.remove(key)) continue;
                if (entry.getValue()) {
                    knownMissingDiskHashes.remove(key);
                    unusableDiskHashes.remove(key);
                    knownPresentDiskHashes.add(key);
                    paintRequestQueue.onReceived(key);
                } else {
                    // A push or a render-triggered download may have won the race.
                    synchronized (blobCacheLock) {
                        if (rawBlobCache.containsKey(key)) continue;
                    }
                    knownPresentDiskHashes.remove(key);
                    knownMissingDiskHashes.add(key);
                    indexedPaintHashes.remove(key);
                    paintRequestQueue.markMissing(key);
                }
            }
            paintCheck = null;
            completed = true;
        }
        if (pendingPaintChecks.isEmpty()) return true;
        List<String> batch = pendingPaintChecks.stream().limit(PAINT_CHECK_BATCH).toList();
        CachePaths paths = cachePaths;
        paintCheck = CompletableFuture.supplyAsync(() -> {
            Map<String, Boolean> results = new LinkedHashMap<>();
            for (String key : batch) {
                try {
                    results.put(key, hasPaintBytes(paths, key));
                } catch (RuntimeException unavailable) {
                    results.put(key, false);
                }
            }
            return results;
        }, ON_DEMAND_DISK_POOL);
        return completed;
    }

    // A matching digest verifies the server bytes without decoding every PNG into the render LRU.
    // An index entry alone cannot prove that a file still exists or has not been damaged.
    private static boolean hasPaintBytes(CachePaths paths, String key) {
        int limit = CustomAssetLifecyclePolicy.MAX_PAINT_PNG_BYTES;
        return readAndVerifyFile(safeResolve(paths.paintDir(), "blobs", key + ".png"), key, limit) != null
                || readAndVerifyFile(safeResolve(paths.stickerDir(), null, key + ".png"), key, limit) != null
                || readAndVerifyFile(safeResolve(paths.workbenchDir(), null, key + ".bin"), key, limit) != null
                || readAndVerifyFile(safeResolve(paths.legacyShardedDir(), key.substring(0, 2), key + ".blob"), key, limit) != null;
    }

    public void applyManifestDelta(
            Collection<String> added,
            Collection<String> removed,
            List<PaintPresetEntry> upserted,
            Collection<String> removedPresetIds) {
        applyManifestDelta(serverManifestVersion + 1L, added, removed, upserted, removedPresetIds);
    }

    /** Alias matching {@code FreePaintClientController.onManifestDelta} naming. */
    public void onManifestDelta(
            long manifestVersion,
            Collection<String> addedHashes,
            Collection<String> removedHashes,
            List<PaintPresetEntry> upsertedPresets,
            Collection<String> removedPresetIds) {
        applyManifestDelta(manifestVersion, addedHashes, removedHashes, upsertedPresets, removedPresetIds);
    }

    /**
     * Applies an event-driven server manifest delta.
     *
     * Removed hashes leave the server manifest and pending downloads. Persistent client disk caches
     * ({@code hexie_cache/paints/}, {@code hexie_workbench_cache/}, {@code hexie_cache/stickers/})
     * are strictly append-only and NEVER evicted or deleted here!
     */
    public void applyManifestDelta(
            long manifestVersion,
            Collection<String> added,
            Collection<String> removed,
            List<PaintPresetEntry> upserted,
            Collection<String> removedPresetIds) {
        // A large login manifest arrives as a full snapshot and same-version delta pages.
        if (manifestVersion < serverManifestVersion) return;
        serverManifestVersion = manifestVersion;
        stagePaintHashes(added);
        // A server eviction cancels requests but leaves local files available for recovery.
        if (removed != null) {
            for (String hash : removed) {
                String key = normalizeHash(hash);
                if (key == null) continue;
                serverKnownHashes.remove(key);
                pendingPaintChecks.remove(key);
                paintRequestQueue.onReceived(key);
            }
        }
        if (updatePresets(false, upserted, removedPresetIds)) publishPresets();
    }

    private boolean updatePresets(boolean replace, List<PaintPresetEntry> upserted, Collection<String> removedIds) {
        boolean changed = replace;
        synchronized (presetsLock) {
            if (replace) savedPresets.clear();
            if (removedIds != null) {
                for (String id : removedIds) {
                    if (id != null && savedPresets.remove(id.trim()) != null) changed = true;
                }
            }
            if (upserted != null) {
                for (PaintPresetEntry preset : upserted) {
                    if (preset == null || preset.id().isEmpty()) continue;
                    savedPresets.put(preset.id(), preset);
                    changed = true;
                    for (String hash : preset.allReferencedHashes()) {
                        String key = normalizeHash(hash);
                        if (key != null) pendingPaintChecks.add(key);
                    }
                }
            }
        }
        return changed;
    }

    private void publishPresets() {
        presetRevision.incrementAndGet();
        notifyPresetListeners();
    }

    public void enqueuePaintRecovery(Collection<String> hashes) {
        for (String hash : hashes) {
            String key = normalizeHash(hash);
            if (key != null) recoveryChecks.add(key);
        }
    }

    /** Disk reads are independent of the client tick. Reset discards the old connection's results. */
    public Map<String, byte[]> pollPaintRecovery() {
        Map<String, byte[]> ready = Map.of();
        if (recoveryRead != null) {
            if (!recoveryRead.isDone()) return ready;
            ready = recoveryRead.getNow(Map.of());
            recoveryRead = null;
        }
        if (!recoveryChecks.isEmpty()) {
            List<String> batch = recoveryChecks.stream().limit(2).toList();
            recoveryChecks.removeAll(batch);
            recoveryRead = CompletableFuture.supplyAsync(() -> collectVerifiedPaintBlobs(batch), ON_DEMAND_DISK_POOL)
                    .exceptionally(error -> Map.of());
        }
        return ready;
    }

    /** Keep the connection's request order while decoding and persisting paint batches off-tick. */
    public void enqueuePaintBatch(Map<String, byte[]> blobs) {
        if (blobs == null || blobs.isEmpty()) return;
        long session = sessionId;
        Map<String, byte[]> batch = new LinkedHashMap<>();
        blobs.forEach((hash, bytes) -> {
            String key = normalizeHash(hash);
            if (key == null || bytes == null || bytes.length > AssetKind.PAINT_PNG.maxBytes()) return;
            pendingPaintChecks.remove(key);
            // Process server metadata in packet order. A later eviction must win over a slow decode.
            serverKnownHashes.add(key);
            batch.put(key, bytes.clone());
        });
        paintWriteSession = session;
        paintWrites = paintWrites.handleAsync((ignored, failure) -> {
            // Complete one packet in memory first. Interleaving each PNG with a durable
            // write used to invalidate the same cut-out panels on successive render frames.
            List<String> staged = new ArrayList<>(batch.size());
            List<String> verified = new ArrayList<>(batch.size());
            try {
                for (var entry : batch.entrySet()) {
                    if (session != sessionId) break;
                    String key = entry.getKey();
                    if (putBlob(AssetKind.PAINT_PNG, key, entry.getValue(), false, staged)) {
                        verified.add(key);
                    } else if (session == sessionId) {
                        paintRequestQueue.interrupted(key, clockMs.getAsLong());
                    }
                }
            } finally {
                if (session == sessionId && !staged.isEmpty()) publishPaintBatch(staged);
            }
            boolean changed = false;
            for (String key : verified) {
                if (session != sessionId || paintDiskStore == null) break;
                changed |= persistPaintBlob(key, batch.get(key));
            }
            if (changed) scheduleIndexFlush();
            return null;
        }, ON_DEMAND_DISK_POOL);
    }

    /** Publish validated pixels immediately. Serialize durable writes off the play thread. */
    public int onPaintBatchReceived(Map<String, byte[]> blobs) {
        if (blobs == null || blobs.isEmpty()) {
            return 0;
        }
        int stored = 0;
        Map<String, byte[]> writes = new LinkedHashMap<>();
        for (var e : blobs.entrySet()) {
            String key = normalizeHash(e.getKey());
            if (key == null) {
                continue;
            }
            byte[] bytes = e.getValue();
            if (putBlob(AssetKind.PAINT_PNG, key, bytes, false)) {
                if (paintDiskStore != null) writes.put(key, bytes.clone());
                pendingPaintChecks.remove(key);
                serverKnownHashes.add(key);
                stored++;
            } else {
                paintRequestQueue.markMissing(key);
            }
        }
        if (!writes.isEmpty()) {
            paintWriteSession = sessionId;
            paintWrites = paintWrites.handleAsync((ignored, previousFailure) -> {
                boolean indexChanged = false;
                for (var entry : writes.entrySet()) {
                    indexChanged |= persistPaintBlob(entry.getKey(), entry.getValue());
                }
                if (indexChanged) scheduleIndexFlush();
                return null;
            }, ON_DEMAND_DISK_POOL);
        }
        return stored;
    }

    public boolean paintWritesPending() {
        return !paintWrites.isDone() || pendingIndexChanges.get() != 0;
    }

    public void onDownloadInterrupted(String hash) {
        String key = normalizeHash(hash);
        if (key == null) return;
        // Generic blobs already have a backoff timer. A sticker also needs to re-enter the ready set.
        stickerRequestQueue.interrupted(key, clockMs.getAsLong());
    }

    public void onDownloadProgress(String hash) {
        String key = normalizeHash(hash);
        if (key == null) return;
        long now = clockMs.getAsLong();
        stickerRequestQueue.progress(key, now);
        assetRequestQueue.progress(key, now);
    }

    public void enqueueStickerImage(String hash, byte[] pngBytes) {
        if (pngBytes != null && pngBytes.length <= AssetKind.STICKER_PNG.maxBytes()) {
            enqueueDownload(hash, pngBytes.clone(), true);
        }
    }

    /** Takes ownership of the assembler's private copy. Preserve the original sticker request's type. */
    public void enqueueDownload(String hash, byte[] bytes) {
        enqueueDownload(hash, bytes, stickerRequestQueue.requested(normalizeHash(hash)));
    }

    private void enqueueDownload(String hash, byte[] bytes, boolean sticker) {
        String key = normalizeHash(hash);
        int max = sticker ? AssetKind.STICKER_PNG.maxBytes() : AssetKind.WORKBENCH_PNG.maxBytes();
        if (key == null || bytes == null || bytes.length == 0 || bytes.length > max) return;
        if (incomingAssets.putIfAbsent(key, bytes) != null) return;
        ON_DEMAND_DISK_POOL.execute(() -> {
            boolean stored = false;
            try {
                if (incomingAssets.get(key) == bytes) {
                    stored = putBlob(sticker ? AssetKind.STICKER_PNG : inferKind(bytes), key, bytes, true);
                }
            } finally {
                if (incomingAssets.remove(key, bytes) && !stored && sticker) onDownloadInterrupted(key);
            }
        });
    }

    public boolean onStickerImageReceived(String hash, byte[] pngBytes) {
        String key = normalizeHash(hash);
        if (key == null) {
            return false;
        }
        if (putBlob(AssetKind.STICKER_PNG, key, pngBytes, true)) {
            stickerRequestQueue.onReceived(key);
            return true;
        }
        stickerRequestQueue.markMissing(key);
        return false;
    }

    public boolean serverKnowsHash(String hash) {
        String key = normalizeHash(hash);
        return key != null && serverKnownHashes.contains(key);
    }

    public void markServerKnowsHash(String hash) {
        String key = normalizeHash(hash);
        if (key != null) {
            serverKnownHashes.add(key);
        }
    }

    public Set<String> serverKnownHashes() {
        return Set.copyOf(serverKnownHashes);
    }

    public Map<String, byte[]> collectMissingBlobsForUpload(Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) {
            return Map.of();
        }
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (String h : hashes) {
            String key = normalizeHash(h);
            if (key == null || serverKnownHashes.contains(key) || out.containsKey(key)) {
                continue;
            }
            byte[] data = rawBlob(key);
            if (data != null && data.length > 0) {
                out.put(key, data);
            }
        }
        return out;
    }

    /**
     * Collects all locally verified paint PNG blobs for {@code hashes} regardless of {@code serverKnownHashes},
     * allowing apply/preset-save operations to heal missing server files immediately.
     */
    public Map<String, byte[]> collectVerifiedPaintBlobs(Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) {
            return Map.of();
        }
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (String h : hashes) {
            String key = normalizeHash(h);
            if (key == null || out.containsKey(key)) {
                continue;
            }
            byte[] data = getVerifiedPaintBlob(key);
            if (data != null && data.length > 0) {
                out.put(key, data);
            }
        }
        return out;
    }

    // ---- Saved Presets & Active Brush Stamps ----

    public List<PaintPresetEntry> savedPresets() {
        synchronized (presetsLock) {
            List<PaintPresetEntry> list = new ArrayList<>(savedPresets.values());
            list.sort(Comparator.comparingLong(PaintPresetEntry::updatedAtEpochMs).reversed()
                    .thenComparing(PaintPresetEntry::name));
            return List.copyOf(list);
        }
    }

    public List<PaintPresetEntry> savedPanelPresets() {
        return savedPresets().stream().filter(PaintPresetEntry::isFlatPanel).toList();
    }

    public List<PaintPresetEntry> savedRoofPresets() {
        return savedPresets().stream().filter(PaintPresetEntry::isRoof).toList();
    }

    public List<PaintPresetEntry> savedOmniPresets() {
        return savedPresets().stream().filter(PaintPresetEntry::isOmni).toList();
    }

    public void addPresetChangeListener(Runnable listener) {
        if (listener != null) {
            presetListeners.add(listener);
        }
    }

    public void removePresetChangeListener(Runnable listener) {
        if (listener != null) {
            presetListeners.remove(listener);
        }
    }

    public PanelConfig activeStampConfig() {
        return activeStampConfig;
    }

    public void setActiveStampConfig(PanelConfig config) {
        this.activeStampConfig = config != null ? config : PanelConfig.DEFAULT;
    }

    public RoofConfig activeRoofStampConfig() {
        return activeRoofStampConfig;
    }

    public void setActiveRoofStampConfig(RoofConfig config) {
        this.activeRoofStampConfig = config != null ? config : RoofConfig.DEFAULT;
    }

    public OmniConfig activeOmniStampConfig() {
        return activeOmniStampConfig;
    }

    public void setActiveOmniStampConfig(OmniConfig config) {
        this.activeOmniStampConfig = config != null ? config : OmniConfig.DEFAULT;
    }

    // ---- Default 25G & Roof Procedural Textures ----

    public void setDefault25GFront(RgbaImage img) {
        this.packDefault25GFront = img;
        publish(null);
    }

    public boolean hasPackDefault25GFront() {
        return packDefault25GFront != null;
    }

    public RgbaImage default25GFront() {
        RgbaImage pack = packDefault25GFront;
        if (pack != null) {
            return pack;
        }
        RgbaImage fallback = fallbackDefault25GFront;
        if (fallback == null) {
            fallback = new RgbaImage(16, 16, argbToRgba(PaintImageCodec.generateDefault25GFrontPixels(16)), 1L);
            fallbackDefault25GFront = fallback;
        }
        return fallback;
    }

    public RgbaImage default25GBack() {
        RgbaImage back = default25GBack;
        if (back == null) {
            back = new RgbaImage(16, 16, argbToRgba(PaintImageCodec.generateDefault25GBackPixels(16)), 1L);
            default25GBack = back;
        }
        return back;
    }

    public RgbaImage defaultRoofSlot(RoofPaintSlot slot) {
        Objects.requireNonNull(slot, "slot");
        synchronized (defaultRoofSlots) {
            return defaultRoofSlots.computeIfAbsent(slot, s ->
                    new RgbaImage(16, 16, argbToRgba(RoofDefaultTextures.generateDefaultPixels(s, 16)), 1L));
        }
    }

    public RgbaImage defaultOmniFace(PaintFace face) {
        PaintFace safe = face != null ? face : PaintFace.FRONT;
        synchronized (defaultOmniFaces) {
            return defaultOmniFaces.computeIfAbsent(safe, f ->
                    new RgbaImage(16, 16, argbToRgba(OmniConfig.generateDefaultPixels(f, 16)), 1L));
        }
    }

    private static byte[] readRgba(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        // For straight-alpha sRGB PNGs the raster returns RGBA band order, even though storage is ABGR.
        // Other color models still need getRGB's conversion (including unpremultiplication).
        if (image.getType() == BufferedImage.TYPE_4BYTE_ABGR && image.getColorModel().getColorSpace().isCS_sRGB()) {
            return (byte[]) image.getRaster().getDataElements(0, 0, width, height, null);
        }
        return argbToRgba(image.getRGB(0, 0, width, height, null, 0, width));
    }

    public static byte[] argbToRgba(int[] argb) {
        Objects.requireNonNull(argb, "argb");
        byte[] rgba = new byte[argb.length * 4];
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i];
            int o = i * 4;
            rgba[o] = (byte) ((c >>> 16) & 0xFF);
            rgba[o + 1] = (byte) ((c >>> 8) & 0xFF);
            rgba[o + 2] = (byte) (c & 0xFF);
            rgba[o + 3] = (byte) ((c >>> 24) & 0xFF);
        }
        return rgba;
    }

    // ---- Append-Only Disk Persistence Helpers (MiniJson index.json, ZERO blob deletion) ----

    private void ensurePaintIndexLoaded() {
        if (paintIndexLoaded) {
            return;
        }
        synchronized (diskConfigLock) {
            if (paintIndexLoaded) {
                return;
            }
            Path paintDir = cachePaths.paintDir();
            if (paintDir != null) {
                loadPaintIndexOnceLocked(paintDir);
                // An asynchronous index read can finish after a manifest or render probe.
                indexedPaintHashes.removeAll(knownMissingDiskHashes);
                indexedPaintHashes.removeAll(unusableDiskHashes);
            }
            paintIndexLoaded = true;
        }
    }

    private void loadPaintIndexOnceLocked(Path paintDir) {
        Path idx = paintDir.resolve("index.json");
        if (Files.isRegularFile(idx)) {
            try {
                String json = Files.readString(idx, StandardCharsets.UTF_8);
                MiniJson.Value parsed = MiniJson.parse(json);
                if (parsed instanceof MiniJson.Arr arr) {
                    for (MiniJson.Value item : arr.items()) {
                        if (item != null && item.isPrimitive()) {
                            String h = normalizeHash(item.asString());
                            if (h != null) {
                                indexedPaintHashes.add(h);
                            }
                        }
                    }
                    return;
                }
            } catch (Exception ignored) {
                // Corrupt or unreadable index.json: rebuild once from blobs directory
            }
        }
        Path blobsDir = paintDir.resolve("blobs");
        if (Files.isDirectory(blobsDir)) {
            boolean foundAny = false;
            try (Stream<Path> stream = Files.list(blobsDir)) {
                for (Path p : (Iterable<Path>) stream::iterator) {
                    if (!Files.isRegularFile(p)) {
                        continue;
                    }
                    String name = p.getFileName().toString();
                    if (name.endsWith(".png")) {
                        String hash = normalizeHash(name.substring(0, name.length() - 4));
                        if (hash != null) {
                            indexedPaintHashes.add(hash);
                            foundAny = true;
                        }
                    }
                }
            } catch (IOException ignored) {
                // Best-effort initial scan
            }
            if (foundAny) {
                persistPaintIndexBestEffort(paintDir);
            }
        }
    }

    // A split response may deliver a series of small batches. Persist PNGs immediately,
    // but share one index replacement across adjacent batches, even during long downloads.
    private void scheduleIndexFlush() {
        if (pendingIndexChanges.getAndIncrement() == 0) queueIndexFlush();
    }

    private void queueIndexFlush() {
        CompletableFuture.delayedExecutor(500, java.util.concurrent.TimeUnit.MILLISECONDS, ON_DEMAND_DISK_POOL)
                .execute(() -> {
                    long changes = pendingIndexChanges.get();
                    try {
                        synchronized (diskConfigLock) {
                            if (paintIndexLoaded) persistPaintIndexBestEffort(cachePaths.paintDir());
                        }
                    } finally {
                        if (pendingIndexChanges.addAndGet(-changes) != 0) queueIndexFlush();
                    }
                });
    }

    private synchronized void persistPaintIndexBestEffort(Path paintDir) {
        if (paintDir == null) {
            return;
        }
        Path idx = paintDir.resolve("index.json");
        Set<String> sorted = new TreeSet<>(indexedPaintHashes);
        StringBuilder sb = new StringBuilder(Math.max(32, sorted.size() * 70));
        sb.append('[');
        int i = 0;
        for (String h : sorted) {
            if (i++ > 0) sb.append(',');
            sb.append('\n').append("  ");
            CustomAssetLifecyclePolicy.appendJsonString(sb, h);
        }
        if (!sorted.isEmpty()) {
            sb.append('\n');
        }
        sb.append("]\n");
        Path tmp = null;
        try {
            Files.createDirectories(paintDir);
            tmp = paintDir.resolve(".tmp-index-" + UUID.randomUUID() + ".json");
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                Files.move(tmp, idx, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, idx, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
            // Best-effort index persistence; blobs remain intact on disk
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // Ignore temp cleanup failure
                }
            }
        }
    }

    /** Persist each PNG separately, but publish the index once for the whole response. */
    private boolean persistPaintBlob(String key, byte[] bytes) {
        ContentAddressedBlobStore ps = paintDiskStore;
        if (ps == null) return false;
        try {
            ensurePaintIndexLoaded();
            if (ps.put(key, bytes) == null) return false;
            knownPresentDiskHashes.add(key);
            return indexedPaintHashes.add(key);
        } catch (IOException ignored) {
            return false; // The validated bytes remain available in RAM.
        }
    }

    private void persistBlobAppendOnly(AssetKind kind, String key, byte[] bytes) {
        CachePaths paths = this.cachePaths;
        if (kind == AssetKind.PAINT_PNG) {
            if (persistPaintBlob(key, bytes)) scheduleIndexFlush();
            return;
        }
        if (kind == AssetKind.STICKER_PNG) {
            ContentAddressedBlobStore ss = stickerDiskStore;
            if (ss != null) {
                try {
                    if (ss.put(key, bytes) != null) knownPresentDiskHashes.add(key);
                } catch (IOException ignored) {
                    // Best-effort disk write; in-memory cache still holds bytes
                }
            }
            return;
        }
        Path target = safeResolve(paths.workbenchDir(), null, key + ".bin");
        if (target != null && writeBlobAppendOnly(target, bytes)) knownPresentDiskHashes.add(key);
    }

    private boolean existsOnDiskNonImageCategory(String key) {
        CachePaths paths = this.cachePaths;
        Path wbPath = safeResolve(paths.workbenchDir(), null, key + ".bin");
        if (wbPath != null && Files.isRegularFile(wbPath)) {
            return true;
        }
        Path legacyPath = safeResolve(paths.legacyShardedDir(), key.substring(0, 2), key + ".blob");
        return legacyPath != null && Files.isRegularFile(legacyPath);
    }

    private byte[] readDiskVerified(String key) {
        if (knownMissingDiskHashes.contains(key)) {
            return null;
        }
        ContentAddressedBlobStore ps = paintDiskStore;
        if (ps != null) {
            byte[] hit = ps.get(key);
            if (hit != null) {
                unusableDiskHashes.remove(key);
                knownPresentDiskHashes.add(key);
                indexedPaintHashes.add(key);
                return hit;
            }
            indexedPaintHashes.remove(key);
        }

        ContentAddressedBlobStore ss = stickerDiskStore;
        if (ss != null) {
            byte[] hit = ss.get(key);
            if (hit != null) {
                unusableDiskHashes.remove(key);
                knownPresentDiskHashes.add(key);
                return hit;
            }
        }

        if (unusableDiskHashes.contains(key)) {
            return null;
        }
        CachePaths paths = this.cachePaths;
        boolean sawDiskFile = false;

        Path wbPath = safeResolve(paths.workbenchDir(), null, key + ".bin");
        if (wbPath != null && Files.isRegularFile(wbPath)) {
            sawDiskFile = true;
            byte[] hit = readAndVerifyFile(wbPath, key, CustomAssetLifecyclePolicy.MAX_WORKBENCH_BLOB_BYTES);
            if (hit != null) {
                unusableDiskHashes.remove(key);
                knownPresentDiskHashes.add(key);
                return hit;
            }
        }

        Path legacyPath = safeResolve(paths.legacyShardedDir(), key.substring(0, 2), key + ".blob");
        if (legacyPath != null && Files.isRegularFile(legacyPath)) {
            sawDiskFile = true;
            byte[] hit = readAndVerifyFile(legacyPath, key, CustomAssetLifecyclePolicy.MAX_WORKBENCH_BLOB_BYTES);
            if (hit != null) {
                unusableDiskHashes.remove(key);
                knownPresentDiskHashes.add(key);
                return hit;
            }
        }

        knownPresentDiskHashes.remove(key);
        if (sawDiskFile) {
            unusableDiskHashes.add(key);
        } else {
            knownMissingDiskHashes.add(key);
        }
        return null;
    }

    /**
     * Reads and verifies SHA-256 of a cached file. Strictly append-only: NEVER deletes disk files.
     */
    private static byte[] readAndVerifyFile(Path path, String expectedKey, int maxBytes) {
        if (path == null || !Files.isRegularFile(path)) {
            return null;
        }
        try {
            long size = Files.size(path);
            if (size <= 0L || size > maxBytes) {
                return null;
            }
            byte[] bytes = Files.readAllBytes(path);
            if (bytes.length > 0 && bytes.length <= maxBytes
                    && AssetHash.ofBytes(bytes).hex().equals(expectedKey)) {
                return bytes;
            }
        } catch (IOException ignored) {
            // Transient lock or unreadable file; fall back to server fetch without deleting file
        }
        return null;
    }

    /**
     * Strictly append-only blob write: skips if target already exists; writes to temp file with
     * {@code CREATE_NEW} and moves atomically WITHOUT {@code REPLACE_EXISTING}.
     */
    private static boolean writeBlobAppendOnly(Path target, byte[] bytes) {
        if (Files.exists(target)) {
            return false;
        }
        Path parent = target.getParent();
        Path tmp = null;
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmpDir = parent != null ? parent : Path.of(".");
            tmp = tmpDir.resolve(".tmp-" + UUID.randomUUID() + ".blob");
            Files.write(tmp, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            if (Files.exists(target)) {
                return false;
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, target);
            }
            return true;
        } catch (FileAlreadyExistsException ignored) {
            // Strictly append-only: immutable digest already materialized concurrently
        } catch (IOException ignored) {
            // Best-effort disk cache write; in-memory cache still holds bytes
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // Ignore temp cleanup failure
                }
            }
        }
        return false;
    }

    private static Path safeResolve(Path root, String subDir, String fileName) {
        if (root == null) {
            return null;
        }
        Path resolved = (subDir == null ? root.resolve(fileName) : root.resolve(subDir).resolve(fileName)).normalize();
        return resolved.startsWith(root) ? resolved : null;
    }

    // ---- Internal Classification & Utility Helpers ----

    private static AssetKind inferKind(byte[] bytes) {
        if (isGzipMagic(bytes)) {
            return AssetKind.WORKBENCH_MESH;
        }
        if (bytes != null && bytes.length <= CustomAssetLifecyclePolicy.MAX_PAINT_PNG_BYTES
                && PaintImageCodec.decodeAndValidate(bytes) != null) {
            return AssetKind.PAINT_PNG;
        }
        if (isPngMagic(bytes) && bytes.length <= CustomAssetLifecyclePolicy.MAX_STICKER_PNG_BYTES) {
            return AssetKind.STICKER_PNG;
        }
        return AssetKind.WORKBENCH_PNG;
    }

    private static AssetKind inferWorkbenchOrGenericKind(byte[] bytes) {
        if (isGzipMagic(bytes)) {
            return AssetKind.WORKBENCH_MESH;
        }
        return AssetKind.WORKBENCH_PNG;
    }

    private static boolean isGzipMagic(byte[] bytes) {
        return bytes != null && bytes.length >= 2
                && (bytes[0] & 0xFF) == 0x1F
                && (bytes[1] & 0xFF) == 0x8B;
    }

    private static boolean isPngMagic(byte[] bytes) {
        return bytes != null && bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 'P'
                && bytes[2] == 'N'
                && bytes[3] == 'G';
    }

    private static String normalizeHash(String hash) {
        if (hash == null || hash.length() != 64) {
            return null;
        }
        String lower = hash.toLowerCase(Locale.ROOT);
        return AssetHash.isValidHex(lower) ? lower : null;
    }

    private void notifyPresetListeners() {
        for (Runnable r : presetListeners) {
            try {
                r.run();
            } catch (Throwable ignored) {
                // Isolate listener exceptions
            }
        }
    }
}
