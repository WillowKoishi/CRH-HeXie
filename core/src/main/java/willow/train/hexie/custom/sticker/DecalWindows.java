package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.payload.DecalFragment;
import willow.train.hexie.base.space.payload.DecalFragment.Mesh;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.DecalProjection.Line;
import willow.train.hexie.custom.sticker.DecalProjection.Point;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;

/** Exclude the opening and any trim present on the painted side of the wall.
 * Clipping is done in triangle barycentric coordinates so UV and local position stay continuous. */
public final class DecalWindows {
    private static final List<List<Point>> TRIANGLE = List.of(List.of(
            new Point(0, 0), new Point(1, 0), new Point(0, 1)));
    private static final int CORNER_STEPS = 6; // ParametricWindowSpec.DEFAULT_CORNER_SEGMENTS
    private final List<Window> windows = new ArrayList<>();
    private final Cache cache;

    private record Shape(Vec center, Face face, float width, float height, float radius, int frameSide, float inset) {
        static Shape of(StickerEntry entry) {
            var w = entry.window();
            int side = w.frameThickness() > 1e-5 ? w.frameSide() : 0;
            return new Shape(StickerPlaneMath.unproject(entry.anchorCell(), entry.facing(), w.offsetU(), w.offsetV(), 0),
                    entry.facing(), w.width(), w.height(), w.effectiveCornerRadius(), side,
                    side == 0 ? 0 : w.frameThickness());
        }
    }
    private record Key(Mesh mesh, Mat4 placement, List<Shape> shapes) {}

    /** Session-local bounded reuse across chunk unloads and carriage snapshot replacements.
     * Keys use the actual geometry, so changing the PNG, frame colour or glass tint needs no new cut. */
    public static final class Cache {
        private static final int BUDGET = 8 * 1024 * 1024;
        private record Cut(List<Mesh> meshes, int bytes) {}
        private final LinkedHashMap<Key, Cut> cuts = new LinkedHashMap<>(64, .75f, true);
        private int used;

        public void clear() {
            cuts.clear();
            used = 0;
        }

        private void remember(Key key, List<Mesh> meshes) {
            int bytes = 384 + key.mesh.encodedBytes() + 96 * key.shapes.size();
            for (var m : meshes) if (m != key.mesh) bytes += m.encodedBytes() + 96;
            if (bytes > BUDGET / 2) return;
            cuts.put(key, new Cut(meshes, bytes));
            used += bytes;
            var oldest = cuts.values().iterator();
            while (used > BUDGET || cuts.size() > 4096) {
                used -= oldest.next().bytes;
                oldest.remove();
            }
        }
    }

    private record Window(Shape shape, Vec right, Vec up, Vec normal, double width, double height,
                          Line[] outer, Line[] aperture) {
        Window(Shape shape) {
            this(shape, StickerPlaneMath.axisU(shape.face), StickerPlaneMath.axisV(shape.face),
                    StickerPlaneMath.outward(shape.face), shape.width * .5, shape.height * .5,
                    outline(shape, 0), shape.frameSide == 0 ? null : outline(shape, shape.inset));
        }

        private static Line[] outline(Shape shape, double inset) {
            double width = shape.width * .5, height = shape.height * .5;
            double limit = Math.min(width, height) - 1e-4;
            inset = Math.min(inset, limit);
            width -= inset;
            height -= inset;
            if (width <= 1e-4 || height <= 1e-4) return new Line[0];
            double radius = Math.max(0, Math.min(shape.radius, limit) - inset);
            var loop = StickerPlaneMath.sampleRoundedRect(0, 0, width, height, radius, radius > 1e-6 ? CORNER_STEPS : 1);
            var edges = new ArrayList<Line>(loop.size());
            var prev = loop.get(loop.size() - 1);
            for (var p : loop) {
                if (!prev.equals(p)) edges.add(Line.edge(new Point(prev.u(), prev.v()), new Point(p.u(), p.v())));
                prev = p;
            }
            return edges.toArray(Line[]::new);
        }

        private boolean outside(Vec a, Vec b, Vec c, Vec axis, double lo, double hi) {
            double x = a.dot(axis), y = b.dot(axis), z = c.dot(axis);
            return x < lo && y < lo && z < lo || x > hi && y > hi && z > hi;
        }

        boolean near(Vec point, double radius) {
            Vec v = point.subtract(shape.center);
            return Math.abs(v.dot(normal)) <= radius + 1.06 && Math.abs(v.dot(up)) <= radius + height
                    && Math.abs(v.dot(right)) <= radius + width;
        }

        List<List<Point>> subtract(List<List<Point>> input, Vec p, Vec q, Vec r, int winding) {
            Vec a = p.subtract(shape.center), b = q.subtract(shape.center), c = r.subtract(shape.center);
            // Same entry interval as WindowDepthField plus the small rendering bias.
            if (outside(a, b, c, normal, -1.06, .86) || outside(a, b, c, right, -width, width)
                    || outside(a, b, c, up, -height, height)) return input;
            Vec e = b.subtract(a), f = c.subtract(a);
            Vec n = e.cross(f);
            double facing = n.dot(normal);
            if (facing * facing < .0625 * n.lengthSquared()) return input;
            // A mesh may cover both skins. Determine the painted side per triangle, even on thin panels.
            Line[] edges = facing * winding * shape.frameSide < 0 ? aperture : outer;
            if (edges.length == 0) return input;
            Line[] clip = new Line[edges.length + 2];
            Line depth = new Line(e.dot(normal), f.dot(normal), a.dot(normal));
            clip[0] = depth.above(-1.06);
            clip[1] = depth.below(.86);
            for (int i = 0; i < edges.length; i++) {
                Line edge = edges[i];
                Vec direction = right.scale(edge.a()).add(up.scale(edge.b()));
                clip[i + 2] = new Line(e.dot(direction), f.dot(direction), a.dot(direction) + edge.c());
            }
            return DecalProjection.subtract(input, clip, null);
        }
    }

