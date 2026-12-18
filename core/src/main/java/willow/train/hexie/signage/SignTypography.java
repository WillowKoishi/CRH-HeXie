package willow.train.hexie.signage;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.Random;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;

/**
 * Z8 typography, exact color presets, sanitization, serial number ranges, {@link SignMetricsProvider}
 * SPI binding ({@code D3-17}), and Channel B {@link VectorTextSurface} PIS layout generation with
 * 94% bezel clipping and standalone {@code nextStop} scroll support ({@code D3-15}), migrated
 * verbatim from {@code PanelMarkingColors}, {@code iTrainsPresets}, {@code PassengerPanelRenderer},
 * and {@code NativePanelText}.
 */
public final class SignTypography {
    public static final double CONVERSION_LENGTH_UNIT_METERS = ITrainsPresets.CONVERSION_LENGTH_UNIT_METERS;

    /** Exact 7 legacy RGB presets + EMU dark ink color from {@code PanelMarkingColors.java:9-16}. */
    public static final int YELLOW = ITrainsPresets.YELLOW;
    public static final int YELLOW2 = ITrainsPresets.YELLOW2;
    public static final int RED = ITrainsPresets.RED;
    public static final int BLUE = ITrainsPresets.BLUE;
    public static final int BLUE2 = ITrainsPresets.BLUE2;
    public static final int BLUE3 = ITrainsPresets.BLUE3;
    public static final int BLACK = ITrainsPresets.BLACK;
    public static final int EMU_DARK = 0x171717;

    public static final int[] COLOR_PRESETS = ITrainsPresets.RAILWAY_COLOR_PRESETS.clone();
    public static final String[] LEGACY_PRESET_KEYS = ITrainsPresets.COLOR_LANG_KEYS.clone();
    public static final List<String> BUILTIN_FONTS = ITrainsPresets.PANEL_TEXT_FONTS;
    public static final String[] RANDOM_TYPE_CODES = ITrainsPresets.RANDOM_TYPE_CODES.clone();

    public static final int MAX_SIGN_TEXT = ITrainsPresets.MAX_SIGN_TEXT;
    public static final int MAX_MARKING_TEXT = ITrainsPresets.MAX_MARKING_TEXT;
    public static final int MAX_HEAD_NUMBER = ITrainsPresets.MAX_HEAD_NUMBER;
    public static final int MAX_SS7D_UNIT = ITrainsPresets.MAX_SS7D_UNIT;

    /** Exact physical dimensions, canvas size, 94% bezel mask, &amp; LED colors from {@code PassengerPanelRenderer.java}. */
    public static final double PIS_WIDTH_M = 9.34 / 16.0;
    public static final double PIS_HEIGHT_M = 2.59 / 16.0;
    public static final double PIS_NUMBER_WIDTH_M = 1.94 / 16.0;
    public static final double PIS_NUMBER_HEIGHT_M = 1.89 / 16.0;
    public static final int PIS_TRAIN_COLOR = 0xFFB5C734;
    public static final int PIS_ROUTE_COLOR = 0xFFFF3020;

    public static final int PIS_CANVAS_WIDTH = 280;
    public static final int PIS_CANVAS_HEIGHT = 76;
    public static final float PIS_BEZEL_MARGIN_FRAC = 0.03f;
    public static final float PIS_BEZEL_VISIBLE_FRAC = 0.94f;
    public static final float PIS_HEADLINE_HEIGHT_FRAC = 0.33f;
    public static final float PIS_HEADLINE_CENTER_Y_FRAC = 0.34f;
    public static final float PIS_ROUTE_HEIGHT_FRAC = 0.37f;
    public static final float PIS_ROUTE_CENTER_Y_FRAC = 0.75f;

    /** Exact 94% visible bezel clip rectangle ({@code x = 8.4, y = 0, w = 263.2, h = 76}, {@code D3-15}). */
    public static final VectorTextSurface.ClipRect PIS_BEZEL_CLIP = new VectorTextSurface.ClipRect(
            PIS_CANVAS_WIDTH * PIS_BEZEL_MARGIN_FRAC,
            0.0f,
            PIS_CANVAS_WIDTH * PIS_BEZEL_VISIBLE_FRAC,
            PIS_CANVAS_HEIGHT
    );

    private static volatile SignMetricsProvider metricsProvider = SignMetricsProvider.DEFAULT;

    private SignTypography() {}

    /** Installs the active client font-metrics provider ({@code NeoForgeSignMetricsProvider}, {@code D3-17}). */
    public static void installMetricsProvider(SignMetricsProvider provider) {
        metricsProvider = provider == null ? SignMetricsProvider.DEFAULT : provider;
    }

