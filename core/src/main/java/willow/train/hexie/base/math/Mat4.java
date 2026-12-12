package willow.train.hexie.base.math;

import java.util.Arrays;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.Vec;

/** Immutable column-major 4x4 transformation matrix, independent of JOML/LWJGL. */
public final class Mat4 {
    public static final Mat4 IDENTITY = owned(new double[]{
            1, 0, 0, 0,
            0, 1, 0, 0,
            0, 0, 1, 0,
            0, 0, 0, 1
    });

    private final double[] m;

    public Mat4(double[] columnMajor16) {
        this(columnMajor16, true);
    }

    // Only private factories that just allocated an array may transfer its ownership.
    private static Mat4 owned(double[] values) {
        return new Mat4(values, false);
    }

    private Mat4(double[] columnMajor16, boolean copy) {
        if (columnMajor16 == null || columnMajor16.length != 16) {
            throw new IllegalArgumentException("Expected 16 matrix elements");
        }
        for (double v : columnMajor16) {
            if (!Double.isFinite(v)) throw new IllegalArgumentException("Non-finite matrix element");
        }
        this.m = copy ? columnMajor16.clone() : columnMajor16;
    }

    public double[] toColumnMajor() { return m.clone(); }

    public double get(int row, int col) {
        return m[col * 4 + row];
    }

    public static Mat4 translation(double tx, double ty, double tz) {
        return owned(new double[]{
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                tx, ty, tz, 1
        });
    }

    public static Mat4 translation(Vec t) {
        Objects.requireNonNull(t, "t");
        return translation(t.x(), t.y(), t.z());
    }

    public static Mat4 scale(double sx, double sy, double sz) {
        return owned(new double[]{
                sx, 0, 0, 0,
                0, sy, 0, 0,
                0, 0, sz, 0,
                0, 0, 0, 1
        });
    }

    public static Mat4 rotationX(double radians) {
        double c = Math.cos(radians), s = Math.sin(radians);
        return owned(new double[]{
                1, 0, 0, 0,
                0, c, s, 0,
                0, -s, c, 0,
                0, 0, 0, 1
        });
    }

    public static Mat4 rotationY(double radians) {
        double c = Math.cos(radians), s = Math.sin(radians);
        return owned(new double[]{
                c, 0, -s, 0,
                0, 1, 0, 0,
                s, 0, c, 0,
                0, 0, 0, 1
        });
    }

    public static Mat4 rotationZ(double radians) {
        double c = Math.cos(radians), s = Math.sin(radians);
        return owned(new double[]{
                c, s, 0, 0,
                -s, c, 0, 0,
                0, 0, 1, 0,
                0, 0, 0, 1
        });
    }

    public static Mat4 rotationAxis(double radians, Vec axis) {
        return fromQuat(Quat.ofAxisAngle(axis, radians));
    }

    public static Mat4 fromQuat(Quat q) {
        return fromRigid(Vec.ZERO, q);
    }

    public static Mat4 fromRigid(Vec translation, Quat q) {
        Objects.requireNonNull(q, "q");
        Quat n = q.normalize();
        double x = n.x(), y = n.y(), z = n.z(), w = n.w();
        double xx = x * x, yy = y * y, zz = z * z;
        double xy = x * y, xz = x * z, yz = y * z;
        double wx = w * x, wy = w * y, wz = w * z;
        return owned(new double[]{
                1 - 2 * (yy + zz), 2 * (xy + wz),     2 * (xz - wy),     0,
                2 * (xy - wz),     1 - 2 * (xx + zz), 2 * (yz + wx),     0,
                2 * (xz + wy),     2 * (yz - wx),     1 - 2 * (xx + yy), 0,
                translation.x(), translation.y(), translation.z(), 1
        });
    }

    public static Mat4 fromTRS(Vec translation, Quat rotation, Vec scale) {
        Mat4 r = fromQuat(rotation);
        double[] d = r.m.clone();
        d[0] *= scale.x(); d[1] *= scale.x(); d[2] *= scale.x();
        d[4] *= scale.y(); d[5] *= scale.y(); d[6] *= scale.y();
        d[8] *= scale.z(); d[9] *= scale.z(); d[10] *= scale.z();
        d[12] = translation.x();
        d[13] = translation.y();
        d[14] = translation.z();
        return owned(d);
    }

