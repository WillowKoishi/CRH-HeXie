package willow.train.hexie.carbody.geometry;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.collision.ConvexShape;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.util.MiniJson;

/**
 * Pure-Java authored head and end-face geometry catalog for all 6 {@link HeadShellKind} static
 * player collision shells, floor clip shapes, render/control bounds, and ray-picking geometry,
 * ported verbatim from original {@code H:\hexie}:
 * <ul>
 *   <li>{@code HeadGeometry} + {@code EmuCollision.ForHeadGeometry} ({@code crh2a_head_collision.json})</li>
 *   <li>{@code EmuCollision.ForCRH2EndFaceBlock} ({@code crh2a_endface})</li>
 *   <li>{@code CRH1HeadGeometry} + {@code CRH1HeadAnimation} + {@code EmuCollision.ForCRH1HeadGeometry} ({@code crh1a_head_geometry.json})</li>
 *   <li>{@code CRH1EndFaceGeometry} ({@code crh1a_endface})</li>
 *   <li>{@code SS7DHeadGeometry} + {@code LocoCollision.ForSS7DHeadGeometry} ({@code ss7d_head_geometry.json}, {@code ss7d_head_coupler.json})</li>
 *   <li>{@code Carriage25GEndFaceBlock} ({@code carriage25g_endface_dc600})</li>
 * </ul>
 *
 * <p>Loaded strictly via pure-Java {@link MiniJson} with zero Minecraft/Gson/rendering dependencies.
 * SS7D plate lettering and CRH2A head number surface emission belong to Signage ({@code Z8-C02}).
 */
public final class PackHeadGeometryCatalog {
    public static final String CRH2A_HEAD_COLLISION_RESOURCE = "/data/hexie/crh2a_head_collision.json";
    public static final String CRH1A_HEAD_GEOMETRY_RESOURCE = "/data/hexie/crh1a_head_geometry.json";
    public static final String SS7D_HEAD_GEOMETRY_RESOURCE = "/data/hexie/ss7d_head_geometry.json";
    public static final String SS7D_HEAD_COUPLER_RESOURCE = "/data/hexie/ss7d_head_coupler.json";

    // ---- Ray-pick part tags ----
    public static final String TAG_COVER = "cover";
    public static final String TAG_COUPLER_HEAD = "coupler_head";
    public static final String TAG_NUMBER_PLATE = "ss7d_number";
    public static final String TAG_DOOR = "door";
    public static final String TAG_WALL = "wall";

    // ---- Verbatim CRH1HeadAnimation / CRH1HeadGeometry constants ----
    public static final double CRH1A_ANIM_DURATION = 32.0;
    public static final double CRH1A_ANIM_EXTENSION = 0.350;
    public static final double CRH1A_CONTACT_HEIGHT = (32.0 - 22.4) / 16.0;

    // ---- Verbatim Carriage25GEndFaceBlock authored door & coupler geometry constants (NORTH) ----
    public static final double CARRIAGE25G_DOOR_HINGE_X = 0.95;
    public static final double CARRIAGE25G_DOOR_HINGE_Z = -0.1640625;
    public static final float CARRIAGE25G_DOOR_OPEN_ANGLE = -90.0f;

    public static final AABB UNIT_CUBE = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
    public static final AABB CRH2A_FLOOR_NORTH = new AABB(-19.0 / 16.0, 0.0, -8.0, 35.0 / 16.0, 1.0, 1.0);
    public static final AABB CARRIAGE25G_FLOOR_BOX_NORTH = new AABB(0.0, 11.0 / 16.0, 0.0, 1.0, 1.0, 1.0);
    public static final AABB CARRIAGE25G_COUPLER_BOX_NORTH = new AABB(0.28, 0.48, -0.72, 0.72, 0.78, 0.14);
    public static final AABB CARRIAGE25G_ADAPTER_BOX_NORTH =
            new AABB(0.322820625, 0.51087, -1.019705625, 0.696865625, 0.85156, -0.528228778);
    public static final AABB CARRIAGE25G_DOOR_LEAF_NORTH = new AABB(0.05, 1.0, -0.1640625, 0.95, 3.0, -0.0390625);
    public static final AABB CARRIAGE25G_WALL_LEFT_NORTH = new AABB(0.95, 0.60, -0.18, 2.0525, 3.685, 0.072);
    public static final AABB CARRIAGE25G_WALL_RIGHT_NORTH = new AABB(-1.0525, 0.60, -0.10, 0.05, 3.685, 0.072);
    public static final AABB CARRIAGE25G_CONTROL_BOUNDS_NORTH = new AABB(-1.06, 0.45, -1.10, 2.06, 3.70, 1.0);
    public static final AABB CARRIAGE25G_RENDER_BOUNDS_NORTH = new AABB(-1.10, -0.10, -1.10, 2.10, 4.18, 1.05);

    public static final AABB CRH1A_CONTROL_BOUNDS_NORTH = new AABB(-0.4, -0.1, -3.1, 1.4, 2.0, -1.35);
    public static final AABB CRH1A_RENDER_BOUNDS_NORTH = new AABB(-1.4, -0.1, -3.1, 2.4, 4.0, 1.0);
    public static final AABB CRH1A_ENDFACE_RENDER_BOUNDS_NORTH =
            new AABB(-18.6 / 16.0, -0.2 / 16.0, -9.0 / 16.0, 34.6 / 16.0, 60.0 / 16.0, 1.0);
    public static final AABB CRH2A_ENDFACE_RENDER_BOUNDS_NORTH =
            new AABB(-19.0 / 16.0, -0.0875, -0.5, 35.0 / 16.0, 3.9125, 2.9625);
    public static final AABB CRH2A_HEAD_BASE_RENDER_BOUNDS_NORTH =
            new AABB(-20.0 / 16.0, -2.0 / 16.0, -144.0 / 16.0, 36.0 / 16.0, 64.0 / 16.0, 17.0 / 16.0);
    public static final AABB SS7D_DEFAULT_NORTH_BOUNDS =
            new AABB(-1.09375, -0.5046875000000002, -1.738204375, 2.09375, 4.09375, 1.375);
    public static final double SS7D_BOUNDS_INFLATE = 0.12;
    public static final Vec SS7D_RAIN_PROBE_NORTH = new Vec(0.5, 3.25, -0.73);

    private static final double EPSILON = 1.0e-9;
    private static final Face[] HORIZONTALS = {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST};

    /** Exact 6 static player collision shell blocks matching {@code PlayerCollisionShell} in {@code H:\hexie}. */
    public enum HeadShellKind {
        CRH2A_HEAD,
        CRH2A_ENDFACE,
        CRH1A_HEAD,
        CRH1A_ENDFACE,
        SS7D_HEAD,
        CARRIAGE25G_ENDFACE
    }

    public record Triangle(Vec a, Vec b, Vec c) {
        public Triangle {
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(c, "c");
        }
    }

    public record RayHit(Vec point, Vec normal, String partTag, double distanceSq) {
        public RayHit {
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(normal, "normal");
            Objects.requireNonNull(partTag, "partTag");
        }

        public Point3 point3() {
            return HeadLayoutMath.toPoint3(point);
        }

        public Point3 normalPoint3() {
            return HeadLayoutMath.toPoint3(normal);
        }

        public Face nearestFace() {
            return HeadLayoutMath.nearestFace(normal);
        }
    }

    public record WiperSpec(Vec pivot, Vec axis, float sweepDegrees) {
        public WiperSpec {
            Objects.requireNonNull(pivot, "pivot");
            Objects.requireNonNull(axis, "axis");
        }

        public Point3 pivotPoint3() {
            return HeadLayoutMath.toPoint3(pivot);
        }

        public Point3 axisPoint3() {
            return HeadLayoutMath.toPoint3(axis);
        }
    }

    public record NumberPlateSpec(Vec center, Vec printedCenter, Vec right, Vec normal, float width, float height) {
        public NumberPlateSpec {
            Objects.requireNonNull(center, "center");
            Objects.requireNonNull(printedCenter, "printedCenter");
            Objects.requireNonNull(right, "right");
            Objects.requireNonNull(normal, "normal");
        }

        public boolean isSide() {
            return Math.abs(normal.x()) > 0.9;
        }

        public Vec surface(boolean sidePlates) {
            return isSide() && !sidePlates ? printedCenter : center;
        }

        public Optional<Vec> intersect(Vec from, Vec to) {
            return intersect(from, to, center);
        }

        /** Verbatim {@code SS7DHeadGeometry.Plate.intersect} plane-quad raycast in north-local coordinates. */
        public Optional<Vec> intersect(Vec from, Vec to, Vec surface) {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(surface, "surface");
            if (!isFinite(from) || !isFinite(to) || !isFinite(surface)) {
                return Optional.empty();
            }
            Vec ray = to.subtract(from);
            double approach = ray.dot(normal);
            if (approach >= -1.0e-8) {
                return Optional.empty();
            }
            double time = surface.subtract(from).dot(normal) / approach;
            if (time < 0.0 || time > 1.0) {
                return Optional.empty();
            }
            Vec hit = from.add(ray.scale(time));
            Vec offset = hit.subtract(surface);
            return Math.abs(offset.dot(right)) <= width / 2.0 && Math.abs(offset.y()) <= height / 2.0
                    ? Optional.of(hit)
                    : Optional.empty();
        }
    }

