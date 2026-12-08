package willow.train.hexie.running.coupler;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.util.MiniJson;

/**
 * Pure-Java exported coupler mesh geometry in north-facing block-corner coordinates.
 * Verbatim port of original {@code CouplerGeometry}:
 * <ul>
 *     <li>Parses authored {@code /data/hexie/*_geometry.json} ({@code model_axis}, {@code cover_axis},
 *     {@code contact}, {@code opening_angle >= 0}, optional {@code knuckle_axis} / {@code knuckle_opening_angle},
 *     {@code parts} triangles, and {@code boxes} multi-AABB arrays).</li>
 *     <li>Computes exact swept rotational bounding boxes ({@code atan2(dz, dx)}, {@code atan2(-dx, dz)})
 *     and precomputes closed/open box lists and full envelopes across all four horizontal facings.</li>
 *     <li>Performs two-sided Möller-Trumbore ray segment clipping ({@code EPSILON = 1e-9}) against
 *     moving head/shaft/knuckle, stationary base, and articulated covers.</li>
 * </ul>
 */
public final class CouplerGeometryData {
    public static final double EPSILON = 1e-9;

    private static final Face[] HORIZONTAL_FACES = {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST};
    private static final Map<String, CouplerGeometryData> CACHE = new ConcurrentHashMap<>();

    /** Vertical pivot axis in north-facing block-local X/Z coordinates. */
    public record Axis(double x, double z) {
        public Axis {
            if (!Double.isFinite(x) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("Non-finite coupler axis");
            }
        }

        public Point3 atHeight(double y) {
            return new Point3(x, y, z);
        }
    }

    /** Exact surface intersection result in the query's coordinate frame. */
    public record Hit(Point3 point, Face face, boolean head, int adapterIndex) {
        public Hit {
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(face, "face");
        }

        public Hit(Point3 point, Face face, boolean head) {
            this(point, face, head, -1);
        }

        public boolean adapterHit() {
            return adapterIndex >= 0;
        }
    }

    private record Triangle(Point3 a, Point3 b, Point3 c) {}

    private record Part(List<Triangle> triangles, List<AABB> boxes) {
        static final Part EMPTY = new Part(List.of(), List.of());
    }

    private record Geometry(
            Axis modelAxis,
            Axis coverAxis,
            Point3 contact,
            float openingAngle,
            Part head,
            Part shaft,
            Part base,
            Part left,
            Part right,
            Axis knuckleAxis,
            float knuckleOpeningAngle,
            Part knuckle) {}

    private record Intersection(Point3 point, Point3 normal, double distance, boolean head) {}

    private final Geometry data;
    private final Map<Face, List<AABB>> closedBoxes = new EnumMap<>(Face.class);
    private final Map<Face, List<AABB>> openBoxes = new EnumMap<>(Face.class);
    private final Map<Face, AABB> bounds = new EnumMap<>(Face.class);

