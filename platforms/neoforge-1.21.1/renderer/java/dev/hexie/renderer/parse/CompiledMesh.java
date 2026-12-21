package dev.hexie.renderer.parse;

import dev.hexie.renderer.Bounds;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.QuantizedSection;
import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.Triangle;
import dev.hexie.renderer.Vec;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import java.util.*;

/**
 * Compiled LOD0 geometry retaining unculled oriented triangles, normals, UVs, material ranges,
 * seam indices, and optional local 16-bit UNORM quantization + UV block encoding.
 *
 * <p>{@link #canonicalize()} is strictly opt-in: callers with fixed vertex-index topology
 * (e.g. {@link dev.hexie.renderer.ProceduralDeform}) retain exact input triangle order unless
 * they explicitly invoke {@link #canonicalize()}.
 */
public final class CompiledMesh {
    public record Vertex(Vec pos, Vec normal, double u, double v) {
        public Vertex transform(Pose pose) {
            Vec p = pose.apply(pos);
            Vec n = pose.transformNormal(normal);
            return new Vertex(p, n, u, v);
        }

        private Vertex transform(Pose pose, Vertex source, Vertex mapped) {
            if (normal != source.normal) return transform(pose);
            return new Vertex(pose.apply(pos), mapped.normal, u, v);
        }
    }

    /** sourceCell is shared by a block's faces in mesh space. Curved skins may extend beyond that cell. */
    public record Tri(int originalFaceId, Vertex a, Vertex b, Vertex c, String materialId, int argb, boolean translucent,
                      Cell sourceCell) {
        public Tri(int originalFaceId, Vertex a, Vertex b, Vertex c, String materialId, int argb, boolean translucent) {
            this(originalFaceId, a, b, c, materialId, argb, translucent, null);
        }

        public Tri withSourceCell(Cell cell) {
            return Objects.equals(sourceCell, cell) ? this : new Tri(originalFaceId, a, b, c, materialId, argb, translucent, cell);
        }

        private Vec areaVector() {
            double bx = b.pos.x() - a.pos.x(), by = b.pos.y() - a.pos.y(), bz = b.pos.z() - a.pos.z();
            double cx = c.pos.x() - a.pos.x(), cy = c.pos.y() - a.pos.y(), cz = c.pos.z() - a.pos.z();
            return new Vec(by * cz - bz * cy, bz * cx - bx * cz, bx * cy - by * cx);
        }

        public Vec geometricNormal() {
            Vec n = areaVector();
            double len = Math.sqrt(n.dot(n));
            return len > 1e-12 ? n.times(1.0 / len) : new Vec(0, 1, 0);
        }

        public double area2() {
            // Canonicalization only needs the magnitude, once per input triangle.
            double bx = b.pos.x() - a.pos.x(), by = b.pos.y() - a.pos.y(), bz = b.pos.z() - a.pos.z();
            double cx = c.pos.x() - a.pos.x(), cy = c.pos.y() - a.pos.y(), cz = c.pos.z() - a.pos.z();
            double x = by * cz - bz * cy;
            double y = bz * cx - bx * cz;
            double z = bx * cy - by * cx;
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("non-finite position");
            }
            return Math.sqrt(x * x + y * y + z * z);
        }

        public Tri transform(Pose pose) {
            return transform(pose, pose.flipsWinding(), null, null, null);
        }

