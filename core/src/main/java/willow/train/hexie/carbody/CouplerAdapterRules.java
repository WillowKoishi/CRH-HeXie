package willow.train.hexie.carbody;

import willow.train.hexie.base.picking.PickSubPart;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.util.MiniJson;

/**
 * Pure-Java 17 coupler adapter compatibility, mount/unmount policy, triangle-accurate cover-vs-head
 * surface classification, and interaction routing rules.
 *
 * <p>Verbatim port of {@code CouplerBlockInteract}, {@code CouplerInteraction}, {@code CouplerAdapterItem},
 * {@code RescueCouplerItem}, {@code RescueCouplerState}, {@code CouplerGeometry}, and
 * {@code CouplerAdapterGeometry} from {@code H:\hexie}, aligned with V3 Supervisor directives:
 * <ul>
 *   <li><b>Canonical Coupler ID (Dir #4):</b> {@link #KNUCKLE_MODEL} = {@code "hexie:knuckle"}, with read-only
 *       legacy alias {@link #LEGACY_KNUCKLE_MODEL} ({@code "railways:knuckle"}) normalized via
 *       {@link #canonicalizeModelId(String)}.</li>
 *   <li><b>Reversible Rescue Adapter (P1-19):</b> {@link #RESCUE_COUPLER_ID} mounts cleanly on BOTH
 *       {@link #AUTO_MODEL} ({@code "hexie:crh2_auto"}) AND {@link #KNUCKLE_MODEL} ({@code "hexie:knuckle"},
 *       including standalone Janney couplers and 25G end-faces).</li>
 *   <li><b>Unconditional Creative Unmount Refund (Dir #6):</b> Verbatim to {@code CouplerBlockInteract.java:62-68},
 *       removing a mounted adapter ALWAYS returns the removed adapter item even in Creative mode
 *       ({@link UnmountOutcome#returnItemToPlayer()} is {@code true} unconditionally when allowed).</li>
 *   <li><b>Exact Cover-vs-Head Routing (Dir #6):</b> Surface classification via {@link #classifyHit} and
 *       decision helpers ({@link #decideCouplerAction}, {@link #decideUseItemOn}, {@link #decideUseWithoutItem},
 *       {@link #decideAdapterItemUseOn}) route cover vs head hits identically to {@code CouplerBlockInteract.java}
 *       without any {@code !isShiftKeyDown} shortcut hack.</li>
 * </ul>
 */
public final class CouplerAdapterRules {

    // ---- Canonical coupler & adapter identifiers (Supervisor Dir #4) ----

    public static final String RESCUE_COUPLER_ID = "hexie:crh2a_rescue_coupler";
    public static final String AUTO_MODEL = "hexie:crh2_auto";

    /** Canonical V3 knuckle coupler model ID (Dir #4). */
    public static final String KNUCKLE_MODEL = "hexie:knuckle";

    /** Read-only legacy save/compat alias normalized to {@link #KNUCKLE_MODEL} via {@link #canonicalizeModelId(String)}. */
    public static final String LEGACY_KNUCKLE_MODEL = "railways:knuckle";

    public static final String SCHARFENBERG_MODEL = "hexie:scharfenberg";
    public static final String CRH2_SEMIAUTO_MODEL = "hexie:crh2_semiauto";
    public static final String CRH1A_SEMIPERMANENT_MODEL = "hexie:crh1a_semipermanent";

    // ---- Authored coupler geometry resources & physical dimensions ----

    public static final String CRH2A_AUTO_COUPLER_GEOMETRY_RESOURCE = "/data/hexie/crh2a_auto_coupler_geometry.json";
    public static final String GENERAL_JANNEY_COUPLER_GEOMETRY_RESOURCE = "/data/hexie/general_janney_coupler_geometry.json";
    public static final String SCHARFENBERG_COUPLER_GEOMETRY_RESOURCE = "/data/hexie/scharfenberg_coupler_geometry.json";
    public static final String RESCUE_COUPLER_GEOMETRY_RESOURCE = "/data/hexie/crh2a_rescue_coupler_geometry.json";
    public static final double RESCUE_ADAPTER_THICKNESS = 0.294705625;
    public static final double RESCUE_ADAPTER_OFFSET_X = -0.00040375;
    public static final double RESCUE_ADAPTER_OFFSET_Y = -0.1574;
    public static final double RESCUE_ADAPTER_OFFSET_Z = -0.294705625;
    public static final Point3 RESCUE_ADAPTER_OFFSET = new Point3(
            RESCUE_ADAPTER_OFFSET_X, RESCUE_ADAPTER_OFFSET_Y, RESCUE_ADAPTER_OFFSET_Z);

    // ---- Exact picking tolerances verbatim from CouplerInteraction & CouplerGeometry ----

    public static final double CLASSIFY_PROBE_OFFSET = 1e-4;
    public static final double CLASSIFY_TOLERANCE_SQ = 1e-8;
    public static final double EXTENDED_HIT_TOLERANCE_SQ = 1e-6;
    private static final double RAY_EPSILON = 1e-9;
    private static final double DIRECTION_MIN_LEN_SQ = 1e-12;

    // ---- Rejection diagnostic keys ----

    public static final String REJECT_UNKNOWN_MODEL = "hexie.coupler.reject.unknown_model";
    public static final String REJECT_DIRECT_ONLY = "hexie.coupler.reject.direct_only";
    public static final String REJECT_ADAPTERS_DISALLOWED = "hexie.coupler.reject.adapters_disallowed";
    public static final String REJECT_ASSEMBLED = "hexie.coupler.reject.assembled";
    public static final String REJECT_COVER_CLOSED = "hexie.coupler.reject.cover_closed";
    public static final String REJECT_ALREADY_MOUNTED = "hexie.coupler.reject.already_mounted";
    public static final String REJECT_UNKNOWN_ADAPTER = "hexie.coupler.reject.unknown_adapter";
    public static final String REJECT_INCOMPATIBLE_MODEL = "hexie.coupler.reject.incompatible_model";

    /** Reversible adapter descriptor matching original {@code CouplerAdapter} endpoints &amp; offset semantics. */
    public record AdapterSpec(
            String itemId,
            String firstModel,
            String secondModel,
            double thickness,
            Point3 offset) {

        public AdapterSpec {
            if (itemId == null || itemId.isBlank()) {
                throw new IllegalArgumentException("Missing adapter item id");
            }
            itemId = itemId.trim();
            firstModel = canonicalizeModelId(firstModel);
            secondModel = canonicalizeModelId(secondModel);
            if (firstModel.isEmpty() || secondModel.isEmpty()) {
                throw new IllegalArgumentException("Missing adapter coupling model");
            }
            if (!Double.isFinite(thickness) || thickness <= 0.0) {
                throw new IllegalArgumentException("Adapter thickness must be finite and positive");
            }
            Objects.requireNonNull(offset, "offset");
            if (Math.abs(offset.z() + thickness) > RAY_EPSILON) {
                throw new IllegalArgumentException("Adapter depth differs from interface offset");
            }
        }

        /** Returns the canonical exposed model when mounted on either compatible side, or {@code null} if incompatible. */
        public String otherModel(String modelId) {
            String canonical = canonicalizeModelId(modelId);
            if (canonical.isEmpty()) return null;
            if (firstModel.equals(canonical)) return secondModel;
            if (secondModel.equals(canonical)) return firstModel;
            return null;
        }

        /** Local north remains outward; reversing a rigid adapter negates its vertical interface offset. */
        public Point3 offsetFrom(String mountedModelId) {
            String canonical = canonicalizeModelId(mountedModelId);
            if (firstModel.equals(canonical)) return offset;
            if (secondModel.equals(canonical)) return new Point3(offset.x(), -offset.y(), offset.z());
            throw new IllegalArgumentException("Adapter does not match its mounting interface: " + mountedModelId);
        }
    }

