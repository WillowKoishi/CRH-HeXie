package willow.train.hexie.traincontrol.cab;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.picking.SliderTrack;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2Panel;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCabHost;

/**
 * Pure-Java authored geometry and 3D control-surface ray-picking catalog for CRH1A and CRH2A
 * driving consoles, porting verbatim:
 * <ul>
 *   <li>{@code CRH1CabGeometry} + {@code EmuBlockInteract.ForCRH1CabGeometry} ({@code crh1a_driving_console_geometry.json})</li>
 *   <li>{@code CRH2CabGeometry} + {@code EmuBlockInteract.ForCRH2CabGeometry} ({@code crh2a_nonstandard_driving_console_geometry.json})</li>
 * </ul>
 *
 * <p>Loaded strictly via pure-Java {@link MiniJson} with ZERO Minecraft, Gson, or JOML dependencies.
 * Preserves exact triangulated handle meshes, clickable CRH2A {@code brake_dome} (swiveling without the
 * {@code 0.028} m removal lift), exact {@code geometry.body}-only occlusion ({@code 1e-9}), mounted
 * {@link Ctcs2Panel} ownership, and unified ray picking for BOTH static world consoles and moving carriages.
 */
public final class CabConsoleGeometry {
    public static final String CRH1A_GEOMETRY_RESOURCE = "/data/hexie/crh1a_driving_console_geometry.json";
    public static final String CRH2A_NONSTANDARD_GEOMETRY_RESOURCE = "/data/hexie/crh2a_nonstandard_driving_console_geometry.json";

    /** Verbatim {@code CRH2CabGeometry.BRAKE_LIFT}: vertical lift (m) of the brake lever between RAPID (8) and REMOVE (9). */
    public static final double CRH2A_BRAKE_LIFT = 0.028;

    // console.obj: the fourth recess spans UV pixels [75,80] x [54,58]. The upper edge
    // starts at (0.5,1.225,0.209375) / UV (74.3875,53) at 16 pixels per metre.
    // Centre the complete 340 x 290 mm housing there. Its backing is 2.5 mm behind
    // the bezel, so 3.5 mm along the panel normal leaves 1 mm clear of the desk.
    public static final double CRH1A_DMI_PITCH_RAD = -Math.atan(0.95 / 2.8);
    private static final Mat4 CRH1A_DMI_MOUNT = Mat4.translation(0.5, 1.225, 0.209375)
            .mul(Mat4.rotationX(CRH1A_DMI_PITCH_RAD))
            .mul(Mat4.translation((77.5 - 74.3875) / 16, (53 - 56) / 16.0, 0.0035));
    public static final Vec CRH1A_DMI_POS = CRH1A_DMI_MOUNT.extractTranslation();
    public static final double CRH1A_DMI_SCALE_X = 1.0;
    public static final double CRH1A_DMI_SCALE_Y = 1.0;

    /** Verbatim {@code ForCRH1CabGeometry.controlBounds(NORTH)} full-motion control &amp; entry bounds (including wing door buttons). */
    public static final AABB CRH1A_CONTROL_BOUNDS_NORTH = new AABB(-0.22, 0.63, 0.08, 1.22, 1.42, 0.96);

    /** Verbatim {@code CRH2CabGeometry.CONTROL_BOUNDS.get(NORTH)} full-motion control &amp; entry bounds. */
    public static final AABB CRH2A_CONTROL_BOUNDS_NORTH = new AABB(-0.5, 0.75, 0.7, 0.9, 1.55, 1.6);

    /** Verbatim {@code ControlInputPacket} entry-bounds containment tolerance. */
    public static final double ENTRY_BOUNDS_EPSILON = 1e-5;

    /** Verbatim {@code ControlSurfacePicking.hit} default 4-block reach. */
    public static final double DEFAULT_SURFACE_REACH = ControlSurface.DEFAULT_REACH;

    private static final Face[] HORIZONTALS = {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST};
    private static final Map<Face, AABB> CRH1A_BOUNDS = createRotatedBounds(CRH1A_CONTROL_BOUNDS_NORTH);
    private static final Map<Face, AABB> CRH2A_BOUNDS = createRotatedBounds(CRH2A_CONTROL_BOUNDS_NORTH);
    private static final CabControlHost CRH1A_HOST = createHost(ConsoleKind.CRH1A);
    private static final CabControlHost CRH2A_NONSTANDARD_HOST = createHost(ConsoleKind.CRH2A_NONSTANDARD);
    private static final CabControlHost CRH2A_STANDARD_HOST = createHost(ConsoleKind.CRH2A_STANDARD);

