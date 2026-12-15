package dev.hexie.renderer.neoforge.text;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client-side font outline rasterization &amp; metrics; independent of Minecraft's bitmap font.
 * Uses a bounded LRU derived-{@link Font} cache to avoid per-frame {@code Font.deriveFont} churn.
 */
public final class SignTextRasterizer {
    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);
    public static final int PAD = 2;
    private static final float RASTER_FONT_SIZE = 72f;
    private static final int MAX_DERIVED_FONTS = 256;

    // Cached base AWT fallback fonts indexed by AWT style bitmask (0..3), shared by SignTextMetrics & VectorSurfaceManager.
    private static final Font[] FALLBACK_SANS = {
            new Font(Font.SANS_SERIF, Font.PLAIN, 12),
            new Font(Font.SANS_SERIF, Font.BOLD, 12),
            new Font(Font.SANS_SERIF, Font.ITALIC, 12),
            new Font(Font.SANS_SERIF, Font.BOLD | Font.ITALIC, 12)
    };
    private static final Font[] FALLBACK_DIALOG = {
            new Font(Font.DIALOG, Font.PLAIN, 12),
            new Font(Font.DIALOG, Font.BOLD, 12),
            new Font(Font.DIALOG, Font.ITALIC, 12),
            new Font(Font.DIALOG, Font.BOLD | Font.ITALIC, 12)
    };

    private record DerivedFontKey(Font base, int style, int sizeBits, int trackingBits) {}

    private static final LinkedHashMap<DerivedFontKey, Font> DERIVED_FONT_CACHE =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<DerivedFontKey, Font> eldest) {
                    return size() > MAX_DERIVED_FONTS;
                }
            };

    public record Raster(BufferedImage image, int inkWidth, int inkHeight,
                         float firstDigitCenter, float lastDigitCenter) {}

    public record Metrics(int inkWidth, int inkHeight,
                          float firstDigitCenter, float lastDigitCenter) {}

    private record ShapedLine(TextLayout layout, Rectangle2D bounds, double scale,
                              int width, int height, float firstDigitCenter, float lastDigitCenter) {}

    static FontRenderContext renderContext() {
        return CONTEXT;
    }

    /** Clears the bounded LRU derived-font cache (invoked on resource reload / teardown). */
    public static void clearCache() {
        synchronized (DERIVED_FONT_CACHE) {
            DERIVED_FONT_CACHE.clear();
        }
    }

    /** Returns a cached derived font at {@code size} and {@code tracking} (em units). */
    public static Font deriveFont(Font source, float size, float tracking) {
        if (source == null) return null;
        return deriveFont(source, source.getStyle(), size, tracking);
    }

    /** Returns a cached derived font with explicit AWT {@code style}, {@code size}, and {@code tracking}. */
    public static Font deriveFont(Font source, int style, float size, float tracking) {
        if (source == null) return null;
        float normSize = (Float.isFinite(size) && size > 0.0f) ? size : RASTER_FONT_SIZE;
        float normTrack = (Float.isFinite(tracking) && tracking != 0.0f) ? tracking : 0.0f;
        DerivedFontKey key = new DerivedFontKey(
                source, style, Float.floatToIntBits(normSize), Float.floatToIntBits(normTrack));
        synchronized (DERIVED_FONT_CACHE) {
            Font cached = DERIVED_FONT_CACHE.get(key);
            if (cached != null) return cached;
        }
        Font sized = (style == source.getStyle())
                ? source.deriveFont(normSize)
                : source.deriveFont(style, normSize);
        Font derived = (normTrack == 0.0f)
                ? sized
                : sized.deriveFont(Map.of(TextAttribute.TRACKING, normTrack));
        synchronized (DERIVED_FONT_CACHE) {
            Font existing = DERIVED_FONT_CACHE.putIfAbsent(key, derived);
            return existing != null ? existing : derived;
        }
    }

    /**
     * Resolves a single consistent AWT fallback {@link Font} for {@code text} and {@code style},
     * shared verbatim by {@link SignTextMetrics} (layout measurement) and {@link VectorSurfaceManager}
     * (2D software rasterization) so fallback metrics never diverge from rendered pixels.
     */
    public static Font resolveFallbackFont(String text, int style) {
        int idx = style & 3;
        Font sans = FALLBACK_SANS[idx];
        if (text == null || text.isEmpty() || sans.canDisplayUpTo(text) == -1) return sans;
        Font dialog = FALLBACK_DIALOG[idx];
        if (dialog.canDisplayUpTo(text) == -1) return dialog;
        // Fallback to any loaded bundled CJK sign profile font (e.g., Noto Sans CJK SC) so
        // Chinese DMI/PIS labels never render as tofu boxes on minimal Linux fontconfigs.
        for (SignFontProfiles.Loaded candidate : SignFontProfiles.allLoaded().values()) {
            Font f = candidate.font();
            if (f != null && f.canDisplayUpTo(text) == -1) {
                return f;
            }
        }
        return sans;
    }

    /** Pure-CPU ink metrics matching {@link #rasterize} bit-for-bit without allocating a {@link BufferedImage}. */
    public static Metrics measure(Font source, String text, float tracking, float widthScale) {
        if (source == null) return null;
        return measure(source, source.getStyle(), text, tracking, widthScale);
    }

    /** Pure-CPU ink metrics with explicit AWT {@code style}, matching {@code VectorSurfaceManager.drawTextRun} bit-for-bit. */
    public static Metrics measure(Font source, int style, String text, float tracking, float widthScale) {
        ShapedLine shaped = shape(source, style, text, tracking, widthScale);
        if (shaped == null) return null;
        return new Metrics(shaped.width, shaped.height, shaped.firstDigitCenter, shaped.lastDigitCenter);
    }

    public static Raster rasterize(Font source, String text, float tracking, float widthScale) {
        if (source == null) return null;
        ShapedLine shaped = shape(source, source.getStyle(), text, tracking, widthScale);
        if (shaped == null) return null;
        BufferedImage image = new BufferedImage(
                shaped.width + PAD * 2, shaped.height + PAD * 2, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setColor(Color.WHITE);
            graphics.translate(PAD, PAD);
            graphics.scale(widthScale * shaped.scale, shaped.scale);
            graphics.translate(-shaped.bounds.getX(), -shaped.bounds.getY());
            shaped.layout.draw(graphics, 0, 0);
        } finally {
            graphics.dispose();
        }
        return new Raster(image, shaped.width, shaped.height,
                shaped.firstDigitCenter, shaped.lastDigitCenter);
    }

    private static ShapedLine shape(Font source, int style, String text, float tracking, float widthScale) {
        if (source == null || text == null || text.isBlank()) return null;
        if (!Float.isFinite(widthScale) || widthScale <= 0.0f) return null;
        float safeTracking = Float.isFinite(tracking) ? tracking : 0.0f;
        Font font = deriveFont(source, style, RASTER_FONT_SIZE, safeTracking);
        if (font == null) return null;
        TextLayout layout = new TextLayout(text, font, CONTEXT);
        Rectangle2D bounds = layout.getBounds();
        if (bounds.isEmpty()) return null;
        double scaledWidth = bounds.getWidth() * widthScale;
        if (!Double.isFinite(scaledWidth) || scaledWidth <= 0.0
                || !Double.isFinite(bounds.getHeight()) || bounds.getHeight() <= 0.0) {
            return null;
        }
        // Keep exceptionally long labels bounded before allocating CPU/GPU images.
        double scale = Math.min(1, 2044 / Math.max(1, scaledWidth));
        int width = Math.max(1, (int) Math.ceil(scaledWidth * scale));
        int height = Math.max(1, (int) Math.ceil(bounds.getHeight() * scale));
        int first = -1, last = -1;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.isDigit(cp)) {
                if (first < 0) first = i;
                last = i;
            }
            i += Character.charCount(cp);
        }
        if (first < 0) {
            first = 0;
            last = text.offsetByCodePoints(text.length(), -1);
        }
        return new ShapedLine(
                layout, bounds, scale, width, height,
                glyphCenter(layout, text, first, bounds, widthScale * scale),
                glyphCenter(layout, text, last, bounds, widthScale * scale));
    }

    private static float glyphCenter(TextLayout layout, String text, int index, Rectangle2D bounds, double scale) {
        var glyph = layout.getBlackBoxBounds(index, index + Character.charCount(text.codePointAt(index))).getBounds2D();
        return (float) ((glyph.getCenterX() - bounds.getX()) * scale);
    }

    private SignTextRasterizer() {}
}
