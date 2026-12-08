package willow.train.hexie.signage;

import java.util.Map;

/**
 * Pure-Java SPI ({@code D3-17}) for authentic sign-font ink measurements used by
 * {@link SignTypography}, {@code SignageSurfaceEmitter}, {@code HeadPlateSurfaceEmitter}, and
 * {@code PanelAttachmentPicker}.
 *
 * <p>On the NeoForge client, {@code NeoForgeSignMetricsProvider} installs an implementation backed
 * by the standalone renderer's loaded {@code SignFontProfiles} / AWT outline metrics. Headless
 * tests and dedicated servers use {@link #DEFAULT} ({@link #FALLBACK}), which applies the exact
 * bundled {@code sign_fonts/*.json} tracking and width-scale parameters without touching Minecraft
 * or AWT.
 */
@FunctionalInterface
public interface SignMetricsProvider {

    /**
     * Fitted ink-space dimensions and digit-center anchors for one shaped sign line.
     *
     * @param width            fitted ink width in caller units (pixels or meters)
     * @param height           fitted ink height in caller units (may shrink below requested height
     *                         when constrained by {@code maxWidth})
     * @param firstDigitCenter X offset from the left ink edge to the center of the first digit
     *                         glyph (or first glyph when no digits are present)
     * @param lastDigitCenter  X offset from the left ink edge to the center of the last digit
     *                         glyph (or last glyph when no digits are present)
     * @param knownProfile     {@code true} when {@code profileId} resolved to a known sign font
     *                         profile; {@code false} for native/unknown fallback fonts
     */
    record InkMetrics(
            float width,
            float height,
            float firstDigitCenter,
            float lastDigitCenter,
            boolean knownProfile
    ) {
        public static final InkMetrics EMPTY = new InkMetrics(0.0f, 0.0f, 0.0f, 0.0f, false);

        public InkMetrics {
            width = Float.isFinite(width) && width > 0.0f ? width : 0.0f;
            height = Float.isFinite(height) && height > 0.0f ? height : 0.0f;
            firstDigitCenter = Float.isFinite(firstDigitCenter) && firstDigitCenter > 0.0f ? firstDigitCenter : 0.0f;
            lastDigitCenter = Float.isFinite(lastDigitCenter) && lastDigitCenter > 0.0f ? lastDigitCenter : 0.0f;
        }

        public boolean isEmpty() {
            return width <= 0.0f || height <= 0.0f;
        }

        /** Returns {@link #firstDigitCenter} when {@code first} is {@code true}, else {@link #lastDigitCenter}. */
        public float digitCenter(boolean first) {
            return first ? firstDigitCenter : lastDigitCenter;
        }
    }

    /**
     * Measures fitted ink metrics for {@code text} under {@code profileId}.
     *
     * @param profileId     namespaced sign font profile ID (e.g. {@code "hexie:head_number"},
     *                      {@code "minecraft:default"})
     * @param text          raw text to normalize and measure
     * @param height        target ink height in caller units (pixels or meters)
     * @param maxWidth      maximum allowed ink width; {@code <= 0} or non-finite means unbounded
     * @param extraTracking extra letter tracking in em units (e.g. {@code PanelTextData.extraTrackingEm()})
     */
    InkMetrics inkMetrics(String profileId, String text, float height, float maxWidth, float extraTracking);

    default InkMetrics inkMetrics(String profileId, String text, float height, float maxWidth) {
        return inkMetrics(profileId, text, height, maxWidth, 0.0f);
    }

    /** Measures unbounded ink advance width in pixel (or caller) units. */
    default float measureWidthPx(String profileId, String text, float pixelHeight, float extraTracking) {
        return inkMetrics(profileId, text, pixelHeight, 0.0f, extraTracking).width();
    }

    default float measureWidthPx(String profileId, String text, float pixelHeight) {
        return measureWidthPx(profileId, text, pixelHeight, 0.0f);
    }