    /**
     * Exact 3D ray-pick hit on a driving console control (handle, direction button, or mounted DMI button).
     *
     * @param control         selected {@link BlockControl}
     * @param distance        distance along the normalized input ray
     * @param point           hit point in the input ray's coordinate frame (world for world/carriage picks, host-local for local picks)
     * @param blockLocalPoint hit point in the console block's local {@code [0..1]} frame
     * @param face            nearest cardinal face opposing the incoming ray direction
     * @param cell            console block cell in world or carriage-local coordinates
     */
    public record ControlHit(
            BlockControl control,
            double distance,
            Vec point,
            Vec blockLocalPoint,
            Face face,
            Cell cell
    ) {
        public ControlHit {
            Objects.requireNonNull(control, "control");
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(blockLocalPoint, "blockLocalPoint");
            Objects.requireNonNull(face, "face");
            Objects.requireNonNull(cell, "cell");
        }
    }

    /** Rigid mount transform plus LCD scale factors for a console's mounted CTCS2-200H DMI screen. */
    public record DmiMountSpec(Mat4 rigidMount, double scaleX, double scaleY) {
        public DmiMountSpec {
            Objects.requireNonNull(rigidMount, "rigidMount");
        }

        public Mat4 fullTransform() {
            if (Math.abs(scaleX - 1.0) < 1e-9 && Math.abs(scaleY - 1.0) < 1e-9) {
                return rigidMount;
            }
            return rigidMount.mul(Mat4.scale(scaleX, scaleY, 1.0));
        }
    }

    private record ParsedSurface(ControlSurface surface, DmiMountSpec dmiMount) {}

    private record MeshData(double[] pivot, double[] rest, double[][][] faces) {
        Mat4 mount() {
            return mountMatrix(pivot, rest);
        }
    }

    private static final class Crh1aHolder {
        static final ParsedSurface DATA = loadDefault(ConsoleKind.CRH1A);
    }

    private static final class Crh2aNonstandardHolder {
        static final ParsedSurface DATA = loadDefault(ConsoleKind.CRH2A_NONSTANDARD);
    }

    private CabConsoleGeometry() {}

    // =========================================================================
    // 1. Authored ControlSurface & Metadata Catalog
    // =========================================================================

    public static ControlSurface crh1aSurface() {
        return Crh1aHolder.DATA.surface();
    }

    public static ControlSurface crh2aNonstandardSurface() {
        return Crh2aNonstandardHolder.DATA.surface();
    }

