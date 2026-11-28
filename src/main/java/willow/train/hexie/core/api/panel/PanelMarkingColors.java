package willow.train.hexie.core.api.panel;

import java.util.Locale;
import java.util.OptionalInt;
import java.util.Random;

/** Shared RGB color presets, parser, and 25-series random carriage number generator (L0 pure Java). */
public final class PanelMarkingColors {
    public static final int YELLOW = 16776961;
    public static final int YELLOW2 = 16776960;
    public static final int RED = 15216648;
    public static final int BLUE = 22220;
    public static final int BLUE2 = 0x60A0B0;
    public static final int BLUE3 = 468326;
    public static final int BLACK = 789516;
    public static final int EMU_DARK = 0x171717;

    public static final int[] LEGACY_PRESETS = {
        YELLOW, YELLOW2, RED, BLUE, BLUE2, BLUE3, BLACK
    };

    public static final String[] LEGACY_PRESET_KEYS = {
        "container.hexie.carriage_type_sign_edit_menu.color.yellow",
        "container.hexie.carriage_type_sign_edit_menu.color.yellow_2",
        "container.hexie.carriage_type_sign_edit_menu.color.red",
        "container.hexie.carriage_type_sign_edit_menu.color.blue",
        "container.hexie.carriage_type_sign_edit_menu.color.blue_2",
        "container.hexie.carriage_type_sign_edit_menu.color.blue_3",
        "container.hexie.carriage_type_sign_edit_menu.color.black"
    };

    private PanelMarkingColors() {}

    public static OptionalInt parseColor(String raw) {
        if (raw == null) return OptionalInt.empty();
        String trimmed = raw.replaceAll("\\s+", "");
        if (trimmed.isEmpty()) return OptionalInt.empty();
        try {
            String lower = trimmed.toLowerCase(Locale.ROOT);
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
            return OptionalInt.empty();
        }
    }

    /** Generates a carriage number for YZ/RZ/YW/RW/XL/CA/KD/UZ codes or a custom [min, max] integer range. */
    public static String randomCarriageNumber(String codeOrValue, String minText, String maxText, Random random) {
        if (random == null) return null;
        String key = codeOrValue == null ? "" : codeOrValue.trim().toLowerCase(Locale.ROOT);
        int min;
        int bound;
        switch (key) {
            case "yz" -> { min = 300000; bound = 309999; }
            case "rz" -> { min = 110000; bound = 119999; }
            case "yw" -> { min = 600000; bound = 699999; }
            case "rw" -> { min = 500000; bound = 599999; }
            case "xl" -> { min = 200000; bound = 299999; }
            case "ca" -> { min = 800000; bound = 899999; }
            case "kd" -> { min = 900000; bound = 999999; }
            case "uz" -> { min = 8000; bound = 8999; }
            default -> {
                if (minText == null || maxText == null) return null;
                try {
                    min = Integer.parseInt(minText.trim());
                    bound = Integer.parseInt(maxText.trim());
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        if (bound <= min) return null;
        return Integer.toString(random.nextInt(min, bound));
    }
}
