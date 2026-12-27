package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.payload.DecalFragment;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * A single orthographic exposure shared by all target spaces. A triangle's depth is affine
 * in the image plane. Subtracting the convex, nearer portion of each overlapping triangle
 * gives exact visibility without a resolution-dependent depth texture or per-pixel geometry.
 */
public final class DecalProjection {
    private static final double EPS = 1e-9;
    /** Lift along the projector axis, also used to compare brush hits on a shared surface. */
    public static final double BIAS = 0.003;
    /** The block compiler lifts tinted overlays to avoid z fighting. This is not physical depth. */
    public static final double TINT_LAYER_OFFSET = 0.0005;
    private static final double PLANE_EPS = 1e-7;
    private static final int MAX_FACES = 65536;
    private static final int MAX_PIECES = 131072;

    /** Null carriage denotes the world. The inverse is captured at exposure, never at upload time. */
    public record Owner(UUID carriage, Cell cell, String partKey, Mat4 toLocal) {}

    public enum Layer { MODEL, BLOCK_ATLAS, EXCLUSION }

    /** Distances in blocks from the hit plane along its outward and inward normals. */
    public record Range(double towardPlayer, double inward) {
        public static final int MAX = 8;
        public static final Range DEFAULT = new Range(1, 4);

        public Range {
            if (!(towardPlayer >= 0 && towardPlayer <= MAX && inward >= 0 && inward <= MAX)) {
                throw new IllegalArgumentException("Invalid decal projection range");
            }
        }

        public double span() { return towardPlayer + inward; }
        public double reach() { return Math.max(towardPlayer, inward); }
    }

    public record Plane(Vec center, Vec right, Vec up, Vec normal, double width, double height, Range range) {
        public static Plane at(Vec point, Vec outward, Vec referenceUp, Vec referenceForward,
                               Vec gridOrigin, double width, double height, double degrees) {
            return at(point, outward, referenceUp, referenceForward, gridOrigin, width, height, degrees, Range.DEFAULT);
        }

        public static Plane at(Vec point, Vec outward, Vec referenceUp, Vec referenceForward,
                               Vec gridOrigin, double width, double height, double degrees, Range range) {
            Vec n = unit(outward);
            Vec ref = Math.abs(n.dot(referenceUp)) > 0.99 ? referenceForward : referenceUp;
            Vec x = unit(ref.cross(n));
            Vec y = n.cross(x);
            if (gridOrigin != null) {
                Vec relative = point.subtract(gridOrigin);
                double u = relative.dot(x), v = relative.dot(y);
                point = point.add(x.scale(Math.rint(16 * u) / 16 - u)).add(y.scale(Math.rint(16 * v) / 16 - v));
            }
            double angle = Math.toRadians(degrees), cos = Math.cos(angle), sin = Math.sin(angle);
            return new Plane(point, x.scale(cos).add(y.scale(sin)), y.scale(cos).subtract(x.scale(sin)),
                    n, width, height, range);
        }

        private static Vec unit(Vec v) {
            double len = v.length();
            if (!(len > 1e-10)) throw new IllegalArgumentException("Degenerate projection frame");
            return v.scale(1 / len);
        }

        /** Shift only the search volume. UVs and signed depths still use the hit point. */
        public Vec volumeCenter() {
            return center.add(normal.scale((range.towardPlayer - range.inward) * .5));
        }

        /** Conservative bounds of the entire projection volume for locating candidate owners. */
        public Vec extent() {
            return new Vec(extent(right.x(), up.x(), normal.x()), extent(right.y(), up.y(), normal.y()),
                    extent(right.z(), up.z(), normal.z()));
        }

        private double extent(double x, double y, double z) {
            return (Math.abs(x) * width + Math.abs(y) * height + Math.abs(z) * range.span()) * .5;
        }

        public Vec at(double u, double v, double z) {
            return center.add(right.scale((u - .5) * width)).add(up.scale((v - .5) * height)).add(normal.scale(z));
        }

        private Point project(Vec delta) {
            return new Point(delta.dot(right) / width + .5, delta.dot(up) / height + .5);
        }
    }

    record Point(double x, double y) {
        Point lerp(Point end, double t) {
            return new Point(x + (end.x - x) * t, y + (end.y - y) * t);
        }
    }

    /** The positive half-plane is inside. Also used for the affine depth function. */
    record Line(double a, double b, double c) {
        double value(Point p) { return a * p.x + b * p.y + c; }
        static Line edge(Point p, Point q) {
            return new Line(p.y - q.y, q.x - p.x, p.x * q.y - p.y * q.x);
        }
        Line opposite() { return new Line(-a, -b, -c); }
        Line subtract(Line l) { return new Line(a - l.a, b - l.b, c - l.c); }
        Line above(double min) { return new Line(a, b, c - min); }
        Line below(double max) { return new Line(-a, -b, max - c); }

