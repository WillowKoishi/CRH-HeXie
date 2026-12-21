package willow.train.hexie.signage;

import java.util.Map;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;

/** Shared left/right layout of the electronic sign and carriage number on a panel. */
public enum PanelDisplayLayout {
    NONE("none", 0, true),
    NUMBER_LEFT("number_left", 1, true),
    NUMBER_RIGHT("number_right", 1, false),
    SIGN_LEFT("sign_left", 2, false),
    SIGN_RIGHT("sign_right", 2, true),
    NUMBER_LEFT_SIGN_RIGHT("number_left_sign_right", 3, true),
    SIGN_LEFT_NUMBER_RIGHT("sign_left_number_right", 3, false);

    public enum ZoneHit { LEFT_ZONE, RIGHT_ZONE }

    private static final PanelDisplayLayout[] VALUES = values();
    private static final String RUNTIME_KEY = "displays";
    private static final String ARCHIVE_KEY = PanelConversionCatalog.PROP_DISPLAY_MOUNT;

    /** A runtime value wins when an archive contains both keys, even when explicitly set to none. */
    public static String mountName(Map<String, String> properties) {
        String runtime = properties.get(RUNTIME_KEY);
        return runtime != null ? runtime : properties.get(ARCHIVE_KEY);
    }

    /** Older editor files also used "mount". Ignore unrelated block mounting properties. */
    public static String visibleMount(Map<String, String> properties) {
        String raw = mountName(properties);
        if (raw != null) return raw;
        String legacy = properties.get("mount");
        return legacy != null && fromName(legacy) != NONE ? legacy : null;
    }

    /** Multi-block displays draw once, at the root. A dedicated number block needs no mount. */
    public static PanelDisplayLayout numberLayout(BlockId block, Map<String, String> properties) {
        if (!"0".equals(properties.getOrDefault("part", "0"))) return NONE;
        String raw = visibleMount(properties);
        if ("both".equalsIgnoreCase(raw)) return SIGN_LEFT_NUMBER_RIGHT;
        var layout = fromName(raw);
        if (layout.hasNumber()) return layout;
        return block.path().contains("carriage_number_display") ? NUMBER_LEFT : NONE;
    }

    public static PanelDisplayLayout fromProperties(Map<String, String> properties) {
        return fromName(mountName(properties));
    }

    /** Keep the source schema. Update both aliases together if both were supplied. */
    BlockStateData applyTo(BlockStateData state) {
        var properties = state.properties();
        if (properties.containsKey(RUNTIME_KEY)) state = state.withProperty(RUNTIME_KEY, serializedName);
        if (properties.containsKey(ARCHIVE_KEY)) state = state.withProperty(ARCHIVE_KEY, serializedName);
        return state;
    }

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
            for (PanelDisplayLayout l : VALUES) {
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