    private CouplerGeometryData(Geometry data) {
        this.data = data;
        if (!Float.isFinite(data.openingAngle) || data.openingAngle < 0.0f) {
            throw new IllegalArgumentException("Invalid coupler cover angle");
        }
        if (!Float.isFinite(data.knuckleOpeningAngle)) {
            throw new IllegalArgumentException("Invalid coupler knuckle angle");
        }

        List<AABB> fixed = new ArrayList<>();
        fixed.addAll(data.head.boxes);
        fixed.addAll(data.shaft.boxes);
        fixed.addAll(data.base.boxes);

        List<AABB> closed = new ArrayList<>(fixed);
        closed.addAll(data.left.boxes);
        closed.addAll(data.right.boxes);
        closed.addAll(data.knuckle.boxes);

        List<AABB> open = new ArrayList<>(fixed);
        double openLeftRad = radians(1.0);
        double openRightRad = radians(-1.0);
        for (AABB box : data.left.boxes) {
            open.add(sweptBox(box, data.coverAxis, openLeftRad, openLeftRad));
        }
        for (AABB box : data.right.boxes) {
            open.add(sweptBox(box, data.coverAxis, openRightRad, openRightRad));
        }
        double knuckleAngle = Math.toRadians(data.knuckleOpeningAngle);
        for (AABB box : data.knuckle.boxes) {
            open.add(sweptBox(box, data.knuckleAxis, knuckleAngle, knuckleAngle));
        }

        AABB fullBounds = null;
        for (AABB box : fixed) {
            fullBounds = union(fullBounds, box);
        }
        for (AABB box : data.left.boxes) {
            fullBounds = union(fullBounds, sweptBox(box, data.coverAxis, 0.0, openLeftRad));
        }
        for (AABB box : data.right.boxes) {
            fullBounds = union(fullBounds, sweptBox(box, data.coverAxis, openRightRad, 0.0));
        }
        double knuckleMin = Math.min(0.0, knuckleAngle);
        double knuckleMax = Math.max(0.0, knuckleAngle);
        for (AABB box : data.knuckle.boxes) {
            fullBounds = union(fullBounds, sweptBox(box, data.knuckleAxis, knuckleMin, knuckleMax));
        }
        if (fullBounds == null) {
            throw new IllegalArgumentException("Coupler geometry defines no bounding boxes");
        }

        List<AABB> closedNorth = List.copyOf(closed);
        List<AABB> openNorth = List.copyOf(open);
        for (Face facing : HORIZONTAL_FACES) {
            closedBoxes.put(facing, rotateBoxes(closedNorth, facing));
            openBoxes.put(facing, rotateBoxes(openNorth, facing));
            bounds.put(facing, rotateNorthBox(fullBounds, facing));
        }
    }

    public Axis modelAxis() { return data.modelAxis; }
    public Axis coverAxis() { return data.coverAxis; }
    public Axis knuckleAxis() { return data.knuckleAxis; }

    public double modelAxisX() { return data.modelAxis.x(); }
    public double modelAxisZ() { return data.modelAxis.z(); }
    public double coverAxisX() { return data.coverAxis.x(); }
    public double coverAxisZ() { return data.coverAxis.z(); }
    public double knuckleAxisX() { return data.knuckleAxis.x(); }
    public double knuckleAxisZ() { return data.knuckleAxis.z(); }

    /** Rendering origin on the vertical model axis, at the mating face's height. */
    public Point3 armOrigin() { return new Point3(data.modelAxis.x(), data.contact.y(), data.modelAxis.z()); }
    public Point3 contact() { return data.contact; }
    public float openingAngle() { return data.openingAngle; }
    public boolean hasCovers() { return !data.left.triangles.isEmpty() || !data.right.triangles.isEmpty(); }
    public boolean hasKnuckle() { return !data.knuckle.triangles.isEmpty(); }
    public float knuckleOpeningAngle() { return data.knuckleOpeningAngle; }

    public List<AABB> closedNorthBoxes() { return closedBoxes.get(Face.NORTH); }
    public List<AABB> openNorthBoxes() { return openBoxes.get(Face.NORTH); }

    public List<AABB> closedBoxes(Face facing) {
        return closedBoxes.get(normalizeHorizontal(facing));
    }

    public List<AABB> openBoxes(Face facing) {
        return openBoxes.get(normalizeHorizontal(facing));
    }

    public List<AABB> boxesFor(Face facing, boolean open) {
        return open ? openBoxes(facing) : closedBoxes(facing);
    }

    /** Includes every cover/knuckle pose between closed and open; arm swing is bounded by its vehicle renderer. */
    public AABB bounds(Face facing) {
        return bounds.get(normalizeHorizontal(facing));
    }

    public Hit clipMoving(Point3 from, Point3 to) {
        return clipMoving(0.0f, from, to);
    }