        static Line interpolate(Point p, Point q, Point r, double u, double v, double w) {
            double x = q.x - p.x, y = q.y - p.y, s = r.x - p.x, t = r.y - p.y;
            double det = x * t - y * s;
            double a = ((v - u) * t - (w - u) * y) / det;
            double b = ((w - u) * x - (v - u) * s) / det;
            return new Line(a, b, u - a * p.x - b * p.y);
        }
    }

    private static final Line[] RECT = {
            new Line(1, 0, 0), new Line(-1, 0, 1), new Line(0, 1, 0), new Line(0, -1, 1)
    };

    private static final class Face {
        final Owner owner;
        final Layer layer;
        final List<Point> polygon;
        final Line depth;
        final Line[] edges;
        DecalOpacity mask;
        Line u, v;
        double tintDepth;
        Vec tintLift;
        final int index;
        double minX = 1, minY = 1, maxX, maxY, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        int visited = -1;

        Face(Owner owner, Layer layer, List<Point> polygon, Line depth, int index) {
            this.owner = owner;
            this.layer = layer;
            this.polygon = polygon;
            this.depth = depth;
            this.index = index;
            edges = new Line[polygon.size()];
            Point previous = polygon.get(polygon.size() - 1);
            for (int i = 0; i < polygon.size(); i++) {
                Point p = polygon.get(i);
                edges[i] = Line.edge(previous, p);
                previous = p;
                minX = Math.min(minX, p.x);
                minY = Math.min(minY, p.y);
                maxX = Math.max(maxX, p.x);
                maxY = Math.max(maxY, p.y);
                minZ = Math.min(minZ, depth.value(p));
                maxZ = Math.max(maxZ, depth.value(p));
            }
        }

        boolean overlaps(Face f) {
            return maxX > f.minX + EPS && minX < f.maxX - EPS && maxY > f.minY + EPS && minY < f.maxY - EPS;
        }

        // Reject adjacent triangles and disjoint slivers before allocating intersection polygons.
        boolean separates(Face other) {
            outer: for (Line edge : edges) {
                if (edge.a == 0 && edge.b == 0) continue;
                for (int i = 0; i < other.polygon.size(); i++) {
                    if (edge.value(other.polygon.get(i)) > 0) continue outer;
                }
                return true;
            }
            return false;
        }
    }

    private final Plane plane;
    private final ArrayList<Face> faces = new ArrayList<>();

    public DecalProjection(Plane plane) { this.plane = plane; }

    /** Input winding faces outwards in the common projection space. */
    public void add(Owner owner, Vec va, Vec vb, Vec vc) {
        add(owner, va, vb, vc, null);
    }

    public void add(Owner owner, Vec va, Vec vb, Vec vc, DecalOpacity.Surface texture) {
        add(owner, va, vb, vc, texture, Layer.MODEL);
    }

    public void add(Owner owner, Vec va, Vec vb, Vec vc, DecalOpacity.Surface texture, Layer layer) {
        Vec a = va.subtract(plane.center), b = vb.subtract(plane.center), c = vc.subtract(plane.center);
        Vec normal = b.subtract(a).cross(c.subtract(a));
        double facing = normal.dot(plane.normal);
        // Only backfaces and edge-on triangles lack a positive projected area.
        if (facing <= 1e-13) return;
        double da = a.dot(plane.normal), db = b.dot(plane.normal), dc = c.dot(plane.normal);
        double near = Math.max(da, Math.max(db, dc)), far = Math.min(da, Math.min(db, dc));
        double front = plane.range.towardPlayer, back = -plane.range.inward;
        // Keep coplanar faces when either slider is zero, including on rotated carriages.
        if (far > front + PLANE_EPS || near < back - PLANE_EPS) return;
        Point p = plane.project(a), q = plane.project(b), r = plane.project(c);
        if (Math.max(p.x, Math.max(q.x, r.x)) <= 0 || Math.min(p.x, Math.min(q.x, r.x)) >= 1
                || Math.max(p.y, Math.max(q.y, r.y)) <= 0 || Math.min(p.y, Math.min(q.y, r.y)) >= 1) return;
        double dzX = -normal.dot(plane.right) * plane.width / facing;
        double dzY = -normal.dot(plane.up) * plane.height / facing;
        Line depth = new Line(dzX, dzY, da - dzX * p.x - dzY * p.y);
        List<Point> poly = List.of(p, q, r);
        for (var line : RECT) poly = clip(poly, line);
        if (far < back - PLANE_EPS) poly = clip(poly, depth.above(back));
        if (near > front + PLANE_EPS) poly = clip(poly, depth.below(front));
        if (!hasArea(poly)) return;
        if (faces.size() >= MAX_FACES) throw new IllegalArgumentException("Projection too complex");
        Face face = new Face(owner, layer, poly, depth, faces.size());
        if (texture != null && texture.mask() != DecalOpacity.SOLID) {
            face.mask = texture.mask();
            // Offset measured along the projector, including grazing incidence.
            if (layer == Layer.BLOCK_ATLAS) face.tintDepth = TINT_LAYER_OFFSET * normal.length() / facing;
            if (face.mask != DecalOpacity.CLEAR) {
                face.u = Line.interpolate(p, q, r, texture.au(), texture.bu(), texture.cu());
                face.v = Line.interpolate(p, q, r, texture.av(), texture.bv(), texture.cv());
            }
        }
        faces.add(face);
    }

