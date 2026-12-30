package willow.train.hexie.custom.sticker;

import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;

/** Window edits, operation and camera queries all use the same clear area inside the frame. */
public final class WindowMechanics {
    private WindowMechanics() {}

    public static WindowParams defaults(Style style) {
        WindowParams base = style == Style.DOUBLE_LIFT
                ? new WindowParams(0xB2B1A9, 0, .38f, .022f, .185f, 1.185f, 1.084f, -.063f, -.188f)
                : WindowParams.DEFAULT;
        return base.withMotion(placementMotion(base.motion(), style));
    }

    /** Only a fresh tool follows factory dimensions. Installed windows always use convert directly. */
    public static WindowParams forTool(WindowParams current, Style style) {
        if (current.motion().style() == style) return current;
        if (current.equals(defaults(current.motion().style()))) return defaults(style);
        return current.withMotion(placementMotion(current.motion(), style));
    }

    /** Start a new double-lift tool with the inner sash half raised. Reusing a draft keeps its edits. */
    public static WindowMotion placementMotion(WindowMotion current, Style style) {
        if (style == Style.DOUBLE_LIFT && current.style() != style) {
            return new WindowMotion(style, .5f, 0f, current.hinge(), current.inwardPositive());
        }
        return convert(current, style);
    }

    public static String itemId(Style style) {
        return switch (style) {
            case SEALED -> "hexie:window_sticker";
            case DOUBLE_LIFT -> "hexie:double_lift_window_sticker";
            case HALF_LIFT -> "hexie:half_lift_window_sticker";
            case INWARD_TILT -> "hexie:inward_tilt_window_sticker";
        };
    }

    public static Style style(String itemId) {
        if (itemId == null) return null;
        String id = itemId.indexOf(':') < 0 ? "hexie:" + itemId : itemId;
        for (Style s : Style.values()) if (itemId(s).equals(id)) return s;
        return null;
    }

    /** Preserve actual visible gap through a change of travel. Keep the previous hinge setting. */
    public static WindowMotion convert(WindowMotion from, Style to) {
        if (from.style() == to) return from;
        float gap = gapRatio(from);
        float inner = switch (to) {
            case DOUBLE_LIFT -> gap;
            case HALF_LIFT -> 2 * gap;
            default -> 0;
        };
        return new WindowMotion(to, inner, gap, from.hinge(), from.inwardPositive());
    }

    public static StickerEntry withMotion(StickerEntry e, WindowMotion motion) {
        return e.window().motion().equals(motion) ? e
                : e.withWindow(e.window().withMotion(motion)).withRevision(e.revision());
    }

    public static float netHeight(WindowParams w) {
        return Math.max(0, w.height() - 2 * w.frameThickness());
    }

    private static float gapRatio(WindowMotion m) {
        return switch (m.style()) {
            case DOUBLE_LIFT -> Math.min(m.inner(), m.outer());
            case HALF_LIFT -> m.inner() * .5f;
            default -> 0;
        };
    }

    public static float openingHeight(WindowParams w) {
        return gapRatio(w.motion()) * netHeight(w);
    }

    public static boolean canLean(WindowParams w) {
        return w.width() - 2 * w.frameThickness() >= .4f && openingHeight(w) >= .32f;
    }

    /** Host-local hit on either side of the cut, including the air left by a raised sash. */
    public static boolean contains(StickerEntry e, Vec point) {
        var uv = StickerPlaneMath.project(e.anchorCell(), e.facing(), point);
        var w = e.window();
        double r = w.effectiveCornerRadius();
        double u = Math.abs(uv.u() - w.offsetU()) - w.width() / 2;
        double v = Math.abs(uv.v() - w.offsetV()) - w.height() / 2;
        if (u > .001 || v > .001) return false;
        double dx = Math.max(0, u + r), dy = Math.max(0, v + r);
        return dx * dx + dy * dy <= r * r + .00001;
    }

    /** Pick the exposed outer pane below the raised inner pane. The wheel can override this. */
    public static boolean pickOuter(StickerEntry e, Vec point) {
        var w = e.window();
        if (w.motion().style() != Style.DOUBLE_LIFT) return false;
        double v = StickerPlaneMath.project(e.anchorCell(), e.facing(), point).v() - w.offsetV();
        double h = netHeight(w);
        return v + .5 * h < w.motion().inner() * h - .02 && w.motion().outer() < w.motion().inner();
    }
}