    /** The knuckle moves inside the solver-driven arm's own model coordinates. */
    public Hit clipMoving(float progress, Point3 from, Point3 to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return toHit(moving(progress, from, to));
    }

    public Hit clipBase(Point3 from, Point3 to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return toHit(clipPart(data.base, from, to, false));
    }

    public Hit clipCovers(float progress, Point3 from, Point3 to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return toHit(covers(progress, from, to));
    }

    public Hit clipFixed(float progress, Point3 from, Point3 to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return toHit(nearest(clipPart(data.base, from, to, false), covers(progress, from, to)));
    }

    public Hit clip(float progress, Point3 from, Point3 to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return toHit(nearest(moving(progress, from, to),
                nearest(clipPart(data.base, from, to, false), covers(progress, from, to))));
    }

    private Intersection moving(float progress, Point3 from, Point3 to) {
        double angle = Math.toRadians(data.knuckleOpeningAngle * MathClamp.clamp(progress, 0.0f, 1.0f));
        return nearest(
                nearest(clipPart(data.head, from, to, true), clipPart(data.shaft, from, to, false)),
                rotatedClip(data.knuckle, data.knuckleAxis, angle, from, to, true));
    }

    private Intersection covers(float progress, Point3 from, Point3 to) {
        double angle = radians(MathClamp.clamp(progress, 0.0f, 1.0f));
        return nearest(
                rotatedClip(data.left, data.coverAxis, angle, from, to, false),
                rotatedClip(data.right, data.coverAxis, -angle, from, to, false));
    }

    private static Intersection rotatedClip(Part part, Axis axis, double angle, Point3 from, Point3 to, boolean head) {
        Intersection result = clipPart(part, around(from, axis, -angle), around(to, axis, -angle), head);
        if (result == null) return null;
        return new Intersection(
                around(result.point, axis, angle),
                rotate(result.normal, angle),
                result.distance,
                head);
    }

    /** Two-sided Möller-Trumbore, with {@code t} constrained to the finite {@code from}–{@code to} segment. */
    private static Intersection clipPart(Part part, Point3 from, Point3 to, boolean head) {
        Point3 ray = to.minus(from);
        Intersection nearest = null;
        for (Triangle triangle : part.triangles) {
            Point3 edge1 = triangle.b.minus(triangle.a);
            Point3 edge2 = triangle.c.minus(triangle.a);
            Point3 p = cross(ray, edge2);
            double determinant = edge1.dot(p);
            if (Math.abs(determinant) < EPSILON) continue;
            double inverse = 1.0 / determinant;
            Point3 origin = from.minus(triangle.a);
            double u = origin.dot(p) * inverse;
            if (u < -EPSILON || u > 1.0 + EPSILON) continue;
            Point3 q = cross(origin, edge1);
            double v = ray.dot(q) * inverse;
            if (v < -EPSILON || u + v > 1.0 + EPSILON) continue;
            double distance = edge2.dot(q) * inverse;
            if (distance < -EPSILON || distance > 1.0 + EPSILON
                    || (nearest != null && distance >= nearest.distance)) continue;
            distance = MathClamp.clamp(distance, 0.0, 1.0);
            Point3 normal = cross(edge1, edge2);
            // Imported mesh winding can differ between pieces; return the face toward the ray origin.
            if (normal.dot(ray) > 0.0) normal = normal.scale(-1.0);
            nearest = new Intersection(from.plus(ray.scale(distance)), normal, distance, head);
        }
        return nearest;
    }

    private static Intersection nearest(Intersection first, Intersection second) {
        return first == null ? second : (second == null || first.distance <= second.distance ? first : second);
    }

    private static Hit toHit(Intersection result) {
        if (result == null) return null;
        return new Hit(result.point, nearestFace(result.normal.x(), result.normal.y(), result.normal.z()), result.head);
    }

    private double radians(double progress) {
        return Math.toRadians(data.openingAngle * progress);
    }

