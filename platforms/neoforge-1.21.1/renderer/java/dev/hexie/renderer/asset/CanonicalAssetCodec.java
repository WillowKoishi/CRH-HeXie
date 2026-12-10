package dev.hexie.renderer.asset;

import dev.hexie.renderer.parse.CompiledMesh;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/**
 * Canonical SHA-256 asset identity codec ({@code H = SHA-256(domainTag || schema || canonicalBytes)}).
 *
 * <ul>
 *   <li>Normalizes endianness (little-endian), converts {@code -0.0f -> +0.0f}, rejects NaN/Inf.</li>
 *   <li>Applies winding-preserving cyclic vertex rotation per triangle so identical triangles hashed
 *       from different starting corners match identically.</li>
 *   <li>Supports sprite-local UV canonicalization via {@link SpriteUvCanonicalizer} so identical
 *       geometry + identical sprite pixels hash to the exact same {@link AssetId} across different
 *       servers and resource-pack atlas packing layouts.</li>
 * </ul>
 */
public final class CanonicalAssetCodec {
    public static final int SCHEMA_VERSION = 1;
    public static final String DOMAIN_IMAGE = "hexie.image.v1";
    public static final String DOMAIN_MATERIAL = "hexie.material.v1";
    public static final String DOMAIN_MESH = "hexie.mesh.v1";
    public static final String DOMAIN_MESH_EXACT_UV = "hexie.mesh.v2";
    public static final String DOMAIN_CUT_RECIPE = "hexie.cut_recipe.v1";
    public static final String DOMAIN_SURFACE_LAYOUT = "hexie.surface_layout.v1";

    /** Maps an atlas UV pair {@code (u, v)} to canonical sprite-local UV {@code [0..1]} + sprite pixel {@link AssetId}. */
    @FunctionalInterface
    public interface SpriteUvCanonicalizer {
        /**
         * Resolves {@code (atlasU, atlasV)} on {@code materialId} into sprite-local coordinates written into
         * {@code outLocalUv[0..1]} and returns the sprite's pixel-content {@link AssetId}, or {@code null}
         * if the UV is already sprite-local / non-atlas.
         */
        AssetId canonicalize(String materialId, float atlasU, float atlasV, float[] outLocalUv);
    }

    private static volatile SpriteUvCanonicalizer spriteCanonicalizer;

    private static final ThreadLocal<MessageDigest> SHA256_TL = ThreadLocal.withInitial(() -> {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    });

    private static final ThreadLocal<byte[]> SCRATCH_TL = ThreadLocal.withInitial(() -> new byte[128]);
    private static final ThreadLocal<float[]> UV_SCRATCH_TL = ThreadLocal.withInitial(() -> new float[2]);

    private CanonicalAssetCodec() {}

    public static void setSpriteCanonicalizer(SpriteUvCanonicalizer canonicalizer) {
        spriteCanonicalizer = canonicalizer;
    }

    /** Canonicalizes a float: rejects NaN/Inf to 0, folds {@code -0.0f -> +0.0f}. */
    public static float canonicalFloat(float v) {
        if (!Float.isFinite(v) || v == 0.0f) return 0.0f;
        return v;
    }

    /** Canonicalizes a double to float bits with {@code -0.0 -> +0.0} and NaN/Inf rejection. */
    public static int canonicalFloatBits(double v) {
        return Float.floatToRawIntBits(canonicalFloat((float) v));
    }

    /** Content-addresses decoded image pixels (independent of path or atlas GL handle). */
    public static AssetId hashImagePixels(int width, int height, boolean srgb, int[] abgrPixels) {
        MessageDigest md = startDigest(DOMAIN_IMAGE, SCHEMA_VERSION);
        byte[] buf = SCRATCH_TL.get();
        putIntLE(buf, 0, width);
        putIntLE(buf, 4, height);
        buf[8] = (byte) (srgb ? 1 : 0);
        md.update(buf, 0, 9);
        if (abgrPixels != null) {
            int n = abgrPixels.length;
            int idx = 0;
            while (idx < n) {
                int chunk = Math.min(32, n - idx);
                for (int i = 0; i < chunk; i++) {
                    putIntLE(buf, i * 4, abgrPixels[idx + i]);
                }
                md.update(buf, 0, chunk * 4);
                idx += chunk;
            }
        }
        return AssetId.fromDigest(md.digest());
    }

