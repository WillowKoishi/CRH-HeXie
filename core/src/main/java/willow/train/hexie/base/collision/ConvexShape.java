package willow.train.hexie.base.collision;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java Z0 arbitrary-angle, arbitrary-convex-shape collision primitives with zero-allocation
 * SAT hot paths ({@link SatScratch}):
 * <ul>
 *   <li>{@link OrientedBox}: exact 3D Oriented Bounding Box (OBB) supporting arbitrary Euler/quaternion
 *       rotations (rotated FreePlace equipment, ModelWorkbench boxes, sloped parts, and world-vertical
 *       entity AABBs expressed inside arbitrary yaw/pitch/roll carriage {@link SupportFrame}s).</li>
 *   <li>{@link ConvexPolyhedron}: general convex polyhedron (sloped wedges, ramps, chamfered noses,
 *       arbitrary convex prisms/hulls) tested via exact 3D Separating Axis Theorem (SAT) &amp; continuous
 *       swept SAT.</li>
 * </ul>
 */
public sealed interface ConvexShape permits ConvexShape.OrientedBox, ConvexShape.ConvexPolyhedron {
    double AXIS_EPS = 1.0e-9;

    /** Reusable per-thread scratch buffer eliminating heap allocations inside SAT &amp; swept SAT loops. */
    final class SatScratch {
        final double[] proj = new double[4]; // [minA, maxA, minB, maxB]
        double tFirst;
        double tLast;
        double bestDepth;
        double nx, ny, nz;
        boolean hasHit;
    }

    /** Tight axis-aligned bounding box in carriage-local space for fast spatial-grid broad-phase culling. */
    AABB localBounds();

    /** Returns true if this shape is an axis-aligned box (eligible for bake-time greedy span merging). */
    default boolean isAxisAlignedBox() { return false; }

    /** Projects this shape onto unit axis {@code (ax, ay, az)}, writing {@code [min, max]} at {@code out[offset..offset+1]}. */
    void projectOnto(double ax, double ay, double az, double[] out, int offset);

    /**
     * Exact ray segment intersection against this convex shape (for arbitrary-angle floor probing).
     * Returns the outward surface unit normal at entry, or {@code null} if the segment misses or starts inside.
     */
    Vec rayEntryNormal(Vec start, Vec end);

    // =========================================================================
    // 1. Exact 3D Oriented Bounding Box (OBB)
    // =========================================================================
    final class OrientedBox implements ConvexShape {
        public final double cx, cy, cz;
        public final double hx, hy, hz;
        public final double xx, xy, xz; // axisX
        public final double yx, yy, yz; // axisY
        public final double zx, zy, zz; // axisZ
        private final boolean axisAligned;
        private final AABB localBounds;

        private OrientedBox(double cx, double cy, double cz,
                            double hx, double hy, double hz,
                            double xx, double xy, double xz,
                            double yx, double yy, double yz,
                            double zx, double zy, double zz,
                            boolean axisAligned, AABB localBounds) {
            this.cx = cx; this.cy = cy; this.cz = cz;
            this.hx = hx; this.hy = hy; this.hz = hz;
            this.xx = xx; this.xy = xy; this.xz = xz;
            this.yx = yx; this.yy = yy; this.yz = yz;
            this.zx = zx; this.zy = zy; this.zz = zz;
            this.axisAligned = axisAligned;
            this.localBounds = localBounds;
        }

        public static OrientedBox of(Vec center, Vec halfExtents, Vec axisX, Vec axisY, Vec axisZ) {
            double hx = Math.abs(halfExtents.x());
            double hy = Math.abs(halfExtents.y());
            double hz = Math.abs(halfExtents.z());
            double ex = Math.abs(axisX.x()) * hx + Math.abs(axisY.x()) * hy + Math.abs(axisZ.x()) * hz;
            double ey = Math.abs(axisX.y()) * hx + Math.abs(axisY.y()) * hy + Math.abs(axisZ.y()) * hz;
            double ez = Math.abs(axisX.z()) * hx + Math.abs(axisY.z()) * hy + Math.abs(axisZ.z()) * hz;
            AABB bounds = new AABB(
                    new Vec(center.x() - ex, center.y() - ey, center.z() - ez),
                    new Vec(center.x() + ex, center.y() + ey, center.z() + ez));
            boolean aa = Math.abs(axisX.x() - 1.0) < 1e-9 && Math.abs(axisY.y() - 1.0) < 1e-9 && Math.abs(axisZ.z() - 1.0) < 1e-9;
            return new OrientedBox(
                    center.x(), center.y(), center.z(), hx, hy, hz,
                    axisX.x(), axisX.y(), axisX.z(),
                    axisY.x(), axisY.y(), axisY.z(),
                    axisZ.x(), axisZ.y(), axisZ.z(),
                    aa, bounds);
        }

