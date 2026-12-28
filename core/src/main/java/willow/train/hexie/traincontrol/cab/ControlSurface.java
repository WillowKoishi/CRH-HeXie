package willow.train.hexie.traincontrol.cab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.SpatialPicker;
import willow.train.hexie.base.spatial.SurfaceIndex;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Layout in north-facing block coordinates. Picking uses the exact same posed parts as rendering,
 * accelerated by full-motion part envelopes ({@link SurfaceIndex.PartBounds}) and occluded by {@link #body()}.
 */
public final class ControlSurface {
    public static final double EPSILON = 1e-9;
    public static final double DEFAULT_REACH = 4.0;
    public static final Shape NO_BODY = (from, ray, limit) -> limit;
    public static final ControlSurface EMPTY = new ControlSurface(List.of(), NO_BODY, List.of());

    private static final Vec BLOCK_PIVOT = new Vec(0.5, 0.0, 0.5);

    private final List<Part> parts;
    private final List<BlockControl> controls;
    private final Map<String, BlockControl> controlsById;
    private final Shape body;
    private final List<Mount> mounts;
    private final Map<String, Module> owners;
    private final SurfaceIndex.PartBounds partBounds;

    /** A reusable device declares its controls and their geometry in its own local coordinates. */
    public interface Module {
        List<Part> parts();
    }

    public record Mount(Module module, Mat4 transform) {
        public Mount {
            Objects.requireNonNull(module, "module");
            Objects.requireNonNull(transform, "transform");
        }
    }

    public ControlSurface(List<Part> surfaceParts, Shape body, List<Mount> mounts) {
        Objects.requireNonNull(surfaceParts, "surfaceParts");
        this.body = Objects.requireNonNull(body, "body");
        this.mounts = List.copyOf(Objects.requireNonNull(mounts, "mounts"));
        var combined = new ArrayList<Part>(surfaceParts);
        var controls = new LinkedHashMap<String, BlockControl>();
        var positionKeys = new HashSet<String>();
        var owners = new HashMap<String, Module>();
        registerControls(surfaceParts, controls, positionKeys);
        for (var mount : this.mounts) {
            var localParts = mount.module().parts();
            registerControls(localParts, controls, positionKeys);
            for (var part : localParts) {
                owners.put(part.control().id(), mount.module());
                Pose mountedPose = (state, animation) -> {
                    Mat4 base = mount.transform();
                    return part.pose() == null ? base : base.mul(part.pose().at(state, animation));
                };
                combined.add(new Part(part.control(), part.model(), part.shape(), mountedPose,
                        transformBounds(part.bounds(), mount.transform())));
            }
        }
        this.parts = List.copyOf(combined);
        this.controls = List.copyOf(controls.values());
        this.controlsById = Map.copyOf(controls);
        this.owners = Map.copyOf(owners);
        this.partBounds = buildPartBounds(this.parts);
    }

    private static void registerControls(List<Part> parts, Map<String, BlockControl> controls, Set<String> positionKeys) {
        // One control can have several meshes on the same surface or mounted device (e.g. CRH2A brake + brake_dome).
        Set<BlockControl> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var part : parts) {
            var control = part.control();
            if (!seen.add(control)) continue;
            if (controls.putIfAbsent(control.id(), control) != null) {
                throw new IllegalArgumentException("Duplicate block control: " + control.id());
            }
            if (control instanceof BlockControl.Handle handle && !positionKeys.add(handle.positionKey())) {
                throw new IllegalArgumentException("Duplicate handle position key: " + handle.positionKey());
            }
        }
    }

    public List<Part> parts() { return parts; }
    public Shape body() { return body; }
    public List<BlockControl> controls() { return controls; }
    /** Resolves a declared control without scanning its parts; returns {@code null} for an unknown ID. */
    public BlockControl control(String id) { return controlsById.get(id); }
    public List<Mount> mounts() { return mounts; }
    /** Returns the mounted {@link Module} owning {@code id}, or {@code null} if owned by the surface itself. */
    public Module owner(String id) { return owners.get(id); }
    /** Precomputed full-motion envelopes in north-facing block coordinates (verbatim {@code SurfaceControlIndex}). */
    public SurfaceIndex.PartBounds partBounds() { return partBounds; }

    /** Samples travel at one unit per game tick. The surface defines its own travel units and poses. */
    @FunctionalInterface
    public interface Animation {
        Animation AT_TARGET = (handle, target) -> target;
        double travel(BlockControl control, double target);
    }

    /** A surface instance may track travel over time so rendering and mouse picking share the same pose. */
    @FunctionalInterface
    public interface AnimationSource {
        double visualTravel(BlockControl control, double target, double gameTime);
    }

    @FunctionalInterface
    public interface Pose {
        Mat4 at(ControlState controls, Animation animation);
    }

    /**
     * Returns the nearest nonnegative parameter in {@code from + ray * distance}, or {@code limit} when there is no
     * closer hit. The ray may have been transformed by a part pose and must not be normalized again by the shape.
     */
    @FunctionalInterface
    public interface Shape {
        double hit(Vec from, Vec ray, double limit);
        /** Static bounds in this shape's own coordinates, or {@code null} when not declared. */
        default AABB bounds() { return null; }
    }

    /**
     * Bounds conservatively cover this part after its pose, for every control state and animation time,
     * in the surface's north-facing coordinates. A module declares bounds in its own coordinates;
     * its fixed mount transforms them when attached. {@code null} keeps the part on the exact-test fallback.
     */
    public record Part(BlockControl control, BlockId model, Shape shape, Pose pose, AABB bounds) {
        public Part {
            Objects.requireNonNull(control, "control");
            Objects.requireNonNull(shape, "shape");
        }

        /** Only an unposed shape can supply its own full-motion bounds automatically. */
        public Part(BlockControl control, BlockId model, Shape shape, Pose pose) {
            this(control, model, shape, pose, pose == null ? shape.bounds() : null);
        }
    }

    /** Point is in the input block's coordinate system; distance is measured along the normalized input ray. */
    public record Pick(BlockControl control, double distance, Vec point) {}

    /** Stationary planar rectangular button facing along the local Z axis, including its edges. */
    public static Part button(BlockControl control, double minX, double maxX, double minY, double maxY, double z) {
        double loX = Math.min(minX, maxX), hiX = Math.max(minX, maxX);
        double loY = Math.min(minY, maxY), hiY = Math.max(minY, maxY);
        AABB box = new AABB(loX, loY, z, hiX, hiY, z);
        Shape rectangle = new Shape() {
            @Override public AABB bounds() { return box; }

            @Override
            public double hit(Vec from, Vec ray, double limit) {
                if (Math.abs(ray.z()) < EPSILON) return limit;
                double distance = (z - from.z()) / ray.z();
                if (distance < 0.0 || distance >= limit) return limit;
                double x = from.x() + ray.x() * distance;
                double y = from.y() + ray.y() * distance;
                return x >= loX && x <= hiX && y >= loY && y <= hiY ? distance : limit;
            }
        };
        return new Part(control, null, rectangle, null);
    }

    /** Stationary axis-aligned box shape using exact Kay-Kajiya slab intersection. */
    public static Shape box(AABB box) {
        Objects.requireNonNull(box, "box");
        return new Shape() {
            @Override public AABB bounds() { return box; }

            @Override
            public double hit(Vec from, Vec ray, double limit) {
                if (!Double.isFinite(limit) || limit <= 0.0) return limit;
                double tMin = 0.0;
                double tMax = limit;
                for (int axis = 0; axis < 3; axis++) {
                    double o = component(from, axis);
                    double d = component(ray, axis);
                    double lo = component(box.min(), axis);
                    double hi = component(box.max(), axis);
                    if (d == 0.0) {
                        if (o < lo || o > hi) return limit;
                    } else {
                        double inv = 1.0 / d;
                        double t1 = (lo - o) * inv;
                        double t2 = (hi - o) * inv;
                        if (t1 > t2) {
                            double tmp = t1;
                            t1 = t2;
                            t2 = tmp;
                        }
                        if (t1 > tMin) tMin = t1;
                        if (t2 < tMax) tMax = t2;
                        if (tMin > tMax) return limit;
                    }
                }
                return tMin >= 0.0 && tMin < limit ? tMin : limit;
            }
        };
    }

    private record Triangle(Vec a, Vec ab, Vec ac) {}

    /** Triangles are precomputed once when loading the authored mesh (verbatim {@code ControlSurfaceShapes.mesh}). */
    public static Shape mesh(float[][][] faces) {
        if (faces == null || faces.length == 0) return NO_BODY;
        Triangle[] triangles = new Triangle[faces.length];
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int i = 0; i < faces.length; i++) {
            float[][] face = faces[i];
            Vec a = new Vec(face[0][0], face[0][1], face[0][2]);
            Vec b = new Vec(face[1][0], face[1][1], face[1][2]);
            Vec c = new Vec(face[2][0], face[2][1], face[2][2]);
            triangles[i] = new Triangle(a, b.subtract(a), c.subtract(a));
            for (int v = 0; v < 3; v++) {
                double vx = face[v][0], vy = face[v][1], vz = face[v][2];
                if (vx < minX) minX = vx;
                if (vx > maxX) maxX = vx;
                if (vy < minY) minY = vy;
                if (vy > maxY) maxY = vy;
                if (vz < minZ) minZ = vz;
                if (vz > maxZ) maxZ = vz;
            }
        }
        return meshFromTriangles(triangles, new AABB(minX, minY, minZ, maxX, maxY, maxZ));
    }

    /** Double-precision overload for authored triangle meshes parsed via {@code MiniJson}. */
    public static Shape mesh(double[][][] faces) {
        if (faces == null || faces.length == 0) return NO_BODY;
        Triangle[] triangles = new Triangle[faces.length];
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int i = 0; i < faces.length; i++) {
            double[][] face = faces[i];
            Vec a = new Vec(face[0][0], face[0][1], face[0][2]);
            Vec b = new Vec(face[1][0], face[1][1], face[1][2]);
            Vec c = new Vec(face[2][0], face[2][1], face[2][2]);
            triangles[i] = new Triangle(a, b.subtract(a), c.subtract(a));
            for (int v = 0; v < 3; v++) {
                double vx = face[v][0], vy = face[v][1], vz = face[v][2];
                if (vx < minX) minX = vx;
                if (vx > maxX) maxX = vx;
                if (vy < minY) minY = vy;
                if (vy > maxY) maxY = vy;
                if (vz < minZ) minZ = vz;
                if (vz > maxZ) maxZ = vz;
            }
        }
        return meshFromTriangles(triangles, new AABB(minX, minY, minZ, maxX, maxY, maxZ));
    }

    private static Shape meshFromTriangles(Triangle[] triangles, AABB meshBounds) {
        AABB expandedBounds = inflate(meshBounds, 1e-6);
        return new Shape() {
            @Override public AABB bounds() { return meshBounds; }

            @Override
            public double hit(Vec from, Vec ray, double limit) {
                if (!Double.isFinite(limit) || limit <= 0.0) return limit;
                if (!intersectsBox(from, ray, expandedBounds, limit)) return limit;
                for (Triangle face : triangles) {
                    Vec p = ray.cross(face.ac());
                    double det = SurfaceRay.dot(face.ab(), p);
                    if (Math.abs(det) < EPSILON) continue;
                    Vec offset = from.subtract(face.a());
                    double u = SurfaceRay.dot(offset, p) / det;
                    if (u < 0.0 || u > 1.0) continue;
                    Vec q = offset.cross(face.ab());
                    double v = SurfaceRay.dot(ray, q) / det;
                    if (v < 0.0 || u + v > 1.0) continue;
                    double distance = SurfaceRay.dot(face.ac(), q) / det;
                    if (distance >= 0.0 && distance < limit) limit = distance;
                }
                return limit;
            }
        };
    }

    /** Verbatim {@code ControlSurface.yaw(Direction)}: degrees around +Y from NORTH to {@code facing}. */
    public static float yaw(Face facing) {
        if (facing == null) return 0.0f;
        return switch (facing) {
            case SOUTH -> 180.0f;
            case WEST -> 90.0f;
            case EAST -> -90.0f;
            default -> 0.0f;
        };
    }

    /** Block-centered orientation matrix rotating NORTH-authored desk geometry to {@code facing}. */
    public static Mat4 orientMatrix(Face facing) {
        return Mat4.translation(0.5, 0.0, 0.5)
                .mul(Mat4.rotationY(Math.toRadians(yaw(facing))))
                .mul(Mat4.translation(-0.5, 0.0, -0.5));
    }

    public Pick pick(Face facing, Vec origin, Vec direction, double reach, ControlState controls) {
        return pick(facing, origin, direction, reach, controls, Animation.AT_TARGET);
    }

    public Pick pick(Face facing, SurfaceRay blockLocalRay, double reach, ControlState controls, Animation animation) {
        if (blockLocalRay == null) return null;
        return pick(facing, blockLocalRay.origin(), blockLocalRay.direction(), reach, controls, animation);
    }

    /**
     * Tests only this surface in block-local coordinates with finite {@code reach}, preserving the exact
     * nearest-part and body-occlusion ({@code 1e-9}) rules from {@code ControlSurfacePicking} and
     * {@code SurfaceControlPicking}.
     */
    public Pick pick(Face facing, Vec origin, Vec direction, double reach, ControlState controls, Animation animation) {
        if (parts.isEmpty() || origin == null || direction == null || controls == null) return null;
        double lengthSquared = direction.lengthSquared();
        if (!Double.isFinite(reach) || reach <= 0.0
                || !Double.isFinite(origin.lengthSquared())
                || !Double.isFinite(lengthSquared) || lengthSquared == 0.0) {
            return null;
        }
        Animation anim = animation != null ? animation : Animation.AT_TARGET;
        Vec unitRay = direction.scale(1.0 / Math.sqrt(lengthSquared));
        double inverseYaw = Math.toRadians(-yaw(facing));
        Vec from = rotateY(origin.subtract(BLOCK_PIVOT), inverseYaw).add(BLOCK_PIVOT);
        Vec ray = rotateY(unitRay, inverseYaw);
        Contact contact = contactNorth(from, ray, reach, controls, anim);
        return contact == null || contact.control() == null ? null
                : new Pick(contact.control(), contact.distance(), origin.add(unitRay.scale(contact.distance())));
    }

    /** A null control denotes a hit on the desk itself. A miss returns no contact. */
    public record Contact(BlockControl control, double distance) {}

    /** Closest visible surface along a unit ray in north-facing model space, including desks without controls. */
    public Contact contactNorth(Vec from, Vec ray, double reach, ControlState controls, Animation anim) {
        return contactNorth(from, ray, reach, controls, anim, body);
    }

    /** Client-side imported meshes can replace the temporary desk without rebuilding the controls. */
    public Contact contactNorth(Vec from, Vec ray, double reach, ControlState controls, Animation anim, Shape deskShape) {
        var hit = SpatialPicker.pickParts(partBounds, from, ray, reach, (i, limit) -> {
            Part part = parts.get(i);
            Vec local = from;
            Vec axis = ray;
            if (part.pose() != null) {
                Mat4 inverse = part.pose().at(controls, anim).invertAffine();
                local = inverse.transformPosition(from);
                axis = inverse.transformDirection(ray);
            }
            return part.shape().hit(local, axis, limit);
        });
        double nearest = hit.isPresent() ? hit.get().distance() : reach;
        double desk = deskShape.hit(from, ray, nearest);
        if (hit.isPresent() && desk >= nearest - EPSILON) {
            return new Contact(parts.get(hit.get().part()).control(), nearest);
        }
        return desk < nearest ? new Contact(null, desk) : null;
    }

    public BlockControl hit(Face facing, Vec origin, Vec direction, ControlState controls) {
        return hit(facing, origin, direction, controls, Animation.AT_TARGET);
    }

    /** Retains the standard 4-block surface reach for callers that only need the selected control. */
    public BlockControl hit(Face facing, Vec origin, Vec direction, ControlState controls, Animation animation) {
        Pick pick = pick(facing, origin, direction, DEFAULT_REACH, controls, animation);
        return pick == null ? null : pick.control();
    }

    private static SurfaceIndex.PartBounds buildPartBounds(List<Part> parts) {
        List<AABB> envelopes = new ArrayList<>(parts.size());
        for (Part part : parts) {
            AABB box = part.bounds();
            if (box == null || !isFinite(box)) {
                envelopes.add(null);
            } else {
                // Rounding in slab intersection must keep hits exactly on the shape edge (SurfaceControlIndex).
                envelopes.add(inflate(box, EPSILON));
            }
        }
        return new SurfaceIndex.PartBounds(envelopes);
    }

    private static AABB transformBounds(AABB bounds, Mat4 transform) {
        if (bounds == null) return null;
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (double x : new double[]{bounds.min().x(), bounds.max().x()}) {
            for (double y : new double[]{bounds.min().y(), bounds.max().y()}) {
                for (double z : new double[]{bounds.min().z(), bounds.max().z()}) {
                    Vec p = transform.transformPosition(new Vec(x, y, z));
                    minX = Math.min(minX, p.x()); maxX = Math.max(maxX, p.x());
                    minY = Math.min(minY, p.y()); maxY = Math.max(maxY, p.y());
                    minZ = Math.min(minZ, p.z()); maxZ = Math.max(maxZ, p.z());
                }
            }
        }
        return new AABB(new Vec(minX - 1e-5, minY - 1e-5, minZ - 1e-5),
                new Vec(maxX + 1e-5, maxY + 1e-5, maxZ + 1e-5));
    }

    private static boolean intersectsBox(Vec from, Vec ray, AABB box, double limit) {
        double tMin = 0.0;
        double tMax = limit;
        for (int axis = 0; axis < 3; axis++) {
            double o = component(from, axis);
            double d = component(ray, axis);
            double lo = component(box.min(), axis);
            double hi = component(box.max(), axis);
            if (d == 0.0) {
                if (o < lo || o > hi) return false;
            } else {
                double inv = 1.0 / d;
                double t1 = (lo - o) * inv;
                double t2 = (hi - o) * inv;
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                }
                if (t1 > tMin) tMin = t1;
                if (t2 < tMax) tMax = t2;
                if (tMin > tMax) return false;
            }
        }
        return true;
    }

    private static Vec rotateY(Vec v, double radians) {
        double c = Math.cos(radians), s = Math.sin(radians);
        return new Vec(v.x() * c + v.z() * s, v.y(), -v.x() * s + v.z() * c);
    }

    private static boolean isFinite(AABB b) {
        return Double.isFinite(b.minX()) && Double.isFinite(b.minY()) && Double.isFinite(b.minZ())
                && Double.isFinite(b.maxX()) && Double.isFinite(b.maxY()) && Double.isFinite(b.maxZ());
    }

    private static AABB inflate(AABB b, double margin) {
        return new AABB(
                b.minX() - margin, b.minY() - margin, b.minZ() - margin,
                b.maxX() + margin, b.maxY() + margin, b.maxZ() + margin);
    }

    private static double component(Vec v, int axis) {
        return axis == 0 ? v.x() : (axis == 1 ? v.y() : v.z());
    }
}
