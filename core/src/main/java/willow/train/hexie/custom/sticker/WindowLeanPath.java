package willow.train.hexie.custom.sticker;

import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;

/** A camera path in the window's own space. The eye must clear both sashes and the curved sill. */
public record WindowLeanPath(Vec inside, Vec outside, Vec outward, Vec rest, boolean canExtend) {
    private static final double REACH = 1.20;
    private static final double HEAD_RADIUS = .16;
    private static final double HALF_WIDTH = .20;
    private static final double CABIN_GAP = .07;
    private static final double LENS_CLEARANCE = .095;
    // From the track centre: fixed gasket, or the deeper of the lift guides and handle.
    private static final double SEAL_REACH = .010;
    private static final double SASH_REACH = .058;
    public static final double DEFAULT_DEPTH = .25;
    public static final double MAX_DEPTH = .45;

    /** Front and back are signed depths along the sticker normal, measured from its anchor face. */
    public static WindowLeanPath fit(StickerEntry window, Vec eye, double front, double back, boolean inwardPositive) {
        return solve(window, eye, front, back, inwardPositive, true);
    }

    /** The cabin view needs visible glazing, but never needs a head-sized opening. */
    public static WindowLeanPath against(StickerEntry window, Vec eye, double front, double back, boolean inwardPositive) {
        return solve(window, eye, front, back, inwardPositive, false);
    }

    private static WindowLeanPath solve(StickerEntry window, Vec eye, double front, double back,
                                        boolean inwardPositive, boolean through) {
        if (window.mode() != StickerMode.WINDOW || window.facing().dy() != 0
                || (through && !WindowMechanics.canLean(window.window())) || !Double.isFinite(front)
                || !Double.isFinite(back) || front < back) return null;
        var w = window.window();
        var uv = StickerPlaneMath.project(window.anchorCell(), window.facing(), eye);
        double halfHeight = w.height() * .5 - w.frameThickness();
        double halfWidth = w.width() * .5 - w.frameThickness();
        if (halfHeight <= 0 || halfWidth <= 0) return null;
        // Inset the rounded aperture by a head radius. At a curved sill a seated player may need to
        // lift their eyes a little higher before the available width is sufficient, even at the centre.
        double radius = Math.max(0, w.effectiveCornerRadius() - w.frameThickness() - HEAD_RADIUS);
        double inset = Math.max(0, radius - (halfWidth - HALF_WIDTH));
        double maxV = halfHeight - HEAD_RADIUS - radius + Math.sqrt(Math.max(0, radius * radius - inset * inset));
        double high = Math.min(maxV, -halfHeight + WindowMechanics.openingHeight(w) - HEAD_RADIUS);
        if (through && high < -maxV - 1.0e-6) return null;
        double restV = MathClamp.clamp(uv.v() - w.offsetV(), -Math.max(0, maxV), Math.max(0, maxV));
        // Early 25G upper sashes lower from the lintel. Mirror around the clear aperture's centre,
        // keeping both the anchor offset and the passenger's actual height in the original space.
        int direction = w.motion().style() == Style.HALF_LIFT && w.motion().reversed() ? -1 : 1;
        double v = through ? direction * MathClamp.clamp(direction * restV, -maxV, Math.max(-maxV, high)) : restV;
        Vec plane = onPane(window, uv.u() - w.offsetU(), v, halfWidth, halfHeight, radius);
        Vec normal = StickerPlaneMath.outward(window.facing());
        Vec outward = inwardPositive ? normal.scale(-1) : normal;
        Vec inside = plane.add(normal.scale(inwardPositive ? front : back));
        Vec outside = plane.add(normal.scale(inwardPositive ? back : front));
        Vec restPlane = v == restV ? plane : onPane(window, uv.u() - w.offsetU(), restV, halfWidth, halfHeight, radius);
        var motion = w.motion();
        double reach = motion.style() == Style.SEALED ? SEAL_REACH : SASH_REACH;
        if (motion.style() == Style.INWARD_TILT && motion.inwardPositive() == inwardPositive) {
            // The moving sash pivots at the centre of the wall, including the reversed rescue sash.
            double length = 2 * halfHeight * (motion.reversed() ? motion.hinge() : 1 - motion.hinge());
            double angle = Math.toRadians(motion.inner() * (motion.reversed() ? 140 : 30));
            reach += length * Math.sin(angle);
        }
        // The wall already recesses the glazing by half its thickness. Keep the same stop
        // for raised and lowered lift windows, including thin or single-sided walls.
        double gap = Math.max(CABIN_GAP, LENS_CLEARANCE + reach - (front - back) * .5);
        Vec rest = restPlane.add(normal.scale(inwardPositive ? front : back)).sub(outward.scale(gap));
        var path = new WindowLeanPath(inside, outside, outward, rest, through);
        return path.reachable(eye) ? path : null;
    }

    private static Vec onPane(StickerEntry window, double u, double v, double halfWidth, double halfHeight, double radius) {
        var w = window.window();
        double corner = Math.max(0, Math.abs(v) - (halfHeight - HEAD_RADIUS - radius));
        double limit = Math.max(0, halfWidth - HALF_WIDTH - radius
                + Math.sqrt(Math.max(0, radius * radius - corner * corner)));
        return StickerPlaneMath.unproject(window.anchorCell(), window.facing(),
                w.offsetU() + MathClamp.clamp(u, -limit, limit), w.offsetV() + v, 0);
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
            double alignAt = Math.max(0, SASH_REACH + .055 - halfWall);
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
