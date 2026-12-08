package willow.train.hexie.animation.coupler;

import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java verbatim port of legacy {@code CoveredCouplerRenderer} symmetric cover pivots
 * and {@code CRH1HeadAnimation} / {@code CRH1HeadCouplerRenderer} phased nose-cover + telescoping coupler kinematics.
 */
public final class CouplerCoverKinematics {
    public static final double CRH1_DURATION_TICKS = 32.0;
    public static final double CRH1_EXTENSION_METERS = 0.350;

    private CouplerCoverKinematics() {}

    /** Symmetric hinged cover transform pivoting around {@code (coverAxisX, 0, coverAxisZ)}. */
    public static Mat4 hingedCover(double coverAxisX, double coverAxisZ, double openingAngleDeg,
                                   double progress, boolean leftSide) {
        double p = MathClamp.clamp(progress, 0.0, 1.0);
        double deg = (leftSide ? 1.0 : -1.0) * openingAngleDeg * p;
        return Mat4.translation(coverAxisX, 0.0, coverAxisZ)
                .mul(Mat4.rotationY(Math.toRadians(deg)))
                .mul(Mat4.translation(-coverAxisX, 0.0, -coverAxisZ));
    }

    /** Coupler arm offset shifting model origin to the vertical solver pivot axis. */
    public static Mat4 armAtAxis(Vec armOrigin) {
        return Mat4.translation(-armOrigin.x(), -armOrigin.y(), -armOrigin.z());
    }

    // ---- CRH1A Head phased cover & telescoping coupler timeline ----

    public record Crh1Timeline(float fromProgress, long startTick, boolean targetOpen) {
        public float progressAt(double currentTick) {
            float target = targetOpen ? 1.0f : 0.0f;
            float from = (float) MathClamp.clamp(fromProgress, 0.0, 1.0);
            double elapsed = Math.max(0.0, currentTick - startTick);
            float step = (float) (elapsed / CRH1_DURATION_TICKS);
            if (from < target) return Math.min(target, from + step);
            return Math.max(target, from - step);
        }

        public boolean readyAt(double currentTick) {
            return targetOpen && crh1Extension(progressAt(currentTick)) >= 1.0f;
        }
    }

    /** Phase 1 [0.000, 0.125]: withdraw nose covers straight back by 1/16 block. */
    public static float crh1Withdraw(float progress) {
        return (float) MathClamp.clamp(progress / 0.125f, 0.0, 1.0);
    }

    /** Phase 2 [0.125, 0.750]: translate & tilt upper/lower covers open. */
    public static float crh1Open(float progress) {
        return (float) MathClamp.clamp((progress - 0.125f) / 0.625f, 0.0, 1.0);
    }

    /** Phase 3 [0.750, 1.000]: telescope coupler front outward by {@link #CRH1_EXTENSION_METERS}. */
    public static float crh1Extension(float progress) {
        return (float) MathClamp.clamp((progress - 0.75f) / 0.25f, 0.0, 1.0);
    }

    public static Mat4 crh1LowerCoverTransform(Vec lowerDelta, float progress) {
        float open = crh1Open(progress);
        float back = crh1Withdraw(progress);
        return Mat4.translation(
                lowerDelta.x() * open,
                lowerDelta.y() * open,
                back / 16.0 + (lowerDelta.z() - 1.0 / 16.0) * open);
    }

    public static Mat4 crh1UpperCoverTransform(Vec upperDelta, Vec upperPivot, double upperAngleDeg, float progress) {
        float open = crh1Open(progress);
        float back = crh1Withdraw(progress);
        return Mat4.translation(
                        upperDelta.x() * open,
                        upperDelta.y() * open,
                        back / 16.0 + (upperDelta.z() - 1.0 / 16.0) * open)
                .mul(Mat4.translation(upperPivot))
                .mul(Mat4.rotationX(Math.toRadians(upperAngleDeg * open)))
                .mul(Mat4.translation(-upperPivot.x(), -upperPivot.y(), -upperPivot.z()));
    }

    public static Mat4 crh1CouplerFrontTransform(Vec armOrigin, boolean originAtAxis, float progress) {
        Mat4 base = originAtAxis ? armAtAxis(armOrigin) : Mat4.IDENTITY;
        return base.mul(Mat4.translation(0.0, 0.0, -CRH1_EXTENSION_METERS * crh1Extension(progress)));
    }
}