    /**
     * Content-addresses a triangle range {@code [start..end)} with winding-preserving cyclic vertex rotation
     * and atlas-independent sprite-local UV + pixel content hashing when {@link SpriteUvCanonicalizer} is installed.
     */
    public static AssetId hashMeshRange(List<CompiledMesh.Tri> triangles, int start, int end) {
        MessageDigest md = startDigest(DOMAIN_MESH, SCHEMA_VERSION);
        byte[] buf = SCRATCH_TL.get();
        float[] uvTmp = UV_SCRATCH_TL.get();
        SpriteUvCanonicalizer canon = spriteCanonicalizer;

        int count = Math.max(0, end - start);
        putIntLE(buf, 0, count);
        md.update(buf, 0, 4);

        for (int i = start; i < end; i++) {
            CompiledMesh.Tri t = triangles.get(i);
            CompiledMesh.Vertex va = t.a(), vb = t.b(), vc = t.c();

            // Winding-preserving cyclic rotation: pick lexicographically smallest corner as vertex 0.
            int rot = smallestCorner(va, vb, vc);
            CompiledMesh.Vertex v0 = rot == 0 ? va : (rot == 1 ? vb : vc);
            CompiledMesh.Vertex v1 = rot == 0 ? vb : (rot == 1 ? vc : va);
            CompiledMesh.Vertex v2 = rot == 0 ? vc : (rot == 1 ? va : vb);

            putIntLE(buf, 0, t.argb());
            buf[4] = (byte) (t.translucent() ? 1 : 0);
            md.update(buf, 0, 5);

            // Resolve sprite pixel identity & local UVs so atlas repacking never invalidates the AssetId.
            String mat = t.materialId();
            AssetId spriteId = null;
            if (canon != null && mat != null && mat.startsWith("atlas:")) {
                float cu = (float) ((v0.u() + v1.u() + v2.u()) * (1.0 / 3.0));
                float cv = (float) ((v0.v() + v1.v() + v2.v()) * (1.0 / 3.0));
                spriteId = canon.canonicalize(mat, cu, cv, uvTmp);
            }
            if (spriteId != null) {
                spriteId.writeBytes(buf, 0);
                md.update(buf, 0, 32);
            } else if (mat != null) {
                byte[] mb = mat.getBytes(StandardCharsets.UTF_8);
                putIntLE(buf, 0, mb.length);
                md.update(buf, 0, 4);
                md.update(mb);
            }

            hashVertex(md, buf, uvTmp, canon, spriteId != null ? mat : null, v0);
            hashVertex(md, buf, uvTmp, canon, spriteId != null ? mat : null, v1);
            hashVertex(md, buf, uvTmp, canon, spriteId != null ? mat : null, v2);
        }
        return AssetId.fromDigest(md.digest());
    }

    /**
     * Exact-UV content address for compiled vertex buffers ({@code IndexedLodMesh}):
     * hashes exact vertex positions, normals, colors, material ID, and exact raw {@code (u, v)}
     * so non-atlas custom/OBJ meshes stay 100% cross-server/cross-world shared while stitched
     * {@code atlas:*} meshes NEVER hit stale UVs from a different session or resource-pack stitch.
     */
    public static AssetId hashMeshRangeExactUv(List<CompiledMesh.Tri> triangles, int start, int end) {
        MessageDigest md = startDigest(DOMAIN_MESH_EXACT_UV, SCHEMA_VERSION);
        byte[] buf = SCRATCH_TL.get();
        int count = Math.max(0, end - start);
        putIntLE(buf, 0, count);
        md.update(buf, 0, 4);

        for (int i = start; i < end; i++) {
            CompiledMesh.Tri t = triangles.get(i);
            CompiledMesh.Vertex va = t.a(), vb = t.b(), vc = t.c();
            int rot = smallestCorner(va, vb, vc);
            CompiledMesh.Vertex v0 = rot == 0 ? va : (rot == 1 ? vb : vc);
            CompiledMesh.Vertex v1 = rot == 0 ? vb : (rot == 1 ? vc : va);
            CompiledMesh.Vertex v2 = rot == 0 ? vc : (rot == 1 ? va : vb);

            putIntLE(buf, 0, t.argb());
            buf[4] = (byte) (t.translucent() ? 1 : 0);
            md.update(buf, 0, 5);

            String mat = t.materialId();
            if (mat != null) {
                byte[] mb = mat.getBytes(StandardCharsets.UTF_8);
                putIntLE(buf, 0, mb.length);
                md.update(buf, 0, 4);
                md.update(mb);
            }

            hashVertex(md, buf, null, null, null, v0);
            hashVertex(md, buf, null, null, null, v1);
            hashVertex(md, buf, null, null, null, v2);
        }
        return AssetId.fromDigest(md.digest());
    }

