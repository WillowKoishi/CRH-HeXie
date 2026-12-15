package willow.train.hexie.base.asset;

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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

/**
 * Z0 unified, lease-guarded, append-only content-addressed dynamic asset store merging FreePaint,
 * FreeSticker, ModelWorkbench, and {@code .crh} archives:
 * <ul>
 *   <li>SHA-256 64-hex deduplication and verification on both write and disk read.</li>
 *   <li>Strictly append-only disk blob writes via temp file + atomic move ({@code CREATE_NEW} / skip-if-exists;
 *       ZERO {@code REPLACE_EXISTING} on content-addressed blobs).</li>
 *   <li>Idempotent owner-keyed leases ({@link #upsertOwnerLeases(String, Set)}, {@link #releaseOwner(String)})
 *       persisted atomically in {@code manifest.v2} with clean fallback from {@code manifest.v1} / {@code manifest.idx}.</li>
 *   <li>Critical Dir #2 / Turn 89-90 GC protection: {@link #sweepExpired} NEVER deletes {@link AssetKind#CRH_ARCHIVE},
 *       {@link AssetKind#STICKER_PNG}, {@link AssetKind#WORKBENCH_MESH}, {@link AssetKind#WORKBENCH_PNG},
 *       or any pinned/unreleased blob — 5-minute ({@value #DEFAULT_GC_GRACE_MS} ms) GC is restricted strictly to
 *       explicitly released, unreferenced, unpinned {@link AssetKind#PAINT_PNG} entries.</li>
 *   <li>Bounded {@value #DEFAULT_MEMORY_CACHE_ENTRIES}-entry access-order LRU disk read-through cache
 *       (evicting from RAM ONLY when {@code rootDir != null} so in-memory stores never lose bytes).</li>
 *   <li>Lifecycle {@link #close()} guard that flushes {@code manifest.v2} synchronously and rejects subsequent operations.</li>
 * </ul>
 */
public final class ContentAssetStore implements AutoCloseable {
    public static final int DEFAULT_MEMORY_CACHE_ENTRIES = 256;
    /** Blobs larger than this stay on disk when {@code rootDir != null} instead of pinning large arrays in RAM. */
    public static final int MAX_MEM_CACHE_BLOB_BYTES = 4 * 1024 * 1024;
    public static final long DEFAULT_GC_GRACE_MS = 5L * 60L * 1000L; // 5 minutes (PaintLimits.GC_GRACE_PERIOD_MS)

    public static final String MANIFEST_V2_FILENAME = "manifest.v2";
    public static final String MANIFEST_V1_FILENAME = "manifest.v1";
    public static final String LEGACY_MANIFEST_FILENAME = "manifest.idx";

    private static final char[] HEX_UPPER = "0123456789ABCDEF".toCharArray();
    private static final AssetKind[] DISK_SCAN_ORDER = buildDiskScanOrder();

    private static AssetKind[] buildDiskScanOrder() {
        AssetKind[] all = AssetKind.values();
        AssetKind[] ordered = new AssetKind[all.length];
        int idx = 0;
        for (AssetKind kind : all) {
            if (!kind.gcEligible()) {
                ordered[idx++] = kind;
            }
        }
        for (AssetKind kind : all) {
            if (kind.gcEligible()) {
                ordered[idx++] = kind;
            }
        }
        return ordered;
    }

    /**
     * Immutable snapshot of metadata for a stored content-addressed blob.
     * {@code refCount} equals {@code owners.size() + legacyRefCount}.
     */
    public record BlobMeta(
            AssetKind kind,
            int sizeBytes,
            int refCount,
            long unreferencedSinceMs,
            Set<String> owners,
            boolean explicitlyReleased
    ) {
        public BlobMeta {
            Objects.requireNonNull(kind, "kind");
            owners = owners == null ? Set.of() : Set.copyOf(owners);
        }

        public BlobMeta(AssetKind kind, int sizeBytes, int refCount, long unreferencedSinceMs) {
            this(kind, sizeBytes, refCount, unreferencedSinceMs, Set.of(), false);
        }

        public boolean isReferenced() {
            return refCount > 0;
        }
    }

    private static final class MutableMeta {
        AssetKind kind;
        final int sizeBytes;
        int legacyRefCount;
        long unreferencedSinceMs;
        long lastTouchedMs;
        boolean explicitlyReleased;
        boolean gcEligible;

        MutableMeta(AssetKind kind, int sizeBytes, long nowMs) {
            this.kind = kind;
            this.sizeBytes = sizeBytes;
            this.legacyRefCount = 0;
            this.unreferencedSinceMs = 0L;
            this.lastTouchedMs = nowMs;
            this.explicitlyReleased = false;
            this.gcEligible = kind.gcEligible();
        }
    }

    private final Path rootDir; // nullable for pure in-memory store (tests / ephemeral)
    private final LongSupplier clockMs;
    private final int maxCacheEntries;
    private final Map<AssetHash, byte[]> memCache;
    private final Map<AssetHash, MutableMeta> metadata = new LinkedHashMap<>();
    private final Map<String, Set<AssetHash>> leasesByOwner = new LinkedHashMap<>();
    private final Map<AssetHash, Set<String>> ownersByHash = new LinkedHashMap<>();
    private long manifestVersion = 1L;
    private boolean closed = false;
    private final ExecutorService manifestWriter;
    private boolean manifestDirty;
    private CompletableFuture<Void> manifestWrite = CompletableFuture.completedFuture(null);

    /** Server worlds publish a single snapshot per batch via {@link #flushPendingAsync()}. */
    public static ContentAssetStore openWorld(Path rootDir) {
        return new ContentAssetStore(Objects.requireNonNull(rootDir), System::currentTimeMillis,
                DEFAULT_MEMORY_CACHE_ENTRIES, true);
    }

