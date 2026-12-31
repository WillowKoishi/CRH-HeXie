package dev.hexie.renderer.parse;

import dev.hexie.renderer.Pose;
import dev.hexie.renderer.RenderKeys;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.HexieRenderEngine;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Strictly append-only persistent binary cache for Channel F sticker-modified models
 * (world-block window cutouts and carriage/structure openings+decals), stored under
 * {@code .minecraft/hexie_cache/models/sticker_modified/*.hxsm}.
 *
 * <ul>
 *   <li>Strictly append-only in both RAM and disk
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

    private static final int FORMAT_VERSION = MeshCacheCodec.OPENING.baseVersion;
    private static final int KIND_WORLD_BLOCK = 1;
    private static final int KIND_STRUCTURE = 2;

    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    // The original carriage mesh owns its last cut. Releasing it frees both meshes.
    record CarriageCut(CacheKey key, CompiledMesh result) {}

    /** Share a single build per key. Preview lookups only consult completed values. */
    private static final class CutCache<T> {
        private final ConcurrentHashMap<CacheKey, T> ready = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<CacheKey, CompletableFuture<T>> pending = new ConcurrentHashMap<>();
        private final Function<Path, T> read;
        private final BiConsumer<Path, T> save;

        CutCache(Function<Path, T> read, BiConsumer<Path, T> save) {
            this.read = read;
            this.save = save;
        }

        T resolve(CacheKey key, Supplier<T> build) {
            var task = new CompletableFuture<T>();
            var previous = pending.putIfAbsent(key, task);
            if (previous != null) {
                try {
                    return previous.join();
                } catch (CompletionException failed) {
                    T retry = ready.get(key);
                    return retry == null ? build.get() : retry;
                }
            }
            try {
                // Another worker may have published a value since the caller's RAM lookup.
                T result = ready.get(key);
                if (result == null) {
                    Path path = fileFor(key);
                    T disk = read.apply(path);
                    result = disk == null ? build.get() : disk;
                    ready.put(key, result);
                    if (disk == null) save.accept(path, result);
                }
                task.complete(result);
                return result;
            } catch (Throwable failure) {
                task.completeExceptionally(failure);
                throw failure;
            } finally {
                pending.remove(key, task);
            }
        }
    }

    private static final CutCache<WorldCutResult> WORLD_CACHE = new CutCache<>(
            StickerModifiedModelCache::loadWorld, (path, result) -> {
                if (result.modified()) saveAsync(path, KIND_WORLD_BLOCK, 1,
                        result.cutHost(), result.windowFrame(), result.windowGlass());
            });
    private static final CutCache<CompiledMesh> STRUCTURE_CACHE = new CutCache<>(
            StickerModifiedModelCache::loadStructure, (path, mesh) -> {
                if (!mesh.isEmpty()) saveAsync(path, KIND_STRUCTURE, 0, mesh);
            });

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
        HexieRenderEngine.setOpeningMeshResolver(
                (HexieRenderEngine.ParallelOpeningResolver) StickerModifiedModelCache::getOrBuildStructureWithOpenings);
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
        WORLD_CACHE.ready.clear();
        STRUCTURE_CACHE.ready.clear();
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
    public static WorldCutResult getOrCutWorldBlock(CompiledMesh host, List<WindowOp> ops, boolean persistToCache) {
        if (host == null || host.isEmpty() || ops == null || ops.isEmpty()) {
            CompiledMesh clean = stripBackProbesAndCanonicalize(host);
            return new WorldCutResult(clean, CompiledMesh.EMPTY, CompiledMesh.EMPTY, false);
        }

        CacheKey key = hashWorldBlock(host, ops);
        WorldCutResult ramHit = WORLD_CACHE.ready.get(key);
        if (ramHit != null) {
            return ramHit;
        }

        if (!persistToCache || !host.diskCacheable()) {
            WorldCutResult preview = computeWorldBlockCut(host, ops);
            return new WorldCutResult(preview.cutHost().withoutDiskCache(), preview.windowFrame().withoutDiskCache(),
                    preview.windowGlass().withoutDiskCache(), preview.modified());
        }

        return WORLD_CACHE.resolve(key, () -> computeWorldBlockCut(host, ops));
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

        boolean committed = persistToCache && !isAnyOpeningTransient(openings);
        boolean effectivePersist = committed && host.diskCacheable();
        CacheKey key = hashStructureOpenings(host, openings);
        CompiledMesh ramHit = STRUCTURE_CACHE.ready.get(key);
        if (ramHit != null) {
            return ramHit;
        }

        if (!effectivePersist) {
            var target = openings.getFirst().target();
            boolean shell = committed && target != null && target.geometryId() != null
                    && target.geometryId().startsWith("carriage_body:");
            if (!shell) return computeStructureWithOpenings(host, openings).withoutDiskCache();
            // Two copies of the same carriage may arrive in the same frame. Serialize
            // only this shell, without holding the global cache or the render engine.
            synchronized (host) {
                CarriageCut previous = host.carriageCut;
                if (previous != null && previous.key().equals(key)) return previous.result();
                CompiledMesh result = computeStructureWithOpenings(host, openings).withoutDiskCache();
                host.carriageCut = new CarriageCut(key, result);
                return result;
            }
        }

        return STRUCTURE_CACHE.resolve(key, () -> computeStructureWithOpenings(host, openings));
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
        return cutStructure(host, openings, true);
    }

    /** Fallback for renderers without a cache resolver. Preserve face order and skip all cache I/O. */
    public static CompiledMesh applyOpeningsInOrder(CompiledMesh host, List<StructureRevision.OpeningRequest> openings) {
        return openings.isEmpty() ? host : cutStructure(host, openings, false);
    }

    private static CompiledMesh cutStructure(CompiledMesh host, List<StructureRevision.OpeningRequest> openings,
                                             boolean canonical) {
        CompiledMesh curHost = host;
        List<CompiledMesh> overlayParts = new ArrayList<>(openings.size());
        boolean overlayOnly = true;
        CoplanarLayerCutter.WindowBatch batch = null;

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
                CompiledMesh decal = DecalProjector.project(curHost, frame, spec, batch);
                if (!decal.isEmpty()) overlayParts.add(decal);
            } else {
                overlayOnly = false;
                ParametricWindowSpec winSpec = ParametricWindowSpec.fromOpening(req);
                if (batch == null && curHost.triangles().size() >= 256 && openings.size() - i >= 4) {
                    batch = new CoplanarLayerCutter.WindowBatch(curHost);
                }
                if (batch != null) {
                    batch.add(frame, winSpec, overlayParts);
                    continue;
                }
                CoplanarLayerCutter.CutResult cut = CoplanarLayerCutter.cutAndBuildWindow(curHost, frame, winSpec);
                curHost = cut.cutHost();
                if (!cut.windowFrame().isEmpty()) overlayParts.add(cut.windowFrame());
                if (!cut.windowGlass().isEmpty()) overlayParts.add(cut.windowGlass());
            }
        }

        if (batch != null) curHost = batch.finish();
        if (!overlayOnly) {
            var base = canonical ? stripBackProbes(curHost) : curHost;
            if (overlayParts.isEmpty()) return canonical ? canonicalOnce(base) : base;
            if (!base.isEmpty()) overlayParts.addFirst(base);
        }
        if (canonical) return mergeAndCanonicalize(overlayParts);
        return overlayParts.size() == 1 ? overlayParts.getFirst() : CompiledMesh.merge(overlayParts);
    }

    private static CompiledMesh stripBackProbes(CompiledMesh mesh) {
        if (mesh == null || mesh.isEmpty()) return CompiledMesh.EMPTY;
        var faces = mesh.triangles();
        List<CompiledMesh.Tri> kept = null;
        for (int i = 0; i < faces.size(); i++) {
            var face = faces.get(i);
            if (BACK_PROBE_MATERIAL.equals(face.materialId())) {
                if (kept == null) {
                    kept = new ArrayList<>(faces.size());
                    kept.addAll(faces.subList(0, i));
                }
            } else if (kept != null) {
                kept.add(face);
            }
        }
        return kept == null ? mesh : mesh.withTriangles(kept);
    }

    private static CompiledMesh stripBackProbesAndCanonicalize(CompiledMesh mesh) {
        return canonicalOnce(stripBackProbes(mesh));
    }

    private static CompiledMesh mergeAndCanonicalize(List<CompiledMesh> parts) {
        if (parts == null || parts.isEmpty()) return CompiledMesh.EMPTY;
        if (parts.size() == 1) return canonicalOnce(parts.getFirst());
        return CompiledMesh.mergeAndBake(parts);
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
            boolean styledWalls = false;
            for (int i = 0; i < n; i++) {
                CompiledMesh.Tri t = tris.get(i);
                mixInt(t.originalFaceId());
                styledWalls |= t.originalFaceId() < 0 || t.translucent();
                // Identical surfaces can belong to different cells (offset panels, overlapping shells).
                var cell = t.sourceCell();
                if (cell != null) {
                    // Older files discarded cell ownership. Only tagged hosts need a new cache key.
                    mixInt(0x43454c4c);
                    mixLong(((long) cell.x() << 32) | (cell.y() & 0xffffffffL));
                    mixInt(cell.z());
                }
                mixString(t.materialId());
                long meta = ((long) t.argb() << 1) | (t.translucent() ? 1L : 0L);
                mixLong(meta);
                mixVertex(t.a());
                mixVertex(t.b());
                mixVertex(t.c());
            }
            Set<Integer> seams = mesh.seamVertices();
            int seamCount = seams.size();
            // Ignore older cuts that dropped seams or reset the style of newly exposed walls.
            if (styledWalls || seamCount > 0) mixInt(0x57414c4c);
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
        h.mixMesh(host);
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
            h.mixInt(s.frameSide());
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
        h.mixMesh(host);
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
                long kh = RenderKeys.nameHash(k);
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

    private static WorldCutResult loadWorld(Path path) {
        var payload = load(path, KIND_WORLD_BLOCK, 3);
        if (payload == null) return null;
        var meshes = payload.meshes();
        return new WorldCutResult(meshes[0], meshes[1], meshes[2], (payload.flags() & 1) != 0);
    }

    private static CompiledMesh loadStructure(Path path) {
        var payload = load(path, KIND_STRUCTURE, 1);
        return payload == null ? null : payload.meshes()[0];
    }

    private static MeshCacheCodec.Payload load(Path file, int kind, int meshCount) {
        try {
            if (file == null || !Files.isRegularFile(file) || Files.size(file) > MeshCacheCodec.MAX_BYTES) return null;
            return MeshCacheCodec.OPENING.decode(Files.readAllBytes(file), kind, meshCount, null);
        } catch (IOException | SecurityException unavailable) {
            return null;
        }
    }

    private static void saveAsync(Path file, int kind, int flags, CompiledMesh... meshes) {
        if (file == null) return;
        IO_POOL.execute(() -> {
            try {
                if (Files.exists(file)) return;
                ByteBuffer buf = MeshCacheCodec.OPENING.encode(kind, flags, meshes);
                if (buf != null) writeAppendOnlyFile(file, buf);
            } catch (IOException | SecurityException unavailable) {
                // The generated mesh is already available in RAM.
            }
        });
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