    /** Constructs an affine matrix from row-major 3x3 entries and a translation vector. */
    public static Mat4 fromAffineRows(
            double m00, double m01, double m02, double tx,
            double m10, double m11, double m12, double ty,
            double m20, double m21, double m22, double tz) {
        return owned(new double[]{
                m00, m10, m20, 0,
                m01, m11, m21, 0,
                m02, m12, m22, 0,
                tx,  ty,  tz,  1
        });
    }

    public Mat4 mul(Mat4 right) {
        double[] out = new double[16];
        double[] a = this.m, b = right.m;
        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                out[col * 4 + row] =
                        a[0 * 4 + row] * b[col * 4 + 0]
                                + a[1 * 4 + row] * b[col * 4 + 1]
                                + a[2 * 4 + row] * b[col * 4 + 2]
                                + a[3 * 4 + row] * b[col * 4 + 3];
            }
        }
        return owned(out);
    }

    public Vec transformPosition(Vec p) {
        double x = m[0] * p.x() + m[4] * p.y() + m[8] * p.z() + m[12];
        double y = m[1] * p.x() + m[5] * p.y() + m[9] * p.z() + m[13];
        double z = m[2] * p.x() + m[6] * p.y() + m[10] * p.z() + m[14];
        return new Vec(x, y, z);
    }

    public Vec transformDirection(Vec v) {
        double x = m[0] * v.x() + m[4] * v.y() + m[8] * v.z();
        double y = m[1] * v.x() + m[5] * v.y() + m[9] * v.z();
        double z = m[2] * v.x() + m[6] * v.y() + m[10] * v.z();
        return new Vec(x, y, z);
    }

    /** Transforms a surface normal by sign(det) * cofactor(upper 3x3) = |det| * (M^-1)^T, normalized. */
    public Vec transformNormal(Vec n) {
        double a00 = m[0], a01 = m[4], a02 = m[8];
        double a10 = m[1], a11 = m[5], a12 = m[9];
        double a20 = m[2], a21 = m[6], a22 = m[10];
        double c00 = a11 * a22 - a12 * a21;
        double c01 = -(a10 * a22 - a12 * a20);
        double c02 = a10 * a21 - a11 * a20;
        double c10 = -(a01 * a22 - a02 * a21);
        double c11 = a00 * a22 - a02 * a20;
        double c12 = -(a00 * a21 - a01 * a20);
        double c20 = a01 * a12 - a02 * a11;
        double c21 = -(a00 * a12 - a02 * a10);
        double c22 = a00 * a11 - a01 * a10;
        double det = a00 * c00 + a01 * c01 + a02 * c02;
        double sign = det < 0.0 ? -1.0 : 1.0;
        double nx = sign * (c00 * n.x() + c01 * n.y() + c02 * n.z());
        double ny = sign * (c10 * n.x() + c11 * n.y() + c12 * n.z());
        double nz = sign * (c20 * n.x() + c21 * n.y() + c22 * n.z());
        double len = Math.hypot(Math.hypot(nx, ny), nz);
        return len > 1e-12 ? new Vec(nx / len, ny / len, nz / len) : n;
    }

    public static final double RIGID_EPSILON = 1e-6;

    /** True when the upper 3x3 linear columns are non-orthogonal (off-diagonal shear present). */
    public boolean hasShear() {
        double sx = Math.hypot(Math.hypot(m[0], m[1]), m[2]);
        double sy = Math.hypot(Math.hypot(m[4], m[5]), m[6]);
        double sz = Math.hypot(Math.hypot(m[8], m[9]), m[10]);
        if (sx < 1e-9 || sy < 1e-9 || sz < 1e-9) return false;
        double dxy = (m[0] * m[4] + m[1] * m[5] + m[2] * m[6]) / (sx * sy);
        double dxz = (m[0] * m[8] + m[1] * m[9] + m[2] * m[10]) / (sx * sz);
        double dyz = (m[4] * m[8] + m[5] * m[9] + m[6] * m[10]) / (sy * sz);
        return Math.abs(dxy) > RIGID_EPSILON || Math.abs(dxz) > RIGID_EPSILON || Math.abs(dyz) > RIGID_EPSILON;
    }

    /** True iff the upper 3x3 linear part is a proper rigid rotation (det > 0, unit orthogonal columns). */
    public boolean isRigid() {
        if (determinant3x3() <= 0.0) return false;
        double xx = m[0] * m[0] + m[1] * m[1] + m[2] * m[2];
        double yy = m[4] * m[4] + m[5] * m[5] + m[6] * m[6];
        double zz = m[8] * m[8] + m[9] * m[9] + m[10] * m[10];
        double xy = m[0] * m[4] + m[1] * m[5] + m[2] * m[6];
        double xz = m[0] * m[8] + m[1] * m[9] + m[2] * m[10];
        double yz = m[4] * m[8] + m[5] * m[9] + m[6] * m[10];
        return Math.abs(xx - 1.0) <= RIGID_EPSILON
                && Math.abs(yy - 1.0) <= RIGID_EPSILON
                && Math.abs(zz - 1.0) <= RIGID_EPSILON
                && Math.abs(xy) <= RIGID_EPSILON
                && Math.abs(xz) <= RIGID_EPSILON
                && Math.abs(yz) <= RIGID_EPSILON;
    }

    public double determinant3x3() {
        double a00 = m[0], a01 = m[4], a02 = m[8];
        double a10 = m[1], a11 = m[5], a12 = m[9];
        double a20 = m[2], a21 = m[6], a22 = m[10];
        return a00 * (a11 * a22 - a12 * a21)
                - a01 * (a10 * a22 - a12 * a20)
                + a02 * (a10 * a21 - a11 * a20);
    }

    /** Exact inverse for affine transforms with invertible upper 3x3. */
    public Mat4 invertAffine() {
        double a00 = m[0], a01 = m[4], a02 = m[8];
        double a10 = m[1], a11 = m[5], a12 = m[9];
        double a20 = m[2], a21 = m[6], a22 = m[10];
        double c00 = a11 * a22 - a12 * a21;
        double c01 = -(a10 * a22 - a12 * a20);
        double c02 = a10 * a21 - a11 * a20;
        double det = a00 * c00 + a01 * c01 + a02 * c02;
        if (Math.abs(det) < 1e-12) {
            throw new IllegalStateException("Singular affine matrix cannot be inverted");
        }
        double invDet = 1.0 / det;
        double i00 = c00 * invDet;
        double i10 = c01 * invDet;
        double i20 = c02 * invDet;
        double i01 = -(a01 * a22 - a02 * a21) * invDet;
        double i11 = (a00 * a22 - a02 * a20) * invDet;
        double i21 = -(a00 * a21 - a01 * a20) * invDet;
        double i02 = (a01 * a12 - a02 * a11) * invDet;
        double i12 = -(a00 * a12 - a02 * a10) * invDet;
        double i22 = (a00 * a11 - a01 * a10) * invDet;
        double tx = m[12], ty = m[13], tz = m[14];
        double itx = -(i00 * tx + i01 * ty + i02 * tz);
        double ity = -(i10 * tx + i11 * ty + i12 * tz);
        double itz = -(i20 * tx + i21 * ty + i22 * tz);
        return fromAffineRows(
                i00, i01, i02, itx,
                i10, i11, i12, ity,
                i20, i21, i22, itz
        );
    }

    public Vec extractTranslation() {
        return new Vec(m[12], m[13], m[14]);
    }

    public Vec extractScale() {
        double sx = Math.hypot(Math.hypot(m[0], m[1]), m[2]);
        double sy = Math.hypot(Math.hypot(m[4], m[5]), m[6]);
        double sz = Math.hypot(Math.hypot(m[8], m[9]), m[10]);
        if (determinant3x3() < 0.0) {
            sx = -sx;
        }
        return new Vec(sx, sy, sz);
    }

    public Quat extractRotation() {
        Vec s = extractScale();
        double sx = Math.abs(s.x()) < 1e-12 ? 1.0 : s.x();
        double sy = Math.abs(s.y()) < 1e-12 ? 1.0 : s.y();
        double sz = Math.abs(s.z()) < 1e-12 ? 1.0 : s.z();
        Vec colX = new Vec(m[0] / sx, m[1] / sx, m[2] / sx);
        Vec colY = new Vec(m[4] / sy, m[5] / sy, m[6] / sy);
        Vec colZ = new Vec(m[8] / sz, m[9] / sz, m[10] / sz);
        return Quat.fromBasis(colX, colY, colZ);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Mat4 other && Arrays.equals(this.m, other.m);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(m);
    }
}
