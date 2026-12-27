package willow.train.hexie.mc.neoforge1211.render;

import com.mojang.blaze3d.platform.NativeImage;
import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.custom.sticker.DecalOpacity;

/** Converts baked faces to triangles, separating opaque, cutout and translucent texels. */
final class BakedQuadCompiler {
    private BakedQuadCompiler() {}

    static void clear() {
        SPRITE_ALPHA_CACHE.clear();
    }

    static int unpackQuad(BakedQuad q, double ox, double oy, double oz,
                          String materialId, boolean translucent, int alphaThreshold,
                          boolean shadowOnly, int argb,
                          int nextFaceId, List<CompiledMesh.Tri> out, Cell sourceCell) {
        int[] vd = q.getVertices();
        if (vd.length < 32) return nextFaceId;
        int vc0 = vd[3], vc1 = vd[11], vc2 = vd[19], vc3 = vd[27];
        if ((vc0 & vc1 & vc2 & vc3) != -1 && (vc0 | vc1 | vc2 | vc3) != 0) {
            // Preserve baked per-vertex ABGR color (e.g. OBJ .mtl Kd / custom baked quad tint).
            int r = ((vc0 & 0xFF) + (vc1 & 0xFF) + (vc2 & 0xFF) + (vc3 & 0xFF) + 2) >> 2;
            int g = (((vc0 >> 8) & 0xFF) + ((vc1 >> 8) & 0xFF) + ((vc2 >> 8) & 0xFF) + ((vc3 >> 8) & 0xFF) + 2) >> 2;
            int b = (((vc0 >> 16) & 0xFF) + ((vc1 >> 16) & 0xFF) + ((vc2 >> 16) & 0xFF) + ((vc3 >> 16) & 0xFF) + 2) >> 2;
            int a = (((vc0 >>> 24) & 0xFF) + ((vc1 >>> 24) & 0xFF) + ((vc2 >>> 24) & 0xFF) + ((vc3 >>> 24) & 0xFF) + 2) >> 2;
            int ma = (((argb >>> 24) & 0xFF) * a + 127) / 255;
            int mr = (((argb >>> 16) & 0xFF) * r + 127) / 255;
            int mg = (((argb >>> 8) & 0xFF) * g + 127) / 255;
            int mb = ((argb & 0xFF) * b + 127) / 255;
            argb = (ma << 24) | (mr << 16) | (mg << 8) | mb;
        }
        Vec a = position(vd, 0, ox, oy, oz);
        Vec b = position(vd, 8, ox, oy, oz);
        Vec c = position(vd, 16, ox, oy, oz);
        Vec d = position(vd, 24, ox, oy, oz);
        double bx = b.x() - a.x(), by = b.y() - a.y(), bz = b.z() - a.z();
        double cx = c.x() - a.x(), cy = c.y() - a.y(), cz = c.z() - a.z();
        double x = by * cz - bz * cy, y = bz * cx - bx * cz, z = bx * cy - by * cx;
        double length = Math.sqrt(x * x + y * y + z * z);
        if (!(length > 1e-10) || !Double.isFinite(length)) return nextFaceId;

        // Most baked faces use a single packed normal. Retain each authored corner
        // on smooth faces and use the geometric normal only for missing values.
        int na = vd[7] & 0xffffff, nb = vd[15] & 0xffffff;
        int nc = vd[23] & 0xffffff, nd = vd[31] & 0xffffff;
        Vec fallback = na == 0 || nb == 0 || nc == 0 || nd == 0
                ? new Vec(x, y, z).times(1.0 / length) : null;
        Vec first = normal(na, fallback);
        var v0 = vertex(vd, 0, a, first);
        var v1 = vertex(vd, 8, b, nb == na ? first : normal(nb, fallback));
        var v2 = vertex(vd, 16, c, nc == na ? first : normal(nc, fallback));
        var v3 = vertex(vd, 24, d, nd == na ? first : normal(nd, fallback));

        if ((alphaThreshold > 0 || translucent && !shadowOnly && alphaThreshold == 0) && q.getSprite() != null) {
            var vs = new CompiledMesh.Vertex[]{v0, v1, v2, v3};
            int split = alphaThreshold > 0
                    ? tryEmitAlphaPrunedCutout(q.getSprite(), vs, materialId, translucent, shadowOnly, argb,
                            alphaThreshold, nextFaceId, out, sourceCell)
                    : tryEmitSeparatedTranslucentQuad(q.getSprite(), vs, materialId, argb, nextFaceId, out, sourceCell);
            if (split >= 0) return split;
        }

        // The first triangle passed the same area test above.
        out.add(new CompiledMesh.Tri(nextFaceId, v0, v1, v2, materialId, argb, translucent, sourceCell));
        var other = new CompiledMesh.Tri(nextFaceId, v0, v2, v3, materialId, argb, translucent, sourceCell);
        if (other.area2() > 1e-10) out.add(other);
        return nextFaceId + 1;
    }