    /** Built-in CRH2A-auto / standard-knuckle reversible rescue coupler adapter specification. */
    public static final AdapterSpec RESCUE_COUPLER_SPEC = new AdapterSpec(
            RESCUE_COUPLER_ID,
            AUTO_MODEL,
            KNUCKLE_MODEL,
            RESCUE_ADAPTER_THICKNESS,
            RESCUE_ADAPTER_OFFSET);

    /** Outcome of evaluating an adapter mount request. */
    public record MountOutcome(
            boolean allowed,
            String resultingModel,
            String mountedAdapterId,
            boolean consumeHeldItem,
            String rejectKey) {

        public MountOutcome {
            resultingModel = resultingModel == null ? "" : resultingModel;
            mountedAdapterId = mountedAdapterId == null ? "" : mountedAdapterId;
            rejectKey = rejectKey == null ? "" : rejectKey;
        }
    }

    /** Outcome of evaluating an adapter unmount request. */
    public record UnmountOutcome(
            boolean allowed,
            String restoredAdapterId,
            boolean returnItemToPlayer) {

        public UnmountOutcome {
            restoredAdapterId = restoredAdapterId == null ? "" : restoredAdapterId;
        }
    }

    /** Authored triangle in north-facing block-corner coordinates. */
    public record Triangle(Vec a, Vec b, Vec c) {
        public Triangle {
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(c, "c");
        }
    }

    /** Exact sub-surface classification matching {@code CouplerGeometry} and {@code CouplerAdapterGeometry}. */
    public enum SurfacePart {
        HEAD(true),
        SHAFT(false),
        BASE(false),
        COVER_LEFT(false),
        COVER_RIGHT(false),
        KNUCKLE(true),
        ADAPTER(true);

        private final boolean headSurface;

        SurfacePart(boolean headSurface) {
            this.headSurface = headSurface;
        }

        /** True for mating head, knuckle tongue, and mounted adapter surfaces; false for covers, base, and shaft. */
        public boolean isHeadSurface() {
            return headSurface;
        }
    }

    /** Result of clipping or classifying a hit against coupler and mounted-adapter meshes. */
    public record HitClassification(
            Vec point,
            Face face,
            boolean head,
            SurfacePart part,
            int adapterIndex) {

        public HitClassification(Vec point, Face face, boolean head, SurfacePart part) {
            this(point, face, head, part, -1);
        }

        public HitClassification {
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(face, "face");
            Objects.requireNonNull(part, "part");
        }

        public boolean isAdapterHit() {
            return adapterIndex >= 0;
        }

        public PickSubPart pickPart(boolean hasCovers) {
            if (isAdapterHit()) return PickSubPart.COUPLER_ADAPTER;
            if (head) return PickSubPart.COUPLER_HEAD;
            return hasCovers ? PickSubPart.COUPLER_COVER : PickSubPart.DEFAULT;
        }

        public boolean isCoverOrBody() {
            return !head;
        }
    }

    /** Pure-Java action routed by {@link #decideCouplerAction} and its entry-point helpers. */
    public enum ActionKind {
        /** Pass through to default block/item interaction (MC PASS / PASS_TO_DEFAULT_BLOCK_INTERACTION). */
        PASS,
        /** Reject interaction with no side effect (MC FAIL). */
        FAIL,
        /** Toggle the coupler's protective nose cover {@code OPEN} property. */
        TOGGLE_COVER,
        /** Mount the held adapter onto the coupler head. */
        MOUNT_ADAPTER,
        /** Unmount the outer adapter and unconditionally return the item even in Creative. */
        UNMOUNT_ADAPTER
    }

    /** Complete pure-Java routing decision for a coupler block/item interaction. */
    public record ActionDecision(
            ActionKind kind,
            MountOutcome mountOutcome,
            UnmountOutcome unmountOutcome) {

        public static final ActionDecision PASS = new ActionDecision(ActionKind.PASS, null, null);
        public static final ActionDecision FAIL = new ActionDecision(ActionKind.FAIL, null, null);
        public static final ActionDecision TOGGLE_COVER = new ActionDecision(ActionKind.TOGGLE_COVER, null, null);

        public ActionDecision {
            Objects.requireNonNull(kind, "kind");
        }
    }

    /** Pure-Java interaction inputs matching all checks in {@code CouplerBlockInteract} and {@code CouplerAdapterItem}. */
    public record InteractionContext(
            String couplerModelId,
            boolean allowsAdapters,
            boolean hasGeometry,
            boolean hasCovers,
            boolean coverOpen,
            boolean assembled,
            String currentAdapterId,
            boolean holdingWrench,
            String heldAdapterId,
            boolean mainHandEmpty,
            boolean shiftKeyDown,
            boolean spectator,
            boolean mayBuild,
            boolean creative,
            HitClassification hit) {}

    /**
     * Pure-Java triangle mesh representation of a coupler geometry JSON ({@code /data/hexie/*_geometry.json}),
     * performing exact two-sided Moller-Trumbore ray clipping verbatim to {@code CouplerGeometry.java}.
     */
    public static final class CouplerSurfaceMesh {
        private static final Map<String, Optional<CouplerSurfaceMesh>> CACHE = new ConcurrentHashMap<>();

        private final double modelAxisX;
        private final double modelAxisZ;
        private final double coverAxisX;
        private final double coverAxisZ;
        private final Vec contact;
        private final float openingAngle;
        private final double knuckleAxisX;
        private final double knuckleAxisZ;
        private final float knuckleOpeningAngle;
        private final List<Triangle> head;
        private final List<Triangle> shaft;
        private final List<Triangle> base;
        private final List<Triangle> coverLeft;
        private final List<Triangle> coverRight;
        private final List<Triangle> knuckle;

        private CouplerSurfaceMesh(
                double modelAxisX, double modelAxisZ,
                double coverAxisX, double coverAxisZ,
                Vec contact, float openingAngle,
                double knuckleAxisX, double knuckleAxisZ, float knuckleOpeningAngle,
                List<Triangle> head, List<Triangle> shaft, List<Triangle> base,
                List<Triangle> coverLeft, List<Triangle> coverRight, List<Triangle> knuckle) {
            if (!Float.isFinite(openingAngle) || openingAngle < 0.0f) {
                throw new IllegalArgumentException("Invalid coupler cover angle: " + openingAngle);
            }
            if (!Float.isFinite(knuckleOpeningAngle)) {
                throw new IllegalArgumentException("Invalid coupler knuckle angle: " + knuckleOpeningAngle);
            }
            this.modelAxisX = modelAxisX;
            this.modelAxisZ = modelAxisZ;
            this.coverAxisX = coverAxisX;
            this.coverAxisZ = coverAxisZ;
            this.contact = Objects.requireNonNull(contact, "contact");
            this.openingAngle = openingAngle;
            this.knuckleAxisX = knuckleAxisX;
            this.knuckleAxisZ = knuckleAxisZ;
            this.knuckleOpeningAngle = knuckleOpeningAngle;
            this.head = List.copyOf(head);
            this.shaft = List.copyOf(shaft);
            this.base = List.copyOf(base);
            this.coverLeft = List.copyOf(coverLeft);
            this.coverRight = List.copyOf(coverRight);
            this.knuckle = List.copyOf(knuckle);
        }

