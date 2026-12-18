package willow.train.hexie.base.panel;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Random;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.SignageCellData;

/**
 * Pure Z0 ({@code base}) iTrains constants, railway color presets, real panel-text font IDs,
 * text sanitization, color formatting/parsing, floor-height helpers, and carriage serial generation.
 *
 * <p>Preserves exact 1:1 parity with original {@code iTrainsPresets} with zero higher-zone
 * dependencies and zero hardcoded UI text.
 */
public final class ITrainsPresets {
    public static final BlockId ENDFACE_25G_ID = BlockId.hexie("carriage25g_endface_dc600");
    public static final double CONVERSION_LENGTH_UNIT_METERS = 11.0;

    // Exact 7 railway RGB presets matching original iTrainsPresets & PanelMarkingColors
    public static final int YELLOW = 16776961;   // 0xFFFF01
    public static final int YELLOW2 = 16776960;  // 0xFFFF00
    public static final int RED = 15216648;      // 0xE83008
    public static final int BLUE = 22220;        // 0x0056CC
    public static final int BLUE2 = 0x60A0B0;    // 6332592
    public static final int BLUE3 = 468326;      // 0x072566
    public static final int BLACK = 789516;      // 0x0C0C0C

    public static final int[] RAILWAY_COLOR_PRESETS = {
            YELLOW, YELLOW2, RED, BLUE, BLUE2, BLUE3, BLACK
    };

    public static final int[] COLOR_VALUES = RAILWAY_COLOR_PRESETS;

    /** Full railway color preset localization keys verbatim from original {@code iTrainsPresets}. */
    public static final String[] COLOR_LANG_KEYS = {
            "container.hexie.carriage_type_sign_edit_menu.color.yellow",
            "container.hexie.carriage_type_sign_edit_menu.color.yellow_2",
            "container.hexie.carriage_type_sign_edit_menu.color.red",
            "container.hexie.carriage_type_sign_edit_menu.color.blue",
            "container.hexie.carriage_type_sign_edit_menu.color.blue_2",
            "container.hexie.carriage_type_sign_edit_menu.color.blue_3",
            "container.hexie.carriage_type_sign_edit_menu.color.black"
    };

    /** Short toolbar color button localization keys verbatim from original {@code iTrainsScreen}. */
    public static final String[] COLOR_SHORT_LANG_KEYS = {
            "gui.hexie.itrains.color.yellow",
            "gui.hexie.itrains.color.yellow_2",
            "gui.hexie.itrains.color.red",
            "gui.hexie.itrains.color.blue",
            "gui.hexie.itrains.color.blue_2",
            "gui.hexie.itrains.color.blue_3",
            "gui.hexie.itrains.color.black"
    };

    /** Exact 6 real panel-text font IDs (zero hallucinated fonts). */
    public static final List<String> PANEL_TEXT_FONTS = List.of(
            "hexie:carriage_marking_chinese",
            "hexie:route_service",
            "hexie:station_name_serif",
            "hexie:head_number",
            "hexie:vehicle_code",
            "minecraft:default"
    );

    private record NumberRange(String code, int min, int max) {}

    private static final List<NumberRange> NUMBER_RANGES = List.of(
            new NumberRange("YZ", 300000, 309999),
            new NumberRange("RZ", 110000, 119999),
            new NumberRange("YW", 600000, 699999),
            new NumberRange("RW", 500000, 599999),
            new NumberRange("XL", 200000, 299999),
            new NumberRange("CA", 800000, 899999),
            new NumberRange("KD", 900000, 999999),
            new NumberRange("UZ", 8000, 8999)
    );
    public static final String[] RANDOM_TYPE_CODES = NUMBER_RANGES.stream()
            .map(NumberRange::code).toArray(String[]::new);

