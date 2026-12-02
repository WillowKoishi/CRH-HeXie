package dev.hexie.renderer.parse;

import dev.hexie.renderer.Vec;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Arrays;
import java.util.List;

/**
 * Renderer-internal indexed geometry + topology-preserving LOD builder for high-poly models:
 * <ul>
 *   <li>Deduplicates shared vertices by quantized position/normal/UV/color (2x-4x fewer vertices on smooth OBJ meshes).</li>
 *   <li>Detects and locks open boundary edges (window openings, door edges, thin shell rims), non-manifold junctions,
 *       and UV/normal creases so LOD simplification never tears seams or collapses thin walls.</li>
 *   <li>Generates LOD0 (exact) + optional LOD1/LOD2 index streams sharing the SAME deduplicated vertex buffer
 *       (zero extra vertex VRAM for LOD levels) ready for {@code glMultiDrawElementsIndirect}.</li>
 * </ul>
 */
public final class IndexedLodMesh {
    public static final int FLOATS_PER_VERTEX = 14; // pos(3), normal(3), uv(2), color(4), light(2)
    private static final int LOD_MIN_TRIANGLES = 384;

    public final float[] vertices;
    public final int vertexCount;
    public final int[] indices;
    public final int lodCount;
    public final int[] lodIndexOffset;
    public final int[] lodIndexCount;
    public final float minX, minY, minZ, maxX, maxY, maxZ;
    public final float centerX, centerY, centerZ, radius;