    /** Measures fitted ink width constrained to {@code maxWidth} when {@code maxWidth > 0}. */
    default float measureWidth(String profileId, String text, float height, float maxWidth, float extraTracking) {
        return inkMetrics(profileId, text, height, maxWidth, extraTracking).width();
    }

    default float measureWidth(String profileId, String text, float height, float maxWidth) {
        return inkMetrics(profileId, text, height, maxWidth, 0.0f).width();
    }

    /** Measures fitted ink height constrained by {@code maxWidth} (matches {@code SignTextMetrics.height}). */
    default float measureHeight(String profileId, String text, float height, float maxWidth, float extraTracking) {
        return inkMetrics(profileId, text, height, maxWidth, extraTracking).height();
    }

    default float measureHeight(String profileId, String text, float height, float maxWidth) {
        return inkMetrics(profileId, text, height, maxWidth, 0.0f).height();
    }

    default float measureHeight(String profileId, String text, float height) {
        return inkMetrics(profileId, text, height, 0.0f, 0.0f).height();
    }

    /** Measures ink-space X center of the first or last digit (matches {@code SignTextMetrics.digitCenter}). */
    default float measureDigitCenter(String profileId, String text, float height, float maxWidth,
                                     boolean first, float extraTracking) {
        return inkMetrics(profileId, text, height, maxWidth, extraTracking).digitCenter(first);
    }

    default float measureDigitCenter(String profileId, String text, float height, float maxWidth, boolean first) {
        return inkMetrics(profileId, text, height, maxWidth, 0.0f).digitCenter(first);
    }

    default float measureDigitCenter(String profileId, String text, float height, float extraTracking) {
        return inkMetrics(profileId, text, height, 0.0f, extraTracking).firstDigitCenter();
    }

    /**
     * Deterministic headless fallback provider using the exact bundled {@code sign_fonts/*.json}
     * {@code tracking_em} and {@code width_scale} ratios (zero MC/AWT dependencies).
     */
    SignMetricsProvider DEFAULT = new FallbackMetricsProvider();

    /** Alias of {@link #DEFAULT} for contract symmetry with {@code SignTypography}. */
    SignMetricsProvider FALLBACK = DEFAULT;

    /** Exact bundled font profile parameters mirrored from {@code assets/hexie/sign_fonts/*.json}. */
    final class FallbackMetricsProvider implements SignMetricsProvider {
        private record ProfileParams(float trackingEm, float widthScale) {}

        private static final Map<String, ProfileParams> BUNDLED_PROFILES = Map.ofEntries(
                Map.entry("hexie:carriage_marking_chinese", new ProfileParams(0.16f, 1.0f)),
                Map.entry("hexie:carriage_number", new ProfileParams(0.015f, 0.9f)),
                Map.entry("hexie:head_number", new ProfileParams(0.025f, 1.1292074f)),
                Map.entry("hexie:route_name", new ProfileParams(0.06f, 1.0f)),
                Map.entry("hexie:route_number", new ProfileParams(0.0f, 1.0f)),
                Map.entry("hexie:route_pinyin", new ProfileParams(0.14f, 1.0f)),
                Map.entry("hexie:route_service", new ProfileParams(0.0f, 1.0f)),
                Map.entry("hexie:speed_mark", new ProfileParams(0.015f, 0.9f)),
                Map.entry("hexie:ss7d_depot", new ProfileParams(0.1f, 1.0f)),
                Map.entry("hexie:ss7d_number", new ProfileParams(0.025f, 0.81f)),
                Map.entry("hexie:station_name", new ProfileParams(0.65f, 1.0f)),
                Map.entry("hexie:station_name_heavy", new ProfileParams(0.65f, 1.0f)),
                Map.entry("hexie:station_name_serif", new ProfileParams(0.65f, 1.0f)),
                Map.entry("hexie:station_neighbor", new ProfileParams(0.04f, 1.0f)),
                Map.entry("hexie:station_neighbor_heavy", new ProfileParams(0.04f, 1.0f)),
                Map.entry("hexie:station_neighbor_serif", new ProfileParams(0.04f, 1.0f)),
                Map.entry("hexie:station_pinyin", new ProfileParams(0.18f, 0.8f)),
                Map.entry("hexie:station_pinyin_heavy", new ProfileParams(0.18f, 0.8f)),
                Map.entry("hexie:station_pinyin_serif", new ProfileParams(0.18f, 0.8f)),
                Map.entry("hexie:vehicle_chinese", new ProfileParams(0.04f, 1.0f)),
                Map.entry("hexie:vehicle_code", new ProfileParams(0.025f, 0.9f)),
                Map.entry("hexie:vehicle_pinyin", new ProfileParams(0.06f, 0.8f))
        );

