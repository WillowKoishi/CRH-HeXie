package willow.train.hexie.base.text;

/** Unicode and font rules shared by signs, templates and persisted cell data. */
public final class DisplayText {
    private DisplayText() {}

    public static String clean(String value) {
        return value == null ? "" : clean(value, value.length());
    }

    /** NBT strings and DataOutput.writeUTF use a two-byte modified UTF-8 byte count. */
    public static boolean fitsModifiedUtf(String value) {
        if (value.length() <= 65535 / 3) return true;
        int bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            bytes += c >= 1 && c <= 127 ? 1 : c <= 2047 ? 2 : 3;
            if (bytes > 65535) return false;
        }
        return true;
    }

    /**
     * Count visible code points, ignoring controls, formatting and unpaired surrogates.
     * Reuse already clean strings when passing them between model layers.
     */
    public static String clean(String value, int maxCodePoints) {
        if (value == null || maxCodePoints <= 0) return "";
        StringBuilder out = null;
        int end = 0;
        int remaining = maxCodePoints;
        while (end < value.length() && remaining > 0) {
            int cp = value.codePointAt(end);
            int type = Character.getType(cp);
            if (type == Character.CONTROL || type == Character.FORMAT || type == Character.SURROGATE || cp == 0xA7) {
                if (out == null) out = new StringBuilder(value.substring(0, end));
            } else {
                if (out != null) out.appendCodePoint(cp);
                remaining--;
            }
            end += Character.charCount(cp);
        }
        return out == null ? value.substring(0, end) : out.toString();
    }

    /** Legacy fixed-width fields count UTF-16 units. Never retain half of a pair at the boundary. */
    public static String truncateUtf16(String value, int maxUnits) {
        if (value == null || maxUnits <= 0) return "";
        int end = Math.min(value.length(), maxUnits);
        if (end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return value.substring(0, end);
    }

    /** Validates a lowercase Minecraft-compatible resource identifier ({@code namespace:path} or {@code path}). */
    public static boolean isValidResourceLocation(String raw, int maxLength) {
        if (raw == null || raw.isEmpty() || raw.length() > maxLength) return false;
        int colon = raw.indexOf(':');
        if (colon == 0 || colon == raw.length() - 1) return false;
        if (colon > 0) {
            if (raw.indexOf(':', colon + 1) >= 0) return false;
            return isValidNamespace(raw, 0, colon) && isValidPath(raw, colon + 1, raw.length());
        }
        return isValidPath(raw, 0, raw.length());
    }

    private static boolean isValidNamespace(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.';
            if (!ok) return false;
        }
        return end > start;
    }

    private static boolean isValidPath(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.' || c == '/';
            if (!ok) return false;
        }
        return end > start;
    }
}