        public static CouplerSurfaceMesh of(
                double modelAxisX, double modelAxisZ,
                double coverAxisX, double coverAxisZ,
                Vec contact, float openingAngle,
                double knuckleAxisX, double knuckleAxisZ, float knuckleOpeningAngle,
                List<Triangle> head, List<Triangle> shaft, List<Triangle> base,
                List<Triangle> coverLeft, List<Triangle> coverRight, List<Triangle> knuckle) {
            return new CouplerSurfaceMesh(
                    modelAxisX, modelAxisZ, coverAxisX, coverAxisZ, contact, openingAngle,
                    knuckleAxisX, knuckleAxisZ, knuckleOpeningAngle,
                    head == null ? List.of() : head,
                    shaft == null ? List.of() : shaft,
                    base == null ? List.of() : base,
                    coverLeft == null ? List.of() : coverLeft,
                    coverRight == null ? List.of() : coverRight,
                    knuckle == null ? List.of() : knuckle);
        }

        /** Loads and caches a coupler surface mesh from the classpath, or returns {@code null} if absent. */
        public static CouplerSurfaceMesh loadResource(String resourcePath) {
            if (resourcePath == null || resourcePath.isBlank()) {
                return null;
            }
            return CACHE.computeIfAbsent(resourcePath, path -> {
                try (InputStream stream = CouplerSurfaceMesh.class.getResourceAsStream(path)) {
                    if (stream == null) {
                        return Optional.empty();
                    }
                    String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                    return Optional.of(parseJson(json));
                } catch (IOException ignored) {
                    return Optional.empty();
                }
            }).orElse(null);
        }

        /** Parses an exported coupler geometry JSON string using {@link MiniJson}. */
        public static CouplerSurfaceMesh parseJson(String jsonText) throws IOException {
            MiniJson.Obj root = MiniJson.parseObject(jsonText);
            double[] modelAxis = readAxis(root.getArr("model_axis"), 0.5, 0.5);
            double[] coverAxis = readAxis(root.getArr("cover_axis"), modelAxis[0], modelAxis[1]);
            double[] knuckleAxis = readAxis(root.getArr("knuckle_axis"), 0.0, 0.0);
            Vec contact = readVec(root.getArr("contact"), new Vec(0.5, 0.5, 0.5));
            float openingAngle = root.getFloat("opening_angle", 0.0f);
            float knuckleOpeningAngle = root.getFloat("knuckle_opening_angle", 0.0f);
            MiniJson.Obj parts = root.getObj("parts");
            return new CouplerSurfaceMesh(
                    modelAxis[0], modelAxis[1],
                    coverAxis[0], coverAxis[1],
                    contact, openingAngle,
                    knuckleAxis[0], knuckleAxis[1], knuckleOpeningAngle,
                    readTriangles(parts, "head"),
                    readTriangles(parts, "shaft"),
                    readTriangles(parts, "base"),
                    readTriangles(parts, "cover_left"),
                    readTriangles(parts, "cover_right"),
                    readTriangles(parts, "knuckle"));
        }

        public double modelAxisX() { return modelAxisX; }
        public double modelAxisZ() { return modelAxisZ; }
        public double coverAxisX() { return coverAxisX; }
        public double coverAxisZ() { return coverAxisZ; }
        public Vec contact() { return contact; }
        public Vec armOrigin() { return new Vec(modelAxisX, contact.y(), modelAxisZ); }
        public float openingAngle() { return openingAngle; }
        public double knuckleAxisX() { return knuckleAxisX; }
        public double knuckleAxisZ() { return knuckleAxisZ; }
        public float knuckleOpeningAngle() { return knuckleOpeningAngle; }
        public boolean hasCovers() { return !coverLeft.isEmpty() || !coverRight.isEmpty(); }
        public boolean hasKnuckle() { return !knuckle.isEmpty(); }

        /** Clips a finite north-facing model-space segment against all coupler parts (head, shaft, knuckle, base, covers). */
        public HitClassification clipModel(float progress, Vec modelFrom, Vec modelTo) {
            Intersection best = nearest(
                    clipMovingInternal(progress, modelFrom, modelTo),
                    nearest(clipPart(base, modelFrom, modelTo, SurfacePart.BASE),
                            clipCoversInternal(progress, modelFrom, modelTo)));
            return toHit(best);
        }

        /** Clips against moving arm parts (head, shaft, and rotated knuckle tongue) in north-facing model space. */
        public HitClassification clipMovingModel(float progress, Vec modelFrom, Vec modelTo) {
            return toHit(clipMovingInternal(progress, modelFrom, modelTo));
        }

        /** Clips against left and right rotating covers in north-facing model space. */
        public HitClassification clipCoversModel(float progress, Vec modelFrom, Vec modelTo) {
            return toHit(clipCoversInternal(progress, modelFrom, modelTo));
        }

        /** Clips against the fixed coupler base in north-facing model space. */
        public HitClassification clipBaseModel(Vec modelFrom, Vec modelTo) {
            return toHit(clipPart(base, modelFrom, modelTo, SurfacePart.BASE));
        }

        private Intersection clipMovingInternal(float progress, Vec from, Vec to) {
            double clamped = Float.isFinite(progress) ? MathClamp.clamp((double) progress, 0.0, 1.0) : 0.0;
            double knuckleRad = Math.toRadians(knuckleOpeningAngle * clamped);
            Intersection headOrShaft = nearest(
                    clipPart(head, from, to, SurfacePart.HEAD),
                    clipPart(shaft, from, to, SurfacePart.SHAFT));
            Intersection knuckleHit = rotatedClip(
                    knuckle, knuckleAxisX, knuckleAxisZ, knuckleRad, from, to, SurfacePart.KNUCKLE);
            return nearest(headOrShaft, knuckleHit);
        }

        private Intersection clipCoversInternal(float progress, Vec from, Vec to) {
            double clamped = Float.isFinite(progress) ? MathClamp.clamp((double) progress, 0.0, 1.0) : 0.0;
            double coverRad = Math.toRadians(openingAngle * clamped);
            return nearest(
                    rotatedClip(coverLeft, coverAxisX, coverAxisZ, coverRad, from, to, SurfacePart.COVER_LEFT),
                    rotatedClip(coverRight, coverAxisX, coverAxisZ, -coverRad, from, to, SurfacePart.COVER_RIGHT));
        }

        private static Intersection rotatedClip(
                List<Triangle> triangles, double axisX, double axisZ, double angleRad,
                Vec from, Vec to, SurfacePart part) {
            if (triangles.isEmpty() || !isFiniteVec(from) || !isFiniteVec(to) || !Double.isFinite(angleRad)) {
                return null;
            }
            if (Math.abs(angleRad) < RAY_EPSILON) {
                return clipPart(triangles, from, to, part);
            }
            Intersection hit = clipPart(
                    triangles,
                    rotateAroundY(from, axisX, axisZ, -angleRad),
                    rotateAroundY(to, axisX, axisZ, -angleRad),
                    part);
            if (hit == null) {
                return null;
            }
            return new Intersection(
                    rotateAroundY(hit.point, axisX, axisZ, angleRad),
                    rotateVectorY(hit.normal, angleRad),
                    hit.t,
                    part);
        }

