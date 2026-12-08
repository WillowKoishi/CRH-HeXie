package willow.train.hexie.signage;

/**
 * Pure-Java geometry for the CRH Harmony ("和谐号") side emblem.
 * Visible emblem bounds: left texture 500 x 123, right texture 500 x 131.
 */
public final class HarmonyMarkingLayout {
    public static final double EMBLEM_HEIGHT = 6.5 / 16d;
    private static final double EPS = 1e-6;

    public record Bounds(double left, double top, double width, double height) {}

    private HarmonyMarkingLayout() {}

    public static Bounds layout(double cellLeft, double panelTop, boolean emblemRight) {
        double scale = EMBLEM_HEIGHT / (emblemRight ? 77 : 73);
        double left = emblemRight ? cellLeft + 1d - 500d * scale : cellLeft;
        double textureHeight = emblemRight ? 131d : 123d;
        return new Bounds(left, panelTop + (emblemRight ? 22d : 20d) * scale, 500d * scale, textureHeight * scale);
    }

    /** Authored CRH2 exterior profile: z = 3/16 at y = 1, z = 2.6/16 at y = 2. */
    public static double surfaceDepth(double y) {
        return 3d / 16d - Math.max(0d, y - 1d) * 0.025d;
    }

    /**
     * Hit-tests the opaque ink region of the 500x123 (left) or 500x131 (right) logo atlas,
     * matching {@code PanelAttachmentHit} verbatim.
     */
    public static boolean hitOpaque(double localX, double localY, double cellLeft, double panelTop, boolean right) {
        Bounds logo = layout(cellLeft, panelTop, right);
        double left = logo.left() + logo.width() * (right ? 1d : 0d) / 500d;
        double end = logo.left() + logo.width() * (right ? 500d : 471d) / 500d;
        double top = logo.top() - logo.height() * (right ? 20d / 131d : 19d / 123d);
        double bottom = logo.top() - logo.height() * (right ? 99d / 131d : 93d / 123d);
        double width = end - left;
        double height = top - bottom;
        return width > 0 && height > 0
                && Math.abs(localX - (left + end) / 2d) <= width / 2d + EPS
                && Math.abs(localY - (top + bottom) / 2d) <= height / 2d + EPS;
    }
}