        /** Axis-aligned box in local space (zero rotation). */
        public static OrientedBox fromAabb(AABB box) {
            double cx = (box.min().x() + box.max().x()) * 0.5;
            double cy = (box.min().y() + box.max().y()) * 0.5;
            double cz = (box.min().z() + box.max().z()) * 0.5;
            double hx = (box.max().x() - box.min().x()) * 0.5;
            double hy = (box.max().y() - box.min().y()) * 0.5;
            double hz = (box.max().z() - box.min().z()) * 0.5;
            return new OrientedBox(cx, cy, cz, hx, hy, hz, 1, 0, 0, 0, 1, 0, 0, 0, 1, true, box);
        }

        /** Arbitrary rotated local box (e.g., FreePlace model rotated by arbitrary yaw/pitch/roll). */
        public static OrientedBox fromLocalBoxTransformed(AABB unrotatedBox, Vec pivotLocal,
                                                          Quat rotation, Vec translationLocal) {
            Quat q = rotation == null ? Quat.IDENTITY : rotation.normalize();
            Vec rawCenter = new Vec(
                    (unrotatedBox.min().x() + unrotatedBox.max().x()) * 0.5,
                    (unrotatedBox.min().y() + unrotatedBox.max().y()) * 0.5,
                    (unrotatedBox.min().z() + unrotatedBox.max().z()) * 0.5);
            Vec half = new Vec(
                    (unrotatedBox.max().x() - unrotatedBox.min().x()) * 0.5,
                    (unrotatedBox.max().y() - unrotatedBox.min().y()) * 0.5,
                    (unrotatedBox.max().z() - unrotatedBox.min().z()) * 0.5);
            Vec rotatedCenter = pivotLocal.add(q.rotate(rawCenter.subtract(pivotLocal))).add(translationLocal);
            return of(rotatedCenter, half,
                    q.rotate(new Vec(1, 0, 0)),
                    q.rotate(new Vec(0, 1, 0)),
                    q.rotate(new Vec(0, 0, 1)));
        }

        /** Expresses a world-axis-aligned entity AABB as an exact {@link OrientedBox} inside any {@link SupportFrame}. */
        public static OrientedBox fromWorldAabbInFrame(AABB worldBox, SupportFrame frame) {
            Vec worldCenter = new Vec(
                    (worldBox.min().x() + worldBox.max().x()) * 0.5,
                    (worldBox.min().y() + worldBox.max().y()) * 0.5,
                    (worldBox.min().z() + worldBox.max().z()) * 0.5);
            double hx = (worldBox.max().x() - worldBox.min().x()) * 0.5;
            double hy = (worldBox.max().y() - worldBox.min().y()) * 0.5;
            double hz = (worldBox.max().z() - worldBox.min().z()) * 0.5;
            Vec lc = frame.local(worldCenter);
            return of(lc, new Vec(hx, hy, hz),
                    new Vec(frame.x().x(), frame.y().x(), frame.z().x()),
                    new Vec(frame.x().y(), frame.y().y(), frame.z().y()),
                    new Vec(frame.x().z(), frame.y().z(), frame.z().z()));
        }

        public OrientedBox translated(double dx, double dy, double dz) {
            return new OrientedBox(
                    cx + dx, cy + dy, cz + dz, hx, hy, hz,
                    xx, xy, xz, yx, yy, yz, zx, zy, zz,
                    axisAligned, AabbCollisionSolver.translate(localBounds, dx, dy, dz));
        }

        public OrientedBox translated(Vec d) {
            return translated(d.x(), d.y(), d.z());
        }

        public OrientedBox inflated(double margin) {
            return of(new Vec(cx, cy, cz), new Vec(hx + margin, hy + margin, hz + margin),
                    new Vec(xx, xy, xz), new Vec(yx, yy, yz), new Vec(zx, zy, zz));
        }

