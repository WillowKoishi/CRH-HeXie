package willow.train.hexie.animation.bogey;

import java.util.Objects;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Pure-Java port of legacy {@code BogeyLinkTransform}, {@code BogeySuspensionPose}, and {@code SS7DTractionLink}.
 * Preserves every exact constant, tolerance, mirror conjugation, and axial stretch formula.
 */
public final class BogeyLinkMath {
    /** Exact mechanical origin Y offset shared across all bogey suspension assemblies. */
    public static final double MODEL_ORIGIN_Y = -1.5 - 1.0 / 128.0 + BogeyTuning.RAIL_HEIGHT_INCREASE;

    private static final double LENGTH_EPS = 1e-6;
    private static final double MIN_SCALE = 1e-5;

    private BogeyLinkMath() {}

    /**
     * Computes the mechanical top pose relative to the bogey frame in model-origin coordinates.
     * Both inputs are block-centered mechanical poses before BogeyStyle's model-origin translation.
     */
    public static Mat4 relativeBodyInBogey(Vec bogeyPosition, Quat bogeyRotation,
                                           Vec topPosition, Quat topRotation) {
        Objects.requireNonNull(bogeyPosition, "bogeyPosition");
        Objects.requireNonNull(bogeyRotation, "bogeyRotation");
        Objects.requireNonNull(topPosition, "topPosition");
        Objects.requireNonNull(topRotation, "topRotation");
        Mat4 originShift = Mat4.translation(0.0, MODEL_ORIGIN_Y, 0.0);
        Mat4 bogey = Mat4.fromRigid(bogeyPosition, bogeyRotation).mul(originShift);
        Mat4 top = Mat4.fromRigid(topPosition, topRotation).mul(originShift);
        return bogey.invertAffine().mul(top);
    }

    /**
     * Converts the mechanical top transform into an exported bogey frame's model space,
     * applying Z-mirror conjugation when reversed and shifting by {@code frameOffset}.
     */
    public static Mat4 inModelSpace(Mat4 bodyInBogey, boolean reversed, double frameOffset) {
        Mat4 relative = bodyInBogey == null ? Mat4.IDENTITY : bodyInBogey;
        if (reversed) {
            Mat4 mirrorZ = Mat4.scale(1.0, 1.0, -1.0);
            relative = mirrorZ.mul(relative).mul(mirrorZ);
        }
        return Mat4.translation(0.0, -frameOffset, 0.0)
                .mul(relative)
                .mul(Mat4.translation(0.0, frameOffset, 0.0));
    }

    /** Follow the body's attachment point while preserving the part's orientation and dimensions. */
    public static Mat4 translationAt(Mat4 body, Vec bodyAnchor) {
        Vec moved = body.transformPosition(bodyAnchor);
        return Mat4.translation(moved.subtract(bodyAnchor));
    }

    /** Add the change in anchor spacing to the piston reach, retaining insertion into a rigid sleeve. */
    public static Mat4 telescopicPiston(Vec frameAnchor, Vec bodyAnchor, Vec movingBodyAnchor, double restReach) {
        Vec axis = bodyAnchor.subtract(frameAnchor);
        double restDistance = axis.length();
        if (restDistance < LENGTH_EPS || restReach < LENGTH_EPS) {
            return between(frameAnchor, bodyAnchor, movingBodyAnchor, false);
        }
        double distance = movingBodyAnchor.subtract(frameAnchor).length();
        double reach = Math.max(restReach + distance - restDistance, MIN_SCALE);
        Vec unitAxis = axis.scale(1.0 / restDistance);
        return between(frameAnchor, bodyAnchor, movingBodyAnchor, false)
                .mul(Mat4.translation(frameAnchor))
                .mul(axialScale(unitAxis, reach / restReach))
                .mul(Mat4.translation(-frameAnchor.x(), -frameAnchor.y(), -frameAnchor.z()));
    }

    public static Mat4 between(Vec frameAnchor, Vec bodyAnchor, Vec movingBodyAnchor, boolean stretch) {
        return between(frameAnchor, bodyAnchor, frameAnchor, movingBodyAnchor, stretch);
    }

    /** Align a rod between two attachment points; optionally stretches ONLY along its original rod axis. */
    public static Mat4 between(Vec frameAnchor, Vec bodyAnchor,
                               Vec movingFrameAnchor, Vec movingBodyAnchor, boolean stretch) {
        Vec axis = bodyAnchor.subtract(frameAnchor);
        Vec direction = movingBodyAnchor.subtract(movingFrameAnchor);
        double originalLength = axis.length();
        double length = direction.length();
        // Coincident attachment points have no direction. Keep a finite, collapsed rod.
        if (originalLength < LENGTH_EPS) {
            return Mat4.translation(movingFrameAnchor.subtract(frameAnchor));
        }
        Vec unitAxis = axis.scale(1.0 / originalLength);
        Quat rotation = length < LENGTH_EPS
                ? Quat.IDENTITY
                : Quat.fromTo(unitAxis, direction.scale(1.0 / length));
        Mat4 result = Mat4.fromRigid(movingFrameAnchor, rotation);
        if (stretch) {
            result = result.mul(axialScale(unitAxis, Math.max(length / originalLength, MIN_SCALE)));
        }
        return result.mul(Mat4.translation(-frameAnchor.x(), -frameAnchor.y(), -frameAnchor.z()));
    }

    /** {@code I + (scale - 1) * n * n^T}: scales strictly along unit vector {@code axis}. */
    public static Mat4 axialScale(Vec axis, double scale) {
        double k = scale - 1.0;
        double x = axis.x(), y = axis.y(), z = axis.z();
        return Mat4.fromAffineRows(
                1.0 + k * x * x, k * x * y,       k * x * z,       0.0,
                k * y * x,       1.0 + k * y * y, k * y * z,       0.0,
                k * z * x,       k * z * y,       1.0 + k * z * z, 0.0
        );
    }

    // ---- SS7D rigid sliding traction link (exact verbatim constants from SS7DTractionLink.java) ----

    public static Vec ss7dFrameAnchor(boolean left) {
        return new Vec(left ? -19.2 / 16.0 : 19.2 / 16.0, 10.1 / 16.0, left ? 31.05 / 16.0 : -31.05 / 16.0);
    }

    public static Vec ss7dBodyGuide(boolean left) {
        Vec axis = new Vec(0.0, 0.0, left ? 1.0 : -1.0);
        if (left) {
            axis = Quat.rotationY(Math.toRadians(3.0)).rotate(axis);
        }
        axis = Quat.rotationX(Math.toRadians(left ? -3.75 : 3.75)).rotate(axis);
        Vec pivot = ss7dFrameAnchor(left);
        double distance = ((left ? 44.625 : -44.625) / 16.0 - pivot.z()) / axis.z();
        return pivot.add(axis.scale(distance));
    }

    /** A rigid SS7D traction rod pivots at the frame and slides through the body guide without stretching. */
    public static Mat4 ss7dTractionLinkTransform(Mat4 bodyInFrame, boolean left) {
        Vec guide = ss7dBodyGuide(left);
        return between(ss7dFrameAnchor(left), guide, bodyInFrame.transformPosition(guide), false);
    }
}