    private static Point3 cross(Point3 a, Point3 b) {
        return new Point3(
                a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x());
    }

    private static Point3 around(Point3 point, Axis axis, double angle) {
        Point3 shifted = new Point3(point.x() - axis.x(), point.y(), point.z() - axis.z());
        Point3 rotated = rotate(shifted, angle);
        return new Point3(rotated.x() + axis.x(), rotated.y(), rotated.z() + axis.z());
    }

    /** Same right-handed positive Y rotation as {@code Axis.YP}: north (-Z) turns toward -X. */
    private static Point3 rotate(Point3 point, double angle) {
        double c = Math.cos(angle);
        double s = Math.sin(angle);
        return new Point3(point.x() * c + point.z() * s, point.y(), point.z() * c - point.x() * s);
    }

    /** Computes the exact tight AABB swept by rotating {@code box} around vertical {@code axis} across {@code [start, end]}. */
    public static AABB sweptBox(AABB box, Axis axis, double start, double end) {
        Objects.requireNonNull(box, "box");
        Objects.requireNonNull(axis, "axis");
        if (start > end) {
            double tmp = start;
            start = end;
            end = tmp;
        }
        double minX = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        double[] xs = {box.minX(), box.maxX()};
        double[] zs = {box.minZ(), box.maxZ()};
        for (double x : xs) {
            for (double z : zs) {
                Point3 corner = new Point3(x, box.minY(), z);
                Point3 pStart = around(corner, axis, start);
                if (pStart.x() < minX) minX = pStart.x();
                if (pStart.x() > maxX) maxX = pStart.x();
                if (pStart.z() < minZ) minZ = pStart.z();
                if (pStart.z() > maxZ) maxZ = pStart.z();

                Point3 pEnd = around(corner, axis, end);
                if (pEnd.x() < minX) minX = pEnd.x();
                if (pEnd.x() > maxX) maxX = pEnd.x();
                if (pEnd.z() < minZ) minZ = pEnd.z();
                if (pEnd.z() > maxZ) maxZ = pEnd.z();

                double dx = x - axis.x();
                double dz = z - axis.z();
                // The extrema of x*cos(a)+z*sin(a) and z*cos(a)-x*sin(a).
                double[] criticals = {Math.atan2(dz, dx), Math.atan2(-dx, dz)};
                for (double critical : criticals) {
                    int first = (int) Math.ceil((start - critical) / Math.PI);
                    int last = (int) Math.floor((end - critical) / Math.PI);
                    for (int turn = first; turn <= last; turn++) {
                        Point3 extremum = around(corner, axis, critical + turn * Math.PI);
                        if (extremum.x() < minX) minX = extremum.x();
                        if (extremum.x() > maxX) maxX = extremum.x();
                        if (extremum.z() < minZ) minZ = extremum.z();
                        if (extremum.z() > maxZ) maxZ = extremum.z();
                    }
                }
            }
        }
        return new AABB(minX, box.minY(), minZ, maxX, box.maxY(), maxZ);
    }

    /** Returns the cardinal {@link Face} most aligned with vector {@code (x, y, z)}, matching MC {@code Direction.getNearest}. */
    public static Face nearestFace(double x, double y, double z) {
        Face best = Face.NORTH;
        double bestDot = 0.0;
        for (Face face : Face.values()) {
            double dot = x * face.dx() + y * face.dy() + z * face.dz();
            if (dot > bestDot) {
                bestDot = dot;
                best = face;
            }
        }
        return best;
    }

    public static AABB rotateNorthBox(AABB b, Face facing) {
        Objects.requireNonNull(b, "box");
        return switch (normalizeHorizontal(facing)) {
            case EAST -> new AABB(1.0 - b.maxZ(), b.minY(), b.minX(), 1.0 - b.minZ(), b.maxY(), b.maxX());
            case SOUTH -> new AABB(1.0 - b.maxX(), b.minY(), 1.0 - b.maxZ(), 1.0 - b.minX(), b.maxY(), 1.0 - b.minZ());
            case WEST -> new AABB(b.minZ(), b.minY(), 1.0 - b.maxX(), b.maxZ(), b.maxY(), 1.0 - b.minX());
            default -> b;
        };
    }