    private IndexedLodMesh(float[] vertices, int vertexCount, int[] indices,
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

    public static IndexedLodMesh build(List<CompiledMesh.Tri> triangles, int start, int end, float defaultSkyLight) {
        int triCount = Math.max(0, end - start);
        if (triCount == 0) {
            return new IndexedLodMesh(new float[0], 0, new int[0], 0, new int[0], new int[0],
                    0f, 0f, 0f, 0f, 0f, 0f);
        }

        // 1. Deduplicate vertices by (pos, normal, uv, argb) and assign position-only IDs for seam/boundary locking
        int estVerts = Math.max(16, triCount);
        float[] vertBuf = new float[estVerts * FLOATS_PER_VERTEX];
        int[] posIdOfVert = new int[estVerts];
        int vCount = 0;

        var vertHash = new Long2IntOpenHashMap(estVerts * 2);
        vertHash.defaultReturnValue(-1);
        var posHash = new Long2IntOpenHashMap(estVerts);
        posHash.defaultReturnValue(-1);
        int nextPosId = 0;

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

                long pKey = packPosKey(px, py, pz);
                int pid = posHash.get(pKey);
                if (pid < 0) {
                    pid = nextPosId++;
                    posHash.put(pKey, pid);
                }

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
                    if (vCount > posIdOfVert.length) {
                        posIdOfVert = Arrays.copyOf(posIdOfVert, posIdOfVert.length * 2);
                    }
                    int o = idx * FLOATS_PER_VERTEX;
                    vertBuf[o]      = px; vertBuf[o + 1] = py; vertBuf[o + 2] = pz;
                    vertBuf[o + 3]  = nx; vertBuf[o + 4] = ny; vertBuf[o + 5] = nz;
                    vertBuf[o + 6]  = u;  vertBuf[o + 7] = v;
                    vertBuf[o + 8]  = cr; vertBuf[o + 9] = cg; vertBuf[o + 10] = cb; vertBuf[o + 11] = ca;
                    vertBuf[o + 12] = 0f; vertBuf[o + 13] = defaultSkyLight;
                    posIdOfVert[idx] = pid;
                    vertHash.putIfAbsent(vKey, idx);
                }
                lod0[lod0Len++] = idx;
            }
        }

        if (vCount * FLOATS_PER_VERTEX != vertBuf.length) {
            vertBuf = Arrays.copyOf(vertBuf, vCount * FLOATS_PER_VERTEX);
        }

        if (triCount < LOD_MIN_TRIANGLES || vCount < 64) {
            return new IndexedLodMesh(vertBuf, vCount, lod0,
                    1, new int[]{0}, new int[]{lod0Len},
                    minX, minY, minZ, maxX, maxY, maxZ);
        }

        // 2. Detect boundary edges, non-manifold edges, and UV/normal seam edges -> lock those vertices!
        boolean[] locked = computeLockedVertices(lod0, lod0Len, posIdOfVert, vCount);
        float radius = (float) Math.sqrt(
                (maxX - minX) * (maxX - minX) + (maxY - minY) * (maxY - minY) + (maxZ - minZ) * (maxZ - minZ)) * 0.5f;

        // 3. Build LOD1 (~50% tris) & LOD2 (~20% tris) reusing the exact same vertex buffer!
        int[] lod1 = buildSimplifiedLod(vertBuf, vCount, lod0, lod0Len, locked, Math.max(0.035f, radius * 0.045f));
        boolean hasLod1 = lod1 != null && lod1.length > 0 && lod1.length <= (int) (lod0Len * 0.85);
        int[] lod2 = null;
        boolean hasLod2 = false;
        if (hasLod1) {
            lod2 = buildSimplifiedLod(vertBuf, vCount, lod0, lod0Len, locked, Math.max(0.085f, radius * 0.11f));
            hasLod2 = lod2 != null && lod2.length > 0 && lod2.length <= (int) (lod1.length * 0.82);
        }

        int levels = 1 + (hasLod1 ? 1 : 0) + (hasLod2 ? 1 : 0);
        int totalIndices = lod0Len + (hasLod1 ? lod1.length : 0) + (hasLod2 ? lod2.length : 0);
        int[] packed = new int[totalIndices];
        int[] offsets = new int[levels];
        int[] counts = new int[levels];
        int cursor = 0;

        System.arraycopy(lod0, 0, packed, cursor, lod0Len);
        offsets[0] = cursor;
        counts[0] = lod0Len;
        cursor += lod0Len;

        if (hasLod1) {
            System.arraycopy(lod1, 0, packed, cursor, lod1.length);
            offsets[1] = cursor;
            counts[1] = lod1.length;
            cursor += lod1.length;
        }
        if (hasLod2) {
            System.arraycopy(lod2, 0, packed, cursor, lod2.length);
            offsets[2] = cursor;
            counts[2] = lod2.length;
        }

        return new IndexedLodMesh(vertBuf, vCount, packed, levels, offsets, counts,
                minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static boolean[] computeLockedVertices(int[] indices, int len, int[] posIdOfVert, int vCount) {
        int triCount = len / 3;
        var edgeCount = new Long2IntOpenHashMap(triCount * 2);
        edgeCount.defaultReturnValue(0);
        var edgeVertSig = new Long2IntOpenHashMap(triCount * 2);
        edgeVertSig.defaultReturnValue(-1);

        for (int i = 0; i < len; i += 3) {
            int i0 = indices[i], i1 = indices[i + 1], i2 = indices[i + 2];
            recordEdge(edgeCount, edgeVertSig, posIdOfVert, i0, i1);
            recordEdge(edgeCount, edgeVertSig, posIdOfVert, i1, i2);
            recordEdge(edgeCount, edgeVertSig, posIdOfVert, i2, i0);
        }

        boolean[] locked = new boolean[vCount];
        for (int i = 0; i < len; i += 3) {
            int i0 = indices[i], i1 = indices[i + 1], i2 = indices[i + 2];
            checkLockEdge(edgeCount, edgeVertSig, posIdOfVert, i0, i1, locked);
            checkLockEdge(edgeCount, edgeVertSig, posIdOfVert, i1, i2, locked);
            checkLockEdge(edgeCount, edgeVertSig, posIdOfVert, i2, i0, locked);
        }
        return locked;
    }

    private static void recordEdge(Long2IntOpenHashMap counts, Long2IntOpenHashMap vertSig,
                                   int[] posIdOfVert, int va, int vb) {
        int pa = posIdOfVert[va], pb = posIdOfVert[vb];
        if (pa == pb) return;
        int loP = Math.min(pa, pb), hiP = Math.max(pa, pb);
        long key = (((long) loP) << 32) | (hiP & 0xFFFFFFFFL);
        int c = counts.get(key) + 1;
        counts.put(key, c);
        int loV = Math.min(va, vb), hiV = Math.max(va, vb);
        int sig = (loV * 1315423911) ^ (hiV * 0x9E3779B1);
        int prev = vertSig.get(key);
        if (c == 1) vertSig.put(key, sig);
        else if (prev != sig) vertSig.put(key, Integer.MIN_VALUE); // UV or normal crease along this edge
    }

    private static void checkLockEdge(Long2IntOpenHashMap counts, Long2IntOpenHashMap vertSig,
                                      int[] posIdOfVert, int va, int vb, boolean[] locked) {
        int pa = posIdOfVert[va], pb = posIdOfVert[vb];
        if (pa == pb) return;
        int loP = Math.min(pa, pb), hiP = Math.max(pa, pb);
        long key = (((long) loP) << 32) | (hiP & 0xFFFFFFFFL);
        int c = counts.get(key);
        // Lock open boundaries (window rims, door edges), non-manifold junctions, and UV/normal seams!
        if (c != 2 || vertSig.get(key) == Integer.MIN_VALUE) {
            locked[va] = true;
            locked[vb] = true;
        }
    }

    /** Normal-aware interior vertex clustering preserving all locked boundaries/seams and rejecting flipped faces. */
    private static int[] buildSimplifiedLod(float[] vertBuf, int vCount, int[] srcIndices, int srcLen,
                                            boolean[] locked, float cellSize) {
        float invCell = 1.0f / cellSize;
        var cellRep = new Long2IntOpenHashMap(vCount);
        cellRep.defaultReturnValue(-1);
        int[] remap = new int[vCount];

        for (int v = 0; v < vCount; v++) {
            if (locked[v]) {
                remap[v] = v;
                continue;
            }
            int o = v * FLOATS_PER_VERTEX;
            int gx = (int) Math.floor(vertBuf[o] * invCell);
            int gy = (int) Math.floor(vertBuf[o + 1] * invCell);
            int gz = (int) Math.floor(vertBuf[o + 2] * invCell);
            // Bucket by normal octant (6 signs) so opposite faces of a 1/16-block thin shell NEVER merge!
            int oct = (vertBuf[o + 3] >= 0f ? 1 : 0)
                    | (vertBuf[o + 4] >= 0f ? 2 : 0)
                    | (vertBuf[o + 5] >= 0f ? 4 : 0);
            long key = ((((long) (gx & 0xFFFFF)) << 43)
                    | (((long) (gy & 0xFFFFF)) << 23)
                    | (((long) (gz & 0xFFFFF)) << 3)
                    | oct);
            int rep = cellRep.get(key);
            if (rep < 0) {
                cellRep.put(key, v);
                remap[v] = v;
            } else {
                remap[v] = rep;
            }
        }

        var out = new IntArrayList(srcLen / 2);
        for (int i = 0; i < srcLen; i += 3) {
            int o0 = srcIndices[i], o1 = srcIndices[i + 1], o2 = srcIndices[i + 2];
            int r0 = remap[o0], r1 = remap[o1], r2 = remap[o2];
            if (r0 == r1 || r1 == r2 || r2 == r0) continue;

            // Reject any triangle whose winding flipped during clustering
            if (isFlipped(vertBuf, o0, o1, o2, r0, r1, r2)) {
                out.add(o0); out.add(o1); out.add(o2);
            } else {
                out.add(r0); out.add(r1); out.add(r2);
            }
        }
        return out.toIntArray();
    }

    private static boolean isFlipped(float[] v, int o0, int o1, int o2, int r0, int r1, int r2) {
        int a0 = o0 * FLOATS_PER_VERTEX, a1 = o1 * FLOATS_PER_VERTEX, a2 = o2 * FLOATS_PER_VERTEX;
        float oe1x = v[a1] - v[a0], oe1y = v[a1 + 1] - v[a0 + 1], oe1z = v[a1 + 2] - v[a0 + 2];
        float oe2x = v[a2] - v[a0], oe2y = v[a2 + 1] - v[a0 + 1], oe2z = v[a2 + 2] - v[a0 + 2];
        float onx = oe1y * oe2z - oe1z * oe2y;
        float ony = oe1z * oe2x - oe1x * oe2z;
        float onz = oe1x * oe2y - oe1y * oe2x;

        int b0 = r0 * FLOATS_PER_VERTEX, b1 = r1 * FLOATS_PER_VERTEX, b2 = r2 * FLOATS_PER_VERTEX;
        float ne1x = v[b1] - v[b0], ne1y = v[b1 + 1] - v[b0 + 1], ne1z = v[b1 + 2] - v[b0 + 2];
        float ne2x = v[b2] - v[b0], ne2y = v[b2 + 1] - v[b0 + 1], ne2z = v[b2 + 2] - v[b0 + 2];
        float nnx = ne1y * ne2z - ne1z * ne2y;
        float nny = ne1z * ne2x - ne1x * ne2z;
        float nnz = ne1x * ne2y - ne1y * ne2x;

        return (onx * nnx + ony * nny + onz * nnz) <= 0f;
    }

    private static long packPosKey(float x, float y, float z) {
        long qx = Math.round(x * 4096.0) & 0x1FFFFFL;
        long qy = Math.round(y * 4096.0) & 0x1FFFFFL;
        long qz = Math.round(z * 4096.0) & 0x1FFFFFL;
        return (qx << 42) | (qy << 21) | qz;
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
