package dev.hexie.renderer.parse;

import dev.hexie.renderer.Vec;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.List;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Builds indexed LOD0 geometry for all render tiers. Each model remembers its submesh ranges.
 * Stable ranges share vertex and index data across model IDs and materials.
 */
public final class IndexedLodMesh {
    public static final int FLOATS_PER_VERTEX = 14; // pos(3), normal(3), uv(2), color(4), light(2)

    public final MeshDiskCache.MeshKey contentKey;
    // Assigned before publication only. Keep the weak table key alive with its range
    // without giving preview or mutable meshes a persistent disk address.
    private MeshDiskCache.MeshKey liveKey;
    public final float[] vertices;
    public final int vertexCount;
    public final int[] indices;
    public final int lodCount;
    public final int[] lodIndexOffset;
    public final int[] lodIndexCount;
    public final float minX, minY, minZ, maxX, maxY, maxZ;
    public final float centerX, centerY, centerZ, radius;

    static final class Cache {
        final ConcurrentHashMap<Integer, Range> byStart = new ConcurrentHashMap<>(4);
        final java.util.concurrent.atomic.AtomicBoolean prepared = new java.util.concurrent.atomic.AtomicBoolean();
    }
    private static final ExecutorService PREWARM_POOL = Executors.newFixedThreadPool(
            Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)),
            r -> {
                Thread t = new Thread(r, "HeXie-MeshPrewarm");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    /** CPU mesh work only. A task must not wait on another job in this pool. */
    public static <T> CompletableFuture<T> prepareAsync(Supplier<T> task) {
        return CompletableFuture.supplyAsync(task, PREWARM_POOL);
    }

    IndexedLodMesh(float[] vertices, int vertexCount, int[] indices,
                   int lodCount, int[] lodIndexOffset, int[] lodIndexCount,
                   float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        this(null, vertices, vertexCount, indices, lodCount, lodIndexOffset, lodIndexCount,
                minX, minY, minZ, maxX, maxY, maxZ);
    }

    IndexedLodMesh(MeshDiskCache.MeshKey contentKey, float[] vertices, int vertexCount, int[] indices,
                   int lodCount, int[] lodIndexOffset, int[] lodIndexCount,
                   float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        this.contentKey = contentKey;
        this.vertices = vertices;
        this.vertexCount = vertexCount;
        this.indices = indices;
        this.lodCount = lodCount;
        this.lodIndexOffset = lodIndexOffset;
        this.lodIndexCount = lodIndexCount;
        this.minX = minX; this.minY = minY; this.minZ = minZ;
        this.maxX = maxX; this.maxY = maxY; this.maxZ = maxZ;
        this.centerX = (minX + maxX) * 0.5f;
        this.centerY = (minY + maxY) * 0.5f;
        this.centerZ = (minZ + maxZ) * 0.5f;
        float hx = (maxX - minX) * 0.5f, hy = (maxY - minY) * 0.5f, hz = (maxZ - minZ) * 0.5f;
        this.radius = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
    }

    /** The render and prewarm threads can request the same range concurrently. */
    public static IndexedLodMesh getOrBuild(CompiledMesh compiled, int start, int end) {
        if (compiled == null || end <= start) {
            return new IndexedLodMesh(new float[0], 0, new int[0], 0, new int[0], new int[0],
                    0f, 0f, 0f, 0f, 0f, 0f);
        }
        return range(compiled, start, end).load(compiled, start, end);
    }

    // Keep prewarmed data strongly until the first successful upload. Afterwards
    // the stable content address can find a resident slot without fetching arrays.
    // Temporary geometry has no such address and keeps its existing owner lifetime.
    static final class Range {
        final MeshDiskCache.MeshKey key;
        final int triangles;
        private volatile IndexedLodMesh ready;
        private volatile WeakReference<IndexedLodMesh> released;

        Range(MeshDiskCache.MeshKey key, int triangles) {
            this.key = key;
            this.triangles = triangles;
        }

        IndexedLodMesh peek() {
            IndexedLodMesh mesh = ready;
            if (mesh != null) return mesh;
            var ref = released;
            return ref == null ? null : ref.get();
        }

        IndexedLodMesh load(CompiledMesh model, int start, int end) {
            IndexedLodMesh mesh = peek();
            return mesh != null ? mesh : restore(model, start, end);
        }

        private synchronized IndexedLodMesh restore(CompiledMesh model, int start, int end) {
            IndexedLodMesh mesh = peek();
            if (mesh != null) return mesh;
            mesh = key == null ? temporary(model.triangles(), start, end)
                    : MeshDiskCache.loadIndexed(key, model.triangles(), start, end);
            ready = mesh;
            released = null;
            return mesh;
        }

        synchronized void uploaded(IndexedLodMesh mesh) {
            if (key == null || ready != mesh) return;
            released = new WeakReference<>(mesh);
            ready = null;
        }

        synchronized void prepare(CompiledMesh model, int start, int end) {
            if (ready == null && released == null) restore(model, start, end);
        }
    }

    private static Range range(CompiledMesh model, int start, int end) {
        var byStart = model.indexCache(true).byStart;
        int size = end - start;
        Range known = byStart.get(start);
        if (known != null && known.triangles == size) return known;
        return byStart.compute(start, (offset, existing) -> {
            if (existing != null && existing.triangles == size) return existing;
            return model.diskCacheable() ? MeshDiskCache.indexedRange(model.triangles(), start, end)
                    : new Range(null, size);
        });
    }

    public static UploadKey persistentUploadKey(CompiledMesh model, int start, int end, int uvMode) {
        return model.diskCacheable() && start < end
                ? new UploadKey(range(model, start, end).key, null, uvMode) : null;
    }

    public void uploaded(CompiledMesh model, int start) {
        if (contentKey == null) return;
        Cache cache = model.indexCache(false);
        Range range = cache == null ? null : cache.byStart.get(start);
        if (range != null) range.uploaded(this);
    }

    public static boolean wasUploaded(CompiledMesh model, int start, int end) {
        Cache cache = model.indexCache(false);
        Range range = cache == null ? null : cache.byStart.get(start);
        return range != null && range.triangles == end - start && range.released != null;
    }

    // Live carriage parts can share a range even when its parent is a different car or
    // a preview. Neither the mesh nor its key is kept alive solely by this table.
    private static final WeakHashMap<MeshDiskCache.MeshKey, WeakReference<IndexedLodMesh>> LIVE_RANGES =
            new WeakHashMap<>();

    private static IndexedLodMesh temporary(List<CompiledMesh.Tri> triangles, int start, int end) {
        var key = MeshDiskCache.indexedKey(triangles, start, end);
        IndexedLodMesh hit;
        synchronized (LIVE_RANGES) {
            var ref = LIVE_RANGES.get(key);
            hit = ref == null ? null : ref.get();
        }
        if (hit != null && hit.matchesSource(triangles, start, end, true)) return hit;
        var built = build(triangles, start, end, 1f);
        built.liveKey = key;
        synchronized (LIVE_RANGES) {
            var ref = LIVE_RANGES.get(key);
            var raced = ref == null ? null : ref.get();
            if (raced == null) {
                // WeakHashMap.put retains an equal old key. Use the one owned by built.
                if (ref != null) LIVE_RANGES.remove(key);
                LIVE_RANGES.put(key, new WeakReference<>(built));
            } else if (raced != hit && raced.matchesSource(triangles, start, end, true)) {
                return raced;
            }
        }
        return built;
    }

    /** Separate reference-counted ranges from persistent uploads. A transient range
     * is shared only by identity after a full vertex, normal, UV and color check. */
    public record UploadKey(MeshDiskCache.MeshKey content, IndexedLodMesh transientMesh, int uvMode) {}

    public UploadKey uploadKey(boolean persistent, int uvMode) {
        return persistent && contentKey != null
                ? new UploadKey(contentKey, null, uvMode)
                : new UploadKey(liveKey, this, uvMode);
    }

    /** Non-blocking O(1) lookup for GL prewarm: returns cached indexed mesh only if already built in RAM. */
    public static IndexedLodMesh getIfWarm(CompiledMesh compiled, int start, int end) {
        if (compiled == null || end <= start) return null;
        Cache cache = compiled.indexCache(false);
        Range range = cache == null ? null : cache.byStart.get(start);
        return range != null && range.triangles == end - start ? range.peek() : null;
    }

    /** Pre-warms lossless vertex deduplication and binary disk cache off the render thread when a model registers. */
    public static void prewarmAsync(CompiledMesh compiled) {
        if (compiled == null || compiled.isEmpty()
                || !compiled.indexCache(true).prepared.compareAndSet(false, true)) return;
        for (var sub : compiled.submeshes()) {
            if (sub.end() > sub.start() && getIfWarm(compiled, sub.start(), sub.end()) == null
                    && !wasUploaded(compiled, sub.start(), sub.end())) {
                PREWARM_POOL.execute(() -> prepareMissing(compiled));
                return;
            }
        }
    }

    private static void prepareMissing(CompiledMesh compiled) {
        try {
            for (var sub : compiled.submeshes()) {
                if (sub.end() > sub.start()) {
                    range(compiled, sub.start(), sub.end()).prepare(compiled, sub.start(), sub.end());
                }
            }
        } catch (RuntimeException failure) {
            compiled.indexCache(true).prepared.set(false);
            throw failure;
        }
    }

    public static IndexedLodMesh build(List<CompiledMesh.Tri> triangles, int start, int end, float defaultSkyLight) {
        return build(null, triangles, start, end, defaultSkyLight);
    }

    public static IndexedLodMesh build(MeshDiskCache.MeshKey contentKey, List<CompiledMesh.Tri> triangles, int start, int end, float defaultSkyLight) {
        int triCount = Math.max(0, end - start);
        if (triCount == 0) {
            return new IndexedLodMesh(contentKey, new float[0], 0, new int[0], 0, new int[0], new int[0],
                    0f, 0f, 0f, 0f, 0f, 0f);
        }

        // Lossless vertex deduplication by (pos, normal, uv, argb) -> compact indexed LOD0 + exact AABB
        int estVerts = Math.max(16, triCount);
        float[] vertBuf = new float[estVerts * FLOATS_PER_VERTEX];
        int vCount = 0;

        var vertHash = new Long2IntOpenHashMap(estVerts * 2);
        vertHash.defaultReturnValue(-1);

        int[] lod0 = new int[triCount * 3];
        int lod0Len = 0;

        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;

        for (int ti = start; ti < end; ti++) {
            CompiledMesh.Tri tri = triangles.get(ti);
            int argb = tri.argb();
            float ca = ((argb >>> 24) & 0xFF) / 255f;
            float cr = ((argb >>> 16) & 0xFF) / 255f;
            float cg = ((argb >>> 8) & 0xFF) / 255f;
            float cb = (argb & 0xFF) / 255f;

            for (int c = 0; c < 3; c++) {
                CompiledMesh.Vertex vx = c == 0 ? tri.a() : (c == 1 ? tri.b() : tri.c());
                Vec p = vx.pos(), n = vx.normal();
                float px = (float) p.x(), py = (float) p.y(), pz = (float) p.z();
                float nx = (float) n.x(), ny = (float) n.y(), nz = (float) n.z();
                float u = (float) vx.u(), v = (float) vx.v();

                if (px < minX) minX = px; if (px > maxX) maxX = px;
                if (py < minY) minY = py; if (py > maxY) maxY = py;
                if (pz < minZ) minZ = pz; if (pz > maxZ) maxZ = pz;

                long vKey = packVertHash(px, py, pz, nx, ny, nz, u, v, argb);
                int idx = vertHash.get(vKey);
                if (idx >= 0) {
                    int base = idx * FLOATS_PER_VERTEX;
                    if (!vertMatches(vertBuf, base, px, py, pz, nx, ny, nz, u, v, cr, cg, cb, ca)) {
                        idx = -1; // hash collision -> emit distinct vertex safely
                    }
                }
                if (idx < 0) {
                    idx = vCount++;
                    if (vCount * FLOATS_PER_VERTEX > vertBuf.length) {
                        vertBuf = Arrays.copyOf(vertBuf, vertBuf.length * 2);
                    }
                    int o = idx * FLOATS_PER_VERTEX;
                    vertBuf[o]      = px; vertBuf[o + 1] = py; vertBuf[o + 2] = pz;
                    vertBuf[o + 3]  = nx; vertBuf[o + 4] = ny; vertBuf[o + 5] = nz;
                    vertBuf[o + 6]  = u;  vertBuf[o + 7] = v;
                    vertBuf[o + 8]  = cr; vertBuf[o + 9] = cg; vertBuf[o + 10] = cb; vertBuf[o + 11] = ca;
                    vertBuf[o + 12] = 0f; vertBuf[o + 13] = defaultSkyLight;
                    vertHash.putIfAbsent(vKey, idx);
                }
                lod0[lod0Len++] = idx;
            }
        }

        if (vCount * FLOATS_PER_VERTEX != vertBuf.length) {
            vertBuf = Arrays.copyOf(vertBuf, vCount * FLOATS_PER_VERTEX);
        }

        return new IndexedLodMesh(contentKey, vertBuf, vCount, lod0,
                1, new int[]{0}, new int[]{lod0Len},
                minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static long packVertHash(float px, float py, float pz, float nx, float ny, float nz,
                                     float u, float v, int argb) {
        long h = 1469598103934665603L;
        h = (h ^ Math.round(px * 4096.0)) * 1099511628211L;
        h = (h ^ Math.round(py * 4096.0)) * 1099511628211L;
        h = (h ^ Math.round(pz * 4096.0)) * 1099511628211L;
        h = (h ^ Math.round(nx * 128.0)) * 1099511628211L;
        h = (h ^ Math.round(ny * 128.0)) * 1099511628211L;
        h = (h ^ Math.round(nz * 128.0)) * 1099511628211L;
        h = (h ^ Math.round(u * 8192.0)) * 1099511628211L;
        h = (h ^ Math.round(v * 8192.0)) * 1099511628211L;
        h = (h ^ argb) * 1099511628211L;
        return h;
    }

    /** Old loose files used a weaker hash. Check their indexed vertices before accepting them. */
    boolean matchesSource(List<CompiledMesh.Tri> triangles, int start, int end) {
        return matchesSource(triangles, start, end, false);
    }

    private boolean matchesSource(List<CompiledMesh.Tri> triangles, int start, int end, boolean exact) {
        if (indices.length != (end - start) * 3) return false;
        int index = 0;
        for (int i = start; i < end; i++) {
            var tri = triangles.get(i);
            int color = tri.argb();
            for (int corner = 0; corner < 3; corner++) {
                var v = corner == 0 ? tri.a() : corner == 1 ? tri.b() : tri.c();
                Vec p = v.pos(), n = v.normal();
                int base = indices[index++] * FLOATS_PER_VERTEX;
                if (exact) {
                    if (vertices[base] != (float) p.x() || vertices[base + 1] != (float) p.y()
                            || vertices[base + 2] != (float) p.z() || vertices[base + 3] != (float) n.x()
                            || vertices[base + 4] != (float) n.y() || vertices[base + 5] != (float) n.z()
                            || vertices[base + 6] != (float) v.u() || vertices[base + 7] != (float) v.v()
                            || vertices[base + 8] != ((color >>> 16) & 255) / 255f
                            || vertices[base + 9] != ((color >>> 8) & 255) / 255f
                            || vertices[base + 10] != (color & 255) / 255f
                            || vertices[base + 11] != (color >>> 24) / 255f) return false;
                } else if (!vertMatches(vertices, base,
                        (float) p.x(), (float) p.y(), (float) p.z(),
                        (float) n.x(), (float) n.y(), (float) n.z(), (float) v.u(), (float) v.v(),
                        ((color >>> 16) & 255) / 255f, ((color >>> 8) & 255) / 255f,
                        (color & 255) / 255f, (color >>> 24) / 255f)) return false;
            }
        }
        return true;
    }

    private static boolean vertMatches(float[] b, int o,
                                       float px, float py, float pz,
                                       float nx, float ny, float nz,
                                       float u, float v,
                                       float cr, float cg, float cb, float ca) {
        return Math.abs(b[o] - px) < 2.5e-4f
                && Math.abs(b[o + 1] - py) < 2.5e-4f
                && Math.abs(b[o + 2] - pz) < 2.5e-4f
                && Math.abs(b[o + 3] - nx) < 1e-2f
                && Math.abs(b[o + 4] - ny) < 1e-2f
                && Math.abs(b[o + 5] - nz) < 1e-2f
                && Math.abs(b[o + 6] - u) < 2e-4f
                && Math.abs(b[o + 7] - v) < 2e-4f
                && Math.abs(b[o + 8] - cr) < 2e-3f
                && Math.abs(b[o + 9] - cg) < 2e-3f
                && Math.abs(b[o + 10] - cb) < 2e-3f
                && Math.abs(b[o + 11] - ca) < 2e-3f;
    }
}
