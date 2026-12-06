package willow.train.hexie.render.rendererbridge;

import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Quaterniond;

/** Preserve the non-rigid part of an authored bogey matrix after extracting the engine's rigid pose. */
record BogeyPartTransform(Pose pose, Linear deformation) {
    private static final double RIGID_EPSILON = 2e-5;

    /** Immutable residual in mesh space. Off-diagonal terms also preserve stretching along oblique rods. */
    record Linear(double xx, double xy, double xz, double yx, double yy, double yz, double zx, double zy, double zz) {
        Vec apply(Vec p) {
            return new Vec(xx * p.x() + xy * p.y() + xz * p.z(),
                    yx * p.x() + yy * p.y() + yz * p.z(), zx * p.x() + zy * p.y() + zz * p.z());
        }

        boolean approximately(Linear other) {
            if (other == null) return false;
            double epsilon = 1e-7;
            return Math.abs(xx - other.xx) <= epsilon && Math.abs(xy - other.xy) <= epsilon && Math.abs(xz - other.xz) <= epsilon
                    && Math.abs(yx - other.yx) <= epsilon && Math.abs(yy - other.yy) <= epsilon && Math.abs(yz - other.yz) <= epsilon
                    && Math.abs(zx - other.zx) <= epsilon && Math.abs(zy - other.zy) <= epsilon && Math.abs(zz - other.zz) <= epsilon;
        }
    }

    static BogeyPartTransform capture(Matrix4f matrix) {
        var linear = new Matrix3d(matrix.m00(), matrix.m01(), matrix.m02(),
                matrix.m10(), matrix.m11(), matrix.m12(), matrix.m20(), matrix.m21(), matrix.m22());
        var rotation = new Quaterniond().setFromUnnormalized(linear).normalize();
        var pose = new Pose(new Vec(matrix.m30(), matrix.m31(), matrix.m32()), rotation.x, rotation.y, rotation.z, rotation.w);
        double xx = linear.m00() * linear.m00() + linear.m01() * linear.m01() + linear.m02() * linear.m02();
        double yy = linear.m10() * linear.m10() + linear.m11() * linear.m11() + linear.m12() * linear.m12();
        double zz = linear.m20() * linear.m20() + linear.m21() * linear.m21() + linear.m22() * linear.m22();
        double xy = linear.m00() * linear.m10() + linear.m01() * linear.m11() + linear.m02() * linear.m12();
        double xz = linear.m00() * linear.m20() + linear.m01() * linear.m21() + linear.m02() * linear.m22();
        double yz = linear.m10() * linear.m20() + linear.m11() * linear.m21() + linear.m12() * linear.m22();
        if (linear.determinant() > 0 && Math.abs(xx - 1) <= RIGID_EPSILON && Math.abs(yy - 1) <= RIGID_EPSILON
                && Math.abs(zz - 1) <= RIGID_EPSILON && Math.abs(xy) <= RIGID_EPSILON
                && Math.abs(xz) <= RIGID_EPSILON && Math.abs(yz) <= RIGID_EPSILON) return new BogeyPartTransform(pose, null);
        // M = rigid * residual. Translation is already represented exactly by the rigid pose.
        var residual = new Matrix3d().rotation(new Quaterniond(pose.x(), pose.y(), pose.z(), pose.w()).conjugate()).mul(linear);
        return new BogeyPartTransform(pose, new Linear(residual.m00(), residual.m10(), residual.m20(),
                residual.m01(), residual.m11(), residual.m21(), residual.m02(), residual.m12(), residual.m22()));
    }
}
