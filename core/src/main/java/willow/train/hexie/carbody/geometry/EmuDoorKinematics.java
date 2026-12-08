package willow.train.hexie.carbody.geometry;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java 17 CRH1A and CRH2A EMU door kinematics, animation curves, and exact collision/interaction geometry.
 *
 * <p>Verbatim port of {@code CRH1DoorGeometry}, {@code CRH2DoorBlock}, and the CRH1/CRH2 door sections of
 * {@code EmuCollision}, {@code EmuBlockInteract}, and {@code CustomRenderedDoorEntity} from {@code H:\hexie}.
 * Contains zero Minecraft, NeoForge, JOML, or Gson dependencies so both {@code :core} animation/rendering and
 * thin platform block adapters share a single authoritative source of truth.
 */
public final class EmuDoorKinematics {

    // ---- Shared 100-tick EMU passenger door animation constants ----

    /** Full CRH1A plug-sliding door travel duration: 5 seconds at 20 TPS (100 ticks). */
    public static final int CRH1_ANIM_TICKS = 5 * 20;

    /** Full CRH2A passenger sliding door travel duration: 5 seconds at 20 TPS (100 ticks). */
    public static final int CRH2_ANIM_TICKS = 5 * 20;

    // ---- CRH1A two-phase outward-plug + longitudinal-slide door constants (CRH1DoorGeometry) ----

    /** Fraction of the 100-tick cycle spent unplugging outward before sliding longitudinally. */
    public static final float CRH1_UNPLUG_PHASE = 0.25f;

    /** Outward plug travel in blocks (1 pixel = 1/16 block along north-facing -Z). */
    public static final double CRH1_OUTWARD_TRAVEL = 1.0 / 16.0;

    /** Longitudinal slide travel in blocks (20 pixels = 20/16 block along north-facing +/-X). */
    public static final double CRH1_SOUTH_TRAVEL = 20.0 / 16.0;

    /** North-facing model render bounds encompassing both columns and the full open leaf sweep. */
    public static final AABB CRH1_RENDER_BOUNDS = new AABB(
            -15.0 / 16.0, -15.7 / 16.0, 12.4 / 16.0,
            47.0 / 16.0, 44.0 / 16.0, 33.0 / 16.0);

    /** North-facing unmirrored closed leaf box across the 2-column CRH1A door span [0, 2]. */
    public static final AABB CRH1_LEAF = new AABB(
            5.0 / 16.0, 0.0, 13.4 / 16.0,
            27.0 / 16.0, 2.0, 17.0 / 16.0);

    /** North-facing unmirrored left and right door jamb boxes across [0, 2]. */
    public static final List<AABB> CRH1_JAMBS = List.of(
            new AABB(0.0, 0.0, 13.4 / 16.0, 5.0 / 16.0, 2.0, 17.0 / 16.0),
            new AABB(27.0 / 16.0, 0.0, 13.4 / 16.0, 2.0, 2.0, 17.0 / 16.0));

    /** North-facing unmirrored fixed collision boxes: both jambs, upper lintel apron, and lower skirt apron. */
    public static final List<AABB> CRH1_FIXED = List.of(
            CRH1_JAMBS.get(0),
            CRH1_JAMBS.get(1),
            new AABB(0.0, 2.0, 14.2 / 16.0, 2.0, 44.0 / 16.0, 2.0),
            new AABB(0.0, -15.7 / 16.0, 15.4 / 16.0, 2.0, 0.0, 33.0 / 16.0));

    // ---- CRH2A sliding passenger & hinged cab door constants (CRH2DoorBlock) ----

    public static final double CRH2_CAB_EDGE_X = 1.0;
    public static final double CRH2_CAB_BACK_Z = 15.0 / 16.0;
    public static final double CRH2_CAB_HINGE_OUTWARD = 1.0 / 16.0;
    public static final double CRH2_CAB_HINGE_TOWARD_REFERENCE = 2.0 / 16.0;
    public static final float CRH2_CAB_OPEN_DEGREES = 90.0f;
    public static final float CRH2_ANIMATION_SPEED = 0.15f;
    public static final double CRH2_PASSENGER_OPENING_WIDTH = 12.1 / 16.0;
    public static final double CRH2_SLIDE_TRAVEL = CRH2_PASSENGER_OPENING_WIDTH - 0.1;
    public static final double CRH2_WIDE_PASSENGER_WIDTH = 16.1 / 16.0;
    public static final double CRH2_WIDE_SLIDE_TRAVEL = CRH2_WIDE_PASSENGER_WIDTH - 0.1;
    public static final double CRH2_PASSENGER_OPEN_TRIGGER_EXTENSION = 1.0 / 16.0;
    public static final double CRH2_PASSENGER_HEIGHT = 29.8 / 16.0;

