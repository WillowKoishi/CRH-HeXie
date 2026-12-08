package willow.train.hexie.signage;

/**
 * Pure-Java geometry, hit-testing, and text-scrolling math for electronic passenger
 * destination signage and carriage-number displays mounted on carriage panels.
 */
public final class PanelDisplayGeometry {
    public static final double SURFACE_THICKNESS = 1d / 1024d;
    public static final double DISPLAY_DEPTH = -0.36d / 16d;
    public static final double DISPLAY_TOP_INSET = 0.25d;

    public static final double SIGN_WIDTH = 9.5d / 16d;
    public static final double SIGN_HEIGHT = 2.75d / 16d;
    public static final double SIGN_OFFSET_X = 2.2d / 16d;

    public static final double NUMBER_WIDTH = 2.1d / 16d;
    public static final double NUMBER_HEIGHT = 2.05d / 16d;
    public static final double NUMBER_OFFSET_X = 5.9d / 16d;

    public static final float SCREEN_TEXT_WIDTH = 9.34f / 16f;
    public static final float SCREEN_TEXT_HEIGHT = 2.59f / 16f;
    public static final float NUMBER_TEXT_WIDTH = 1.94f / 16f;
    public static final float NUMBER_TEXT_HEIGHT = 1.89f / 16f;

    public static final int TRAIN_COLOR = 0xB5C734;
    public static final int ROUTE_COLOR = 0xFF3020;
    public static final int MAX_PANEL_TEXT_CODE_POINTS = 256;

    private static final double EPS = 1e-6;

    public enum HitKind { NONE, SIGN, NUMBER }

    private PanelDisplayGeometry() {}

    /**
     * Resolves whether an exterior click at {@code (columnLocalX, displayRowLocalY)} hits
     * the electronic destination sign or carriage-number display.
     * {@code columnLocalX} is measured from the installed column center along exterior-right;
     * {@code displayRowLocalY} is measured from {@code bounds.maxY - 0.25}.
     */
    public static HitKind hitMountedDisplay(PanelDisplayLayout mount, double columnLocalX, double displayRowLocalY) {
        if (mount == null || mount == PanelDisplayLayout.NONE) return HitKind.NONE;
        double handed = mount.numberLeft() ? 1d : -1d;
        if (mount.hasSign() && inRect(columnLocalX, displayRowLocalY, handed * SIGN_OFFSET_X, 0d, SIGN_WIDTH, SIGN_HEIGHT)) {
            return HitKind.SIGN;
        }
        if (mount.hasNumber() && inRect(columnLocalX, displayRowLocalY, -handed * NUMBER_OFFSET_X, 0d, NUMBER_WIDTH, NUMBER_HEIGHT)) {
            return HitKind.NUMBER;
        }
        return HitKind.NONE;
    }

    /** Tests whether an empty-hand exterior click falls inside the upper display swap zone for the installed column. */
    public static boolean inDisplayRegion(PanelDisplayLayout mount, double columnLocalX,
                                          double localY, double boundsMinY, double boundsMaxY) {
        if (mount == null || mount == PanelDisplayLayout.NONE) return false;
        return columnLocalX >= -0.5 - EPS && columnLocalX < 0.5 - EPS
                && localY >= Math.max(boundsMinY, boundsMaxY - 1d) - EPS
                && localY <= boundsMaxY + EPS;
    }

    /** Back-and-forth horizontal marquee offset with 1.25s endpoint pauses, matching {@code NativePanelText.scroll}. */
    public static float scrollOffset(float overflow, float rowHeight, double seconds) {
        if (overflow <= 0f || rowHeight <= 0f) return 0f;
        double travel = overflow / (rowHeight * 0.9);
        double pause = 1.25;
        double period = 2d * (travel + pause);
        double time = Double.isFinite(seconds) ? ((seconds % period) + period) % period : 0d;
        if (time < pause) return 0f;
        if (time < pause + travel) return (float) ((time - pause) / travel * overflow);
        if (time < 2d * pause + travel) return overflow;
        return (float) ((period - time) / travel * overflow);
    }

    /** Formats {@code origin—destination} using the exact em-dash and code-point ellipsis clamping. */
    public static String formatRouteLine(String origin, String destination, int maxCodePoints) {
        if (origin == null || origin.isBlank() || destination == null || destination.isBlank()) {
            return "";
        }
        int limit = Math.max(2, (maxCodePoints - 1) / 2);
        return limitCodePoints(origin, limit) + "—" + limitCodePoints(destination, limit);
    }

    public static String limitCodePoints(String text, int maxCodePoints) {
        if (text == null || maxCodePoints <= 0) return "";
        if (text.codePointCount(0, text.length()) <= maxCodePoints) return text;
        if (maxCodePoints == 1) return "…";
        return text.substring(0, text.offsetByCodePoints(0, maxCodePoints - 1)) + "…";
    }

    private static boolean inRect(double x, double y, double cx, double cy, double w, double h) {
        return w > 0 && h > 0 && Math.abs(x - cx) <= w / 2d + EPS && Math.abs(y - cy) <= h / 2d + EPS;
    }
}