    public record Crh1aHeadAuthored(
            Vec axis,
            Vec upperPivot,
            Vec upperDelta,
            Vec lowerDelta,
            float upperAngle,
            List<Triangle> upper,
            List<Triangle> lower,
            List<Triangle> front) {
        public Crh1aHeadAuthored {
            Objects.requireNonNull(axis, "axis");
            Objects.requireNonNull(upperPivot, "upperPivot");
            Objects.requireNonNull(upperDelta, "upperDelta");
            Objects.requireNonNull(lowerDelta, "lowerDelta");
            upper = List.copyOf(upper);
            lower = List.copyOf(lower);
            front = List.copyOf(front);
        }

        public Vec armOrigin() {
            return new Vec(axis.x(), CRH1A_CONTACT_HEIGHT, axis.z());
        }

        public Vec upperTransform(Vec northPoint, float progress) {
            float open = crh1aOpen(progress);
            float back = crh1aWithdraw(progress);
            double angle = Math.toRadians(upperAngle * open);
            Vec rel = northPoint.subtract(upperPivot);
            double c = Math.cos(angle);
            double s = Math.sin(angle);
            return new Vec(rel.x(), rel.y() * c - rel.z() * s, rel.y() * s + rel.z() * c)
                    .add(upperPivot)
                    .add(new Vec(
                            upperDelta.x() * open,
                            upperDelta.y() * open,
                            back / 16.0 + (upperDelta.z() - 1.0 / 16.0) * open));
        }

        public Vec lowerTransform(Vec northPoint, float progress) {
            float open = crh1aOpen(progress);
            float back = crh1aWithdraw(progress);
            return northPoint.add(new Vec(
                    lowerDelta.x() * open,
                    lowerDelta.y() * open,
                    back / 16.0 + (lowerDelta.z() - 1.0 / 16.0) * open));
        }
    }

    public record Ss7dHeadAuthored(List<WiperSpec> wipers, List<NumberPlateSpec> plates, AABB northBounds) {
        public Ss7dHeadAuthored {
            wipers = List.copyOf(wipers);
            plates = List.copyOf(plates);
            Objects.requireNonNull(northBounds, "northBounds");
        }
    }

    public record Ss7dCouplerAuthored(
            double modelAxisX,
            double modelAxisZ,
            Vec contact,
            double knuckleAxisX,
            double knuckleAxisZ,
            float knuckleOpeningAngle,
            List<Triangle> headTriangles,
            List<Triangle> shaftTriangles,
            List<Triangle> knuckleTriangles,
            List<AABB> headBoxes,
            List<AABB> knuckleBoxes) {
        public Ss7dCouplerAuthored {
            Objects.requireNonNull(contact, "contact");
            headTriangles = List.copyOf(headTriangles);
            shaftTriangles = List.copyOf(shaftTriangles);
            knuckleTriangles = List.copyOf(knuckleTriangles);
            headBoxes = List.copyOf(headBoxes);
            knuckleBoxes = List.copyOf(knuckleBoxes);
        }
    }

    // ---- Precomputed immutable geometry caches ----
    private static final Map<Face, List<AABB>> CRH2A_HEAD_BOXES = new EnumMap<>(Face.class);
    private static final Map<Face, List<ConvexShape>> CRH2A_HEAD_SHAPES = new EnumMap<>(Face.class);
    private static final Map<Face, AABB> CRH2A_HEAD_RENDER_BOUNDS = new EnumMap<>(Face.class);
    private static final Map<Face, List<List<AABB>>> CRH2A_FLOOR_BOXES = new EnumMap<>(Face.class);

    private static final Map<Face, List<AABB>> CRH2A_ENDFACE_BOXES = new EnumMap<>(Face.class);
    private static final Map<Face, List<ConvexShape>> CRH2A_ENDFACE_SHAPES = new EnumMap<>(Face.class);

    private static final Map<Face, List<AABB>> CRH1A_HEAD_BOXES = new EnumMap<>(Face.class);
    private static final Map<Face, List<ConvexShape>> CRH1A_HEAD_SHAPES = new EnumMap<>(Face.class);

    private static final Map<Face, List<AABB>> CRH1A_ENDFACE_BOXES = new EnumMap<>(Face.class);
    private static final Map<Face, List<ConvexShape>> CRH1A_ENDFACE_SHAPES = new EnumMap<>(Face.class);

    private static final Map<Face, List<AABB>> SS7D_HEAD_BOXES = new EnumMap<>(Face.class);
    private static final Map<Face, List<ConvexShape>> SS7D_HEAD_SHAPES = new EnumMap<>(Face.class);

    private static final Map<Face, List<AABB>> C25G_CLOSED_AC_BOXES = new EnumMap<>(Face.class);
    private static final Map<Face, List<AABB>> C25G_OPEN_AC_BOXES = new EnumMap<>(Face.class);
    private static final Map<Face, List<AABB>> C25G_CLOSED_NO_AC_BOXES = new EnumMap<>(Face.class);
    private static final Map<Face, List<AABB>> C25G_OPEN_NO_AC_BOXES = new EnumMap<>(Face.class);
    private static final Map<Face, List<ConvexShape>> C25G_CLOSED_AC_SHAPES = new EnumMap<>(Face.class);
    private static final Map<Face, List<ConvexShape>> C25G_OPEN_AC_SHAPES = new EnumMap<>(Face.class);
    private static final Map<Face, List<ConvexShape>> C25G_CLOSED_NO_AC_SHAPES = new EnumMap<>(Face.class);
    private static final Map<Face, List<ConvexShape>> C25G_OPEN_NO_AC_SHAPES = new EnumMap<>(Face.class);

    private static final List<AABB> UNIT_CUBE_LIST = List.of(UNIT_CUBE);
    private static final List<AABB> C25G_FLOOR_LIST = List.of(CARRIAGE25G_FLOOR_BOX_NORTH);

    private static final Crh1aHeadAuthored CRH1A_AUTHORED = loadCrh1aAuthored();
    private static final Ss7dHeadAuthored SS7D_HEAD_AUTHORED = loadSs7dHeadAuthored();
    private static final Ss7dCouplerAuthored SS7D_COUPLER_AUTHORED = loadSs7dCouplerAuthored();

    static {
        initCrh2aHead();
        initCrh2aEndFace();
        initCrh1aHead();
        initCrh1aEndFace();
        initSs7dHead();
        initCarriage25gEndFace();
    }

    private PackHeadGeometryCatalog() {}

    // =========================================================================
    // 1. Static Player Collision Shells (AABBs & ConvexShapes for Pure-Client SAT)
    // =========================================================================

    /**
     * Returns immutable block-local player collision shell AABBs for any of the 6 {@link HeadShellKind}s.
     * For {@link HeadShellKind#CARRIAGE25G_ENDFACE}, returns the default closed-door AC shell; use
     * {@link #playerShellBoxes(HeadShellKind, Face, boolean, boolean)} or
     * {@link #carriage25gEndFaceShellBoxes(Face, boolean, boolean)} when door/AC state varies.
     */
    public static List<AABB> playerShellBoxes(HeadShellKind kind, Face facing) {
        return playerShellBoxes(kind, facing, false, true);
    }

    /**
     * Returns immutable block-local player collision shell AABBs for any {@link HeadShellKind},
     * honoring {@code doorOpen} and {@code ac} for {@link HeadShellKind#CARRIAGE25G_ENDFACE}.
     */
    public static List<AABB> playerShellBoxes(HeadShellKind kind, Face facing, boolean doorOpen, boolean ac) {
        Objects.requireNonNull(kind, "kind");
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        return switch (kind) {
            case CRH2A_HEAD -> CRH2A_HEAD_BOXES.getOrDefault(f, List.of());
            case CRH2A_ENDFACE -> CRH2A_ENDFACE_BOXES.getOrDefault(f, List.of());
            case CRH1A_HEAD -> CRH1A_HEAD_BOXES.getOrDefault(f, List.of());
            case CRH1A_ENDFACE -> CRH1A_ENDFACE_BOXES.getOrDefault(f, List.of());
            case SS7D_HEAD -> SS7D_HEAD_BOXES.getOrDefault(f, List.of());
            case CARRIAGE25G_ENDFACE -> carriage25gEndFaceShellBoxes(f, doorOpen, ac);
        };
    }

    /** Exact Carriage25G end-face player shell AABBs for all 4 {@code (doorOpen, ac)} state combinations. */
    public static List<AABB> carriage25gEndFaceShellBoxes(Face facing, boolean doorOpen, boolean ac) {
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        if (ac) {
            return (doorOpen ? C25G_OPEN_AC_BOXES : C25G_CLOSED_AC_BOXES).getOrDefault(f, List.of());
        }
        return (doorOpen ? C25G_OPEN_NO_AC_BOXES : C25G_CLOSED_NO_AC_BOXES).getOrDefault(f, List.of());
    }

