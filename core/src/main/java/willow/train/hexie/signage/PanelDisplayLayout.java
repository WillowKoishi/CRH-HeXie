package willow.train.hexie.signage;

/**
 * Z8 pure-Java verbatim port of {@code PanelDisplayMount}.
 * Manages the shared left/right attachment zones on a carriage panel for electronic destination
 * signage and electronic carriage-number displays.
 */
public enum PanelDisplayLayout {
    NONE("none", 0, true),
    NUMBER_LEFT("number_left", 1, true),
    NUMBER_RIGHT("number_right", 1, false),
    SIGN_LEFT("sign_left", 2, false),
    SIGN_RIGHT("sign_right", 2, true),
    NUMBER_LEFT_SIGN_RIGHT("number_left_sign_right", 3, true),
    SIGN_LEFT_NUMBER_RIGHT("sign_left_number_right", 3, false);

    public enum ZoneHit { LEFT_ZONE, RIGHT_ZONE }

    private final String serializedName;
    private final int mask;
    private final boolean numberLeft;

    PanelDisplayLayout(String serializedName, int mask, boolean numberLeft) {
        this.serializedName = serializedName;
        this.mask = mask;
        this.numberLeft = numberLeft;
    }

    public String serializedName() { return serializedName; }
    public boolean hasNumber() { return (mask & 1) != 0; }
    public boolean hasSign() { return (mask & 2) != 0; }
    public boolean numberLeft() { return numberLeft; }

    public PanelDisplayLayout add(boolean number) {
        return of(mask | (number ? 1 : 2), numberLeft);
    }

    public PanelDisplayLayout remove(boolean number) {
        return of(mask & ~(number ? 1 : 2), numberLeft);
    }

    public PanelDisplayLayout swap() {
        return of(mask, !numberLeft);
    }

    /** Resolves which horizontal half of a panel face a ray hit ({@code hitU in [0, 1]}). */
    public static ZoneHit resolveZone(double hitU) {
        return hitU < 0.5 ? ZoneHit.LEFT_ZONE : ZoneHit.RIGHT_ZONE;
    }

    /** Returns true if the ray-targeted zone currently holds the carriage-number display. */
    public boolean isNumberAt(ZoneHit hit) {
        if (!hasNumber()) return false;
        return (hit == ZoneHit.LEFT_ZONE) == numberLeft;
    }

    /** Returns true if the ray-targeted zone currently holds the electronic destination sign. */
    public boolean isSignAt(ZoneHit hit) {
        if (!hasSign()) return false;
        return (hit == ZoneHit.LEFT_ZONE) != numberLeft;
    }

    public static PanelDisplayLayout fromName(String name) {
        if (name != null) {
            for (PanelDisplayLayout l : values()) {
                if (l.serializedName.equals(name)) return l;
            }
        }
        return NONE;
    }

    private static PanelDisplayLayout of(int mask, boolean left) {
        return switch (mask) {
            case 1 -> left ? NUMBER_LEFT : NUMBER_RIGHT;
            case 2 -> left ? SIGN_RIGHT : SIGN_LEFT;
            case 3 -> left ? NUMBER_LEFT_SIGN_RIGHT : SIGN_LEFT_NUMBER_RIGHT;
            default -> NONE;
        };
    }
}
