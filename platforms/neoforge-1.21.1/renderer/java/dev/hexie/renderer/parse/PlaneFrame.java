package dev.hexie.renderer.parse;

import dev.hexie.renderer.Vec;

/**
 * Orthonormal projection basis (u, v, w) defined by a surface facing:
 * - outward = surface outward unit normal
 * - w = -outward (points inward into the cut volume)
 * - u = right along the surface when looking at the face from outside
 * - v = up along the surface when looking at the face from outside
 * Note: u x v = outward = -w (standard screen-like 2D coordinates on the face).
 */
public record PlaneFrame(Vec origin, Vec u, Vec v, Vec w) {
    public enum CardinalFace {
        NORTH(new Vec(0, 0, -1), new Vec(-1, 0, 0), new Vec(0, 1, 0)),
        SOUTH(new Vec(0, 0, 1),  new Vec(1, 0, 0),  new Vec(0, 1, 0)),
        EAST (new Vec(1, 0, 0),  new Vec(0, 0, -1), new Vec(0, 1, 0)),
        WEST (new Vec(-1, 0, 0), new Vec(0, 0, 1),  new Vec(0, 1, 0)),
        UP   (new Vec(0, 1, 0),  new Vec(1, 0, 0),  new Vec(0, 0, -1)),
        DOWN (new Vec(0, -1, 0), new Vec(1, 0, 0),  new Vec(0, 0, 1));

        private final Vec outward, u, v;
        CardinalFace(Vec outward, Vec u, Vec v) {
            this.outward = outward;
            this.u = u;
            this.v = v;
        }
        public Vec outward() { return outward; }
        public Vec inward() { return outward.times(-1); }
        public Vec u() { return u; }
        public Vec v() { return v; }

        public PlaneFrame frameAt(Vec origin) {
            return new PlaneFrame(origin, u, v, inward());
        }

        public static CardinalFace fromNormal(Vec outward) {
            CardinalFace best = NORTH;
            double bestDot = Double.NEGATIVE_INFINITY;
            for (var face : values()) {
                double d = face.outward.dot(outward);
                if (d > bestDot) {
                    bestDot = d;
                    best = face;
                }
            }
            return best;
        }
    }

    public record UV(double u, double v) {
        static double cross2D(UV a, UV b, UV c) {
            return (b.u() - a.u()) * (c.v() - a.v()) - (b.v() - a.v()) * (c.u() - a.u());
        }

        static double distSq(UV a, UV b) {
            double du = a.u() - b.u(), dv = a.v() - b.v();
            return du * du + dv * dv;
        }
    }

    /** Conservative rejection against a window or decal's footprint. Never clip along depth here. */
    record Footprint(PlaneFrame frame, double minU, double maxU, double minV, double maxV) {
        // A linear projection reaches its extrema at opposite corners, including tilted bases.
        boolean disjoint(dev.hexie.renderer.Bounds box) {
            return outside(box.low(), box.high(), frame.u(), minU, maxU)
                    || outside(box.low(), box.high(), frame.v(), minV, maxV);
        }

        private boolean outside(Vec low, Vec high, Vec axis, double lo, double hi) {
            Vec o = frame.origin();
            double x0 = ((axis.x() < 0 ? high.x() : low.x()) - o.x()) * axis.x();
            double y0 = ((axis.y() < 0 ? high.y() : low.y()) - o.y()) * axis.y();
            double z0 = ((axis.z() < 0 ? high.z() : low.z()) - o.z()) * axis.z();
            if (x0 + y0 + z0 > hi) return true;
            double x1 = ((axis.x() < 0 ? low.x() : high.x()) - o.x()) * axis.x();
            double y1 = ((axis.y() < 0 ? low.y() : high.y()) - o.y()) * axis.y();
            double z1 = ((axis.z() < 0 ? low.z() : high.z()) - o.z()) * axis.z();
            return x1 + y1 + z1 < lo;
        }