        public Vec center() { return new Vec(cx, cy, cz); }
        @Override public boolean isAxisAlignedBox() { return axisAligned; }
        @Override public AABB localBounds() { return localBounds; }

        @Override
        public void projectOnto(double ax, double ay, double az, double[] out, int offset) {
            double c = cx * ax + cy * ay + cz * az;
            double r = Math.abs(xx * ax + xy * ay + xz * az) * hx
                    + Math.abs(yx * ax + yy * ay + yz * az) * hy
                    + Math.abs(zx * ax + zy * ay + zz * az) * hz;
            out[offset] = c - r;
            out[offset + 1] = c + r;
        }

        @Override
        public Vec rayEntryNormal(Vec start, Vec end) {
            double rsx = start.x() - cx, rsy = start.y() - cy, rsz = start.z() - cz;
            double rex = end.x() - cx, rey = end.y() - cy, rez = end.z() - cz;
            double sx = rsx * xx + rsy * xy + rsz * xz;
            double sy = rsx * yx + rsy * yy + rsz * yz;
            double sz = rsx * zx + rsy * zy + rsz * zz;
            if (Math.abs(sx) < hx && Math.abs(sy) < hy && Math.abs(sz) < hz) {
                return null;
            }
            double ex = rex * xx + rey * xy + rez * xz;
            double ey = rex * yx + rey * yy + rez * yz;
            double ez = rex * zx + rey * zy + rez * zz;

            double tMin = 0.0, tMax = 1.0;
            int hitAxis = -1;
            double hitSign = 0.0;

            for (int i = 0; i < 3; i++) {
                double si = i == 0 ? sx : (i == 1 ? sy : sz);
                double di = (i == 0 ? ex : (i == 1 ? ey : ez)) - si;
                double hi = i == 0 ? hx : (i == 1 ? hy : hz);
                if (Math.abs(di) < 1.0e-12) {
                    if (si < -hi || si > hi) return null;
                } else {
                    double inv = 1.0 / di;
                    double t1 = (-hi - si) * inv;
                    double t2 = (hi - si) * inv;
                    double sign = -1.0;
                    if (t1 > t2) {
                        double tmp = t1; t1 = t2; t2 = tmp;
                        sign = 1.0;
                    }
                    if (t1 > tMin) {
                        tMin = t1;
                        hitAxis = i;
                        hitSign = sign;
                    }
                    if (t2 < tMax) tMax = t2;
                    if (tMin > tMax) return null;
                }
            }
            if (hitAxis < 0) return null;
            return switch (hitAxis) {
                case 0 -> new Vec(xx * hitSign, xy * hitSign, xz * hitSign);
                case 1 -> new Vec(yx * hitSign, yy * hitSign, yz * hitSign);
                default -> new Vec(zx * hitSign, zy * hitSign, zz * hitSign);
            };
        }
    }

    // =========================================================================
    // 2. General Arbitrary Convex Polyhedron (Wedges, Ramps, Sloped Noses, Convex Hulls)
    // =========================================================================
    final class ConvexPolyhedron implements ConvexShape {
        final double[] vx, vy, vz;
        final double[] fnx, fny, fnz, fOffset;
        final double[] ux, uy, uz; // unique face normals
        final double[] ex, ey, ez; // unique edge dirs
        private final AABB localBounds;

        private ConvexPolyhedron(double[] vx, double[] vy, double[] vz,
                                 double[] fnx, double[] fny, double[] fnz, double[] fOffset,
                                 double[] ux, double[] uy, double[] uz,
                                 double[] ex, double[] ey, double[] ez,
                                 AABB localBounds) {
            this.vx = vx; this.vy = vy; this.vz = vz;
            this.fnx = fnx; this.fny = fny; this.fnz = fnz; this.fOffset = fOffset;
            this.ux = ux; this.uy = uy; this.uz = uz;
            this.ex = ex; this.ey = ey; this.ez = ez;
            this.localBounds = localBounds;
        }

