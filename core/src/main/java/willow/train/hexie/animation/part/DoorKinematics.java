package willow.train.hexie.animation.part;

import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.geometry.EmuDoorKinematics;

/**
 * Pure-Java verbatim door kinematics migrated from {@code CRH1DoorGeometry}, {@code CRH2DoorBlock},
 * {@code CarriageDoorParts}, and {@code ElectricFenceDoorRenderer}.
 */
public final class DoorKinematics {
    private DoorKinematics() {}

    // ---- CRH1A two-stage plug door (verbatim from CRH1DoorGeometry.java) ----

    public static final int CRH1_ANIMATION_TICKS = 5 * 20;
    public static final float CRH1_UNPLUG_PHASE = 0.25f;
    public static final double CRH1_OUTWARD_TRAVEL = 1.0 / 16.0;
    public static final double CRH1_SOUTH_TRAVEL = 20.0 / 16.0;

    /** First move 1px outward (-Z), then 20px along +/-X using smoothstep in each phase. */
    public static Vec crh1Offset(float progress, boolean mirrored) {
        float t = (float) MathClamp.clamp(progress, 0.0, 1.0);
        if (t == 0.0f) return new Vec(0.0, 0.0, 0.0);
        double outward = smoothstep(t / CRH1_UNPLUG_PHASE) * CRH1_OUTWARD_TRAVEL;
        double slide = smoothstep((t - CRH1_UNPLUG_PHASE) / (1.0f - CRH1_UNPLUG_PHASE)) * CRH1_SOUTH_TRAVEL;
        return new Vec(mirrored ? -slide : slide, 0.0, -outward);
    }