    public static final int MAX_SIGN_TEXT = 384;
    public static final int MAX_MARKING_TEXT = 128;
    public static final int MAX_HEAD_NUMBER = 32;
    public static final int MAX_SS7D_UNIT = 12;
    public static final int MAX_PANEL_TEXT = 64;
    public static final int MAX_FONT_ID = 128;
    public static final int MAX_PASSENGER_CARRIAGE_DIGITS = SignageCellData.PASSENGER_CARRIAGE_NUMBER_MAX_DIGITS;

    public static final int MIN_FLOOR_HEIGHT = BogeyCellData.MIN_HEIGHT;
    public static final int DEFAULT_FLOOR_HEIGHT = BogeyCellData.DEFAULT_HEIGHT;
    public static final int ORIGINAL_FLOOR_HEIGHT = BogeyCellData.ORIGINAL_HEIGHT;
    public static final int MAX_FLOOR_HEIGHT = BogeyCellData.MAX_HEIGHT;
    public static final String FLOOR_HEIGHT_ORIGINAL_LANG_KEY = "gui.hexie.itrains.bogey_height_original";

    private ITrainsPresets() {}

    /**
     * Strips ISO control characters, legacy section sign ({@code 0xA7}), and Unicode {@code FORMAT}
     * code points, capping at {@code maxCodePoints}.
     */
    public static String clean(String value, int maxCodePoints) {
        if (value == null || value.isEmpty() || maxCodePoints <= 0) return "";
        StringBuilder out = new StringBuilder();
        value.codePoints()
                .filter(c -> !Character.isISOControl(c) && c != 0xA7 && Character.getType(c) != Character.FORMAT)
                .limit(maxCodePoints)
                .forEach(out::appendCodePoint);
        return out.toString();
    }

    /** Validates a lowercase resource identifier ({@code namespace:path} or bare {@code path}, max 128 chars). */
    public static boolean isValidResourceId(String id) {
        if (id == null || id.isEmpty() || id.length() > MAX_FONT_ID) return false;
        int colon = id.indexOf(':');
        if (colon == 0 || colon == id.length() - 1) return false;
        if (colon > 0) {
            if (id.indexOf(':', colon + 1) >= 0) return false;
            return isValidNamespace(id, 0, colon) && isValidPath(id, colon + 1, id.length());
        }
        return isValidPath(id, 0, id.length());
    }

