package willow.train.hexie.core.itrains;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import net.minecraft.resources.ResourceLocation;

import willow.train.hexie.core.HexieConstants;

/** Pure L0 color presets, font list, text sanitization, and random carriage number generation. */
public final class iTrainsPresets {
    public static final ResourceLocation ENDFACE_25G_ID = HexieConstants.asResource("carriage25g_endface_dc600");
    public static final double CONVERSION_LENGTH_UNIT_METERS = 11.0;
    public static final int YELLOW = 16776961;
    public static final int YELLOW2 = 16776960;
    public static final int RED = 15216648;
    public static final int BLUE = 22220;
    public static final int BLUE2 = 0x60A0B0;
    public static final int BLUE3 = 468326;
    public static final int BLACK = 789516;

    public static final int[] COLOR_VALUES = {
        YELLOW, YELLOW2, RED, BLUE, BLUE2, BLUE3, BLACK
    };

    public static final String[] COLOR_LANG_KEYS = {
        "container.hexie.carriage_type_sign_edit_menu.color.yellow",
        "container.hexie.carriage_type_sign_edit_menu.color.yellow_2",
        "container.hexie.carriage_type_sign_edit_menu.color.red",
        "container.hexie.carriage_type_sign_edit_menu.color.blue",
        "container.hexie.carriage_type_sign_edit_menu.color.blue_2",
        "container.hexie.carriage_type_sign_edit_menu.color.blue_3",
        "container.hexie.carriage_type_sign_edit_menu.color.black"
    };

    public static final List<String> PANEL_TEXT_FONTS = List.of(
        "hexie:carriage_marking_chinese",
        "hexie:route_service",
        "hexie:station_name_serif",
        "hexie:head_number",
        "hexie:vehicle_code",
        "minecraft:default"
    );

    public static final String[] RANDOM_TYPE_CODES = {
        "YZ", "RZ", "YW", "RW", "XL", "CA", "KD", "UZ"
    };

    public static final int MAX_SIGN_TEXT = 384;
    public static final int MAX_MARKING_TEXT = 128;
    public static final int MAX_HEAD_NUMBER = 32;
    public static final int MAX_SS7D_UNIT = 12;

    private iTrainsPresets() {}

    public static String clean(String value, int maxCodePoints) {
        if (value == null || value.isEmpty() || maxCodePoints <= 0) return "";
        StringBuilder out = new StringBuilder();
        value.codePoints()
                .filter(c -> !Character.isISOControl(c) && c != 0xA7 && Character.getType(c) != Character.FORMAT)
                .limit(maxCodePoints)
                .forEach(out::appendCodePoint);
        return out.toString();
    }

    public static String cleanFont(String font) {
        String cleaned = clean(font, 128);
        if (cleaned.isEmpty() || ResourceLocation.tryParse(cleaned) == null) {
            return PANEL_TEXT_FONTS.getFirst();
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

    public static String formatHexColor(int color) {
        return String.format(Locale.ROOT, "0x%06X", color & 0xFFFFFF);
    }

    /** Generates a carriage serial matching CarriageTypeSignEditorControls ranges or [minValue, maxValue]. */
    public static String generateRandomNumber(String typeCode, int minValue, int maxValue, Random random) {
        String code = typeCode == null ? "" : typeCode.trim().toLowerCase(Locale.ROOT);
        int min;
        int bound;
        switch (code) {
            case "yz" -> { min = 300000; bound = 309999; }
            case "rz" -> { min = 110000; bound = 119999; }
            case "yw" -> { min = 600000; bound = 699999; }
            case "rw" -> { min = 500000; bound = 599999; }
            case "xl" -> { min = 200000; bound = 299999; }
            case "ca" -> { min = 800000; bound = 899999; }
            case "kd" -> { min = 900000; bound = 999999; }
            case "uz" -> { min = 8000; bound = 8999; }
            default -> {
                min = Math.min(minValue, maxValue);
                bound = Math.max(minValue, maxValue);
            }
        }
        if (bound <= min) return Integer.toString(min);
        int span = bound - min;
        int generated = min + (span == Integer.MAX_VALUE ? random.nextInt(Integer.MAX_VALUE) : random.nextInt(span + 1));
        return Integer.toString(generated);
    }

    public static String stripPlaceholder(String value, String placeholder) {
        if (value == null) return "";
        return placeholder.equals(value) ? "" : value;
    }

    public static String formatConversionLength(int lengthBlocks) {
        if (lengthBlocks <= 0) return "0.0";
        return String.format(Locale.ROOT, "%.1f", lengthBlocks / CONVERSION_LENGTH_UNIT_METERS);
    }
}