        /** Two-sided Moller-Trumbore constrained to the finite [from, to] segment, verbatim to {@code CouplerGeometry}. */
        private static Intersection clipPart(List<Triangle> triangles, Vec from, Vec to, SurfacePart part) {
            if (triangles.isEmpty() || !isFiniteVec(from) || !isFiniteVec(to)) {
                return null;
            }
            Vec ray = to.subtract(from);
            if (!isFiniteVec(ray)) {
                return null;
            }
            Intersection nearest = null;
            for (Triangle tri : triangles) {
                if (!isFiniteVec(tri.a()) || !isFiniteVec(tri.b()) || !isFiniteVec(tri.c())) {
                    continue;
                }
                Vec edge1 = tri.b().subtract(tri.a());
                Vec edge2 = tri.c().subtract(tri.a());
                Vec p = ray.cross(edge2);
                double det = edge1.dot(p);
                if (!(Math.abs(det) >= RAY_EPSILON) || !Double.isFinite(det)) {
                    continue;
                }
                double invDet = 1.0 / det;
                Vec origin = from.subtract(tri.a());
                double u = origin.dot(p) * invDet;
                if (!(u >= -RAY_EPSILON && u <= 1.0 + RAY_EPSILON)) {
                    continue;
                }
                Vec q = origin.cross(edge1);
                double v = ray.dot(q) * invDet;
                if (!(v >= -RAY_EPSILON && u + v <= 1.0 + RAY_EPSILON)) {
                    continue;
                }
                double t = edge2.dot(q) * invDet;
                if (!(t >= -RAY_EPSILON && t <= 1.0 + RAY_EPSILON) || (nearest != null && !(t < nearest.t))) {
                    continue;
                }
                double clampedT = MathClamp.clamp(t, 0.0, 1.0);
                Vec hitPoint = from.add(ray.scale(clampedT));
                Vec normal = edge1.cross(edge2);
                if (!isFiniteVec(hitPoint) || !isFiniteVec(normal)) {
                    continue;
                }
                if (normal.dot(ray) > 0.0) {
                    normal = normal.scale(-1.0);
                }
                nearest = new Intersection(hitPoint, normal, clampedT, part);
            }
            return nearest;
        }

        private static Intersection nearest(Intersection first, Intersection second) {
            return first == null ? second : (second == null || first.t <= second.t ? first : second);
        }

        private static HitClassification toHit(Intersection hit) {
            if (hit == null) {
                return null;
            }
            return new HitClassification(hit.point, nearestFace(hit.normal), hit.part.isHeadSurface(), hit.part, -1);
        }

        private static double[] readAxis(MiniJson.Arr arr, double defX, double defZ) {
            if (arr == null || arr.size() < 2) {
                return new double[]{defX, defZ};
            }
            return new double[]{arr.get(0).asDouble(), arr.get(1).asDouble()};
        }

        private static Vec readVec(MiniJson.Arr arr, Vec fallback) {
            if (arr == null || arr.size() < 3) {
                return fallback;
            }
            return new Vec(arr.get(0).asDouble(), arr.get(1).asDouble(), arr.get(2).asDouble());
        }

        private static List<Triangle> readTriangles(MiniJson.Obj parts, String key) {
            if (parts == null) {
                return List.of();
            }
            MiniJson.Arr arr = parts.getArr(key);
            if (arr == null || arr.size() == 0) {
                return List.of();
            }
            List<Triangle> out = new ArrayList<>(arr.size());
            for (int i = 0; i < arr.size(); i++) {
                MiniJson.Value entry = arr.get(i);
                if (!entry.isArr()) continue;
                MiniJson.Arr tri = entry.asArr();
                if (tri.size() < 3) continue;
                Vec a = readVec(tri.get(0).isArr() ? tri.get(0).asArr() : null, null);
                Vec b = readVec(tri.get(1).isArr() ? tri.get(1).asArr() : null, null);
                Vec c = readVec(tri.get(2).isArr() ? tri.get(2).asArr() : null, null);
                if (a != null && b != null && c != null) {
                    out.add(new Triangle(a, b, c));
                }
            }
            return List.copyOf(out);
        }

        private record Intersection(Vec point, Vec normal, double t, SurfacePart part) {}
    }

    private CouplerAdapterRules() {}

    // ---- Model canonicalization & compatibility helpers (Dir #4 & P1-19) ----

    /**
     * Normalizes a coupler model ID to its canonical V3 form (Supervisor Dir #4).
     *
     * <p>Maps legacy {@code "railways:knuckle"} to canonical {@code "hexie:knuckle"}; trims surrounding whitespace
     * and returns {@code ""} for {@code null} or blank inputs.
     */
    public static String canonicalizeModelId(String modelId) {
        if (modelId == null) {
            return "";
        }
        String trimmed = modelId.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (LEGACY_KNUCKLE_MODEL.equals(trimmed)) {
            return KNUCKLE_MODEL;
        }
        return trimmed;
    }

    /** True when both coupler model IDs represent the same non-empty canonical model (including legacy aliases). */
    public static boolean areModelsEquivalent(String firstModelId, String secondModelId) {
        String a = canonicalizeModelId(firstModelId);
        String b = canonicalizeModelId(secondModelId);
        return !a.isEmpty() && a.equals(b);
    }

    /** True for direct-only mating heads (Scharfenberg) that forbid adapter substitution. */
    public static boolean isDirectOnlyModel(String modelId) {
        return SCHARFENBERG_MODEL.equals(canonicalizeModelId(modelId));
    }

    /** True if {@code adapterId} refers to the built-in CRH2A rescue coupler converter. */
    public static boolean isRescueCouplerAdapter(String adapterId) {
        return adapterId != null && RESCUE_COUPLER_ID.equals(adapterId.trim());
    }

    /** Resolves a known pure-Java {@link AdapterSpec} by item ID. */
    public static Optional<AdapterSpec> resolveAdapterSpec(String adapterId) {
        if (isRescueCouplerAdapter(adapterId)) {
            return Optional.of(RESCUE_COUPLER_SPEC);
        }
        return Optional.empty();
    }

    /**
     * True when {@link #RESCUE_COUPLER_ID} can mount onto {@code couplerModelId} (either {@link #AUTO_MODEL}
     * or {@link #KNUCKLE_MODEL}, including read-only legacy {@link #LEGACY_KNUCKLE_MODEL} and 25G end-faces).
     */
    public static boolean isCompatibleWithRescueCoupler(String couplerModelId) {
        return RESCUE_COUPLER_SPEC.otherModel(couplerModelId) != null;
    }

    /** Returns the canonical exposed coupler model after applying any compatible mounted adapter. */
    public static String effectiveModel(String baseCouplerModelId, String currentAdapterId) {
        String canonicalBase = canonicalizeModelId(baseCouplerModelId);
        if (canonicalBase.isEmpty() || currentAdapterId == null || currentAdapterId.isBlank()) {
            return canonicalBase;
        }
        Optional<AdapterSpec> spec = resolveAdapterSpec(currentAdapterId);
        if (spec.isEmpty()) {
            return canonicalBase;
        }
        String converted = spec.get().otherModel(canonicalBase);
        return converted != null ? converted : canonicalBase;
    }

    /**
     * Verbatim to {@code RescueCouplerState.exposed}: true only when the rescue coupler is mounted on a
     * {@link #AUTO_MODEL} host so its knuckle tongue faces outward and can animate open/closed.
     */
    public static boolean isRescueKnuckleExposed(String baseCouplerModelId, String currentAdapterId) {
        return isRescueCouplerAdapter(currentAdapterId)
                && AUTO_MODEL.equals(canonicalizeModelId(baseCouplerModelId));
    }

    /**
     * True when mounting an adapter onto a standalone knuckle-equipped Janney coupler should close its
     * movable knuckle tongue ({@code OPEN=false}), matching {@code CouplerBlockEntityBase.updateMountedKnuckle}.
     *
     * <p>Requires {@code hasKnuckle == true} so coverless knuckle couplers whose {@code OPEN} property is a
     * gangway door (such as {@code Carriage25GEndFaceBlock}) never have their door toggled on adapter mount.
     */
    public static boolean shouldCloseJanneyKnuckleOnMount(String couplerModelId, boolean hasCovers, boolean hasKnuckle) {
        return hasKnuckle && !hasCovers && KNUCKLE_MODEL.equals(canonicalizeModelId(couplerModelId));
    }

    /**
     * True when removing the adapter from a standalone knuckle-equipped Janney coupler should reopen its
     * movable knuckle tongue ({@code OPEN=true}), matching {@code CouplerBlockEntityBase.removeOuter}.
     *
     * <p>Requires {@code hasKnuckle == true} so coverless knuckle couplers whose {@code OPEN} property is a
     * gangway door (such as {@code Carriage25GEndFaceBlock}) never have their door toggled on adapter unmount.
     */
    public static boolean shouldReopenJanneyKnuckleOnUnmount(String couplerModelId, boolean hasCovers, boolean hasKnuckle) {
        return hasKnuckle && !hasCovers && KNUCKLE_MODEL.equals(canonicalizeModelId(couplerModelId));
    }