    /**
     * Pre-baked immutable {@link ConvexShape} list (zero per-tick allocation) for pure-client SAT
     * ({@code StaticHeadShellCollisionHook} &amp; {@code CarriageCollisionBaker}).
     */
    public static List<ConvexShape> playerShellConvexShapes(HeadShellKind kind, Face facing) {
        return playerShellConvexShapes(kind, facing, false, true);
    }

    /** Pre-baked immutable {@link ConvexShape} list honoring {@code doorOpen} and {@code ac} on 25G end-face. */
    public static List<ConvexShape> playerShellConvexShapes(
            HeadShellKind kind, Face facing, boolean doorOpen, boolean ac) {
        Objects.requireNonNull(kind, "kind");
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        return switch (kind) {
            case CRH2A_HEAD -> CRH2A_HEAD_SHAPES.getOrDefault(f, List.of());
            case CRH2A_ENDFACE -> CRH2A_ENDFACE_SHAPES.getOrDefault(f, List.of());
            case CRH1A_HEAD -> CRH1A_HEAD_SHAPES.getOrDefault(f, List.of());
            case CRH1A_ENDFACE -> CRH1A_ENDFACE_SHAPES.getOrDefault(f, List.of());
            case SS7D_HEAD -> SS7D_HEAD_SHAPES.getOrDefault(f, List.of());
            case CARRIAGE25G_ENDFACE -> {
                if (ac) {
                    yield (doorOpen ? C25G_OPEN_AC_SHAPES : C25G_CLOSED_AC_SHAPES).getOrDefault(f, List.of());
                }
                yield (doorOpen ? C25G_OPEN_NO_AC_SHAPES : C25G_CLOSED_NO_AC_SHAPES).getOrDefault(f, List.of());
            }
        };
    }

    /** Builds CRH2A head shell AABBs from parsed north-local JSON boxes plus {@link #CRH2A_FLOOR_NORTH}. */
    public static List<AABB> crh2aHeadShellBoxesFromParsed(List<AABB> parsedExtraNorthBoxes, Face facing) {
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        List<AABB> out = new ArrayList<>(1 + (parsedExtraNorthBoxes == null ? 0 : parsedExtraNorthBoxes.size()));
        out.add(HeadLayoutMath.rotateBox(CRH2A_FLOOR_NORTH, f));
        if (parsedExtraNorthBoxes != null) {
            for (AABB b : parsedExtraNorthBoxes) {
                if (b != null) {
                    out.add(HeadLayoutMath.rotateBox(b, f));
                }
            }
        }
        return List.copyOf(out);
    }

    // =========================================================================
    // 2. Floor Boxes & Render / Control Pick Bounds
    // =========================================================================

    /**
     * Exact clipped block-local floor AABB for CRH2A 45-part head floor cell {@code part} ({@code 0..44}),
     * verbatim from {@code EmuCollision.ForHeadGeometry.initialize}.
     */
    public static List<AABB> crh2aFloorBoxes(int part, Face facing) {
        if (!HeadLayoutMath.isValidPart45(part)) {
            return UNIT_CUBE_LIST;
        }
        List<List<AABB>> perPart = CRH2A_FLOOR_BOXES.get(HeadLayoutMath.normalizeHorizontal(facing));
        if (perPart == null || part >= perPart.size()) {
            return UNIT_CUBE_LIST;
        }
        return perPart.get(part);
    }

    /** CRH1A 6-part head floor box (full unit cube verbatim from {@code EmuCollision.ForCRH1HeadFloorBlock}). */
    public static List<AABB> crh1aFloorBoxes(int part, Face facing) {
        return UNIT_CUBE_LIST;
    }

    /** SS7D 6-part head floor box (full unit cube verbatim from {@code SS7DHeadFloorBlock} / {@code ForSS7DHeadBlock}). */
    public static List<AABB> ss7dFloorBoxes(int part, Face facing) {
        return UNIT_CUBE_LIST;
    }

    /** Carriage25G end-face floor cell box ({@code [0, 11/16, 0]..[1, 1, 1]}). */
    public static List<AABB> carriage25gEndFaceFloorBoxes(Face facing) {
        return C25G_FLOOR_LIST;
    }

    /** Exact block-local render bounding box for each of the 6 {@link HeadShellKind}s. */
    public static AABB headRenderBounds(HeadShellKind kind, Face facing) {
        Objects.requireNonNull(kind, "kind");
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        return switch (kind) {
            case CRH2A_HEAD -> CRH2A_HEAD_RENDER_BOUNDS.get(f);
            case CRH2A_ENDFACE -> HeadLayoutMath.rotateBox(CRH2A_ENDFACE_RENDER_BOUNDS_NORTH, f);
            case CRH1A_HEAD -> HeadLayoutMath.rotateBox(CRH1A_RENDER_BOUNDS_NORTH, f);
            case CRH1A_ENDFACE -> HeadLayoutMath.rotateBox(CRH1A_ENDFACE_RENDER_BOUNDS_NORTH, f);
            case SS7D_HEAD -> HeadLayoutMath.rotateBox(
                    inflateBox(SS7D_HEAD_AUTHORED.northBounds(), SS7D_BOUNDS_INFLATE), f);
            case CARRIAGE25G_ENDFACE -> HeadLayoutMath.rotateBox(CARRIAGE25G_RENDER_BOUNDS_NORTH, f);
        };
    }

    /** Exact block-local interaction/pick control bounds for each {@link HeadShellKind}. */
    public static AABB controlBounds(HeadShellKind kind, Face facing) {
        Objects.requireNonNull(kind, "kind");
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        return switch (kind) {
            case CRH1A_HEAD -> crh1aControlBounds(f);
            case SS7D_HEAD -> ss7dControlBounds(f);
            case CARRIAGE25G_ENDFACE -> carriage25gControlBounds(f);
            default -> headRenderBounds(kind, f);
        };
    }

    /** Exact CRH1A nose pick bounds ({@code EmuBlockInteract.ForCRH1HeadGeometry.CONTROLS}). */
    public static AABB crh1aControlBounds(Face facing) {
        return HeadLayoutMath.rotateBox(CRH1A_CONTROL_BOUNDS_NORTH, facing);
    }

    /** Exact SS7D head plate &amp; coupler pick bounds ({@code LocoBlockInteract.ForSS7DHeadBlock.controlBounds}). */
    public static AABB ss7dControlBounds(Face facing) {
        return headRenderBounds(HeadShellKind.SS7D_HEAD, facing);
    }

    /** Exact Carriage25G end-face door/wall/coupler pick bounds ({@code Carriage25GEndFaceBlock.CONTROL_BOUNDS_NORTH}). */
    public static AABB carriage25gControlBounds(Face facing) {
        return HeadLayoutMath.rotateBox(CARRIAGE25G_CONTROL_BOUNDS_NORTH, facing);
    }

    // =========================================================================
    // 3. CRH1A Nose Timeline & Ray Picking
    // =========================================================================

    public static float crh1aProgress(float from, long startTick, boolean targetOpen, double currentTime) {
        float target = targetOpen ? 1.0f : 0.0f;
        float clampedFrom = MathClamp.clamp(from, 0.0f, 1.0f);
        double elapsed = Math.max(0.0, currentTime - startTick);
        float step = (float) (elapsed / CRH1A_ANIM_DURATION);
        return clampedFrom < target
                ? Math.min(target, clampedFrom + step)
                : Math.max(target, clampedFrom - step);
    }

    public static float crh1aWithdraw(float progress) {
        return MathClamp.clamp(progress / 0.125f, 0.0f, 1.0f);
    }

    public static float crh1aOpen(float progress) {
        return MathClamp.clamp((progress - 0.125f) / 0.625f, 0.0f, 1.0f);
    }

    public static float crh1aExtension(float progress) {
        return MathClamp.clamp((progress - 0.75f) / 0.25f, 0.0f, 1.0f);
    }

    public static Optional<Crh1aHeadAuthored> crh1aAuthored() {
        return Optional.ofNullable(CRH1A_AUTHORED);
    }

    /**
     * Exact verbatim {@code CRH1HeadGeometry.pick} triangle raycast distinguishing animated upper/lower
     * nose covers ({@link #TAG_COVER}) from the telescoping Scharfenberg coupler head ({@link #TAG_COUPLER_HEAD}).
     * {@code localFrom} and {@code localTo} are block-local coordinates relative to the head root corner.
     */
    public static Optional<RayHit> pickCrh1aHead(Face facing, float animProgress, Vec localFrom, Vec localTo) {
        return pickCrh1aHead(CRH1A_AUTHORED, facing, animProgress, localFrom, localTo);
    }

    /** {@link Point3} convenience overload of {@link #pickCrh1aHead(Face, float, Vec, Vec)}. */
    public static Optional<RayHit> pickCrh1aHead(Face facing, float animProgress, Point3 localFrom, Point3 localTo) {
        return pickCrh1aHead(CRH1A_AUTHORED, facing, animProgress,
                HeadLayoutMath.toVec(localFrom), HeadLayoutMath.toVec(localTo));
    }

