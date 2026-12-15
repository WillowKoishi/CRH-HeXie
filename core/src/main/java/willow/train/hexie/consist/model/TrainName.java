package willow.train.hexie.consist.model;

/** An empty name means the localised default, independent of carriage titles and schedule text. */
public final class TrainName {
    public static final int MAX_LENGTH = 128;
    public static final int MAX_UTF8_BYTES = 3 * MAX_LENGTH;

    private TrainName() {}

    /** One line, bounded in UTF-16 units like the editor and the network, without splitting a code point. */
    public static String normalize(String value) {
        if (value == null || value.isEmpty()) return "";
        String text = value.strip();
        // The normal case is a previously validated name on a freshly sampled train.
        StringBuilder out = null;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            int width = Character.charCount(cp);
            if (Character.isISOControl(cp) || Character.getType(cp) == Character.SURROGATE) {
                if (out == null) out = new StringBuilder(MAX_LENGTH).append(text, 0, i);
            } else if ((out == null ? i : out.length()) + width > MAX_LENGTH) {
                if (out == null) return text.substring(0, i).stripTrailing();
                break;
            } else if (out != null) {
                out.appendCodePoint(cp);
            }
            i += width;
        }
        return out == null ? text : out.toString().strip();
    }
}