    /** Transforms a point from north-facing block-corner model coordinates into the given horizontal block facing. */
    public static Point3 fromNorthModel(Point3 point, Face facing) {
        Objects.requireNonNull(point, "point");
        double x = point.x() - 0.5;
        double z = point.z() - 0.5;
        return switch (normalizeHorizontal(facing)) {
            case EAST -> new Point3(0.5 - z, point.y(), 0.5 + x);
            case SOUTH -> new Point3(0.5 - x, point.y(), 0.5 - z);
            case WEST -> new Point3(0.5 + z, point.y(), 0.5 - x);
            default -> point;
        };
    }

    /** Transforms a block-local point in the given horizontal block facing into north-facing model coordinates. */
    public static Point3 toNorthModel(Point3 point, Face facing) {
        Face inverse = switch (normalizeHorizontal(facing)) {
            case EAST -> Face.WEST;
            case WEST -> Face.EAST;
            case SOUTH -> Face.SOUTH;
            default -> Face.NORTH;
        };
        return fromNorthModel(point, inverse);
    }

    /** Rotates a hit {@link Face} from north-facing model coordinates into the given horizontal block facing. */
    public static Face rotateFaceFromNorth(Face modelFace, Face facing) {
        Objects.requireNonNull(modelFace, "modelFace");
        if (modelFace == Face.UP || modelFace == Face.DOWN) return modelFace;
        return switch (normalizeHorizontal(facing)) {
            case EAST -> switch (modelFace) {
                case NORTH -> Face.EAST;
                case EAST -> Face.SOUTH;
                case SOUTH -> Face.WEST;
                case WEST -> Face.NORTH;
                default -> modelFace;
            };
            case SOUTH -> modelFace.opposite();
            case WEST -> switch (modelFace) {
                case NORTH -> Face.WEST;
                case WEST -> Face.SOUTH;
                case SOUTH -> Face.EAST;
                case EAST -> Face.NORTH;
                default -> modelFace;
            };
            default -> modelFace;
        };
    }

    /**
     * Loads and caches a coupler geometry classpath resource, throwing {@link IllegalStateException}
     * if missing or unreadable (1:1 contract with original {@code CouplerGeometry.load}).
     */
    public static CouplerGeometryData load(String resource) {
        Objects.requireNonNull(resource, "resource");
        return CACHE.computeIfAbsent(resource, CouplerGeometryData::loadStrict);
    }

    /**
     * Loads and caches a coupler geometry classpath resource, returning {@code null} when absent
     * or blank (backwards-compatible helper for {@code CouplerGeometryLoader}).
     */
    public static CouplerGeometryData loadResource(String resourcePath) {
        if (resourcePath == null || resourcePath.isBlank()) return null;
        return CACHE.computeIfAbsent(resourcePath, CouplerGeometryData::parseResourceOrNull);
    }