    /** Explicit-data overload of {@link #pickCrh1aHead(Face, float, Vec, Vec)} for deterministic unit testing. */
    public static Optional<RayHit> pickCrh1aHead(
            Crh1aHeadAuthored authored, Face facing, float animProgress, Vec localFrom, Vec localTo) {
        Objects.requireNonNull(localFrom, "localFrom");
        Objects.requireNonNull(localTo, "localTo");
        if (authored == null || !Float.isFinite(animProgress) || !isFinite(localFrom) || !isFinite(localTo)) {
            return Optional.empty();
        }
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        Vec northFrom = HeadLayoutMath.toNorthLocal(localFrom, f);
        Vec northTo = HeadLayoutMath.toNorthLocal(localTo, f);

        TriangleHit upper = clipTriangles(authored.upper(), northFrom, northTo,
                p -> authored.upperTransform(p, animProgress), TAG_COVER, false);
        TriangleHit lower = clipTriangles(authored.lower(), northFrom, northTo,
                p -> authored.lowerTransform(p, animProgress), TAG_COVER, false);
        TriangleHit body = nearerByDistSq(northFrom, upper, lower);

        double ext = CRH1A_ANIM_EXTENSION * crh1aExtension(animProgress);
        TriangleHit front = clipTriangles(authored.front(), northFrom, northTo,
                p -> p.add(new Vec(0.0, 0.0, -ext)), TAG_COUPLER_HEAD, false);

        TriangleHit best = nearerByDistSq(northFrom, body, front);
        if (best == null) {
            return Optional.empty();
        }
        return Optional.of(toBlockLocalHit(best, f, localFrom));
    }

    // =========================================================================
    // 4. SS7D Head Plates, Coupler Picking & Wipers
    // =========================================================================

    public static List<WiperSpec> ss7dWipers() {
        return SS7D_HEAD_AUTHORED.wipers();
    }

    public static List<NumberPlateSpec> ss7dPlates() {
        return SS7D_HEAD_AUTHORED.plates();
    }

    public static Optional<Ss7dHeadAuthored> ss7dAuthored() {
        return Optional.of(SS7D_HEAD_AUTHORED);
    }

    public static Optional<Ss7dCouplerAuthored> ss7dCouplerAuthored() {
        return Optional.of(SS7D_COUPLER_AUTHORED);
    }

    /** Exact SS7D rain sensor probe position rotated to {@code facing} ({@code SS7DHeadEntity.rainProbe}). */
    public static Vec ss7dRainProbe(Face facing) {
        return HeadLayoutMath.rotatePoint(SS7D_RAIN_PROBE_NORTH, facing);
    }

    /**
     * Exact verbatim {@code LocoBlockInteract.ForSS7DHeadBlock.pickControl} raycast testing both
     * the SS7D Janney coupler ({@link #TAG_COUPLER_HEAD}, default open knuckle {@code 1.0f}) and all 3
     * number plates ({@link #TAG_NUMBER_PLATE}).
     */
    public static Optional<RayHit> pickSs7dHead(Face facing, boolean sidePlates, Vec localFrom, Vec localTo) {
        return pickSs7dHead(SS7D_HEAD_AUTHORED, SS7D_COUPLER_AUTHORED, facing, sidePlates, 1.0f, localFrom, localTo);
    }

    /** {@link Point3} convenience overload of {@link #pickSs7dHead(Face, boolean, Vec, Vec)}. */
    public static Optional<RayHit> pickSs7dHead(Face facing, boolean sidePlates, Point3 localFrom, Point3 localTo) {
        return pickSs7dHead(SS7D_HEAD_AUTHORED, SS7D_COUPLER_AUTHORED, facing, sidePlates, 1.0f,
                HeadLayoutMath.toVec(localFrom), HeadLayoutMath.toVec(localTo));
    }

    /** Overload allowing explicit knuckle opening progress ({@code 0..1}) on the SS7D head coupler. */
    public static Optional<RayHit> pickSs7dHead(
            Face facing, boolean sidePlates, float knuckleOpenProgress, Vec localFrom, Vec localTo) {
        return pickSs7dHead(
                SS7D_HEAD_AUTHORED, SS7D_COUPLER_AUTHORED, facing, sidePlates, knuckleOpenProgress, localFrom, localTo);
    }

    /** Explicit-data overload of {@link #pickSs7dHead} for deterministic unit testing. */
    public static Optional<RayHit> pickSs7dHead(
            Ss7dHeadAuthored head,
            Ss7dCouplerAuthored coupler,
            Face facing,
            boolean sidePlates,
            float knuckleOpenProgress,
            Vec localFrom,
            Vec localTo) {
        Objects.requireNonNull(localFrom, "localFrom");
        Objects.requireNonNull(localTo, "localTo");
        if (!Float.isFinite(knuckleOpenProgress) || !isFinite(localFrom) || !isFinite(localTo)) {
            return Optional.empty();
        }
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        Vec northFrom = HeadLayoutMath.toNorthLocal(localFrom, f);
        Vec northTo = HeadLayoutMath.toNorthLocal(localTo, f);

        TriangleHit best = null;
        double bestDistSq = Double.POSITIVE_INFINITY;

        if (coupler != null) {
            TriangleHit hook = clipSs7dCouplerMoving(coupler, knuckleOpenProgress, northFrom, northTo);
            if (hook != null && TAG_COUPLER_HEAD.equals(hook.tag())) {
                best = hook;
                bestDistSq = hook.point().subtract(northFrom).lengthSquared();
            }
        }

        if (head != null) {
            for (NumberPlateSpec plate : head.plates()) {
                Optional<Vec> plateHit = plate.intersect(northFrom, northTo, plate.surface(sidePlates));
                if (plateHit.isEmpty()) {
                    continue;
                }
                Vec pt = plateHit.get();
                double distSq = pt.subtract(northFrom).lengthSquared();
                if (best == null || distSq < bestDistSq) {
                    best = new TriangleHit(pt, plate.normal(), TAG_NUMBER_PLATE, 0.0);
                    bestDistSq = distSq;
                }
            }
        }

        if (best == null) {
            return Optional.empty();
        }
        return Optional.of(toBlockLocalHit(best, f, localFrom));
    }

    /** Convenience test returning {@code true} if the block-local ray intersects any SS7D number plate. */
    public static boolean hitSs7dPlate(Face facing, boolean sidePlates, Vec localFrom, Vec localTo) {
        Objects.requireNonNull(localFrom, "localFrom");
        Objects.requireNonNull(localTo, "localTo");
        if (!isFinite(localFrom) || !isFinite(localTo)) {
            return false;
        }
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        Vec northFrom = HeadLayoutMath.toNorthLocal(localFrom, f);
        Vec northTo = HeadLayoutMath.toNorthLocal(localTo, f);
        for (NumberPlateSpec plate : SS7D_HEAD_AUTHORED.plates()) {
            if (plate.intersect(northFrom, northTo, plate.surface(sidePlates)).isPresent()) {
                return true;
            }
        }
        return false;
    }

    // =========================================================================
    // 5. Carriage25G End-Face Picking (Door / Coupler / Adapter / Wall)
    // =========================================================================

    /**
     * Exact verbatim {@code Carriage25GEndFaceBlock.pickControl} raycast distinguishing the hinged
     * outward end door ({@link #TAG_DOOR}), floor/Janney coupler/optional rescue adapter
     * ({@link #TAG_COUPLER_HEAD}), and end wall flanks ({@link #TAG_WALL}).
     */
    public static Optional<RayHit> pickCarriage25gEndFace(
            Face facing, boolean doorOpen, boolean hasAdapter, Vec localFrom, Vec localTo) {
        return pickCarriage25gEndFace(facing, doorOpen ? 1.0f : 0.0f, hasAdapter, localFrom, localTo);
    }

    /** {@link Point3} convenience overload of {@link #pickCarriage25gEndFace(Face, boolean, boolean, Vec, Vec)}. */
    public static Optional<RayHit> pickCarriage25gEndFace(
            Face facing, boolean doorOpen, boolean hasAdapter, Point3 localFrom, Point3 localTo) {
        return pickCarriage25gEndFace(facing, doorOpen ? 1.0f : 0.0f, hasAdapter,
                HeadLayoutMath.toVec(localFrom), HeadLayoutMath.toVec(localTo));
    }

    /** Continuous door-progress overload ({@code 0.0 = closed .. 1.0 = open -90 deg}) of 25G end-face picking. */
    public static Optional<RayHit> pickCarriage25gEndFace(
            Face facing, float doorProgress, boolean hasAdapter, Vec localFrom, Vec localTo) {
        Objects.requireNonNull(localFrom, "localFrom");
        Objects.requireNonNull(localTo, "localTo");
        if (!Float.isFinite(doorProgress) || !isFinite(localFrom) || !isFinite(localTo)) {
            return Optional.empty();
        }
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        Vec northFrom = HeadLayoutMath.toNorthLocal(localFrom, f);
        Vec northTo = HeadLayoutMath.toNorthLocal(localTo, f);

        TriangleHit doorHit = clipCarriage25gDoorNorth(doorProgress, northFrom, northTo);
        TriangleHit couplerHit = clipCarriage25gCouplerNorth(hasAdapter, northFrom, northTo);
        TriangleHit wallHit = clipBoxesNorth(
                List.of(CARRIAGE25G_WALL_LEFT_NORTH, CARRIAGE25G_WALL_RIGHT_NORTH), northFrom, northTo, TAG_WALL);

        TriangleHit best = null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        if (doorHit != null) {
            best = doorHit;
            bestDistSq = doorHit.point().subtract(northFrom).lengthSquared();
        }
        if (couplerHit != null) {
            double d = couplerHit.point().subtract(northFrom).lengthSquared();
            if (d < bestDistSq) {
                best = couplerHit;
                bestDistSq = d;
            }
        }
        if (wallHit != null) {
            double d = wallHit.point().subtract(northFrom).lengthSquared();
            if (d < bestDistSq) {
                best = wallHit;
            }
        }
        if (best == null) {
            return Optional.empty();
        }
        return Optional.of(toBlockLocalHit(best, f, localFrom));
    }

