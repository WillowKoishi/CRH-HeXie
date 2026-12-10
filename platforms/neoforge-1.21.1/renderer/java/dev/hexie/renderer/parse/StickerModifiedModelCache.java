package dev.hexie.renderer.parse;

import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.HexieRenderEngine;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Strictly append-only persistent binary cache for Channel F sticker-modified models
 * (world-block window cutouts and carriage/structure openings+decals), stored under
 * {@code .minecraft/hexie_cache/models/sticker_modified/*.hxsm}.
 *
 * <ul>
 *   <li>Strictly append-only in both RAM ({@link ConcurrentHashMap#putIfAbsent}) and disk
 *       ({@code CREATE_NEW} temp file + {@code ATOMIC_MOVE} without {@code REPLACE_EXISTING}):
 *       ZERO LRU eviction, ZERO size-cap eviction, ZERO overwrite, ZERO deletion of target
 *       cache files, and ZERO chunk-unload/logout eviction.</li>
 *   <li>Corrupt or incompatible {@code .hxsm} files fall back cleanly to in-memory CSG rebuild
 *       without deleting or overwriting disk files.</li>
 *   <li>Gizmo-drag transient edits ({@code persistToCache == false} or parameter
 *       {@code "transient" > 0.5}) compute strictly in memory without inserting into persistent
 *       RAM maps or writing {@code .hxsm} disk files.</li>
 *   <li>Uses a fast allocation-free incremental 128-bit geometric hash and restores meshes via
 *       {@link CompiledMesh#ofCanonical} to eliminate redundant {@code canonicalize()} passes.</li>
 * </ul>
 */
public final class StickerModifiedModelCache {
    /** Internal material sentinel for unculled back-face depth probes stripped after CSG. */
    public static final String BACK_PROBE_MATERIAL = "__hexie_back_probe__";
    /** Opening parameter key indicating a mid-drag transient cutout ({@code > 0.5} skips cache persistence). */
    public static final String PARAM_TRANSIENT = "transient";

    private static final int MAGIC = 0x4858534D; // "HXSM"
    private static final int FORMAT_VERSION = 2;
    private static final int KIND_WORLD_BLOCK = 1;
    private static final int KIND_STRUCTURE = 2;

    private static final int HEADER_BYTES = 16; // magic(4) + version(4) + kind(4) + flags(4)
    private static final int MAX_TRIS_PER_MESH = 1_000_000;
    private static final int MAX_STRINGS = 4096;
    private static final int MAX_STRING_BYTES = 1024;
    private static final int MAX_SEAMS = 2_000_000;
    private static final long MAX_FILE_BYTES = 64L * 1024L * 1024L;
    private static final int TRI_FIXED_BYTES = 4 + 4 + 4 + 1 + (3 * 8 * Float.BYTES); // 109 bytes

    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    private static final ConcurrentHashMap<CacheKey, WorldCutResult> WORLD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<CacheKey, CompiledMesh> STRUCTURE_CACHE = new ConcurrentHashMap<>();

    private static volatile Path explicitCacheDir;
    private static final AtomicInteger TMP_SEQ = new AtomicInteger();

    private static final ExecutorService IO_POOL = Executors.newFixedThreadPool(
            Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() / 2)),
            r -> {
                Thread t = new Thread(r, "HeXie-StickerCacheIO");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    /** One parametric window cut operation applied in host-mesh local coordinates. */
    public record WindowOp(PlaneFrame frame, ParametricWindowSpec spec) {
        public WindowOp {
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(spec, "spec");
        }
    }

    /** Canonicalized world-block cut output (remaining host mesh + frame + translucent glass). */
    public record WorldCutResult(
            CompiledMesh cutHost,
            CompiledMesh windowFrame,
            CompiledMesh windowGlass,
            boolean modified
    ) {
        public WorldCutResult {
            cutHost = cutHost == null ? CompiledMesh.EMPTY : cutHost;
            windowFrame = windowFrame == null ? CompiledMesh.EMPTY : windowFrame;
            windowGlass = windowGlass == null ? CompiledMesh.EMPTY : windowGlass;
        }
    }

    private record CacheKey(long h1, long h2) {}

    static {
        install();
    }

    private StickerModifiedModelCache() {}

    /** Registers this cache as {@link HexieRenderEngine}'s opening/decal CSG mesh resolver. */
    public static void install() {
        HexieRenderEngine.setOpeningMeshResolver(StickerModifiedModelCache::getOrBuildStructureWithOpenings);
    }

    /** Configures an explicit persistent directory, or {@code null} to follow {@link MeshDiskCache#cacheDir()}. */
    public static void setCacheDir(Path dir) {
        explicitCacheDir = dir;
    }

    /** Resolves the persistent {@code hexie_cache/models/sticker_modified/} directory. */
    public static Path cacheDir() {
        Path d = explicitCacheDir;
        if (d != null) return d;
        return MeshDiskCache.cacheDir().resolve("sticker_modified");
    }

    /** Returns true when opening parameters carry the Gizmo-drag transient flag ({@code "transient" > 0.5}). */
    public static boolean isTransientParameters(Map<String, Double> parameters) {
        if (parameters == null || parameters.isEmpty()) return false;
        Double v = parameters.get(PARAM_TRANSIENT);
        return v != null && v > 0.5;
    }

    /** Returns true when any opening request in the list is marked transient ({@code "transient" > 0.5}). */
    public static boolean isAnyOpeningTransient(List<StructureRevision.OpeningRequest> openings) {
        if (openings == null || openings.isEmpty()) return false;
        for (int i = 0; i < openings.size(); i++) {
            if (isTransientParameters(openings.get(i).parameters())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Test-only helper simulating a cold restart by clearing the in-memory RAM maps without
     * touching or deleting any {@code .hxsm} files on disk. NEVER call in runtime code.
     */
    public static void clearMemoryForTest() {
        WORLD_CACHE.clear();
        STRUCTURE_CACHE.clear();
    }

    /** Persistent-cache lookup/build for world-block parametric window cutouts. */
    public static WorldCutResult getOrCutWorldBlock(CompiledMesh host, List<WindowOp> ops) {
        return getOrCutWorldBlock(host, ops, true);
    }

    /**
     * World-block parametric window cutout lookup/build with explicit Gizmo-drag bypass:
     * when {@code persistToCache == false}, computes strictly in memory without populating the
     * persistent RAM cache or writing {@code .hxsm} files to disk.
     */
    private static final ConcurrentHashMap<CacheKey, java.util.concurrent.CompletableFuture<WorldCutResult>> IN_FLIGHT_WORLD =
            new ConcurrentHashMap<>(64);
    private static final ConcurrentHashMap<CacheKey, java.util.concurrent.CompletableFuture<CompiledMesh>> IN_FLIGHT_STRUCTURE =
            new ConcurrentHashMap<>(64);
    private static final java.util.concurrent.atomic.AtomicBoolean PREWARM_RUNNING = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static volatile Path lastPrewarmedDir;

    public static WorldCutResult getOrCutWorldBlock(CompiledMesh host, List<WindowOp> ops, boolean persistToCache) {
        if (host == null || host.isEmpty() || ops == null || ops.isEmpty()) {
            CompiledMesh clean = stripBackProbesAndCanonicalize(host);
            return new WorldCutResult(clean, CompiledMesh.EMPTY, CompiledMesh.EMPTY, false);
        }

        CacheKey key = hashWorldBlock(host, ops);
        WorldCutResult ramHit = WORLD_CACHE.get(key);
        if (ramHit != null) {
            return ramHit;
        }

        if (!persistToCache) {
            // CP1 F-03: transient Gizmo-drag frame computes strictly in memory (zero RAM/disk persistence).
            return computeWorldBlockCut(host, ops);
        }

        // Single-producer in-flight deduplication (never holds CHM bucket lock during disk I/O or CSG).
        var own = new java.util.concurrent.CompletableFuture<WorldCutResult>();
        var existing = IN_FLIGHT_WORLD.putIfAbsent(key, own);
        if (existing != null) {
            try {
                return existing.join();
            } catch (Exception ignored) {
                WorldCutResult retry = WORLD_CACHE.get(key);
                return retry != null ? retry : computeWorldBlockCut(host, ops);
            }
        }
        try {
            WorldCutResult diskHit = loadWorldFromDisk(key);
            if (diskHit != null) {
                WorldCutResult prev = WORLD_CACHE.putIfAbsent(key, diskHit);
                WorldCutResult res = prev != null ? prev : diskHit;
                own.complete(res);
                return res;
            }
            WorldCutResult built = computeWorldBlockCut(host, ops);
            dev.hexie.renderer.mc.ClientRenderState.timings.csgBuilds.incrementAndGet();
            WorldCutResult prev = WORLD_CACHE.putIfAbsent(key, built);
            WorldCutResult result = prev != null ? prev : built;
            if (prev == null && result.modified()) {
                final CacheKey saveKey = key;
                final WorldCutResult saveVal = result;
                dev.hexie.renderer.asset.AssetScheduler.submitIo(() -> saveWorldToDisk(saveKey, saveVal));
            }
            own.complete(result);
            return result;
        } catch (Throwable t) {
            own.completeExceptionally(t);
            throw t;
        } finally {
            IN_FLIGHT_WORLD.remove(key, own);
        }
    }

    /**
     * Implements {@link dev.hexie.renderer.mc.HexieRenderEngine.OpeningMeshResolver} for carriage
     * and structure meshes with window/decal openings. Automatically detects {@code "transient" > 0.5}
     * to bypass persistent RAM and disk cache writes during Gizmo dragging.
     */
    public static CompiledMesh getOrBuildStructureWithOpenings(CompiledMesh host,
                                                               List<StructureRevision.OpeningRequest> openings) {
        return getOrBuildStructureWithOpenings(host, openings, true);
    }

    /**
     * Structure opening/decal cutout lookup/build with explicit persistence control.
     * Persistence is automatically disabled whenever {@code !persistToCache || isAnyOpeningTransient(openings)}.
     */
    public static CompiledMesh getOrBuildStructureWithOpenings(CompiledMesh host,
                                                               List<StructureRevision.OpeningRequest> openings,
                                                               boolean persistToCache) {
        if (host == null || host.isEmpty()) return CompiledMesh.EMPTY;
        if (openings == null || openings.isEmpty()) {
            return host;
        }

        boolean effectivePersist = persistToCache && !isAnyOpeningTransient(openings);
        CacheKey key = hashStructureOpenings(host, openings);
        CompiledMesh ramHit = STRUCTURE_CACHE.get(key);
        if (ramHit != null) {
            return ramHit;
        }

        if (!effectivePersist) {
            // CP1 F-03: transient Gizmo-drag frame computes strictly in memory (zero RAM/disk persistence).
            return computeStructureWithOpenings(host, openings);
        }

        var own = new java.util.concurrent.CompletableFuture<CompiledMesh>();
        var existing = IN_FLIGHT_STRUCTURE.putIfAbsent(key, own);
        if (existing != null) {
            try {
                return existing.join();
            } catch (Exception ignored) {
                CompiledMesh retry = STRUCTURE_CACHE.get(key);
                return retry != null ? retry : computeStructureWithOpenings(host, openings);
            }
        }
        try {
            CompiledMesh diskHit = loadStructureFromDisk(key);
            if (diskHit != null) {
                CompiledMesh prev = STRUCTURE_CACHE.putIfAbsent(key, diskHit);
                CompiledMesh res = prev != null ? prev : diskHit;
                own.complete(res);
                return res;
            }
            CompiledMesh built = computeStructureWithOpenings(host, openings);
            dev.hexie.renderer.mc.ClientRenderState.timings.csgBuilds.incrementAndGet();
            CompiledMesh prev = STRUCTURE_CACHE.putIfAbsent(key, built);
            CompiledMesh result = prev != null ? prev : built;
            if (prev == null && !result.isEmpty()) {
                final CacheKey saveKey = key;
                final CompiledMesh saveVal = result;
                dev.hexie.renderer.asset.AssetScheduler.submitIo(() -> saveStructureToDisk(saveKey, saveVal));
            }
            own.complete(result);
            return result;
        } catch (Throwable t) {
            own.completeExceptionally(t);
            throw t;
        } finally {
            IN_FLIGHT_STRUCTURE.remove(key, own);
        }
    }

    /**
     * Non-blocking world cutout probe: returns RAM-cached result immediately or schedules async CSG + disk load
     * on {@link dev.hexie.renderer.asset.AssetScheduler} (never blocks the GL render thread).
     */
    public static WorldCutResult tryGetOrScheduleWorldCutAsync(CompiledMesh host, List<WindowOp> ops,
                                                               int priority, Runnable onReady) {
        if (host == null || host.isEmpty() || ops == null || ops.isEmpty()) {
            return new WorldCutResult(stripBackProbesAndCanonicalize(host), CompiledMesh.EMPTY, CompiledMesh.EMPTY, false);
        }
        CacheKey key = hashWorldBlock(host, ops);
        WorldCutResult ramHit = WORLD_CACHE.get(key);
        if (ramHit != null) return ramHit;
        var inFlight = IN_FLIGHT_WORLD.get(key);
        if (inFlight != null && inFlight.isDone() && !inFlight.isCompletedExceptionally()) {
            return inFlight.getNow(null);
        }
        dev.hexie.renderer.asset.AssetScheduler.submitCompute(priority, () -> {
            getOrCutWorldBlock(host, ops, true);
            if (onReady != null) onReady.run();
        });
        return null;
    }

    /** Isolated latest-wins transient drag lane: computes in memory without touching persistent RAM/disk caches. */
    public static void submitTransientWorldCut(Object laneKey, CompiledMesh host, List<WindowOp> ops,
                                               java.util.function.Consumer<WorldCutResult> onLatestReady) {
        dev.hexie.renderer.asset.AssetScheduler.submitTransient(
                laneKey,
                () -> computeWorldBlockCut(host, ops),
                onLatestReady);
    }

    /**
     * Asynchronously pre-warms all existing {@code .hxsm} files from {@link #cacheDir()} into the
     * append-only RAM maps (deduplicated so duplicate triggers never scan disk twice).
     */
    public static void prewarmFromDiskAsync() {
        final Path dir = cacheDir();
        if (dir == null) return;
        if (dir.equals(lastPrewarmedDir) || !PREWARM_RUNNING.compareAndSet(false, true)) return;
        dev.hexie.renderer.asset.AssetScheduler.submitIo(() -> {
            try {
                prewarmFromDisk(dir);
                lastPrewarmedDir = dir;
            } finally {
                PREWARM_RUNNING.set(false);
            }
        });
    }

    /** Number of confirmed structure/carriage cutout meshes currently resident in the append-only RAM cache. */
    public static int cachedStructureCount() {
        return STRUCTURE_CACHE.size();
    }

    /** Live read-only view of all confirmed append-only structure/carriage cutout meshes for GPU arena pre-upload. */
    public static java.util.Collection<CompiledMesh> cachedStructureMeshes() {
        return java.util.Collections.unmodifiableCollection(STRUCTURE_CACHE.values());
    }

    private static void prewarmFromDisk(Path dir) {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.list(dir)) {
            files.forEach(file -> {
                if (!Files.isRegularFile(file)) return;
                String name = file.getFileName().toString();
                if (!name.endsWith(".hxsm")) return;
                CacheKey key = parseKeyFromFilename(name);
                if (key == null) return;
                if (WORLD_CACHE.containsKey(key) || STRUCTURE_CACHE.containsKey(key)) return;
                loadAnyIntoRam(key, file);
            });
        } catch (Exception ignored) {
            // Best-effort startup prewarm; never fails game load on I/O errors.
        }
    }

    // ---- CSG Computation ----

    private static WorldCutResult computeWorldBlockCut(CompiledMesh host, List<WindowOp> ops) {
        CompiledMesh cur = host;
        List<CompiledMesh> frameParts = null;
        List<CompiledMesh> glassParts = null;
        boolean anyModified = false;

        for (int i = 0; i < ops.size(); i++) {
            WindowOp op = ops.get(i);
            CoplanarLayerCutter.CutResult res = CoplanarLayerCutter.cutAndBuildWindow(cur, op.frame(), op.spec());
            if (res.modified()) {
                anyModified = true;
                cur = res.cutHost();
                if (!res.windowFrame().isEmpty()) {
                    if (frameParts == null) frameParts = new ArrayList<>(ops.size());
                    frameParts.add(res.windowFrame());
                }
                if (!res.windowGlass().isEmpty()) {
                    if (glassParts == null) glassParts = new ArrayList<>(ops.size());
                    glassParts.add(res.windowGlass());
                }
            }
        }

        CompiledMesh finalHost = stripBackProbesAndCanonicalize(cur);
        CompiledMesh finalFrame = mergeAndCanonicalize(frameParts);
        CompiledMesh finalGlass = mergeAndCanonicalize(glassParts);
        return new WorldCutResult(finalHost, finalFrame, finalGlass, anyModified);
    }

    private static CompiledMesh computeStructureWithOpenings(CompiledMesh host,
                                                             List<StructureRevision.OpeningRequest> openings) {
        CompiledMesh curHost = host;
        List<CompiledMesh> overlayParts = new ArrayList<>(openings.size());
        boolean overlayOnly = true;

        for (int i = 0; i < openings.size(); i++) {
            StructureRevision.OpeningRequest req = openings.get(i);
            PlaneFrame frame = PlaneFrame.fromInward(req.placement().translation(), req.inward());
            String mask = req.cutMask().orElse("");
            if (mask.startsWith("decal:") || mask.startsWith("decal_overlay:")) {
                boolean isOverlay = mask.startsWith("decal_overlay:");
                if (!isOverlay) overlayOnly = false;
                String imgId = mask.substring(isOverlay ? "decal_overlay:".length() : "decal:".length());
                Map<String, Double> p = req.parameters();
                DecalProjector.DecalSpec spec = new DecalProjector.DecalSpec(
                        imgId,
                        PlaneFrame.CardinalFace.fromNormal(frame.outward()),
                        p.getOrDefault("offsetU", 0.0),
                        p.getOrDefault("offsetV", 0.0),
                        p.getOrDefault("width", 1.0),
                        p.getOrDefault("height", 1.0),
                        p.getOrDefault("rotation", 0.0));
                CompiledMesh decal = DecalProjector.project(curHost, frame, spec);
                if (!decal.isEmpty()) overlayParts.add(decal);
            } else {
                overlayOnly = false;
                ParametricWindowSpec winSpec = ParametricWindowSpec.fromOpening(req);
                CoplanarLayerCutter.CutResult cut = CoplanarLayerCutter.cutAndBuildWindow(curHost, frame, winSpec);
                curHost = cut.cutHost();
                if (!cut.windowFrame().isEmpty()) overlayParts.add(cut.windowFrame());
                if (!cut.windowGlass().isEmpty()) overlayParts.add(cut.windowGlass());
            }
        }

        if (!overlayOnly && overlayParts.isEmpty()) {
            return stripBackProbesAndCanonicalize(curHost);
        }
        List<CompiledMesh> allParts = new ArrayList<>(1 + overlayParts.size());
        if (!overlayOnly) {
            CompiledMesh cleanHost = stripBackProbes(curHost);
            if (!cleanHost.isEmpty()) allParts.add(cleanHost);
        }
        allParts.addAll(overlayParts);
        return mergeAndCanonicalize(allParts);
    }

    private static CompiledMesh stripBackProbes(CompiledMesh mesh) {
        if (mesh == null || mesh.isEmpty()) return CompiledMesh.EMPTY;
        List<CompiledMesh.Tri> tris = mesh.triangles();
        boolean hasProbe = false;
        for (int i = 0; i < tris.size(); i++) {
            if (BACK_PROBE_MATERIAL.equals(tris.get(i).materialId())) {
                hasProbe = true;
                break;
            }
        }
        if (!hasProbe) return mesh;
        List<CompiledMesh.Tri> kept = new ArrayList<>(tris.size());
        for (int i = 0; i < tris.size(); i++) {
            CompiledMesh.Tri t = tris.get(i);
            if (!BACK_PROBE_MATERIAL.equals(t.materialId())) {
                kept.add(t);
            }
        }
        return kept.isEmpty() ? CompiledMesh.EMPTY : CompiledMesh.of(kept);
    }

    private static CompiledMesh stripBackProbesAndCanonicalize(CompiledMesh mesh) {
        return canonicalOnce(stripBackProbes(mesh));
    }

    private static CompiledMesh mergeAndCanonicalize(List<CompiledMesh> parts) {
        if (parts == null || parts.isEmpty()) return CompiledMesh.EMPTY;
        if (parts.size() == 1) return canonicalOnce(parts.getFirst());
        return CompiledMesh.merge(parts).canonicalize();
    }

    private static CompiledMesh canonicalOnce(CompiledMesh mesh) {
        if (mesh == null || mesh.isEmpty()) return CompiledMesh.EMPTY;
        return mesh.isCanonical() ? mesh : mesh.canonicalize();
    }

    // ---- Fast Allocation-Free Incremental 128-bit Geometric Hash ----

    private static final class Hasher128 {
        long h1;
        long h2;

        Hasher128(int kind) {
            this.h1 = 0xCBF29CE484222325L ^ ((long) FORMAT_VERSION << 32) ^ kind;
            this.h2 = 0x9E3779B97F4A7C15L ^ ((long) kind << 48) ^ FORMAT_VERSION;
        }

        void mixLong(long v) {
            h1 = (h1 ^ v) * 0x100000001B3L;
            h2 ^= v + 0x9E3779B97F4A7C15L + (h2 << 6) + (h2 >>> 2);
        }

        void mixInt(int v) {
            mixLong(v & 0xFFFFFFFFL);
        }

        void mixFloat(float f) {
            float clean = (f == 0.0f) ? 0.0f : f;
            mixInt(Float.floatToRawIntBits(clean));
        }

        void mixDouble(double d) {
            double clean = (d == 0.0) ? 0.0 : d;
            mixLong(Double.doubleToRawLongBits(clean));
        }

        void mixDoubleAsFloat(double d) {
            mixFloat((float) d);
        }

        void mixVecAsFloat(Vec v) {
            long px = Float.floatToRawIntBits(cleanZero((float) v.x())) & 0xFFFFFFFFL;
            long py = Float.floatToRawIntBits(cleanZero((float) v.y())) & 0xFFFFFFFFL;
            long pz = Float.floatToRawIntBits(cleanZero((float) v.z())) & 0xFFFFFFFFL;
            h1 = (h1 ^ ((px << 32) | py)) * 0x100000001B3L;
            h2 ^= ((pz << 32) | (px ^ py)) + 0x9E3779B97F4A7C15L + (h2 << 6) + (h2 >>> 2);
        }

        void mixString(String s) {
            if (s == null) {
                mixInt(-1);
                return;
            }
            int len = s.length();
            mixInt(len);
            for (int i = 0; i < len; i++) {
                long ch = s.charAt(i);
                h1 = (h1 ^ ch) * 0x100000001B3L;
                h2 ^= ch + 0x9E3779B97F4A7C15L + (h2 << 6) + (h2 >>> 2);
            }
        }

        void mixMesh(CompiledMesh mesh) {
            List<CompiledMesh.Tri> tris = mesh.triangles();
            int n = tris.size();
            mixInt(n);
            for (int i = 0; i < n; i++) {
                CompiledMesh.Tri t = tris.get(i);
                mixInt(t.originalFaceId());
                mixString(t.materialId());
                long meta = ((long) t.argb() << 1) | (t.translucent() ? 1L : 0L);
                mixLong(meta);
                mixVertex(t.a());
                mixVertex(t.b());
                mixVertex(t.c());
            }
            Set<Integer> seams = mesh.seamVertices();
            int seamCount = seams.size();
            mixInt(seamCount);
            if (seamCount > 0) {
                long seamSum = 0L;
                long seamXor = 0L;
                for (Integer idx : seams) {
                    long v = idx.intValue() & 0xFFFFFFFFL;
                    long mixed = (v ^ 0x9E3779B97F4A7C15L) * 0xBF58476D1CE4E5B9L;
                    mixed ^= (mixed >>> 31);
                    seamSum += mixed;
                    seamXor ^= Long.rotateLeft(mixed, 17) ^ v;
                }
                mixLong(seamSum);
                mixLong(seamXor);
            }
        }

        private void mixVertex(CompiledMesh.Vertex v) {
            Vec p = v.pos();
            Vec n = v.normal();
            long px = Float.floatToRawIntBits(cleanZero((float) p.x())) & 0xFFFFFFFFL;
            long py = Float.floatToRawIntBits(cleanZero((float) p.y())) & 0xFFFFFFFFL;
            long pz = Float.floatToRawIntBits(cleanZero((float) p.z())) & 0xFFFFFFFFL;
            long nx = Float.floatToRawIntBits(cleanZero((float) n.x())) & 0xFFFFFFFFL;
            long ny = Float.floatToRawIntBits(cleanZero((float) n.y())) & 0xFFFFFFFFL;
            long nz = Float.floatToRawIntBits(cleanZero((float) n.z())) & 0xFFFFFFFFL;
            long u = Float.floatToRawIntBits(cleanZero((float) v.u())) & 0xFFFFFFFFL;
            long vv = Float.floatToRawIntBits(cleanZero((float) v.v())) & 0xFFFFFFFFL;
            h1 = (h1 ^ ((px << 32) | py)) * 0x100000001B3L;
            h2 ^= ((pz << 32) | u) + 0x9E3779B97F4A7C15L + (h2 << 6) + (h2 >>> 2);
            h1 = (h1 ^ ((nx << 32) | ny)) * 0x100000001B3L;
            h2 ^= ((nz << 32) | vv) + 0x9E3779B97F4A7C15L + (h2 << 6) + (h2 >>> 2);
        }

        void mixPose(Pose p) {
            mixVecAsFloat(p.translation());
            mixDoubleAsFloat(p.x());
            mixDoubleAsFloat(p.y());
            mixDoubleAsFloat(p.z());
            mixDoubleAsFloat(p.w());
            mixDoubleAsFloat(p.sx());
            mixDoubleAsFloat(p.sy());
            mixDoubleAsFloat(p.sz());
            Pose.Matrix3 lin = p.customLinear();
            if (lin != null) {
                mixInt(1);
                mixDoubleAsFloat(lin.c00());
                mixDoubleAsFloat(lin.c10());
                mixDoubleAsFloat(lin.c20());
                mixDoubleAsFloat(lin.c01());
                mixDoubleAsFloat(lin.c11());
                mixDoubleAsFloat(lin.c21());
                mixDoubleAsFloat(lin.c02());
                mixDoubleAsFloat(lin.c12());
                mixDoubleAsFloat(lin.c22());
            } else {
                mixInt(0);
            }
        }

        CacheKey finish() {
            // Final avalanche (SplitMix64)
            long a = h1 ^ (h2 >>> 29);
            a = (a ^ (a >>> 30)) * 0xBF58476D1CE4E5B9L;
            a = (a ^ (a >>> 27)) * 0x94D049BB133111EBL;
            a = a ^ (a >>> 31);

            long b = h2 ^ (h1 << 17);
            b = (b ^ (b >>> 30)) * 0xBF58476D1CE4E5B9L;
            b = (b ^ (b >>> 27)) * 0x94D049BB133111EBL;
            b = b ^ (b >>> 31);
            return new CacheKey(a, b);
        }

        private static float cleanZero(float f) {
            return f == 0.0f ? 0.0f : f;
        }
    }

    private static CacheKey hashWorldBlock(CompiledMesh host, List<WindowOp> ops) {
        Hasher128 h = new Hasher128(KIND_WORLD_BLOCK);
        long[] prefix = host.cachedWorldHashPrefix();
        if (prefix != null) {
            h.h1 = prefix[0];
            h.h2 = prefix[1];
        } else {
            h.mixMesh(host);
            host.setCachedWorldHashPrefix(h.h1, h.h2);
        }
        h.mixInt(ops.size());
        for (int i = 0; i < ops.size(); i++) {
            WindowOp op = ops.get(i);
            PlaneFrame f = op.frame();
            h.mixVecAsFloat(f.origin());
            h.mixVecAsFloat(f.u());
            h.mixVecAsFloat(f.v());
            h.mixVecAsFloat(f.w());
            ParametricWindowSpec s = op.spec();
            h.mixInt(s.frameColorRgb());
            h.mixInt(s.glassColorRgb());
            h.mixDoubleAsFloat(s.glassAlpha());
            h.mixDoubleAsFloat(s.frameThickness());
            h.mixDoubleAsFloat(s.cornerRadius());
            h.mixDoubleAsFloat(s.width());
            h.mixDoubleAsFloat(s.height());
            h.mixInt(s.facing().ordinal());
            h.mixDoubleAsFloat(s.offsetU());
            h.mixDoubleAsFloat(s.offsetV());
        }
        return h.finish();
    }

    private static CacheKey hashStructureOpenings(CompiledMesh host, List<StructureRevision.OpeningRequest> openings) {
        Hasher128 h = new Hasher128(KIND_STRUCTURE);
        long[] prefix = host.cachedStructureHashPrefix();
        if (prefix != null) {
            h.h1 = prefix[0];
            h.h2 = prefix[1];
        } else {
            h.mixMesh(host);
            host.setCachedStructureHashPrefix(h.h1, h.h2);
        }
        h.mixInt(openings.size());
        for (int i = 0; i < openings.size(); i++) {
            StructureRevision.OpeningRequest req = openings.get(i);
            h.mixString(req.cutMask().orElse(""));
            h.mixInt(req.mode().ordinal());
            h.mixPose(req.placement());
            h.mixVecAsFloat(req.inward());
            // Order-independent, allocation-free parameter map hash (excluding transient flag)
            long sum1 = 0L;
            long xor2 = 0L;
            int paramCount = 0;
            for (Map.Entry<String, Double> e : req.parameters().entrySet()) {
                String k = e.getKey();
                if (PARAM_TRANSIENT.equals(k)) continue;
                Double val = e.getValue();
                double dv = val == null ? 0.0 : (val == 0.0 ? 0.0 : val);
                long kh = 0xCBF29CE484222325L;
                for (int c = 0; c < k.length(); c++) {
                    kh = (kh ^ k.charAt(c)) * 0x100000001B3L;
                }
                long vh = Double.doubleToRawLongBits(dv);
                long mixed = (kh ^ vh) * 0x9E3779B97F4A7C15L;
                mixed ^= (mixed >>> 33);
                sum1 += mixed;
                xor2 ^= Long.rotateLeft(mixed, 19) ^ vh;
                paramCount++;
            }
            h.mixInt(paramCount);
            h.mixLong(sum1);
            h.mixLong(xor2);
        }
        return h.finish();
    }

    // ---- Append-Only Binary Disk Persistence (.hxsm) ----

    private static Path fileFor(CacheKey key) {
        Path dir = cacheDir();
        if (dir == null) return null;
        return dir.resolve(formatHex128(key.h1, key.h2) + ".hxsm");
    }

    private static String formatHex128(long h1, long h2) {
        char[] out = new char[33];
        writeHex64(h1, out, 0);
        out[16] = '_';
        writeHex64(h2, out, 17);
        return new String(out);
    }

    private static void writeHex64(long v, char[] dst, int off) {
        for (int i = 15; i >= 0; i--) {
            dst[off + i] = HEX_DIGITS[(int) (v & 0xFL)];
            v >>>= 4;
        }
    }

    private static CacheKey parseKeyFromFilename(String filename) {
        // Expected: <16 hex>_<16 hex>.hxsm (length 38)
        if (filename.length() != 38 || filename.charAt(16) != '_' || !filename.endsWith(".hxsm")) {
            return null;
        }
        long h1 = parseHex64(filename, 0);
        long h2 = parseHex64(filename, 17);
        if (h1 == Long.MIN_VALUE && !isMinValueHex(filename, 0)) return null;
        if (h2 == Long.MIN_VALUE && !isMinValueHex(filename, 17)) return null;
        return new CacheKey(h1, h2);
    }

    private static long parseHex64(String s, int off) {
        long v = 0L;
        for (int i = 0; i < 16; i++) {
            char c = s.charAt(off + i);
            int d;
            if (c >= '0' && c <= '9') d = c - '0';
            else if (c >= 'a' && c <= 'f') d = 10 + (c - 'a');
            else if (c >= 'A' && c <= 'F') d = 10 + (c - 'A');
            else return Long.MIN_VALUE;
            v = (v << 4) | d;
        }
        return v;
    }

    private static boolean isMinValueHex(String s, int off) {
        return s.regionMatches(true, off, "8000000000000000", 0, 16);
    }

    private static WorldCutResult loadWorldFromDisk(CacheKey key) {
        Path file = fileFor(key);
        if (file == null || !Files.isRegularFile(file)) return null;
        return readWorldFile(file);
    }

    private static CompiledMesh loadStructureFromDisk(CacheKey key) {
        Path file = fileFor(key);
        if (file == null || !Files.isRegularFile(file)) return null;
        return readStructureFile(file);
    }

    private static void loadAnyIntoRam(CacheKey key, Path file) {
        try {
            byte[] raw = readBoundedFile(file);
            if (raw == null) return;
            ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            int magic = buf.getInt();
            int version = buf.getInt();
            int kind = buf.getInt();
            int flags = buf.getInt();
            if (magic != MAGIC || version != FORMAT_VERSION) return;

            String[] strings = readStringTable(buf);
            if (strings == null) return;

            if (kind == KIND_WORLD_BLOCK) {
                CompiledMesh cutHost = readCanonicalMesh(buf, strings);
                CompiledMesh winFrame = readCanonicalMesh(buf, strings);
                CompiledMesh winGlass = readCanonicalMesh(buf, strings);
                if (cutHost == null || winFrame == null || winGlass == null || buf.hasRemaining()) return;
                WorldCutResult res = new WorldCutResult(cutHost, winFrame, winGlass, (flags & 1) != 0);
                if (WORLD_CACHE.putIfAbsent(key, res) == null) {
                    prewarmLodIfLarge(cutHost);
                    prewarmLodIfLarge(winFrame);
                    prewarmLodIfLarge(winGlass);
                }
            } else if (kind == KIND_STRUCTURE) {
                CompiledMesh mesh = readCanonicalMesh(buf, strings);
                if (mesh == null || buf.hasRemaining()) return;
                if (STRUCTURE_CACHE.putIfAbsent(key, mesh) == null) {
                    prewarmLodIfLarge(mesh);
                }
            }
        } catch (Exception ignored) {
            // Strictly append-only: corrupt or incompatible files are skipped cleanly without deletion.
        }
    }

    private static void prewarmLodIfLarge(CompiledMesh mesh) {
        if (mesh != null && !mesh.isEmpty() && mesh.triangles().size() >= 64) {
            IndexedLodMesh.prewarmAsync(mesh);
        }
    }

    private static WorldCutResult readWorldFile(Path file) {
        try {
            byte[] raw = readBoundedFile(file);
            if (raw == null) return null;
            ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            int magic = buf.getInt();
            int version = buf.getInt();
            int kind = buf.getInt();
            int flags = buf.getInt();
            if (magic != MAGIC || version != FORMAT_VERSION || kind != KIND_WORLD_BLOCK) return null;
            String[] strings = readStringTable(buf);
            if (strings == null) return null;
            CompiledMesh cutHost = readCanonicalMesh(buf, strings);
            CompiledMesh winFrame = readCanonicalMesh(buf, strings);
            CompiledMesh winGlass = readCanonicalMesh(buf, strings);
            if (cutHost == null || winFrame == null || winGlass == null || buf.hasRemaining()) return null;
            return new WorldCutResult(cutHost, winFrame, winGlass, (flags & 1) != 0);
        } catch (Exception ignored) {
            // Strictly append-only: never delete target cache files on read/validation failure.
            return null;
        }
    }

    private static CompiledMesh readStructureFile(Path file) {
        try {
            byte[] raw = readBoundedFile(file);
            if (raw == null) return null;
            ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            int magic = buf.getInt();
            int version = buf.getInt();
            int kind = buf.getInt();
            buf.getInt(); // flags
            if (magic != MAGIC || version != FORMAT_VERSION || kind != KIND_STRUCTURE) return null;
            String[] strings = readStringTable(buf);
            if (strings == null) return null;
            CompiledMesh mesh = readCanonicalMesh(buf, strings);
            if (mesh == null || buf.hasRemaining()) return null;
            return mesh;
        } catch (Exception ignored) {
            // Strictly append-only: never delete target cache files on read/validation failure.
            return null;
        }
    }

    private static byte[] readBoundedFile(Path file) throws IOException {
        long size = Files.size(file);
        if (size < HEADER_BYTES + 4L || size > MAX_FILE_BYTES) return null;
        byte[] raw = Files.readAllBytes(file);
        if (raw.length < HEADER_BYTES + 4) return null;
        return raw;
    }

    private static String[] readStringTable(ByteBuffer buf) {
        if (buf.remaining() < 4) return null;
        int count = buf.getInt();
        if (count < 0 || count > MAX_STRINGS) return null;
        String[] out = new String[count];
        for (int i = 0; i < count; i++) {
            if (buf.remaining() < 2) return null;
            int len = Short.toUnsignedInt(buf.getShort());
            if (len > MAX_STRING_BYTES || buf.remaining() < len) return null;
            byte[] bytes = new byte[len];
            buf.get(bytes);
            out[i] = new String(bytes, StandardCharsets.UTF_8);
        }
        return out;
    }

    private static CompiledMesh readCanonicalMesh(ByteBuffer buf, String[] strings) {
        if (buf.remaining() < 8) return null;
        int triCount = buf.getInt();
        int seamCount = buf.getInt();
        if (triCount < 0 || triCount > MAX_TRIS_PER_MESH || seamCount < 0 || seamCount > MAX_SEAMS) {
            return null;
        }
        long required = (long) triCount * TRI_FIXED_BYTES + (long) seamCount * Integer.BYTES;
        if (buf.remaining() < required) return null;
        if (triCount == 0 && seamCount == 0) return CompiledMesh.EMPTY;

        List<CompiledMesh.Tri> tris = new ArrayList<>(triCount);
        for (int i = 0; i < triCount; i++) {
            int faceId = buf.getInt();
            int matIdx = buf.getInt();
            if (matIdx < 0 || matIdx >= strings.length) return null;
            int argb = buf.getInt();
            boolean translucent = (buf.get() & 1) != 0;

            CompiledMesh.Vertex a = readVertex(buf);
            CompiledMesh.Vertex b = readVertex(buf);
            CompiledMesh.Vertex c = readVertex(buf);
            if (a == null || b == null || c == null) return null;
            tris.add(new CompiledMesh.Tri(faceId, a, b, c, strings[matIdx], argb, translucent));
        }

        if (seamCount == 0) {
            return CompiledMesh.ofCanonical(tris);
        }
        Set<Integer> seams = new HashSet<>(seamCount * 2);
        for (int i = 0; i < seamCount; i++) {
            int seamIdx = buf.getInt();
            if (seamIdx < 0) return null;
            seams.add(seamIdx);
        }
        return CompiledMesh.ofCanonical(tris, null, seams);
    }

    private static CompiledMesh.Vertex readVertex(ByteBuffer buf) {
        float px = buf.getFloat(), py = buf.getFloat(), pz = buf.getFloat();
        float nx = buf.getFloat(), ny = buf.getFloat(), nz = buf.getFloat();
        float u = buf.getFloat(), v = buf.getFloat();
        if (!Float.isFinite(px) || !Float.isFinite(py) || !Float.isFinite(pz)
                || !Float.isFinite(nx) || !Float.isFinite(ny) || !Float.isFinite(nz)
                || !Float.isFinite(u) || !Float.isFinite(v)) {
            return null;
        }
        return new CompiledMesh.Vertex(new Vec(px, py, pz), new Vec(nx, ny, nz), u, v);
    }

    private static void saveWorldToDisk(CacheKey key, WorldCutResult val) {
        Path file = fileFor(key);
        if (file == null || Files.exists(file)) return;
        try {
            List<byte[]> stringBytes = new ArrayList<>();
            Map<String, Integer> stringIndex = new HashMap<>();
            collectMeshStrings(val.cutHost(), stringIndex, stringBytes);
            collectMeshStrings(val.windowFrame(), stringIndex, stringBytes);
            collectMeshStrings(val.windowGlass(), stringIndex, stringBytes);
            if (stringBytes.size() > MAX_STRINGS) return;

            long totalBytes = HEADER_BYTES + encodedStringTableBytes(stringBytes)
                    + encodedMeshBytes(val.cutHost())
                    + encodedMeshBytes(val.windowFrame())
                    + encodedMeshBytes(val.windowGlass());
            if (totalBytes <= HEADER_BYTES || totalBytes > MAX_FILE_BYTES) return;

            ByteBuffer buf = ByteBuffer.allocate((int) totalBytes).order(ByteOrder.LITTLE_ENDIAN);
            buf.putInt(MAGIC);
            buf.putInt(FORMAT_VERSION);
            buf.putInt(KIND_WORLD_BLOCK);
            buf.putInt(val.modified() ? 1 : 0);
            writeStringTable(buf, stringBytes);
            writeMesh(buf, val.cutHost(), stringIndex);
            writeMesh(buf, val.windowFrame(), stringIndex);
            writeMesh(buf, val.windowGlass(), stringIndex);
            buf.flip();

            writeAppendOnlyFile(file, buf);
        } catch (Exception ignored) {
            // Best-effort disk cache; never fail rendering on read-only or unavailable filesystems.
        }
    }

    private static void saveStructureToDisk(CacheKey key, CompiledMesh mesh) {
        Path file = fileFor(key);
        if (file == null || Files.exists(file)) return;
        try {
            List<byte[]> stringBytes = new ArrayList<>();
            Map<String, Integer> stringIndex = new HashMap<>();
            collectMeshStrings(mesh, stringIndex, stringBytes);
            if (stringBytes.size() > MAX_STRINGS) return;

            long totalBytes = HEADER_BYTES + encodedStringTableBytes(stringBytes) + encodedMeshBytes(mesh);
            if (totalBytes <= HEADER_BYTES || totalBytes > MAX_FILE_BYTES) return;

            ByteBuffer buf = ByteBuffer.allocate((int) totalBytes).order(ByteOrder.LITTLE_ENDIAN);
            buf.putInt(MAGIC);
            buf.putInt(FORMAT_VERSION);
            buf.putInt(KIND_STRUCTURE);
            buf.putInt(0);
            writeStringTable(buf, stringBytes);
            writeMesh(buf, mesh, stringIndex);
            buf.flip();

            writeAppendOnlyFile(file, buf);
        } catch (Exception ignored) {
            // Best-effort disk cache; never fail rendering on read-only or unavailable filesystems.
        }
    }

    private static void collectMeshStrings(CompiledMesh mesh, Map<String, Integer> index, List<byte[]> outBytes) {
        if (mesh == null || mesh.isEmpty()) return;
        for (CompiledMesh.Tri t : mesh.triangles()) {
            String mat = CompiledMesh.normalizeMaterialId(t.materialId());
            if (!index.containsKey(mat)) {
                byte[] utf8 = mat.getBytes(StandardCharsets.UTF_8);
                if (utf8.length > MAX_STRING_BYTES) {
                    throw new IllegalArgumentException("materialId too long");
                }
                index.put(mat, outBytes.size());
                outBytes.add(utf8);
            }
        }
    }

    private static long encodedStringTableBytes(List<byte[]> stringBytes) {
        long bytes = 4L;
        for (byte[] s : stringBytes) {
            bytes += 2L + s.length;
        }
        return bytes;
    }

    private static long encodedMeshBytes(CompiledMesh mesh) {
        if (mesh == null || mesh.isEmpty()) return 8L;
        return 8L + (long) mesh.triangles().size() * TRI_FIXED_BYTES
                + (long) mesh.seamVertices().size() * Integer.BYTES;
    }

    private static void writeStringTable(ByteBuffer buf, List<byte[]> stringBytes) {
        buf.putInt(stringBytes.size());
        for (byte[] s : stringBytes) {
            buf.putShort((short) s.length);
            buf.put(s);
        }
    }

    private static void writeMesh(ByteBuffer buf, CompiledMesh mesh, Map<String, Integer> stringIndex) {
        if (mesh == null || mesh.isEmpty()) {
            buf.putInt(0);
            buf.putInt(0);
            return;
        }
        List<CompiledMesh.Tri> tris = mesh.triangles();
        Set<Integer> seams = mesh.seamVertices();
        buf.putInt(tris.size());
        buf.putInt(seams.size());
        for (int i = 0; i < tris.size(); i++) {
            CompiledMesh.Tri t = tris.get(i);
            String mat = CompiledMesh.normalizeMaterialId(t.materialId());
            buf.putInt(t.originalFaceId());
            buf.putInt(stringIndex.get(mat));
            buf.putInt(t.argb());
            buf.put((byte) (t.translucent() ? 1 : 0));
            writeVertex(buf, t.a());
            writeVertex(buf, t.b());
            writeVertex(buf, t.c());
        }
        for (Integer s : seams) {
            buf.putInt(s);
        }
    }

    private static void writeVertex(ByteBuffer buf, CompiledMesh.Vertex v) {
        Vec p = v.pos();
        Vec n = v.normal();
        buf.putFloat((float) p.x()).putFloat((float) p.y()).putFloat((float) p.z());
        buf.putFloat((float) n.x()).putFloat((float) n.y()).putFloat((float) n.z());
        buf.putFloat((float) v.u()).putFloat((float) v.v());
    }

    /**
     * Strictly append-only atomic write: creates a unique {@code .tmp} file via {@code CREATE_NEW}
     * and promotes it with {@code ATOMIC_MOVE} WITHOUT {@code REPLACE_EXISTING}. Never overwrites
     * and never deletes any target {@code .hxsm} cache file.
     */
    private static void writeAppendOnlyFile(Path target, ByteBuffer content) throws IOException {
        if (Files.exists(target)) return;
        Path parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);

        Path tmp = target.resolveSibling(target.getFileName().toString()
                + "." + Long.toUnsignedString(Thread.currentThread().threadId(), 36)
                + "." + Long.toUnsignedString(System.nanoTime(), 36)
                + "." + Integer.toUnsignedString(TMP_SEQ.getAndIncrement(), 36)
                + ".tmp");
        boolean moved = false;
        try {
            try (FileChannel ch = FileChannel.open(tmp,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                while (content.hasRemaining()) {
                    ch.write(content);
                }
            }
            if (!Files.exists(target)) {
                try {
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
                    moved = true;
                } catch (FileAlreadyExistsException ignored) {
                    // Strictly append-only: keep existing cached file.
                } catch (AtomicMoveNotSupportedException ignored) {
                    try {
                        Files.move(tmp, target);
                        moved = true;
                    } catch (FileAlreadyExistsException ignored2) {
                        // Strictly append-only: keep existing cached file.
                    }
                }
            }
        } finally {
            if (!moved) {
                // Clean up ONLY our aborted transient temp file; NEVER touches target cache files.
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
            }
        }
    }
}
