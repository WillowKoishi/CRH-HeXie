package willow.train.hexie.custom.sticker;

import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;

/** A camera path in the window's own space. The eye must clear both sashes and the curved sill. */
public record WindowLeanPath(Vec inside, Vec outside, Vec outward) {
    private static final double REACH = 1.20;
    private static final double HEAD_RADIUS = .16;
    private static final double HALF_WIDTH = .20;

    /** Front and back are signed depths along the sticker normal, measured from its anchor face. */
    public static WindowLeanPath fit(StickerEntry window, Vec eye, double front, double back, boolean inwardPositive) {
        if (window.mode() != StickerMode.WINDOW || window.facing().dy() != 0
                || !WindowMechanics.canLean(window.window()) || !Double.isFinite(front)
                || !Double.isFinite(back) || front < back) return null;
        var w = window.window();
        var uv = StickerPlaneMath.project(window.anchorCell(), window.facing(), eye);
        double halfHeight = w.height() * .5 - w.frameThickness();
        double halfWidth = w.width() * .5 - w.frameThickness();
        // Inset the rounded aperture by a head radius. At a curved sill a seated player may need to
        // lift their eyes a little higher before the available width is sufficient, even at the centre.
        double radius = Math.max(0, w.effectiveCornerRadius() - w.frameThickness() - HEAD_RADIUS);
        double inset = Math.max(0, radius - (halfWidth - HALF_WIDTH));
        double maxV = halfHeight - HEAD_RADIUS - radius + Math.sqrt(Math.max(0, radius * radius - inset * inset));
        double high = Math.min(maxV, -halfHeight + WindowMechanics.openingHeight(w) - HEAD_RADIUS);
        if (high < -maxV - 1.0e-6) return null;
        // Early 25G upper sashes lower from the lintel. Mirror around the clear aperture's centre,
        // keeping both the anchor offset and the passenger's actual height in the original space.
        int direction = w.motion().style() == Style.HALF_LIFT && w.motion().reversed() ? -1 : 1;
        double v = direction * MathClamp.clamp(direction * (uv.v() - w.offsetV()), -maxV, Math.max(-maxV, high));
        double corner = Math.max(0, Math.abs(v) - (halfHeight - HEAD_RADIUS - radius));
        double limit = Math.max(0, halfWidth - HALF_WIDTH - radius
                + Math.sqrt(Math.max(0, radius * radius - corner * corner)));
        double u = MathClamp.clamp(uv.u() - w.offsetU(), -limit, limit);
        Vec plane = StickerPlaneMath.unproject(window.anchorCell(), window.facing(),
                w.offsetU() + u, w.offsetV() + v, 0);
        Vec normal = StickerPlaneMath.outward(window.facing());
        Vec inside = plane.add(normal.scale(inwardPositive ? front : back));
        Vec outside = plane.add(normal.scale(inwardPositive ? back : front));
        var path = new WindowLeanPath(inside, outside, inwardPositive ? normal.scale(-1) : normal);
        return path.reachable(eye) ? path : null;
    }

    public boolean reachable(Vec eye) {
        Vec delta = inside.sub(eye);
        return delta.dot(outward) >= -.06 && delta.lengthSquared() <= REACH * REACH;
    }

    /** Align with the clear part of the opening on the cabin side, then move through along its normal. */
    public Vec position(Vec eye, double extension, double phase) {
        Vec approach = inside.sub(outward.scale(.12));
        Vec aligned = eye.add(approach.sub(eye).scale(ease(phase / .44)));
        return aligned.add(outside.add(outward.scale(extension)).sub(approach).scale(ease((phase - .4) / .6)));
    }

    /** Fixed to the wall side, even when the player turns around. Local -Z is the carriage front. */
    public int side() {
        return outward.x() + outward.z() < 0 ? -1 : 1;
    }

    /** Bias straight ahead toward the entered side and smoothly reverse when looking the other way. */
    public float roll(double localYaw, double extension) {
        double yaw = Math.toRadians(localYaw);
        double right = -Math.cos(yaw) * outward.x() - Math.sin(yaw) * outward.z();
        return (float) ((9 + 7 * extension) * Math.tanh((right + side() * .38) * 3));
    }

    public static double ease(double t) {
        t = MathClamp.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