    /**
     * Exact verbatim {@code Carriage25GEndFaceBlock.isDoorHit}: returns {@code true} iff the door leaf
     * is struck at least as close as the coupler/floor zone.
     */
    public static boolean isCarriage25gDoorHit(
            Face facing, float doorProgress, boolean hasAdapter, Vec localFrom, Vec localTo) {
        Objects.requireNonNull(localFrom, "localFrom");
        Objects.requireNonNull(localTo, "localTo");
        if (!Float.isFinite(doorProgress) || !isFinite(localFrom) || !isFinite(localTo)) {
            return false;
        }
        Face f = HeadLayoutMath.normalizeHorizontal(facing);
        Vec northFrom = HeadLayoutMath.toNorthLocal(localFrom, f);
        Vec northTo = HeadLayoutMath.toNorthLocal(localTo, f);
        TriangleHit doorHit = clipCarriage25gDoorNorth(doorProgress, northFrom, northTo);
        if (doorHit == null) {
            return false;
        }
        TriangleHit couplerHit = clipCarriage25gCouplerNorth(hasAdapter, northFrom, northTo);
        if (couplerHit == null) {
            return true;
        }
        return doorHit.point().subtract(northFrom).lengthSquared()
                <= couplerHit.point().subtract(northFrom).lengthSquared();
    }

    // =========================================================================
    // 6. Pure-Java MiniJson Parsers (Public for Testing & Custom Reload)
    // =========================================================================