    // ---- Mount & Unmount evaluation (P1-19, Dir #4, Dir #6) ----

    /**
     * Evaluates mounting {@code heldAdapterId} onto a coupler with {@code couplerModelId}.
     *
     * <p>Accepts BOTH {@link #AUTO_MODEL} ({@code "hexie:crh2_auto"}) and {@link #KNUCKLE_MODEL}
     * ({@code "hexie:knuckle"} or legacy {@code "railways:knuckle"}). Rejects direct-only models (Scharfenberg),
     * closed covers, already-mounted couplers, and unknown/incompatible adapters. Consumes the held item in
     * Survival ({@code !creative}) verbatim to {@code CouplerAdapterItem.java:97}.
     */
    public static MountOutcome evaluateMount(
            String couplerModelId,
            boolean coverOpen,
            String currentAdapterId,
            String heldAdapterId,
            boolean creative) {
        String baseModel = canonicalizeModelId(couplerModelId);
        if (baseModel.isEmpty()) {
            return new MountOutcome(false, "", "", false, REJECT_UNKNOWN_MODEL);
        }
        if (isDirectOnlyModel(baseModel)) {
            return new MountOutcome(false, baseModel, "", false, REJECT_DIRECT_ONLY);
        }
        String exposedModel = effectiveModel(baseModel, currentAdapterId);
        if (isDirectOnlyModel(exposedModel)) {
            return new MountOutcome(false, exposedModel, "", false, REJECT_DIRECT_ONLY);
        }
        String adapterId = heldAdapterId == null ? "" : heldAdapterId.trim();
        Optional<AdapterSpec> specOpt = resolveAdapterSpec(adapterId);
        if (specOpt.isEmpty()) {
            return new MountOutcome(false, exposedModel, "", false, REJECT_UNKNOWN_ADAPTER);
        }
        String resultingModel = specOpt.get().otherModel(exposedModel);
        if (resultingModel == null) {
            return new MountOutcome(false, exposedModel, "", false, REJECT_INCOMPATIBLE_MODEL);
        }
        return new MountOutcome(true, resultingModel, adapterId, !creative, "");
    }

    /** Extended mount evaluation enforcing block-level {@code allowsAdapters} and {@code assembled} gates. */
    public static MountOutcome evaluateMount(
            String couplerModelId,
            boolean allowsAdapters,
            boolean assembled,
            boolean coverOpen,
            String currentAdapterId,
            String heldAdapterId,
            boolean creative) {
        String baseModel = canonicalizeModelId(couplerModelId);
        if (!allowsAdapters) {
            return new MountOutcome(false, baseModel, "", false, REJECT_ADAPTERS_DISALLOWED);
        }
        if (assembled) {
            return new MountOutcome(false, baseModel, "", false, REJECT_ASSEMBLED);
        }
        return evaluateMount(baseModel, coverOpen, currentAdapterId, heldAdapterId, creative);
    }

    /**
     * Evaluates removing a mounted adapter from a coupler.
     *
     * <p><b>Supervisor Dir #6 (Turn 96-98 Override #4):</b> Verbatim to {@code CouplerBlockInteract.java:62-68},
     * removing a mounted adapter <b>unconditionally</b> returns the removed adapter item even in Creative mode
     * ({@code returnItemToPlayer == true} whenever {@code allowed == true}).
     */
    public static UnmountOutcome evaluateUnmount(String currentAdapterId, boolean creative) {
        String mounted = currentAdapterId == null ? "" : currentAdapterId.trim();
        if (mounted.isEmpty()) {
            return new UnmountOutcome(false, "", false);
        }
        return new UnmountOutcome(true, mounted, true);
    }

    /** Extended unmount evaluation rejecting assembled couplers while preserving unconditional Creative refund. */
    public static UnmountOutcome evaluateUnmount(String currentAdapterId, boolean assembled, boolean creative) {
        if (assembled) {
            return new UnmountOutcome(false, "", false);
        }
        return evaluateUnmount(currentAdapterId, creative);
    }

    // ---- Surface classification & ray clipping (verbatim to CouplerInteraction + CouplerAdapterGeometry) ----

    /** Loads the cached rescue coupler surface mesh from {@link #RESCUE_COUPLER_GEOMETRY_RESOURCE}. */
    public static CouplerSurfaceMesh loadRescueCouplerSurfaceMesh() {
        return CouplerSurfaceMesh.loadResource(RESCUE_COUPLER_GEOMETRY_RESOURCE);
    }

    /** Resolves the authored {@link CouplerSurfaceMesh} for a standalone coupler block path, or {@code null}. */
    public static CouplerSurfaceMesh surfaceMeshForBlockPath(String blockPath) {
        if (blockPath == null || blockPath.isBlank()) {
            return null;
        }
        return switch (blockPath) {
            case "crh2a_auto_coupler" -> CouplerSurfaceMesh.loadResource(CRH2A_AUTO_COUPLER_GEOMETRY_RESOURCE);
            case "general_janney_coupler", "universal_coupler" ->
                    CouplerSurfaceMesh.loadResource(GENERAL_JANNEY_COUPLER_GEOMETRY_RESOURCE);
            case "scharfenberg_coupler" -> CouplerSurfaceMesh.loadResource(SCHARFENBERG_COUPLER_GEOMETRY_RESOURCE);
            default -> null;
        };
    }

    /** Returns the canonical base coupler model ID for a standalone coupler block path. */
    public static String baseModelForBlockPath(String blockPath) {
        if (blockPath == null) {
            return KNUCKLE_MODEL;
        }
        return switch (blockPath) {
            case "crh2a_auto_coupler" -> AUTO_MODEL;
            case "scharfenberg_coupler" -> SCHARFENBERG_MODEL;
            default -> KNUCKLE_MODEL;
        };
    }

    /** Converts a block-local point {@code (point - blockOrigin)} into north-facing model space. */
    public static Vec toModel(Face facing, Vec localPoint) {
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(localPoint, "localPoint");
        return BlockRotation.rotate(localPoint, inverseFacing(facing));
    }

    /** Converts a north-facing model-space point back into block-local space. */
    public static Vec fromModel(Face facing, Vec modelPoint) {
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(modelPoint, "modelPoint");
        return BlockRotation.rotate(modelPoint, facing);
    }

    /** Rotates a hit face normal from north-facing model space into block-local orientation. */
    public static Face rotateFace(Face face, Face facing) {
        Objects.requireNonNull(face, "face");
        Objects.requireNonNull(facing, "facing");
        if (face == Face.UP || face == Face.DOWN) {
            return face;
        }
        return switch (facing) {
            case EAST -> rotateHorizontalCw(face);
            case SOUTH -> face.opposite();
            case WEST -> rotateHorizontalCcw(face);
            default -> face;
        };
    }

    /**
     * Classifies a hit point on a coupler block verbatim to {@code CouplerInteraction.classifyHit}:
     * probes a tiny {@code ±1e-4} segment along {@code hitFace} normal so a moved cover cannot fall through
     * to the head behind it, and accepts the hit only if within {@code 1e-8} squared distance.
     */
    public static HitClassification classifyHit(
            CouplerSurfaceMesh mesh,
            Face facing,
            float coverProgress,
            Vec localHitPoint,
            Face hitFace) {
        return classifyHit(mesh, null, facing, coverProgress, "", "", 0.0f, localHitPoint, hitFace);
    }

