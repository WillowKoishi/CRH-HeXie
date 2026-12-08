package willow.train.hexie.signage;

/**
 * Pure-Java layout engine for 5-field 25-series carriage lettering in local sign units (+Y down).
 * Input widths use the same 8-unit ink height as drawing.
 */
public final class CarriageMarkingLayout {
    public static final float MODULE_GAP = 0.65f;
    public static final float SERIES_GAP = 0.12f;
    public static final float SERIES25_UNIT = 0.133f * 0.55f;
    public static final float SERIES25_INSET = 0.1f;
    public static final float SERIES25_TOP_Y = 0.2f + 1.7f * SERIES25_UNIT;

    public static final float[] SCALE_X = {0.13f, 0.08f, 0.32f, 0.12f, 0.32f};
    public static final float[] SCALE_Y = {0.18f, 0.08f, 0.32f, 0.12f, 0.32f};

    public record Part(float x, float y, float scaleX, float scaleY) {}

    public record Layout(Part[] parts, float width) {}

    private CarriageMarkingLayout() {}

    public static Layout arrange(float[] widths, boolean reversed) {
        if (widths == null || widths.length != 5) {
            throw new IllegalArgumentException("Five marking fields required");
        }
        float[] w = new float[5];
        for (int i = 0; i < 5; i++) {
            if (!Float.isFinite(widths[i]) || widths[i] < 0f) {
                throw new IllegalArgumentException("Invalid width");
            }
            w[i] = widths[i] * SCALE_X[i];
        }
        float nameWidth = Math.max(w[0], w[1]);
        float typeGap = w[2] > 0f && w[3] > 0f ? SERIES_GAP : 0f;
        float typeWidth = w[2] + typeGap + w[3];
        float numberGap = typeWidth > 0f && w[4] > 0f ? MODULE_GAP : 0f;
        float codeWidth = typeWidth + numberGap + w[4];
        float nameGap = nameWidth > 0f && codeWidth > 0f ? MODULE_GAP : 0f;
        float total = nameWidth + nameGap + codeWidth;
        float nameX = reversed ? codeWidth + nameGap : 0f;
        float codeX = reversed ? 0f : nameWidth + nameGap;
        float height = 8f * SCALE_Y[2];
        float nameHeight = (w[0] > 0f ? 8f * SCALE_Y[0] : 0f)
                + (w[1] > 0f ? 8f * SCALE_Y[1] : 0f)
                + (w[0] > 0f && w[1] > 0f ? 0.25f : 0f);
        float nameY = (height - nameHeight) / 2f;
        float pinyinY = nameY + (w[0] > 0f ? 8f * SCALE_Y[0] + (w[1] > 0f ? 0.25f : 0f) : 0f);
        Part[] parts = {
                new Part(nameX + (nameWidth - w[0]) / 2f, nameY, SCALE_X[0], SCALE_Y[0]),
                new Part(nameX + (nameWidth - w[1]) / 2f, pinyinY, SCALE_X[1], SCALE_Y[1]),
                new Part(codeX, 0f, SCALE_X[2], SCALE_Y[2]),
                new Part(codeX + w[2] + typeGap, height - 8f * SCALE_Y[3], SCALE_X[3], SCALE_Y[3]),
                new Part(codeX + typeWidth + numberGap, 0f, SCALE_X[4], SCALE_Y[4])
        };
        return new Layout(parts, total);
    }

    /**
     * Tests whether a panel-local exterior point hits the 5-field 25-series marking rectangle,
     * matching {@code PanelAttachmentHit.hitSeries25} verbatim.
     */
    public static boolean hitSeries25(double localX, double localY, double cellLeft,
                                      double[] measuredWidthsAtHeight8, boolean reversed) {
        if (measuredWidthsAtHeight8 == null || measuredWidthsAtHeight8.length < 5) return false;
        double[] w = new double[5];
        for (int i = 0; i < 5; i++) {
            double raw = measuredWidthsAtHeight8[i];
            if (!Double.isFinite(raw) || raw < 0d) return false;
            w[i] = raw * SCALE_X[i];
        }
        double nameWidth = Math.max(w[0], w[1]);
        double typeGap = w[2] > 0 && w[3] > 0 ? SERIES_GAP : 0d;
        double typeWidth = w[2] + typeGap + w[3];
        double numberGap = typeWidth > 0 && w[4] > 0 ? MODULE_GAP : 0d;
        double codeWidth = typeWidth + numberGap + w[4];
        double nameGap = nameWidth > 0 && codeWidth > 0 ? MODULE_GAP : 0d;
        double totalUnits = nameWidth + nameGap + codeWidth;
        if (totalUnits <= 0d) return false;
        double unit = 0.133 * 0.55;
        double totalWidth = totalUnits * unit;
        double totalHeight = 8d * 0.32 * unit;
        double originX = reversed ? cellLeft + 1d - 0.1 - totalWidth : cellLeft + 0.1;
        double topY = 0.2 + 1.7 * unit;
        double centerX = originX + totalWidth / 2d;
        double centerY = topY - totalHeight / 2d;
        double eps = 1e-6;
        return totalWidth > 0 && totalHeight > 0
                && Math.abs(localX - centerX) <= totalWidth / 2d + eps
                && Math.abs(localY - centerY) <= totalHeight / 2d + eps;
    }
}