    /** Restores the deterministic headless fallback provider (intended for tests &amp; teardown). */
    public static void resetMetricsProvider() {
        metricsProvider = SignMetricsProvider.DEFAULT;
    }

    /** Returns the active {@link SignMetricsProvider} (never {@code null}). */
    public static SignMetricsProvider metrics() {
        return metricsProvider;
    }

    /** Deterministic headless fallback width measurement for {@code SignMetricsProvider.FALLBACK}. */
    public static float fallbackWidth(String profileId, String text, float height, float extraTracking) {
        return SignMetricsProvider.DEFAULT.measureWidthPx(profileId, text, height, extraTracking);
    }

    /** Filters ISO control characters, section sign (0xA7), and Unicode FORMAT code points verbatim. */
    public static String clean(String value, int maxCodePoints) {
        return ITrainsPresets.clean(value, maxCodePoints);
    }

    /** Validates pure-Java namespaced resource identifier syntax ({@code namespace:path}, max 128 chars). */
    public static boolean isValidResourceId(String id) {
        return id != null && id.indexOf(':') > 0 && ITrainsPresets.isValidResourceId(id);
    }

    public static String cleanFont(String font) {
        String cleaned = clean(font, ITrainsPresets.MAX_FONT_ID);
        if (!isValidResourceId(cleaned)) {
            return BUILTIN_FONTS.get(0);
        }
        return cleaned;
    }

    public static boolean validSs7dDigits(String value) {
        return ITrainsPresets.validSs7dDigits(value);
    }

    public static boolean validSs7dUnit(String value) {
        return ITrainsPresets.validSs7dUnit(value);
    }

    /**
     * Parses a 24-bit RGB color accepting {@code 0xRRGGBB}, {@code #RRGGBB}, decimal integers
     * (verbatim to {@code PanelMarkingColors.java:34-52}), and bare 6-digit hex strings
     * (e.g. {@code "B82820"} when non-decimal).
     */
    public static OptionalInt parseColor(String raw) {
        if (raw == null) return OptionalInt.empty();
        String trimmed = raw.replaceAll("\\s+", "");
        if (trimmed.isEmpty()) return OptionalInt.empty();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        try {
            int value;
            if (lower.startsWith("0x")) {
                value = Integer.parseInt(lower.substring(2), 16);
            } else if (lower.startsWith("#")) {
                value = Integer.parseInt(lower.substring(1), 16);
            } else {
                value = Integer.parseInt(lower);
            }
            return OptionalInt.of(value & 0xFFFFFF);
        } catch (NumberFormatException ignored) {
            if (lower.length() == 6 && isHexString(lower)) {
                try {
                    return OptionalInt.of(Integer.parseInt(lower, 16) & 0xFFFFFF);
                } catch (NumberFormatException ignored2) {
                    return OptionalInt.empty();
                }
            }
            return OptionalInt.empty();
        }
    }

    /** Backward-compatible alias for {@link #parseColor(String)}. */
    public static OptionalInt parseColorOptional(String raw) {
        return parseColor(raw);
    }

    public static int parseColor(String raw, int fallback) {
        return parseColor(raw).orElse(fallback);
    }

    /** Formats a 24-bit RGB integer verbatim to {@code iTrainsPresets.formatHexColor}: {@code "0x%06X"}. */
    public static String formatHexColor(int color) {
        return ITrainsPresets.formatHexColor(color);
    }

    /** Exact port of {@code iTrainsPresets.stripPlaceholder}. */
    public static String stripPlaceholder(String value, String placeholder) {
        return ITrainsPresets.stripPlaceholder(value, placeholder);
    }

    /**
     * Exact port of {@code PanelMarkingColors.randomCarriageNumber}:
     * supports exact 8 codes ({@code YZ, RZ, YW, RW, XL, CA, KD, UZ}) or a custom {@code [min, bound)}
     * integer range; returns {@code null} if invalid or {@code bound <= min}.
     */
    public static String randomCarriageNumber(String codeOrValue, String minText, String maxText, Random random) {
        return ITrainsPresets.generateSignNumber(codeOrValue, minText, maxText, random);
    }

    /** Probability test in percent [0, 100), matching {@code RandomTestUtil.randomBoolean}. */
    public static boolean randomPercent(float percentProbability, Random random) {
        float p = percentProbability / 100f;
        if (p < 0f || p >= 1f) return false;
        return random.nextFloat() < p;
    }

    /** Negative-binomial trial count [0, trials], matching {@code RandomTestUtil.negativeBinomialRandomExperiment}. */
    public static int negativeBinomialTrials(float percentProbability, int trials, Random random) {
        for (int i = 0; i < trials; i++) {
            if (!randomPercent(percentProbability, random)) return i;
        }
        return trials;
    }

