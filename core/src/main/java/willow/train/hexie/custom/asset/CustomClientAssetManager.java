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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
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
 * caching, S2C chunked download reassembly, rate-limited lazy batch fetching, saved preset catalog,
 * and default 25G/roof procedural textures with ZERO Minecraft/OpenGL/Gson dependencies.
 *
 * <p>Critical architectural invariants (Dir #3 &amp; P1-31):
 * <ul>
 *   <li><strong>Strict Append-Only Client Disk Cache (ZERO Eviction)</strong>:
 *       {@link #applyManifestDelta} / {@link #onManifestDelta} updates ONLY {@code serverKnownHashes}
 *       for {@code removedHashes} and NEVER deletes or evicts any file from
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

    private static final int PREWARM_THREADS = Math.min(6, Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
    private static final AtomicInteger PREWARM_THREAD_SEQ = new AtomicInteger(1);
    private static final ExecutorService DISK_PREWARM_POOL = Executors.newFixedThreadPool(
            PREWARM_THREADS,
            r -> {
                Thread t = new Thread(r, "hexie-custom-asset-prewarm-" + PREWARM_THREAD_SEQ.getAndIncrement());
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });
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
    private final AtomicBoolean diskPrewarmStarted = new AtomicBoolean(false);
    private final Set<String> inFlightDiskLoads = ConcurrentHashMap.newKeySet();
    private final int maxDecodedImagesCapacity;
    private final int maxDecodedMeshesCapacity;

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

    private final BlobRequestQueue paintRequestQueue = new BlobRequestQueue();
    private final BlobRequestQueue stickerRequestQueue = new BlobRequestQueue();
    private final BlobRequestQueue assetRequestQueue = new BlobRequestQueue();
    private final Map<String, Long> pendingRequests = new ConcurrentHashMap<>();

    private final Object downloadLock = new Object();
    private final Map<String, DownloadAssembly> downloadStaging = new HashMap<>();

    private final AtomicLong generation = new AtomicLong(1L);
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
        this.maxDecodedImagesCapacity = maxDecodedImages;
        this.maxDecodedMeshesCapacity = maxDecodedMeshes;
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
            this.inFlightDiskLoads.clear();
            this.diskPrewarmStarted.set(false);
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

    /**
     * Asynchronously scans and prewarms persisted client disk caches ({@code hexie_cache/paints/},
     * {@code hexie_cache/stickers/}, and {@code hexie_workbench_cache/}) on background daemon threads
     * during client startup so cached FreePaint / FreeSticker / ModelWorkbench assets behave like
     * native MC resources with zero main-thread disk I/O or decode stalls.
     */
    public void prewarmFromDiskAsync() {
        CachePaths paths = this.cachePaths;
        if (paths.paintDir() == null && paths.stickerDir() == null && paths.workbenchDir() == null) {
            return;
        }
        if (!diskPrewarmStarted.compareAndSet(false, true)) {
            return;
        }
        DISK_PREWARM_POOL.submit(() -> {
            try {
                prewarmAllDiskCaches(paths);
            } catch (Throwable ignored) {
                // Best-effort startup prewarm; cold fallback handles any remaining files
            }
        });
    }

    private void prewarmAllDiskCaches(CachePaths paths) {
        ensurePaintIndexLoaded();
        int decodedImageBudget = maxDecodedImagesCapacity;
        int decodedMeshBudget = maxDecodedMeshesCapacity;
        AtomicInteger newlyReady = new AtomicInteger(0);

        // Fan out FreePaint, FreeSticker, and ModelWorkbench disk prewarming across worker threads
        // so all cached custom assets finish decoding before the player enters the world.
        Path paintBlobs = paths.paintDir() == null ? null : paths.paintDir().resolve("blobs");
        List<Path> paintFiles = listCacheFilesNewestFirst(paintBlobs, ".png");
        List<Path> stickerFiles = listCacheFilesNewestFirst(paths.stickerDir(), ".png");
        List<Path> wbFiles = listCacheFilesNewestFirst(paths.workbenchDir(), ".bin");

        List<Runnable> jobs = new ArrayList<>();
        if (!paintFiles.isEmpty()) {
            int paintCount = Math.min(paintFiles.size(), decodedImageBudget);
            int workers = Math.min(PREWARM_THREADS, Math.max(1, (paintCount + 15) / 16));
            int chunk = (paintCount + workers - 1) / workers;
            for (int w = 0; w < workers; w++) {
                final int startIdx = w * chunk;
                final int endIdx = Math.min(paintCount, startIdx + chunk);
                if (startIdx >= endIdx) break;
                jobs.add(() -> {
                    for (int i = endIdx - 1; i >= startIdx; i--) {
                        String key = hashFromFilename(paintFiles.get(i), ".png");
                        if (key == null) continue;
                        ContentAddressedBlobStore ps = paintDiskStore;
                        if (ps == null) break;
                        byte[] hit = ps.get(key);
                        if (hit != null) {
                            knownPresentDiskHashes.add(key);
                            knownMissingDiskHashes.remove(key);
                            unusableDiskHashes.remove(key);
                            indexedPaintHashes.add(key);
                            synchronized (blobCacheLock) {
                                rawBlobCache.putIfAbsent(key, hit);
                            }
                            if ((newlyReady.incrementAndGet() & 31) == 0) {
                                generation.incrementAndGet();
                            }
                        }
                    }
                });
            }
        }

        if (!stickerFiles.isEmpty()) {
            jobs.add(() -> {
                for (int i = 0, n = stickerFiles.size(); i < n; i++) {
                    String key = hashFromFilename(stickerFiles.get(i), ".png");
                    if (key == null) continue;
                    ContentAddressedBlobStore ss = stickerDiskStore;
                    if (ss == null) break;
                    byte[] hit = ss.get(key);
                    if (hit != null) {
                        knownPresentDiskHashes.add(key);
                        knownMissingDiskHashes.remove(key);
                        unusableDiskHashes.remove(key);
                        synchronized (blobCacheLock) {
                            rawBlobCache.putIfAbsent(key, hit);
                        }
                        if (i < decodedImageBudget) {
                            decodeAndCacheImageIfAbsent(key, hit);
                        }
                        if ((newlyReady.incrementAndGet() & 31) == 0) {
                            generation.incrementAndGet();
                        }
                    }
                }
            });
        }

        if (!wbFiles.isEmpty()) {
            jobs.add(() -> {
                int wbImagesDecoded = 0;
                int wbMeshesDecoded = 0;
                for (int i = 0, n = wbFiles.size(); i < n; i++) {
                    Path f = wbFiles.get(i);
                    String key = hashFromFilename(f, ".bin");
                    if (key == null) continue;
                    byte[] hit = readAndVerifyFile(f, key, CustomAssetLifecyclePolicy.MAX_WORKBENCH_BLOB_BYTES);
                    if (hit != null) {
                        knownPresentDiskHashes.add(key);
                        knownMissingDiskHashes.remove(key);
                        unusableDiskHashes.remove(key);
                        synchronized (blobCacheLock) {
                            rawBlobCache.putIfAbsent(key, hit);
                        }
                        if (isGzipMagic(hit)) {
                            if (wbMeshesDecoded < decodedMeshBudget && decodeAndCacheMeshIfAbsent(key, hit) != null) {
                                wbMeshesDecoded++;
                            }
                        } else if (wbImagesDecoded < decodedImageBudget && decodeAndCacheImageIfAbsent(key, hit) != null) {
                            wbImagesDecoded++;
                        }
                        if ((newlyReady.incrementAndGet() & 31) == 0) {
                            generation.incrementAndGet();
                        }
                    }
                }
            });
        }

        if (jobs.isEmpty()) return;
        AtomicInteger remaining = new AtomicInteger(jobs.size());
        for (int ji = 1; ji < jobs.size(); ji++) {
            Runnable job = jobs.get(ji);
            DISK_PREWARM_POOL.submit(() -> {
                try {
                    job.run();
                } catch (Throwable ignored) {
                    // Best-effort startup prewarm
                } finally {
                    if (remaining.decrementAndGet() == 0 && newlyReady.get() > 0) {
                        generation.incrementAndGet();
                    }
                }
            });
        }
        try {
            jobs.get(0).run();
        } catch (Throwable ignored) {
            // Best-effort startup prewarm
        } finally {
            if (remaining.decrementAndGet() == 0 && newlyReady.get() > 0) {
                generation.incrementAndGet();
            }
        }
    }

    private static List<Path> listCacheFilesNewestFirst(Path dir, String suffix) {
        if (dir == null || !Files.isDirectory(dir)) {
            return List.of();
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.forEach(p -> {
                String name = p.getFileName() != null ? p.getFileName().toString() : "";
                if (name.endsWith(suffix) && Files.isRegularFile(p)) {
                    files.add(p);
                }
            });
        } catch (IOException ignored) {
            return List.of();
        }
        if (files.size() > 1) {
            files.sort((a, b) -> {
                try {
                    return Files.getLastModifiedTime(b).compareTo(Files.getLastModifiedTime(a));
                } catch (IOException ignored) {
                    return 0;
                }
            });
        }
        return files;
    }

    private static String hashFromFilename(Path path, String suffix) {
        Path fn = path.getFileName();
        if (fn == null) return null;
        String name = fn.toString();
        if (name.length() != 64 + suffix.length() || !name.endsWith(suffix)) {
            return null;
        }
        return normalizeHash(name.substring(0, 64));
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
        generation.incrementAndGet();
    }

    /**
     * Server disconnect hook ({@code ClientPlayerNetworkEvent.LoggingOut}):
     * clears ONLY per-session manifest/preset/request/download tracking state.
     * NEVER deletes or evicts any file from persistent disk caches (Dir #3).
     */
    public void onServerDisconnect() {
        serverKnownHashes.clear();
        pendingRequests.clear();
        paintRequestQueue.clear();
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
        generation.incrementAndGet();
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
        generation.incrementAndGet();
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
        String key = normalizeHash(hash);
        if (key == null || rawBytes == null || rawBytes.length == 0) {
            return false;
        }
        AssetKind resolvedKind = kind != null ? kind : inferKind(rawBytes);
        int maxBytes = resolvedKind.maxBytes();
        if (rawBytes.length > maxBytes) {
            return false;
        }
        PaintImageCodec.DecodedPaint decodedPaint = null;
        if (resolvedKind == AssetKind.PAINT_PNG) {
            decodedPaint = PaintImageCodec.decodeAndValidate(rawBytes);
            if (decodedPaint == null) {
                return false;
            }
        }
        if (resolvedKind == AssetKind.STICKER_PNG
                && !StickerImageValidation.isValid(rawBytes, CustomAssetLifecyclePolicy.MAX_STICKER_PNG_BYTES)) {
            return false;
        }
        if (!AssetHash.ofBytes(rawBytes).hex().equals(key)) {
            return false; // Reject corrupted or spoofed digest
        }

        byte[] copy = rawBytes.clone();
        if (persistToDisk) {
            persistBlobAppendOnly(resolvedKind, key, copy);
        }

        synchronized (blobCacheLock) {
            rawBlobCache.put(key, copy);
        }
        unusableDiskHashes.remove(key);
        knownMissingDiskHashes.remove(key);
        if (persistToDisk) {
            knownPresentDiskHashes.add(key);
        }
        long nextGen = generation.incrementAndGet();
        synchronized (decodedImageLock) {
            if (decodedPaint != null) {
                decodedImages.put(key, new RgbaImage(
                        decodedPaint.width(), decodedPaint.height(),
                        argbToRgba(decodedPaint.argbPixels()), nextGen));
            } else {
                decodedImages.remove(key);
            }
        }
        synchronized (decodedMeshLock) {
            decodedMeshes.remove(key);
        }
        negativeImageHashes.remove(key);
        negativeMeshHashes.remove(key);
        pendingRequests.remove(key);
        paintRequestQueue.onReceived(key);
        stickerRequestQueue.onReceived(key);
        assetRequestQueue.onReceived(key);
        return true;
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
        String key = normalizeHash(hash);
        if (key == null) {
            return null;
        }
        synchronized (blobCacheLock) {
            byte[] mem = rawBlobCache.get(key);
            if (mem != null) {
                return mem.clone();
            }
        }
        byte[] disk = readDiskVerified(key);
        if (disk != null) {
            synchronized (blobCacheLock) {
                rawBlobCache.put(key, disk);
            }
            pendingRequests.remove(key);
            paintRequestQueue.onReceived(key);
            stickerRequestQueue.onReceived(key);
            assetRequestQueue.onReceived(key);
            return disk.clone();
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
        String key = normalizeHash(hash);
        if (key == null) {
            return null;
        }
        synchronized (decodedImageLock) {
            RgbaImage cached = decodedImages.get(key);
            if (cached != null) {
                return cached;
            }
        }
        if (negativeImageHashes.contains(key)) {
            return null;
        }
        byte[] raw = rawBlob(key);
        if (raw == null) {
            return null;
        }
        return decodeAndCacheImageIfAbsent(key, raw);
    }

    /**
     * Render-thread non-blocking image lookup: returns immediately from RAM cache (or decodes immediately
     * if raw bytes are already in RAM from a recent upload/import); on a cold disk miss, triggers an
     * in-flight deduplicated background load on {@link #DISK_PREWARM_POOL} and never stalls the caller
     * with NTFS/SHA-256/ImageIO work. Invokes {@code onDiskMiss} only if the hash is confirmed absent
     * on disk.
     */
    public RgbaImage rgbaForHashNonBlocking(String hash, Consumer<String> onDiskMiss) {
        String key = normalizeHash(hash);
        if (key == null) {
            return null;
        }
        synchronized (decodedImageLock) {
            RgbaImage cached = decodedImages.get(key);
            if (cached != null) {
                return cached;
            }
        }
        if (negativeImageHashes.contains(key)) {
            return null;
        }
        byte[] memRaw;
        synchronized (blobCacheLock) {
            memRaw = rawBlobCache.get(key);
        }
        if (memRaw != null) {
            return decodeAndCacheImageIfAbsent(key, memRaw);
        }
        if (knownMissingDiskHashes.contains(key) || unusableDiskHashes.contains(key)) {
            if (onDiskMiss != null) {
                onDiskMiss.accept(key);
            }
            return null;
        }
        scheduleBackgroundImageLoad(key, onDiskMiss);
        return null;
    }

    private void scheduleBackgroundImageLoad(String key, Consumer<String> onDiskMiss) {
        if (!inFlightDiskLoads.add(key)) {
            return;
        }
        ON_DEMAND_DISK_POOL.submit(() -> {
            boolean notifyMiss = false;
            try {
                RgbaImage loaded = rgbaForHash(key);
                if (loaded != null) {
                    generation.incrementAndGet();
                } else if (onDiskMiss != null && !negativeImageHashes.contains(key)) {
                    notifyMiss = true;
                }
            } catch (Throwable ignored) {
                // Isolate worker exceptions
            } finally {
                inFlightDiskLoads.remove(key);
            }
            if (notifyMiss) {
                try {
                    onDiskMiss.accept(key);
                } catch (Throwable ignored) {
                    // Isolate callback exceptions
                }
            }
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
            int[] argb = img.getRGB(0, 0, imgW, imgH, null, 0, imgW);
            RgbaImage decoded = new RgbaImage(imgW, imgH, argbToRgba(argb), generation());
            synchronized (decodedImageLock) {
                decodedImages.put(key, decoded);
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
        if (hash == null || hash.isEmpty()) {
            return WorkbenchMeshData.EMPTY;
        }
        if (WorkbenchModels.Node.BUILTIN_CUBE_HASH.equals(hash)) {
            return WorkbenchMeshData.BUILTIN_CUBE;
        }
        String key = normalizeHash(hash);
        if (key == null) {
            return WorkbenchMeshData.EMPTY;
        }
        synchronized (decodedMeshLock) {
            WorkbenchMeshData cached = decodedMeshes.get(key);
            if (cached != null) {
                return cached;
            }
        }
        if (negativeMeshHashes.contains(key)) {
            return WorkbenchMeshData.EMPTY;
        }
        byte[] raw = rawBlob(key);
        if (raw == null) {
            return WorkbenchMeshData.EMPTY;
        }
        WorkbenchMeshData decoded = decodeAndCacheMeshIfAbsent(key, raw);
        return decoded != null ? decoded : WorkbenchMeshData.EMPTY;
    }

    /**
     * Render-thread non-blocking mesh lookup: O(1) RAM hit after startup prewarm; decodes synchronously
     * if raw bytes are already in RAM (e.g. fresh import); otherwise loads/decodes off-thread and invokes
     * {@code onDiskMiss} only if confirmed absent on disk.
     */
    public WorkbenchMeshData meshForHashNonBlocking(String hash, Consumer<String> onDiskMiss) {
        if (hash == null || hash.isEmpty()) {
            return WorkbenchMeshData.EMPTY;
        }
        if (WorkbenchModels.Node.BUILTIN_CUBE_HASH.equals(hash)) {
            return WorkbenchMeshData.BUILTIN_CUBE;
        }
        String key = normalizeHash(hash);
        if (key == null) {
            return WorkbenchMeshData.EMPTY;
        }
        synchronized (decodedMeshLock) {
            WorkbenchMeshData cached = decodedMeshes.get(key);
            if (cached != null) {
                return cached;
            }
        }
        if (negativeMeshHashes.contains(key)) {
            return WorkbenchMeshData.EMPTY;
        }
        byte[] memRaw;
        synchronized (blobCacheLock) {
            memRaw = rawBlobCache.get(key);
        }
        if (memRaw != null) {
            WorkbenchMeshData decoded = decodeAndCacheMeshIfAbsent(key, memRaw);
            return decoded != null ? decoded : WorkbenchMeshData.EMPTY;
        }
        if (knownMissingDiskHashes.contains(key) || unusableDiskHashes.contains(key)) {
            if (onDiskMiss != null) {
                onDiskMiss.accept(key);
            }
            return WorkbenchMeshData.EMPTY;
        }
        scheduleBackgroundMeshLoad(key, onDiskMiss);
        return WorkbenchMeshData.EMPTY;
    }

    private void scheduleBackgroundMeshLoad(String key, Consumer<String> onDiskMiss) {
        if (!inFlightDiskLoads.add(key)) {
            return;
        }
        ON_DEMAND_DISK_POOL.submit(() -> {
            boolean notifyMiss = false;
            try {
                WorkbenchMeshData loaded = meshForHash(key);
                if (!loaded.isEmpty()) {
                    generation.incrementAndGet();
                } else if (onDiskMiss != null && !negativeMeshHashes.contains(key)) {
                    notifyMiss = true;
                }
            } catch (Throwable ignored) {
                // Isolate worker exceptions
            } finally {
                inFlightDiskLoads.remove(key);
            }
            if (notifyMiss) {
                try {
                    onDiskMiss.accept(key);
                } catch (Throwable ignored) {
                    // Isolate callback exceptions
                }
            }
        });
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
                decodedMeshes.put(key, decoded);
            }
            return decoded;
        } catch (IOException ignored) {
            negativeMeshHashes.add(key);
            return null;
        }
    }

    public boolean isDiskLoadInFlight(String hash) {
        String key = normalizeHash(hash);
        return key != null && inFlightDiskLoads.contains(key);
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
        if (key == null || inFlightDiskLoads.contains(key) || hasCachedBlob(key)) {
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
     * Drains up to {@code maxPerTick} queued missing paint hashes whose exponential backoff timer is due.
     */
    public List<String> drainPendingRequests(long nowMs, int maxPerTick) {
        return paintRequestQueue.pollDue(nowMs, maxPerTick, this::hasCachedBlob);
    }

    public void requestMissingSticker(String hash) {
        String key = normalizeHash(hash);
        if (key == null || inFlightDiskLoads.contains(key) || hasCachedBlob(key)) {
            return;
        }
        stickerRequestQueue.markMissing(key);
    }

    public List<String> drainPendingStickerRequests(int maxPerTick) {
        return drainPendingStickerRequests(clockMs.getAsLong(), maxPerTick);
    }

    public List<String> drainPendingStickerRequests(long nowMs, int maxPerTick) {
        return stickerRequestQueue.pollDue(nowMs, maxPerTick, this::hasCachedBlob);
    }

    public void requestMissingAsset(String hash) {
        String key = normalizeHash(hash);
        if (key == null || inFlightDiskLoads.contains(key) || hasCachedBlob(key)) {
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

    /**
     * Handles {@code STICKER_IMAGE_MISSING_S2C}: if the local append-only cache holds a SHA-256-verified
     * valid PNG copy, returns it for immediate {@code STICKER_IMAGE_RESTORE_C2S} repair back to server.
     */
    public Optional<byte[]> onServerReportedMissingSticker(String hash) {
        byte[] verified = getVerifiedStickerBlob(hash);
        return verified != null && verified.length > 0 ? Optional.of(verified) : Optional.empty();
    }

    // ---- Server Manifest & Delta Sync (Dir #3: ZERO Disk Eviction!) ----

    public List<String> applyManifest(Collection<String> serverHashes, List<PaintPresetEntry> presets) {
        return applyManifest(serverManifestVersion + 1L, serverHashes, presets);
    }

    /**
     * Applies a login manifest snapshot once, comparing preset hashes against the local disk cache
     * index and returning up to {@value #DEFAULT_MAX_BATCH_REQUEST} immediate missing preset hashes
     * for {@code PaintSyncAckC2S} (exact parity with {@code FreePaintClientController.onManifestSync}).
     */
    public List<String> applyManifest(
            long manifestVersion, Collection<String> serverHashes, List<PaintPresetEntry> presets) {
        ensurePaintIndexLoaded();
        this.serverManifestVersion = Math.max(0L, manifestVersion);
        serverKnownHashes.clear();
        if (serverHashes != null) {
            for (String h : serverHashes) {
                String key = normalizeHash(h);
                if (key != null) {
                    serverKnownHashes.add(key);
                }
            }
        }
        synchronized (presetsLock) {
            savedPresets.clear();
            if (presets != null) {
                for (PaintPresetEntry p : presets) {
                    if (p != null && !p.id().isEmpty()) {
                        savedPresets.put(p.id(), p);
                    }
                }
            }
        }
        List<String> immediateMissing = new ArrayList<>();
        if (presets != null) {
            for (PaintPresetEntry p : presets) {
                if (p == null) {
                    continue;
                }
                for (String h : p.allReferencedHashes()) {
                    String key = normalizeHash(h);
                    if (key != null && !hasCachedBlob(key)) {
                        paintRequestQueue.markMissing(key);
                        if (immediateMissing.size() < DEFAULT_MAX_BATCH_REQUEST && !immediateMissing.contains(key)) {
                            immediateMissing.add(key);
                        }
                    }
                }
            }
        }
        presetRevision.incrementAndGet();
        generation.incrementAndGet();
        notifyPresetListeners();
        return List.copyOf(immediateMissing);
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
     * <p><strong>CRITICAL Dir #3 / Turn 89-90 Invariant</strong>: {@code removed} hashes are
     * removed ONLY from {@code serverKnownHashes}. Persistent client disk caches
     * ({@code hexie_cache/paints/}, {@code hexie_workbench_cache/}, {@code hexie_cache/stickers/})
     * are strictly append-only and NEVER evicted or deleted here!
     */
    public void applyManifestDelta(
            long manifestVersion,
            Collection<String> added,
            Collection<String> removed,
            List<PaintPresetEntry> upserted,
            Collection<String> removedPresetIds) {
        this.serverManifestVersion = Math.max(this.serverManifestVersion, manifestVersion);
        if (added != null) {
            for (String h : added) {
                String key = normalizeHash(h);
                if (key != null) {
                    serverKnownHashes.add(key);
                }
            }
        }
        // Dir #3: Update ONLY serverKnownHashes — NEVER evict or delete cached client blobs!
        if (removed != null && !removed.isEmpty()) {
            for (String h : removed) {
                String key = normalizeHash(h);
                if (key != null) {
                    serverKnownHashes.remove(key);
                }
            }
        }
        boolean presetsChanged = false;
        List<String> newlyNeededHashes = null;
        synchronized (presetsLock) {
            if (removedPresetIds != null) {
                for (String id : removedPresetIds) {
                    if (id != null && savedPresets.remove(id.trim()) != null) {
                        presetsChanged = true;
                    }
                }
            }
            if (upserted != null) {
                for (PaintPresetEntry p : upserted) {
                    if (p == null || p.id().isEmpty()) {
                        continue;
                    }
                    savedPresets.put(p.id(), p);
                    presetsChanged = true;
                    for (String h : p.allReferencedHashes()) {
                        String key = normalizeHash(h);
                        if (key != null) {
                            if (newlyNeededHashes == null) {
                                newlyNeededHashes = new ArrayList<>();
                            }
                            newlyNeededHashes.add(key);
                        }
                    }
                }
            }
        }
        if (newlyNeededHashes != null) {
            for (String key : newlyNeededHashes) {
                if (!hasCachedBlob(key)) {
                    paintRequestQueue.markMissing(key);
                }
            }
        }
        if (presetsChanged) {
            presetRevision.incrementAndGet();
            notifyPresetListeners();
        }
    }

    public int onPaintBatchReceived(Map<String, byte[]> blobs) {
        if (blobs == null || blobs.isEmpty()) {
            return 0;
        }
        int stored = 0;
        for (var e : blobs.entrySet()) {
            String key = normalizeHash(e.getKey());
            if (key == null) {
                continue;
            }
            if (putBlob(AssetKind.PAINT_PNG, key, e.getValue(), true)) {
                paintRequestQueue.onReceived(key);
                serverKnownHashes.add(key);
                stored++;
            } else {
                paintRequestQueue.markMissing(key);
            }
        }
        return stored;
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
        List<PaintPresetEntry> out = new ArrayList<>();
        for (PaintPresetEntry p : savedPresets()) {
            if (p.isFlatPanel()) {
                out.add(p);
            }
        }
        return List.copyOf(out);
    }

    public List<PaintPresetEntry> savedRoofPresets() {
        List<PaintPresetEntry> out = new ArrayList<>();
        for (PaintPresetEntry p : savedPresets()) {
            if (p.isRoof()) {
                out.add(p);
            }
        }
        return List.copyOf(out);
    }

    public List<PaintPresetEntry> savedOmniPresets() {
        List<PaintPresetEntry> out = new ArrayList<>();
        for (PaintPresetEntry p : savedPresets()) {
            if (p.isOmni()) {
                out.add(p);
            }
        }
        return List.copyOf(out);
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
        generation.incrementAndGet();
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

    private void persistPaintIndexBestEffort(Path paintDir) {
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

    private void persistBlobAppendOnly(AssetKind kind, String key, byte[] bytes) {
        CachePaths paths = this.cachePaths;
        if (kind == AssetKind.PAINT_PNG) {
            ContentAddressedBlobStore ps = paintDiskStore;
            if (ps != null) {
                try {
                    if (ps.put(key, bytes) != null && paths.paintDir() != null) {
                        ensurePaintIndexLoaded();
                        if (indexedPaintHashes.add(key)) {
                            persistPaintIndexBestEffort(paths.paintDir());
                        }
                    }
                } catch (IOException ignored) {
                    // Best-effort disk write; in-memory cache still holds bytes
                }
            }
            return;
        }
        if (kind == AssetKind.STICKER_PNG) {
            ContentAddressedBlobStore ss = stickerDiskStore;
            if (ss != null) {
                try {
                    ss.put(key, bytes);
                } catch (IOException ignored) {
                    // Best-effort disk write; in-memory cache still holds bytes
                }
            }
            return;
        }
        Path target = safeResolve(paths.workbenchDir(), null, key + ".bin");
        if (target == null) {
            return;
        }
        writeBlobAppendOnly(target, bytes);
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

        if (sawDiskFile) {
            unusableDiskHashes.add(key);
            knownPresentDiskHashes.remove(key);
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
    private static void writeBlobAppendOnly(Path target, byte[] bytes) {
        if (Files.exists(target)) {
            return;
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
                return;
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, target);
            }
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