    private static CouplerGeometryData loadStrict(String resource) {
        try (InputStream input = CouplerGeometryData.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalStateException("Missing coupler geometry: " + resource);
            }
            String text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            return parseJson(text);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot load coupler geometry: " + resource, failure);
        }
    }

    private static CouplerGeometryData parseResourceOrNull(String resourcePath) {
        try (InputStream stream = CouplerGeometryData.class.getResourceAsStream(resourcePath)) {
            if (stream == null) return null;
            String text = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return parseJson(text);
        } catch (IOException ignored) {
            return null;
        }
    }

    public static CouplerGeometryData parseJson(String jsonText) throws IOException {
        MiniJson.Obj root = MiniJson.parseObject(jsonText);
        Axis modelAxis = parseAxis(requireArray(root, "model_axis"), "model_axis");
        Axis coverAxis = parseAxis(requireArray(root, "cover_axis"), "cover_axis");
        Point3 contact = parsePoint3(requireArray(root, "contact"), "contact");
        float openingAngle = requireFloat(root, "opening_angle");

        MiniJson.Obj partsObj = root.getObj("parts");
        if (partsObj == null) {
            throw new IllegalArgumentException("Missing coupler geometry parts object");
        }
        MiniJson.Obj boxesObj = root.getObj("boxes");

        Axis knuckleAxis = root.has("knuckle_axis") && !root.get("knuckle_axis").isNull()
                ? parseAxis(requireArray(root, "knuckle_axis"), "knuckle_axis")
                : new Axis(0.0, 0.0);
        float knuckleOpeningAngle = root.has("knuckle_opening_angle") && !root.get("knuckle_opening_angle").isNull()
                ? requireFloat(root, "knuckle_opening_angle")
                : 0.0f;

        Part head = parsePart(partsObj, boxesObj, "head");
        Part shaft = parsePart(partsObj, boxesObj, "shaft");
        Part base = parsePart(partsObj, boxesObj, "base");
        Part left = parsePart(partsObj, boxesObj, "cover_left");
        Part right = parsePart(partsObj, boxesObj, "cover_right");
        Part knuckle = partsObj.has("knuckle") ? parsePart(partsObj, boxesObj, "knuckle") : Part.EMPTY;

        return new CouplerGeometryData(new Geometry(
                modelAxis, coverAxis, contact, openingAngle,
                head, shaft, base, left, right,
                knuckleAxis, knuckleOpeningAngle, knuckle));
    }

    private static Part parsePart(MiniJson.Obj partsObj, MiniJson.Obj boxesObj, String name) {
        List<Triangle> triangles = new ArrayList<>();
        MiniJson.Arr triArr = partsObj.getArr(name);
        if (triArr != null) {
            for (int i = 0; i < triArr.size(); i++) {
                MiniJson.Value entry = triArr.get(i);
                if (!entry.isArr()) {
                    throw new IllegalArgumentException("Expected triangle array in parts." + name);
                }
                MiniJson.Arr tri = entry.asArr();
                if (tri.size() != 3) {
                    throw new IllegalArgumentException("Expected 3 vertices in parts." + name + "[" + i + "]");
                }
                triangles.add(new Triangle(
                        parsePoint3(expectArray(tri.get(0), name + "[" + i + "][0]"), name),
                        parsePoint3(expectArray(tri.get(1), name + "[" + i + "][1]"), name),
                        parsePoint3(expectArray(tri.get(2), name + "[" + i + "][2]"), name)));
            }
        }

        List<AABB> boxes;
        if (boxesObj != null) {
            MiniJson.Arr boxArr = boxesObj.getArr(name);
            if (boxArr == null || boxArr.size() == 0) {
                boxes = List.of();
            } else {
                List<AABB> parsedBoxes = new ArrayList<>(boxArr.size());
                for (int i = 0; i < boxArr.size(); i++) {
                    MiniJson.Arr box = expectArray(boxArr.get(i), "boxes." + name + "[" + i + "]");
                    if (box.size() != 6) {
                        throw new IllegalArgumentException("Expected 6 bounds in boxes." + name + "[" + i + "]");
                    }
                    double x1 = requireDouble(box.get(0), "boxes." + name);
                    double y1 = requireDouble(box.get(1), "boxes." + name);
                    double z1 = requireDouble(box.get(2), "boxes." + name);
                    double x2 = requireDouble(box.get(3), "boxes." + name);
                    double y2 = requireDouble(box.get(4), "boxes." + name);
                    double z2 = requireDouble(box.get(5), "boxes." + name);
                    parsedBoxes.add(new AABB(
                            Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                            Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2)));
                }
                boxes = List.copyOf(parsedBoxes);
            }
        } else {
            boxes = synthesizeEnvelope(triangles);
        }
        return new Part(List.copyOf(triangles), boxes);
    }

    private static List<AABB> synthesizeEnvelope(List<Triangle> triangles) {
        if (triangles.isEmpty()) return List.of();
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (Triangle t : triangles) {
            Point3[] pts = {t.a, t.b, t.c};
            for (Point3 p : pts) {
                if (p.x() < minX) minX = p.x();
                if (p.y() < minY) minY = p.y();
                if (p.z() < minZ) minZ = p.z();
                if (p.x() > maxX) maxX = p.x();
                if (p.y() > maxY) maxY = p.y();
                if (p.z() > maxZ) maxZ = p.z();
            }
        }
        if (maxX - minX < 1e-4) { minX -= 0.005; maxX += 0.005; }
        if (maxY - minY < 1e-4) { minY -= 0.005; maxY += 0.005; }
        if (maxZ - minZ < 1e-4) { minZ -= 0.005; maxZ += 0.005; }
        return List.of(new AABB(minX, minY, minZ, maxX, maxY, maxZ));
    }

    private static List<AABB> rotateBoxes(List<AABB> northBoxes, Face facing) {
        if (facing == Face.NORTH) return northBoxes;
        List<AABB> rotated = new ArrayList<>(northBoxes.size());
        for (AABB box : northBoxes) {
            rotated.add(rotateNorthBox(box, facing));
        }
        return List.copyOf(rotated);
    }

    private static AABB union(AABB a, AABB b) {
        if (a == null) return b;
        if (b == null) return a;
        return new AABB(
                Math.min(a.minX(), b.minX()),
                Math.min(a.minY(), b.minY()),
                Math.min(a.minZ(), b.minZ()),
                Math.max(a.maxX(), b.maxX()),
                Math.max(a.maxY(), b.maxY()),
                Math.max(a.maxZ(), b.maxZ()));
    }

    private static Face normalizeHorizontal(Face facing) {
        if (facing == null || facing == Face.UP || facing == Face.DOWN) {
            return Face.NORTH;
        }
        return facing;
    }

    private static MiniJson.Arr requireArray(MiniJson.Obj obj, String key) {
        MiniJson.Arr arr = obj.getArr(key);
        if (arr == null) {
            throw new IllegalArgumentException("Missing array '" + key + "'");
        }
        return arr;
    }

    private static MiniJson.Arr expectArray(MiniJson.Value val, String label) {
        if (val == null || !val.isArr()) {
            throw new IllegalArgumentException("Expected array for " + label);
        }
        return val.asArr();
    }

    private static Axis parseAxis(MiniJson.Arr arr, String label) {
        if (arr.size() != 2) {
            throw new IllegalArgumentException("Expected 2 coordinates for " + label);
        }
        return new Axis(requireDouble(arr.get(0), label), requireDouble(arr.get(1), label));
    }

    private static Point3 parsePoint3(MiniJson.Arr arr, String label) {
        if (arr.size() != 3) {
            throw new IllegalArgumentException("Expected 3 coordinates for " + label);
        }
        return new Point3(
                requireDouble(arr.get(0), label),
                requireDouble(arr.get(1), label),
                requireDouble(arr.get(2), label));
    }

    private static float requireFloat(MiniJson.Obj obj, String key) {
        MiniJson.Value val = obj.get(key);
        if (!(val instanceof MiniJson.Num n)) {
            throw new IllegalArgumentException("Expected number for '" + key + "'");
        }
        return (float) n.value();
    }

    private static double requireDouble(MiniJson.Value val, String label) {
        if (!(val instanceof MiniJson.Num n) || !Double.isFinite(n.value())) {
            throw new IllegalArgumentException("Expected finite number for " + label);
        }
        return n.value();
    }
}