    /**
     * Classifies a hit point on a coupler block including any mounted rescue coupler adapter mesh,
     * verbatim to {@code CouplerInteraction.classifyHit}.
     */
    public static HitClassification classifyHit(
            CouplerSurfaceMesh mesh,
            Face facing,
            float coverProgress,
            String baseCouplerModelId,
            String mountedAdapterId,
            float rescueKnuckleProgress,
            Vec localHitPoint,
            Face hitFace) {
        CouplerSurfaceMesh rescueMesh = isRescueCouplerAdapter(mountedAdapterId)
                ? loadRescueCouplerSurfaceMesh() : null;
        return classifyHit(mesh, rescueMesh, facing, coverProgress,
                baseCouplerModelId, mountedAdapterId, rescueKnuckleProgress, localHitPoint, hitFace);
    }

    /** Overload accepting an explicit rescue coupler mesh (for deterministic pure-Java callers &amp; tests). */
    public static HitClassification classifyHit(
            CouplerSurfaceMesh mesh,
            CouplerSurfaceMesh rescueMesh,
            Face facing,
            float coverProgress,
            String baseCouplerModelId,
            String mountedAdapterId,
            float rescueKnuckleProgress,
            Vec localHitPoint,
            Face hitFace) {
        if (mesh == null || facing == null || !isFiniteVec(localHitPoint) || hitFace == null) {
            return null;
        }
        Vec offset = new Vec(
                hitFace.dx() * CLASSIFY_PROBE_OFFSET,
                hitFace.dy() * CLASSIFY_PROBE_OFFSET,
                hitFace.dz() * CLASSIFY_PROBE_OFFSET);
        HitClassification hit = clipLocal(
                mesh, rescueMesh, facing, coverProgress,
                baseCouplerModelId, mountedAdapterId, rescueKnuckleProgress,
                localHitPoint.add(offset), localHitPoint.subtract(offset));
        return hit != null && hit.point().subtract(localHitPoint).lengthSquared() <= CLASSIFY_TOLERANCE_SQ
                ? hit : null;
    }

    /** Classifies a hit point on a coupler block including a full multi-layer {@link CouplerCellData.AdapterRecord} stack. */
    public static HitClassification classifyHit(
            CouplerSurfaceMesh mesh,
            Face facing,
            float coverProgress,
            String baseCouplerModelId,
            CouplerCellData.AdapterRecord adapterStack,
            float rescueKnuckleProgress,
            Vec localHitPoint,
            Face hitFace) {
        if (mesh == null || facing == null || !isFiniteVec(localHitPoint) || hitFace == null) {
            return null;
        }
        Vec offset = new Vec(
                hitFace.dx() * CLASSIFY_PROBE_OFFSET,
                hitFace.dy() * CLASSIFY_PROBE_OFFSET,
                hitFace.dz() * CLASSIFY_PROBE_OFFSET);
        HitClassification hit = clipLocal(
                mesh, facing, coverProgress,
                baseCouplerModelId, adapterStack, rescueKnuckleProgress,
                localHitPoint.add(offset), localHitPoint.subtract(offset));
        return hit != null && hit.point().subtract(localHitPoint).lengthSquared() <= CLASSIFY_TOLERANCE_SQ
                ? hit : null;
    }

    /** Clips a block-local ray segment against coupler geometry and a full multi-layer adapter stack. */
    public static HitClassification clipLocal(
            CouplerSurfaceMesh mesh,
            Face facing,
            float coverProgress,
            String baseCouplerModelId,
            CouplerCellData.AdapterRecord adapterStack,
            float rescueKnuckleProgress,
            Vec localFrom,
            Vec localTo) {
        if (mesh == null || facing == null || !isFiniteVec(localFrom) || !isFiniteVec(localTo)) {
            return null;
        }
        Vec a = toModel(facing, localFrom);
        Vec b = toModel(facing, localTo);
        HitClassification best = mesh.clipModel(coverProgress, a, b);
        if (adapterStack != null) {
            HitClassification adapterHit = clipAdapterStackModel(
                    adapterStack, baseCouplerModelId, mesh.contact(), rescueKnuckleProgress, a, b);
            best = nearer(a, best, adapterHit);
        }
        if (best == null) {
            return null;
        }
        return new HitClassification(
                fromModel(facing, best.point()),
                rotateFace(best.face(), facing),
                best.head(),
                best.part(),
                best.adapterIndex());
    }

    /**
     * Exact carriage-local triangle-mesh coupler rayclip matching original {@code SnapshotCouplerModelInteraction.clip}:
     * <ul>
     *   <li>Body-mounted covers stay at cell height ({@code yShift = 0}) rotated by live {@code coverProgress}.</li>
     *   <li>Fixed base sits at {@code -floorOffset} in the unrotated block frame.</li>
     *   <li>Moving arm (head, shaft, knuckle) and full multi-layer adapter stack pivot around {@code armOrigin}
     *       at {@code -floorOffset} rotated by {@code armYawRadians} (north-local rest yaw {@code facingYaw(facing)}).</li>
     * </ul>
     */
    public static HitClassification clipRunningCarriage(
            CouplerSurfaceMesh mesh,
            Cell cell,
            Face facing,
            double floorOffset,
            float coverProgress,
            double armYawRadians,
            String baseCouplerModelId,
            CouplerCellData.AdapterRecord adapterStack,
            float rescueKnuckleProgress,
            Vec carriageFrom,
            Vec carriageTo) {
        if (mesh == null || cell == null || facing == null
                || !isFiniteVec(carriageFrom) || !isFiniteVec(carriageTo)
                || !Double.isFinite(floorOffset) || !Double.isFinite(armYawRadians)) {
            return null;
        }
        Vec localFrom = new Vec(carriageFrom.x() - cell.x(), carriageFrom.y() - cell.y(), carriageFrom.z() - cell.z());
        Vec localTo = new Vec(carriageTo.x() - cell.x(), carriageTo.y() - cell.y(), carriageTo.z() - cell.z());

        Vec modelFrom = toModel(facing, localFrom);
        Vec modelTo = toModel(facing, localTo);

        // 1. Body-mounted covers at cell height (yShift = 0)
        HitClassification best = null;
        HitClassification coverModelHit = mesh.clipCoversModel(coverProgress, modelFrom, modelTo);
        if (coverModelHit != null) {
            best = toCarriageHit(cell, facing, coverModelHit, 0.0);
        }

        // 2. Fixed base shifted by -floorOffset
        Vec baseFrom = new Vec(modelFrom.x(), modelFrom.y() + floorOffset, modelFrom.z());
        Vec baseTo = new Vec(modelTo.x(), modelTo.y() + floorOffset, modelTo.z());
        HitClassification baseModelHit = mesh.clipBaseModel(baseFrom, baseTo);
        if (baseModelHit != null) {
            HitClassification baseCarHit = toCarriageHit(cell, facing, baseModelHit, -floorOffset);
            best = nearer(carriageFrom, best, baseCarHit);
        }

        // 3. Moving arm (head, shaft, knuckle) + full multi-layer adapter stack pivoted at armOrigin - floorOffset
        Vec armOrigin = mesh.armOrigin();
        Vec pivotLocal = fromModel(facing, armOrigin);
        Vec pivotCar = new Vec(cell.x() + pivotLocal.x(), cell.y() + pivotLocal.y() - floorOffset, cell.z() + pivotLocal.z());
        Vec armFrom = rotateVectorY(carriageFrom.subtract(pivotCar), -armYawRadians).add(armOrigin);
        Vec armTo = rotateVectorY(carriageTo.subtract(pivotCar), -armYawRadians).add(armOrigin);
        float armProgress = mesh.hasCovers() ? 0.0f : coverProgress;
        HitClassification armHit = mesh.clipMovingModel(armProgress, armFrom, armTo);
        if (adapterStack != null) {
            HitClassification adapterHit = clipAdapterStackModel(
                    adapterStack, baseCouplerModelId, mesh.contact(), rescueKnuckleProgress, armFrom, armTo);
            armHit = nearer(armFrom, armHit, adapterHit);
        }
        if (armHit != null) {
            Vec worldPt = rotateVectorY(armHit.point().subtract(armOrigin), armYawRadians).add(pivotCar);
            Vec worldNormal = rotateVectorY(
                    new Vec(armHit.face().dx(), armHit.face().dy(), armHit.face().dz()), armYawRadians);
            HitClassification armCarHit = new HitClassification(
                    worldPt, nearestFace(worldNormal), armHit.head(), armHit.part(), armHit.adapterIndex());
            best = nearer(carriageFrom, best, armCarHit);
        }
        return best;
    }

