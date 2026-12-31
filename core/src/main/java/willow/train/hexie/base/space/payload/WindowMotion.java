package willow.train.hexie.base.space.payload;

import java.util.Objects;

/** Stored window mechanism. Hinge is measured from the sill inside the frame. */
public record WindowMotion(Style style, float inner, float outer, float hinge, boolean inwardPositive,
                           boolean reversed) {
    public enum Style { SEALED, DOUBLE_LIFT, HALF_LIFT, INWARD_TILT }

    // CN203246472U, fig. 1: divider centre at about (765 - 417) / (765 - 204)
    // of the clear frame height. The drawing does not specify an exact hinge dimension.
    public static final float DEFAULT_HINGE = 0.62f;
    public static final WindowMotion SEALED = new WindowMotion(Style.SEALED, 0, 0, DEFAULT_HINGE, false);

    public WindowMotion(Style style, float inner, float outer, float hinge, boolean inwardPositive) {
        this(style, inner, outer, hinge, inwardPositive, false);
    }

    public WindowMotion {
        Objects.requireNonNull(style, "style");
        reversed &= style == Style.HALF_LIFT || style == Style.INWARD_TILT;
        inner = style == Style.SEALED ? 0 : PayloadUtil.clampFinite(inner, 0, 1, 0);
        outer = style == Style.DOUBLE_LIFT ? PayloadUtil.clampFinite(outer, 0, 1, 0) : 0;
        hinge = PayloadUtil.clampFinite(hinge, 0.1f, 0.9f, DEFAULT_HINGE);
    }

    public WindowMotion withOpening(boolean outside, float value) {
        return new WindowMotion(style, outside ? inner : value, outside ? value : outer, hinge, inwardPositive, reversed);
    }

    public WindowMotion withHinge(float value) {
        return new WindowMotion(style, inner, outer, value, inwardPositive, reversed);
    }

    public WindowMotion withInwardPositive(boolean positive) {
        return new WindowMotion(style, inner, outer, hinge, positive, reversed);
    }

    public WindowMotion withReversed(boolean reverse) {
        return new WindowMotion(style, inner, outer, hinge, inwardPositive, reverse);
    }
}