    /** Generates a carriage serial matching legacy {@code iTrainsPresets.generateRandomNumber} exact ranges. */
    public static String generateRandomSerial(String typeCode, int minValue, int maxValue, Random random) {
        return ITrainsPresets.generateRandomNumber(typeCode, minValue, maxValue, random);
    }

    /** Measures unbounded advance width via the installed {@link SignMetricsProvider} ({@code D3-17}). */
    public static float measureTextWidth(String text, float pixelHeight) {
        return metricsProvider.measureWidthPx("minecraft:default", text, pixelHeight);
    }

    public static float measureTextWidth(String profileId, String text, float pixelHeight) {
        return metricsProvider.measureWidthPx(profileId, text, pixelHeight);
    }

    public static float measureTextWidth(String profileId, String text, float height, float maxWidth) {
        return metricsProvider.measureWidth(profileId, text, height, maxWidth);
    }

    public static float measureTextWidth(String profileId, String text, float height, float maxWidth, float extraTracking) {
        return metricsProvider.measureWidth(profileId, text, height, maxWidth, extraTracking);
    }

    public static float measureTextHeight(String profileId, String text, float height, float maxWidth) {
        return metricsProvider.measureHeight(profileId, text, height, maxWidth);
    }

    public static SignMetricsProvider.InkMetrics measureInk(
            String profileId, String text, float height, float maxWidth, float extraTracking) {
        return metricsProvider.inkMetrics(profileId, text, height, maxWidth, extraTracking);
    }

    public static String formatConversionLength(int lengthBlocks) {
        return ITrainsPresets.formatConversionLength(lengthBlocks);
    }

    /**
     * Returns {@code true} when either the PIS train number OR the resolved route line
     * ({@code origin—destination}, standalone {@code destination}, OR standalone {@code nextStop})
     * overflows the 94% visible bezel window ({@code D3-15} &amp; {@code D3-17}).
     */
    public static boolean requiresScroll(SignDataModels.PassengerDisplayInfo info) {
        if (info == null) return false;
        float visibleW = PIS_CANVAS_WIDTH * PIS_BEZEL_VISIBLE_FRAC;
        String headline = info.trainNumber().trim();
        if (!headline.isEmpty()) {
            float rowH = PIS_CANVAS_HEIGHT * PIS_HEADLINE_HEIGHT_FRAC;
            if (metricsProvider.measureWidthPx("minecraft:default", headline, rowH) > visibleW) {
                return true;
            }
        }
        String route = info.resolvedRouteLine();
        if (!route.isEmpty()) {
            float rowH = PIS_CANVAS_HEIGHT * PIS_ROUTE_HEIGHT_FRAC;
            if (metricsProvider.measureWidthPx("minecraft:default", route, rowH) > visibleW) {
                return true;
            }
        }
        return false;
    }

    /**
     * Builds a Channel B {@link VectorTextSurface} for an electronic passenger destination/number display,
     * faithfully matching original {@code PassengerPanelRenderer.java} + {@code NativePanelText.java}
     * (transparent recessed LED backing, authentic 2-row positions, blank when empty, 94% bezel
     * {@link VectorTextSurface.ClipRect}, and {@link SignMetricsProvider}-backed ping-pong marquee scroll).
     */
    public static VectorTextSurface buildPassengerDisplaySurface(
            String surfaceId, long ownerGroupId, long revision, RenderPose localPose,
            SignDataModels.PassengerDisplayInfo info, boolean showCarriageNumber) {
        return buildPassengerDisplaySurface(surfaceId, ownerGroupId, revision, localPose, info, showCarriageNumber, 0.0);
    }

    public static VectorTextSurface buildPassengerDisplaySurface(
            String surfaceId, long ownerGroupId, long revision, RenderPose localPose,
            SignDataModels.PassengerDisplayInfo info, boolean showCarriageNumber, double elapsedSeconds) {
        double widthM = showCarriageNumber ? PIS_NUMBER_WIDTH_M : PIS_WIDTH_M;
        double heightM = showCarriageNumber ? PIS_NUMBER_HEIGHT_M : PIS_HEIGHT_M;
        return buildPassengerDisplaySurface(surfaceId, ownerGroupId, revision, localPose,
                widthM, heightM, info, elapsedSeconds, showCarriageNumber);
    }