    /** Clips a north-facing model-space ray against every layer of {@code adapterStack}, verbatim to {@code CouplerAdapterGeometry.clip}. */
    private static HitClassification clipAdapterStackModel(
            CouplerCellData.AdapterRecord adapterStack,
            String baseCouplerModelId,
            Vec contact,
            float rescueKnuckleProgress,
            Vec modelFrom,
            Vec modelTo) {
        List<CouplerCellData.AdapterRecord> layers = adapterStack.items();
        if (layers.isEmpty()) {
            return null;
        }
        String currentModel = canonicalizeModelId(baseCouplerModelId);
        if (currentModel.isEmpty()) {
            currentModel = layers.get(0).firstModel();
        }
        Vec origin = contact;
        HitClassification best = null;
        for (int i = 0; i < layers.size(); i++) {
            CouplerCellData.AdapterRecord layer = layers.get(i);
            String nextModel = layer.otherModel(currentModel);
            if (nextModel == null) {
                break;
            }
            boolean reversed = currentModel.equals(layer.secondModel());
            CouplerSurfaceMesh layerMesh = isRescueCouplerAdapter(layer.itemId())
                    ? loadRescueCouplerSurfaceMesh() : null;
            if (layerMesh != null) {
                Vec aa = modelFrom.subtract(origin);
                Vec bb = modelTo.subtract(origin);
                Vec firstToSecond = new Vec(layer.offset().x(), layer.offset().y(), layer.offset().z());
                if (reversed) {
                    aa = halfTurn(aa).add(firstToSecond);
                    bb = halfTurn(bb).add(firstToSecond);
                }
                boolean exposedRescue = (i == layers.size() - 1)
                        && !reversed
                        && KNUCKLE_MODEL.equals(layer.secondModel());
                float knuckleProg = exposedRescue ? rescueKnuckleProgress : 0.0f;
                HitClassification layerHit = layerMesh.clipModel(knuckleProg, aa, bb);
                if (layerHit != null) {
                    Vec pt = layerHit.point();
                    Vec n = new Vec(layerHit.face().dx(), layerHit.face().dy(), layerHit.face().dz());
                    if (reversed) {
                        pt = halfTurn(pt.subtract(firstToSecond));
                        n = halfTurn(n);
                    }
                    HitClassification placed = new HitClassification(
                            pt.add(origin), nearestFace(n), true, SurfacePart.ADAPTER, i);
                    best = nearer(modelFrom, best, placed);
                }
            }
            Point3 step = layer.offsetFrom(currentModel);
            origin = origin.add(new Vec(step.x(), step.y(), step.z()));
            currentModel = nextModel;
        }
        return best;
    }

    private static HitClassification toCarriageHit(Cell cell, Face facing, HitClassification modelHit, double yShift) {
        Vec local = fromModel(facing, modelHit.point());
        return new HitClassification(
                new Vec(cell.x() + local.x(), cell.y() + local.y() + yShift, cell.z() + local.z()),
                rotateFace(modelHit.face(), facing),
                modelHit.head(),
                modelHit.part(),
                modelHit.adapterIndex());
    }

    /** Clips a block-local ray segment against coupler geometry and any mounted rescue adapter mesh. */
    public static HitClassification clipLocal(
            CouplerSurfaceMesh mesh,
            Face facing,
            float coverProgress,
            String baseCouplerModelId,
            String mountedAdapterId,
            float rescueKnuckleProgress,
            Vec localFrom,
            Vec localTo) {
        CouplerSurfaceMesh rescueMesh = isRescueCouplerAdapter(mountedAdapterId)
                ? loadRescueCouplerSurfaceMesh() : null;
        return clipLocal(mesh, rescueMesh, facing, coverProgress,
                baseCouplerModelId, mountedAdapterId, rescueKnuckleProgress, localFrom, localTo);
    }

    /**
     * Exact pure-Java equivalent of {@code CouplerInteraction.clipWorld} + {@code CouplerAdapterGeometry.clip},
     * operating in block-local coordinates {@code (worldPos - blockOrigin)}.
     */
    public static HitClassification clipLocal(
            CouplerSurfaceMesh mesh,
            CouplerSurfaceMesh rescueMesh,
            Face facing,
            float coverProgress,
            String baseCouplerModelId,
            String mountedAdapterId,
            float rescueKnuckleProgress,
            Vec localFrom,
            Vec localTo) {
        if (mesh == null || facing == null || !isFiniteVec(localFrom) || !isFiniteVec(localTo)) {
            return null;
        }
        Vec a = toModel(facing, localFrom);
        Vec b = toModel(facing, localTo);
        HitClassification best = mesh.clipModel(coverProgress, a, b);

        if (rescueMesh != null && isRescueCouplerAdapter(mountedAdapterId)) {
            Vec contact = mesh.contact();
            String canonicalBase = canonicalizeModelId(baseCouplerModelId);
            boolean reversed = !AUTO_MODEL.equals(canonicalBase);
            Vec aa = a.subtract(contact);
            Vec bb = b.subtract(contact);
            Vec firstToSecond = new Vec(
                    RESCUE_ADAPTER_OFFSET.x(), RESCUE_ADAPTER_OFFSET.y(), RESCUE_ADAPTER_OFFSET.z());
            if (reversed) {
                aa = halfTurn(aa).add(firstToSecond);
                bb = halfTurn(bb).add(firstToSecond);
            }
            float adapterProgress = reversed ? 0.0f : rescueKnuckleProgress;
            HitClassification adapterHit = rescueMesh.clipModel(adapterProgress, aa, bb);
            if (adapterHit != null) {
                Vec pt = adapterHit.point();
                Vec n = new Vec(adapterHit.face().dx(), adapterHit.face().dy(), adapterHit.face().dz());
                if (reversed) {
                    pt = halfTurn(pt.subtract(firstToSecond));
                    n = halfTurn(n);
                }
                HitClassification placed = new HitClassification(
                        pt.add(contact), nearestFace(n), true, SurfacePart.ADAPTER, 0);
                best = nearer(a, best, placed);
            }
        }
        if (best == null) {
            return null;
        }
        return new HitClassification(
                fromModel(facing, best.point()),
                rotateFace(best.face(), facing),
                best.head(),
                best.part(),
                best.adapterIndex());
    }

    /**
     * Pure-Java validation of an extended-bounds coupler hit verbatim to {@code CouplerInteraction.validExtendedHit}
     * (reach check, finite direction check, {@code 1e-4} overshoot ray clip, and {@code 1e-6} match tolerance).
     */
    public static boolean isValidExtendedHit(
            CouplerSurfaceMesh mesh,
            CouplerSurfaceMesh rescueMesh,
            Face facing,
            float coverProgress,
            String baseCouplerModelId,
            String mountedAdapterId,
            float rescueKnuckleProgress,
            Vec localEye,
            Vec localHitPoint,
            double reach) {
        if (mesh == null || facing == null || !isFiniteVec(localEye) || !isFiniteVec(localHitPoint)
                || !Double.isFinite(reach) || reach < 0.0) {
            return false;
        }
        Vec direction = localHitPoint.subtract(localEye);
        double distSq = direction.lengthSquared();
        if (!Double.isFinite(distSq) || distSq < DIRECTION_MIN_LEN_SQ || distSq > reach * reach) {
            return false;
        }
        double invLen = 1.0 / Math.sqrt(distSq);
        Vec extendedTo = localHitPoint.add(direction.scale(invLen * CLASSIFY_PROBE_OFFSET));
        HitClassification actual = clipLocal(
                mesh, rescueMesh, facing, coverProgress,
                baseCouplerModelId, mountedAdapterId, rescueKnuckleProgress,
                localEye, extendedTo);
        return actual != null && actual.point().subtract(localHitPoint).lengthSquared() <= EXTENDED_HIT_TOLERANCE_SQ;
    }

