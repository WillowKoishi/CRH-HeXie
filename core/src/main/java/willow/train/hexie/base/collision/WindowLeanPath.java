package willow.train.hexie.base.collision;

import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Vec;

/** A camera path in the window's own space. The eye must clear both sashes and the curved sill. */
public record WindowLeanPath(Vec inside, Vec outside, Vec outward, Vec rest, boolean canExtend) {
    private static final double REACH = 1.20;
    private static final double HEAD_RADIUS = .16;
    private static final double HALF_WIDTH = .20;
    private static final double CABIN_GAP = .07;
    private static final double LENS_CLEARANCE = .095;
    public static final double DEFAULT_DEPTH = .25;
    public static final double MAX_DEPTH = .45;

    /** Heights are signed: a positive gap starts at the sill, a negative one at the lintel.
     * The clear rectangle and both wall depths are relative to the centre of the glazing. */
    public record Aperture(Vec center, Vec normal, double width, double height, double radius,
                           double thickness, double opening, double frontReach, double backReach) {
        private Vec tangent() { return new Vec(-normal.z(), 0, normal.x()); }

        public boolean contains(Vec point) {
            Vec delta = point.sub(center);
            double u = Math.max(0, Math.abs(delta.dot(tangent())) - width * .5 + radius);
            double v = Math.max(0, Math.abs(delta.y()) - height * .5 + radius);
            return u * u + v * v <= radius * radius + 1e-10;
        }
    }

    public static WindowLeanPath solve(Aperture pane, Vec eye, boolean inwardPositive, boolean through) {
        if (pane == null || pane.normal().y() != 0 || !Double.isFinite(pane.thickness()) || pane.thickness() < 0
                || (through && (pane.width() < 2 * HALF_WIDTH - 1e-7
                || Math.abs(pane.opening()) < 2 * HEAD_RADIUS - 1e-7))) return null;
        Vec delta = eye.sub(pane.center());
        double u = delta.dot(pane.tangent());
        double halfHeight = pane.height() * .5, halfWidth = pane.width() * .5;
        if (halfHeight <= 0 || halfWidth <= 0) return null;
        double radius = Math.max(0, pane.radius() - HEAD_RADIUS);
        double inset = Math.max(0, radius - (halfWidth - HALF_WIDTH));
        double maxV = halfHeight - HEAD_RADIUS - radius + Math.sqrt(Math.max(0, radius * radius - inset * inset));
        double high = Math.min(maxV, -halfHeight + Math.abs(pane.opening()) - HEAD_RADIUS);
        if (through && high < -maxV - 1.0e-6) return null;
        double restV = MathClamp.clamp(delta.y(), -Math.max(0, maxV), Math.max(0, maxV));
        int direction = pane.opening() < 0 ? -1 : 1;
        double v = through ? direction * MathClamp.clamp(direction * restV, -maxV, Math.max(-maxV, high)) : restV;
        Vec plane = onPane(pane, u, v, halfWidth, halfHeight, radius);
        Vec outward = inwardPositive ? pane.normal().scale(-1) : pane.normal();
        double halfWall = pane.thickness() * .5;
        Vec inside = plane.sub(outward.scale(halfWall));
        Vec outside = plane.add(outward.scale(halfWall));
        Vec restPlane = v == restV ? plane : onPane(pane, u, restV, halfWidth, halfHeight, radius);
        double reach = inwardPositive ? pane.frontReach() : pane.backReach();
        double gap = Math.max(CABIN_GAP, LENS_CLEARANCE + reach - halfWall);
        Vec rest = restPlane.sub(outward.scale(halfWall + gap));
        var path = new WindowLeanPath(inside, outside, outward, rest, through);
        return path.reachable(eye) ? path : null;
    }

    private static Vec onPane(Aperture pane, double u, double v, double halfWidth, double halfHeight, double radius) {
        double corner = Math.max(0, Math.abs(v) - (halfHeight - HEAD_RADIUS - radius));
        double limit = Math.max(0, halfWidth - HALF_WIDTH - radius
                + Math.sqrt(Math.max(0, radius * radius - corner * corner)));
        return pane.center().add(pane.tangent().scale(MathClamp.clamp(u, -limit, limit))).add(new Vec(0, v, 0));
    }

    public boolean reachable(Vec eye) {
        Vec delta = inside.sub(eye);
        return delta.dot(outward) >= -.06 && delta.lengthSquared() <= REACH * REACH;
    }

    /** An irregular wall cut may leave solid frame next to the lens at the passenger's height. */
    public WindowLeanPath clearFrame() {
        double extra = .12 - inside.sub(rest).dot(outward);
        return extra <= 0 ? this : new WindowLeanPath(inside, outside, outward, rest.sub(outward.scale(extra)), canExtend);
    }

    /** Signed distance from the outside face, including the actual thickness of this wall. */
    public double minDepth() {
        return rest.sub(outside).dot(outward);
    }

    public double clampDepth(double depth) {
        return canExtend ? MathClamp.clamp(depth, minDepth(), MAX_DEPTH) : minDepth();
    }

    /** Change height only on the cabin side. Cross the wall along the clear aperture's normal. */
    public Vec position(Vec eye, double extension, double phase) {
        if (!canExtend || extension <= minDepth()) return eye.add(rest.sub(eye).scale(ease(phase)));
        double depth = clampDepth(extension);
        double gap = inside.sub(rest).dot(outward);
        Vec approach = inside.sub(outward.scale(gap));
        Vec target = outside.add(outward.scale(depth));
        double toGlass = inside.sub(target).dot(outward);
        if (toGlass > 0) {
            // On a thin wall the handle can project into the cabin. Align with the opening
            // before approaching it, even partway through an A/D adjustment.
            double halfWall = inside.sub(outside).dot(outward) * .5;
            double alignAt = Math.min(gap - .04, Math.max(0, .113 - halfWall));
            double blend = ease((toGlass - alignAt) / (gap - alignAt));
            Vec shift = rest.sub(approach).scale(blend);
            approach = approach.add(shift);
            target = target.add(shift);
        }
        Vec aligned = eye.add(approach.sub(eye).scale(ease(phase / .44)));
        return aligned.add(target.sub(approach).scale(ease((phase - .44) / .56)));
    }

    /** Wall side for roll bias and the initial view straight through the glass. */
    public int side() {
        return outward.x() + outward.z() < 0 ? -1 : 1;
    }

    private double cameraRight(double localYaw) {
        double yaw = Math.toRadians(localYaw);
        return -Math.cos(yaw) * outward.x() - Math.sin(yaw) * outward.z();
    }

    /** -1 extends with left, +1 with right. Retain the last side within about 5° of head-on. */
    public int extensionSide(double localYaw, int previous) {
        double right = cameraRight(localYaw);
        if (Math.abs(right) < .08) return previous == 0 ? side() : previous;
        return right < 0 ? -1 : 1;
    }

    /** Bias straight ahead toward the entered side and smoothly reverse when looking the other way. */
    public float roll(double localYaw, double extension) {
        double right = cameraRight(localYaw);
        return (float) ((9 + 7 * Math.max(0, clampDepth(extension))) * Math.tanh((right + side() * .38) * 3));
    }

    public static double ease(double t) {
        t = MathClamp.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
