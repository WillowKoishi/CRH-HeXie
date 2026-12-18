package willow.train.hexie.base.math;

import java.util.Objects;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java unit quaternion (x, y, z, w), independent of JOML/LWJGL.
 * Uses right-handed convention consistent with {@link Mat4} and {@code VehicleConstraintSolver.BodyPose}.
 */
public record Quat(double x, double y, double z, double w) {
    public static final Quat IDENTITY = new Quat(0.0, 0.0, 0.0, 1.0);

    public Quat {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Double.isFinite(w)) {
            throw new IllegalArgumentException("Non-finite quaternion component");
        }
    }

    public double lengthSquared() {
        return x * x + y * y + z * z + w * w;
    }

    public double length() {
        return Math.sqrt(lengthSquared());
    }

    public Quat normalize() {
        double len = length();
        if (len == 1.0) return this;
        if (len < 1e-12) return IDENTITY;
        double inv = 1.0 / len;
        return new Quat(x * inv, y * inv, z * inv, w * inv);
    }

    public Quat conjugate() {
        return new Quat(-x, -y, -z, w);
    }

    public Quat mul(Quat other) {
        Objects.requireNonNull(other, "other");
        return new Quat(
                w * other.x + x * other.w + y * other.z - z * other.y,
                w * other.y - x * other.z + y * other.w + z * other.x,
                w * other.z + x * other.y - y * other.x + z * other.w,
                w * other.w - x * other.x - y * other.y - z * other.z
        );
    }

    public Vec rotate(Vec v) {
        Objects.requireNonNull(v, "v");
        // q * (v, 0) * q^-1 for unit quaternion q = (u, w)
        double ux = x, uy = y, uz = z;
        double tx = 2.0 * (uy * v.z() - uz * v.y());
        double ty = 2.0 * (uz * v.x() - ux * v.z());
        double tz = 2.0 * (ux * v.y() - uy * v.x());
        return new Vec(
                v.x() + w * tx + (uy * tz - uz * ty),
                v.y() + w * ty + (uz * tx - ux * tz),
                v.z() + w * tz + (ux * ty - uy * tx)
        );
    }

    public static Quat ofAxisAngle(Vec axis, double radians) {
        Objects.requireNonNull(axis, "axis");
        if (!Double.isFinite(radians)) throw new IllegalArgumentException("Non-finite angle");
        double len = axis.length();
        if (len < 1e-12 || Math.abs(radians) < 1e-15) return IDENTITY;
        double half = radians * 0.5;
        double s = Math.sin(half) / len;
        return new Quat(axis.x() * s, axis.y() * s, axis.z() * s, Math.cos(half));
    }

    public static Quat rotationX(double radians) {
        double half = radians * 0.5;
        return new Quat(Math.sin(half), 0.0, 0.0, Math.cos(half));
    }

    public static Quat rotationY(double radians) {
        double half = radians * 0.5;
        return new Quat(0.0, Math.sin(half), 0.0, Math.cos(half));
    }

    public static Quat rotationZ(double radians) {
        double half = radians * 0.5;
        return new Quat(0.0, 0.0, Math.sin(half), Math.cos(half));
    }

    /** Exact R_y(yaw) * R_x(pitch) * R_z(roll) matching VehicleConstraintSolver.BodyPose. */
    public static Quat fromEulerYXZ(double yawRad, double pitchRad, double rollRad) {
        return rotationY(yawRad).mul(rotationX(pitchRad)).mul(rotationZ(rollRad)).normalize();
    }

    /** Shortest-arc unit quaternion rotating unit vector {@code from} onto unit vector {@code to}. */
    public static Quat fromTo(Vec from, Vec to) {
        double fl = from.length();
        double tl = to.length();
        if (fl < 1e-12 || tl < 1e-12) return IDENTITY;
        Vec a = from.scale(1.0 / fl);
        Vec b = to.scale(1.0 / tl);
        double dot = a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
        if (dot > 1.0 - 1e-12) {
            return IDENTITY;
        }
        if (dot < -1.0 + 1e-12) {
            Vec ortho = Math.abs(a.x()) < 0.9 ? new Vec(1, 0, 0) : new Vec(0, 1, 0);
            Vec axis = a.cross(ortho);
            return ofAxisAngle(axis, Math.PI);
        }
        Vec c = a.cross(b);
        return new Quat(c.x(), c.y(), c.z(), 1.0 + dot).normalize();
    }

    /** Converts a right-handed orthonormal 3x3 rotation matrix (column vectors colX, colY, colZ) to unit Quat. */
    public static Quat fromBasis(Vec colX, Vec colY, Vec colZ) {
        return fromBasis(colX.x(), colY.x(), colZ.x(),
                colX.y(), colY.y(), colZ.y(),
                colX.z(), colY.z(), colZ.z());
    }

    static Quat fromBasis(double m00, double m01, double m02,
                          double m10, double m11, double m12,
                          double m20, double m21, double m22) {
        double trace = m00 + m11 + m22;
        double qx, qy, qz, qw;
        if (trace > 0.0) {
            double s = Math.sqrt(trace + 1.0) * 2.0;
            qw = 0.25 * s;
            qx = (m21 - m12) / s;
            qy = (m02 - m20) / s;
            qz = (m10 - m01) / s;
        } else if (m00 > m11 && m00 > m22) {
            double s = Math.sqrt(1.0 + m00 - m11 - m22) * 2.0;
            qw = (m21 - m12) / s;
            qx = 0.25 * s;
            qy = (m01 + m10) / s;
            qz = (m02 + m20) / s;
        } else if (m11 > m22) {
            double s = Math.sqrt(1.0 + m11 - m00 - m22) * 2.0;
            qw = (m02 - m20) / s;
            qx = (m01 + m10) / s;
            qy = 0.25 * s;
            qz = (m12 + m21) / s;
        } else {
            double s = Math.sqrt(1.0 + m22 - m00 - m11) * 2.0;
            qw = (m10 - m01) / s;
            qx = (m02 + m20) / s;
            qy = (m12 + m21) / s;
            qz = 0.25 * s;
        }
        return new Quat(qx, qy, qz, qw).normalize();
    }

    public Quat slerp(Quat target, double t) {
        Objects.requireNonNull(target, "target");
        double clamped = MathClamp.clamp(t, 0.0, 1.0);
        double dot = x * target.x + y * target.y + z * target.z + w * target.w;
        double tx = target.x, ty = target.y, tz = target.z, tw = target.w;
        if (dot < 0.0) {
            dot = -dot;
            tx = -tx;
            ty = -ty;
            tz = -tz;
            tw = -tw;
        }
        if (dot > 0.9995) {
            return new Quat(
                    x + (tx - x) * clamped,
                    y + (ty - y) * clamped,
                    z + (tz - z) * clamped,
                    w + (tw - w) * clamped
            ).normalize();
        }
        double theta0 = Math.acos(MathClamp.clamp(dot, -1.0, 1.0));
        double sin0 = Math.sin(theta0);
        double s0 = Math.sin((1.0 - clamped) * theta0) / sin0;
        double s1 = Math.sin(clamped * theta0) / sin0;
        return new Quat(
                s0 * x + s1 * tx,
                s0 * y + s1 * ty,
                s0 * z + s1 * tz,
                s0 * w + s1 * tw
        ).normalize();
    }

    public Mat4 toMat4() {
        return Mat4.fromQuat(this);
    }
}