    /** Bin by image region so a wall of panels does not scan every other panel for each face. */
    public Map<Owner, DecalFragment.Mesh> bake() {
        Map<Owner, DecalFragment.Mesh> result = new LinkedHashMap<>();
        if (faces.isEmpty()) return result;
        int side = Math.max(1, Math.min(64, (int) Math.sqrt(faces.size() / 3.0)));
        var bins = new ArrayList<List<Face>>(side * side);
        for (int i = 0; i < side * side; i++) bins.add(new ArrayList<>());
        int references = 0;
        for (Face face : faces) {
            face.visited = -1;
            for (int y = bin(face.minY, side); y <= bin(face.maxY, side); y++) {
                for (int x = bin(face.minX, side); x <= bin(face.maxX, side); x++) {
                    if (++references > 2_000_000) throw new IllegalArgumentException("Projection too dense");
                    bins.get(y * side + x).add(face);
                }
            }
        }
        Map<Owner, DecalFragment.Builder> builders = new LinkedHashMap<>();
        int total = 0;
        int comparisons = 0;
        for (Face face : faces) {
            // Clear faces still occlude physically separate surfaces behind them.
            if (face.layer == Layer.EXCLUSION || face.mask == DecalOpacity.CLEAR) continue;
            List<List<Point>> visible = List.of(face.polygon);
            // A lifted, masked layer can be covered by the solid base slightly behind it.
            double minDepth = face.minZ - face.tintDepth - PLANE_EPS;
            search: for (int y = bin(face.minY, side); y <= bin(face.maxY, side); y++) {
                for (int x = bin(face.minX, side); x <= bin(face.maxX, side); x++) {
                    var bucket = bins.get(y * side + x);
                    for (int k = 0; k < bucket.size(); k++) {
                        Face other = bucket.get(k);
                        if (++comparisons > 8_000_000) throw new IllegalArgumentException("Projection too dense");
                        if (face == other || other.visited == face.index) continue;
                        other.visited = face.index;
                        if (other.maxZ < minDepth || !other.overlaps(face)) continue;
                        if (face.separates(other) || other.separates(face)) continue;
                        if (other.layer == Layer.EXCLUSION) {
                            // Only the matching skin may show through empty texels of its glass overlay.
                            // A separate surface behind the door is still occluded by the entire pane.
                            visible = other.u != null && sameSurface(face, other)
                                    ? subtractOpaqueLayer(visible, face, other)
                                    : subtract(visible, face, other);
                        } else if ((face.mask != null || other.mask != null) && sameSurface(face, other)) {
                            if (other.mask == DecalOpacity.CLEAR) continue;
                            // At grazing angles the common projector bias can fall below the tint.
                            // Lift to the actual rendered plane without stretching the bias along the ray.
                            if (face.tintLift == null && other.tintDepth >= BIAS - 1e-4
                                    && other.depth.c > face.depth.c + PLANE_EPS) {
                                Vec n = plane.normal.subtract(plane.right.scale(face.depth.a / plane.width))
                                        .subtract(plane.up.scale(face.depth.b / plane.height));
                                face.tintLift = n.scale(TINT_LAYER_OFFSET / n.length());
                            }
                            // One solid layer already covers the overlap, independent of draw order.
                            if (face.mask == null) continue;
                            if (other.mask == null) {
                                visible = subtract(visible, other.edges, null);
                            } else if (other.index < face.index) {
                                visible = subtractOpaqueLayer(visible, face, other);
                            }
                        } else {
                            visible = subtract(visible, face, other);
                        }
                        if (visible.isEmpty()) break search;
                        if (visible.size() > 4096) throw new IllegalArgumentException("Too many decal pieces");
                    }
                }
            }
            if (visible.isEmpty()) continue;
            if (face.mask != null) visible = opaqueParts(visible, face);
            if (visible.isEmpty()) continue;
            DecalFragment.Builder builder = builders.computeIfAbsent(face.owner, k -> new DecalFragment.Builder());
            for (List<Point> poly : visible) {
                if ((total += poly.size() - 2) > MAX_PIECES) throw new IllegalArgumentException("Projection too complex");
                int first = vertex(face, builder, poly.get(0));
                int previous = vertex(face, builder, poly.get(1));
                boolean flip = face.owner.toLocal.determinant3x3() < 0;
                for (int i = 2; i < poly.size(); i++) {
                    int next = vertex(face, builder, poly.get(i));
                    if (flip) builder.triangle(first, next, previous);
                    else builder.triangle(first, previous, next);
                    previous = next;
                }
            }
        }
        builders.forEach((owner, builder) -> { if (!builder.isEmpty()) result.put(owner, builder.build()); });
        return result;
    }