    private static boolean isValidNamespace(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-')) {
                return false;
            }
        }
        return end > start;
    }

    private static boolean isValidPath(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-' || c == '/')) {
                return false;
            }
        }
        return end > start;
    }

    public static String cleanFont(String font) {
        String cleaned = clean(font, MAX_FONT_ID);
        if (!isValidResourceId(cleaned)) {
            return PANEL_TEXT_FONTS.get(0);
        }
        return cleaned;
    }

    public static boolean validSs7dDigits(String value) {
        return value != null && value.length() == 4 && value.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    public static boolean validSs7dUnit(String value) {
        return value != null && value.length() <= MAX_SS7D_UNIT
                && value.codePoints().noneMatch(c -> Character.isISOControl(c)
                        || Character.getType(c) == Character.FORMAT || c == 0xA7);
    }

    public static boolean validPassengerCarriageNumber(String value) {
        return SignageCellData.isValidPassengerCarriageNumber(value);
    }

    public static String cleanPassengerCarriageNumber(String value) {
        return SignageCellData.cleanPassengerCarriageNumber(value);
    }

    /**
     * Parses a 24-bit RGB integer accepting {@code 0xRRGGBB}, {@code #RRGGBB}, and decimal integers,
     * matching original {@code iTrainsPresets.parseColor} verbatim.
     */
    public static int parseColor(String raw, int fallback) {
        if (raw == null) return fallback;
        String trimmed = raw.replace(" ", "").trim();
        if (trimmed.isEmpty()) return fallback;
        String lower = trimmed.toLowerCase(Locale.ROOT);
        try {
            if (lower.startsWith("0x")) {
                return Integer.parseInt(lower.substring(2), 16) & 0xFFFFFF;
            }
            if (lower.startsWith("#")) {
                return Integer.parseInt(lower.substring(1), 16) & 0xFFFFFF;
            }
            return Integer.parseInt(trimmed) & 0xFFFFFF;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /** Formats a 24-bit RGB integer verbatim to original {@code iTrainsPresets}: {@code "0x%06X"}. */
    public static String formatHexColor(int color) {
        return String.format(Locale.ROOT, "0x%06X", color & 0xFFFFFF);
    }

    private static NumberRange numberRange(String typeCode) {
        if (typeCode == null) return null;
        String code = typeCode.trim();
        for (NumberRange range : NUMBER_RANGES) {
            if (range.code().equalsIgnoreCase(code)) return range;
        }
        return null;
    }

    /** iTrains includes both endpoints and accepts reversed custom ranges. */
    public static String generateRandomNumber(String typeCode, int minValue, int maxValue, Random random) {
        Objects.requireNonNull(random, "random");
        NumberRange range = numberRange(typeCode);
        int min = range == null ? Math.min(minValue, maxValue) : range.min();
        int max = range == null ? Math.max(minValue, maxValue) : range.max();
        if (max == min) return Integer.toString(min);
        long size = (long) max - min + 1;
        if (size > Integer.MAX_VALUE) {
            return Long.toString(random.nextLong(min, (long) max + 1));
        }
        return Integer.toString(min + random.nextInt((int) size));
    }

    /** The original type-sign editor excludes the upper endpoint and rejects invalid ranges. */
    public static String generateSignNumber(String typeCode, String minText, String maxText, Random random) {
        if (random == null) return null;
        NumberRange range = numberRange(typeCode);
        if (range != null) return Integer.toString(random.nextInt(range.min(), range.max()));
        if (minText == null || maxText == null) return null;
        try {
            int min = Integer.parseInt(minText.trim());
            int bound = Integer.parseInt(maxText.trim());
            return bound > min ? Integer.toString(random.nextInt(min, bound)) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** Generates a carriage serial for the given type code (defaults to {@code 300000..399999} if unrecognized). */
    public static String randomSerialForType(String typeCode, Random random) {
        return generateRandomNumber(typeCode, 300000, 399999, random);
    }

    /** Alias for {@link #generateRandomNumber(String, int, int, Random)}. */
    public static String randomSerialForType(String typeCode, int minValue, int maxValue, Random random) {
        return generateRandomNumber(typeCode, minValue, maxValue, random);
    }

    public static String stripPlaceholder(String value, String placeholder) {
        if (value == null) return "";
        return placeholder != null && placeholder.equals(value) ? "" : value;
    }

    public static String formatConversionLength(int lengthBlocks) {
        if (lengthBlocks <= 0) return "0.0";
        return String.format(Locale.ROOT, "%.1f", lengthBlocks / CONVERSION_LENGTH_UNIT_METERS);
    }

    /**
     * Returns {@code true} when {@code floorHeight == 24} (original rail height).
     * UI shells must localize {@link #FLOOR_HEIGHT_ORIGINAL_LANG_KEY} when {@code true}.
     */
    public static boolean isOriginalFloorHeight(int floorHeight) {
        return floorHeight == ORIGINAL_FLOOR_HEIGHT;
    }

    /** Formats a floor height in tenths of a block as pure numeric meters (e.g. {@code 24 -> "2.4"}). */
    public static String formatFloorHeightMeters(int floorHeight) {
        if (floorHeight < 0) {
            int abs = -floorHeight;
            return "-" + (abs / 10) + "." + (abs % 10);
        }
        return (floorHeight / 10) + "." + (floorHeight % 10);
    }

    /** Formats a bogey longitudinal offset in sixteenths of a block (e.g. {@code "+3 / 16"}). */
    public static String formatLongitudinal(int offset) {
        String sign = offset > 0 ? "+" : "";
        return sign + offset + " / 16";
    }
}