    private static Vec position(int[] data, int offset, double x, double y, double z) {
        return new Vec(x + Float.intBitsToFloat(data[offset]), y + Float.intBitsToFloat(data[offset + 1]),
                z + Float.intBitsToFloat(data[offset + 2]));
    }

    // Six exact signed-byte directions used by the block atlas. Non-axis normals
    // and faces without packed normals retain the model's original calculation.
    private static final Vec EAST = new Vec(1, 0, 0), WEST = new Vec(-1, 0, 0);
    private static final Vec UP = new Vec(0, 1, 0), DOWN = new Vec(0, -1, 0);
    private static final Vec SOUTH = new Vec(0, 0, 1), NORTH = new Vec(0, 0, -1);

    private static Vec normal(int packed, Vec fallback) {
        switch (packed) {
            case 0: return fallback;
            case 0x00007f: return EAST;
            case 0x000081: return WEST;
            case 0x007f00: return UP;
            case 0x008100: return DOWN;
            case 0x7f0000: return SOUTH;
            case 0x810000: return NORTH;
        }
        double x = (byte) packed / 127.0;
        double y = (byte) (packed >> 8) / 127.0;
        double z = (byte) (packed >> 16) / 127.0;
        double length = Math.sqrt(x * x + y * y + z * z);
        return new Vec(x / length, y / length, z / length);
    }

    private static CompiledMesh.Vertex vertex(int[] data, int offset, Vec position, Vec normal) {
        return new CompiledMesh.Vertex(position, normal, Float.intBitsToFloat(data[offset + 4]),
                Float.intBitsToFloat(data[offset + 5]));
    }

    private static final int ALPHA_TRANSPARENT_MAX = 4;
    private static final int ALPHA_OPAQUE_MIN = 250;
    private static final int MAX_SPLIT_GRID = 64;

    private static final class SpriteAlphaMap {
        static final SpriteAlphaMap UNKNOWN = new SpriteAlphaMap(0, 0, false, null);
        final int width;
        final int height;
        final boolean allOpaque;
        final byte[] alpha;
        final long fingerprint;

        SpriteAlphaMap(int width, int height, boolean allOpaque, byte[] alpha) {
            this.width = width;
            this.height = height;
            this.allOpaque = allOpaque;
            this.alpha = alpha;
            long hash = ((long) width << 32) | (height & 0xffffffffL);
            if (alpha != null) {
                for (byte a : alpha) hash = (hash ^ (a & 0xff)) * 0x100000001B3L;
            }
            fingerprint = hash;
        }

        int alphaAt(int px, int py) {
            if (allOpaque) return 255;
            if (alpha == null || width <= 0 || height <= 0) return 255;
            int cx = px < 0 ? 0 : (px >= width ? width - 1 : px);
            int cy = py < 0 ? 0 : (py >= height ? height - 1 : py);
            return alpha[cy * width + cx] & 0xFF;
        }
    }

