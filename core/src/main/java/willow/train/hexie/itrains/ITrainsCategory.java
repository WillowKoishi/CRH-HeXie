package willow.train.hexie.itrains;

import java.util.List;
import java.util.Objects;
import java.util.function.ToIntFunction;

/**
 * Logical editing categories exposed by iTrains (Carriage Management Board).
 *
 * <p>Preserves all 11 original {@code H:\hexie} categories at exact bits {@code 0..10} and exact
 * {@link #defaultApplyMask(ToIntFunction)} semantics, appending {@link #EXTRA_FACETS} at bit 11
 * for Z0 {@code PanelFramework} addon facets (hidden whenever no extra facets are present).
 * The always-available Overview page is represented by {@code null} category selection.
 */
public enum ITrainsCategory {
    CARRIAGE_TYPE("gui.hexie.itrains.cat.carriage_type"),
    LACQUERED_BOARD("gui.hexie.itrains.cat.lacquered_board"),
    CARRIAGE_NO("gui.hexie.itrains.cat.carriage_no"),
    TRAIN_SPEED("gui.hexie.itrains.cat.train_speed"),
    MODERN_MARKING("gui.hexie.itrains.cat.modern_marking"),
    PANEL_TEXT("gui.hexie.itrains.cat.panel_text"),
    ELECTRONIC_NUMBER("gui.hexie.itrains.cat.electronic_number"),
    HEAD_NUMBER("gui.hexie.itrains.cat.head_number"),
    ENDFACE_25G("gui.hexie.itrains.cat.endface_25g"),
    APPEARANCE("gui.hexie.itrains.cat.appearance"),
    BOGEY("gui.hexie.itrains.cat.bogey"),
    EXTRA_FACETS("gui.hexie.itrains.cat.extra_facets");

    public static final String OVERVIEW_LANG_KEY = "gui.hexie.itrains.cat.overview";

    public static final int BUILTIN_COUNT = 11;
    public static final int BUILTIN_MASK = (1 << BUILTIN_COUNT) - 1;
    public static final int ALL_MASK = (1 << values().length) - 1;

    public static final List<ITrainsCategory> BUILTIN_CATEGORIES = List.of(
            CARRIAGE_TYPE,
            LACQUERED_BOARD,
            CARRIAGE_NO,
            TRAIN_SPEED,
            MODERN_MARKING,
            PANEL_TEXT,
            ELECTRONIC_NUMBER,
            HEAD_NUMBER,
            ENDFACE_25G,
            APPEARANCE,
            BOGEY
    );

    private final String langKey;

    ITrainsCategory(String langKey) {
        this.langKey = langKey;
    }

    public int bit() {
        return 1 << ordinal();
    }

    /** Alias for {@link #bit()}. */
    public int maskBit() {
        return bit();
    }

    public String langKey() {
        return langKey;
    }

    public boolean inMask(int mask) {
        return (mask & bit()) != 0;
    }

    public boolean isBuiltin() {
        return this != EXTRA_FACETS;
    }

    public boolean isExtraFacets() {
        return this == EXTRA_FACETS;
    }

    public boolean includedInDefaultApply() {
        return this != APPEARANCE && this != BOGEY && this != EXTRA_FACETS;
    }

    public static int builtinMask() {
        return BUILTIN_MASK;
    }

    public static int allMask() {
        return ALL_MASK;
    }

    /**
     * Computes the default category apply bitmask verbatim to original {@code iTrainsSummary.defaultApplyMask()}:
     * selects every built-in signage/number category (bits {@code 0..8}) with count &gt; 0, excluding
     * {@link #APPEARANCE}, {@link #BOGEY}, and {@link #EXTRA_FACETS}; if none match and {@link #BOGEY}
     * has count &gt; 0, selects {@link #BOGEY}.
     */
    public static int defaultApplyMask(ToIntFunction<ITrainsCategory> countLookup) {
        Objects.requireNonNull(countLookup, "countLookup");
        int mask = 0;
        for (ITrainsCategory category : values()) {
            if (!category.includedInDefaultApply()) continue;
            if (countLookup.applyAsInt(category) > 0) {
                mask |= category.bit();
            }
        }
        if (mask == 0 && countLookup.applyAsInt(BOGEY) > 0) {
            mask |= BOGEY.bit();
        }
        return mask;
    }

    public static ITrainsCategory fromOrdinal(int ordinal) {
        ITrainsCategory[] all = values();
        return ordinal >= 0 && ordinal < all.length ? all[ordinal] : null;
    }

    public static ITrainsCategory fromBit(int bit) {
        if (bit <= 0 || (bit & (bit - 1)) != 0) return null;
        return fromOrdinal(Integer.numberOfTrailingZeros(bit));
    }
}