        public static ConvexPolyhedron fromFaces(List<Vec> vertices, List<int[]> faces) {
            Objects.requireNonNull(vertices, "vertices");
            Objects.requireNonNull(faces, "faces");
            if (vertices.size() < 4 || faces.size() < 4) {
                throw new IllegalArgumentException("ConvexPolyhedron requires at least 4 vertices and 4 faces");
            }
            int vn = vertices.size();
            double[] vx = new double[vn], vy = new double[vn], vz = new double[vn];
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            double cx = 0, cy = 0, cz = 0;
            for (int i = 0; i < vn; i++) {
                Vec v = vertices.get(i);
                vx[i] = v.x(); vy[i] = v.y(); vz[i] = v.z();
                if (v.x() < minX) minX = v.x();
                if (v.y() < minY) minY = v.y();
                if (v.z() < minZ) minZ = v.z();
                if (v.x() > maxX) maxX = v.x();
                if (v.y() > maxY) maxY = v.y();
                if (v.z() > maxZ) maxZ = v.z();
                cx += v.x(); cy += v.y(); cz += v.z();
            }
            cx /= vn; cy /= vn; cz /= vn;
            AABB bounds = new AABB(new Vec(minX, minY, minZ), new Vec(maxX, maxY, maxZ));

            List<Vec> planeNormals = new ArrayList<>(faces.size());
            List<Double> planeOffsets = new ArrayList<>(faces.size());
            List<Vec> uniqueNormals = new ArrayList<>();
            List<Vec> uniqueEdges = new ArrayList<>();

            for (int[] f : faces) {
                if (f.length < 3) continue;
                Vec v0 = vertices.get(f[0]);
                Vec v1 = vertices.get(f[1]);
                Vec v2 = vertices.get(f[2]);
                Vec n = normalize(v1.subtract(v0).cross(v2.subtract(v0)));
                if (n == null) continue;
                if (n.x() * (v0.x() - cx) + n.y() * (v0.y() - cy) + n.z() * (v0.z() - cz) < 0.0) {
                    n = n.scale(-1.0);
                }
                planeNormals.add(n);
                planeOffsets.add(n.x() * v0.x() + n.y() * v0.y() + n.z() * v0.z());
                addUniqueAxis(uniqueNormals, n);

                for (int i = 0; i < f.length; i++) {
                    Vec a = vertices.get(f[i]);
                    Vec b = vertices.get(f[(i + 1) % f.length]);
                    Vec e = normalize(b.subtract(a));
                    if (e != null) addUniqueAxis(uniqueEdges, e);
                }
            }

            int pn = planeNormals.size();
            double[] fnx = new double[pn], fny = new double[pn], fnz = new double[pn], fOff = new double[pn];
            for (int i = 0; i < pn; i++) {
                Vec n = planeNormals.get(i);
                fnx[i] = n.x(); fny[i] = n.y(); fnz[i] = n.z(); fOff[i] = planeOffsets.get(i);
            }
            int un = uniqueNormals.size();
            double[] ux = new double[un], uy = new double[un], uz = new double[un];
            for (int i = 0; i < un; i++) {
                Vec n = uniqueNormals.get(i);
                ux[i] = n.x(); uy[i] = n.y(); uz[i] = n.z();
            }
            int en = uniqueEdges.size();
            double[] ex = new double[en], ey = new double[en], ez = new double[en];
            for (int i = 0; i < en; i++) {
                Vec e = uniqueEdges.get(i);
                ex[i] = e.x(); ey[i] = e.y(); ez[i] = e.z();
            }
            return new ConvexPolyhedron(vx, vy, vz, fnx, fny, fnz, fOff, ux, uy, uz, ex, ey, ez, bounds);
        }

        /** Sloped wedge / ramp occupying {@code [min..max]} sloping upward toward {@code +Z}. */
        public static ConvexPolyhedron slopeRamp(AABB box) {
            double x0 = box.min().x(), y0 = box.min().y(), z0 = box.min().z();
            double x1 = box.max().x(), y1 = box.max().y(), z1 = box.max().z();
            List<Vec> verts = List.of(
                    new Vec(x0, y0, z0),
                    new Vec(x1, y0, z0),
                    new Vec(x1, y0, z1),
                    new Vec(x0, y0, z1),
                    new Vec(x0, y1, z1),
                    new Vec(x1, y1, z1)
            );
            List<int[]> faces = List.of(
                    new int[]{0, 3, 2, 1},
                    new int[]{3, 4, 5, 2},
                    new int[]{0, 1, 5, 4},
                    new int[]{0, 4, 3},
                    new int[]{1, 2, 5}
            );
            return fromFaces(verts, faces);
        }