    /**
     * Full-control PIS {@link VectorTextSurface} builder enforcing the 94% bezel
     * {@link VectorTextSurface.ClipRect} ({@code D3-15}) and {@link SignMetricsProvider}-backed
     * text widths ({@code D3-17}).
     */
    public static VectorTextSurface buildPassengerDisplaySurface(
            String surfaceId, long ownerGroupId, long revision, RenderPose pose,
            double widthM, double heightM, SignDataModels.PassengerDisplayInfo info,
            double scrollPhaseSeconds, boolean numberDisplayOnly) {
        List<VectorTextSurface.TextRun> runs = new ArrayList<>(2);
        if (numberDisplayOnly) {
            String num = info == null || info.carriageNumber() == null ? "" : info.carriageNumber().trim();
            if (!num.isEmpty() && num.length() <= 2 && num.chars().allMatch(c -> c >= '0' && c <= '9')) {
                // Exact PassengerPanelRenderer.drawNumber: 84% width x 86% height, centered both horizontally
                // and vertically after uniform shrink-to-fit, transparent backing.
                float boxH = 96f * 0.86f;
                float maxW = 96f * 0.84f;
                float estW = metricsProvider.measureWidthPx("minecraft:default", num, boxH);
                float effectiveH = (estW > maxW && estW > 1e-3f) ? boxH * (maxW / estW) : boxH;
                float topY = (96f - effectiveH) * 0.5f;
                runs.add(VectorTextSurface.TextRun.signUniform(
                        num, "minecraft:default", 48f, topY, boxH,
                        0xFF000000 | (PIS_ROUTE_COLOR & 0xFFFFFF),
                        VectorTextSurface.TextAlign.CENTER, maxW));
            }
            return new VectorTextSurface(surfaceId, ownerGroupId, revision, pose,
                    widthM, heightM, 96, 96, 0x00000000, true, List.of(), List.of(), runs);
        }

        String headline = info == null || info.trainNumber() == null ? "" : info.trainNumber().trim();
        String route = info == null ? "" : info.resolvedRouteLine();

        final int canW = PIS_CANVAS_WIDTH;
        final int canH = PIS_CANVAS_HEIGHT;
        final float marginX = canW * PIS_BEZEL_MARGIN_FRAC;
        final float visibleW = canW * PIS_BEZEL_VISIBLE_FRAC;
        final VectorTextSurface.ClipRect bezelClip = PIS_BEZEL_CLIP;
        boolean scrolled = false;

        if (!headline.isEmpty()) {
            float rowH = canH * PIS_HEADLINE_HEIGHT_FRAC;
            float rowTopY = canH * PIS_HEADLINE_CENTER_Y_FRAC - rowH * 0.5f;
            float estW = metricsProvider.measureWidthPx("minecraft:default", headline, rowH);
            if (estW > visibleW) {
                scrolled = true;
                float scroll = PanelDisplayGeometry.scrollOffset(estW - visibleW, rowH, scrollPhaseSeconds);
                runs.add(VectorTextSurface.TextRun.sign(headline, "minecraft:default",
                        marginX - scroll, rowTopY, rowH,
                        0xFF000000 | (PIS_TRAIN_COLOR & 0xFFFFFF),
                        VectorTextSurface.TextAlign.LEFT, 0f).withClipRect(bezelClip));
            } else {
                runs.add(VectorTextSurface.TextRun.sign(headline, "minecraft:default",
                        canW * 0.5f, rowTopY, rowH,
                        0xFF000000 | (PIS_TRAIN_COLOR & 0xFFFFFF),
                        VectorTextSurface.TextAlign.CENTER, visibleW).withClipRect(bezelClip));
            }
        }
        if (!route.isEmpty()) {
            float rowH = canH * PIS_ROUTE_HEIGHT_FRAC;
            float rowTopY = canH * PIS_ROUTE_CENTER_Y_FRAC - rowH * 0.5f;
            float estW = metricsProvider.measureWidthPx("minecraft:default", route, rowH);
            if (estW > visibleW) {
                scrolled = true;
                float scroll = PanelDisplayGeometry.scrollOffset(estW - visibleW, rowH, scrollPhaseSeconds);
                runs.add(VectorTextSurface.TextRun.sign(route, "minecraft:default",
                        marginX - scroll, rowTopY, rowH,
                        0xFF000000 | (PIS_ROUTE_COLOR & 0xFFFFFF),
                        VectorTextSurface.TextAlign.LEFT, 0f).withClipRect(bezelClip));
            } else {
                runs.add(VectorTextSurface.TextRun.sign(route, "minecraft:default",
                        canW * 0.5f, rowTopY, rowH,
                        0xFF000000 | (PIS_ROUTE_COLOR & 0xFFFFFF),
                        VectorTextSurface.TextAlign.CENTER, visibleW).withClipRect(bezelClip));
            }
        }
        return new VectorTextSurface(surfaceId, ownerGroupId, revision, pose,
                widthM, heightM, canW, canH, 0x00000000, true, List.of(), List.of(), runs)
                .withDynamicSurface(scrolled);
    }

    private static boolean isHexString(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) return false;
        }
        return true;
    }
}
