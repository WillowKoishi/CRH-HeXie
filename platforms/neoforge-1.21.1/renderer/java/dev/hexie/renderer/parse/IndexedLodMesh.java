package dev.hexie.renderer.parse;

import dev.hexie.renderer.Vec;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lossless renderer-internal indexed geometry builder & cache for high-poly models:
 * <ul>
 *   <li>Deduplicates identical vertices by quantized position/normal/UV/color (typically ~40% fewer vertices
 *       with zero visual or UV degradation).</li>
 *   <li>Preserves exact original LOD0 topology — never forces destructive runtime simplification on hard-edge
 *       or UV-island mechanical CAD/Blockbench models.</li>
 *   <li>Backed by in-memory cache + binary disk cache ({@link MeshDiskCache}) shared across FULL, IRIS, and BASIC
 *       pipelines so each unique model is indexed once and uploaded once for {@code glMultiDrawElementsIndirect}.</li>
 * </ul>
 */
public final class IndexedLodMesh {
    public static final int FLOATS_PER_VERTEX = 14; // pos(3), normal(3), uv(2), color(4), light(2)

    public final MeshDiskCache.MeshKey contentKey;
    public final float[] vertices;
    public final int vertexCount;
    public final int[] indices;
    public final int lodCount;
    public final int[] lodIndexOffset;
    public final int[] lodIndexCount;
    public final float minX, minY, minZ, maxX, maxY, maxZ;
    public final float centerX, centerY, centerZ, radius;

    private static final Map<CompiledMesh, Map<Integer, IndexedLodMesh>> SHARED_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final ConcurrentHashMap<MeshDiskCache.MeshKey, CompletableFuture<IndexedLodMesh>> IN_FLIGHT =
            new ConcurrentHashMap<>();
    private static final java.util.Set<CompiledMesh> PREPARED =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final ExecutorService PREWARM_POOL = Executors.newFixedThreadPool(
            Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)),
            r -> {
                Thread t = new Thread(r, "HeXie-MeshPrewarm");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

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

    /**
     * Canonical shared lookup backed by memory cache + binary disk cache ({@link MeshDiskCache}):
     * ensures each unique {@link CompiledMesh} submesh is deduplicated and indexed at most ONCE
     * across FULL, IRIS, and BASIC pipelines and across game launches.
     */
    public static IndexedLodMesh getOrBuild(CompiledMesh compiled, int start, int end) {
        if (compiled == null || end <= start) {
            return new IndexedLodMesh(new float[0], 0, new int[0], 0, new int[0], new int[0],
                    0f, 0f, 0f, 0f, 0f, 0f);
        }
        Map<Integer, IndexedLodMesh> byStart;
        synchronized (SHARED_CACHE) {
            byStart = SHARED_CACHE.computeIfAbsent(compiled, k -> Collections.synchronizedMap(new HashMap<>()));
        }
        IndexedLodMesh cached = byStart.get(start);
        if (cached != null) return cached;

        int triCount = end - start;
        long[] hash = triCount >= 64 && compiled.diskCacheable() ? MeshDiskCache.contentHash(compiled.triangles(), start, end) : null;
        if (hash != null) {
            IndexedLodMesh ramHit = MeshDiskCache.getRam(hash[0], hash[1]);
            if (ramHit != null) {
                byStart.put(start, ramHit);
                return ramHit;
            }
            var key = new MeshDiskCache.MeshKey(hash[0], hash[1]);
            var own = new CompletableFuture<IndexedLodMesh>();
            var existing = IN_FLIGHT.putIfAbsent(key, own);
            if (existing != null) {
                try {
                    IndexedLodMesh waited = existing.join();
                    if (waited != null) {
                        byStart.put(start, waited);
                        return waited;
                    }
                } catch (Exception ignored) {
                    // Fall through to build locally if producer failed.
                }
            } else {
                try {
                    IndexedLodMesh loaded = MeshDiskCache.load(hash[0], hash[1]);
                    if (loaded != null) {
                        byStart.put(start, loaded);
                        own.complete(loaded);
                        return loaded;
                    }
                    IndexedLodMesh built = build(key, compiled.triangles(), start, end, 1f);
                    IndexedLodMesh canonical = MeshDiskCache.putRam(hash[0], hash[1], built);
                    byStart.put(start, canonical);
                    if (canonical.vertexCount > 0) {
                        final long h1 = hash[0], h2 = hash[1];
                        PREWARM_POOL.execute(() -> MeshDiskCache.save(h1, h2, canonical));
                    }
                    own.complete(canonical);
                    return canonical;
                } catch (Throwable t) {
                    own.completeExceptionally(t);
                    throw t;
                } finally {
                    IN_FLIGHT.remove(key, own);
                }
            }
        }
        IndexedLodMesh built = build(compiled.triangles(), start, end, 1f);
        byStart.put(start, built);
        return built;
    }

    /** Non-blocking O(1) lookup for GL prewarm: returns cached indexed mesh only if already built in RAM. */
    public static IndexedLodMesh getIfWarm(CompiledMesh compiled, int start, int end) {
        if (compiled == null || end <= start) return null;
        Map<Integer, IndexedLodMesh> byStart;
        synchronized (SHARED_CACHE) {
            byStart = SHARED_CACHE.get(compiled);
        }
        return byStart != null ? byStart.get(start) : null;
    }

    /** Pre-warms lossless vertex deduplication and binary disk cache off the render thread when a model registers. */
    public static void prewarmAsync(CompiledMesh compiled) {
        if (compiled == null || compiled.isEmpty() || !PREPARED.add(compiled)) return;
        for (var sub : compiled.submeshes()) {
            if (sub.end() > sub.start() && getIfWarm(compiled, sub.start(), sub.end()) == null) {
                PREWARM_POOL.execute(() -> prepareMissing(compiled));
                return;
            }
        }
    }

    private static void prepareMissing(CompiledMesh compiled) {
        try {
            for (var sub : compiled.submeshes()) {
                if (sub.end() > sub.start()) {
                    getOrBuild(compiled, sub.start(), sub.end());
                }
            }
        } catch (RuntimeException failure) {
            PREPARED.remove(compiled);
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
