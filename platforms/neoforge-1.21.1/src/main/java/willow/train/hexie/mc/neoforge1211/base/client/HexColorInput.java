package willow.train.hexie.mc.neoforge1211.base.client;

import java.util.Locale;
import java.util.OptionalInt;
import java.util.regex.Pattern;

/** A complete RGB value, a work-in-progress edit and a clipboard fragment are distinct inputs. */
final class HexColorInput {
    private static final Pattern PARTIAL = Pattern.compile("(?i)(?:#|0x)?[0-9a-f]{0,6}");
    private static final Pattern EXACT = Pattern.compile("(?i)(?:#|0x)?([0-9a-f]{6})");
    private static final Pattern MARKED = Pattern.compile("(?i)(?:#|0x)([0-9a-f]{6})(?![0-9a-f])");
    private static final Pattern BARE = Pattern.compile("(?i)(?<![0-9a-z_#])([0-9a-f]{6})(?![0-9a-z_])");

    private HexColorInput() {}

    static boolean editable(String text) {
        return PARTIAL.matcher(text).matches();
    }

    static OptionalInt parse(String text) {
        var match = EXACT.matcher(text);
        return match.matches() ? OptionalInt.of(Integer.parseInt(match.group(1), 16)) : OptionalInt.empty();
    }

    static OptionalInt extract(String text) {
        // Prefer explicit colors over incidental six-digit numbers, even after a long prefix.
        var match = MARKED.matcher(text);
        if (match.find()) return OptionalInt.of(Integer.parseInt(match.group(1), 16));
        match = BARE.matcher(text);
        return match.find() ? OptionalInt.of(Integer.parseInt(match.group(1), 16)) : OptionalInt.empty();
    }

    static String format(int rgb) {
        return String.format(Locale.ROOT, "#%06X", rgb & 0xFFFFFF);
    }
}
