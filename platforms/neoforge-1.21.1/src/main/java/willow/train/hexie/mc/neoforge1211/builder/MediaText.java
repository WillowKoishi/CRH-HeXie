package willow.train.hexie.mc.neoforge1211.builder;

/** Archive fields count UTF-8 bytes. The menus and text widgets count UTF-16 units. */
final class MediaText {
    private MediaText() {}

    static boolean fits(String text, int bytes) {
        return text != null && text.length() <= bytes && prefixEnd(text, bytes) == text.length();
    }

    /** Only for displaying existing values, never to silently shorten a new edit. */
    static String limit(String text, int bytes) {
        return text == null ? "" : text.substring(0, prefixEnd(text, bytes));
    }

    private static int prefixEnd(String text, int remaining) {
        int end = 0;
        while (end < text.length() && remaining > 0) {
            int cp = text.codePointAt(end);
            if (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE) break;
            remaining -= cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4;
            if (remaining < 0) break;
            end += Character.charCount(cp);
        }
        return end;
    }
}