    public ContentAssetStore(Path rootDir) {
        this(rootDir, System::currentTimeMillis, DEFAULT_MEMORY_CACHE_ENTRIES);
    }

    public ContentAssetStore(Path rootDir, LongSupplier clockMs, int maxCacheEntries) {
        this(rootDir, clockMs, maxCacheEntries, false);
    }

    private ContentAssetStore(Path rootDir, LongSupplier clockMs, int maxCacheEntries, boolean batchManifest) {
        if (maxCacheEntries < 1) {
            throw new IllegalArgumentException("maxCacheEntries must be >= 1");
        }
        this.rootDir = rootDir == null ? null : rootDir.toAbsolutePath().normalize();
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.maxCacheEntries = maxCacheEntries;
        this.manifestWriter = batchManifest ? Executors.newSingleThreadExecutor(task -> {
            Thread writer = new Thread(task, "hexie-world-asset-manifest");
            writer.setDaemon(true);
            return writer;
        }) : null;
        this.memCache = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<AssetHash, byte[]> eldest) {
                return ContentAssetStore.this.rootDir != null
                        && size() > ContentAssetStore.this.maxCacheEntries;
            }
        };
        if (this.rootDir != null) {
            loadIndexAndScanDisk();
        }
    }

    public Optional<Path> rootDir() {
        return Optional.ofNullable(rootDir);
    }

    public synchronized boolean isClosed() {
        return closed;
    }

    public synchronized long manifestVersion() {
        return manifestVersion;
    }

    public synchronized int memoryCacheSize() {
        return memCache.size();
    }

    public synchronized Set<AssetHash> activeHashes() {
        return Set.copyOf(metadata.keySet());
    }

    public synchronized Set<AssetHash> activeHashes(AssetKind kind) {
        Objects.requireNonNull(kind, "kind");
        Set<AssetHash> filtered = new LinkedHashSet<>();
        for (var e : metadata.entrySet()) {
            if (e.getValue().kind == kind) {
                filtered.add(e.getKey());
            }
        }
        return Set.copyOf(filtered);
    }

    public synchronized Set<String> ownersOf(AssetHash hash) {
        if (hash == null) {
            return Set.of();
        }
        Set<String> owners = ownersByHash.get(hash);
        return owners == null || owners.isEmpty() ? Set.of() : Set.copyOf(owners);
    }

    public synchronized Set<AssetHash> leasesOf(String ownerKey) {
        if (ownerKey == null || ownerKey.isBlank()) {
            return Set.of();
        }
        Set<AssetHash> leased = leasesByOwner.get(ownerKey);
        return leased == null || leased.isEmpty() ? Set.of() : Set.copyOf(leased);
    }

    public synchronized int ownerCount() {
        return leasesByOwner.size();
    }

    /** Resolve the asset type without constructing a snapshot of every owner. */
    public synchronized Optional<AssetKind> kindOf(AssetHash hash) {
        requireOpen();
        MutableMeta m = metadata.get(hash);
        if (m == null) m = probeDiskForHashLocked(hash, true);
        return m == null ? Optional.empty() : Optional.of(m.kind);
    }

    /** Consult only the index when deciding whether to request a missing PNG from a peer. */
    public synchronized Optional<AssetKind> indexedPngKind(AssetHash hash, int maxBytes) {
        MutableMeta m = metadata.get(hash);
        if (m == null || m.sizeBytes <= 0 || m.sizeBytes > maxBytes) return Optional.empty();
        return switch (m.kind) {
            case PAINT_PNG, STICKER_PNG, WORKBENCH_PNG -> Optional.of(m.kind);
            default -> Optional.empty();
        };
    }

    public synchronized Optional<BlobMeta> meta(AssetHash hash) {
        requireOpen();
        if (hash == null) {
            return Optional.empty();
        }
        MutableMeta m = metadata.get(hash);
        if (m == null) {
            m = probeDiskForHashLocked(hash, true);
        }
        if (m == null) {
            return Optional.empty();
        }
        Set<String> owners = ownersByHash.get(hash);
        int totalRefs = effectiveRefCountLocked(hash, m);
        return Optional.of(new BlobMeta(
                m.kind,
                m.sizeBytes,
                totalRefs,
                m.unreferencedSinceMs,
                owners == null ? Set.of() : owners,
                m.explicitlyReleased));
    }

    /** Store bytes under their verified SHA-256 digest; returns the digest. */
    public synchronized AssetHash put(AssetKind kind, byte[] bytes) throws IOException {
        requireOpen();
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length == 0 || bytes.length > kind.maxBytes()) {
            throw new IllegalArgumentException(
                    "Asset size " + bytes.length + " outside (0, " + kind.maxBytes() + "] for " + kind);
        }
        AssetHash hash = AssetHash.ofBytes(bytes);
        putVerified(kind, hash, bytes);
        return hash;
    }

    /** Store bytes verifying they match {@code expectedHash}; throws {@link IllegalArgumentException} on mismatch. */
    public synchronized void putVerified(AssetKind kind, AssetHash expectedHash, byte[] bytes) throws IOException {
        requireOpen();
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(expectedHash, "expectedHash");
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length == 0 || bytes.length > kind.maxBytes()) {
            throw new IllegalArgumentException(
                    "Asset size " + bytes.length + " outside (0, " + kind.maxBytes() + "] for " + kind);
        }
        AssetHash actual = AssetHash.ofBytes(bytes);
        if (!actual.equals(expectedHash)) {
            throw new IllegalArgumentException("SHA-256 mismatch: expected " + expectedHash + ", got " + actual);
        }
        long now = clockMs.getAsLong();
        MutableMeta existing = metadata.get(actual);
        if (existing != null) {
            boolean stateChanged = false;
            existing.lastTouchedMs = now;
            // Re-putting under a persistent kind promotes any PAINT_PNG entry, materializes the
            // persistent-kind blob append-only on disk, and permanently protects the hash from GC.
            if (!kind.gcEligible() && (existing.kind.gcEligible() || existing.gcEligible)) {
                if (existing.kind.gcEligible()) {
                    if (rootDir != null) {
                        writeBlobAppendOnly(blobPath(kind, actual), bytes);
                    }
                    existing.kind = kind;
                }
                existing.gcEligible = false;
                existing.unreferencedSinceMs = 0L;
                stateChanged = true;
            }
            // Re-uploading a previously released blob refreshes it back to unreleased state.
            if (existing.explicitlyReleased || existing.unreferencedSinceMs != 0L) {
                existing.explicitlyReleased = false;
                existing.unreferencedSinceMs = 0L;
                stateChanged = true;
            }
            if (!memCache.containsKey(actual) && shouldCacheInMemory(bytes.length)) {
                memCache.put(actual, bytes.clone());
            }
            if (stateChanged) {
                persistManifestBestEffort();
            }
            return;
        }
        if (rootDir != null) {
            writeBlobAppendOnly(blobPath(kind, actual), bytes);
        }
        if (shouldCacheInMemory(bytes.length)) {
            memCache.put(actual, bytes.clone());
        }
        MutableMeta created = new MutableMeta(kind, bytes.length, now);
        metadata.put(actual, created);
        manifestVersion++;
        persistManifestBestEffort();
    }

    /**
     * Streams a blob directly from {@code sourceFile} into the content-addressed store after verifying
     * its SHA-256 digest matches {@code expectedHash} (or computes it when {@code expectedHash == null}),
     * avoiding full-file {@code byte[]} heap allocations for large {@code .crh} archives.
     */
    public synchronized AssetHash putFromFile(AssetKind kind, AssetHash expectedHash, Path sourceFile) throws IOException {
        requireOpen();
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(sourceFile, "sourceFile");
        long size = Files.size(sourceFile);
        if (size <= 0L || size > kind.maxBytes()) {
            throw new IllegalArgumentException(
                    "Asset size " + size + " outside (0, " + kind.maxBytes() + "] for " + kind);
        }
        if (rootDir == null) {
            byte[] bytes = Files.readAllBytes(sourceFile);
            AssetHash actual = AssetHash.ofBytes(bytes);
            if (expectedHash != null && !actual.equals(expectedHash)) {
                throw new IllegalArgumentException("SHA-256 mismatch: expected " + expectedHash + ", got " + actual);
            }
            putVerified(kind, actual, bytes);
            return actual;
        }
        AssetHash actual = AssetHash.ofFile(sourceFile);
        if (expectedHash != null && !actual.equals(expectedHash)) {
            throw new IllegalArgumentException("SHA-256 mismatch: expected " + expectedHash + ", got " + actual);
        }
        long now = clockMs.getAsLong();
        MutableMeta existing = metadata.get(actual);
        if (existing != null) {
            boolean stateChanged = false;
            existing.lastTouchedMs = now;
            if (!kind.gcEligible() && (existing.kind.gcEligible() || existing.gcEligible)) {
                if (existing.kind.gcEligible()) {
                    copyBlobAppendOnly(blobPath(kind, actual), sourceFile);
                    existing.kind = kind;
                }
                existing.gcEligible = false;
                existing.unreferencedSinceMs = 0L;
                stateChanged = true;
            }
            if (existing.explicitlyReleased || existing.unreferencedSinceMs != 0L) {
                existing.explicitlyReleased = false;
                existing.unreferencedSinceMs = 0L;
                stateChanged = true;
            }
            if (stateChanged) {
                persistManifestBestEffort();
            }
            return actual;
        }
        copyBlobAppendOnly(blobPath(kind, actual), sourceFile);
        MutableMeta created = new MutableMeta(kind, (int) size, now);
        metadata.put(actual, created);
        manifestVersion++;
        persistManifestBestEffort();
        return actual;
    }

    /** Returns the immutable on-disk blob path for {@code hash} when backed by disk storage. */
    public synchronized Optional<Path> blobFilePath(AssetHash hash) {
        requireOpen();
        if (hash == null || rootDir == null) {
            return Optional.empty();
        }
        MutableMeta m = metadata.get(hash);
        if (m == null) {
            m = probeDiskForHashLocked(hash, true);
        }
        if (m == null) {
            return Optional.empty();
        }
        Path p = blobPath(m.kind, hash);
        return Files.isRegularFile(p) ? Optional.of(p) : Optional.empty();
    }

    private boolean shouldCacheInMemory(int sizeBytes) {
        return rootDir == null || sizeBytes <= MAX_MEM_CACHE_BLOB_BYTES;
    }

    public synchronized boolean exists(AssetHash hash) {
        requireOpen();
        if (hash == null) {
            return false;
        }
        if (memCache.containsKey(hash)) {
            return true;
        }
        MutableMeta m = metadata.get(hash);
        if (m == null) {
            m = probeDiskForHashLocked(hash, true);
        }
        if (m == null || rootDir == null) {
            return false;
        }
        Path p = blobPath(m.kind, hash);
        try {
            return Files.isRegularFile(p) && Files.size(p) == m.sizeBytes;
        } catch (IOException ignored) {
            return false;
        }
    }

    /** Alias for {@link #exists(AssetHash)} matching Z0-C05 Contract 3 naming. */
    public synchronized boolean has(AssetHash hash) {
        return exists(hash);
    }

    public synchronized Optional<byte[]> get(AssetHash hash) throws IOException {
        requireOpen();
        if (hash == null) {
            return Optional.empty();
        }
        byte[] cached = memCache.get(hash);
        if (cached != null) {
            return Optional.of(cached.clone());
        }
        MutableMeta m = metadata.get(hash);
        if (m == null) {
            m = probeDiskForHashLocked(hash, true);
        }
        if (m == null || rootDir == null) {
            return Optional.empty();
        }
        Path path = blobPath(m.kind, hash);
        if (!Files.isRegularFile(path)) {
            return Optional.empty();
        }
        byte[] diskBytes = Files.readAllBytes(path);
        if (diskBytes.length == 0 || diskBytes.length > m.kind.maxBytes()) {
            return Optional.empty();
        }
        if (!AssetHash.ofBytes(diskBytes).equals(hash)) {
            throw new IOException("Corrupt asset blob on disk for hash " + hash);
        }
        if (shouldCacheInMemory(diskBytes.length)) {
            memCache.put(hash, diskBytes);
            return Optional.of(diskBytes.clone());
        }
        return Optional.of(diskBytes);
    }

    /** Alias for {@link #get(AssetHash)} matching Z0-C05 Contract 3 naming. */
    public synchronized Optional<byte[]> read(AssetHash hash) throws IOException {
        return get(hash);
    }

    /**
     * Idempotently replaces the set of {@link AssetHash}es leased by {@code ownerKey}.
     *
     * <p>Calling this repeatedly on chunk load / block entity {@code onLoad()} with the same
     * {@code (ownerKey, hashes)} is a zero-write no-op and NEVER inflates reference counts.
     * Hashes previously leased by {@code ownerKey} that are absent from {@code hashes} are explicitly
     * released; if a released {@link AssetKind#PAINT_PNG} drops to zero total references, its
     * 5-minute GC grace period starts immediately.
     *
     * @return immutable set of hashes whose total reference count dropped to 0 as a result of this update
     */
    public synchronized Set<AssetHash> upsertOwnerLeases(String ownerKey, Set<AssetHash> hashes) {
        return upsertOwnerLeases(ownerKey, hashes, true);
    }

    /**
     * For typed block data whose references are valid even before the file arrives.
     * The startup index and subsequent puts supply metadata. A missing hash still gets
     * a lease, so an arriving blob immediately has the right reference count.
     */
    public synchronized Set<AssetHash> upsertIndexedOwnerLeases(String ownerKey, Set<AssetHash> hashes) {
        return upsertOwnerLeases(ownerKey, hashes, false);
    }

    private Set<AssetHash> upsertOwnerLeases(String ownerKey, Set<AssetHash> hashes, boolean discoverFiles) {
        requireOpen();
        String validatedOwner = validateOwnerKey(ownerKey);
        Set<AssetHash> prev = leasesByOwner.get(validatedOwner);
        if ((prev == null && (hashes == null || hashes.isEmpty())) || (prev != null && prev.equals(hashes))) {
            return Set.of();
        }
        Set<AssetHash> next = new LinkedHashSet<>();
        if (hashes != null) {
            for (AssetHash h : hashes) {
                Objects.requireNonNull(h, "hashes element");
                next.add(h);
            }
        }
        long now = clockMs.getAsLong();
        Set<AssetHash> newlyUnreferenced = new LinkedHashSet<>();

        // Add newly leased hashes first so any overlap stays continuously protected.
        for (AssetHash h : next) {
            if (prev == null || !prev.contains(h)) {
                ownersByHash.computeIfAbsent(h, k -> new LinkedHashSet<>()).add(validatedOwner);
                MutableMeta m = metadata.get(h);
                if (m == null && discoverFiles) {
                    m = probeDiskForHashLocked(h, false);
                }
                if (m != null) {
                    m.explicitlyReleased = false;
                    m.unreferencedSinceMs = 0L;
                    m.lastTouchedMs = now;
                }
            }
        }

        // Release hashes previously owned by this ownerKey that are no longer in next.
        if (prev != null) {
            for (AssetHash h : prev) {
                if (!next.contains(h)) {
                    Set<String> owners = ownersByHash.get(h);
                    if (owners != null) {
                        owners.remove(validatedOwner);
                        if (owners.isEmpty()) {
                            ownersByHash.remove(h);
                        }
                    }
                    MutableMeta m = metadata.get(h);
                    if (m != null && effectiveRefCountLocked(h, m) == 0) {
                        m.explicitlyReleased = true;
                        m.unreferencedSinceMs = m.gcEligible ? now : 0L;
                        newlyUnreferenced.add(h);
                    }
                }
            }
        }

        if (next.isEmpty()) {
            leasesByOwner.remove(validatedOwner);
        } else {
            leasesByOwner.put(validatedOwner, next);
        }
        persistManifestBestEffort();
        return Set.copyOf(newlyUnreferenced);
    }

    /**
     * Idempotently releases ALL leases held by {@code ownerKey}.
     *
     * <p>MUST be called ONLY on explicit block destruction ({@code Block.onRemove} when block type changes),
     * config overwrite, sticker removal, preset deletion, or carriage deletion — NEVER from
     * {@code BlockEntity.setRemoved()} on chunk unload!
     *
     * @return immutable set of hashes whose total reference count dropped to 0 as a result of releasing this owner
     */
    public synchronized Set<AssetHash> releaseOwner(String ownerKey) {
        return upsertOwnerLeases(ownerKey, Set.of());
    }

    /**
     * Legacy non-idempotent refcount retain retained for backward compatibility with pre-lease callers.
     * New code should prefer idempotent owner-keyed {@link #upsertOwnerLeases(String, Set)}.
     */
    public synchronized void retain(AssetHash hash) {
        requireOpen();
        Objects.requireNonNull(hash, "hash");
        MutableMeta m = metadata.get(hash);
        if (m == null) {
            m = probeDiskForHashLocked(hash, false);
        }
        if (m == null) {
            throw new IllegalStateException("Cannot retain unknown asset: " + hash);
        }
        m.legacyRefCount = Math.max(0, m.legacyRefCount) + 1;
        m.explicitlyReleased = false;
        m.unreferencedSinceMs = 0L;
        m.lastTouchedMs = clockMs.getAsLong();
        persistManifestBestEffort();
    }

    /**
     * Legacy non-idempotent batch refcount retain retained for backward compatibility.
     * Validates all hashes before mutating state so partial failures never drift refcounts.
     */
    public synchronized void retainAll(Collection<AssetHash> hashes) {
        requireOpen();
        if (hashes == null || hashes.isEmpty()) {
            return;
        }
        List<MutableMeta> targets = new ArrayList<>(hashes.size());
        for (AssetHash h : hashes) {
            Objects.requireNonNull(h, "hash");
            MutableMeta m = metadata.get(h);
            if (m == null) {
                m = probeDiskForHashLocked(h, false);
            }
            if (m == null) {
                throw new IllegalStateException("Cannot retain unknown asset: " + h);
            }
            targets.add(m);
        }
        long now = clockMs.getAsLong();
        for (MutableMeta m : targets) {
            m.legacyRefCount = Math.max(0, m.legacyRefCount) + 1;
            m.explicitlyReleased = false;
            m.unreferencedSinceMs = 0L;
            m.lastTouchedMs = now;
        }
        persistManifestBestEffort();
    }

    /**
     * Legacy non-idempotent refcount release retained for backward compatibility.
     * New code should prefer idempotent owner-keyed {@link #releaseOwner(String)}.
     */
    public synchronized void release(AssetHash hash) {
        requireOpen();
        if (hash == null) {
            return;
        }
        MutableMeta m = metadata.get(hash);
        if (m == null) {
            return;
        }
        long now = clockMs.getAsLong();
        m.legacyRefCount = Math.max(0, m.legacyRefCount - 1);
        if (effectiveRefCountLocked(hash, m) == 0) {
            m.explicitlyReleased = true;
            m.unreferencedSinceMs = m.gcEligible ? now : 0L;
        }
        persistManifestBestEffort();
    }

    /** Legacy non-idempotent batch refcount release retained for backward compatibility. */
    public synchronized void releaseAll(Collection<AssetHash> hashes) {
        requireOpen();
        if (hashes == null || hashes.isEmpty()) {
            return;
        }
        boolean any = false;
        long now = clockMs.getAsLong();
        for (AssetHash h : hashes) {
            if (h == null) {
                continue;
            }
            MutableMeta m = metadata.get(h);
            if (m == null) {
                continue;
            }
            m.legacyRefCount = Math.max(0, m.legacyRefCount - 1);
            if (effectiveRefCountLocked(h, m) == 0) {
                m.explicitlyReleased = true;
                m.unreferencedSinceMs = m.gcEligible ? now : 0L;
            }
            any = true;
        }
        if (any) {
            persistManifestBestEffort();
        }
    }

    /**
     * Sweeps explicitly released, unreferenced, unpinned {@link AssetKind#PAINT_PNG} blobs whose
     * 5-minute ({@value #DEFAULT_GC_GRACE_MS} ms) grace period has elapsed as of {@code nowMs}.
     *
     * <p>NEVER deletes {@link AssetKind#CRH_ARCHIVE}, {@link AssetKind#STICKER_PNG},
     * {@link AssetKind#WORKBENCH_MESH}, {@link AssetKind#WORKBENCH_PNG}, or any unreleased/leased blob.
     */
    public synchronized List<AssetHash> sweepExpired(long nowMs) throws IOException {
        return sweepExpired(nowMs, DEFAULT_GC_GRACE_MS, Set.of());
    }

    /**
     * Sweeps explicitly released, unreferenced, unpinned {@link AssetKind#PAINT_PNG} blobs using this
     * store's configured clock and the provided {@code graceMs} and external {@code pinnedHashes}.
     */
    public synchronized List<AssetHash> sweepExpired(long graceMs, Set<AssetHash> pinnedHashes) throws IOException {
        return sweepExpired(clockMs.getAsLong(), graceMs, pinnedHashes);
    }

    /**
     * Full-control sweep of explicitly released, unreferenced, unpinned {@link AssetKind#PAINT_PNG} blobs.
     *
     * <p>Non-paint asset kinds ({@code CRH_ARCHIVE}, {@code STICKER_PNG}, {@code WORKBENCH_MESH},
     * {@code WORKBENCH_PNG}) and unreleased blobs are unconditionally skipped and NEVER deleted.
     */
    public synchronized List<AssetHash> sweepExpired(
            long nowMs, long graceMs, Set<AssetHash> pinnedHashes) throws IOException {
        requireOpen();
        if (graceMs < 0L) {
            throw new IllegalArgumentException("graceMs must be >= 0: " + graceMs);
        }
        Set<AssetHash> pinned = pinnedHashes == null ? Collections.emptySet() : pinnedHashes;
        List<AssetHash> evicted = new ArrayList<>();
        boolean mutated = false;
        var it = metadata.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            AssetHash hash = entry.getKey();
            MutableMeta m = entry.getValue();

            // Dir #2 / Turn 89-90 hard rule: ONLY PAINT_PNG is GC-eligible.
            if (!m.gcEligible || !m.kind.gcEligible()) {
                continue;
            }
            // Active owner leases, legacy refcounts, or external pins (e.g., saved presets) protect the blob.
            if (effectiveRefCountLocked(hash, m) > 0 || pinned.contains(hash)) {
                if (m.unreferencedSinceMs != 0L) {
                    m.unreferencedSinceMs = 0L;
                    mutated = true;
                }
                continue;
            }
            // Dir #2 hard rule: NEVER sweep unreleased PAINT_PNG blobs.
            if (!m.explicitlyReleased) {
                continue;
            }
            if (m.unreferencedSinceMs <= 0L) {
                // Previously pinned blob was unpinned: restart grace timer cleanly.
                m.unreferencedSinceMs = nowMs;
                mutated = true;
                continue;
            }
            if (nowMs - m.unreferencedSinceMs >= graceMs) {
                evicted.add(hash);
                memCache.remove(hash);
                if (rootDir != null) {
                    Files.deleteIfExists(blobPath(m.kind, hash));
                }
                it.remove();
                mutated = true;
            }
        }
        if (!evicted.isEmpty()) {
            manifestVersion++;
            persistManifestBestEffort();
        } else if (mutated) {
            persistManifestBestEffort();
        }
        return List.copyOf(evicted);
    }

    /** Clears the RAM read-through cache ONLY when disk-backed ({@code rootDir != null}). */
    public synchronized void clearMemoryCache() {
        requireOpen();
        if (rootDir != null) {
            memCache.clear();
        }
    }

    /**
     * Called at the server's batch boundary. Never wait for a previous write in the tick.
     * Changes made during a write stay dirty for the next batch, as do failed snapshots.
     */
    public synchronized void flushPendingAsync() {
        requireOpen();
        if (manifestWriter == null || !manifestWrite.isDone()) return;
        if (!manifestDirty && !manifestWrite.isCompletedExceptionally()) return;
        Path target = manifestV2Path();
        ManifestSnapshot snapshot = snapshotManifest();
        // This worker must never acquire the store monitor. flush/close may wait for it.
        manifestWrite = CompletableFuture.runAsync(() -> {
            try {
                writeManifestAtomic(target, encodeManifestV2(snapshot));
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, manifestWriter).whenComplete((ignored, failure) -> {
            if (failure != null) {
                System.getLogger(ContentAssetStore.class.getName()).log(System.Logger.Level.WARNING,
                        "Failed to write " + target + ", will retry", failure);
            }
        });
        manifestDirty = false;
    }

    /** Synchronously flushes {@code manifest.v2} atomically to disk when disk-backed. */
    public synchronized void flush() throws IOException {
        requireOpen();
        if (rootDir == null) {
            return;
        }
        // Drain older snapshots before replacing the file, even when the last write failed.
        if (!manifestWrite.isDone()) manifestWrite.handle((ok, failure) -> null).join();
        if (manifestWriter != null && !manifestDirty && !manifestWrite.isCompletedExceptionally()
                && Files.isRegularFile(manifestV2Path())) {
            return;
        }
        writeManifestAtomic(manifestV2Path(), encodeManifestV2(snapshotManifest()));
        manifestWrite = CompletableFuture.completedFuture(null);
        manifestDirty = false;
    }

    /**
     * Flushes {@code manifest.v2} synchronously, releases disk-backed RAM cache, and marks this store closed.
     * Idempotent when called multiple times. All subsequent I/O and mutating calls throw {@link IllegalStateException}.
     */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        if (rootDir != null) {
            try {
                flush();
            } catch (IOException e) {
                System.getLogger(ContentAssetStore.class.getName()).log(System.Logger.Level.WARNING,
                        "Failed to flush " + manifestV2Path() + " on close", e);
            } finally {
                if (manifestWriter != null) manifestWriter.shutdown();
            }
            memCache.clear();
        }
        closed = true;
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("ContentAssetStore is closed");
        }
    }

    private int effectiveRefCountLocked(AssetHash hash, MutableMeta meta) {
        Set<String> owners = ownersByHash.get(hash);
        int ownerRefs = owners == null ? 0 : owners.size();
        return ownerRefs + Math.max(0, meta.legacyRefCount);
    }

    private static String validateOwnerKey(String ownerKey) {
        Objects.requireNonNull(ownerKey, "ownerKey");
        if (ownerKey.isBlank()) {
            throw new IllegalArgumentException("ownerKey must not be blank");
        }
        return ownerKey;
    }

    private Path manifestV2Path() {
        return rootDir.resolve(MANIFEST_V2_FILENAME);
    }

    private Path manifestV1Path() {
        return rootDir.resolve(MANIFEST_V1_FILENAME);
    }

    private Path legacyManifestPath() {
        return rootDir.resolve(LEGACY_MANIFEST_FILENAME);
    }

    private void loadIndexAndScanDisk() {
        if (rootDir == null || !Files.isDirectory(rootDir)) {
            return;
        }
        long now = clockMs.getAsLong();
        boolean migratedFromLegacy = false;

        Path v2 = manifestV2Path();
        Path v1 = manifestV1Path();
        Path legacyIdx = legacyManifestPath();
        if (Files.isRegularFile(v2)) {
            loadManifestFile(v2, now);
        } else if (Files.isRegularFile(v1)) {
            loadManifestFile(v1, now);
            migratedFromLegacy = true;
        } else if (Files.isRegularFile(legacyIdx)) {
            loadManifestFile(legacyIdx, now);
            migratedFromLegacy = true;
        }

        // Reconcile metadata against restored owner leases so leased/referenced entries are never marked released.
        for (var e : metadata.entrySet()) {
            AssetHash hash = e.getKey();
            MutableMeta m = e.getValue();
            if (!m.kind.gcEligible()) {
                m.gcEligible = false;
                m.unreferencedSinceMs = 0L;
            }
            if (effectiveRefCountLocked(hash, m) > 0) {
                m.explicitlyReleased = false;
                m.unreferencedSinceMs = 0L;
            }
        }

        boolean discoveredNew = false;
        for (AssetKind kind : DISK_SCAN_ORDER) {
            Path sub = rootDir.resolve(kind.subDir());
            if (!Files.isDirectory(sub)) {
                continue;
            }
            String ext = kind.extension();
            try (Stream<Path> files = Files.list(sub)) {
                for (Path p : (Iterable<Path>) files::iterator) {
                    if (!Files.isRegularFile(p)) {
                        continue;
                    }
                    String name = p.getFileName().toString();
                    if (!name.endsWith(ext)) {
                        continue;
                    }
                    String hex = name.substring(0, name.length() - ext.length());
                    if (hex.length() != 64) {
                        continue;
                    }
                    try {
                        AssetHash hash = new AssetHash(hex);
                        MutableMeta existing = metadata.get(hash);
                        if (existing != null) {
                            if (!kind.gcEligible() && (existing.kind.gcEligible() || existing.gcEligible)) {
                                long size = Files.size(p);
                                if (size > 0L && size <= kind.maxBytes() && size == existing.sizeBytes) {
                                    existing.kind = kind;
                                    existing.gcEligible = false;
                                    existing.unreferencedSinceMs = 0L;
                                    discoveredNew = true;
                                }
                            }
                            continue;
                        }
                        long size = Files.size(p);
                        if (size <= 0L || size > kind.maxBytes()) {
                            continue;
                        }
                        // Unindexed pre-existing disk assets start unreleased so GC never wipes live/upgraded saves.
                        MutableMeta m = new MutableMeta(kind, (int) size, now);
                        metadata.put(hash, m);
                        discoveredNew = true;
                    } catch (IllegalArgumentException | IOException ignored) {
                        // Ignore stray non-hash files
                    }
                }
            } catch (IOException ignored) {
                // Best-effort scan
            }
        }
        if (migratedFromLegacy || discoveredNew) {
            persistManifestBestEffort();
        }
    }

    private void loadManifestFile(Path file, long now) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return;
        }
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            if (line.startsWith("#")) {
                if (line.startsWith("# manifestVersion=")) {
                    try {
                        long parsedVer = Long.parseLong(line.substring("# manifestVersion=".length()).trim());
                        if (parsedVer > manifestVersion) {
                            manifestVersion = parsedVer;
                        }
                    } catch (NumberFormatException ignored) {
                        // Isolate bad header line
                    }
                }
                continue;
            }
            try {
                String[] parts = line.split("\\|", -1);
                if (parts.length == 0) {
                    continue;
                }
                if ("B".equals(parts[0])) {
                    parseBlobLineV2(parts, now);
                } else if ("L".equals(parts[0])) {
                    parseLeaseLineV2(parts);
                } else if (parts.length >= 5) {
                    parseLegacyBlobLine(parts, now);
                }
            } catch (Exception ignored) {
                // Isolate malformed manifest line without discarding subsequent valid lines
            }
        }
    }

    private void parseBlobLineV2(String[] parts, long now) throws IOException {
        if (parts.length < 7) {
            return;
        }
        AssetKind kind = AssetKind.valueOf(parts[1]);
        AssetHash hash = new AssetHash(parts[2]);
        int size = Integer.parseInt(parts[3]);
        int legacyRefs = Math.max(0, Integer.parseInt(parts[4]));
        long unrefSince = Long.parseLong(parts[5]);
        boolean released = "1".equals(parts[6]);
        boolean gcEligible = kind.gcEligible() && (parts.length < 8 || "1".equals(parts[7]));
        if (size <= 0 || size > kind.maxBytes()) {
            return;
        }
        Path blob = blobPath(kind, hash);
        if (!Files.isRegularFile(blob) || Files.size(blob) != size) {
            return;
        }
        MutableMeta m = new MutableMeta(kind, size, now);
        m.legacyRefCount = legacyRefs;
        m.gcEligible = gcEligible;
        m.explicitlyReleased = released && legacyRefs == 0;
        m.unreferencedSinceMs = (m.gcEligible && m.explicitlyReleased)
                ? (unrefSince > 0L ? unrefSince : now)
                : 0L;
        metadata.put(hash, m);
    }

    private void parseLeaseLineV2(String[] parts) {
        if (parts.length < 3) {
            return;
        }
        String ownerKey = decodeOwnerKey(parts[1]);
        if (ownerKey.isBlank()) {
            return;
        }
        AssetHash hash = new AssetHash(parts[2]);
        leasesByOwner.computeIfAbsent(ownerKey, k -> new LinkedHashSet<>()).add(hash);
        ownersByHash.computeIfAbsent(hash, k -> new LinkedHashSet<>()).add(ownerKey);
    }

    private void parseLegacyBlobLine(String[] parts, long now) throws IOException {
        AssetKind kind = AssetKind.valueOf(parts[0]);
        AssetHash hash = new AssetHash(parts[1]);
        int size = Integer.parseInt(parts[2]);
        int refs = Math.max(0, Integer.parseInt(parts[3]));
        if (size <= 0 || size > kind.maxBytes()) {
            return;
        }
        Path blob = blobPath(kind, hash);
        if (!Files.isRegularFile(blob) || Files.size(blob) != size) {
            return;
        }
        MutableMeta m = new MutableMeta(kind, size, now);
        m.legacyRefCount = refs;
        m.gcEligible = kind.gcEligible();
        // Legacy v1 manifests did not distinguish unreleased vs explicitly released blobs; default safe (unreleased).
        m.explicitlyReleased = false;
        m.unreferencedSinceMs = 0L;
        metadata.put(hash, m);
    }

    private MutableMeta probeDiskForHashLocked(AssetHash hash, boolean persist) {
        if (rootDir == null || hash == null) {
            return null;
        }
        long now = clockMs.getAsLong();
        for (AssetKind kind : DISK_SCAN_ORDER) {
            Path p = blobPath(kind, hash);
            if (Files.isRegularFile(p)) {
                try {
                    long size = Files.size(p);
                    if (size > 0L && size <= kind.maxBytes()) {
                        MutableMeta m = new MutableMeta(kind, (int) size, now);
                        metadata.put(hash, m);
                        if (persist) {
                            persistManifestBestEffort();
                        }
                        return m;
                    }
                } catch (IOException ignored) {
                    // Continue probing
                }
            }
        }
        return null;
    }

    private void persistManifestBestEffort() {
        if (rootDir == null) {
            return;
        }
        if (manifestWriter != null) {
            manifestDirty = true;
            return;
        }
        try {
            flush();
        } catch (IOException ignored) {
            // Best-effort index persistence; disk scan still recovers blobs on restart
        }
    }

    private record ManifestBlob(AssetHash hash, AssetKind kind, int sizeBytes, int legacyRefCount,
                                long unreferencedSinceMs, boolean explicitlyReleased, boolean gcEligible) {}

    private record ManifestSnapshot(long version, List<ManifestBlob> blobs, Map<String, Set<AssetHash>> leases) {}

    private ManifestSnapshot snapshotManifest() {
        List<ManifestBlob> blobs = new ArrayList<>(metadata.size());
        metadata.forEach((hash, m) -> blobs.add(new ManifestBlob(hash, m.kind, m.sizeBytes,
                m.legacyRefCount, m.unreferencedSinceMs, m.explicitlyReleased, m.gcEligible)));
        // Lease sets are privately owned and replaced wholesale after startup, never edited in place.
        return new ManifestSnapshot(manifestVersion, blobs, new LinkedHashMap<>(leasesByOwner));
    }

    private static byte[] encodeManifestV2(ManifestSnapshot snapshot) {
        int estBytes = snapshot.blobs.size() * 104 + snapshot.leases.size() * 96 + 64;
        StringBuilder sb = new StringBuilder(estBytes);
        sb.append("# HeXie ContentAssetStore v2\n");
        sb.append("# manifestVersion=").append(snapshot.version).append('\n');
        for (ManifestBlob m : snapshot.blobs) {
            sb.append("B|")
                    .append(m.kind.name()).append('|')
                    .append(m.hash.hex()).append('|')
                    .append(m.sizeBytes).append('|')
                    .append(Math.max(0, m.legacyRefCount)).append('|')
                    .append(m.unreferencedSinceMs).append('|')
                    .append(m.explicitlyReleased ? '1' : '0').append('|')
                    .append(m.gcEligible && m.kind.gcEligible() ? '1' : '0')
                    .append('\n');
        }
        for (var e : snapshot.leases.entrySet()) {
            String encodedOwner = encodeOwnerKey(e.getKey());
            for (AssetHash h : e.getValue()) {
                sb.append("L|").append(encodedOwner).append('|').append(h.hex()).append('\n');
            }
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private Path blobPath(AssetKind kind, AssetHash hash) {
        Path resolved = rootDir.resolve(kind.subDir()).resolve(hash.hex() + kind.extension()).normalize();
        if (!resolved.startsWith(rootDir)) {
            throw new IllegalArgumentException("Resolved asset path escaped rootDir: " + hash);
        }
        return resolved;
    }

    /**
     * Strictly append-only blob write: temp file ({@code CREATE_NEW}) + atomic move WITHOUT
     * {@code REPLACE_EXISTING}. Existing immutable content-addressed blobs are NEVER overwritten.
     */
    private static void writeBlobAppendOnly(Path target, byte[] bytes) throws IOException {
        if (Files.exists(target)) {
            return;
        }
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmpDir = parent != null ? parent : Path.of(".");
        Path tmp = tmpDir.resolve(".tmp-" + UUID.randomUUID() + ".blob");
        try {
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
            // Strictly append-only: concurrent creator already materialized this immutable digest.
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void copyBlobAppendOnly(Path target, Path source) throws IOException {
        if (Files.exists(target)) {
            return;
        }
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmpDir = parent != null ? parent : Path.of(".");
        Path tmp = tmpDir.resolve(".tmp-" + UUID.randomUUID() + ".blob");
        try {
            Files.copy(source, tmp);
            if (Files.exists(target)) {
                return;
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, target);
            }
        } catch (FileAlreadyExistsException ignored) {
            // Strictly append-only
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** Atomic crash-safe write for mutable {@code manifest.v2} metadata. */
    private static void writeManifestAtomic(Path target, byte[] bytes) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmpDir = parent != null ? parent : Path.of(".");
        Path tmp = tmpDir.resolve(".tmp-" + UUID.randomUUID() + ".manifest");
        try {
            Files.write(tmp, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static String encodeOwnerKey(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '%' || c == '|' || c < 0x20 || c == 0x7F) {
                sb.append('%')
                        .append(HEX_UPPER[(c >>> 4) & 0xF])
                        .append(HEX_UPPER[c & 0xF]);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String decodeOwnerKey(String encoded) {
        if (encoded.indexOf('%') < 0) {
            return encoded;
        }
        StringBuilder sb = new StringBuilder(encoded.length());
        for (int i = 0; i < encoded.length(); i++) {
            char c = encoded.charAt(i);
            if (c == '%') {
                if (i + 2 >= encoded.length()) {
                    throw new IllegalArgumentException("Truncated percent escape in owner key");
                }
                int hi = asciiHexValue(encoded.charAt(i + 1));
                int lo = asciiHexValue(encoded.charAt(i + 2));
                if (hi < 0 || lo < 0) {
                    throw new IllegalArgumentException("Invalid hex escape in owner key");
                }
                sb.append((char) ((hi << 4) | lo));
                i += 2;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int asciiHexValue(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }
}