        /** Returns a rigidly rotated &amp; translated copy of this polyhedron. */
        public ConvexPolyhedron transformed(Vec pivot, Quat rotation, Vec translation) {
            Quat q = rotation == null ? Quat.IDENTITY : rotation.normalize();
            int vn = vx.length;
            double[] nvx = new double[vn], nvy = new double[vn], nvz = new double[vn];
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < vn; i++) {
                Vec r = pivot.add(q.rotate(new Vec(vx[i] - pivot.x(), vy[i] - pivot.y(), vz[i] - pivot.z()))).add(translation);
                nvx[i] = r.x(); nvy[i] = r.y(); nvz[i] = r.z();
                if (r.x() < minX) minX = r.x();
                if (r.y() < minY) minY = r.y();
                if (r.z() < minZ) minZ = r.z();
                if (r.x() > maxX) maxX = r.x();
                if (r.y() > maxY) maxY = r.y();
                if (r.z() > maxZ) maxZ = r.z();
            }
            int pn = fnx.length;
            double[] nfnx = new double[pn], nfny = new double[pn], nfnz = new double[pn], nfOff = new double[pn];
            for (int i = 0; i < pn; i++) {
                Vec nn = q.rotate(new Vec(fnx[i], fny[i], fnz[i]));
                nfnx[i] = nn.x(); nfny[i] = nn.y(); nfnz[i] = nn.z();
                double d = Double.NEGATIVE_INFINITY;
                for (int j = 0; j < vn; j++) {
                    double p = nn.x() * nvx[j] + nn.y() * nvy[j] + nn.z() * nvz[j];
                    if (p > d) d = p;
                }
                nfOff[i] = d;
            }
            int un = ux.length;
            double[] nux = new double[un], nuy = new double[un], nuz = new double[un];
            for (int i = 0; i < un; i++) {
                Vec nn = q.rotate(new Vec(ux[i], uy[i], uz[i]));
                nux[i] = nn.x(); nuy[i] = nn.y(); nuz[i] = nn.z();
            }
            int en = ex.length;
            double[] nex = new double[en], ney = new double[en], nez = new double[en];
            for (int i = 0; i < en; i++) {
                Vec ne = q.rotate(new Vec(ex[i], ey[i], ez[i]));
                nex[i] = ne.x(); ney[i] = ne.y(); nez[i] = ne.z();
            }
            return new ConvexPolyhedron(nvx, nvy, nvz, nfnx, nfny, nfnz, nfOff, nux, nuy, nuz, nex, ney, nez,
                    new AABB(new Vec(minX, minY, minZ), new Vec(maxX, maxY, maxZ)));
        }

        @Override public AABB localBounds() { return localBounds; }