    /** Parses {@code crh2a_head_collision.json} (array of 8-number records) into north-local block-unit AABBs. */
    public static List<AABB> parseCrh2aHeadCollisionJson(String jsonText) throws IOException {
        MiniJson.Value root = MiniJson.parse(jsonText);
        if (!root.isArr()) {
            throw new IOException("Expected JSON array for crh2a_head_collision.json");
        }
        MiniJson.Arr arr = root.asArr();
        List<AABB> out = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            MiniJson.Value el = arr.get(i);
            if (!el.isArr()) {
                continue;
            }
            MiniJson.Arr entry = el.asArr();
            if (entry.size() < 8) {
                continue;
            }
            out.add(orderedBox(
                    entry.get(2).asDouble() / 16.0,
                    entry.get(3).asDouble() / 16.0,
                    entry.get(4).asDouble() / 16.0,
                    entry.get(5).asDouble() / 16.0,
                    entry.get(6).asDouble() / 16.0,
                    entry.get(7).asDouble() / 16.0));
        }
        return List.copyOf(out);
    }

    /** Parses {@code crh1a_head_geometry.json} via {@link MiniJson}. */
    public static Crh1aHeadAuthored parseCrh1aHeadGeometryJson(String jsonText) throws IOException {
        MiniJson.Obj data = MiniJson.parseObject(jsonText);
        return new Crh1aHeadAuthored(
                parseVec(data.getArr("axis")),
                parseVec(data.getArr("upper_pivot")),
                parseVec(data.getArr("upper_delta")),
                parseVec(data.getArr("lower_delta")),
                data.getFloat("upper_angle", 0.0f),
                parseTriangles(data.getArr("cover_upper")),
                parseTriangles(data.getArr("cover_lower")),
                parseTriangles(data.getArr("coupler_front")));
    }

    /** Parses {@code ss7d_head_geometry.json} via {@link MiniJson}, preserving {@code [wiper_left, wiper_right]} order. */
    public static Ss7dHeadAuthored parseSs7dHeadGeometryJson(String jsonText) throws IOException {
        MiniJson.Obj json = MiniJson.parseObject(jsonText);
        List<WiperSpec> wipers = new ArrayList<>(2);
        MiniJson.Obj wipersObj = json.getObj("wipers");
        if (wipersObj != null) {
            MiniJson.Obj left = wipersObj.getObj("wiper_left");
            MiniJson.Obj right = wipersObj.getObj("wiper_right");
            if (left != null) wipers.add(parseWiper(left));
            if (right != null) wipers.add(parseWiper(right));
        }
        List<NumberPlateSpec> plates = new ArrayList<>();
        MiniJson.Arr platesArr = json.getArr("plates");
        if (platesArr != null) {
            for (int i = 0; i < platesArr.size(); i++) {
                if (!platesArr.get(i).isObj()) {
                    continue;
                }
                MiniJson.Obj p = platesArr.getObj(i);
                plates.add(new NumberPlateSpec(
                        parseVec(p.getArr("center")),
                        parseVec(p.getArr("printed_center")),
                        parseVec(p.getArr("right")),
                        parseVec(p.getArr("normal")),
                        p.getFloat("width", 0.0f),
                        p.getFloat("height", 0.0f)));
            }
        }
        MiniJson.Arr b = json.getArr("bounds");
        AABB bounds = (b != null && b.size() >= 6)
                ? orderedBox(
                        b.get(0).asDouble(), b.get(1).asDouble(), b.get(2).asDouble(),
                        b.get(3).asDouble(), b.get(4).asDouble(), b.get(5).asDouble())
                : SS7D_DEFAULT_NORTH_BOUNDS;
        return new Ss7dHeadAuthored(wipers, plates, bounds);
    }

    /** Parses {@code ss7d_head_coupler.json} via {@link MiniJson}. */
    public static Ss7dCouplerAuthored parseSs7dHeadCouplerJson(String jsonText) throws IOException {
        MiniJson.Obj json = MiniJson.parseObject(jsonText);
        MiniJson.Arr modelAxis = json.getArr("model_axis");
        double modelAxisX = (modelAxis != null && modelAxis.size() >= 2) ? modelAxis.get(0).asDouble() : 0.5;
        double modelAxisZ = (modelAxis != null && modelAxis.size() >= 2) ? modelAxis.get(1).asDouble() : -1.1171875;
        Vec contact = json.getArr("contact") != null
                ? parseVec(json.getArr("contact"))
                : new Vec(0.5, 0.6051, -1.666616875);
        MiniJson.Arr knuckleAxis = json.getArr("knuckle_axis");
        double knuckleAxisX = (knuckleAxis != null && knuckleAxis.size() >= 2) ? knuckleAxis.get(0).asDouble() : 0.0;
        double knuckleAxisZ = (knuckleAxis != null && knuckleAxis.size() >= 2) ? knuckleAxis.get(1).asDouble() : 0.0;
        float knuckleAngle = json.getFloat("knuckle_opening_angle", 0.0f);

        MiniJson.Obj parts = json.getObj("parts");
        List<Triangle> headTris = parts != null ? parseTriangles(parts.getArr("head")) : List.of();
        List<Triangle> shaftTris = parts != null ? parseTriangles(parts.getArr("shaft")) : List.of();
        List<Triangle> knuckleTris = parts != null ? parseTriangles(parts.getArr("knuckle")) : List.of();

        MiniJson.Obj boxes = json.getObj("boxes");
        List<AABB> headBoxes = boxes != null ? parseBoxList(boxes.getArr("head")) : List.of();
        List<AABB> knuckleBoxes = boxes != null ? parseBoxList(boxes.getArr("knuckle")) : List.of();

        return new Ss7dCouplerAuthored(
                modelAxisX, modelAxisZ, contact,
                knuckleAxisX, knuckleAxisZ, knuckleAngle,
                headTris, shaftTris, knuckleTris,
                headBoxes, knuckleBoxes);
    }

    // =========================================================================
    // Internal Initialization & Math Helpers
    // =========================================================================

    private record TriangleHit(Vec point, Vec normal, String tag, double t) {}

    private static void initCrh2aHead() {
        List<AABB> north = new ArrayList<>();
        north.add(CRH2A_FLOOR_NORTH);
        String json = readClasspathText(CRH2A_HEAD_COLLISION_RESOURCE);
        if (json != null) {
            try {
                north.addAll(parseCrh2aHeadCollisionJson(json));
            } catch (IOException ignored) {
                // Keep floor box fallback in headless test environments
            }
        }
        for (Face facing : HORIZONTALS) {
            List<AABB> rotated = rotateAll(north, facing);
            CRH2A_HEAD_BOXES.put(facing, rotated);
            CRH2A_HEAD_SHAPES.put(facing, toConvexShapes(rotated));

            AABB bounds = HeadLayoutMath.rotateBox(CRH2A_HEAD_BASE_RENDER_BOUNDS_NORTH, facing);
            for (AABB box : rotated) {
                bounds = unionBox(bounds, box);
            }
            CRH2A_HEAD_RENDER_BOUNDS.put(facing, bounds);

            List<List<AABB>> floorByPart = new ArrayList<>(HeadLayoutMath.HEAD45_PARTS);
            for (int part = 0; part < HeadLayoutMath.HEAD45_PARTS; part++) {
                Cell p = HeadLayoutMath.offset45(part, Face.NORTH);
                Cell at = HeadLayoutMath.offset45(part, facing);
                AABB cellBox = new AABB(p.x(), p.y(), p.z(), p.x() + 1.0, p.y() + 1.0, p.z() + 1.0);
                AABB clipped = intersectBox(CRH2A_FLOOR_NORTH, cellBox);
                if (clipped == null) {
                    floorByPart.add(UNIT_CUBE_LIST);
                } else {
                    AABB rotatedCell = HeadLayoutMath.rotateBox(clipped, facing);
                    floorByPart.add(List.of(translateBox(rotatedCell, -at.x(), 0.0, -at.z())));
                }
            }
            CRH2A_FLOOR_BOXES.put(facing, List.copyOf(floorByPart));
        }
    }

    private static void initCrh2aEndFace() {
        // Exact EmuCollision.ForCRH2EndFaceBlock.playerBoxes() 10 boxes leaving [0,1]x[1,3] gangway open
        List<AABB> north = List.of(
                new AABB(-19.0 / 16.0, 13.0 / 16.0, -1.0 / 16.0, 0.0, 3.5, 0.0),
                new AABB(1.0, 13.0 / 16.0, -1.0 / 16.0, 35.0 / 16.0, 3.5, 0.0),
                new AABB(0.0, 3.0, -1.0 / 16.0, 1.0, 3.5, 0.0),
                new AABB(0.0, 13.0 / 16.0, -1.0 / 16.0, 1.0, 1.0, 0.0),
                new AABB(-2.0 / 16.0, 14.0 / 16.0, -5.0 / 16.0, 0.0, 51.0 / 16.0, -1.0 / 16.0),
                new AABB(1.0, 14.0 / 16.0, -5.0 / 16.0, 18.0 / 16.0, 51.0 / 16.0, -1.0 / 16.0),
                new AABB(0.0, 3.0, -5.0 / 16.0, 1.0, 51.0 / 16.0, -1.0 / 16.0),
                new AABB(0.0, 14.0 / 16.0, -5.0 / 16.0, 1.0, 1.0, -1.0 / 16.0),
                new AABB(-19.0 / 16.0, -0.0875, -1.0 / 16.0, -1.0, 1.0, 2.0),
                new AABB(2.0, -0.0875, -1.0 / 16.0, 35.0 / 16.0, 1.0, 2.0));
        populateShellMaps(north, CRH2A_ENDFACE_BOXES, CRH2A_ENDFACE_SHAPES);
    }

    private static void initCrh1aHead() {
        // Exact EmuCollision.ForCRH1HeadGeometry.initialize() 4 coarse shell slabs
        List<AABB> north = List.of(
                new AABB(-1.14, 1.0, -1.5, -0.93, 3.2, 1.0),
                new AABB(1.93, 1.0, -1.5, 2.14, 3.2, 1.0),
                new AABB(-1.05, 3.2, -1.65, 2.05, 3.75, 1.0),
                new AABB(-0.8, 1.0, -2.15, 1.8, 2.6, -2.0));
        populateShellMaps(north, CRH1A_HEAD_BOXES, CRH1A_HEAD_SHAPES);
    }

    private static void initCrh1aEndFace() {
        // Exact CRH1EndFaceGeometry.boxes() 8 body-local slabs leaving the gangway open
        List<AABB> north = List.of(
                new AABB(-18.6 / 16.0, 1.0, -1.0 / 16.0, 0.0, 60.0 / 16.0, 0.0),
                new AABB(1.0, 1.0, -1.0 / 16.0, 34.6 / 16.0, 60.0 / 16.0, 0.0),
                new AABB(0.0, 3.0, -1.0 / 16.0, 1.0, 60.0 / 16.0, 0.0),
                new AABB(-2.0 / 16.0, 1.0, -8.0 / 16.0, 1.0 / 16.0, 51.0 / 16.0, -1.0 / 16.0),
                new AABB(15.0 / 16.0, 1.0, -8.0 / 16.0, 18.0 / 16.0, 51.0 / 16.0, -1.0 / 16.0),
                new AABB(1.0 / 16.0, 49.0 / 16.0, -8.0 / 16.0, 15.0 / 16.0, 51.0 / 16.0, -1.0 / 16.0),
                new AABB(0.0, 14.0 / 16.0, -8.0 / 16.0, 1.0, 1.0, 0.0),
                new AABB(-16.6 / 16.0, 0.0, 0.0, -1.0, 1.0, 1.0),
                new AABB(2.0, 0.0, 0.0, 32.6 / 16.0, 1.0, 1.0));
        populateShellMaps(north, CRH1A_ENDFACE_BOXES, CRH1A_ENDFACE_SHAPES);
    }

    private static void initSs7dHead() {
        // Exact LocoCollision.ForSS7DHeadGeometry.initialize() 7 shell slabs
        List<AABB> north = List.of(
                new AABB(-1.0625, 1.0, -0.625, -0.9375, 3.5, 1.0),
                new AABB(1.9375, 1.0, -0.625, 2.0625, 3.5, 1.0),
                new AABB(-0.95, 0.75, -1.19, 1.95, 1.76, -1.0),
                new AABB(-0.65, 1.76, -1.11, 1.65, 2.25, -0.90),
                new AABB(-0.65, 2.25, -0.94, 1.65, 2.68, -0.73),
                new AABB(-0.65, 2.68, -0.77, 1.65, 3.17, -0.56),
                new AABB(-1.06, 3.55, -0.40, 2.06, 3.78, 1.0));
        populateShellMaps(north, SS7D_HEAD_BOXES, SS7D_HEAD_SHAPES);
    }

    private static void initCarriage25gEndFace() {
        // Exact Carriage25GEndFaceBlock.buildPlayerBoxes(doorOpen, ac)
        populateShellMaps(buildCarriage25gNorthBoxes(false, true), C25G_CLOSED_AC_BOXES, C25G_CLOSED_AC_SHAPES);
        populateShellMaps(buildCarriage25gNorthBoxes(true, true), C25G_OPEN_AC_BOXES, C25G_OPEN_AC_SHAPES);
        populateShellMaps(buildCarriage25gNorthBoxes(false, false), C25G_CLOSED_NO_AC_BOXES, C25G_CLOSED_NO_AC_SHAPES);
        populateShellMaps(buildCarriage25gNorthBoxes(true, false), C25G_OPEN_NO_AC_BOXES, C25G_OPEN_NO_AC_SHAPES);
    }

    private static List<AABB> buildCarriage25gNorthBoxes(boolean doorOpen, boolean ac) {
        List<AABB> north = new ArrayList<>(8);
        north.add(new AABB(-1.0525, 0.60, -0.055, 0.05, 3.685, 0.072));
        north.add(new AABB(0.95, 0.60, -0.055, 2.0525, 3.685, 0.072));
        north.add(new AABB(0.05, 3.0, -0.38, 0.95, 3.685, 0.072));
        north.add(new AABB(-0.14, 0.96, -0.375, 0.05, 3.0, -0.05));
        north.add(new AABB(0.95, 1.0, -0.375, 1.14, 3.0, -0.05));
        north.add(new AABB(-0.0625, 0.6875, -0.545, 1.0625, 1.0, 0.0));
        if (!ac) {
            north.add(new AABB(-0.865, 3.685, -0.055, 1.865, 4.135, 0.0));
        }
        if (!doorOpen) {
            north.add(CARRIAGE25G_DOOR_LEAF_NORTH);
        }
        return List.copyOf(north);
    }

    private static void populateShellMaps(
            List<AABB> northBoxes,
            Map<Face, List<AABB>> boxMap,
            Map<Face, List<ConvexShape>> shapeMap) {
        for (Face facing : HORIZONTALS) {
            List<AABB> rotated = rotateAll(northBoxes, facing);
            boxMap.put(facing, rotated);
            shapeMap.put(facing, toConvexShapes(rotated));
        }
    }

    private static List<AABB> rotateAll(List<AABB> northBoxes, Face facing) {
        List<AABB> rotated = new ArrayList<>(northBoxes.size());
        for (AABB box : northBoxes) {
            rotated.add(HeadLayoutMath.rotateBox(box, facing));
        }
        return List.copyOf(rotated);
    }

    private static List<ConvexShape> toConvexShapes(List<AABB> boxes) {
        List<ConvexShape> shapes = new ArrayList<>(boxes.size());
        for (AABB box : boxes) {
            shapes.add(ConvexShape.OrientedBox.fromAabb(box));
        }
        return List.copyOf(shapes);
    }

    private static Crh1aHeadAuthored loadCrh1aAuthored() {
        String json = readClasspathText(CRH1A_HEAD_GEOMETRY_RESOURCE);
        if (json == null) {
            return null;
        }
        try {
            return parseCrh1aHeadGeometryJson(json);
        } catch (IOException ignored) {
            return null;
        }
    }

    private static Ss7dHeadAuthored loadSs7dHeadAuthored() {
        String json = readClasspathText(SS7D_HEAD_GEOMETRY_RESOURCE);
        if (json != null) {
            try {
                return parseSs7dHeadGeometryJson(json);
            } catch (IOException ignored) {
                // Fall back to exact authored SS7D metadata in headless test environments
            }
        }
        // Fallback matching ss7d_head_geometry.json 1:1 when pack resources are not mounted on :core test classpath
        List<WiperSpec> defaultWipers = List.of(
                new WiperSpec(
                        new Vec(-0.0625, 3.051684375, -0.5908862500000001),
                        new Vec(0.0, 0.4848096202463371, -0.8746197071393957),
                        72.88473701361251f),
                new WiperSpec(
                        new Vec(1.0625000000000002, 3.051684375, -0.5908862500000001),
                        new Vec(0.0, 0.4848096202463371, -0.8746197071393957),
                        -72.8847370136125f));
        List<NumberPlateSpec> defaultPlates = List.of(
                new NumberPlateSpec(
                        new Vec(2.09575, 1.875, -0.15625),
                        new Vec(2.0645, 1.875, -0.15625),
                        new Vec(0.0, 0.0, -1.0),
                        new Vec(1.0, 0.0, 0.0),
                        0.5625f, 0.1640625f),
                new NumberPlateSpec(
                        new Vec(-1.09575, 1.875, -0.15625),
                        new Vec(-1.0645, 1.875, -0.15625),
                        new Vec(0.0, 0.0, 1.0),
                        new Vec(-1.0, 0.0, 0.0),
                        0.5625f, 0.1640625f),
                new NumberPlateSpec(
                        new Vec(0.5, 0.875, -1.1895),
                        new Vec(0.5, 0.875, -1.1895),
                        new Vec(-1.0, 0.0, 0.0),
                        new Vec(0.0, 0.0, -1.0),
                        0.75f, 0.21875f));
        return new Ss7dHeadAuthored(defaultWipers, defaultPlates, SS7D_DEFAULT_NORTH_BOUNDS);
    }

    private static Ss7dCouplerAuthored loadSs7dCouplerAuthored() {
        String json = readClasspathText(SS7D_HEAD_COUPLER_RESOURCE);
        if (json != null) {
            try {
                return parseSs7dHeadCouplerJson(json);
            } catch (IOException ignored) {
                // Fall back to exact authored SS7D coupler boxes in headless test environments
            }
        }
        return new Ss7dCouplerAuthored(
                0.5, -1.1171875,
                new Vec(0.5, 0.6051, -1.666616875),
                0.5, -1.5073343750000003,
                -55.0f,
                List.of(), List.of(), List.of(),
                List.of(new AABB(0.303134375, 0.48583062500000007, -1.709569375,
                        0.677179375, 0.722069375, -1.0581231249999998)),
                List.of(new AABB(0.46420625, 0.5082018750000001, -1.738204375,
                        0.63601625, 0.6925393750000001, -1.5055449999999997)));
    }

    private static String readClasspathText(String resourcePath) {
        try (InputStream direct = PackHeadGeometryCatalog.class.getResourceAsStream(resourcePath)) {
            if (direct != null) {
                return new String(direct.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException ignored) {
            return null;
        }
        ClassLoader ctx = Thread.currentThread().getContextClassLoader();
        if (ctx != null) {
            String trimmed = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
            try (InputStream fallback = ctx.getResourceAsStream(trimmed)) {
                if (fallback != null) {
                    return new String(fallback.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (IOException ignored) {
                return null;
            }
        }
        return null;
    }

    // ---- Raycasting internals ----

    private static TriangleHit clipSs7dCouplerMoving(
            Ss7dCouplerAuthored coupler, float knuckleOpenProgress, Vec northFrom, Vec northTo) {
        double angle = Math.toRadians(coupler.knuckleOpeningAngle()
                * MathClamp.clamp(knuckleOpenProgress, 0.0f, 1.0f));
        boolean hasMesh = !coupler.headTriangles().isEmpty()
                || !coupler.shaftTriangles().isEmpty()
                || !coupler.knuckleTriangles().isEmpty();
        if (hasMesh) {
            TriangleHit head = clipTriangles(
                    coupler.headTriangles(), northFrom, northTo, UnaryOperator.identity(), TAG_COUPLER_HEAD, true);
            TriangleHit shaft = clipTriangles(
                    coupler.shaftTriangles(), northFrom, northTo, UnaryOperator.identity(), "shaft", true);
            Vec kFrom = rotatePointAroundY(northFrom, coupler.knuckleAxisX(), coupler.knuckleAxisZ(), -angle);
            Vec kTo = rotatePointAroundY(northTo, coupler.knuckleAxisX(), coupler.knuckleAxisZ(), -angle);
            TriangleHit rawKnuckle = clipTriangles(
                    coupler.knuckleTriangles(), kFrom, kTo, UnaryOperator.identity(), TAG_COUPLER_HEAD, true);
            TriangleHit knuckle = rawKnuckle == null ? null : new TriangleHit(
                    rotatePointAroundY(rawKnuckle.point(), coupler.knuckleAxisX(), coupler.knuckleAxisZ(), angle),
                    rotateVectorAroundY(rawKnuckle.normal(), angle),
                    TAG_COUPLER_HEAD,
                    rawKnuckle.t());
            return nearerByT(nearerByT(head, shaft), knuckle);
        }
        // Headless fallback when triangle JSON is not mounted on :core test classpath
        TriangleHit headBox = clipBoxesNorth(coupler.headBoxes(), northFrom, northTo, TAG_COUPLER_HEAD);
        Vec kFrom = rotatePointAroundY(northFrom, coupler.knuckleAxisX(), coupler.knuckleAxisZ(), -angle);
        Vec kTo = rotatePointAroundY(northTo, coupler.knuckleAxisX(), coupler.knuckleAxisZ(), -angle);
        TriangleHit rawKnuckleBox = clipBoxesNorth(coupler.knuckleBoxes(), kFrom, kTo, TAG_COUPLER_HEAD);
        TriangleHit knuckleBox = rawKnuckleBox == null ? null : new TriangleHit(
                rotatePointAroundY(rawKnuckleBox.point(), coupler.knuckleAxisX(), coupler.knuckleAxisZ(), angle),
                rotateVectorAroundY(rawKnuckleBox.normal(), angle),
                TAG_COUPLER_HEAD,
                rawKnuckleBox.t());
        return nearerByT(headBox, knuckleBox);
    }

    private static TriangleHit clipCarriage25gDoorNorth(float doorProgress, Vec northFrom, Vec northTo) {
        double rad = Math.toRadians(CARRIAGE25G_DOOR_OPEN_ANGLE * MathClamp.clamp(doorProgress, 0.0f, 1.0f));
        Vec doorFrom = rotatePointAroundY(northFrom, CARRIAGE25G_DOOR_HINGE_X, CARRIAGE25G_DOOR_HINGE_Z, -rad);
        Vec doorTo = rotatePointAroundY(northTo, CARRIAGE25G_DOOR_HINGE_X, CARRIAGE25G_DOOR_HINGE_Z, -rad);
        TriangleHit hit = clipSingleBox(CARRIAGE25G_DOOR_LEAF_NORTH, doorFrom, doorTo, TAG_DOOR);
        if (hit == null) {
            return null;
        }
        return new TriangleHit(
                rotatePointAroundY(hit.point(), CARRIAGE25G_DOOR_HINGE_X, CARRIAGE25G_DOOR_HINGE_Z, rad),
                rotateVectorAroundY(hit.normal(), rad),
                TAG_DOOR,
                hit.t());
    }

    private static TriangleHit clipCarriage25gCouplerNorth(boolean hasAdapter, Vec northFrom, Vec northTo) {
        List<AABB> boxes = hasAdapter
                ? List.of(CARRIAGE25G_FLOOR_BOX_NORTH, CARRIAGE25G_COUPLER_BOX_NORTH, CARRIAGE25G_ADAPTER_BOX_NORTH)
                : List.of(CARRIAGE25G_FLOOR_BOX_NORTH, CARRIAGE25G_COUPLER_BOX_NORTH);
        return clipBoxesNorth(boxes, northFrom, northTo, TAG_COUPLER_HEAD);
    }

    /** Two-sided Moller-Trumbore finite-segment raycast matching {@code CRH1HeadGeometry} and {@code CouplerGeometry}. */
    private static TriangleHit clipTriangles(
            List<Triangle> triangles,
            Vec from,
            Vec to,
            UnaryOperator<Vec> transform,
            String tag,
            boolean clampEndpoints) {
        Vec ray = to.subtract(from);
        TriangleHit best = null;
        double bestT = Double.POSITIVE_INFINITY;
        double tMin = clampEndpoints ? -EPSILON : 0.0;
        double tMax = clampEndpoints ? 1.0 + EPSILON : 1.0;

        for (Triangle tri : triangles) {
            Vec a = transform.apply(tri.a());
            Vec b = transform.apply(tri.b());
            Vec c = transform.apply(tri.c());
            Vec e1 = b.subtract(a);
            Vec e2 = c.subtract(a);
            Vec p = ray.cross(e2);
            double det = e1.dot(p);
            if (!(Math.abs(det) >= EPSILON)) {
                continue;
            }
            double inv = 1.0 / det;
            Vec origin = from.subtract(a);
            double u = origin.dot(p) * inv;
            if (!(u >= -EPSILON && u <= 1.0 + EPSILON)) {
                continue;
            }
            Vec q = origin.cross(e1);
            double v = ray.dot(q) * inv;
            if (!(v >= -EPSILON && u + v <= 1.0 + EPSILON)) {
                continue;
            }
            double t = e2.dot(q) * inv;
            if (!(t >= tMin && t <= tMax && t < bestT)) {
                continue;
            }
            double clampedT = clampEndpoints ? MathClamp.clamp(t, 0.0, 1.0) : t;
            Vec normal = e1.cross(e2);
            if (normal.dot(ray) > 0.0) {
                normal = normal.scale(-1.0);
            }
            bestT = clampedT;
            best = new TriangleHit(from.add(ray.scale(clampedT)), normal, tag, clampedT);
        }
        return best;
    }

    private static TriangleHit clipBoxesNorth(List<AABB> boxes, Vec from, Vec to, String tag) {
        TriangleHit best = null;
        for (AABB box : boxes) {
            TriangleHit hit = clipSingleBox(box, from, to, tag);
            if (hit != null && (best == null || hit.t() < best.t())) {
                best = hit;
            }
        }
        return best;
    }

    /** Exact Kay-Kajiya slab ray-segment intersection against an axis-aligned box. */
    private static TriangleHit clipSingleBox(AABB box, Vec from, Vec to, String tag) {
        double dx = to.x() - from.x();
        double dy = to.y() - from.y();
        double dz = to.z() - from.z();

        if (from.x() > box.minX() && from.x() < box.maxX()
                && from.y() > box.minY() && from.y() < box.maxY()
                && from.z() > box.minZ() && from.z() < box.maxZ()) {
            Vec n = normalizeOrDefault(new Vec(-dx, -dy, -dz), new Vec(0.0, 1.0, 0.0));
            return new TriangleHit(from, n, tag, 0.0);
        }

        double tEnter = Double.NEGATIVE_INFINITY;
        double tExit = 1.0;
        int hitAxis = -1;
        double hitSign = 0.0;

        for (int axis = 0; axis < 3; axis++) {
            double f = axis == 0 ? from.x() : (axis == 1 ? from.y() : from.z());
            double d = axis == 0 ? dx : (axis == 1 ? dy : dz);
            double min = axis == 0 ? box.minX() : (axis == 1 ? box.minY() : box.minZ());
            double max = axis == 0 ? box.maxX() : (axis == 1 ? box.maxY() : box.maxZ());
            if (Math.abs(d) < 1.0e-12) {
                if (f < min || f > max) {
                    return null;
                }
            } else {
                double inv = 1.0 / d;
                double t1 = (min - f) * inv;
                double t2 = (max - f) * inv;
                double sign = -1.0;
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                    sign = 1.0;
                }
                if (t1 > tEnter) {
                    tEnter = t1;
                    hitAxis = axis;
                    hitSign = sign;
                }
                if (t2 < tExit) {
                    tExit = t2;
                }
                if (tEnter > tExit) {
                    return null;
                }
            }
        }
        if (hitAxis < 0 || !(tEnter >= 0.0 && tEnter <= tExit && tExit > 0.0)) {
            return null;
        }
        Vec hitPoint = new Vec(from.x() + dx * tEnter, from.y() + dy * tEnter, from.z() + dz * tEnter);
        Vec hitNormal = switch (hitAxis) {
            case 0 -> new Vec(hitSign, 0.0, 0.0);
            case 1 -> new Vec(0.0, hitSign, 0.0);
            default -> new Vec(0.0, 0.0, hitSign);
        };
        return new TriangleHit(hitPoint, hitNormal, tag, tEnter);
    }

    private static boolean isFinite(Vec v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static RayHit toBlockLocalHit(TriangleHit northHit, Face facing, Vec localFrom) {
        Vec localPoint = HeadLayoutMath.rotatePoint(northHit.point(), facing);
        Vec localNormal = normalizeOrDefault(
                HeadLayoutMath.rotateVector(northHit.normal(), facing),
                new Vec(0.0, 1.0, 0.0));
        double distSq = localPoint.subtract(localFrom).lengthSquared();
        return new RayHit(localPoint, localNormal, northHit.tag(), distSq);
    }

    private static TriangleHit nearerByDistSq(Vec origin, TriangleHit a, TriangleHit b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.point().subtract(origin).lengthSquared() <= b.point().subtract(origin).lengthSquared() ? a : b;
    }

    private static TriangleHit nearerByT(TriangleHit a, TriangleHit b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.t() <= b.t() ? a : b;
    }

    /** Right-handed +Y rotation around {@code (cx, cz)} matching {@code CouplerGeometry} &amp; {@code Carriage25GEndFaceBlock}. */
    private static Vec rotatePointAroundY(Vec p, double cx, double cz, double radians) {
        double dx = p.x() - cx;
        double dz = p.z() - cz;
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        return new Vec(cx + dx * cos + dz * sin, p.y(), cz - dx * sin + dz * cos);
    }

    private static Vec rotateVectorAroundY(Vec v, double radians) {
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        return new Vec(v.x() * cos + v.z() * sin, v.y(), -v.x() * sin + v.z() * cos);
    }

    private static Vec normalizeOrDefault(Vec v, Vec fallback) {
        double lenSq = v.lengthSquared();
        if (lenSq < EPSILON * EPSILON) {
            return fallback;
        }
        return v.scale(1.0 / Math.sqrt(lenSq));
    }

    // ---- JSON helpers ----

    private static WiperSpec parseWiper(MiniJson.Obj obj) throws IOException {
        return new WiperSpec(
                parseVec(obj.getArr("pivot")),
                parseVec(obj.getArr("axis")),
                obj.getFloat("sweep_degrees", 0.0f));
    }

    private static Vec parseVec(MiniJson.Arr arr) throws IOException {
        if (arr == null || arr.size() < 3) {
            throw new IOException("Expected 3-element JSON vector");
        }
        return new Vec(arr.get(0).asDouble(), arr.get(1).asDouble(), arr.get(2).asDouble());
    }

    private static List<Triangle> parseTriangles(MiniJson.Arr arr) throws IOException {
        if (arr == null || arr.size() == 0) {
            return List.of();
        }
        List<Triangle> out = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            MiniJson.Value el = arr.get(i);
            if (!el.isArr()) {
                continue;
            }
            MiniJson.Arr t = el.asArr();
            if (t.size() < 3 || !t.get(0).isArr() || !t.get(1).isArr() || !t.get(2).isArr()) {
                continue;
            }
            out.add(new Triangle(
                    parseVec(t.get(0).asArr()),
                    parseVec(t.get(1).asArr()),
                    parseVec(t.get(2).asArr())));
        }
        return List.copyOf(out);
    }

    private static List<AABB> parseBoxList(MiniJson.Arr arr) {
        if (arr == null || arr.size() == 0) {
            return List.of();
        }
        List<AABB> out = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            MiniJson.Value el = arr.get(i);
            if (!el.isArr()) {
                continue;
            }
            MiniJson.Arr b = el.asArr();
            if (b.size() < 6) {
                continue;
            }
            out.add(orderedBox(
                    b.get(0).asDouble(), b.get(1).asDouble(), b.get(2).asDouble(),
                    b.get(3).asDouble(), b.get(4).asDouble(), b.get(5).asDouble()));
        }
        return List.copyOf(out);
    }

    // ---- AABB utilities ----

    private static AABB orderedBox(double x0, double y0, double z0, double x1, double y1, double z1) {
        return new AABB(
                Math.min(x0, x1), Math.min(y0, y1), Math.min(z0, z1),
                Math.max(x0, x1), Math.max(y0, y1), Math.max(z0, z1));
    }

    private static AABB unionBox(AABB a, AABB b) {
        return new AABB(
                Math.min(a.minX(), b.minX()), Math.min(a.minY(), b.minY()), Math.min(a.minZ(), b.minZ()),
                Math.max(a.maxX(), b.maxX()), Math.max(a.maxY(), b.maxY()), Math.max(a.maxZ(), b.maxZ()));
    }

    private static AABB intersectBox(AABB a, AABB b) {
        double minX = Math.max(a.minX(), b.minX());
        double minY = Math.max(a.minY(), b.minY());
        double minZ = Math.max(a.minZ(), b.minZ());
        double maxX = Math.min(a.maxX(), b.maxX());
        double maxY = Math.min(a.maxY(), b.maxY());
        double maxZ = Math.min(a.maxZ(), b.maxZ());
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            return null;
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static AABB translateBox(AABB b, double dx, double dy, double dz) {
        return new AABB(b.minX() + dx, b.minY() + dy, b.minZ() + dz, b.maxX() + dx, b.maxY() + dy, b.maxZ() + dz);
    }

    private static AABB inflateBox(AABB b, double margin) {
        return new AABB(
                b.minX() - margin, b.minY() - margin, b.minZ() - margin,
                b.maxX() + margin, b.maxY() + margin, b.maxZ() + margin);
    }
}