        private Tri transform(Pose pose, boolean flip, Tri previous, Tri mapped, Cell block) {
            // Cluster meshes already carry cell-local ownership. Move it into the same space as the window.
            if (sourceCell != null) {
                block = previous != null && previous.sourceCell == sourceCell ? mapped.sourceCell : sourceCell.transform(pose);
            }
            // A baked quad emits (A,B,C) then (A,C,D). Reuse only the exact immutable
            // source corners. Coincident positions can have distinct UVs and normals.
            Vertex ta = previous != null && a == previous.a ? mapped.a : a.transform(pose);
            Vertex tb = previous != null && b == previous.c
                    ? (flip ? mapped.b : mapped.c) : b.transform(pose, a, ta);
            Vertex tc = previous != null && c == previous.b
                    ? (flip ? mapped.c : mapped.b) : c.transform(pose, a, ta);
            if (flip) {
                return new Tri(originalFaceId, ta, tc, tb, materialId, argb, translucent, block);
            }
            return new Tri(originalFaceId, ta, tb, tc, materialId, argb, translucent, block);
        }
    }

    /** One bake only. Sharing immutable faces preserves every original index, winding and material. */
    public static final class VertexPool {
        private final ObjectOpenHashSet<Vec> vectors = new ObjectOpenHashSet<>();
        private final ObjectOpenHashSet<Vertex> vertices = new ObjectOpenHashSet<>();

        private final ObjectOpenHashSet<Tri> faces = new ObjectOpenHashSet<>();

        Tri share(Tri face) {
            return faces.addOrGet(face);
        }

        Vertex share(Vertex v) {
            Vertex known = vertices.get(v);
            if (known != null) return known;
            Vec pos = vectors.addOrGet(v.pos);
            Vec normal = vectors.addOrGet(v.normal);
            if (pos != v.pos || normal != v.normal) v = new Vertex(pos, normal, v.u, v.v);
            vertices.add(v);
            return v;
        }
    }

    public record Submesh(String materialId, int start, int end, int argb, boolean translucent) {}

    /** Per-block 16-bit UV encoding preserving negative UVs and tiling outside [0, 1]. */
    public record UvBlock(double uMin, double uScale, double vMin, double vScale, short[] encoded) {
        public static UvBlock encode(List<Tri> tris) {
            if (tris.isEmpty()) return new UvBlock(0, 1, 0, 1, new short[0]);
            double uMin = Double.POSITIVE_INFINITY, uMax = Double.NEGATIVE_INFINITY;
            double vMin = Double.POSITIVE_INFINITY, vMax = Double.NEGATIVE_INFINITY;
            for (var t : tris) {
                for (var vx : List.of(t.a, t.b, t.c)) {
                    uMin = Math.min(uMin, vx.u); uMax = Math.max(uMax, vx.u);
                    vMin = Math.min(vMin, vx.v); vMax = Math.max(vMax, vx.v);
                }
            }
            double uScale = Math.max(1e-9, uMax - uMin);
            double vScale = Math.max(1e-9, vMax - vMin);
            short[] out = new short[tris.size() * 6];
            int k = 0;
            for (var t : tris) {
                for (var vx : List.of(t.a, t.b, t.c)) {
                    out[k++] = (short) Math.max(0, Math.min(65535, Math.round((vx.u - uMin) / uScale * 65535.0)));
                    out[k++] = (short) Math.max(0, Math.min(65535, Math.round((vx.v - vMin) / vScale * 65535.0)));
                }
            }
            return new UvBlock(uMin, uScale, vMin, vScale, out);
        }

        public double decodeU(int vertexIndex) {
            return uMin + (Short.toUnsignedInt(encoded[vertexIndex * 2]) / 65535.0) * uScale;
        }

        public double decodeV(int vertexIndex) {
            return vMin + (Short.toUnsignedInt(encoded[vertexIndex * 2 + 1]) / 65535.0) * vScale;
        }
    }

    public static final CompiledMesh EMPTY = new CompiledMesh(List.of(), List.of(), Set.of(), true);

    private final List<Tri> triangles;
    private final List<Submesh> submeshes;
    private final Set<Integer> seamVertices;
    private final boolean canonical;
    private final boolean diskCacheable;

    // The model owns its range lookups. Equal geometry across different models is shared in MeshDiskCache.
    private volatile IndexedLodMesh.Cache indexCache;

    // Keep one identity placement so parallel window cuts share the same immutable
    // shell and its carriageCut. A fully tagged mesh needs no fallback cell.
    private record Placement(Cell fallback, CompiledMesh mesh) {}
    private volatile Placement placement;

    IndexedLodMesh.Cache indexCache(boolean create) {
        IndexedLodMesh.Cache cache = indexCache;
        if (cache != null || !create) return cache;
        synchronized (this) {
            if (indexCache == null) indexCache = new IndexedLodMesh.Cache();
            return indexCache;
        }
    }

    public CompiledMesh(List<Tri> triangles, List<Submesh> submeshes, Set<Integer> seamVertices) {
        this(triangles, submeshes, seamVertices, false);
    }

    private CompiledMesh(List<Tri> triangles, List<Submesh> submeshes, Set<Integer> seamVertices, boolean canonical) {
        this(triangles, submeshes, seamVertices, canonical, true);
    }

    private CompiledMesh(List<Tri> triangles, List<Submesh> submeshes, Set<Integer> seamVertices,
                         boolean canonical, boolean diskCacheable) {
        this.diskCacheable = diskCacheable;
        this.triangles = List.copyOf(triangles);
        this.submeshes = List.copyOf(submeshes);
        this.seamVertices = Set.copyOf(seamVertices);
        this.canonical = canonical;
    }

    /** Preview and incomplete geometry may be drawn normally but must not populate derived disk caches. */
    public CompiledMesh withoutDiskCache() {
        return isEmpty() || !diskCacheable ? this
                : new CompiledMesh(triangles, submeshes, seamVertices, canonical, false);
    }

    public boolean diskCacheable() { return diskCacheable; }

    /** Keep the surviving seam positions when a cut or a style partition changes face order. */
    public CompiledMesh withTriangles(List<Tri> replacements) {
        if (replacements.isEmpty()) return EMPTY;
        return fromPositions(replacements, seamPositions(), diskCacheable);
    }

    private static CompiledMesh fromPositions(List<Tri> faces, Set<Vec> seams, boolean cacheable) {
        return new CompiledMesh(faces, buildContiguousSubmeshes(faces),
                remapSeamPositions(faces, seams), false, cacheable);
    }

    @FunctionalInterface
    public interface VertexDeformer {
        Vertex map(int cornerIndex, Vertex source);
    }

    /** Preserve face order and cell ownership. A seam can split into several positions during deformation. */
    public CompiledMesh deform(VertexDeformer deformer) {
        if (isEmpty()) return this;
        var result = new ArrayList<Tri>(triangles.size());
        var seams = seamPositions();
        var moved = seams == null ? null : new HashSet<Vec>(seams.size());
        int i = 0;
        for (Tri t : triangles) {
            Vertex a = deformer.map(i++, t.a);
            Vertex b = deformer.map(i++, t.b);
            Vertex c = deformer.map(i++, t.c);
            result.add(new Tri(t.originalFaceId, a, b, c, t.materialId, t.argb, t.translucent, t.sourceCell));
            if (seams != null) {
                if (seams.contains(t.a.pos)) moved.add(a.pos);
                if (seams.contains(t.b.pos)) moved.add(b.pos);
                if (seams.contains(t.c.pos)) moved.add(c.pos);
            }
        }
        return new CompiledMesh(result, submeshes, remapSeamPositions(result, moved), false, diskCacheable);
    }

    public static CompiledMesh of(List<Tri> triangles) {
        if (triangles.isEmpty()) return EMPTY;
        return new CompiledMesh(triangles, buildContiguousSubmeshes(triangles), Set.of(), false);
    }

    /**
     * Wraps triangles already known to satisfy canonical invariants (e.g. reloaded from persistent
     * {@code .hxsm} cache) without re-sorting or re-normalizing.
     */
    public static CompiledMesh ofCanonical(List<Tri> triangles) {
        if (triangles == null || triangles.isEmpty()) return EMPTY;
        return new CompiledMesh(triangles, buildContiguousSubmeshes(triangles), Set.of(), true);
    }

    /**
     * Wraps triangles, submeshes, and seam indices already known to satisfy canonical invariants
     * without re-sorting or re-normalizing.
     */
    public static CompiledMesh ofCanonical(List<Tri> triangles, List<Submesh> submeshes, Set<Integer> seamVertices) {
        if (triangles == null || triangles.isEmpty()) return EMPTY;
        List<Submesh> subs = (submeshes == null || submeshes.isEmpty())
                ? buildContiguousSubmeshes(triangles)
                : submeshes;
        Set<Integer> seams = seamVertices == null ? Set.of() : seamVertices;
        return new CompiledMesh(triangles, subs, seams, true);
    }

    private static List<Submesh> buildContiguousSubmeshes(List<Tri> ordered) {
        var subs = new ArrayList<Submesh>();
        int start = 0;
        while (start < ordered.size()) {
            Tri first = ordered.get(start);
            int end = start + 1;
            while (end < ordered.size()
                    && Objects.equals(ordered.get(end).materialId, first.materialId)
                    && ordered.get(end).argb == first.argb
                    && ordered.get(end).translucent == first.translucent) {
                end++;
            }
            subs.add(new Submesh(first.materialId, start, end, first.argb, first.translucent));
            start = end;
        }
        return subs;
    }

    public List<Tri> triangles() { return triangles; }
    public List<Submesh> submeshes() { return submeshes; }
    public Set<Integer> seamVertices() { return seamVertices; }
    public boolean isEmpty() { return triangles.isEmpty(); }
    public boolean isCanonical() { return canonical; }

    public static String normalizeMaterialId(String materialId) {
        return (materialId == null || materialId.isBlank()) ? "atlas:blocks" : materialId;
    }

    public static boolean normalizeTranslucent(String normalizedMaterialId, int argb, boolean translucent) {
        return translucent
                || "translucent".equals(normalizedMaterialId)
                || normalizedMaterialId.endsWith(":translucent")
                || (((argb >>> 24) & 0xFF) < 255);
    }

    private record CanonKey(boolean translucent, String materialId, int argb) implements Comparable<CanonKey> {
        @Override
        public int compareTo(CanonKey o) {
            int c = Boolean.compare(this.translucent, o.translucent);
            if (c != 0) return c;
            c = this.materialId.compareTo(o.materialId);
            if (c != 0) return c;
            return Integer.compare(this.argb, o.argb);
        }
    }

    /**
     * Opt-in deterministic canonicalization: strips degenerate zero-area triangles, normalizes blank
     * materials to {@code "atlas:blocks"}, enforces {@code translucent=true} for {@code :translucent}
     * materials and translucent ARGB colors, normalizes all vertex normals to unit length (falling back
     * to geometric normal), coalesces fragmented submeshes with opaque preceding translucent, and remaps
     * {@link #seamVertices()} to the resulting deduplicated vertex indices. O(1) idempotent.
     */
    public CompiledMesh canonicalize() {
        return canonicalize(null);
    }

    public CompiledMesh canonicalize(VertexPool pool) {
        return canonical ? this : canonicalize(triangles, seamPositions(), diskCacheable, pool);
    }

    /** Bake once, without building and discarding submesh ranges in the original order. */
    public static CompiledMesh bake(List<Tri> triangles) {
        return bake(triangles, null);
    }

    public static CompiledMesh bake(List<Tri> triangles, VertexPool pool) {
        return canonicalize(triangles, null, true, pool);
    }

    private static CompiledMesh canonicalize(List<Tri> triangles, Set<Vec> seamPositions,
                                             boolean diskCacheable, VertexPool pool) {
        if (triangles.isEmpty()) return EMPTY;

        TreeMap<CanonKey, ArrayList<Tri>> buckets = null;
        // A cut produces consecutive runs of the same material. Keep the last bucket
        // without changing the canonical order or the order within each run.
        CanonKey last = null;
        ArrayList<Tri> bucket = null;
        int surviving = 0;
        for (var t : triangles) {
            double a2 = t.area2();
            if (!(a2 > 1e-11 && Double.isFinite(a2))) continue;
            String mat = normalizeMaterialId(t.materialId);
            boolean tr = normalizeTranslucent(mat, t.argb, t.translucent);
            Vertex va = normalizeVertex(t.a, t);
            Vertex vb = normalizeVertex(t.b, t);
            Vertex vc = normalizeVertex(t.c, t);
            if (pool != null) {
                va = pool.share(va);
                vb = pool.share(vb);
                vc = pool.share(vc);
            }
            Tri normTri = (va == t.a && vb == t.b && vc == t.c
                    && mat.equals(t.materialId) && tr == t.translucent)
                    ? t
                    : new Tri(t.originalFaceId, va, vb, vc, mat, t.argb, tr, t.sourceCell);
            if (pool != null) normTri = pool.share(normTri);
            if (last == null) {
                last = new CanonKey(tr, mat, t.argb);
                bucket = new ArrayList<>(Math.min(256, triangles.size()));
            } else if (tr != last.translucent || t.argb != last.argb || !mat.equals(last.materialId)) {
                if (buckets == null) {
                    buckets = new TreeMap<>();
                    buckets.put(last, bucket);
                }
                last = new CanonKey(tr, mat, t.argb);
                bucket = buckets.computeIfAbsent(last, k -> new ArrayList<>());
            }
            bucket.add(normTri);
            surviving++;
        }

        if (surviving == 0) return EMPTY;
        if (buckets == null) {
            var range = new Submesh(last.materialId, 0, surviving, last.argb, last.translucent);
            return new CompiledMesh(bucket, List.of(range), remapSeamPositions(bucket, seamPositions),
                    true, diskCacheable);
        }

        var ordered = new ArrayList<Tri>(surviving);
        var subs = new ArrayList<Submesh>(buckets.size());
        for (var entry : buckets.entrySet()) {
            CanonKey key = entry.getKey();
            ArrayList<Tri> list = entry.getValue();
            int start = ordered.size();
            ordered.addAll(list);
            subs.add(new Submesh(key.materialId, start, ordered.size(), key.argb, key.translucent));
        }

        Set<Integer> remappedSeams = remapSeamPositions(ordered, seamPositions);

        return new CompiledMesh(ordered, subs, remappedSeams, true, diskCacheable);
    }

    // Seam indices count distinct positions in first-use order, including shared corners.
    private Set<Vec> seamPositions() {
        return seamVertices.isEmpty() ? null : extractSeamPositions(triangles, seamVertices, null);
    }

    private static Set<Vec> extractSeamPositions(List<Tri> faces, Set<Integer> indices, Pose pose) {
        var result = new HashSet<Vec>(indices.size());
        var seen = new ObjectOpenHashSet<Vec>();
        for (Tri face : faces) {
            for (int k = 0; k < 3; k++) {
                Vec p = corner(face, k);
                if (seen.add(p) && indices.contains(seen.size() - 1)) {
                    result.add(pose == null ? p : pose.apply(p));
                    if (result.size() == indices.size()) return result;
                }
            }
        }
        return result;
    }

    private static Set<Integer> remapSeamPositions(List<Tri> faces, Set<Vec> positions) {
        if (positions == null || positions.isEmpty()) return Set.of();
        var result = new HashSet<Integer>();
        var seen = new ObjectOpenHashSet<Vec>();
        for (Tri face : faces) {
            for (int k = 0; k < 3; k++) {
                Vec p = corner(face, k);
                if (seen.add(p) && positions.contains(p)) {
                    result.add(seen.size() - 1);
                    if (result.size() == positions.size()) return result;
                }
            }
        }
        return result;
    }

    private static Vec corner(Tri face, int k) {
        return (k == 0 ? face.a : k == 1 ? face.b : face.c).pos;
    }

    private static Vertex normalizeVertex(Vertex v, Tri face) {
        Vec n = v.normal;
        double len2 = n.dot(n);
        if (!(len2 > 1e-12 && Double.isFinite(len2))) {
            return new Vertex(v.pos, face.geometricNormal(), v.u, v.v);
        }
        if (Math.abs(len2 - 1.0) > 1e-7) {
            double inv = 1.0 / Math.sqrt(len2);
            return new Vertex(v.pos, new Vec(n.x() * inv, n.y() * inv, n.z() * inv), v.u, v.v);
        }
        return v;
    }

    volatile StickerModifiedModelCache.CarriageCut carriageCut;

    public long retainedTriangleCount() {
        var cut = carriageCut;
        return triangles.size() + (cut == null || cut.result() == this ? 0L : cut.result().triangles().size());
    }

    private volatile Bounds localBounds;

    public Optional<Bounds> bounds() {
        if (triangles.isEmpty()) return Optional.empty();
        Bounds cached = localBounds;
        if (cached != null) return Optional.of(cached);
        cached = boundsOf(triangles);
        localBounds = cached;
        return Optional.of(cached);
    }

    static Bounds boundsOf(List<Tri> triangles) {
        double x0 = Double.POSITIVE_INFINITY, y0 = x0, z0 = x0;
        double x1 = Double.NEGATIVE_INFINITY, y1 = x1, z1 = x1;
        for (Tri tri : triangles) {
            for (int i = 0; i < 3; i++) {
                Vec p = (i == 0 ? tri.a : i == 1 ? tri.b : tri.c).pos;
                x0 = Math.min(x0, p.x()); x1 = Math.max(x1, p.x());
                y0 = Math.min(y0, p.y()); y1 = Math.max(y1, p.y());
                z0 = Math.min(z0, p.z()); z1 = Math.max(z1, p.z());
            }
        }
        return new Bounds(new Vec(x0, y0, z0), new Vec(x1, y1, z1));
    }

    public CompiledMesh transform(Pose pose) {
        return transform(pose, null);
    }

    private CompiledMesh withFallbackCell(Cell block) {
        Placement known = placement;
        if (known != null && (known.mesh == this || block.equals(known.fallback))) return known.mesh;
        synchronized (this) {
            known = placement;
            if (known != null && (known.mesh == this || block.equals(known.fallback))) return known.mesh;
            // Merging and material sorting can interleave tagged and untagged faces.
            ArrayList<Tri> tagged = null;
            for (int i = 0; i < triangles.size(); i++) {
                Tri face = triangles.get(i);
                if (face.sourceCell != null) continue;
                if (tagged == null) tagged = new ArrayList<>(triangles);
                tagged.set(i, face.withSourceCell(block));
            }
            CompiledMesh result = tagged == null ? this
                    : new CompiledMesh(tagged, submeshes, seamVertices, canonical, diskCacheable);
            placement = new Placement(block, result);
            return result;
        }
    }

    /** Assign an untagged block model's owner while baking its pose. Precompiled bodies keep their own cells. */
    public CompiledMesh transform(Pose pose, Cell block) {
        if (triangles.isEmpty() || pose == null) return this;
        if (pose.equals(Pose.IDENTITY)) return block == null ? this : withFallbackCell(block);
        var out = new ArrayList<Tri>(triangles.size());
        boolean flip = pose.flipsWinding();
        Tri previous = null, mapped = null;
        for (var t : triangles) {
            mapped = t.transform(pose, flip, previous, mapped, block);
            previous = t;
            out.add(mapped);
        }
        double det = pose.hasCustomLinear()
                ? pose.customLinear().determinant()
                : (pose.sx() * pose.sy() * pose.sz());
        boolean stillCanonical = this.canonical && Math.abs(det) > 1e-12;
        Set<Integer> remappedSeams = (!seamVertices.isEmpty() && (pose.flipsWinding() || Math.abs(det) <= 1e-12))
                ? remapSeamPositions(out, extractSeamPositions(triangles, seamVertices, pose))
                : seamVertices;
        return new CompiledMesh(out, submeshes, remappedSeams, stillCanonical, diskCacheable);
    }

    /**
     * Bakes per-instance ARGB tint and UV affine transform into triangle vertex colors and UVs
     * (used when geometry must be baked for CSG openings/decals while preserving {@link InstanceStyle}).
     */
    public CompiledMesh applyTintAndUv(int argbTint, float uvOffU, float uvOffV, float uvScaleU, float uvScaleV) {
        boolean hasTint = argbTint != 0xFFFFFFFF;
        boolean hasUv = uvOffU != 0.0f || uvOffV != 0.0f || uvScaleU != 1.0f || uvScaleV != 1.0f;
        if (triangles.isEmpty() || (!hasTint && !hasUv)) return this;
        var out = new ArrayList<Tri>(triangles.size());
        for (var t : triangles) {
            int newArgb = hasTint ? InstanceStyle.multiplyArgb(t.argb, argbTint) : t.argb;
            boolean newTranslucent = t.translucent || (((newArgb >>> 24) & 0xFF) < 255);
            Vertex va = hasUv ? new Vertex(t.a.pos, t.a.normal, t.a.u * uvScaleU + uvOffU, t.a.v * uvScaleV + uvOffV) : t.a;
            Vertex vb = hasUv ? new Vertex(t.b.pos, t.b.normal, t.b.u * uvScaleU + uvOffU, t.b.v * uvScaleV + uvOffV) : t.b;
            Vertex vc = hasUv ? new Vertex(t.c.pos, t.c.normal, t.c.u * uvScaleU + uvOffU, t.c.v * uvScaleV + uvOffV) : t.c;
            out.add(new Tri(t.originalFaceId, va, vb, vc, t.materialId, newArgb, newTranslucent, t.sourceCell));
        }
        List<Submesh> subs = buildContiguousSubmeshes(out);
        boolean stillCanonical = this.canonical;
        if (stillCanonical && hasTint && subs.size() > 1) {
            Submesh first = subs.get(0);
            CanonKey prev = new CanonKey(first.translucent, first.materialId, first.argb);
            for (int i = 1, sz = subs.size(); i < sz; i++) {
                Submesh s = subs.get(i);
                CanonKey cur = new CanonKey(s.translucent, s.materialId, s.argb);
                if (prev.compareTo(cur) >= 0) {
                    stillCanonical = false;
                    break;
                }
                prev = cur;
            }
        }
        return new CompiledMesh(out, subs, seamVertices, stillCanonical, diskCacheable);
    }

    public static CompiledMesh merge(List<CompiledMesh> parts) {
        return merge(parts, false, null);
    }

    /** Tag each part during the merge so cuts can recover its style without intermediate mesh copies. */
    public static CompiledMesh mergeWithFaceIds(List<CompiledMesh> parts, int[] faceIds) {
        if (parts.size() != faceIds.length) throw new IllegalArgumentException("Expected one face ID per part");
        return merge(parts, false, faceIds);
    }

    static CompiledMesh mergeAndBake(List<CompiledMesh> parts) {
        return merge(parts, true, null);
    }

    private static CompiledMesh merge(List<CompiledMesh> parts, boolean canonical, int[] faceIds) {
        int count = 0;
        for (var part : parts) count = Math.addExact(count, part.triangles.size());
        if (count == 0) return EMPTY;
        var tris = new ArrayList<Tri>(count);
        boolean cacheable = true;
        Set<Vec> seams = null;
        int i = 0;
        for (var part : parts) {
            if (faceIds == null) {
                tris.addAll(part.triangles);
            } else {
                int id = faceIds[i++];
                for (var t : part.triangles) {
                    tris.add(new Tri(id, t.a, t.b, t.c, t.materialId, t.argb, t.translucent, t.sourceCell));
                }
            }
            cacheable &= part.diskCacheable;
            if (!part.seamVertices.isEmpty()) {
                var positions = part.seamPositions();
                if (seams == null) seams = positions;
                else seams.addAll(positions);
            }
        }
        return canonical ? canonicalize(tris, seams, cacheable, null) : fromPositions(tris, seams, cacheable);
    }

    /** An opening can add thousands of faces. GPU backends only need the compiled mesh.
     * Materialize the position-only copy on the first CPU access, preserving primitive IDs. */
    public static final class TriangleView extends AbstractList<Triangle> implements RandomAccess {
        private final List<Tri> triangles;
        private final long baseId;
        private volatile List<Triangle> view;

        private TriangleView(List<Tri> triangles, long baseId) {
            this.triangles = triangles;
            this.baseId = baseId;
        }

        @Override public int size() { return triangles.size(); }

        @Override public Triangle get(int index) {
            List<Triangle> current = view;
            if (current == null) {
                var out = new ArrayList<Triangle>(triangles.size());
                for (int i = 0; i < triangles.size(); i++) {
                    Tri t = triangles.get(i);
                    out.add(new Triangle(baseId + i, t.a.pos, t.b.pos, t.c.pos));
                }
                view = current = out;
            }
            return current.get(index);
        }
    }

    public List<Triangle> toRendererTriangles(long baseId) {
        return new TriangleView(triangles, baseId);
    }

    /** Encodes positions with local 16-bit UNORM quantization and automatic precise fallback. */
    public QuantizedSection quantize(double maxError) {
        if (triangles.isEmpty()) throw new IllegalArgumentException("empty mesh");
        var verts = new ArrayList<Vec>(triangles.size() * 3);
        int[] indices = new int[triangles.size() * 3];
        var indexByKey = new LinkedHashMap<Vec, Integer>();
        int k = 0;
        for (var t : triangles) {
            for (int i = 0; i < 3; i++) {
                Vec p = corner(t, i);
                int idx = indexByKey.computeIfAbsent(p, v -> {
                    verts.add(v);
                    return verts.size() - 1;
                });
                indices[k++] = idx;
            }
        }
        return QuantizedSection.encode(verts, indices, seamVertices, maxError);
    }

    public UvBlock encodeUvs() {
        return UvBlock.encode(triangles);
    }

    /** Octahedral normal encoding to 2 signed 16-bit components. */
    public static short[] encodeOctNormal(Vec n) {
        double len = Math.sqrt(n.dot(n));
        double nx = len > 1e-12 ? n.x() / len : 0;
        double ny = len > 1e-12 ? n.y() / len : 1;
        double nz = len > 1e-12 ? n.z() / len : 0;
        double invL1 = 1.0 / (Math.abs(nx) + Math.abs(ny) + Math.abs(nz));
        double ox = nx * invL1;
        double oy = ny * invL1;
        if (nz < 0) {
            double wx = (1.0 - Math.abs(oy)) * (ox >= 0 ? 1.0 : -1.0);
            double wy = (1.0 - Math.abs(ox)) * (oy >= 0 ? 1.0 : -1.0);
            ox = wx;
            oy = wy;
        }
        short sx = (short) Math.max(-32767, Math.min(32767, Math.round(ox * 32767.0)));
        short sy = (short) Math.max(-32767, Math.min(32767, Math.round(oy * 32767.0)));
        return new short[]{sx, sy};
    }

    public static Vec decodeOctNormal(short sx, short sy) {
        double ox = sx / 32767.0;
        double oy = sy / 32767.0;
        double oz = 1.0 - Math.abs(ox) - Math.abs(oy);
        if (oz < 0) {
            double wx = (1.0 - Math.abs(oy)) * (ox >= 0 ? 1.0 : -1.0);
            double wy = (1.0 - Math.abs(ox)) * (oy >= 0 ? 1.0 : -1.0);
            ox = wx;
            oy = wy;
        }
        double len = Math.sqrt(ox * ox + oy * oy + oz * oz);
        return len > 1e-12 ? new Vec(ox / len, oy / len, oz / len) : new Vec(0, 1, 0);
    }

    /** Convenience helper: closed unit cube [x0,x1] x [y0,y1] x [z0,z1] oriented outward. */
    public static CompiledMesh box(double x0, double y0, double z0, double x1, double y1, double z1,
                                   String materialId, int argb, boolean translucent) {
        var tris = new ArrayList<Tri>(12);
        int id = 0;
        // +Z (South)
        id = addQuad(tris, id, new Vec(x0, y0, z1), new Vec(x1, y0, z1), new Vec(x1, y1, z1), new Vec(x0, y1, z1),
                new Vec(0, 0, 1), materialId, argb, translucent);
        // -Z (North)
        id = addQuad(tris, id, new Vec(x1, y0, z0), new Vec(x0, y0, z0), new Vec(x0, y1, z0), new Vec(x1, y1, z0),
                new Vec(0, 0, -1), materialId, argb, translucent);
        // +X (East)
        id = addQuad(tris, id, new Vec(x1, y0, z1), new Vec(x1, y0, z0), new Vec(x1, y1, z0), new Vec(x1, y1, z1),
                new Vec(1, 0, 0), materialId, argb, translucent);
        // -X (West)
        id = addQuad(tris, id, new Vec(x0, y0, z0), new Vec(x0, y0, z1), new Vec(x0, y1, z1), new Vec(x0, y1, z0),
                new Vec(-1, 0, 0), materialId, argb, translucent);
        // +Y (Up)
        id = addQuad(tris, id, new Vec(x0, y1, z1), new Vec(x1, y1, z1), new Vec(x1, y1, z0), new Vec(x0, y1, z0),
                new Vec(0, 1, 0), materialId, argb, translucent);
        // -Y (Down)
        addQuad(tris, id, new Vec(x0, y0, z0), new Vec(x1, y0, z0), new Vec(x1, y0, z1), new Vec(x0, y0, z1),
                new Vec(0, -1, 0), materialId, argb, translucent);
        return CompiledMesh.of(tris);
    }

    private static int addQuad(List<Tri> out, int faceId, Vec p0, Vec p1, Vec p2, Vec p3, Vec n,
                               String mat, int argb, boolean translucent) {
        Vertex v0 = new Vertex(p0, n, 0, 0);
        Vertex v1 = new Vertex(p1, n, 1, 0);
        Vertex v2 = new Vertex(p2, n, 1, 1);
        Vertex v3 = new Vertex(p3, n, 0, 1);
        out.add(new Tri(faceId++, v0, v1, v2, mat, argb, translucent));
        out.add(new Tri(faceId++, v0, v2, v3, mat, argb, translucent));
        return faceId;
    }
}
