package willow.train.hexie.signage;

/**
 * Pure-Java validation for the local electronic carriage number screen.
 * Preserves leading zeros such as {@code "01"} and allows clearing to empty string.
 */
public final class PassengerCarriageNumber {
    public static final String TAG = "PassengerCarriageNumber";
    public static final int MAX_DIGITS = 2;

    private PassengerCarriageNumber() {}

    public static boolean valid(String value) {
        return value != null && value.length() <= MAX_DIGITS
                && value.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    public static String sanitize(String raw) {
        return valid(raw) ? raw : "";
    }

    /** Exact alias matching {@code H:\hexie} {@code PassengerCarriageNumber.clean(String)}. */
    public static String clean(String value) {
        return sanitize(value);
    }
}
