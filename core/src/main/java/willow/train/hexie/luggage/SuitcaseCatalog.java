package willow.train.hexie.luggage;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure-Java registry of suitcase styles.
 *
 * <p>Phase 1 ships with the standard navy rolling suitcase ({@link #STANDARD_NAVY}) while keeping
 * the style ID, geometry, model paths, and container size completely data-driven so additional
 * colors, sizes, and non-handle travel bags can be registered without changing storage or rendering.</p>
 */
public final class SuitcaseCatalog {
    public static final String STANDARD_NAVY_ID = "standard_navy";

    public static final SuitcaseStyle STANDARD_NAVY = new SuitcaseStyle(
            STANDARD_NAVY_ID,
            "hexie:block/suitcase/navy_body",
            "hexie:block/suitcase/navy_handle",
            "",
            "hexie:block/suitcase/navy_body",
            0.4375,   // 7 px width
            0.5750,   // 9.2 px height (0.8 px wheels + 8.4 px shell)
            0.2250,   // 3.6 px depth
            0.4600,   // longitudinal length when lying flat on a 0.50m rack slot
            0.3500,   // across 0.48m rack depth
            0.1800,   // vertical thickness lying flat (zero curved-roof clipping)
            18,
            true,
            0.42,
            0.025
    );

    private static final Map<String, SuitcaseStyle> STYLES = new LinkedHashMap<>();

    static {
        register(STANDARD_NAVY);
    }

    private SuitcaseCatalog() {}

    public static synchronized void register(SuitcaseStyle style) {
        Objects.requireNonNull(style, "style");
        STYLES.put(style.id(), style);
    }

    public static SuitcaseStyle resolve(String styleId) {
        if (styleId == null || styleId.isBlank()) {
            return STANDARD_NAVY;
        }
        SuitcaseStyle found = STYLES.get(styleId.trim());
        return found != null ? found : STANDARD_NAVY;
    }

    public static Collection<SuitcaseStyle> all() {
        return Collections.unmodifiableCollection(STYLES.values());
    }

    /** Returns every distinct standalone model path referenced by registered suitcase styles. */
    public static Set<String> allRequiredModelPaths() {
        Set<String> paths = new LinkedHashSet<>();
        for (SuitcaseStyle style : STYLES.values()) {
            addIfPresent(paths, style.bodyModelPath());
            addIfPresent(paths, style.handleModelPath());
            addIfPresent(paths, style.wheelModelPath());
            addIfPresent(paths, style.rackFlatModelPath());
        }
        return Collections.unmodifiableSet(paths);
    }

    private static void addIfPresent(Set<String> paths, String path) {
        if (path != null && !path.isBlank()) {
            paths.add(path);
        }
    }
}
