package dev.hexie.renderer.neoforge.text;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.resources.ResourceLocation;

/**
 * Authentic sign-font ink measurements matching original HeXie {@code SignTextMetrics} 1:1.
 *
 * <p>Uses a thread-safe CPU-only metrics cache backed by {@link SignTextRasterizer#measure}
 * (plus O(1) peek into {@link SignTextTextures} when already atlased), yielding bit-exact
 * parity with rasterized atlas entries without allocating {@code BufferedImage}s or burning
 * GPU atlas slots during layout/picking queries.
 */
public final class SignTextMetrics {
    private static final int MAX_MEASURE_ENTRIES = 1024;

    private record MeasureKey(ResourceLocation profile, String text, int trackingBits) {
        static MeasureKey of(ResourceLocation profile, String text, float tracking) {
            float norm = tracking == 0.0f ? 0.0f : tracking;
            return new MeasureKey(profile, text, Float.floatToIntBits(norm));
        }
    }

    private static final LinkedHashMap<MeasureKey, SignTextRasterizer.Metrics> MEASURE_CACHE =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<MeasureKey, SignTextRasterizer.Metrics> eldest) {
                    return size() > MAX_MEASURE_ENTRIES;
                }
            };

    public record Measured(
            float width,
            float height,
            float firstDigitCenter,
            float lastDigitCenter,
            boolean knownProfile
    ) {
        public static final Measured EMPTY = new Measured(0f, 0f, 0f, 0f, false);
    }

    /** Exact sanitization matching original {@code SignTextRenderer.normalize}. */
    public static String normalize(String text) {
        return text == null ? "" : text.codePoints()
                .filter(c -> !Character.isISOControl(c) && Character.getType(c) != Character.FORMAT && c != 0xA7)
                .limit(128).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    /** Clears the CPU-side outline measurement cache (invoked on sign-font reload / teardown). */
    public static void clearCache() {
        synchronized (MEASURE_CACHE) {
            MEASURE_CACHE.clear();
        }
    }

    /**
     * Measures full fitted ink dimensions and first/last digit centers in one pass.
     * When {@code maxWidth <= 0} or non-finite, width is treated as unbounded.
     */
    public static Measured measure(ResourceLocation profile, String text, float height,
                                   float maxWidth, float extraTracking) {
        text = normalize(text);
        if (text.isBlank() || !Float.isFinite(height) || height <= 0f) return Measured.EMPTY;
        float safeExtra = Float.isFinite(extraTracking) ? extraTracking : 0f;
        boolean bounded = Float.isFinite(maxWidth) && maxWidth > 0f;

        SignFontProfiles.Loaded loaded = profile != null ? SignFontProfiles.get(profile) : null;
        if (loaded != null && loaded.font().canDisplayUpTo(text) == -1) {
            float inkW;
            float inkH;
            float firstCenter;
            float lastCenter;

            SignTextTextures.Entry cachedTex = SignTextTextures.peekEntry(profile, text, safeExtra);
            if (cachedTex != null) {
                inkW = cachedTex.inkWidth;
                inkH = cachedTex.inkHeight;
                firstCenter = cachedTex.firstDigitCenter;
                lastCenter = cachedTex.lastDigitCenter;
            } else {
                SignTextRasterizer.Metrics m = measureCached(profile, text, loaded, safeExtra);
                if (m == null) return Measured.EMPTY;
                inkW = m.inkWidth();
                inkH = m.inkHeight();
                firstCenter = m.firstDigitCenter();
                lastCenter = m.lastDigitCenter();
            }
            if (inkW <= 0f || inkH <= 0f) return Measured.EMPTY;
            float scale = bounded ? Math.min(height / inkH, maxWidth / inkW) : (height / inkH);
            float fittedW = bounded ? Math.min(maxWidth, height * inkW / inkH) : (height * inkW / inkH);
            float fittedH = bounded ? Math.min(height, maxWidth * inkH / inkW) : height;
            return new Measured(fittedW, fittedH, firstCenter * scale, lastCenter * scale, true);
        }

        Minecraft mc = Minecraft.getInstance();
        Font font = mc != null ? mc.font : null;
        if (font == null) return Measured.EMPTY;

        float lineH = Math.max(1f, font.lineHeight);
        float gap = safeExtra * lineH;
        int cpCount = text.codePointCount(0, text.length());
        float rawWidthUnclamped = Math.max(0f, font.width(text) + (cpCount > 1 ? gap * (cpCount - 1) : 0f));
        float safeDenom = Math.max(1f, rawWidthUnclamped);
        float scale = bounded ? Math.min(height / lineH, maxWidth / safeDenom) : (height / lineH);
        float fittedW = bounded ? Math.min(maxWidth, rawWidthUnclamped * height / lineH) : (rawWidthUnclamped * height / lineH);
        float fittedH = bounded ? Math.min(height, maxWidth * lineH / safeDenom) : height;

        int firstIdx = -1;
        int lastIdx = -1;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.isDigit(cp)) {
                if (firstIdx < 0) firstIdx = i;
                lastIdx = i;
            }
            i += Character.charCount(cp);
        }
        if (firstIdx < 0) {
            firstIdx = 0;
            lastIdx = text.offsetByCodePoints(text.length(), -1);
        }
        float firstDC = fallbackGlyphCenter(font, text, firstIdx, gap, scale);
        float lastDC = (lastIdx == firstIdx) ? firstDC : fallbackGlyphCenter(font, text, lastIdx, gap, scale);
        return new Measured(fittedW, fittedH, firstDC, lastDC, false);
    }

    private static float fallbackGlyphCenter(Font font, String text, int index, float gap, float scale) {
        int end = index + Character.charCount(text.codePointAt(index));
        float prefixGap = gap != 0f ? gap * text.codePointCount(0, index) : 0f;
        return (font.width(text.substring(0, index)) + prefixGap + font.width(text.substring(index, end)) / 2f) * scale;
    }

    private static SignTextRasterizer.Metrics measureCached(ResourceLocation profile, String text,
                                                            SignFontProfiles.Loaded loaded, float extraTracking) {
        MeasureKey key = MeasureKey.of(profile, text, extraTracking);
        synchronized (MEASURE_CACHE) {
            SignTextRasterizer.Metrics cached = MEASURE_CACHE.get(key);
            if (cached != null) return cached;
        }
        SignTextRasterizer.Metrics computed = SignTextRasterizer.measure(
                loaded.font(), text, loaded.profile().trackingEm() + extraTracking, loaded.profile().widthScale());
        if (computed == null) return null;
        synchronized (MEASURE_CACHE) {
            SignTextRasterizer.Metrics existing = MEASURE_CACHE.putIfAbsent(key, computed);
            return existing != null ? existing : computed;
        }
    }

    /** Actual fitted ink height, for anchoring a number's bottom independently of string length. */
    public static float height(ResourceLocation profile, String text, float height, float maxWidth) {
        return height(profile, text, height, maxWidth, 0f);
    }

    public static float height(ResourceLocation profile, String text, float height, float maxWidth, float extraTracking) {
        if (!Float.isFinite(height) || height <= 0f || !Float.isFinite(maxWidth) || maxWidth <= 0f) return 0f;
        return measure(profile, text, height, maxWidth, extraTracking).height();
    }

    /** Ink-space position of the digit nearest the description, measured in the full shaped line. */
    public static float digitCenter(ResourceLocation profile, String text, float height, float maxWidth, boolean first) {
        return digitCenter(profile, text, height, maxWidth, first, 0f);
    }

    public static float digitCenter(ResourceLocation profile, String text, float height, float maxWidth,
                                    boolean first, float extraTracking) {
        if (!Float.isFinite(height) || height <= 0f || !Float.isFinite(maxWidth) || maxWidth <= 0f) return 0f;
        Measured m = measure(profile, text, height, maxWidth, extraTracking);
        return first ? m.firstDigitCenter() : m.lastDigitCenter();
    }

    public static float width(ResourceLocation profile, String text, float height, float maxWidth) {
        return width(profile, text, height, maxWidth, 0f);
    }

    public static float width(ResourceLocation profile, String text, float height, float maxWidth, float extraTracking) {
        if (!Float.isFinite(height) || height <= 0f || !Float.isFinite(maxWidth) || maxWidth <= 0f) return 0f;
        return measure(profile, text, height, maxWidth, extraTracking).width();
    }

    private SignTextMetrics() {}
}