    /** North-facing closed collision slab shared by all CRH2A door variants (13..17 px along Z). */
    public static final AABB CRH2_CLOSED_COLLISION = new AABB(
            0.0, 0.0, 13.0 / 16.0,
            1.0, 1.0, 17.0 / 16.0);

    private static final AABB CRH2_CAB_SECTION_LOWER = new AABB(
            7.0 / 16.0, 2.0 / 16.0, 13.7 / 16.0,
            1.0, 1.0, 14.7 / 16.0);

    private static final AABB CRH2_CAB_SECTION_UPPER = new AABB(
            7.0 / 16.0, 1.0, 13.7 / 16.0,
            1.0, 28.4 / 16.0, 15.0 / 16.0);

    private static final AABB UNIT_BLOCK = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);

    /** CRH2A door variants with exact authored model prefixes and slide travel distances. */
    public enum Crh2DoorType {
        PASSENGER("crh2a_passenger_door", CRH2_SLIDE_TRAVEL),
        WIDE_PASSENGER("crh2a_passenger_door_wide", CRH2_WIDE_SLIDE_TRAVEL),
        CAB("crh2a_cab_door", 0.0);

        private final String modelName;
        private final double slideTravel;

        Crh2DoorType(String modelName, double slideTravel) {
            this.modelName = modelName;
            this.slideTravel = slideTravel;
        }

        public String modelName() {
            return modelName;
        }

        public double slideTravel() {
            return slideTravel;
        }

        public boolean isSlideDoor() {
            return this != CAB;
        }

        public boolean supportsPassengerFrame() {
            return this == PASSENGER;
        }

        /** Cab door uses continuous chaser speed {@link #CRH2_ANIMATION_SPEED} (duration 0); passenger doors use 100 ticks. */
        public int animationDurationTicks() {
            return this == CAB ? 0 : CRH2_ANIM_TICKS;
        }
    }

    private EmuDoorKinematics() {}

    // ---- Discrete tick stepping (verbatim from CustomRenderedDoorEntity.tickProgress) ----

    /**
     * Advances linear door progress on a discrete {@code durationTicks} grid so fractional float accumulation
     * cannot add an extra endpoint tick on either open or close.
     */
    public static float stepDiscreteTick(float previous, boolean open, int durationTicks) {
        if (durationTicks <= 0) {
            throw new IllegalArgumentException("Animation duration must be positive: " + durationTicks);
        }
        int tick = MathClamp.clamp(Math.round(previous * durationTicks) + (open ? 1 : -1), 0, durationTicks);
        return tick / (float) durationTicks;
    }

    // ---- CRH1A Kinematics & Geometry ----

    /**
     * Computes the exact CRH1A 2-phase door leaf translation in north-facing local block coordinates.
     *
     * <p>Phase 1 ({@code [0, 0.25]}): moves 1/16 block outward along {@code -Z} via cubic smoothstep.
     * Phase 2 ({@code [0.25, 1.0]}): slides 20/16 block longitudinally along {@code +X} (or {@code -X} when mirrored)
     * via cubic smoothstep.
     */
    public static Vec crh1LeafOffset(float progress, boolean mirrored) {
        float t = MathClamp.clamp(progress, 0.0f, 1.0f);
        if (t == 0.0f) {
            return Vec.ZERO;
        }
        double outward = smoothstep(t / CRH1_UNPLUG_PHASE) * CRH1_OUTWARD_TRAVEL;
        double slide = smoothstep((t - CRH1_UNPLUG_PHASE) / (1.0f - CRH1_UNPLUG_PHASE)) * CRH1_SOUTH_TRAVEL;
        return new Vec(mirrored ? -slide : slide, 0.0, -outward);
    }

    /** Returns the CRH1A door leaf local translation matrix in north-facing space. */
    public static Mat4 crh1LeafTransform(float progress, boolean mirrored) {
        return Mat4.translation(crh1LeafOffset(progress, mirrored));
    }

    /** Mirrors a north-facing CRH1A box across the 2-column centerline {@code x = 1.0} ({@code x -> 2 - x}). */
    public static AABB mirrorCrh1Box(AABB box, boolean mirrored) {
        Objects.requireNonNull(box, "box");
        return mirrored
                ? new AABB(2.0 - box.maxX(), box.minY(), box.minZ(), 2.0 - box.minX(), box.maxY(), box.maxZ())
                : box;
    }

    /**
     * Computes CRH1A door boxes clipped to the specified column ({@code 0} = root column, {@code 1} = right member column)
     * in lower-root coordinates (full vertical height).
     *
     * <p>When {@code collision} is {@code true}, returns {@link #CRH1_FIXED} plus {@link #CRH1_LEAF} whenever
     * {@code openProgress < 1.0f}, mirrored, rotated by {@code facing}, and clipped to column {@code [columnIndex, columnIndex + 1]}.
     * When {@code collision} is {@code false}, returns {@link #CRH1_JAMBS} plus {@link #CRH1_LEAF} shifted by
     * {@link #crh1LeafOffset(float, boolean)}, mirrored, rotated by {@code facing}, and clipped to {@code columnIndex}
     * (pass {@code columnIndex < 0} for unclipped full-door interaction boxes).
     */
    public static List<AABB> crh1ColumnBoxes(int columnIndex, Face facing, boolean mirrored,
                                             float openProgress, boolean collision) {
        Objects.requireNonNull(facing, "facing");
        List<AABB> transformed;
        if (collision) {
            boolean fullyOpen = openProgress >= 1.0f;
            transformed = new ArrayList<>(CRH1_FIXED.size() + (fullyOpen ? 0 : 1));
            for (AABB fixed : CRH1_FIXED) {
                transformed.add(transformCrh1Box(fixed, facing, mirrored));
            }
            if (!fullyOpen) {
                transformed.add(transformCrh1Box(CRH1_LEAF, facing, mirrored));
            }
        } else {
            transformed = crh1InteractionBoxesAt(facing, mirrored, openProgress);
        }
        if (columnIndex < 0) {
            return List.copyOf(transformed);
        }
        AABB columnRegion = BlockRotation.rotate(
                new AABB(columnIndex, -1.0, -4.0, columnIndex + 1.0, 3.0, 4.0), facing);
        return clipAll(transformed, columnRegion, 0.0, 0.0, 0.0);
    }

    /**
     * Full 2-high unclipped CRH1A interaction boxes in lower-root coordinates matching
     * {@code EmuCollision.ForCRH1DoorBlock.interactionShape(state, open)}.
     */
    public static List<AABB> crh1InteractionBoxes(Face facing, boolean mirrored, boolean open) {
        Objects.requireNonNull(facing, "facing");
        return List.copyOf(crh1InteractionBoxesAt(facing, mirrored, open ? 1.0f : 0.0f));
    }

    /**
     * Half-sliced CRH1A outline boxes in the queried lower/upper block's local coordinates matching
     * {@code EmuCollision.ForCRH1DoorBlock.getShape(...)}.
     */
    public static List<AABB> crh1HalfOutlineBoxes(Face facing, boolean mirrored, boolean upper, boolean open) {
        return sliceCrh1Half(crh1InteractionBoxes(facing, mirrored, open), upper);
    }

    /**
     * CRH1A right-column member outline boxes in the member block's local coordinates, matching
     * {@code EmuCollision.ForCRH1DoorMemberBlock.getShape(...)}.
     */
    public static List<AABB> crh1MemberOutlineBoxes(Face facing, boolean mirrored, boolean upper, boolean open) {
        Face right = clockwise(facing);
        List<AABB> shifted = translateAll(crh1HalfOutlineBoxes(facing, mirrored, upper, open),
                -right.dx(), 0.0, -right.dz());
        return clipAll(shifted, UNIT_BLOCK, 0.0, 0.0, 0.0);
    }

    /**
     * Half-sliced, column-clipped CRH1A collision boxes in the lower/upper root block's X/Z frame matching
     * {@code EmuCollision.ForCRH1DoorBlock.collisionCellShape(..., column)}.
     */
    public static List<AABB> crh1CollisionCellBoxes(int columnIndex, Face facing, boolean mirrored,
                                                    boolean upper, boolean open) {
        Objects.requireNonNull(facing, "facing");
        List<AABB> raw = new ArrayList<>(CRH1_FIXED.size() + (open ? 0 : 1));
        for (AABB fixed : CRH1_FIXED) {
            raw.add(transformCrh1Box(fixed, facing, mirrored));
        }
        if (!open) {
            raw.add(transformCrh1Box(CRH1_LEAF, facing, mirrored));
        }
        List<AABB> half = sliceCrh1Half(raw, upper);
        AABB columnRegion = BlockRotation.rotate(
                new AABB(columnIndex, -1.0, -4.0, columnIndex + 1.0, 3.0, 4.0), facing);
        return clipAll(half, columnRegion, 0.0, 0.0, 0.0);
    }

    /**
     * CRH1A right-column member collision boxes in the member block's local coordinates matching
     * {@code EmuCollision.ForCRH1DoorMemberBlock.getCollisionShape(...)}.
     */
    public static List<AABB> crh1MemberCollisionBoxes(Face facing, boolean mirrored, boolean upper, boolean open) {
        Face right = clockwise(facing);
        return translateAll(crh1CollisionCellBoxes(1, facing, mirrored, upper, open),
                -right.dx(), 0.0, -right.dz());
    }

    /**
     * Vertically slices CRH1A boxes verbatim to {@code EmuCollision.ForCRH1DoorBlock.half(shape, upper)}:
     * lower half retains {@code y in [-1, 1]} (preserving the lower skirt apron {@code -15.7/16..0});
     * upper half retains {@code y in [1, 3]} shifted by {@code -1} (preserving the upper lintel {@code 2..44/16}).
     */
    public static List<AABB> sliceCrh1Half(List<AABB> boxes, boolean upper) {
        Objects.requireNonNull(boxes, "boxes");
        double yShift = upper ? -1.0 : 0.0;
        AABB slab = new AABB(-4.0, upper ? 1.0 : -1.0, -4.0, 4.0, upper ? 3.0 : 1.0, 4.0);
        return clipAll(boxes, slab, 0.0, yShift, 0.0);
    }

    /** Model render bounds rotated for {@code facing} and shifted down 1 block for the upper half. */
    public static AABB crh1RenderBounds(Face facing, boolean upper) {
        Objects.requireNonNull(facing, "facing");
        AABB rotated = BlockRotation.rotate(CRH1_RENDER_BOUNDS, facing);
        return upper ? translateBox(rotated, 0.0, -1.0, 0.0) : rotated;
    }

    /** Control picking bounds matching {@code EmuBlockInteract.ForCRH1DoorBlock.controlBounds}. */
    public static AABB crh1ControlBounds(Face facing, boolean mirrored, boolean upper) {
        Objects.requireNonNull(facing, "facing");
        if (upper) {
            return UNIT_BLOCK;
        }
        AABB combined = unionAll(crh1InteractionBoxes(facing, mirrored, false));
        AABB openBounds = unionAll(crh1InteractionBoxes(facing, mirrored, true));
        return union(combined, openBounds);
    }

    // ---- CRH2A Kinematics & Geometry ----

    /** Quadratic acceleration curve verbatim to {@code CRH2DoorBlock.animationCurve(progress)}. */
    public static float crh2AnimationCurve(float progress) {
        float p = MathClamp.clamp(progress, 0.0f, 1.0f);
        return p * p;
    }

    /**
     * Computes exact CRH2A sliding door leaf X-offset in north-facing local coordinates matching
     * {@code CRH2DoorBlock.slideOffset(mirrored, reverse, progress)}.
     */
    public static double crh2SlideOffset(Crh2DoorType type, boolean mirrored, boolean reverse, float progress) {
        Objects.requireNonNull(type, "type");
        double offset = type.slideTravel() * crh2AnimationCurve(progress);
        if (offset == 0.0) {
            return 0.0;
        }
        boolean negative = type == Crh2DoorType.WIDE_PASSENGER
                || (type == Crh2DoorType.PASSENGER && reverse);
        return mirrored != negative ? -offset : offset;
    }

    /** Exact CRH2A cab door hinge pivot X coordinate in north-facing local block space. */
    public static double crh2CabHingeX(boolean mirrored) {
        double x = CRH2_CAB_EDGE_X + CRH2_CAB_HINGE_OUTWARD;
        return mirrored ? 1.0 - x : x;
    }

    /** Exact CRH2A cab door hinge pivot Z coordinate in north-facing local block space. */
    public static double crh2CabHingeZ() {
        return CRH2_CAB_BACK_Z + CRH2_CAB_HINGE_TOWARD_REFERENCE;
    }

    /** Exact CRH2A cab door hinge pivot point {@code (hingeX, 0, hingeZ)} in north-facing space. */
    public static Vec crh2CabHinge(boolean mirrored) {
        return new Vec(crh2CabHingeX(mirrored), 0.0, crh2CabHingeZ());
    }

    /** Exact CRH2A cab door swing angle in degrees ({@code ±90° * progress²}). */
    public static float crh2CabAngleDegrees(boolean mirrored, float progress) {
        float angle = (mirrored ? -1.0f : 1.0f) * CRH2_CAB_OPEN_DEGREES * crh2AnimationCurve(progress);
        return angle == 0.0f ? 0.0f : angle;
    }

    /** Returns the CRH2A door leaf local transform matrix (slide translation or cab hinge Y-rotation). */
    public static Mat4 crh2LeafTransform(Crh2DoorType type, boolean mirrored, boolean reverse, float progress) {
        Objects.requireNonNull(type, "type");
        if (type != Crh2DoorType.CAB) {
            return Mat4.translation(crh2SlideOffset(type, mirrored, reverse, progress), 0.0, 0.0);
        }
        double hx = crh2CabHingeX(mirrored);
        double hz = crh2CabHingeZ();
        return Mat4.translation(hx, 0.0, hz)
                .mul(Mat4.rotationY(Math.toRadians(crh2CabAngleDegrees(mirrored, progress))))
                .mul(Mat4.translation(-hx, 0.0, -hz));
    }

    /**
     * Transforms a north-facing CRH2A cab door point around the cab hinge pivot verbatim to
     * {@code EmuCollision.ForCRH2DoorBlock.cabLeafPoint(point, mirrored, progress)}.
     */
    public static Vec crh2CabLeafPoint(Vec point, boolean mirrored, float progress) {
        Objects.requireNonNull(point, "point");
        double hx = crh2CabHingeX(mirrored);
        double hz = crh2CabHingeZ();
        double x = (mirrored ? 1.0 - point.x() : point.x()) - hx;
        double z = point.z() - hz;
        double angle = Math.toRadians(crh2CabAngleDegrees(mirrored, progress));
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        return new Vec(
                hx + cos * x + sin * z,
                point.y(),
                hz - sin * x + cos * z);
    }

    /**
     * Computes exact CRH2A cab door leaf boxes for an arbitrary {@code progress} in lower-root coordinates
     * matching {@code EmuCollision.ForCRH2DoorBlock.cabLeafShape(...)}.
     */
    public static List<AABB> crh2CabLeafBoxes(Face facing, boolean mirrored, float progress) {
        Objects.requireNonNull(facing, "facing");
        List<AABB> out = new ArrayList<>(2);
        for (AABB section : new AABB[]{CRH2_CAB_SECTION_LOWER, CRH2_CAB_SECTION_UPPER}) {
            double minX = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double minZ = Double.POSITIVE_INFINITY;
            double maxZ = Double.NEGATIVE_INFINITY;
            for (double px : new double[]{section.minX(), section.maxX()}) {
                for (double pz : new double[]{section.minZ(), section.maxZ()}) {
                    Vec p = BlockRotation.rotate(
                            crh2CabLeafPoint(new Vec(px, 0.0, pz), mirrored, progress), facing);
                    if (p.x() < minX) minX = p.x();
                    if (p.x() > maxX) maxX = p.x();
                    if (p.z() < minZ) minZ = p.z();
                    if (p.z() > maxZ) maxZ = p.z();
                }
            }
            out.add(new AABB(minX, section.minY(), minZ, maxX, section.maxY(), maxZ));
        }
        return List.copyOf(out);
    }

    /**
     * Full 2-high CRH2A interaction boxes in lower-root coordinates matching
     * {@code EmuCollision.ForCRH2DoorBlock.buildInteractionShape(...)}.
     */
    public static List<AABB> crh2InteractionBoxes(Crh2DoorType type, Face facing, boolean mirrored,
                                                  boolean open, boolean reverse) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(facing, "facing");
        boolean effectiveReverse = reverse && type == Crh2DoorType.PASSENGER;
        if (type == Crh2DoorType.CAB) {
            return crh2CabLeafBoxes(facing, mirrored, open ? 1.0f : 0.0f);
        }
        double width = CRH2_PASSENGER_OPENING_WIDTH;
        List<AABB> boxes = new ArrayList<>(4);
        // Both passenger variants share the narrow frame's interaction geometry.
        boxes.add(transformUnitBox(facing, mirrored,
                new AABB(width, 0.0, 13.3 / 16.0, 1.0, 2.0, 14.7 / 16.0)));
        boxes.add(transformUnitBox(facing, mirrored,
                new AABB(0.0, CRH2_PASSENGER_HEIGHT, 13.3 / 16.0, width, 2.0, 14.7 / 16.0)));
        if (open) {
            double travel = crh2SlideOffset(type, false, effectiveReverse, 1.0f);
            double leafWidth = type == Crh2DoorType.WIDE_PASSENGER ? CRH2_WIDE_PASSENGER_WIDTH : width;
            double minX = Math.max(0.0, travel - CRH2_PASSENGER_OPEN_TRIGGER_EXTENSION);
            double maxX = Math.min(leafWidth, leafWidth + travel + CRH2_PASSENGER_OPEN_TRIGGER_EXTENSION);
            if (maxX > minX) {
                boxes.add(transformUnitBox(facing, mirrored,
                        new AABB(minX, 0.0, 13.3 / 16.0, maxX, CRH2_PASSENGER_HEIGHT, 14.7 / 16.0)));
            }
        } else {
            boxes.add(transformUnitBox(facing, mirrored,
                    new AABB(0.0, 0.0, 13.3 / 16.0, width, 1.0, 14.3 / 16.0)));
            boxes.add(transformUnitBox(facing, mirrored,
                    new AABB(0.0, 1.0, 13.3 / 16.0, width, CRH2_PASSENGER_HEIGHT, 14.7 / 16.0)));
        }
        return List.copyOf(boxes);
    }

    /**
     * Exact CRH2A outline or collision boxes for the queried half block in that block's local coordinates,
     * matching {@code EmuCollision.ForCRH2DoorBlock.getCollisionShape} and {@code getShape}.
     */
    public static List<AABB> crh2DoorBoxes(Crh2DoorType type, Face facing, boolean mirrored,
                                           boolean upper, boolean open, boolean reverse, boolean collision) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(facing, "facing");
        if (collision) {
            return open ? List.of() : List.of(BlockRotation.rotate(CRH2_CLOSED_COLLISION, facing));
        }
        List<AABB> full = crh2InteractionBoxes(type, facing, mirrored, open, reverse);
        double y = upper ? 1.0 : 0.0;
        AABB slab = new AABB(-4.0, y, -4.0, 4.0, y + 1.0, 4.0);
        return clipAll(full, slab, 0.0, -y, 0.0);
    }

    // ---- Shared placement / directional helpers ----

    /**
     * Determines whether a block-placement click should select the right hinge side verbatim to
     * {@code EmuPlacement.ForCRH1DoorBlock} and {@code EmuPlacement.ForCRH2DoorBlock}.
     *
     * @param facing    horizontal door facing
     * @param localHitX click X relative to block corner ({@code clickX - posX})
     * @param localHitZ click Z relative to block corner ({@code clickZ - posZ})
     * @param slideDoor {@code true} for CRH1A and CRH2A passenger/wide sliding doors; {@code false} for CRH2A cab door
     */
    public static boolean isRightHingeForClick(Face facing, double localHitX, double localHitZ, boolean slideDoor) {
        Face right = clockwise(facing);
        double side = (localHitX - 0.5) * right.dx() + (localHitZ - 0.5) * right.dz();
        return slideDoor ? side > 0.0 : side < 0.0;
    }

    /** Returns the horizontal clockwise neighbor face (NORTH -> EAST -> SOUTH -> WEST -> NORTH). */
    public static Face clockwise(Face facing) {
        Objects.requireNonNull(facing, "facing");
        return switch (facing) {
            case NORTH -> Face.EAST;
            case EAST -> Face.SOUTH;
            case SOUTH -> Face.WEST;
            case WEST -> Face.NORTH;
            default -> Face.EAST;
        };
    }

    // ---- Internal geometry helpers ----

    private static double smoothstep(float value) {
        double t = MathClamp.clamp((double) value, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static AABB transformCrh1Box(AABB northBox, Face facing, boolean mirrored) {
        return BlockRotation.rotate(mirrorCrh1Box(northBox, mirrored), facing);
    }

    private static AABB transformUnitBox(Face facing, boolean mirrored, AABB northBox) {
        AABB m = mirrored
                ? new AABB(1.0 - northBox.maxX(), northBox.minY(), northBox.minZ(),
                           1.0 - northBox.minX(), northBox.maxY(), northBox.maxZ())
                : northBox;
        return BlockRotation.rotate(m, facing);
    }

    private static List<AABB> crh1InteractionBoxesAt(Face facing, boolean mirrored, float progress) {
        List<AABB> out = new ArrayList<>(CRH1_JAMBS.size() + 1);
        for (AABB jamb : CRH1_JAMBS) {
            out.add(transformCrh1Box(jamb, facing, mirrored));
        }
        Vec shift = crh1LeafOffset(progress, false);
        AABB shiftedLeaf = translateBox(CRH1_LEAF, shift.x(), shift.y(), shift.z());
        out.add(transformCrh1Box(shiftedLeaf, facing, mirrored));
        return out;
    }

    private static AABB translateBox(AABB b, double dx, double dy, double dz) {
        return new AABB(b.minX() + dx, b.minY() + dy, b.minZ() + dz,
                        b.maxX() + dx, b.maxY() + dy, b.maxZ() + dz);
    }

    private static List<AABB> translateAll(List<AABB> boxes, double dx, double dy, double dz) {
        if (dx == 0.0 && dy == 0.0 && dz == 0.0) {
            return boxes;
        }
        List<AABB> out = new ArrayList<>(boxes.size());
        for (AABB b : boxes) {
            out.add(translateBox(b, dx, dy, dz));
        }
        return List.copyOf(out);
    }

    private static List<AABB> clipAll(List<AABB> boxes, AABB clip, double shiftX, double shiftY, double shiftZ) {
        List<AABB> out = new ArrayList<>(boxes.size());
        for (AABB b : boxes) {
            AABB clipped = intersectBox(b, clip);
            if (clipped != null) {
                out.add(shiftX == 0.0 && shiftY == 0.0 && shiftZ == 0.0
                        ? clipped
                        : translateBox(clipped, shiftX, shiftY, shiftZ));
            }
        }
        return List.copyOf(out);
    }

    private static AABB intersectBox(AABB a, AABB b) {
        double minX = Math.max(a.minX(), b.minX());
        double minY = Math.max(a.minY(), b.minY());
        double minZ = Math.max(a.minZ(), b.minZ());
        double maxX = Math.min(a.maxX(), b.maxX());
        double maxY = Math.min(a.maxY(), b.maxY());
        double maxZ = Math.min(a.maxZ(), b.maxZ());
        if (maxX <= minX || maxY <= minY || maxZ <= minZ) {
            return null;
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static AABB unionAll(List<AABB> boxes) {
        AABB acc = null;
        for (AABB b : boxes) {
            acc = acc == null ? b : union(acc, b);
        }
        return acc == null ? UNIT_BLOCK : acc;
    }

    private static AABB union(AABB a, AABB b) {
        return new AABB(
                Math.min(a.minX(), b.minX()),
                Math.min(a.minY(), b.minY()),
                Math.min(a.minZ(), b.minZ()),
                Math.max(a.maxX(), b.maxX()),
                Math.max(a.maxY(), b.maxY()),
                Math.max(a.maxZ(), b.maxZ()));
    }
}
