package willow.train.hexie.signage;

import java.util.Objects;

/**
 * Pure-Java custom exterior panel-text label record migrated verbatim from
 * {@code world/blocks/parts/PanelText.java} and {@code core/itrains/data/PanelTextData.java}.
 *
 * <p>Units match original {@code PanelText}:
 * <ul>
 *   <li>{@code size}: font height in model pixels ({@code 1/16} block; default {@code 2.0f}, clamped {@code (0, 64]});</li>
 *   <li>{@code x}, {@code y}: offsets in quarter model pixels ({@code 1/64} block);</li>
 *   <li>{@code spacing}: extra letter tracking in hundredths of an em, clamped to {@code [-50, 200]};</li>
 *   <li>{@code color}: 24-bit RGB ({@code 0x000000..0xFFFFFF}, default {@link SignTypography#EMU_DARK}).</li>
 * </ul>
 */
public record PanelTextData(
        String text,
        String fontId,
        float size,
        int color,
        int x,
        int y,
        int spacing
) {
    /** Horizontal text alignment for panel-text layout helpers. */
    public enum Align { LEFT, CENTER, RIGHT }

    /** Reusable typography style bundle for panel-text editors and presets. */
    public record Style(String fontId, float size, int color, int spacing, Align align) {
        public static final Style DEFAULT = new Style(DEFAULT_FONT, DEFAULT_SIZE, DEFAULT_COLOR, 0, Align.CENTER);

        public Style {
            fontId = SignTypography.cleanFont(fontId);
            if (!Float.isFinite(size) || size <= 0.0f) {
                size = DEFAULT_SIZE;
            } else if (size > MAX_SIZE) {
                size = MAX_SIZE;
            }
            color &= 0xFFFFFF;
            spacing = Math.max(MIN_SPACING, Math.min(MAX_SPACING, spacing));
            align = align == null ? Align.CENTER : align;
        }
    }

    public static final int MAX_TEXT_LENGTH = 64;
    public static final int MAX_FONT_LENGTH = 128;
    public static final float DEFAULT_SIZE = 2.0f;
    public static final float MAX_SIZE = 64.0f;
    public static final int DEFAULT_COLOR = SignTypography.EMU_DARK;
    public static final String DEFAULT_FONT = "hexie:carriage_marking_chinese";
    public static final int MIN_SPACING = -50;
    public static final int MAX_SPACING = 200;

    /** Empty panel-text slot matching {@code PanelText.EMPTY} verbatim. */
    public static final PanelTextData EMPTY = new PanelTextData(
            "", DEFAULT_FONT, DEFAULT_SIZE, DEFAULT_COLOR, 0, 0, 0);

    public PanelTextData {
        text = SignTypography.clean(text, MAX_TEXT_LENGTH);
        fontId = SignTypography.cleanFont(fontId);
        if (!Float.isFinite(size) || size <= 0.0f) {
            size = DEFAULT_SIZE;
        } else if (size > MAX_SIZE) {
            size = MAX_SIZE;
        }
        color &= 0xFFFFFF;
        spacing = Math.max(MIN_SPACING, Math.min(MAX_SPACING, spacing));
    }

    /** Convenience constructor using the default exterior ink color ({@link #DEFAULT_COLOR}). */
    public PanelTextData(String text, String fontId, float size, int x, int y, int spacing) {
        this(text, fontId, size, DEFAULT_COLOR, x, y, spacing);
    }

    /** Factory matching legacy {@code PanelText(text, size, x, y, font, spacing)} argument order. */
    public static PanelTextData ofLegacyOrder(String text, float size, int x, int y, String fontId, int spacing) {
        return new PanelTextData(text, fontId, size, DEFAULT_COLOR, x, y, spacing);
    }

    /**
     * Resolves font size with verbatim legacy {@code Size / 4f} fallback from {@code PanelText.load}:
     * uses {@code fontSize} when {@code hasFontSize} is {@code true}, otherwise converts integer
     * quarter-pixel {@code legacySize / 4.0f}.
     */
    public static float resolveFontSize(boolean hasFontSize, float fontSize, int legacySize) {
        return hasFontSize ? fontSize : legacySize / 4.0f;
    }

    /** Constructs a {@link PanelTextData} from a legacy integer quarter-pixel {@code Size} field ({@code Size / 4f}). */
    public static PanelTextData fromLegacySize(String text, String fontId, int legacyQuarterSize,
                                               int color, int x, int y, int spacing) {
        return new PanelTextData(text, fontId, legacyQuarterSize / 4.0f, color, x, y, spacing);
    }

    public static PanelTextData fromLegacySize(String text, String fontId, int legacyQuarterSize,
                                               int x, int y, int spacing) {
        return fromLegacySize(text, fontId, legacyQuarterSize, DEFAULT_COLOR, x, y, spacing);
    }

    /** Alias matching original {@code PanelText.font()}. */
    public String font() {
        return fontId;
    }

    public boolean isEmpty() {
        return text.isBlank();
    }

    /** Height in blocks/meters ({@code size / 16f}). */
    public float sizeMeters() {
        return size / 16.0f;
    }

    /** Horizontal offset in blocks/meters ({@code x / 64.0}). */
    public double offsetXMeters() {
        return x / 64.0;
    }

    /** Vertical offset in blocks/meters ({@code y / 64.0}). */
    public double offsetYMeters() {
        return y / 64.0;
    }

    /** Extra letter tracking in em units ({@code spacing / 100f}). */
    public float extraTrackingEm() {
        return spacing / 100.0f;
    }

    public Style style() {
        return new Style(fontId, size, color, spacing, Align.CENTER);
    }

    public PanelTextData withStyle(Style nextStyle) {
        Objects.requireNonNull(nextStyle, "nextStyle");
        return new PanelTextData(text, nextStyle.fontId(), nextStyle.size(), nextStyle.color(), x, y, nextStyle.spacing());
    }

    public PanelTextData withText(String nextText) {
        return new PanelTextData(nextText, fontId, size, color, x, y, spacing);
    }

    public PanelTextData withFontId(String nextFontId) {
        return new PanelTextData(text, nextFontId, size, color, x, y, spacing);
    }

    public PanelTextData withSize(float nextSize) {
        return new PanelTextData(text, fontId, nextSize, color, x, y, spacing);
    }

    public PanelTextData withColor(int nextColor) {
        return new PanelTextData(text, fontId, size, nextColor, x, y, spacing);
    }

    public PanelTextData withOffset(int nextX, int nextY) {
        return new PanelTextData(text, fontId, size, color, nextX, nextY, spacing);
    }

    public PanelTextData withSpacing(int nextSpacing) {
        return new PanelTextData(text, fontId, size, color, x, y, nextSpacing);
    }
}
