package willow.train.hexie.custom.workbench;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * Pure-Java registry of known coupler model IDs available to Model Workbench ("忘了") coupler groups.
 *
 * <p>Ships with the 3 built-in standalone coupler types ({@code hexie:knuckle}, {@code hexie:crh2_auto},
 * {@code hexie:scharfenberg}) while allowing runtime registration of custom user IDs and external/mod
 * coupler providers (e.g. {@code CouplerRegistry} / {@code CouplerCatalog}) with zero module DAG cycle.
 */
public final class CouplerTypeDirectory {
    public static final String ID_KNUCKLE = "hexie:knuckle";
    public static final String ID_CRH2_AUTO = "hexie:crh2_auto";
    public static final String ID_SCHARFENBERG = "hexie:scharfenberg";

    public record Entry(String id, String displayName, boolean builtin) {
        public Entry {
            id = WorkbenchModels.CouplerSpec.canonicalizeModelId(id);
            displayName = (displayName == null || displayName.isBlank()) ? id : displayName.trim();
        }
    }

    private static final List<Entry> BUILTINS = List.of(
            new Entry(ID_KNUCKLE, "詹氏/通用", true),
            new Entry(ID_CRH2_AUTO, "CRH2A密接", true),
            new Entry(ID_SCHARFENBERG, "夏芬伯格", true)
    );

    private static final Map<String, Entry> CUSTOM_ENTRIES = new LinkedHashMap<>();
    private static final List<Supplier<Collection<Entry>>> PROVIDERS = new CopyOnWriteArrayList<>();

    private CouplerTypeDirectory() {}

    /** Registers or updates a custom/mod coupler model ID so it appears in the Workbench UI selector. */
    public static synchronized void registerCustomType(String id, String displayName) {
        if (id == null || id.isBlank()) return;
        String canonical = WorkbenchModels.CouplerSpec.canonicalizeModelId(id);
        for (Entry b : BUILTINS) {
            if (b.id().equals(canonical)) return;
        }
        String label = (displayName == null || displayName.isBlank()) ? canonical : displayName.trim();
        CUSTOM_ENTRIES.put(canonical, new Entry(canonical, label, false));
    }

    /** Registers a dynamic supplier (e.g. from CouplerRegistry / CouplerCatalog) queried on {@link #listAll()}. */
    public static void registerProvider(Supplier<Collection<Entry>> provider) {
        Objects.requireNonNull(provider, "provider");
        if (!PROVIDERS.contains(provider)) {
            PROVIDERS.add(provider);
        }
    }

    /** Returns all known coupler types in deterministic order: 3 built-ins, then custom/mod entries. */
    public static List<Entry> listAll() {
        Map<String, Entry> merged = new LinkedHashMap<>();
        for (Entry b : BUILTINS) {
            merged.put(b.id(), b);
        }
        synchronized (CouplerTypeDirectory.class) {
            for (Entry c : CUSTOM_ENTRIES.values()) {
                merged.putIfAbsent(c.id(), c);
            }
        }
        for (Supplier<Collection<Entry>> provider : PROVIDERS) {
            try {
                Collection<Entry> supplied = provider.get();
                if (supplied == null) continue;
                for (Entry e : supplied) {
                    if (e != null) {
                        merged.putIfAbsent(e.id(), e);
                    }
                }
            } catch (RuntimeException ignored) {
                // Keep directory resilient against faulted external providers
            }
        }
        return List.copyOf(new ArrayList<>(merged.values()));
    }

    /** Returns the user-facing label for a coupler model ID (or the raw canonical ID for custom entries). */
    public static String displayNameOf(String rawId) {
        String canonical = WorkbenchModels.CouplerSpec.canonicalizeModelId(rawId);
        for (Entry e : listAll()) {
            if (e.id().equals(canonical)) {
                return e.displayName();
            }
        }
        return canonical;
    }

    /** Cycles to the next known coupler model ID in {@link #listAll()}. */
    public static String nextModelId(String currentId) {
        List<Entry> all = listAll();
        if (all.isEmpty()) return ID_KNUCKLE;
        String canonical = WorkbenchModels.CouplerSpec.canonicalizeModelId(currentId);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id().equals(canonical)) {
                return all.get((i + 1) % all.size()).id();
            }
        }
        return all.get(0).id();
    }
}