    /**
     * Returns the authored {@link ControlSurface} for {@code kind}.
     * {@link ConsoleKind#CRH2A_STANDARD} returns {@link ControlSurface#EMPTY}.
     */
    public static ControlSurface surface(ConsoleKind kind) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD || kind == ConsoleKind.CUSTOM) {
            return ControlSurface.EMPTY;
        }
        return kind == ConsoleKind.CRH1A ? crh1aSurface() : crh2aNonstandardSurface();
    }

    public static ControlSurface surface(ConsoleKind kind, willow.train.hexie.base.space.BlockStateData block) {
        if (kind == ConsoleKind.CUSTOM) {
            return CustomConsoleCabHost.INSTANCE.surfaceGeometry(block);
        }
        return surface(kind);
    }

    public static ControlSurface surfaceForBlockPath(String blockPath) {
        return surface(ConsoleKind.fromBlockPath(blockPath));
    }

    /** Returns the mounted CTCS2-200H DMI screen transform spec, or {@code null} for {@link ConsoleKind#CRH2A_STANDARD}. */
    public static DmiMountSpec dmiMount(ConsoleKind kind) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD || kind == ConsoleKind.CUSTOM) {
            return null;
        }
        return kind == ConsoleKind.CRH1A ? Crh1aHolder.DATA.dmiMount() : Crh2aNonstandardHolder.DATA.dmiMount();
    }

    /** Returns the full mount matrix used by {@link ControlSurface.Mount}, or {@code null} when no DMI is mounted. */
    public static Mat4 dmiMountTransform(ConsoleKind kind) {
        DmiMountSpec spec = dmiMount(kind);
        return spec == null ? null : spec.fullTransform();
    }

    public static boolean hasDmi(ConsoleKind kind) {
        return kind != null && kind != ConsoleKind.CRH2A_STANDARD;
    }

    public static CabTrainControl trainControl(ConsoleKind kind) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD || kind == ConsoleKind.CUSTOM) {
            return CabTrainControl.NONE;
        }
        return kind == ConsoleKind.CRH1A ? Crh1CabControls.INSTANCE : Crh2CabControls.INSTANCE;
    }

    public static CabNeutralPositions neutralPositions(ConsoleKind kind) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD || kind == ConsoleKind.CUSTOM) {
            return CabNeutralPositions.FROM_REQUEST;
        }
        return kind == ConsoleKind.CRH1A ? Crh1CabControls.NEUTRAL_POSITIONS : Crh2CabControls.NEUTRAL_POSITIONS;
    }

    /** Verbatim {@code CRH1DrivingConsoleBlock.operatesWhenDerailed}: CRH1A direction button remains operable while derailed. */
    public static boolean operatesWhenDerailed(ConsoleKind kind, String controlId) {
        return kind == ConsoleKind.CRH1A
                && Crh1CabControls.DirectionButton.INSTANCE.id().equals(controlId);
    }

    /** Returns a pure-Java {@link CabControlHost} wired to {@code kind}'s authored {@link ControlSurface} &amp; train control. */
    public static CabControlHost hostFor(ConsoleKind kind) {
        if (kind == ConsoleKind.CUSTOM) return CustomConsoleCabHost.INSTANCE;
        if (kind == ConsoleKind.CRH1A) return CRH1A_HOST;
        if (kind == ConsoleKind.CRH2A_NONSTANDARD) return CRH2A_NONSTANDARD_HOST;
        return CRH2A_STANDARD_HOST;
    }

    /** Restores the complete {@link ControlState} (desk handles + mounted {@link Ctcs2Panel} readouts) for {@code state}. */
    public static ControlState surfaceState(ConsoleKind kind, CabState state) {
        if (state == null) return ControlState.EMPTY;
        ControlState restored = state.surface(trainControl(kind));
        for (ControlSurface.Mount mount : surface(kind).mounts()) {
            if (mount.module() instanceof CabTrainControl module) {
                restored = module.restore(restored, state.request());
            }
        }
        return restored;
    }

    // =========================================================================
    // 2. Control Bounds, Entry Validation & Broadphase Helpers (Z4-C07 / Z0-C11)
    // =========================================================================

    /**
     * Full-motion block-local control bounds rotated for {@code facing} (verbatim {@code CRH1CabGeometry.controlBounds}
     * and {@code CRH2CabGeometry.controlBounds}), or {@code null} for {@link ConsoleKind#CRH2A_STANDARD}.
     */
    public static AABB controlBounds(ConsoleKind kind, Face facing) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) {
            return null;
        }
        if (kind == ConsoleKind.CUSTOM) {
            return CabControlLayouts.controlBounds(ConsoleKind.CUSTOM, facing);
        }
        Face f = normalizeHorizontal(facing);
        return kind == ConsoleKind.CRH1A ? CRH1A_BOUNDS.get(f) : CRH2A_BOUNDS.get(f);
    }

    /** Full-motion control bounds translated into world or carriage-local space at {@code cell}. */
    public static AABB worldControlBounds(ConsoleKind kind, Face facing, Cell cell) {
        Objects.requireNonNull(cell, "cell");
        AABB local = controlBounds(kind, facing);
        return local == null ? null : translateBounds(local, cell.x(), cell.y(), cell.z());
    }

    /** Exact bounding box of the console body shell rotated for {@code facing}, or {@code null} for standard desk. */
    public static AABB bodyBounds(ConsoleKind kind, Face facing) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) {
            return null;
        }
        AABB north = surface(kind).body().bounds();
        return north == null ? null : rotateNorthBounds(north, normalizeHorizontal(facing));
    }

    /** Rotates a north-facing block-local {@link AABB} around the block center {@code (0.5, y, 0.5)}. */
    public static AABB rotateNorthBounds(AABB north, Face facing) {
        Objects.requireNonNull(north, "north");
        return switch (normalizeHorizontal(facing)) {
            case EAST -> new AABB(
                    1.0 - north.maxZ(), north.minY(), north.minX(),
                    1.0 - north.minZ(), north.maxY(), north.maxX());
            case SOUTH -> new AABB(
                    1.0 - north.maxX(), north.minY(), 1.0 - north.maxZ(),
                    1.0 - north.minX(), north.maxY(), 1.0 - north.minZ());
            case WEST -> new AABB(
                    north.minZ(), north.minY(), 1.0 - north.maxX(),
                    north.maxZ(), north.maxY(), 1.0 - north.minX());
            default -> north;
        };
    }

    /** Verbatim {@code ControlInputPacket} entry check: {@code bounds.inflate(1e-5).contains(blockLocalPoint)}. */
    public static boolean canEnter(ConsoleKind kind, Face facing, Vec blockLocalPoint) {
        if (blockLocalPoint == null) return false;
        AABB bounds = controlBounds(kind, facing);
        return bounds != null && containsInflated(bounds, blockLocalPoint, ENTRY_BOUNDS_EPSILON);
    }

    /** World-space convenience overload of {@link #canEnter(ConsoleKind, Face, Vec)}. */
    public static boolean canEnterWorld(ConsoleKind kind, Face facing, Cell cell, Vec worldPoint) {
        if (cell == null || worldPoint == null) return false;
        return canEnter(kind, facing, worldPoint.subtract(new Vec(cell.x(), cell.y(), cell.z())));
    }

    // =========================================================================
    // 3. Exact Handle Kinematics (Single Source of Truth for Rendering & Picking)
    // =========================================================================

    /** Verbatim {@code CRH1CabGeometry}: brake {@code [-9..0] -> 0..+60°}, drive {@code [0..7] -> 0..-50°}. */
    public static double crh1HandleAngleDeg(double position) {
        return position < 0.0 ? (-position * 60.0 / 9.0) : (-position * 50.0 / 7.0);
    }

    /** Verbatim {@code CRH2CabGeometry.brakePosition}: 6 travel ticks between RAPID (8) and REMOVE (9). */
    public static double crh2aBrakePosition(ControlState controls, ControlSurface.Animation animation) {
        int target = Crh2CabHandle.BRAKE.notch(controls);
        ControlSurface.Animation anim = animation != null ? animation : ControlSurface.Animation.AT_TARGET;
        double travel = anim.travel(Crh2CabHandle.BRAKE, target == 9 ? 14.0 : target);
        return travel <= 8.0 ? travel : 8.0 + (travel - 8.0) / 6.0;
    }

    /** Inverse of {@link #crh2aBrakePosition}: converts a continuous brake notch {@code [0..9]} into travel units {@code [0..14]}. */
    public static double crh2aBrakeNotchToTravel(double notch) {
        return notch <= 8.0 ? notch : 8.0 + (notch - 8.0) * 6.0;
    }

    /** Verbatim {@code CRH2CabGeometry.swivel} angular displacement in degrees from {@code rest}. */
    public static double crh2aBrakeSwivelDeg(double notch) {
        return (60.0 / 7.0) * Math.min(notch, 7.0)
                + 20.0 * MathClamp.clamp(notch - 7.0, 0.0, 1.0)
                + 20.0 * MathClamp.clamp((notch - 8.4) / 0.6, 0.0, 1.0);
    }

    /** Verbatim {@code CRH2CabGeometry} brake lift (m) between notch {@code 8.0} and {@code 8.4}. */
    public static double crh2aBrakeLift(double notch) {
        return MathClamp.clamp((notch - 8.0) / 0.4, 0.0, 1.0) * CRH2A_BRAKE_LIFT;
    }

    // =========================================================================
    // 4. Unified Ray Picking (Static World Consoles & Moving Carriages)
    // =========================================================================

    /**
     * Picks a console control in the host space of {@code cell} (world space for static consoles,
     * carriage-local space for moving carriages) using exact triangulated meshes and {@code body} occlusion.
     */
    public static Optional<ControlHit> pickLocal(
            ConsoleKind kind,
            Face facing,
            Cell cell,
            SurfaceRay hostSpaceRay,
            double reach,
            ControlState controls,
            ControlSurface.Animation animation) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD
                || cell == null || hostSpaceRay == null || controls == null) {
            return Optional.empty();
        }
        return pickSurfaceLocal(surface(kind), facing, cell, hostSpaceRay, reach, controls, animation);
    }

    /** Picks against an explicit {@link ControlSurface} instance (useful for custom/parsed unit-test surfaces). */
    public static Optional<ControlHit> pickSurfaceLocal(
            ControlSurface surface,
            Face facing,
            Cell cell,
            SurfaceRay hostSpaceRay,
            double reach,
            ControlState controls,
            ControlSurface.Animation animation) {
        if (surface == null || surface.parts().isEmpty()
                || cell == null || hostSpaceRay == null || controls == null) {
            return Optional.empty();
        }
        Vec offset = new Vec(cell.x(), cell.y(), cell.z());
        Vec blockOrigin = hostSpaceRay.origin().subtract(offset);
        ControlSurface.Pick pick = surface.pick(
                normalizeHorizontal(facing), blockOrigin, hostSpaceRay.direction(), reach, controls, animation);
        if (pick == null) {
            return Optional.empty();
        }
        Vec hostPoint = pick.point().add(offset);
        Face face = nearestFace(hostSpaceRay.direction().scale(-1.0));
        return Optional.of(new ControlHit(pick.control(), pick.distance(), hostPoint, pick.point(), face, cell));
    }

    /** Static-world ray pick (used by {@code StaticWorldGeometricPickTarget} in {@code Z0-C11} &amp; {@code CabCaptureController}). */
    public static Optional<ControlHit> pickWorld(
            ConsoleKind kind,
            Face facing,
            Cell worldCell,
            SurfaceRay worldRay,
            double reach,
            ControlState controls,
            ControlSurface.Animation animation) {
        return pickLocal(kind, facing, worldCell, worldRay, reach, controls, animation);
    }

    /**
     * Moving-carriage ray pick using {@link SurfaceRay#local(Pose)} to transform {@code worldRay} into
     * carriage-local coordinates while preserving exact world-space ray distances and transforming the
     * hit point &amp; face back into world coordinates.
     */
    public static Optional<ControlHit> pickCarriage(
            ConsoleKind kind,
            Face facing,
            Cell localCell,
            Pose carriageWorldPose,
            SurfaceRay worldRay,
            double reach,
            ControlState controls,
            ControlSurface.Animation animation) {
        if (carriageWorldPose == null || worldRay == null) {
            return Optional.empty();
        }
        SurfaceRay localRay = worldRay.local(carriageWorldPose);
        Optional<ControlHit> localHit = pickLocal(kind, facing, localCell, localRay, reach, controls, animation);
        if (localHit.isEmpty()) {
            return Optional.empty();
        }
        ControlHit hit = localHit.get();
        Vec worldPoint = carriageWorldPose.transform(hit.point());
        Face worldFace = nearestFace(worldRay.direction().scale(-1.0));
        return Optional.of(new ControlHit(
                hit.control(), hit.distance(), worldPoint, hit.blockLocalPoint(), worldFace, localCell));
    }

    /** Convenience moving-carriage ray pick accepting an API-6 {@link RenderPose}. */
    public static Optional<ControlHit> pickCarriage(
            ConsoleKind kind,
            Face facing,
            Cell localCell,
            RenderPose carriageWorldPose,
            SurfaceRay worldRay,
            double reach,
            ControlState controls,
            ControlSurface.Animation animation) {
        if (carriageWorldPose == null) {
            return Optional.empty();
        }
        var q = carriageWorldPose.rotation();
        Pose rigidPose = new Pose(carriageWorldPose.translation(), new Quat(q.x(), q.y(), q.z(), q.w()));
        return pickCarriage(kind, facing, localCell, rigidPose, worldRay, reach, controls, animation);
    }

    // =========================================================================
    // 5. Z0 SliderTrack Integration (ZERO CabSliderTrack)
    // =========================================================================

    /** Builds a Z0 {@link SliderTrack} anchored at the current detent for screen-space handle dragging. */
    public static SliderTrack sliderTrack(BlockControl.Handle handle, int notch, double pointer, int extent) {
        return SliderTrack.at(handle, notch, pointer, extent);
    }

    /** Returns the interactive detents for {@code handle} via Z0 {@link SliderTrack#interactiveNotches}. */
    public static List<Integer> interactiveNotches(BlockControl.Handle handle) {
        return SliderTrack.interactiveNotches(handle);
    }

    /** Returns {@code true} iff {@code control} is a handle with at least one draggable detent. */
    public static boolean canDrag(BlockControl control) {
        return control instanceof BlockControl.Handle handle && !SliderTrack.interactiveNotches(handle).isEmpty();
    }

    // =========================================================================
    // 6. Pure-Java MiniJson Parsers (Public for Unit Tests & Reload)
    // =========================================================================

    public static ControlSurface loadFromJson(ConsoleKind kind, String jsonText) throws IOException {
        Objects.requireNonNull(kind, "kind");
        if (kind == ConsoleKind.CRH2A_STANDARD) {
            return ControlSurface.EMPTY;
        }
        return kind == ConsoleKind.CRH1A
                ? parseCrh1aSurface(jsonText)
                : parseCrh2aNonstandardSurface(jsonText);
    }

    /** Parses {@code crh1a_driving_console_geometry.json} verbatim to {@code CRH1CabGeometry.load()}. */
    public static ControlSurface parseCrh1aSurface(String jsonText) throws IOException {
        return parseCrh1a(jsonText).surface();
    }

    /** Parses {@code crh2a_nonstandard_driving_console_geometry.json} verbatim to {@code CRH2CabGeometry.load()}. */
    public static ControlSurface parseCrh2aNonstandardSurface(String jsonText) throws IOException {
        return parseCrh2aNonstandard(jsonText).surface();
    }

    private static ParsedSurface parseCrh1a(String jsonText) throws IOException {
        MiniJson.Obj root = MiniJson.parseObject(jsonText);
        double[][][] bodyFaces = parseFaces(requireArr(root, "body"));
        MiniJson.Obj handleObj = requireObj(root, "handle");
        double[] pivot = parseVec3(requireArr(handleObj, "pivot"));
        double[][][] handleFaces = parseFaces(requireArr(handleObj, "faces"));
        double[] at = parseVec3(requireArr(root, "button"));

        ControlSurface.Part handlePart = new ControlSurface.Part(
                Crh1CabHandle.INSTANCE,
                BlockId.hexie("block/crh1a/driving_console/handle"),
                ControlSurface.mesh(handleFaces),
                (controls, animation) -> {
                    ControlSurface.Animation anim = animation != null ? animation : ControlSurface.Animation.AT_TARGET;
                    double position = anim.travel(Crh1CabHandle.INSTANCE, Crh1CabHandle.INSTANCE.notch(controls));
                    double degrees = crh1HandleAngleDeg(position);
                    return Mat4.translation(pivot[0], pivot[1], pivot[2])
                            .mul(Mat4.rotationX(Math.toRadians(degrees)));
                },
                new AABB(pivot[0] - 0.24, pivot[1] - 0.24, pivot[2] - 0.24,
                        pivot[0] + 0.24, pivot[1] + 0.24, pivot[2] + 0.24));

        ControlSurface.Part pick = ControlSurface.button(
                Crh1CabControls.DirectionButton.INSTANCE,
                at[0] - 0.023, at[0] + 0.023, at[1] - 0.023, at[1] + 0.023, at[2] + 0.013);
        ControlSurface.Part buttonPart = new ControlSurface.Part(
                pick.control(),
                BlockId.hexie("block/crh1a/driving_console/button"),
                pick.shape(),
                null);

        ControlSurface.Part leftDoor = crh1aDoorButton(Crh1CabControls.DoorButton.LEFT, -0.18);
        ControlSurface.Part rightDoor = crh1aDoorButton(Crh1CabControls.DoorButton.RIGHT, 1.18);

        ControlSurface surface = new ControlSurface(
                List.of(handlePart, buttonPart, leftDoor, rightDoor),
                ControlSurface.mesh(bodyFaces),
                List.of(new ControlSurface.Mount(Ctcs2Panel.INSTANCE, CRH1A_DMI_MOUNT)));
        return new ParsedSurface(surface, new DmiMountSpec(CRH1A_DMI_MOUNT, CRH1A_DMI_SCALE_X, CRH1A_DMI_SCALE_Y));
    }

    private static ControlSurface.Part crh1aDoorButton(Crh1CabControls.DoorButton control, double x) {
        // Flat on each wing deck, just below the junction between the two side screens.
        ControlSurface.Shape pick = ControlSurface.box(new AABB(x - 0.023, 0.877, 0.637, x + 0.023, 0.883, 0.683));
        String modelName = control == Crh1CabControls.DoorButton.LEFT ? "left_door_button" : "right_door_button";
        return new ControlSurface.Part(
                control,
                BlockId.hexie("block/crh1a/driving_console/" + modelName),
                pick,
                null);
    }

    private static ParsedSurface parseCrh2aNonstandard(String jsonText) throws IOException {
        MiniJson.Obj root = MiniJson.parseObject(jsonText);
        double[][][] bodyFaces = parseFaces(requireArr(root, "body"));
        double[][][] brakeDomeFaces = parseFaces(requireArr(root, "brakeDome"));
        MiniJson.Obj handlesObj = requireObj(root, "handles");
        MeshData power = parseMesh(requireObj(handlesObj, "power"));
        MeshData brake = parseMesh(requireObj(handlesObj, "brake"));
        MeshData reverser = parseMesh(requireObj(handlesObj, "reverser"));
        MiniJson.Obj dmiObj = requireObj(root, "dmi");
        double[] dmiFront = parseVec3(requireArr(dmiObj, "front"));
        double[] dmiRotation = parseVec3(requireArr(dmiObj, "rotation"));

        Mat4 powerBase = power.mount();
        Mat4 brakeBase = brake.mount();
        Mat4 reverserBase = reverser.mount();
        Mat4 dmiMount = mountMatrix(dmiFront, dmiRotation);

        List<ControlSurface.Part> parts = new ArrayList<>(4);
        parts.add(crh2aPart(
                Crh2CabHandle.POWER,
                "power",
                power.faces(),
                (controls, animation) -> powerBase.mul(Mat4.rotationX(
                        Math.toRadians(65.0 * Crh2CabHandle.POWER.notch(controls) / Crh2CabHandle.POWER.maxNotch()))),
                rotationBounds(power.faces(), power.pivot(), 0.0)));

        // Verbatim CRH2CabGeometry + Batch 3 Lock #3: brake_dome is a clickable BRAKE part that swivels WITHOUT 0.028 lift.
        parts.add(crh2aPart(
                Crh2CabHandle.BRAKE,
                "brake_dome",
                brakeDomeFaces,
                (controls, animation) -> brakeBase.mul(Mat4.rotationY(
                        Math.toRadians(crh2aBrakeSwivelDeg(crh2aBrakePosition(controls, animation))))),
                rotationBounds(brakeDomeFaces, brake.pivot(), 0.0)));

        parts.add(crh2aPart(
                Crh2CabHandle.BRAKE,
                "brake",
                brake.faces(),
                (controls, animation) -> {
                    double notch = crh2aBrakePosition(controls, animation);
                    double lift = crh2aBrakeLift(notch);
                    return brakeBase.mul(Mat4.rotationY(Math.toRadians(crh2aBrakeSwivelDeg(notch))))
                            .mul(Mat4.translation(0.0, lift, 0.0));
                },
                rotationBounds(brake.faces(), brake.pivot(), CRH2A_BRAKE_LIFT)));

        parts.add(crh2aPart(
                Crh2CabHandle.REVERSER,
                "reverser",
                reverser.faces(),
                (controls, animation) -> reverserBase.mul(Mat4.rotationX(
                        Math.toRadians(-28.0 * Crh2CabHandle.REVERSER.notch(controls)))),
                rotationBounds(reverser.faces(), reverser.pivot(), 0.0)));

        // ONLY geometry.body is the occluder!
        ControlSurface surface = new ControlSurface(
                parts,
                ControlSurface.mesh(bodyFaces),
                List.of(new ControlSurface.Mount(Ctcs2Panel.INSTANCE, dmiMount)));
        return new ParsedSurface(surface, new DmiMountSpec(dmiMount, 1.0, 1.0));
    }

    private static ControlSurface.Part crh2aPart(
            Crh2CabHandle handle, String modelName, double[][][] faces, ControlSurface.Pose pose, AABB bounds) {
        return new ControlSurface.Part(
                handle,
                BlockId.hexie("block/crh2a/nonstandard_driving_console/" + modelName),
                ControlSurface.mesh(faces),
                pose,
                bounds);
    }

    // =========================================================================
    // 7. Internal Loading, JSON & Geometry Utilities
    // =========================================================================

    private static ParsedSurface loadDefault(ConsoleKind kind) {
        String resource = kind == ConsoleKind.CRH1A
                ? CRH1A_GEOMETRY_RESOURCE
                : CRH2A_NONSTANDARD_GEOMETRY_RESOURCE;
        String pack = kind == ConsoleKind.CRH1A ? "crh1a" : "crh2a";
        String json = readGeometryText(resource, pack);
        if (json == null) {
            throw new IllegalStateException("Missing authored console geometry resource: " + resource);
        }
        try {
            return kind == ConsoleKind.CRH1A ? parseCrh1a(json) : parseCrh2aNonstandard(json);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to parse authored console geometry: " + resource, ex);
        }
    }

    private static String readGeometryText(String resourcePath, String packName) {
        try (InputStream direct = CabConsoleGeometry.class.getResourceAsStream(resourcePath)) {
            if (direct != null) {
                return new String(direct.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException ignored) {
            // Fall through to context classloader / dev workspace lookup
        }
        String trimmed = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
        ClassLoader ctx = Thread.currentThread().getContextClassLoader();
        if (ctx != null) {
            try (InputStream fallback = ctx.getResourceAsStream(trimmed)) {
                if (fallback != null) {
                    return new String(fallback.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (IOException ignored) {
                // Fall through to dev workspace lookup
            }
        }
        // Pure-Java :core unit-test fallback (pack data lives under resources/packs/<pack>/data/hexie/...)
        Path[] candidates = {
                Path.of("..", "resources", "packs", packName, trimmed),
                Path.of("resources", "packs", packName, trimmed)
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                try {
                    return Files.readString(candidate, StandardCharsets.UTF_8);
                } catch (IOException ignored) {
                    // Try next candidate
                }
            }
        }
        return null;
    }

    private static CabControlHost createHost(ConsoleKind kind) {
        return CabControlLayouts.hostFor(kind, () -> surface(kind));
    }

    private static Map<Face, AABB> createRotatedBounds(AABB north) {
        EnumMap<Face, AABB> bounds = new EnumMap<>(Face.class);
        for (Face facing : HORIZONTALS) {
            bounds.put(facing, rotateNorthBounds(north, facing));
        }
        return Map.copyOf(bounds);
    }

    /** Rotation preserves radius; the brake lift adds at most its declared travel to that radius. */
    private static AABB rotationBounds(double[][][] faces, double[] pivot, double lift) {
        double squaredRadius = 0.0;
        for (double[][] face : faces) {
            for (double[] vertex : face) {
                double x = vertex[0], y = vertex[1], z = vertex[2];
                squaredRadius = Math.max(squaredRadius, x * x + y * y + z * z);
            }
        }
        double radius = Math.sqrt(squaredRadius) + lift + 1e-5;
        return new AABB(
                pivot[0] - radius, pivot[1] - radius, pivot[2] - radius,
                pivot[0] + radius, pivot[1] + radius, pivot[2] + radius);
    }

    /** Verbatim {@code CRH2CabGeometry.mount}: {@code T(origin) * Rx(euler[0]) * Ry(euler[1]) * Rz(euler[2])}. */
    private static Mat4 mountMatrix(double[] origin, double[] eulerDeg) {
        return Mat4.translation(origin[0], origin[1], origin[2])
                .mul(Mat4.rotationX(Math.toRadians(eulerDeg[0])))
                .mul(Mat4.rotationY(Math.toRadians(eulerDeg[1])))
                .mul(Mat4.rotationZ(Math.toRadians(eulerDeg[2])));
    }

    private static MeshData parseMesh(MiniJson.Obj obj) throws IOException {
        return new MeshData(
                parseVec3(requireArr(obj, "pivot")),
                parseVec3(requireArr(obj, "rest")),
                parseFaces(requireArr(obj, "faces")));
    }

    private static MiniJson.Obj requireObj(MiniJson.Obj parent, String key) throws IOException {
        MiniJson.Obj obj = parent.getObj(key);
        if (obj == null) throw new IOException("Missing JSON object field '" + key + "'");
        return obj;
    }

    private static MiniJson.Arr requireArr(MiniJson.Obj parent, String key) throws IOException {
        MiniJson.Arr arr = parent.getArr(key);
        if (arr == null) throw new IOException("Missing JSON array field '" + key + "'");
        return arr;
    }

    private static double[] parseVec3(MiniJson.Arr arr) throws IOException {
        if (arr.size() < 3) throw new IOException("Expected 3-element JSON vector");
        double x = parseFiniteDouble(arr.get(0));
        double y = parseFiniteDouble(arr.get(1));
        double z = parseFiniteDouble(arr.get(2));
        return new double[]{x, y, z};
    }

    private static double[][][] parseFaces(MiniJson.Arr arr) throws IOException {
        double[][][] faces = new double[arr.size()][3][3];
        for (int i = 0; i < arr.size(); i++) {
            MiniJson.Value rawTri = arr.get(i);
            if (!rawTri.isArr()) throw new IOException("Expected triangle array at index " + i);
            MiniJson.Arr tri = rawTri.asArr();
            if (tri.size() < 3) throw new IOException("Expected 3 vertices per triangle at index " + i);
            for (int v = 0; v < 3; v++) {
                MiniJson.Value rawPt = tri.get(v);
                if (!rawPt.isArr()) throw new IOException("Expected vertex array at triangle " + i);
                MiniJson.Arr pt = rawPt.asArr();
                if (pt.size() < 3) throw new IOException("Expected 3 coordinates per vertex at triangle " + i);
                faces[i][v][0] = parseFiniteDouble(pt.get(0));
                faces[i][v][1] = parseFiniteDouble(pt.get(1));
                faces[i][v][2] = parseFiniteDouble(pt.get(2));
            }
        }
        return faces;
    }

    private static double parseFiniteDouble(MiniJson.Value value) throws IOException {
        if (value == null || value.isNull() || !value.isPrimitive()) {
            throw new IOException("Expected numeric JSON value");
        }
        try {
            double d = value.asDouble();
            if (!Double.isFinite(d)) throw new IOException("Non-finite coordinate in console geometry JSON");
            return d;
        } catch (RuntimeException ex) {
            throw new IOException("Invalid numeric value in console geometry JSON", ex);
        }
    }

    private static Face normalizeHorizontal(Face facing) {
        if (facing == null) return Face.NORTH;
        return switch (facing) {
            case EAST, SOUTH, WEST -> facing;
            default -> Face.NORTH;
        };
    }

    private static AABB translateBounds(AABB b, double dx, double dy, double dz) {
        return new AABB(
                b.minX() + dx, b.minY() + dy, b.minZ() + dz,
                b.maxX() + dx, b.maxY() + dy, b.maxZ() + dz);
    }

    private static boolean containsInflated(AABB b, Vec p, double eps) {
        return p.x() >= b.minX() - eps && p.x() < b.maxX() + eps
                && p.y() >= b.minY() - eps && p.y() < b.maxY() + eps
                && p.z() >= b.minZ() - eps && p.z() < b.maxZ() + eps;
    }

    /** Verbatim {@code Direction.getNearest(x, y, z)} cardinal face selection. */
    private static Face nearestFace(Vec v) {
        Face best = Face.NORTH;
        double bestDot = Double.NEGATIVE_INFINITY;
        for (Face f : Face.values()) {
            double dot = v.x() * f.dx() + v.y() * f.dy() + v.z() * f.dz();
            if (dot > bestDot) {
                bestDot = dot;
                best = f;
            }
        }
        return best;
    }
}