    public DecalWindows(List<StickerEntry> entries) {
        this(entries, null);
    }

    public DecalWindows(List<StickerEntry> entries, Cache cache) {
        this.cache = cache;
        for (var e : entries) if (e.mode() == StickerMode.WINDOW) windows.add(new Window(Shape.of(e)));
    }

    public boolean isEmpty() { return windows.isEmpty(); }

    /** Empty when covered. An untouched mesh is reused. A cut can exceed one 16-bit index buffer. */
    public List<Mesh> visible(Mesh mesh, Mat4 toSpace) {
        if (windows.isEmpty()) return List.of(mesh);
        Vec center = toSpace.transformPosition(mesh.center());
        Vec d = mesh.halfSize();
        // Sum of transformed half-axes bounds a mirrored, scaled or sheared mesh as well.
        double radius = toSpace.transformDirection(new Vec(d.x(), 0, 0)).length()
                + toSpace.transformDirection(new Vec(0, d.y(), 0)).length()
                + toSpace.transformDirection(new Vec(0, 0, d.z())).length();
        List<Window> nearby = null;
        for (var window : windows) {
            if (!window.near(center, radius)) continue;
            if (nearby == null) nearby = new ArrayList<>(2);
            nearby.add(window);
        }
        if (nearby == null) return List.of(mesh);
        if (cache == null) return clip(mesh, toSpace, nearby);
        var key = new Key(mesh, toSpace, nearby.stream().map(Window::shape).toList());
        var cached = cache.cuts.get(key);
        if (cached != null) return cached.meshes;
        var result = clip(mesh, toSpace, nearby);
        cache.remember(key, result);
        return result;
    }

    private static List<Mesh> clip(Mesh mesh, Mat4 toSpace, List<Window> nearby) {
        DecalFragment.Builder out = null;
        List<Mesh> completed = null;
        // DecalProjection stores outward-facing triangles in owner-local space.
        int winding = toSpace.determinant3x3() < 0 ? -1 : 1;
        for (int i = 0; i < mesh.indexCount(); i += 3) {
            int ia = mesh.index(i), ib = mesh.index(i + 1), ic = mesh.index(i + 2);
            Vec a = mesh.position(ia), b = mesh.position(ib), c = mesh.position(ic);
            Vec p = toSpace.transformPosition(a), q = toSpace.transformPosition(b), r = toSpace.transformPosition(c);
            var pieces = TRIANGLE;
            for (var w : nearby) {
                pieces = w.subtract(pieces, p, q, r, winding);
                if (pieces.isEmpty()) break;
            }
            if (pieces == TRIANGLE && out == null) continue;
            if (out == null) {
                out = new DecalFragment.Builder();
                for (int j = 0; j < i; j += 3) {
                    out.triangle(copy(out, mesh, j), copy(out, mesh, j + 1), copy(out, mesh, j + 2));
                }
            }
            for (var poly : pieces) {
                if (!out.fitsPolygon(poly.size()) && !out.isEmpty()) {
                    if (completed == null) completed = new ArrayList<>(2);
                    completed.add(out.build());
                    out = new DecalFragment.Builder();
                }
                int first = -1, prev = -1;
                for (Point k : poly) {
                    double x = k.x(), y = k.y(), z = 1 - x - y;
                    int next = out.vertex(a.scale(z).add(b.scale(x)).add(c.scale(y)),
                            z * mesh.u(ia) + x * mesh.u(ib) + y * mesh.u(ic),
                            z * mesh.v(ia) + x * mesh.v(ib) + y * mesh.v(ic));
                    if (first == -1) first = next;
                    else if (prev != -1) out.triangle(first, prev, next);
                    prev = next;
                }
            }
        }
        if (out == null) return List.of(mesh);
        if (completed == null) return out.isEmpty() ? List.of() : List.of(out.build());
        if (!out.isEmpty()) completed.add(out.build());
        return List.copyOf(completed);
    }

    private static int copy(DecalFragment.Builder b, Mesh mesh, int i) {
        int j = mesh.index(i);
        return b.vertex(mesh.position(j), mesh.u(j), mesh.v(j));
    }
}
