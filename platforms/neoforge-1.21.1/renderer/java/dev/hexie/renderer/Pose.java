package dev.hexie.renderer;

import java.util.Objects;

/**
 * Group-local rigid/affine transform with unit quaternion {@code (x, y, z, w)},
 * non-uniform scale/mirror {@code (sx, sy, sz)}, and optional arbitrary 3x3 linear matrix
 * {@link Matrix3} for shear or non-commuting scale-rotation compositions.
 */
public record Pose(Vec translation, double x, double y, double z, double w,
                   double sx, double sy, double sz, Matrix3 customLinear) {
    /**
     * Immutable column-major 3x3 linear matrix:
     * col 0 = {@code (c00, c10, c20)}, col 1 = {@code (c01, c11, c21)}, col 2 = {@code (c02, c12, c22)}.
     */
    public record Matrix3(
            double c00, double c10, double c20,
            double c01, double c11, double c21,
            double c02, double c12, double c22
    ) {
        public static final Matrix3 IDENTITY = new Matrix3(
                1, 0, 0,
                0, 1, 0,
                0, 0, 1
        );

        public Matrix3 {
            if (!Double.isFinite(c00) || !Double.isFinite(c10) || !Double.isFinite(c20)
                    || !Double.isFinite(c01) || !Double.isFinite(c11) || !Double.isFinite(c21)
                    || !Double.isFinite(c02) || !Double.isFinite(c12) || !Double.isFinite(c22)) {
                throw new IllegalArgumentException("non-finite matrix3");
            }
        }

        public Vec transform(Vec v) {
            return new Vec(
                    c00 * v.x() + c01 * v.y() + c02 * v.z(),
                    c10 * v.x() + c11 * v.y() + c12 * v.z(),
                    c20 * v.x() + c21 * v.y() + c22 * v.z());
        }

        public double determinant() {
            return c00 * (c11 * c22 - c12 * c21)
                    - c01 * (c10 * c22 - c12 * c20)
                    + c02 * (c10 * c21 - c11 * c20);
        }

        /** Matrix product {@code this * r} in column-major layout. */
        public Matrix3 mul(Matrix3 r) {
            return new Matrix3(
                    c00 * r.c00 + c01 * r.c10 + c02 * r.c20,
                    c10 * r.c00 + c11 * r.c10 + c12 * r.c20,
                    c20 * r.c00 + c21 * r.c10 + c22 * r.c20,

                    c00 * r.c01 + c01 * r.c11 + c02 * r.c21,
                    c10 * r.c01 + c11 * r.c11 + c12 * r.c21,
                    c20 * r.c01 + c21 * r.c11 + c22 * r.c21,

                    c00 * r.c02 + c01 * r.c12 + c02 * r.c22,
                    c10 * r.c02 + c11 * r.c12 + c12 * r.c22,
                    c20 * r.c02 + c21 * r.c12 + c22 * r.c22
            );
        }

        public Matrix3 lerp(Matrix3 b, double t) {
            double s = 1.0 - t;
            return new Matrix3(
                    s * c00 + t * b.c00, s * c10 + t * b.c10, s * c20 + t * b.c20,
                    s * c01 + t * b.c01, s * c11 + t * b.c11, s * c21 + t * b.c21,
                    s * c02 + t * b.c02, s * c12 + t * b.c12, s * c22 + t * b.c22
            );
        }

        public boolean isIdentity() {
            return Math.abs(c00 - 1.0) <= 1e-9 && Math.abs(c10) <= 1e-9 && Math.abs(c20) <= 1e-9
                    && Math.abs(c01) <= 1e-9 && Math.abs(c11 - 1.0) <= 1e-9 && Math.abs(c21) <= 1e-9
                    && Math.abs(c02) <= 1e-9 && Math.abs(c12) <= 1e-9 && Math.abs(c22 - 1.0) <= 1e-9;
        }

        /**
         * Conservative upper bound on the spectral norm {@code ||M||_2} via Gershgorin bound on {@code M^T M}:
         * exact {@code max(|sx|, |sy|, |sz|)} for orthogonal+scaled matrices and strictly conservative for shear.
         */
        public double maxAbsScale() {
            double g00 = c00 * c00 + c10 * c10 + c20 * c20;
            double g11 = c01 * c01 + c11 * c11 + c21 * c21;
            double g22 = c02 * c02 + c12 * c12 + c22 * c22;
            double g01 = Math.abs(c00 * c01 + c10 * c11 + c20 * c21);
            double g02 = Math.abs(c00 * c02 + c10 * c12 + c20 * c22);
            double g12 = Math.abs(c01 * c02 + c11 * c12 + c21 * c22);
            double maxRow = Math.max(g00 + g01 + g02, Math.max(g11 + g01 + g12, g22 + g02 + g12));
            return Math.sqrt(Math.max(0.0, maxRow));
        }

        public void writeColumnMajor(float[] out9) {
            out9[0] = (float) c00; out9[1] = (float) c10; out9[2] = (float) c20;
            out9[3] = (float) c01; out9[4] = (float) c11; out9[5] = (float) c21;
            out9[6] = (float) c02; out9[7] = (float) c12; out9[8] = (float) c22;
        }

        /**
         * Writes the column-major inverse-transpose normal matrix {@code (M^-1)^T = (1/det) * cof(M)}
         * (or signed cofactor fallback when singular) into {@code out9[0..8]}.
         */
        public void writeNormalColumnMajor(float[] out9) {
            double f00 = c11 * c22 - c12 * c21;
            double f01 = -(c10 * c22 - c12 * c20);
            double f02 = c10 * c21 - c11 * c20;
            double f10 = -(c01 * c22 - c02 * c21);
            double f11 = c00 * c22 - c02 * c20;
            double f12 = -(c00 * c21 - c01 * c20);
            double f20 = c01 * c12 - c02 * c11;
            double f21 = -(c00 * c12 - c02 * c10);
            double f22 = c00 * c11 - c01 * c10;
            double det = c00 * f00 + c01 * f01 + c02 * f02;
            double scale = Math.abs(det) > 1e-12 ? (1.0 / det) : (det < 0.0 ? -1.0 : 1.0);
            out9[0] = (float) (f00 * scale); out9[1] = (float) (f10 * scale); out9[2] = (float) (f20 * scale);
            out9[3] = (float) (f01 * scale); out9[4] = (float) (f11 * scale); out9[5] = (float) (f21 * scale);
            out9[6] = (float) (f02 * scale); out9[7] = (float) (f12 * scale); out9[8] = (float) (f22 * scale);
        }

        /** Transforms a surface normal by {@code sign(det) * cof(M) = |det| * (M^-1)^T}, normalized. */
        public Vec transformNormal(Vec n) {
            double f00 = c11 * c22 - c12 * c21;
            double f01 = -(c10 * c22 - c12 * c20);
            double f02 = c10 * c21 - c11 * c20;
            double f10 = -(c01 * c22 - c02 * c21);
            double f11 = c00 * c22 - c02 * c20;
            double f12 = -(c00 * c21 - c01 * c20);
            double f20 = c01 * c12 - c02 * c11;
            double f21 = -(c00 * c12 - c02 * c10);
            double f22 = c00 * c11 - c01 * c10;
            double det = c00 * f00 + c01 * f01 + c02 * f02;
            double sign = det < 0.0 ? -1.0 : 1.0;
            double nx = sign * (f00 * n.x() + f01 * n.y() + f02 * n.z());
            double ny = sign * (f10 * n.x() + f11 * n.y() + f12 * n.z());
            double nz = sign * (f20 * n.x() + f21 * n.y() + f22 * n.z());
            double len2 = nx * nx + ny * ny + nz * nz;
            if (len2 > 1e-24 && Double.isFinite(len2)) {
                double inv = 1.0 / Math.sqrt(len2);
                return new Vec(nx * inv, ny * inv, nz * inv);
            }
            return n;
        }
    }

    public static final Pose IDENTITY = new Pose(Vec.ZERO, 0, 0, 0, 1, 1, 1, 1, null);

    public Pose {
        Objects.requireNonNull(translation);
        if (!Double.isFinite(sx) || !Double.isFinite(sy) || !Double.isFinite(sz)) {
            throw new IllegalArgumentException("non-finite scale");
        }
        double n2 = x * x + y * y + z * z + w * w;
        if (n2 > 0.0 && Double.isFinite(n2)) {
            if (Math.abs(n2 - 1.0) > 1e-12) {
                double invN = 1.0 / Math.sqrt(n2);
                x *= invN; y *= invN; z *= invN; w *= invN;
            }
        } else {
            double n = Math.hypot(Math.hypot(x, y), Math.hypot(z, w));
            if (!(n > 0 && Double.isFinite(n))) throw new IllegalArgumentException("quaternion");
            x /= n; y /= n; z /= n; w /= n;
        }
    }

    /** Pristine 5-argument rigid pose constructor (unit scale, no shear). */
    public Pose(Vec translation, double x, double y, double z, double w) {
        this(translation, x, y, z, w, 1.0, 1.0, 1.0, null);
    }

    /** Channel A 8-argument TRS pose constructor supporting non-uniform scale and mirroring. */
    public Pose(Vec translation, double x, double y, double z, double w,
                double sx, double sy, double sz) {
        this(translation, x, y, z, w, sx, sy, sz, null);
    }

    public boolean isRotated() {
        return Math.abs(x) > 1e-12 || Math.abs(y) > 1e-12 || Math.abs(z) > 1e-12;
    }

    public boolean hasScale() {
        if (customLinear != null) return !customLinear.isIdentity();
        return Math.abs(sx - 1.0) > 1e-9 || Math.abs(sy - 1.0) > 1e-9 || Math.abs(sz - 1.0) > 1e-9;
    }

    public boolean hasCustomLinear() {
        return customLinear != null;
    }

    /** True iff the 3x3 linear part is the exact identity (pure translation only). */
    public boolean isLinearIdentity() {
        if (customLinear != null) return customLinear.isIdentity();
        return !isRotated()
                && Math.abs(sx - 1.0) <= 1e-9
                && Math.abs(sy - 1.0) <= 1e-9
                && Math.abs(sz - 1.0) <= 1e-9;
    }

    /** True iff {@code det(linear) < 0}, requiring reversed triangle winding / {@code GL_CW} front face. */
    public boolean flipsWinding() {
        return customLinear != null ? customLinear.determinant() < 0.0 : (sx * sy * sz) < 0.0;
    }

    /** Maximum linear stretch factor for conservative bounding-sphere scaling (zero trig / zero hypot). */
    public double maxAbsScale() {
        if (customLinear != null) return customLinear.maxAbsScale();
        return Math.max(Math.abs(sx), Math.max(Math.abs(sy), Math.abs(sz)));
    }

    /** Exact O(1) comparison of the linear part (rotation, scale, and custom 3x3). */
    public boolean linearEquals(Pose other) {
        if (this == other) return true;
        if (other == null) return false;
        if (customLinear != null || other.customLinear != null) {
            return Objects.equals(customLinear, other.customLinear);
        }
        return x == other.x && y == other.y && z == other.z && w == other.w
                && sx == other.sx && sy == other.sy && sz == other.sz;
    }

    /** Materializes the column-major 3x3 linear part {@code R * diag(sx, sy, sz)} or returns {@code customLinear}. */
    public Matrix3 toLinearMatrix() {
        if (customLinear != null) return customLinear;
        if (!isRotated()) {
            return new Matrix3(
                    sx, 0, 0,
                    0, sy, 0,
                    0, 0, sz);
        }
        double xx = x * x, yy = y * y, zz = z * z;
        double xy = x * y, xz = x * z, yz = y * z;
        double wx = w * x, wy = w * y, wz = w * z;
        return new Matrix3(
                (1.0 - 2.0 * (yy + zz)) * sx, (2.0 * (xy + wz)) * sx,       (2.0 * (xz - wy)) * sx,
                (2.0 * (xy - wz)) * sy,       (1.0 - 2.0 * (xx + zz)) * sy, (2.0 * (yz + wx)) * sy,
                (2.0 * (xz + wy)) * sz,       (2.0 * (yz - wx)) * sz,       (1.0 - 2.0 * (xx + yy)) * sz
        );
    }

    /** Writes the column-major 3x3 linear matrix into {@code out9[0..8]} with zero heap allocations. */
    public void writeLinear3x3(float[] out9) {
        if (customLinear != null) {
            customLinear.writeColumnMajor(out9);
            return;
        }
        if (!isRotated()) {
            out9[0] = (float) sx; out9[1] = 0f;         out9[2] = 0f;
            out9[3] = 0f;         out9[4] = (float) sy; out9[5] = 0f;
            out9[6] = 0f;         out9[7] = 0f;         out9[8] = (float) sz;
            return;
        }
        double xx = x * x, yy = y * y, zz = z * z;
        double xy = x * y, xz = x * z, yz = y * z;
        double wx = w * x, wy = w * y, wz = w * z;
        out9[0] = (float) ((1.0 - 2.0 * (yy + zz)) * sx);
        out9[1] = (float) ((2.0 * (xy + wz)) * sx);
        out9[2] = (float) ((2.0 * (xz - wy)) * sx);
        out9[3] = (float) ((2.0 * (xy - wz)) * sy);
        out9[4] = (float) ((1.0 - 2.0 * (xx + zz)) * sy);
        out9[5] = (float) ((2.0 * (yz + wx)) * sy);
        out9[6] = (float) ((2.0 * (xz + wy)) * sz);
        out9[7] = (float) ((2.0 * (yz - wx)) * sz);
        out9[8] = (float) ((1.0 - 2.0 * (xx + yy)) * sz);
    }

    /**
     * Writes the column-major inverse-transpose normal matrix {@code (L^-1)^T} into {@code out9[0..8]}
     * with zero heap allocations on non-singular TRS poses. Callers should normalize transformed normals.
     */
    public void writeNormal3x3(float[] out9) {
        if (customLinear != null) {
            customLinear.writeNormalColumnMajor(out9);
            return;
        }
        if (Math.abs(sx) <= 1e-12 || Math.abs(sy) <= 1e-12 || Math.abs(sz) <= 1e-12) {
            toLinearMatrix().writeNormalColumnMajor(out9);
            return;
        }
        double isx = 1.0 / sx, isy = 1.0 / sy, isz = 1.0 / sz;
        if (!isRotated()) {
            out9[0] = (float) isx; out9[1] = 0f;          out9[2] = 0f;
            out9[3] = 0f;          out9[4] = (float) isy; out9[5] = 0f;
            out9[6] = 0f;          out9[7] = 0f;          out9[8] = (float) isz;
            return;
        }
        double xx = x * x, yy = y * y, zz = z * z;
        double xy = x * y, xz = x * z, yz = y * z;
        double wx = w * x, wy = w * y, wz = w * z;
        out9[0] = (float) ((1.0 - 2.0 * (yy + zz)) * isx);
        out9[1] = (float) ((2.0 * (xy + wz)) * isx);
        out9[2] = (float) ((2.0 * (xz - wy)) * isx);
        out9[3] = (float) ((2.0 * (xy - wz)) * isy);
        out9[4] = (float) ((1.0 - 2.0 * (xx + zz)) * isy);
        out9[5] = (float) ((2.0 * (yz + wx)) * isy);
        out9[6] = (float) ((2.0 * (xz + wy)) * isz);
        out9[7] = (float) ((2.0 * (yz - wx)) * isz);
        out9[8] = (float) ((1.0 - 2.0 * (xx + yy)) * isz);
    }

    public Vec apply(Vec point) {
        if (customLinear != null) {
            return translation.plus(customLinear.transform(point));
        }
        double px = point.x() * sx;
        double py = point.y() * sy;
        double pz = point.z() * sz;
        if (!isRotated()) {
            return new Vec(translation.x() + px, translation.y() + py, translation.z() + pz);
        }
        double tx = 2.0 * (y * pz - z * py);
        double ty = 2.0 * (z * px - x * pz);
        double tz = 2.0 * (x * py - y * px);
        double rx = px + w * tx + (y * tz - z * ty);
        double ry = py + w * ty + (z * tx - x * tz);
        double rz = pz + w * tz + (x * ty - y * tx);
        return new Vec(translation.x() + rx, translation.y() + ry, translation.z() + rz);
    }

    /** Alias of {@link #apply(Vec)} for affine point transformation. */
    public Vec transformPoint(Vec point) {
        return apply(point);
    }

    /** Applies the 3x3 linear part {@code L * dir} without translation. */
    public Vec rotate(Vec dir) {
        if (customLinear != null) {
            return customLinear.transform(dir);
        }
        double px = dir.x() * sx;
        double py = dir.y() * sy;
        double pz = dir.z() * sz;
        if (!isRotated()) {
            return new Vec(px, py, pz);
        }
        double tx = 2.0 * (y * pz - z * py);
        double ty = 2.0 * (z * px - x * pz);
        double tz = 2.0 * (x * py - y * px);
        return new Vec(
                px + w * tx + (y * tz - z * ty),
                py + w * ty + (z * tx - x * tz),
                pz + w * tz + (x * ty - y * tx));
    }

    /** Transforms a surface normal by the inverse-transpose cofactor {@code sign(det) * cof(L)}, normalized. */
    public Vec transformNormal(Vec normal) {
        if (customLinear != null) {
            return customLinear.transformNormal(normal);
        }
        if (Math.abs(sx) <= 1e-12 || Math.abs(sy) <= 1e-12 || Math.abs(sz) <= 1e-12) {
            return toLinearMatrix().transformNormal(normal);
        }
        double nx = normal.x() / sx;
        double ny = normal.y() / sy;
        double nz = normal.z() / sz;
        if (isRotated()) {
            double tx = 2.0 * (y * nz - z * ny);
            double ty = 2.0 * (z * nx - x * nz);
            double tz = 2.0 * (x * ny - y * nx);
            double rx = nx + w * tx + (y * tz - z * ty);
            double ry = ny + w * ty + (z * tx - x * tz);
            double rz = nz + w * tz + (x * ty - y * tx);
            nx = rx; ny = ry; nz = rz;
        }
        double len2 = nx * nx + ny * ny + nz * nz;
        if (len2 > 1e-24 && Double.isFinite(len2)) {
            double inv = 1.0 / Math.sqrt(len2);
            return new Vec(nx * inv, ny * inv, nz * inv);
        }
        return normal;
    }

    public Pose compose(Pose p) {
        Objects.requireNonNull(p);
        if (this == IDENTITY) return p;
        if (p == IDENTITY) return this;
        Vec t = apply(p.translation);
        // Exact full 3x3 linear composition whenever either operand has customLinear or
        // parent non-uniform scale/mirror does not commute with child rotation (P0 #6 / Lock #6).
        if (customLinear != null || p.customLinear != null || ((sx != sy || sy != sz) && p.isRotated())) {
            Matrix3 combined = this.toLinearMatrix().mul(p.toLinearMatrix());
            return new Pose(t, 0, 0, 0, 1, 1, 1, 1, combined);
        }
        return new Pose(t,
                w * p.x + x * p.w + y * p.z - z * p.y,
                w * p.y - x * p.z + y * p.w + z * p.x,
                w * p.z + x * p.y - y * p.x + z * p.w,
                w * p.w - x * p.x - y * p.y - z * p.z,
                sx * p.sx, sy * p.sy, sz * p.sz, null);
    }

    public Pose interpolate(Pose b, double t) {
        Objects.requireNonNull(b);
        Vec pos = translation.times(1.0 - t).plus(b.translation.times(t));
        if (customLinear != null || b.customLinear != null) {
            Matrix3 lin = this.toLinearMatrix().lerp(b.toLinearMatrix(), t);
            return new Pose(pos, 0, 0, 0, 1, 1, 1, 1, lin);
        }
        double dot = x * b.x + y * b.y + z * b.z + w * b.w;
        double angle = Math.acos(Math.min(1.0, Math.abs(dot)));
        double left = 1.0 - t, right = t;
        if (angle > Math.sqrt(Math.ulp(1.0))) {
            left = Math.sin((1.0 - t) * angle) / Math.sin(angle);
            right = Math.sin(t * angle) / Math.sin(angle);
        }
        if (dot < 0.0) right = -right;
        return new Pose(pos,
                left * x + right * b.x,
                left * y + right * b.y,
                left * z + right * b.z,
                left * w + right * b.w,
                sx + (b.sx - sx) * t,
                sy + (b.sy - sy) * t,
                sz + (b.sz - sz) * t,
                null);
    }
}