        boolean disjoint(CompiledMesh.Tri tri) {
            Vec a = tri.a().pos(), b = tri.b().pos(), c = tri.c().pos();
            return outside(a, b, c, frame.u(), minU, maxU) || outside(a, b, c, frame.v(), minV, maxV);
        }

        private boolean outside(Vec a, Vec b, Vec c, Vec axis, double lo, double hi) {
            double d = project(a, axis);
            return d < lo && project(b, axis) < lo && project(c, axis) < lo
                    || d > hi && project(b, axis) > hi && project(c, axis) > hi;
        }

        private double project(Vec p, Vec axis) {
            Vec o = frame.origin();
            return (p.x() - o.x()) * axis.x() + (p.y() - o.y()) * axis.y() + (p.z() - o.z()) * axis.z();
        }
    }

    /** Edge clearances in 1/16 block units when placing on a 1x1 block face. */
    public record GridMargins(int leftPx, int rightPx, int topPx, int bottomPx, int snapU, int snapV) {}

    public static PlaneFrame fromInward(Vec origin, Vec inwardDir) {
        double len = Math.sqrt(inwardDir.dot(inwardDir));
        if (!(len > 1e-12)) throw new IllegalArgumentException("zero inward direction");
        Vec w = inwardDir.times(1.0 / len);
        Vec outward = w.times(-1);
        // Align with cardinal basis if nearly axis-aligned
        for (var cf : CardinalFace.values()) {
            if (cf.inward().dot(w) > 1.0 - 1e-7) return cf.frameAt(origin);
        }
        Vec refUp = Math.abs(outward.y()) < 0.99 ? new Vec(0, 1, 0) : new Vec(0, 0, -1);
        Vec uRaw = refUp.cross(outward);
        double uLen = Math.sqrt(uRaw.dot(uRaw));
        Vec u = uRaw.times(1.0 / uLen);
        Vec v = outward.cross(u);
        return new PlaneFrame(origin, u, v, w);
    }

    public Vec outward() { return w.times(-1); }

    /** The face lies on a cell boundary. Half a block inward selects its owner for either sign. */
    public boolean inAnchorLayer(int x, int y, int z) {
        if (Math.abs(w.x()) == 1) return x == Math.floor(origin.x() + w.x() * .5);
        if (Math.abs(w.y()) == 1) return y == Math.floor(origin.y() + w.y() * .5);
        if (Math.abs(w.z()) == 1) return z == Math.floor(origin.z() + w.z() * .5);
        return true; // Non-cardinal mesh projections have no block layer.
    }

    public UV project(Vec point) {
        Vec d = point.minus(origin);
        return new UV(d.dot(u), d.dot(v));
    }

    public double depth(Vec point) {
        return point.minus(origin).dot(w);
    }

    public Vec unproject(double pu, double pv, double pw) {
        return origin.plus(u.times(pu)).plus(v.times(pv)).plus(w.times(pw));
    }

    /**
     * Precision 16x16 grid snap on a unit block face centered at (0, 0) covering [-0.5, +0.5]^2.
     * Computes snapped center offsets and distance in 1/16th block pixels to all 4 block edges.
     */
    public static GridMargins snap16(double localU, double localV, double width, double height) {
        int su = (int) Math.round((localU + 0.5) * 16.0);
        int sv = (int) Math.round((localV + 0.5) * 16.0);
        su = Math.max(0, Math.min(16, su));
        sv = Math.max(0, Math.min(16, sv));
        double snappedU = su / 16.0 - 0.5;
        double snappedV = sv / 16.0 - 0.5;
        int leftPx = (int) Math.round((snappedU - width * 0.5 + 0.5) * 16.0);
        int rightPx = (int) Math.round((0.5 - (snappedU + width * 0.5)) * 16.0);
        int bottomPx = (int) Math.round((snappedV - height * 0.5 + 0.5) * 16.0);
        int topPx = (int) Math.round((0.5 - (snappedV + height * 0.5)) * 16.0);
        return new GridMargins(leftPx, rightPx, topPx, bottomPx, su, sv);
    }
}
