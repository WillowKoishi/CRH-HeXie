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
        validate(columnMajor16);
        this.m = copy ? columnMajor16.clone() : columnMajor16;
    }

    private static void validate(double[] entries) {
        for (double v : entries) {
            if (!Double.isFinite(v)) throw new IllegalArgumentException("Non-finite matrix element");
        }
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
        return owned(rigidEntries(translation, q));
    }

    private static double[] rigidEntries(Vec translation, Quat q) {
        Objects.requireNonNull(q, "q");
        Quat n = q.normalize();
        double x = n.x(), y = n.y(), z = n.z(), w = n.w();
        double xx = x * x, yy = y * y, zz = z * z;
        double xy = x * y, xz = x * z, yz = y * z;
        double wx = w * x, wy = w * y, wz = w * z;
        return new double[]{
                1 - 2 * (yy + zz), 2 * (xy + wz),     2 * (xz - wy),     0,
                2 * (xy - wz),     1 - 2 * (xx + zz), 2 * (yz + wx),     0,
                2 * (xz + wy),     2 * (yz - wx),     1 - 2 * (xx + yy), 0,
                translation.x(), translation.y(), translation.z(), 1
        };
    }

    public static Mat4 fromTRS(Vec translation, Quat rotation, Vec scale) {
        double[] d = rigidEntries(translation, rotation);
        d[0] *= scale.x(); d[1] *= scale.x(); d[2] *= scale.x();
        d[4] *= scale.y(); d[5] *= scale.y(); d[6] *= scale.y();
        d[8] *= scale.z(); d[9] *= scale.z(); d[10] *= scale.z();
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
        for (int i = 0; i < 16; i += 4) multiplyColumn(m, right.m, out, i);
        return owned(out);
    }

    /** Exactly this * (middle * right). Each column is consumed immediately, so no
     * intermediate matrix is allocated and the order of rounding is unchanged. */
    public Mat4 mulProduct(Mat4 middle, Mat4 right) {
        double[] out = new double[16];
        writeProduct(middle, right, out);
        return owned(out);
    }

    private void writeProduct(Mat4 middle, Mat4 right, double[] out) {
        for (int i = 0; i < 16; i += 4) {
            multiplyColumn(middle.m, right.m, out, i);
            multiplyColumn(m, out, out, i);
        }
    }

    /** A batch-local product used immediately, without publishing a mutable matrix. */
    public static final class Product {
        private final double[] entries = new double[16];

        public void set(Mat4 left, Mat4 middle, Mat4 right) {
            left.writeProduct(middle, right, entries);
            validate(entries);
        }

        public void copyTranslation(double[] target, int offset) {
            System.arraycopy(entries, 12, target, offset, 3);
        }

        public void copyLinear(float[] target, int offset) {
            for (int column = 0; column < 12; column += 4) {
                target[offset++] = (float) entries[column];
                target[offset++] = (float) entries[column + 1];
                target[offset++] = (float) entries[column + 2];
            }
        }

        /** Returns null for all non-rigid matrices, including reflections. */
        public Quat rigidRotation() {
            return isRigid(entries) ? extractRotation(entries, columnLength(entries, 0),
                    columnLength(entries, 4), columnLength(entries, 8)) : null;
        }
    }

    private static void multiplyColumn(double[] a, double[] b, double[] out, int i) {
        double x = b[i], y = b[i + 1], z = b[i + 2], w = b[i + 3];
        for (int row = 0; row < 4; row++) {
            out[i + row] = a[row] * x + a[4 + row] * y + a[8 + row] * z + a[12 + row] * w;
        }
    }

    /** Post-multiply by a translation without building a second 4x4 matrix. */
    public Mat4 translated(double x, double y, double z) {
        return translateOwned(m.clone(), x, y, z);
    }

    /** T(-p) * this * T(p), retaining the order of the two translations. */
    public Mat4 relativeToOrigin(double x, double y, double z) {
        double[] out = m.clone();
        for (int i = 0; i < 16; i += 4) {
            double w = out[i + 3];
            out[i] -= x * w;
            out[i + 1] -= y * w;
            out[i + 2] -= z * w;
        }
        return translateOwned(out, x, y, z);
    }

    private static Mat4 translateOwned(double[] out, double x, double y, double z) {
        for (int row = 0; row < 4; row++) {
            out[12 + row] = out[row] * x + out[4 + row] * y + out[8 + row] * z + out[12 + row];
        }
        return owned(out);
    }

    /** T(target) * R * S * T(-pivot). S stretches along the supplied unit
     * axis, or is the identity when no axis is supplied. */
    public static Mat4 fromPivot(Vec pivot, Vec target, Quat rotation, Vec axis, double stretch) {
        double[] out = rigidEntries(target, rotation);
        if (axis != null) {
            // Multiply by I + (stretch - 1) * axis * transpose(axis) in place.
            double k = stretch - 1.0;
            double a = axis.x(), b = axis.y(), c = axis.z();
            for (int row = 0; row < 3; row++) {
                double x = out[row], y = out[4 + row], z = out[8 + row];
                out[row]     = x * (1.0 + k*a*a) + y * (k*b*a) + z * (k*c*a);
                out[4 + row] = x * (k*a*b) + y * (1.0 + k*b*b) + z * (k*c*b);
                out[8 + row] = x * (k*a*c) + y * (k*b*c) + z * (1.0 + k*c*c);
            }
        }
        return translateOwned(out, -pivot.x(), -pivot.y(), -pivot.z());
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
        return normalizeOrKeep(nx, ny, nz, n);
    }

    private static Vec normalizeOrKeep(double nx, double ny, double nz, Vec fallback) {
        double len = Math.hypot(Math.hypot(nx, ny), nz);
        boolean valid = len > 1e-12;
        return new Vec(valid ? nx / len : fallback.x(), valid ? ny / len : fallback.y(), valid ? nz / len : fallback.z());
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
    public boolean isRigid() { return isRigid(m); }

    private static boolean isRigid(double[] m) {
        if (determinant3x3(m) <= 0.0) return false;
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

    public double determinant3x3() { return determinant3x3(m); }

    private static double determinant3x3(double[] m) {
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
        return new Vec(signedScaleX(), columnLength(m, 4), columnLength(m, 8));
    }

    private static double columnLength(double[] m, int i) {
        return Math.hypot(Math.hypot(m[i], m[i + 1]), m[i + 2]);
    }

    private double signedScaleX() {
        double length = columnLength(m, 0);
        return determinant3x3() < 0.0 ? -length : length;
    }

    public Quat extractRotation() {
        return extractRotation(m, signedScaleX(), columnLength(m, 4), columnLength(m, 8));
    }

    /** Reuse the signed column lengths when decomposing the same matrix. */
    public Quat extractRotation(Vec s) {
        return extractRotation(m, s.x(), s.y(), s.z());
    }

    private static Quat extractRotation(double[] m, double sx, double sy, double sz) {
        if (Math.abs(sx) < 1e-12) sx = 1.0;
        if (Math.abs(sy) < 1e-12) sy = 1.0;
        if (Math.abs(sz) < 1e-12) sz = 1.0;
        return Quat.fromBasis(m[0] / sx, m[4] / sy, m[8] / sz,
                m[1] / sx, m[5] / sy, m[9] / sz,
                m[2] / sx, m[6] / sy, m[10] / sz);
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
