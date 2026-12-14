package dev.hexie.renderer.neoforge.text;

import java.awt.Font;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;

/**
 * Authentic sign-font ink measurements matching original HeXie {@code SignTextMetrics} 1:1.
 *
 * <p>Uses a thread-safe CPU-only metrics cache backed by {@link SignTextRasterizer#measure}
 * (plus O(1) peek into {@link SignTextTextures} when already atlased), yielding bit-exact
 * parity with rasterized atlas entries without allocating {@code BufferedImage}s or burning
 * GPU atlas slots during layout/picking queries.
 *
 * <p>When a sign font profile is missing (e.g. {@code Hexie-Fonts} is not installed) or cannot
 * display every code point in {@code text}, measurement resolves the exact same AWT fallback
 * face and shaping parameters via {@link SignFontProfiles#resolveFace} as
 * {@link VectorSurfaceManager#drawTextRun} — completely decoupled from {@code Minecraft.font},
 * {@code forceUnicodeFont}, and third-party UI font hooks (such as Modern UI).
 */
public final class SignTextMetrics {
    private static final int MAX_MEASURE_ENTRIES = 1024;

    private record MeasureKey(
            Font baseFont,
            int style,
            String text,
            int trackingBits,
            int widthScaleBits
    ) {
        static MeasureKey of(Font baseFont, int style, String text, float tracking, float widthScale) {
            float normTrack = tracking == 0.0f ? 0.0f : tracking;
            float normScale = widthScale == 0.0f ? 0.0f : widthScale;
            return new MeasureKey(
                    baseFont,
                    style,
                    text,
                    Float.floatToIntBits(normTrack),
                    Float.floatToIntBits(normScale));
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

        float inkW;
        float inkH;
        float firstCenter;
        float lastCenter;
        boolean knownProfile;

        SignFontProfiles.Loaded loaded = profile != null ? SignFontProfiles.get(profile) : null;
        if (loaded != null && loaded.font().canDisplayUpTo(text) == -1) {
            knownProfile = true;
            SignTextTextures.Entry cachedTex = SignTextTextures.peekEntry(profile, text, safeExtra);
            if (cachedTex != null) {
                inkW = cachedTex.inkWidth;
                inkH = cachedTex.inkHeight;
                firstCenter = cachedTex.firstDigitCenter;
                lastCenter = cachedTex.lastDigitCenter;
            } else {
                float totalTracking = loaded.profile().trackingEm() + safeExtra;
                if (!Float.isFinite(totalTracking)) totalTracking = loaded.profile().trackingEm();
                SignTextRasterizer.Metrics m = measureCached(
                        loaded.font(), loaded.font().getStyle(), text, totalTracking, loaded.profile().widthScale());
                if (m == null) return Measured.EMPTY;
                inkW = m.inkWidth();
                inkH = m.inkHeight();
                firstCenter = m.firstDigitCenter();
                lastCenter = m.lastDigitCenter();
            }
        } else {
            knownProfile = false;
            SignFontProfiles.ResolvedFace face = SignFontProfiles.resolveFace(profile, text, Font.PLAIN);
            float totalTracking = face.trackingEm() + safeExtra;
            if (!Float.isFinite(totalTracking)) totalTracking = face.trackingEm();
            SignTextRasterizer.Metrics m = measureCached(
                    face.font(), face.style(), text, totalTracking, face.widthScale());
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
        return new Measured(fittedW, fittedH, firstCenter * scale, lastCenter * scale, knownProfile);
    }

    private static SignTextRasterizer.Metrics measureCached(Font baseFont, int style, String text,
                                                            float totalTracking, float widthScale) {
        if (baseFont == null) return null;
        MeasureKey key = MeasureKey.of(baseFont, style, text, totalTracking, widthScale);
        synchronized (MEASURE_CACHE) {
            SignTextRasterizer.Metrics cached = MEASURE_CACHE.get(key);
            if (cached != null) return cached;
        }
        SignTextRasterizer.Metrics computed = SignTextRasterizer.measure(
                baseFont, style, text, totalTracking, widthScale);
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