    // Resource IDs can be reused after a reload or by another atlas. Do not retain old native images.
    private static final Map<SpriteContents, SpriteAlphaMap> SPRITE_ALPHA_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    static long alphaFingerprint(TextureAtlasSprite sprite) {
        return sprite == null ? 0L : resolveSpriteAlpha(sprite.contents()).fingerprint;
    }

    static DecalOpacity decalOpacity(TextureAtlasSprite sprite) {
        var a = resolveSpriteAlpha(sprite.contents());
        if (a == SpriteAlphaMap.UNKNOWN) return DecalOpacity.CLEAR;
        return a.allOpaque ? DecalOpacity.SOLID : DecalOpacity.of(a.width, a.height, a::alphaAt);
    }

    static DecalOpacity decalGlassCoverage(TextureAtlasSprite sprite) {
        var a = resolveSpriteAlpha(sprite.contents());
        if (a == SpriteAlphaMap.UNKNOWN || a.allOpaque) return DecalOpacity.SOLID;
        return DecalOpacity.of(a.width, a.height, (x, y) -> a.alphaAt(x, y) > ALPHA_TRANSPARENT_MAX ? 255 : 0);
    }

    private static SpriteAlphaMap resolveSpriteAlpha(SpriteContents contents) {
        if (contents == null || contents.name() == null) return SpriteAlphaMap.UNKNOWN;
        SpriteAlphaMap cached = SPRITE_ALPHA_CACHE.get(contents);
        if (cached != null) return cached;
        SpriteAlphaMap computed = loadSpriteAlpha(contents, contents.name());
        SPRITE_ALPHA_CACHE.put(contents, computed);
        return computed;
    }