    private static int bin(double coord, int side) {
        return Math.max(0, Math.min(side - 1, (int) (coord * side)));
    }

    private boolean sameSurface(Face a, Face b) {
        if (Math.abs(a.depth.a - b.depth.a) > PLANE_EPS * plane.width
                || Math.abs(a.depth.b - b.depth.b) > PLANE_EPS * plane.height) return false;
        double distance = Math.abs(a.depth.c - b.depth.c);
        if (distance > PLANE_EPS) {
            if (a.layer != Layer.BLOCK_ATLAS || b.layer != Layer.BLOCK_ATLAS) return false;
            if (Math.abs(distance - Math.max(a.tintDepth, b.tintDepth)) > PLANE_EPS) return false;
        }
        return a.owner == b.owner || a.owner.equals(b.owner);
    }

    /** Two cutout layers can have independent UVs. Keep the union, emitting overlapping pixels once. */
    private static List<List<Point>> subtractOpaqueLayer(List<List<Point>> visible, Face target, Face cover) {
        if (cover.mask == target.mask && cover.u.equals(target.u) && cover.v.equals(target.v)) {
            return subtract(visible, cover.edges, null);
        }
        var overlap = cover.polygon;
        for (var edge : target.edges) {
            overlap = clip(overlap, edge);
            if (overlap.isEmpty()) return visible;
        }
        if (!hasArea(overlap)) return visible;
        for (var piece : opaqueParts(List.of(overlap), cover)) {
            var edges = new Line[piece.size()];
            var prev = piece.get(piece.size() - 1);
            for (int i = 0; i < edges.length; i++) {
                var p = piece.get(i);
                edges[i] = Line.edge(prev, p);
                prev = p;
            }
            visible = subtract(visible, edges, null);
            if (visible.isEmpty()) break;
            if (visible.size() > 4096) throw new IllegalArgumentException("Too many decal pieces");
        }
        return visible;
    }

    private static List<List<Point>> opaqueParts(List<List<Point>> visible, Face face) {
        List<List<Point>> out = new ArrayList<>();
        var rects = face.mask.rectangles();
        for (var polygon : visible) {
            double minU = Double.POSITIVE_INFINITY, minV = minU, maxU = -minU, maxV = maxU;
            for (int i = 0; i < polygon.size(); i++) {
                var p = polygon.get(i);
                double u = face.u.value(p), v = face.v.value(p);
                minU = Math.min(minU, u);
                maxU = Math.max(maxU, u);
                minV = Math.min(minV, v);
                maxV = Math.max(maxV, v);
            }
            if (!(maxU - minU <= 256 && maxV - minV <= 256)) {
                throw new IllegalArgumentException("Invalid texture UV");
            }
            double u0 = Math.floor(minU), v0 = Math.floor(minV);
            int nx = Math.max(1, (int) Math.ceil(maxU - u0));
            int ny = Math.max(1, (int) Math.ceil(maxV - v0));
            if ((long) nx * ny * rects.size() > 1_000_000) {
                throw new IllegalArgumentException("Too many texture tiles");
            }
            for (int x = 0; x < nx; x++) for (int y = 0; y < ny; y++) {
                double du = u0 + x, dv = v0 + y;
                double x0 = minU - du, y0 = minV - dv, x1 = maxU - du, y1 = maxV - dv;
                for (int i = face.mask.next(0, x0, y0, x1, y1); i < rects.size();
                     i = face.mask.next(i + 1, x0, y0, x1, y1)) {
                    var rect = rects.get(i);
                    double l = du + rect.left(), r = du + rect.right();
                    double t = dv + rect.top(), b = dv + rect.bottom();
                    if (minU >= r || maxU < l || minV >= b || maxV < t) continue;
                    var piece = polygon;
                    if (minU < l) piece = clip(piece, face.u.above(l));
                    if (maxU > r) piece = clip(piece, face.u.below(r));
                    if (minV < t) piece = clip(piece, face.v.above(t));
                    if (maxV > b) piece = clip(piece, face.v.below(b));
                    if (hasArea(piece)) out.add(piece);
                    if (out.size() > MAX_PIECES) throw new IllegalArgumentException("Texture mask too complex");
                }
            }
        }
        return out;
    }

