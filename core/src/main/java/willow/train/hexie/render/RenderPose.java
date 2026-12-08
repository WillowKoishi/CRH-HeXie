package willow.train.hexie.render;

import java.util.Objects;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Channel A — Rigid/affine pose with explicit non-uniform scale and mirror flags.
 * Pure-Java contract consumed by the standalone renderer without touching its MC/Sodium/Iris/Flywheel core.
 */
public record RenderPose(
        Vec translation,
        Quat rotation,
        Vec scale,
        boolean mirrorX,
        boolean mirrorY,
        boolean mirrorZ,
        Mat4 affineMatrix
) {
    public static final RenderPose IDENTITY = new RenderPose(
            new Vec(0.0, 0.0, 0.0), Quat.IDENTITY, new Vec(1.0, 1.0, 1.0), false, false, false, null);

    public RenderPose(Vec translation, Quat rotation, Vec scale, boolean mirrorX, boolean mirrorY, boolean mirrorZ) {
        this(translation, rotation, scale, mirrorX, mirrorY, mirrorZ, null);
    }

    public RenderPose {
        Objects.requireNonNull(translation, "translation");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(scale, "scale");
        if (!isFinite(translation) || !isFinite(scale)) {
            throw new IllegalArgumentException("Non-finite RenderPose component");
        }
    }

    public static RenderPose rigid(Vec translation, Quat rotation) {
        return new RenderPose(translation, rotation.normalize(), new Vec(1.0, 1.0, 1.0), false, false, false, null);
    }

    public static RenderPose translated(double x, double y, double z) {
        return new RenderPose(new Vec(x, y, z), Quat.IDENTITY, new Vec(1.0, 1.0, 1.0), false, false, false, null);
    }

    public static RenderPose scaled(Vec translation, Quat rotation, Vec scale) {
        return new RenderPose(translation, rotation.normalize(), scale, false, false, false, null);
    }

    public static RenderPose mirrored(Vec translation, Quat rotation, boolean mirrorX, boolean mirrorY, boolean mirrorZ) {
        return new RenderPose(translation, rotation.normalize(), new Vec(1.0, 1.0, 1.0), mirrorX, mirrorY, mirrorZ, null);
    }

    /** Decomposes an affine {@link Mat4} into TRS while preserving exact off-diagonal shear when present. */
    public static RenderPose fromMat4(Mat4 matrix) {
        Objects.requireNonNull(matrix, "matrix");
        Vec t = matrix.extractTranslation();
        Vec s = matrix.extractScale();
        Quat r = matrix.extractRotation();
        boolean mx = s.x() < 0.0;
        boolean my = s.y() < 0.0;
        boolean mz = s.z() < 0.0;
        Mat4 shear = matrix.hasShear() ? matrix : null;
        return new RenderPose(t, r, new Vec(Math.abs(s.x()), Math.abs(s.y()), Math.abs(s.z())), mx, my, mz, shear);
    }

    /**
     * Preserves an arbitrary affine {@link Mat4} (stretch, shear, non-uniform scale, or reflection)
     * verbatim in {@code affineMatrix} whenever the upper 3x3 linear block is non-rigid, while taking
     * the lightweight rigid TRS fast path for proper orthonormal rotations.
     */
    public static RenderPose ofAffine(Mat4 matrix) {
        Objects.requireNonNull(matrix, "matrix");
        if (matrix.isRigid()) {
            return rigid(matrix.extractTranslation(), matrix.extractRotation());
        }
        Vec t = matrix.extractTranslation();
        Vec s = matrix.extractScale();
        Quat r = matrix.extractRotation();
        return new RenderPose(
                t, r,
                new Vec(Math.abs(s.x()), Math.abs(s.y()), Math.abs(s.z())),
                s.x() < 0.0, s.y() < 0.0, s.z() < 0.0,
                matrix);
    }

    public boolean hasShear() {
        return affineMatrix != null;
    }

    public Vec effectiveScale() {
        return new Vec(
                mirrorX ? -scale.x() : scale.x(),
                mirrorY ? -scale.y() : scale.y(),
                mirrorZ ? -scale.z() : scale.z()
        );
    }

    public boolean hasNonUniformScale() {
        if (affineMatrix != null) return true;
        Vec s = effectiveScale();
        return Math.abs(s.x() - 1.0) > 1e-6 || Math.abs(s.y() - 1.0) > 1e-6 || Math.abs(s.z() - 1.0) > 1e-6;
    }

    /** True when the determinant of the linear part is negative, requiring winding flip in the renderer. */
    public boolean flipsWinding() {
        if (affineMatrix != null) return affineMatrix.determinant3x3() < 0.0;
        Vec s = effectiveScale();
        return s.x() * s.y() * s.z() < 0.0;
    }

    public Mat4 toMat4() {
        return affineMatrix != null ? affineMatrix : Mat4.fromTRS(translation, rotation, effectiveScale());
    }

    public RenderPose compose(RenderPose child) {
        Objects.requireNonNull(child, "child");
        Mat4 product = this.toMat4().mul(child.toMat4());
        return (this.affineMatrix != null || child.affineMatrix != null) ? ofAffine(product) : fromMat4(product);
    }

    public Vec transformPoint(Vec p) {
        return toMat4().transformPosition(p);
    }

    private static boolean isFinite(Vec v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }
}