    /** Content-addresses a procedural/vector surface layout (excludes scrolling time & world coordinates). */
    public static AssetId hashSurfaceLayout(String canonicalCommands, AssetId fontId, int width, int height) {
        MessageDigest md = startDigest(DOMAIN_SURFACE_LAYOUT, SCHEMA_VERSION);
        byte[] buf = SCRATCH_TL.get();
        putIntLE(buf, 0, width);
        putIntLE(buf, 4, height);
        md.update(buf, 0, 8);
        if (fontId != null) {
            fontId.writeBytes(buf, 0);
            md.update(buf, 0, 32);
        }
        if (canonicalCommands != null && !canonicalCommands.isEmpty()) {
            md.update(canonicalCommands.getBytes(StandardCharsets.UTF_8));
        }
        return AssetId.fromDigest(md.digest());
    }

    private static void hashVertex(MessageDigest md, byte[] buf, float[] uvTmp,
                                   SpriteUvCanonicalizer canon, String atlasMat, CompiledMesh.Vertex v) {
        float u = canonicalFloat((float) v.u());
        float vt = canonicalFloat((float) v.v());
        if (canon != null && atlasMat != null) {
            if (canon.canonicalize(atlasMat, u, vt, uvTmp) != null) {
                u = canonicalFloat(uvTmp[0]);
                vt = canonicalFloat(uvTmp[1]);
            }
        }
        putIntLE(buf, 0, canonicalFloatBits(v.pos().x()));
        putIntLE(buf, 4, canonicalFloatBits(v.pos().y()));
        putIntLE(buf, 8, canonicalFloatBits(v.pos().z()));
        putIntLE(buf, 12, canonicalFloatBits(v.normal().x()));
        putIntLE(buf, 16, canonicalFloatBits(v.normal().y()));
        putIntLE(buf, 20, canonicalFloatBits(v.normal().z()));
        putIntLE(buf, 24, Float.floatToRawIntBits(u));
        putIntLE(buf, 28, Float.floatToRawIntBits(vt));
        md.update(buf, 0, 32);
    }

    private static int smallestCorner(CompiledMesh.Vertex a, CompiledMesh.Vertex b, CompiledMesh.Vertex c) {
        int best = 0;
        CompiledMesh.Vertex bv = a;
        if (comparePos(b, bv) < 0) {
            best = 1;
            bv = b;
        }
        if (comparePos(c, bv) < 0) {
            best = 2;
        }
        return best;
    }

    private static int comparePos(CompiledMesh.Vertex u, CompiledMesh.Vertex v) {
        int c = Float.compare(canonicalFloat((float) u.pos().x()), canonicalFloat((float) v.pos().x()));
        if (c != 0) return c;
        c = Float.compare(canonicalFloat((float) u.pos().y()), canonicalFloat((float) v.pos().y()));
        if (c != 0) return c;
        return Float.compare(canonicalFloat((float) u.pos().z()), canonicalFloat((float) v.pos().z()));
    }

    private static MessageDigest startDigest(String domainTag, int schema) {
        MessageDigest md = SHA256_TL.get();
        md.reset();
        byte[] dom = domainTag.getBytes(StandardCharsets.UTF_8);
        byte[] buf = SCRATCH_TL.get();
        putIntLE(buf, 0, dom.length);
        putIntLE(buf, 4, schema);
        md.update(buf, 0, 8);
        md.update(dom);
        return md;
    }

    private static void putIntLE(byte[] dst, int off, int v) {
        dst[off] = (byte) v;
        dst[off + 1] = (byte) (v >>> 8);
        dst[off + 2] = (byte) (v >>> 16);
        dst[off + 3] = (byte) (v >>> 24);
    }
}