        @Override
        public InkMetrics inkMetrics(String profileId, String text, float height, float maxWidth, float extraTracking) {
            if (text == null || text.isBlank() || !Float.isFinite(height) || height <= 0.0f) {
                return InkMetrics.EMPTY;
            }
            String normalized = SignTypography.clean(text, SignTypography.MAX_MARKING_TEXT);
            if (normalized.isBlank()) {
                return InkMetrics.EMPTY;
            }
            float safeExtra = Float.isFinite(extraTracking) ? extraTracking : 0.0f;
            ProfileParams params = profileId != null ? BUNDLED_PROFILES.get(profileId) : null;
            boolean known = params != null;
            float tracking = (known ? params.trackingEm() : 0.0f) + safeExtra;
            float widthScale = known ? params.widthScale() : 1.0f;

            int codePointCount = normalized.codePointCount(0, normalized.length());
            float cursor = 0.0f;
            float firstGlyphCenter = 0.0f;
            float lastGlyphCenter = 0.0f;
            float firstDigitCenter = -1.0f;
            float lastDigitCenter = -1.0f;

            int cpIndex = 0;
            for (int i = 0; i < normalized.length(); ) {
                int cp = normalized.codePointAt(i);
                i += Character.charCount(cp);
                float adv = glyphAdvanceEm(cp);
                float center = cursor + adv * 0.5f;
                if (cpIndex == 0) firstGlyphCenter = center;
                lastGlyphCenter = center;
                if (Character.isDigit(cp)) {
                    if (firstDigitCenter < 0.0f) firstDigitCenter = center;
                    lastDigitCenter = center;
                }
                cursor += adv;
                if (cpIndex + 1 < codePointCount) {
                    cursor = Math.max(0.05f, cursor + tracking);
                }
                cpIndex++;
            }

            if (firstDigitCenter < 0.0f) {
                firstDigitCenter = firstGlyphCenter;
                lastDigitCenter = lastGlyphCenter;
            }

            // Ratio = inkWidth / inkHeight for a 1.0-em-tall line
            float ratio = Math.max(0.1f, cursor * widthScale);
            boolean bounded = Float.isFinite(maxWidth) && maxWidth > 0.0f;
            float fittedHeight = bounded ? Math.min(height, maxWidth / ratio) : height;
            float fittedWidth = bounded ? Math.min(maxWidth, fittedHeight * ratio) : fittedHeight * ratio;
            float scaleX = fittedWidth / Math.max(1e-6f, cursor);
            float firstDigitX = Math.max(0.0f, Math.min(fittedWidth, firstDigitCenter * scaleX));
            float lastDigitX = Math.max(0.0f, Math.min(fittedWidth, lastDigitCenter * scaleX));
            return new InkMetrics(fittedWidth, fittedHeight, firstDigitX, lastDigitX, known);
        }

        private static float glyphAdvanceEm(int cp) {
            if (isWideCjk(cp)) return 1.0f;
            if (cp == ' ') return 4.0f / 9.0f;
            return 0.56f;
        }

        private static boolean isWideCjk(int cp) {
            return (cp >= 0x4E00 && cp <= 0x9FFF)
                    || (cp >= 0x3400 && cp <= 0x4DBF)
                    || (cp >= 0x3000 && cp <= 0x303F)
                    || (cp >= 0xFF00 && cp <= 0xFFEF);
        }
    }
}