    private int vertex(Face face, DecalFragment.Builder builder, Point p) {
        // Common bias along the projector, not each triangle's normal: no cracks at creases.
        Vec world = plane.at(p.x, p.y, face.depth.value(p) + BIAS);
        if (face.tintLift != null) world = world.add(face.tintLift);
        return builder.vertex(face.owner.toLocal.transformPosition(world), p.x, 1 - p.y);
    }

    private static List<List<Point>> subtract(List<List<Point>> visible, Face target, Face cover) {
        // Coincident layers pick a single deterministic owner. Adjacent triangles that only
        // touch along an edge must not subdivide each other.
        Line nearer = cover.depth.subtract(target.depth);
        boolean inside = false, outside = false;
        for (int i = 0; i < cover.polygon.size(); i++) {
            double d = nearer.value(cover.polygon.get(i));
            if (d > EPS) inside = true;
            if (d < -EPS) outside = true;
        }
        if (!inside && (outside || cover.layer != Layer.EXCLUSION && cover.index > target.index)) return visible;
        if (!outside) nearer = null;
        return subtract(visible, cover.edges, nearer);
    }

    static List<List<Point>> subtract(List<List<Point>> visible, Line[] edges, Line nearer) {
        ArrayList<List<Point>> result = null;
        for (int i = 0; i < visible.size(); i++) {
            var poly = visible.get(i);
            var overlap = poly;
            if (nearer != null) overlap = clip(overlap, nearer);
            for (Line edge : edges) {
                if (overlap.isEmpty()) break;
                overlap = clip(overlap, edge);
            }
            if (!hasArea(overlap)) {
                if (result != null) result.add(poly);
                continue;
            }
            if (result == null) {
                result = new ArrayList<>(visible.size());
                for (int n = 0; n < i; n++) result.add(visible.get(n));
            }
            if (overlap == poly) continue;
            if (nearer != null) poly = split(poly, nearer, result);
            for (Line edge : edges) {
                if (poly.isEmpty()) break;
                poly = split(poly, edge, result);
            }
        }
        return result == null ? visible : result;
    }

    private static List<Point> split(List<Point> polygon, Line edge, List<List<Point>> outside) {
        var inner = clip(polygon, edge);
        if (inner != polygon) {
            var outer = clip(polygon, edge.opposite());
            if (hasArea(outer)) outside.add(outer);
        }
        return inner;
    }

    private static List<Point> clip(List<Point> poly, Line line) {
        if (poly.isEmpty()) return poly;
        boolean in = false, out = false;
        for (int i = 0; i < poly.size(); i++) {
            double d = line.value(poly.get(i));
            if (d < -1e-13) out = true;
            if (d > 1e-13) in = true;
            if (in && out) break;
        }
        if (!out) return poly;
        if (!in) return List.of();
        List<Point> result = new ArrayList<>(poly.size() + 1);
        Point prev = poly.get(poly.size() - 1);
        double dp = line.value(prev);
        for (int i = 0; i < poly.size(); i++) {
            Point p = poly.get(i);
            double d = line.value(p);
            if ((d > 1e-13 && dp < -1e-13) || (d < -1e-13 && dp > 1e-13)) {
                result.add(prev.lerp(p, dp / (dp - d)));
            }
            if (d >= -1e-13) result.add(p);
            prev = p;
            dp = d;
        }
        return result;
    }

    private static boolean hasArea(List<Point> polygon) {
        if (polygon.size() < 3) return false;
        Point prev = polygon.get(polygon.size() - 1);
        double area = 0;
        for (int i = 0; i < polygon.size(); i++) {
            Point p = polygon.get(i);
            area += prev.x * p.y - prev.y * p.x;
            prev = p;
        }
        return area > 1e-12;
    }
}