        @Override
        public void projectOnto(double ax, double ay, double az, double[] out, int offset) {
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < vx.length; i++) {
                double p = vx[i] * ax + vy[i] * ay + vz[i] * az;
                if (p < min) min = p;
                if (p > max) max = p;
            }
            out[offset] = min;
            out[offset + 1] = max;
        }

        @Override
        public Vec rayEntryNormal(Vec start, Vec end) {
            double dx = end.x() - start.x(), dy = end.y() - start.y(), dz = end.z() - start.z();
            double tEnter = 0.0, tExit = 1.0;
            int enterIdx = -1;
            boolean strictlyInside = true;
            for (int i = 0; i < fnx.length; i++) {
                double dist = fnx[i] * start.x() + fny[i] * start.y() + fnz[i] * start.z() - fOffset[i];
                if (dist >= 0.0) strictlyInside = false;
                double denom = fnx[i] * dx + fny[i] * dy + fnz[i] * dz;
                if (Math.abs(denom) < 1.0e-12) {
                    if (dist > 0.0) return null;
                } else {
                    double t = -dist / denom;
                    if (denom < 0.0) {
                        if (t > tEnter) {
                            tEnter = t;
                            enterIdx = i;
                        }
                    } else if (t < tExit) {
                        tExit = t;
                    }
                    if (tEnter > tExit) return null;
                }
            }
            return (strictlyInside || enterIdx < 0) ? null : new Vec(fnx[enterIdx], fny[enterIdx], fnz[enterIdx]);
        }
    }

    // =========================================================================
    // 3. Zero-Allocation Exact 3D SAT Overlap MTV & Continuous Swept SAT
    // =========================================================================

    /**
     * Static 3D SAT overlap test writing result into {@code s} ({@code s.hasHit, s.bestDepth, s.nx/ny/nz}).
     * Allocates ZERO objects on the hot path!
     */
    static boolean overlapMtv(OrientedBox mover, ConvexShape obstacle, SatScratch s) {
        if (!AabbCollisionSolver.intersects(mover.localBounds(), obstacle.localBounds())) {
            s.hasHit = false;
            return false;
        }
        s.bestDepth = Double.POSITIVE_INFINITY;
        s.hasHit = false;

        // 1. Mover's 3 orthonormal axes
        if (!testOverlapAxis(mover, obstacle, mover.xx, mover.xy, mover.xz, s)) return false;
        if (!testOverlapAxis(mover, obstacle, mover.yx, mover.yy, mover.yz, s)) return false;
        if (!testOverlapAxis(mover, obstacle, mover.zx, mover.zy, mover.zz, s)) return false;

        // 2. Obstacle's face normals + edge x edge cross products (zero List allocations!)
        if (obstacle instanceof OrientedBox ob) {
            if (!testOverlapAxis(mover, ob, ob.xx, ob.xy, ob.xz, s)) return false;
            if (!testOverlapAxis(mover, ob, ob.yx, ob.yy, ob.yz, s)) return false;
            if (!testOverlapAxis(mover, ob, ob.zx, ob.zy, ob.zz, s)) return false;
            if (!(mover.isAxisAlignedBox() && ob.isAxisAlignedBox())) {
                if (!testOverlapCross3x3(mover, ob, s)) return false;
            }
        } else if (obstacle instanceof ConvexPolyhedron poly) {
            for (int i = 0; i < poly.ux.length; i++) {
                if (!testOverlapAxis(mover, poly, poly.ux[i], poly.uy[i], poly.uz[i], s)) return false;
            }
            for (int i = 0; i < poly.ex.length; i++) {
                double bx = poly.ex[i], by = poly.ey[i], bz = poly.ez[i];
                if (!testOverlapCross(mover, poly, mover.xx, mover.xy, mover.xz, bx, by, bz, s)) return false;
                if (!testOverlapCross(mover, poly, mover.yx, mover.yy, mover.yz, bx, by, bz, s)) return false;
                if (!testOverlapCross(mover, poly, mover.zx, mover.zy, mover.zz, bx, by, bz, s)) return false;
            }
        }
        return s.hasHit;
    }

    /**
     * Exact continuous 3D Swept SAT writing earliest hit into {@code s} ({@code s.hasHit, s.tFirst, s.nx/ny/nz}).
     * Allocates ZERO objects on the hot path!
     */
    static boolean sweep(OrientedBox mover, double dx, double dy, double dz, ConvexShape obstacle, SatScratch s) {
        AABB mb = mover.localBounds();
        double sMinX = mb.min().x() + Math.min(0.0, dx), sMaxX = mb.max().x() + Math.max(0.0, dx);
        double sMinY = mb.min().y() + Math.min(0.0, dy), sMaxY = mb.max().y() + Math.max(0.0, dy);
        double sMinZ = mb.min().z() + Math.min(0.0, dz), sMaxZ = mb.max().z() + Math.max(0.0, dz);
        AABB obBounds = obstacle.localBounds();
        if (sMaxX <= obBounds.min().x() || sMinX >= obBounds.max().x()
                || sMaxY <= obBounds.min().y() || sMinY >= obBounds.max().y()
                || sMaxZ <= obBounds.min().z() || sMinZ >= obBounds.max().z()) {
            s.hasHit = false;
            return false;
        }

        s.tFirst = -1.0e-12;
        s.tLast = 1.0;
        s.hasHit = false;

        if (!testSweepAxis(mover, dx, dy, dz, obstacle, mover.xx, mover.xy, mover.xz, s)) return false;
        if (!testSweepAxis(mover, dx, dy, dz, obstacle, mover.yx, mover.yy, mover.yz, s)) return false;
        if (!testSweepAxis(mover, dx, dy, dz, obstacle, mover.zx, mover.zy, mover.zz, s)) return false;

        if (obstacle instanceof OrientedBox ob) {
            if (!testSweepAxis(mover, dx, dy, dz, ob, ob.xx, ob.xy, ob.xz, s)) return false;
            if (!testSweepAxis(mover, dx, dy, dz, ob, ob.yx, ob.yy, ob.yz, s)) return false;
            if (!testSweepAxis(mover, dx, dy, dz, ob, ob.zx, ob.zy, ob.zz, s)) return false;
            if (!(mover.isAxisAlignedBox() && ob.isAxisAlignedBox())) {
                if (!testSweepCross3x3(mover, dx, dy, dz, ob, s)) return false;
            }
        } else if (obstacle instanceof ConvexPolyhedron poly) {
            for (int i = 0; i < poly.ux.length; i++) {
                if (!testSweepAxis(mover, dx, dy, dz, poly, poly.ux[i], poly.uy[i], poly.uz[i], s)) return false;
            }
            for (int i = 0; i < poly.ex.length; i++) {
                double bx = poly.ex[i], by = poly.ey[i], bz = poly.ez[i];
                if (!testSweepCross(mover, dx, dy, dz, poly, mover.xx, mover.xy, mover.xz, bx, by, bz, s)) return false;
                if (!testSweepCross(mover, dx, dy, dz, poly, mover.yx, mover.yy, mover.yz, bx, by, bz, s)) return false;
                if (!testSweepCross(mover, dx, dy, dz, poly, mover.zx, mover.zy, mover.zz, bx, by, bz, s)) return false;
            }
        }
        if (s.hasHit && s.tFirst >= -1.0e-12 && s.tFirst <= 1.0 && s.tFirst <= s.tLast) {
            if (s.tFirst < 0.0) s.tFirst = 0.0;
            return true;
        }
        return false;
    }

    private static boolean testOverlapCross3x3(OrientedBox a, OrientedBox b, SatScratch s) {
        return testOverlapCross(a, b, a.xx, a.xy, a.xz, b.xx, b.xy, b.xz, s)
                && testOverlapCross(a, b, a.xx, a.xy, a.xz, b.yx, b.yy, b.yz, s)
                && testOverlapCross(a, b, a.xx, a.xy, a.xz, b.zx, b.zy, b.zz, s)
                && testOverlapCross(a, b, a.yx, a.yy, a.yz, b.xx, b.xy, b.xz, s)
                && testOverlapCross(a, b, a.yx, a.yy, a.yz, b.yx, b.yy, b.yz, s)
                && testOverlapCross(a, b, a.yx, a.yy, a.yz, b.zx, b.zy, b.zz, s)
                && testOverlapCross(a, b, a.zx, a.zy, a.zz, b.xx, b.xy, b.xz, s)
                && testOverlapCross(a, b, a.zx, a.zy, a.zz, b.yx, b.yy, b.yz, s)
                && testOverlapCross(a, b, a.zx, a.zy, a.zz, b.zx, b.zy, b.zz, s);
    }

    private static boolean testSweepCross3x3(OrientedBox a, double dx, double dy, double dz, OrientedBox b, SatScratch s) {
        return testSweepCross(a, dx, dy, dz, b, a.xx, a.xy, a.xz, b.xx, b.xy, b.xz, s)
                && testSweepCross(a, dx, dy, dz, b, a.xx, a.xy, a.xz, b.yx, b.yy, b.yz, s)
                && testSweepCross(a, dx, dy, dz, b, a.xx, a.xy, a.xz, b.zx, b.zy, b.zz, s)
                && testSweepCross(a, dx, dy, dz, b, a.yx, a.yy, a.yz, b.xx, b.xy, b.xz, s)
                && testSweepCross(a, dx, dy, dz, b, a.yx, a.yy, a.yz, b.yx, b.yy, b.yz, s)
                && testSweepCross(a, dx, dy, dz, b, a.yx, a.yy, a.yz, b.zx, b.zy, b.zz, s)
                && testSweepCross(a, dx, dy, dz, b, a.zx, a.zy, a.zz, b.xx, b.xy, b.xz, s)
                && testSweepCross(a, dx, dy, dz, b, a.zx, a.zy, a.zz, b.yx, b.yy, b.yz, s)
                && testSweepCross(a, dx, dy, dz, b, a.zx, a.zy, a.zz, b.zx, b.zy, b.zz, s);
    }

    private static boolean testOverlapCross(OrientedBox mover, ConvexShape obstacle,
                                            double ax, double ay, double az,
                                            double bx, double by, double bz, SatScratch s) {
        double cx = ay * bz - az * by;
        double cy = az * bx - ax * bz;
        double cz = ax * by - ay * bx;
        double lenSq = cx * cx + cy * cy + cz * cz;
        if (lenSq < AXIS_EPS * AXIS_EPS) return true;
        double inv = 1.0 / Math.sqrt(lenSq);
        return testOverlapAxis(mover, obstacle, cx * inv, cy * inv, cz * inv, s);
    }

    private static boolean testSweepCross(OrientedBox mover, double dx, double dy, double dz, ConvexShape obstacle,
                                          double ax, double ay, double az,
                                          double bx, double by, double bz, SatScratch s) {
        double cx = ay * bz - az * by;
        double cy = az * bx - ax * bz;
        double cz = ax * by - ay * bx;
        double lenSq = cx * cx + cy * cy + cz * cz;
        if (lenSq < AXIS_EPS * AXIS_EPS) return true;
        double inv = 1.0 / Math.sqrt(lenSq);
        return testSweepAxis(mover, dx, dy, dz, obstacle, cx * inv, cy * inv, cz * inv, s);
    }

    private static boolean testOverlapAxis(OrientedBox mover, ConvexShape obstacle,
                                           double ax, double ay, double az, SatScratch s) {
        mover.projectOnto(ax, ay, az, s.proj, 0);
        obstacle.projectOnto(ax, ay, az, s.proj, 2);
        double minA = s.proj[0], maxA = s.proj[1];
        double minB = s.proj[2], maxB = s.proj[3];
        if (maxA <= minB || maxB <= minA) {
            s.hasHit = false;
            return false;
        }
        double pushPos = maxB - minA;
        double pushNeg = maxA - minB;
        double depth;
        double sign;
        if (pushPos <= pushNeg) {
            depth = pushPos;
            sign = 1.0;
        } else {
            depth = pushNeg;
            sign = -1.0;
        }
        if (depth < s.bestDepth) {
            s.bestDepth = depth;
            s.nx = ax * sign;
            s.ny = ay * sign;
            s.nz = az * sign;
            s.hasHit = true;
        }
        return true;
    }

    private static boolean testSweepAxis(OrientedBox mover, double dx, double dy, double dz,
                                         ConvexShape obstacle, double ax, double ay, double az, SatScratch s) {
        mover.projectOnto(ax, ay, az, s.proj, 0);
        obstacle.projectOnto(ax, ay, az, s.proj, 2);
        double minA = s.proj[0], maxA = s.proj[1];
        double minB = s.proj[2], maxB = s.proj[3];
        double v = dx * ax + dy * ay + dz * az;

        if (Math.abs(v) < 1.0e-12) {
            return maxA > minB && maxB > minA;
        }

        double tEnter, tExit;
        double sign;
        if (v > 0.0) {
            if (minA >= maxB) return false;
            tEnter = (minB - maxA) / v;
            tExit = (maxB - minA) / v;
            sign = -1.0;
        } else {
            if (maxA <= minB) return false;
            tEnter = (maxB - minA) / v;
            tExit = (minB - maxA) / v;
            sign = 1.0;
        }

        if (tEnter > s.tFirst) {
            s.tFirst = tEnter;
            s.nx = ax * sign;
            s.ny = ay * sign;
            s.nz = az * sign;
            s.hasHit = true;
        }
        if (tExit < s.tLast) {
            s.tLast = tExit;
        }
        return s.tFirst <= s.tLast && s.tLast >= 0.0 && s.tFirst <= 1.0;
    }

    private static void addUniqueAxis(List<Vec> list, Vec axis) {
        for (Vec existing : list) {
            if (Math.abs(existing.x() * axis.x() + existing.y() * axis.y() + existing.z() * axis.z()) > 1.0 - 1.0e-6) {
                return;
            }
        }
        list.add(axis);
    }

    private static Vec normalize(Vec v) {
        double lenSq = v.x() * v.x() + v.y() * v.y() + v.z() * v.z();
        if (lenSq < AXIS_EPS * AXIS_EPS) return null;
        return v.scale(1.0 / Math.sqrt(lenSq));
    }
}