    // ---- Interaction routing helpers (verbatim to CouplerBlockInteract & CouplerAdapterItem; Dir #6) ----

    /**
     * Unified pure-Java interaction decision helper routing wrench pass-through, held adapter mounting,
     * cover toggling, and sneak-empty-hand adapter unmounting via exact cover-vs-head classification.
     */
    public static ActionDecision decideCouplerAction(InteractionContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        if (ctx.holdingWrench()) {
            return ActionDecision.PASS;
        }
        if (ctx.heldAdapterId() != null && !ctx.heldAdapterId().isBlank()) {
            if (!ctx.shiftKeyDown()) {
                ActionDecision blockDecision = decideUseItemOn(ctx);
                if (blockDecision.kind() != ActionKind.PASS) {
                    return blockDecision;
                }
            }
            return decideAdapterItemUseOn(ctx);
        }
        if (!ctx.mainHandEmpty()) {
            return decideUseItemOn(ctx);
        }
        return decideUseWithoutItem(ctx);
    }

    /**
     * Verbatim to {@code CouplerBlockInteract.ForAbstractCouplerBlock.useItemOn} and
     * {@code CouplerBlockInteract.ForJanneyCouplerBlock.useItemOn}.
     */
    public static ActionDecision decideUseItemOn(InteractionContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        if (!ctx.hasGeometry() || ctx.holdingWrench()) {
            return ActionDecision.PASS;
        }
        HitClassification surface = ctx.hit();
        if (surface == null) {
            return ActionDecision.FAIL;
        }
        if (surface.head()) {
            return ActionDecision.PASS;
        }
        if (!ctx.hasCovers()) {
            return ActionDecision.FAIL;
        }
        if (ctx.spectator() || !ctx.mayBuild()) {
            return ActionDecision.FAIL;
        }
        return ActionDecision.TOGGLE_COVER;
    }

    /**
     * Verbatim to {@code CouplerBlockInteract.ForAbstractCouplerBlock.useWithoutItem} (lines 42-70):
     * classifies cover vs head first (NO {@code !isShiftKeyDown} shortcut hack!), then evaluates
     * sneak + empty-hand adapter removal with unconditional Creative item refund (Dir #6).
     */
    public static ActionDecision decideUseWithoutItem(InteractionContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        if (ctx.hasGeometry()) {
            if (ctx.holdingWrench()) {
                return ActionDecision.PASS;
            }
            HitClassification surface = ctx.hit();
            if (surface == null) {
                return ActionDecision.PASS;
            }
            if (!surface.head()) {
                if (!ctx.hasCovers()) {
                    return ActionDecision.PASS;
                }
                if (ctx.spectator() || !ctx.mayBuild()) {
                    return ActionDecision.FAIL;
                }
                return ActionDecision.TOGGLE_COVER;
            }
        }
        if (!ctx.shiftKeyDown() || !ctx.mainHandEmpty() || ctx.spectator() || !ctx.mayBuild() || ctx.assembled()) {
            return ActionDecision.PASS;
        }
        UnmountOutcome unmount = evaluateUnmount(ctx.currentAdapterId(), ctx.assembled(), ctx.creative());
        if (!unmount.allowed()) {
            return ActionDecision.PASS;
        }
        return new ActionDecision(ActionKind.UNMOUNT_ADAPTER, null, unmount);
    }

    /**
     * Verbatim to {@code CouplerAdapterItem.useOn} (lines 69-100): preserves exact cover-vs-head routing
     * even when sneaking bypasses {@code Block.useItemOn}, then delegates head hits to {@link #evaluateMount}.
     */
    public static ActionDecision decideAdapterItemUseOn(InteractionContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        if (ctx.spectator() || !ctx.mayBuild() || ctx.assembled()) {
            return ActionDecision.FAIL;
        }
        if (ctx.hasGeometry()) {
            HitClassification surface = ctx.hit();
            if (surface == null) {
                return ActionDecision.FAIL;
            }
            if (!surface.head()) {
                if (!ctx.hasCovers()) {
                    return ActionDecision.FAIL;
                }
                return ActionDecision.TOGGLE_COVER;
            }
        }
        MountOutcome mount = evaluateMount(
                ctx.couplerModelId(),
                ctx.allowsAdapters(),
                ctx.assembled(),
                !ctx.hasCovers() || ctx.coverOpen(),
                ctx.currentAdapterId(),
                ctx.heldAdapterId(),
                ctx.creative());
        if (!mount.allowed()) {
            return new ActionDecision(ActionKind.FAIL, mount, null);
        }
        return new ActionDecision(ActionKind.MOUNT_ADAPTER, mount, null);
    }

    // ---- Internal math helpers ----

    private static HitClassification nearer(Vec origin, HitClassification first, HitClassification second) {
        if (second == null) return first;
        if (first == null) return second;
        return first.point().subtract(origin).lengthSquared() <= second.point().subtract(origin).lengthSquared()
                ? first : second;
    }

    private static Vec halfTurn(Vec v) {
        return new Vec(-v.x(), v.y(), -v.z());
    }

    private static Vec rotateAroundY(Vec point, double axisX, double axisZ, double angleRad) {
        Vec shifted = new Vec(point.x() - axisX, point.y(), point.z() - axisZ);
        Vec rotated = rotateVectorY(shifted, angleRad);
        return new Vec(rotated.x() + axisX, rotated.y(), rotated.z() + axisZ);
    }

    /** Right-handed positive Y rotation matching Mojang {@code Axis.YP}: north (-Z) turns toward -X. */
    private static Vec rotateVectorY(Vec v, double angleRad) {
        double c = Math.cos(angleRad);
        double s = Math.sin(angleRad);
        return new Vec(v.x() * c + v.z() * s, v.y(), v.z() * c - v.x() * s);
    }

    private static Face inverseFacing(Face facing) {
        return switch (facing) {
            case EAST -> Face.WEST;
            case WEST -> Face.EAST;
            case SOUTH -> Face.SOUTH;
            default -> Face.NORTH;
        };
    }

    private static Face rotateHorizontalCw(Face face) {
        return switch (face) {
            case NORTH -> Face.EAST;
            case EAST -> Face.SOUTH;
            case SOUTH -> Face.WEST;
            case WEST -> Face.NORTH;
            default -> face;
        };
    }

    private static Face rotateHorizontalCcw(Face face) {
        return switch (face) {
            case NORTH -> Face.WEST;
            case WEST -> Face.SOUTH;
            case SOUTH -> Face.EAST;
            case EAST -> Face.NORTH;
            default -> face;
        };
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null
                && Double.isFinite(v.x())
                && Double.isFinite(v.y())
                && Double.isFinite(v.z());
    }

    private static Face nearestFace(Vec normal) {
        Face best = Face.NORTH;
        double bestDot = 0.0;
        for (Face face : Face.values()) {
            double dot = normal.x() * face.dx() + normal.y() * face.dy() + normal.z() * face.dz();
            if (dot > bestDot) {
                bestDot = dot;
                best = face;
            }
        }
        return best;
    }
}