    private static double smoothstep(float value) {
        double t = MathClamp.clamp(value, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    // ---- CRH2A sliding & cab hinge doors (verbatim from CRH2DoorBlock.java) ----

    public enum Crh2DoorType {
        PASSENGER(CRH2_SLIDE_TRAVEL),
        WIDE_PASSENGER(16.1 / 16.0 - 0.1),
        CAB(0.0);

        private final double slideTravel;

        Crh2DoorType(double slideTravel) { this.slideTravel = slideTravel; }
        public double slideTravel() { return slideTravel; }
    }

    public static final double CRH2_CAB_EDGE_X = 1.0;
    public static final double CRH2_CAB_BACK_Z = 15.0 / 16.0;
    public static final double CRH2_CAB_HINGE_OUTWARD = 1.0 / 16.0;
    public static final double CRH2_CAB_HINGE_TOWARD_REFERENCE = 2.0 / 16.0;
    public static final float CRH2_CAB_OPEN_DEGREES = 90.0f;
    public static final float CRH2_ANIMATION_SPEED = 0.15f;
    public static final int CRH2_ANIMATION_TICKS = 5 * 20;
    public static final double CRH2_PASSENGER_OPENING_WIDTH = 12.1 / 16.0;
    public static final double CRH2_SLIDE_TRAVEL = CRH2_PASSENGER_OPENING_WIDTH - 0.1;

    public static float crh2AnimationCurve(float progress) {
        float p = (float) MathClamp.clamp(progress, 0.0, 1.0);
        return p * p;
    }

    public static double crh2CabHingeX(boolean mirrored) {
        double x = CRH2_CAB_EDGE_X + CRH2_CAB_HINGE_OUTWARD;
        return mirrored ? 1.0 - x : x;
    }

    public static double crh2CabHingeZ() {
        return CRH2_CAB_BACK_Z + CRH2_CAB_HINGE_TOWARD_REFERENCE;
    }

    public static float crh2CabAngleDegrees(boolean mirrored, float progress) {
        return (mirrored ? -1.0f : 1.0f) * CRH2_CAB_OPEN_DEGREES * crh2AnimationCurve(progress);
    }

    public static double crh2SlideOffset(Crh2DoorType type, boolean mirrored, boolean reverse, float progress) {
        double offset = type.slideTravel() * crh2AnimationCurve(progress);
        boolean negative = type == Crh2DoorType.WIDE_PASSENGER
                || (type == Crh2DoorType.PASSENGER && reverse);
        return mirrored != negative ? -offset : offset;
    }

    public static Mat4 crh2LeafTransform(Crh2DoorType type, boolean mirrored, boolean reverse, float progress) {
        if (type != Crh2DoorType.CAB) {
            return Mat4.translation(crh2SlideOffset(type, mirrored, reverse, progress), 0.0, 0.0);
        }
        double hx = crh2CabHingeX(mirrored);
        double hz = crh2CabHingeZ();
        return Mat4.translation(hx, 0.0, hz)
                .mul(Mat4.rotationY(Math.toRadians(crh2CabAngleDegrees(mirrored, progress))))
                .mul(Mat4.translation(-hx, 0.0, -hz));
    }

    // ---- Legacy two-part sliding/hinge carriage doors (verbatim from CarriageDoorParts.java) ----

    public static final float LEGACY_SLIDE_FIRST_PHASE = 0.4f;

    public static Mat4 legacyTwoPartDoorTransform(boolean slideDoor, boolean leftSide, float progress) {
        float p = (float) MathClamp.clamp(progress, 0.0, 1.0);
        if (slideDoor) {
            if (p > LEGACY_SLIDE_FIRST_PHASE) {
                double offset = 0.2 + (p - LEGACY_SLIDE_FIRST_PHASE) / (1.0 - LEGACY_SLIDE_FIRST_PHASE) * 0.7;
                return Mat4.translation(leftSide ? offset : -offset, 0.0, -0.2);
            }
            return Mat4.translation(p * (leftSide ? 0.2 : -0.2), 0.0, (p / LEGACY_SLIDE_FIRST_PHASE) * -0.2);
        }
        return Mat4.rotationY(Math.toRadians(p * (leftSide ? 90.0 : -90.0)));
    }

    // ---- Electric fence door chaser step (verbatim from ElectricFenceDoorRenderer.java) ----

    public static final float ELECTRIC_FENCE_STEP = 0.005f;
    public static final float ELECTRIC_FENCE_MIN_OFFSET = 0.0f;
    public static final float ELECTRIC_FENCE_MAX_OFFSET = 0.80f;

    /** Advances electric fence door offset by {@code STEP = 0.005f} within {@code [0.0f, 0.80f]}. */
    public static float stepElectricFence(float current, boolean open) {
        float target = open ? ELECTRIC_FENCE_MAX_OFFSET : ELECTRIC_FENCE_MIN_OFFSET;
        if (current < target) return Math.min(target, current + ELECTRIC_FENCE_STEP);
        return Math.max(target, current - ELECTRIC_FENCE_STEP);
    }

    /**
     * Exact discrete tick-grid advancement verbatim from {@code CustomRenderedDoorEntity.tickProgress},
     * {@code CRH1DoorMovement}, and {@code CRH2DoorMovement}.
     */
    public static float stepDiscreteTick(float previous, boolean open, int durationTicks) {
        return EmuDoorKinematics.stepDiscreteTick(previous, open, durationTicks);
    }

    /**
     * Exact per-tick door advancement unifying discrete 100-tick EMU doors ({@code CRH1DoorMovement},
     * {@code CRH2DoorMovement}) with continuous linear doors ({@code CustomRenderedDoorEntity},
     * {@code OBJRenderableEndFaceEntity}, {@code CouplerBlockEntityBase}).
     */
    public static float stepDoorTick(String blockPath, float previous, boolean open) {
        if ("crh1a_psg_door".equals(blockPath)
                || "crh2a_passenger_door".equals(blockPath)
                || "crh2a_passenger_door_wide".equals(blockPath)) {
            return stepDiscreteTick(previous, open, CRH1_ANIMATION_TICKS);
        }
        float target = open ? 1.0f : 0.0f;
        float speed = stepPerTick(blockPath);
        double currD = previous;
        double targetD = target;
        if (Math.abs(targetD - currD) < 1.0e-5) return target;
        return (float) (currD + MathClamp.clamp(targetD - currD, -speed, speed));
    }

    /**
     * Exact per-tick Model Workbench door advancement verbatim from {@code ModelWorkbenchDoorMovement}:
     * {@code duration = Math.max(2, durationTicks)}, {@code step = 1.0f / duration}.
     */
    public static float stepWorkbenchDoor(float previous, boolean open, int durationTicks) {
        int duration = Math.max(2, durationTicks);
        float step = 1.0f / duration;
        return open ? Math.min(1.0f, previous + step) : Math.max(0.0f, previous - step);
    }

    /** Exact per-tick animation step speed verbatim for every HeXie door &amp; end-face door type. */
    public static float stepPerTick(String blockPath) {
        if (blockPath == null) return 0.15f;
        if (blockPath.equals("crh1a_psg_door") || blockPath.equals("crh2a_passenger_door")
                || blockPath.equals("crh2a_passenger_door_wide")) {
            return 1.0f / CRH1_ANIMATION_TICKS; // 0.01f (100 ticks / 5s)
        }
        if (blockPath.equals("carriage25g_endface_dc600")) {
            return 0.10f; // CouplerBlockEntityBase coverProgress step
        }
        if (blockPath.contains("sliding_door") || blockPath.startsWith("end_face_marshalled_cr200j")) {
            return 0.075f; // Legacy sliding & OBJ end-face doors
        }
        return CRH2_ANIMATION_SPEED; // 0.15f (CRH2A cab & legacy hinged doors)
    }
}
