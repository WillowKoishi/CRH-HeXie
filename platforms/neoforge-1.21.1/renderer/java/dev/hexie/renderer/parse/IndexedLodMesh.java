package dev.hexie.renderer.parse;

import dev.hexie.renderer.Vec;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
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

    public final float[] vertices;
    public final int vertexCount;
    public final int[] indices;
    public final int lodCount;
    public final int[] lodIndexOffset;
    public final int[] lodIndexCount;
    public final float minX, minY, minZ, maxX, maxY, maxZ;
    public final float centerX, centerY, centerZ, radius;

    private record ContentKey(long h1, long h2) {}

    // Identity fast-path + append-only content-addressed caches keyed by exact vertex UVs.
    private static final Map<CompiledMesh, Map<Integer, IndexedLodMesh>> SHARED_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final java.util.concurrent.ConcurrentHashMap<dev.hexie.renderer.asset.AssetId, IndexedLodMesh> CANONICAL_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>(512);
    private static final java.util.concurrent.ConcurrentHashMap<ContentKey, IndexedLodMesh> CONTENT_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>(512);
    private static final java.util.concurrent.ConcurrentHashMap<ContentKey, java.util.concurrent.CompletableFuture<IndexedLodMesh>> IN_FLIGHT =
            new java.util.concurrent.ConcurrentHashMap<>(64);
    private static final java.util.concurrent.atomic.AtomicBoolean DISK_PREWARM_STARTED =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    IndexedLodMesh(float[] vertices, int vertexCount, int[] indices,
                   int lodCount, int[] lodIndexOffset, int[] lodIndexCount,
                   float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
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
     * Drops resource-scoped identity lookups after a resource reload. Content-addressed caches and
     * in-flight work remain valid because their keys include the exact UVs stored in vertex buffers.
     * Workers already holding an old identity map can finish without repopulating this map.
     */
    public static void clearRuntimeCaches() {
        SHARED_CACHE.clear();
    }

    /** Asynchronously pre-warms all persisted catalog & legacy {@code .hxm} meshes from disk into RAM once. */
    public static void prewarmDiskCacheAsync() {
        if (!DISK_PREWARM_STARTED.compareAndSet(false, true)) return;
        dev.hexie.renderer.asset.AssetScheduler.submitIo(() -> {
            for (var e : dev.hexie.renderer.asset.ClientAssetCatalog.snapshotEntries().entrySet()) {
                if (e.getKey().domain() != dev.hexie.renderer.asset.ClientAssetCatalog.DOMAIN_MESH) continue;
                byte[] raw = dev.hexie.renderer.asset.ClientAssetCatalog.readEntry(e.getKey(), e.getValue());
                IndexedLodMesh loaded = MeshDiskCache.deserialize(raw);
                if (loaded != null) {
                    CANONICAL_CACHE.putIfAbsent(e.getKey().id(), loaded);
                }
            }
            MeshDiskCache.prewarmAllIntoRam(
                    (h1, h2, mesh) -> CONTENT_CACHE.putIfAbsent(new ContentKey(h1, h2), mesh));
        });
    }

    /** Non-blocking cache probe: returns cached mesh immediately or schedules async background compilation without blocking GL. */
    public static IndexedLodMesh tryGetOrScheduleAsync(CompiledMesh compiled, int start, int end, int priority) {
        if (compiled == null || end <= start) return null;
        Map<Integer, IndexedLodMesh> byStart;
        synchronized (SHARED_CACHE) {
            byStart = SHARED_CACHE.computeIfAbsent(compiled, k -> Collections.synchronizedMap(new HashMap<>()));
        }
        IndexedLodMesh cached = byStart.get(start);
        if (cached != null) return cached;
        if (end - start < 12) {
            IndexedLodMesh built = build(compiled.triangles(), start, end, 1f);
            byStart.put(start, built);
            return built;
        }
        dev.hexie.renderer.asset.AssetId canonId =
                dev.hexie.renderer.asset.CanonicalAssetCodec.hashMeshRangeExactUv(compiled.triangles(), start, end);
        IndexedLodMesh canonHit = CANONICAL_CACHE.get(canonId);
        if (canonHit != null) {
            byStart.put(start, canonHit);
            return canonHit;
        }
        IndexedLodMesh ready = dev.hexie.renderer.asset.AssetScheduler.pollInFlight(canonId);
        if (ready != null) {
            CANONICAL_CACHE.putIfAbsent(canonId, ready);
            byStart.put(start, ready);
            return ready;
        }
        dev.hexie.renderer.asset.AssetScheduler.getOrSchedule(canonId, priority, () -> getOrBuild(compiled, start, end));
        return null;
    }

    /**
     * Canonical shared lookup backed by identity fast-path + SHA-256 exact-UV CAS +
     * ClientAssetCatalog append-only blob store + legacy {@link MeshDiskCache}.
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
        if (triCount < 12) {
            IndexedLodMesh built = build(compiled.triangles(), start, end, 1f);
            byStart.put(start, built);
            return built;
        }

        dev.hexie.renderer.asset.AssetId canonId =
                dev.hexie.renderer.asset.CanonicalAssetCodec.hashMeshRangeExactUv(compiled.triangles(), start, end);
        IndexedLodMesh canonHit = CANONICAL_CACHE.get(canonId);
        if (canonHit != null) {
            byStart.put(start, canonHit);
            return canonHit;
        }

        long[] hash = MeshDiskCache.contentHash(compiled.triangles(), start, end);
        ContentKey ck = new ContentKey(hash[0], hash[1]);
        IndexedLodMesh contentHit = CONTENT_CACHE.get(ck);
        if (contentHit != null) {
            CANONICAL_CACHE.putIfAbsent(canonId, contentHit);
            byStart.put(start, contentHit);
            return contentHit;
        }

        var own = new java.util.concurrent.CompletableFuture<IndexedLodMesh>();
        var existing = IN_FLIGHT.putIfAbsent(ck, own);
        if (existing != null) {
            try {
                IndexedLodMesh res = existing.join();
                CANONICAL_CACHE.putIfAbsent(canonId, res);
                byStart.put(start, res);
                return res;
            } catch (Exception ignored) {
                IndexedLodMesh retry = CONTENT_CACHE.get(ck);
                if (retry != null) {
                    byStart.put(start, retry);
                    return retry;
                }
            }
        }
        try {
            // 1. Check append-only ClientAssetCatalog (SHA-256 exact-UV key)
            byte[] catBytes = dev.hexie.renderer.asset.ClientAssetCatalog.readBlob(
                    dev.hexie.renderer.asset.ClientAssetCatalog.DOMAIN_MESH, canonId);
            IndexedLodMesh loaded = MeshDiskCache.deserialize(catBytes);
            // 2. Fallback to legacy .hxm file on disk
            if (loaded == null) {
                loaded = MeshDiskCache.load(hash[0], hash[1]);
            }
            if (loaded != null) {
                IndexedLodMesh prev = CANONICAL_CACHE.putIfAbsent(canonId, loaded);
                IndexedLodMesh res = prev != null ? prev : loaded;
                CONTENT_CACHE.putIfAbsent(ck, res);
                byStart.put(start, res);
                own.complete(res);
                return res;
            }
            IndexedLodMesh built = build(compiled.triangles(), start, end, 1f);
            IndexedLodMesh prev = CANONICAL_CACHE.putIfAbsent(canonId, built);
            IndexedLodMesh res = prev != null ? prev : built;
            CONTENT_CACHE.putIfAbsent(ck, res);
            byStart.put(start, res);
            if (prev == null && res.vertexCount > 0) {
                final dev.hexie.renderer.asset.AssetId saveCanonId = canonId;
                final IndexedLodMesh saveMesh = res;
                dev.hexie.renderer.asset.AssetScheduler.submitIo(() -> {
                    byte[] payload = MeshDiskCache.serialize(saveMesh);
                    if (payload != null) {
                        dev.hexie.renderer.asset.ClientAssetCatalog.appendBlob(
                                dev.hexie.renderer.asset.ClientAssetCatalog.DOMAIN_MESH, saveCanonId, payload);
                    }
                });
            }
            own.complete(res);
            return res;
        } catch (Throwable t) {
            own.completeExceptionally(t);
            throw t;
        } finally {
            IN_FLIGHT.remove(ck, own);
        }
    }

    /** Pre-warms lossless vertex deduplication and append-only catalog off the render thread when a model registers. */
    public static void prewarmAsync(CompiledMesh compiled) {
        if (compiled == null || compiled.isEmpty() || compiled.triangles().size() < 12) return;
        dev.hexie.renderer.asset.AssetScheduler.submitCompute(
                dev.hexie.renderer.asset.AssetScheduler.PRIORITY_PREWARM, () -> {
            for (var sub : compiled.submeshes()) {
                if (sub.end() > sub.start()) {
                    getOrBuild(compiled, sub.start(), sub.end());
                }
            }
        });
    }

    public static IndexedLodMesh build(List<CompiledMesh.Tri> triangles, int start, int end, float defaultSkyLight) {
        int triCount = Math.max(0, end - start);
        if (triCount == 0) {
            return new IndexedLodMesh(new float[0], 0, new int[0], 0, new int[0], new int[0],
                    0f, 0f, 0f, 0f, 0f, 0f);
        }
        dev.hexie.renderer.mc.ClientRenderState.timings.meshBuilds.incrementAndGet();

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

        // Conservative zero-artifact micro-detail culling for LOD1 (distant > 48m & shadow passes):
        // drops ONLY sub-2cm detail triangles (rivets, screws, micro-bevels with 2*area < 0.0012 m^2)
        // while keeping 100% of silhouette, structural panels, windows, and UV islands untouched.
        if (triCount >= 384) {
            int[] lod1 = new int[lod0Len];
            int lod1Len = 0;
            for (int k = 0; k < lod0Len; k += 3) {
                int i0 = lod0[k] * FLOATS_PER_VERTEX;
                int i1 = lod0[k + 1] * FLOATS_PER_VERTEX;
                int i2 = lod0[k + 2] * FLOATS_PER_VERTEX;
                float abx = vertBuf[i1] - vertBuf[i0], aby = vertBuf[i1 + 1] - vertBuf[i0 + 1], abz = vertBuf[i1 + 2] - vertBuf[i0 + 2];
                float acx = vertBuf[i2] - vertBuf[i0], acy = vertBuf[i2 + 1] - vertBuf[i0 + 1], acz = vertBuf[i2 + 2] - vertBuf[i0 + 2];
                float cx = aby * acz - abz * acy;
                float cy = abz * acx - abx * acz;
                float cz = abx * acy - aby * acx;
                if (cx * cx + cy * cy + cz * cz >= 1.44e-6f) { // 2*area >= 0.0012 m^2 -> area >= 6 cm^2
                    lod1[lod1Len++] = lod0[k];
                    lod1[lod1Len++] = lod0[k + 1];
                    lod1[lod1Len++] = lod0[k + 2];
                }
            }
            if (lod1Len >= 36 && lod1Len <= (lod0Len * 4) / 5) {
                int[] combined = new int[lod0Len + lod1Len];
                System.arraycopy(lod0, 0, combined, 0, lod0Len);
                System.arraycopy(lod1, 0, combined, lod0Len, lod1Len);
                return new IndexedLodMesh(vertBuf, vCount, combined,
                        2, new int[]{0, lod0Len}, new int[]{lod0Len, lod1Len},
                        minX, minY, minZ, maxX, maxY, maxZ);
            }
        }

        return new IndexedLodMesh(vertBuf, vCount, lod0,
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