    private static SpriteAlphaMap loadSpriteAlpha(SpriteContents contents, ResourceLocation name) {
        int sw = contents.width();
        int sh = contents.height();
        if (sw <= 0 || sh <= 0) return SpriteAlphaMap.UNKNOWN;

        NativeImage live = readableImage(contents);
        if (live != null) {
            return extractAlphaMap(live, sw, sh);
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getResourceManager() != null) {
                ResourceLocation texLoc = ResourceLocation.fromNamespaceAndPath(
                        name.getNamespace(), "textures/" + name.getPath() + ".png");
                var resOpt = mc.getResourceManager().getResource(texLoc);
                if (resOpt.isPresent()) {
                    try (var in = resOpt.get().open(); NativeImage loaded = NativeImage.read(in)) {
                        return extractAlphaMap(loaded, sw, sh);
                    }
                }
            }
        } catch (Throwable ex) {
            HexieNeoForgeMod.LOGGER.debug("Sprite PNG alpha read failed for {}", name, ex);
        }
        return SpriteAlphaMap.UNKNOWN;
    }

    private static SpriteAlphaMap extractAlphaMap(NativeImage img, int spriteW, int spriteH) {
        int w = Math.min(spriteW, img.getWidth());
        int h = Math.min(spriteH, img.getHeight());
        if (w <= 0 || h <= 0) return SpriteAlphaMap.UNKNOWN;
        boolean allOpaque = true;
        byte[] alpha = new byte[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int a = (img.getPixelRGBA(x, y) >>> 24) & 0xFF;
                alpha[row + x] = (byte) a;
                if (a < ALPHA_OPAQUE_MIN) {
                    allOpaque = false;
                }
            }
        }
        return allOpaque ? new SpriteAlphaMap(w, h, true, null) : new SpriteAlphaMap(w, h, false, alpha);
    }

    private static final class SpriteUv {
        final double[] u = new double[4];
        final double[] v = new double[4];
        double minU = Double.POSITIVE_INFINITY, maxU = Double.NEGATIVE_INFINITY;
        double minV = Double.POSITIVE_INFINITY, maxV = Double.NEGATIVE_INFINITY;

        static SpriteUv of(TextureAtlasSprite sprite, CompiledMesh.Vertex[] vertices) {
            float u0 = sprite.getU0(), v0 = sprite.getV0();
            float du = sprite.getU1() - u0, dv = sprite.getV1() - v0;
            if (Math.abs(du) < 1e-9f || Math.abs(dv) < 1e-9f) return null;
            SpriteUv uv = new SpriteUv();
            for (int i = 0; i < 4; i++) {
                uv.u[i] = (vertices[i].u() - u0) / du;
                uv.v[i] = (vertices[i].v() - v0) / dv;
                uv.minU = Math.min(uv.minU, uv.u[i]);
                uv.maxU = Math.max(uv.maxU, uv.u[i]);
                uv.minV = Math.min(uv.minV, uv.v[i]);
                uv.maxV = Math.max(uv.maxV, uv.v[i]);
            }
            return uv;
        }

        // s follows edge 0 -> 3 and t follows 0 -> 1, including rotated or mirrored sub-rects.
        int steps(int end, int width, int height, int limit) {
            double span = Math.abs(u[end] - u[0]) * width + Math.abs(v[end] - v[0]) * height;
            return Math.clamp((int) Math.ceil(span - 1e-4), 1, limit);
        }
    }

    private static int tryEmitSeparatedTranslucentQuad(TextureAtlasSprite sprite, CompiledMesh.Vertex[] vs,
                                                       String translucentMat, int argb,
                                                       int nextFaceId, List<CompiledMesh.Tri> out, Cell sourceCell) {
        if (((argb >>> 24) & 0xFF) < ALPHA_OPAQUE_MIN) {
            return -1; // vertex/tint alpha makes the entire quad translucent
        }
        SpriteAlphaMap map = resolveSpriteAlpha(sprite.contents());
        if (map == SpriteAlphaMap.UNKNOWN) {
            return -1;
        }
        String opaqueMat = stripTranslucentSuffix(translucentMat);
        String cutoutMat = opaqueMat + ":cutout";
        if (map.allOpaque) {
            return emitQuadTris(vs, opaqueMat, false, argb, nextFaceId, out, sourceCell);
        }

        SpriteUv uv = SpriteUv.of(sprite, vs);
        if (uv == null) return -1;
        double[] su = uv.u, sv = uv.v;
        int sw = map.width, sh = map.height;
        boolean canSplitGrid = !isDegenerateQuad(vs) && isAxisAlignedUvRect(su, sv);
        if (!canSplitGrid) {
            boolean hasOpaque = false, hasSemi = false, hasEmpty = false;
            for (int i = 0; i < 4; i++) {
                int px = texel(su[i] * sw, sw);
                int py = texel(sv[i] * sh, sh);
                int a = map.alphaAt(px, py);
                if (a <= ALPHA_TRANSPARENT_MAX) hasEmpty = true;
                else if (a >= ALPHA_OPAQUE_MIN) hasOpaque = true;
                else hasSemi = true;
            }
            int stepsU = Math.max(2, Math.min(32, (int) Math.ceil((uv.maxU - uv.minU) * sw)));
            int stepsV = Math.max(2, Math.min(32, (int) Math.ceil((uv.maxV - uv.minV) * sh)));
            for (int gy = 0; gy < stepsV; gy++) {
                double t = (gy + 0.5) / stepsV;
                for (int gx = 0; gx < stepsU; gx++) {
                    double s = (gx + 0.5) / stepsU;
                    double lu = bilerp(su[0], su[1], su[2], su[3], s, t);
                    double lv = bilerp(sv[0], sv[1], sv[2], sv[3], s, t);
                    int px = texel(lu * sw, sw);
                    int py = texel(lv * sh, sh);
                    int a = map.alphaAt(px, py);
                    if (a <= ALPHA_TRANSPARENT_MAX) hasEmpty = true;
                    else if (a >= ALPHA_OPAQUE_MIN) hasOpaque = true;
                    else hasSemi = true;
                }
            }
            if (!hasOpaque && !hasSemi) return nextFaceId;
            if (!hasSemi) {
                return emitQuadTris(vs, hasEmpty ? cutoutMat : opaqueMat, false, argb, nextFaceId, out, sourceCell);
            }
            return -1;
        }

        int gsCount = uv.steps(3, sw, sh, MAX_SPLIT_GRID);
        int gtCount = uv.steps(1, sw, sh, MAX_SPLIT_GRID);
        byte[] cellKind = new byte[gsCount * gtCount]; // 0 = empty, 1 = opaque, 2 = translucent
        int opaqueCount = 0, transCount = 0, emptyCount = 0;
        for (int gt = 0; gt < gtCount; gt++) {
            double t0 = (double) gt / gtCount;
            double t1 = (double) (gt + 1) / gtCount;
            for (int gs = 0; gs < gsCount; gs++) {
                double s0 = (double) gs / gsCount;
                double s1 = (double) (gs + 1) / gsCount;
                double uA = bilerp(su[0], su[1], su[2], su[3], s0, t0);
                double uB = bilerp(su[0], su[1], su[2], su[3], s1, t1);
                double vA = bilerp(sv[0], sv[1], sv[2], sv[3], s0, t0);
                double vB = bilerp(sv[0], sv[1], sv[2], sv[3], s1, t1);
                int px0 = texel(Math.min(uA, uB) * sw + 1e-6, sw);
                int px1 = Math.max(px0, texel(Math.max(uA, uB) * sw - 1e-6, sw));
                int py0 = texel(Math.min(vA, vB) * sh + 1e-6, sh);
                int py1 = Math.max(py0, texel(Math.max(vA, vB) * sh - 1e-6, sh));
                boolean cOpaque = false, cSemi = false;
                for (int py = py0; py <= py1; py++) {
                    for (int px = px0; px <= px1; px++) {
                        int a = map.alphaAt(px, py);
                        if (a >= ALPHA_OPAQUE_MIN) cOpaque = true;
                        else if (a > ALPHA_TRANSPARENT_MAX) cSemi = true;
                    }
                }
                byte kind;
                if (cSemi) {
                    kind = 2;
                    transCount++;
                } else if (cOpaque) {
                    kind = 1;
                    opaqueCount++;
                } else {
                    kind = 0;
                    emptyCount++;
                }
                cellKind[gt * gsCount + gs] = kind;
            }
        }

        if (opaqueCount == 0 && transCount == 0) {
            return nextFaceId; // 100% transparent quad: drop
        }
        if (transCount == 0) {
            return emitQuadTris(vs, emptyCount > 0 ? cutoutMat : opaqueMat, false, argb, nextFaceId, out, sourceCell);
        }
        if (opaqueCount == 0) {
            return emitQuadTris(vs, translucentMat, true, argb, nextFaceId, out, sourceCell);
        }

        // Mixed single quad: greedy-merge opaque sub-rects into SOLID and semi-transparent sub-rects into TRANSLUCENT.
        int fid = emitGreedyRects(vs, cellKind, gsCount, gtCount, (byte) 1, opaqueMat, false, argb,
                nextFaceId, out, sourceCell);
        fid = emitGreedyRects(vs, cellKind, gsCount, gtCount, (byte) 2, translucentMat, true, argb, fid, out, sourceCell);
        return fid;
    }

    private static int emitGreedyRects(CompiledMesh.Vertex[] vs, byte[] cellKind,
                                       int gsCount, int gtCount, byte targetKind,
                                       String materialId, boolean translucent, int argb,
                                       int nextFaceId, List<CompiledMesh.Tri> out, Cell sourceCell) {
        int fid = nextFaceId;
        for (int gt = 0; gt < gtCount; gt++) {
            for (int gs = 0; gs < gsCount; gs++) {
                if (cellKind[gt * gsCount + gs] != targetKind) continue;
                int rw = 1;
                while (gs + rw < gsCount && cellKind[gt * gsCount + gs + rw] == targetKind) rw++;
                int rh = 1;
                outerH:
                while (gt + rh < gtCount) {
                    int row = (gt + rh) * gsCount + gs;
                    for (int ds = 0; ds < rw; ds++) {
                        if (cellKind[row + ds] != targetKind) break outerH;
                    }
                    rh++;
                }
                for (int dt = 0; dt < rh; dt++) {
                    int row = (gt + dt) * gsCount + gs;
                    for (int ds = 0; ds < rw; ds++) cellKind[row + ds] = 0;
                }
                double s0 = (double) gs / gsCount, s1 = (double) (gs + rw) / gsCount;
                double t0 = (double) gt / gtCount, t1 = (double) (gt + rh) / gtCount;
                var c0 = bilerpVertex(vs, s0, t0);
                var c1 = bilerpVertex(vs, s0, t1);
                var c2 = bilerpVertex(vs, s1, t1);
                var c3 = bilerpVertex(vs, s1, t0);
                var tri0 = new CompiledMesh.Tri(fid, c0, c1, c2, materialId, argb, translucent, sourceCell);
                if (tri0.area2() > 1e-10) out.add(tri0);
                var tri1 = new CompiledMesh.Tri(fid, c0, c2, c3, materialId, argb, translucent, sourceCell);
                if (tri1.area2() > 1e-10) out.add(tri1);
                fid++;
            }
        }
        return fid;
    }

    private static int emitQuadTris(CompiledMesh.Vertex[] vs, String materialId, boolean translucent,
                                    int argb, int nextFaceId, List<CompiledMesh.Tri> out, Cell sourceCell) {
        CompiledMesh.Tri t0 = new CompiledMesh.Tri(nextFaceId, vs[0], vs[1], vs[2], materialId, argb, translucent, sourceCell);
        if (t0.area2() > 1e-10) out.add(t0);
        CompiledMesh.Tri t1 = new CompiledMesh.Tri(nextFaceId, vs[0], vs[2], vs[3], materialId, argb, translucent, sourceCell);
        if (t1.area2() > 1e-10) out.add(t1);
        return nextFaceId + 1;
    }

    private static String stripTranslucentSuffix(String mat) {
        if (mat == null || mat.isBlank()) return "atlas:blocks";
        if (mat.endsWith(":translucent")) {
            return mat.substring(0, mat.length() - ":translucent".length());
        }
        return "translucent".equals(mat) ? "atlas:blocks" : mat;
    }

    private static int tryEmitAlphaPrunedCutout(TextureAtlasSprite sprite, CompiledMesh.Vertex[] vs,
                                                String materialId, boolean translucent, boolean shadowOnly,
                                                int argb, int alphaThreshold,
                                                int nextFaceId, List<CompiledMesh.Tri> out, Cell sourceCell) {
        SpriteContents contents = sprite.contents();
        if (contents == null) return -1;
        int sw = contents.width(), sh = contents.height();
        if (sw <= 0 || sh <= 0) return -1;
        // Whole opaque sprites need no UV subdivision. Keep the live-image path for
        // larger atlases and thresholds above the alpha map's opaque cutoff.
        SpriteAlphaMap map = null;
        if (shadowOnly && alphaThreshold <= ALPHA_OPAQUE_MIN && (long) sw * sh <= 65536) {
            SpriteAlphaMap cached = resolveSpriteAlpha(contents);
            if (cached.width == sw && cached.height == sh) {
                if (cached.allOpaque) return -1;
                map = cached;
            }
        }
        SpriteUv uv = SpriteUv.of(sprite, vs);
        if (uv == null) return -1;
        double[] su = uv.u, sv = uv.v;
        NativeImage img = map == null ? readableImage(contents) : null;

        boolean canSubdivide = !translucent && !isDegenerateQuad(vs) && isAxisAlignedUvRect(su, sv);
        if (!canSubdivide) {
            return hasAnyOpaqueTexel(contents, img, sw, sh, uv, alphaThreshold)
                    ? -1 : nextFaceId;
        }

        int gxCount = uv.steps(3, sw, sh, 32);
        int gyCount = uv.steps(1, sw, sh, 32);
        byte[] opaque = new byte[gxCount * gyCount];
        int opaqueCount = 0;
        for (int gy = 0; gy < gyCount; gy++) {
            double t0 = (double) gy / gyCount;
            double t1 = (double) (gy + 1) / gyCount;
            double tm = (gy + 0.5) / gyCount;
            for (int gx = 0; gx < gxCount; gx++) {
                double s0 = (double) gx / gxCount;
                double s1 = (double) (gx + 1) / gxCount;
                double sm = (gx + 0.5) / gxCount;
                boolean isOpaque;
                if (shadowOnly) {
                    double lu = bilerp(su[0], su[1], su[2], su[3], sm, tm);
                    double lv = bilerp(sv[0], sv[1], sv[2], sv[3], sm, tm);
                    int px = texel(lu * sw, sw);
                    int py = texel(lv * sh, sh);
                    isOpaque = map != null ? map.alphaAt(px, py) >= alphaThreshold
                            : sampleOpaque(contents, img, px, py, alphaThreshold);
                } else {
                    double uA = bilerp(su[0], su[1], su[2], su[3], s0, t0);
                    double uB = bilerp(su[0], su[1], su[2], su[3], s1, t1);
                    double vA = bilerp(sv[0], sv[1], sv[2], sv[3], s0, t0);
                    double vB = bilerp(sv[0], sv[1], sv[2], sv[3], s1, t1);
                    int px0 = texel(Math.min(uA, uB) * sw, sw);
                    int px1 = Math.max(px0, texel(Math.max(uA, uB) * sw - 1e-6, sw));
                    int py0 = texel(Math.min(vA, vB) * sh, sh);
                    int py1 = Math.max(py0, texel(Math.max(vA, vB) * sh - 1e-6, sh));
                    isOpaque = false;
                    cellScan:
                    for (int py = py0; py <= py1; py++) {
                        for (int px = px0; px <= px1; px++) {
                            if (sampleOpaque(contents, img, px, py, alphaThreshold)) {
                                isOpaque = true;
                                break cellScan;
                            }
                        }
                    }
                }
                if (isOpaque) {
                    opaque[gy * gxCount + gx] = 1;
                    opaqueCount++;
                }
            }
        }
        if (opaqueCount == 0) return nextFaceId;
        if (opaqueCount == opaque.length) return -1;

        return emitGreedyRects(vs, opaque, gxCount, gyCount, (byte) 1, materialId, translucent,
                argb, nextFaceId, out, sourceCell);
    }

    private static boolean isDegenerateQuad(CompiledMesh.Vertex[] vs) {
        for (int i = 0; i < 4; i++) {
            Vec a = vs[i].pos();
            for (int j = i + 1; j < 4; j++) {
                Vec d = a.minus(vs[j].pos());
                if (d.dot(d) < 1e-8) return true;
            }
        }
        return false;
    }

    private static boolean isAxisAlignedUvRect(double[] su, double[] sv) {
        double du01 = su[1] - su[0], dv01 = sv[1] - sv[0];
        double du03 = su[3] - su[0], dv03 = sv[3] - sv[0];
        double eps = 1e-4;
        boolean aligned = (Math.abs(du01) <= eps && Math.abs(dv03) <= eps)
                || (Math.abs(dv01) <= eps && Math.abs(du03) <= eps);
        if (!aligned) return false;
        return Math.abs((su[0] + du01 + du03) - su[2]) <= eps
                && Math.abs((sv[0] + dv01 + dv03) - sv[2]) <= eps;
    }

    private static int texel(double pixel, int size) {
        return Math.clamp((int) Math.floor(pixel), 0, size - 1);
    }

    private static boolean hasAnyOpaqueTexel(SpriteContents contents, NativeImage img, int sw, int sh,
                                             SpriteUv uv, int alphaThreshold) {
        double[] su = uv.u, sv = uv.v;
        for (int i = 0; i < 4; i++) {
            int px = texel(su[i] * sw, sw);
            int py = texel(sv[i] * sh, sh);
            if (sampleOpaque(contents, img, px, py, alphaThreshold)) return true;
        }
        int stepsU = Math.max(2, Math.min(32, (int) Math.ceil((uv.maxU - uv.minU) * sw)));
        int stepsV = Math.max(2, Math.min(32, (int) Math.ceil((uv.maxV - uv.minV) * sh)));
        for (int gy = 0; gy < stepsV; gy++) {
            double t = (gy + 0.5) / stepsV;
            for (int gx = 0; gx < stepsU; gx++) {
                double s = (gx + 0.5) / stepsU;
                double lu = bilerp(su[0], su[1], su[2], su[3], s, t);
                double lv = bilerp(sv[0], sv[1], sv[2], sv[3], s, t);
                int px = texel(lu * sw, sw);
                int py = texel(lv * sh, sh);
                if (sampleOpaque(contents, img, px, py, alphaThreshold)) return true;
            }
        }
        return false;
    }

    private static NativeImage readableImage(SpriteContents contents) {
        try {
            NativeImage orig = contents.getOriginalImage();
            if (orig != null && orig.getWidth() > 0 && orig.getHeight() > 0) {
                orig.getPixelRGBA(0, 0);
                return orig;
            }
        } catch (Throwable ex) {
            HexieNeoForgeMod.LOGGER.debug("Sprite original image unreadable for {}", contents.name(), ex);
        }
        return null;
    }

    private static boolean sampleOpaque(SpriteContents contents, NativeImage img, int px, int py, int alphaThreshold) {
        if (img != null) {
            try {
                int alpha = (img.getPixelRGBA(px, py) >>> 24) & 0xFF;
                return alpha >= alphaThreshold;
            } catch (Throwable ex) {
                HexieNeoForgeMod.LOGGER.debug("Sprite pixel alpha read failed at ({}, {}) for {}", px, py, contents.name(), ex);
            }
        }
        SpriteAlphaMap cached = resolveSpriteAlpha(contents);
        if (cached != SpriteAlphaMap.UNKNOWN) {
            return cached.alphaAt(px, py) >= alphaThreshold;
        }
        try {
            return !contents.isTransparent(0, px, py);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static double bilerp(double v0, double v1, double v2, double v3, double s, double t) {
        double a = v0 + (v1 - v0) * t;
        double b = v3 + (v2 - v3) * t;
        return a + (b - a) * s;
    }

    private static CompiledMesh.Vertex bilerpVertex(CompiledMesh.Vertex[] vs, double s, double t) {
        double px = bilerp(vs[0].pos().x(), vs[1].pos().x(), vs[2].pos().x(), vs[3].pos().x(), s, t);
        double py = bilerp(vs[0].pos().y(), vs[1].pos().y(), vs[2].pos().y(), vs[3].pos().y(), s, t);
        double pz = bilerp(vs[0].pos().z(), vs[1].pos().z(), vs[2].pos().z(), vs[3].pos().z(), s, t);
        double nx = bilerp(vs[0].normal().x(), vs[1].normal().x(), vs[2].normal().x(), vs[3].normal().x(), s, t);
        double ny = bilerp(vs[0].normal().y(), vs[1].normal().y(), vs[2].normal().y(), vs[3].normal().y(), s, t);
        double nz = bilerp(vs[0].normal().z(), vs[1].normal().z(), vs[2].normal().z(), vs[3].normal().z(), s, t);
        double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
        Vec n = nl > 1e-6 ? new Vec(nx / nl, ny / nl, nz / nl) : vs[0].normal();
        double u = bilerp(vs[0].u(), vs[1].u(), vs[2].u(), vs[3].u(), s, t);
        double v = bilerp(vs[0].v(), vs[1].v(), vs[2].v(), vs[3].v(), s, t);
        return new CompiledMesh.Vertex(new Vec(px, py, pz), n, u, v);
    }
}
