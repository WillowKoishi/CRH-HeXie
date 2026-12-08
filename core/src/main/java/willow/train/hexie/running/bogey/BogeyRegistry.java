package willow.train.hexie.running.bogey;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.text.TextSpec;

/**
 * Pure-Java bogey catalog and selection registry (API-5).
 * Replaces Create's {@code AllBogeyStyles} lock-in with deterministic server/client ordering
 * and native {@code bogey.hexie.*} / {@code gui.hexie.bogey_selection.*} localization keys.
 */
public final class BogeyRegistry {
    public static final String BUILTIN_ENTRY_LANG_PREFIX = "bogey.hexie.";
    public static final String CATEGORY_LANG_PREFIX = "gui.hexie.bogey_selection.category.";
    public static final String KEY_ROOT_HEXIE_CATEGORY = "gui.hexie.bogey_selection.category.hexie";
    public static final String KEY_ADDON_CATEGORY = "gui.hexie.bogey_selection.addon";
    public static final String KEY_GAUGE_STANDARD = "gui.hexie.bogey_selection.gauge.standard";

    public static final String CATEGORY_PASSENGER = "passenger";
    public static final String CATEGORY_LOCO = "loco";
    public static final String CATEGORY_STEAM = "steam";
    public static final String CATEGORY_EMU = "emu";
    public static final String CATEGORY_ADDON = "addon";

    /** Exact 5 bogey selection categories matching {@code BogeySelectionCatalog}. */
    public static final List<String> CATEGORIES = List.of(
            CATEGORY_PASSENGER, CATEGORY_LOCO, CATEGORY_STEAM, CATEGORY_EMU, CATEGORY_ADDON);

    private final Map<BlockId, BogeyType> byId = new LinkedHashMap<>();
    private final Map<BlockId, BlockId> byBlockId = new LinkedHashMap<>();
    private boolean frozen;

    /** Native category label using {@code gui.hexie.bogey_selection.category.<category>} (or {@code .addon}). */
    public static TextSpec categoryDisplayName(String category) {
        Objects.requireNonNull(category, "category");
        return TextSpec.translatable(CATEGORY_ADDON.equals(category)
                ? KEY_ADDON_CATEGORY
                : CATEGORY_LANG_PREFIX + category);
    }

    /** Native entry display name for a built-in bogey ID ({@code bogey.hexie.<path>}). */
    public static TextSpec builtinDisplayName(BuiltinBogeyModel builtin) {
        Objects.requireNonNull(builtin, "builtin");
        return TextSpec.translatable(BUILTIN_ENTRY_LANG_PREFIX + builtin.id().path());
    }

    public synchronized BogeyType register(BogeyType type) {
        Objects.requireNonNull(type, "type");
        if (frozen) throw new IllegalStateException("Register bogeys during startup before registry freeze");
        if (byId.containsKey(type.id())) throw new IllegalArgumentException("Bogey already registered: " + type.id());
        if (byBlockId.containsKey(type.blockId())) {
            throw new IllegalArgumentException("Bogey block already registered: " + type.blockId());
        }
        byId.put(type.id(), type);
        byBlockId.put(type.blockId(), type.id());
        return type;
    }

    /** Registers all 16 built-in HeXie bogey profiles cleanly without Create or Simurail dependencies. */
    public synchronized void registerBuiltins() {
        for (BuiltinBogeyModel builtin : BuiltinBogeyModel.values()) {
            if (byId.containsKey(builtin.id())) continue;
            var profile = builtin.profile();
            var model = new BogeyModel(builtin.id(), profile.geometry(), profile.operating(),
                    new Point3(0.0, 0.0, 0.0),
                    profile.mountType(), profile.lateralLimit(), 1.5 - BogeyTuning.RAIL_SURFACE_HEIGHT);
            String blockPath = builtin == BuiltinBogeyModel.CW2
                    ? "hx_standard_bogey"
                    : (builtin.id().path() + "_bogey");
            var type = new BogeyType(builtin.id(), BlockId.hexie(blockPath),
                    builtin.category(),
                    builtinDisplayName(builtin),
                    builtin.style(), builtin.size(), model, Set.of());
            register(type);
        }
    }

    public synchronized void freeze() {
        frozen = true;
    }

    public synchronized boolean isFrozen() {
        return frozen;
    }

    public synchronized Optional<BogeyType> find(BlockId id) {
        return id == null ? Optional.empty() : Optional.ofNullable(byId.get(id));
    }

    public synchronized Optional<BogeyType> findByBlockId(BlockId blockId) {
        if (blockId == null) return Optional.empty();
        BlockId bogeyId = byBlockId.get(blockId);
        return bogeyId == null ? Optional.empty() : Optional.ofNullable(byId.get(bogeyId));
    }

    public synchronized boolean isBogeyBlock(BlockId blockId) {
        return blockId != null && byBlockId.containsKey(blockId);
    }

    public synchronized Optional<BogeyType> findByStyleAndSize(BlockId style, BlockId size) {
        BlockId normalized = BogeyStyleMigration.normalizeStyle(style, size);
        for (BogeyType type : byId.values()) {
            if (type.styleId().equals(normalized) && type.sizeId().equals(size)) return Optional.of(type);
        }
        return Optional.empty();
    }

    /**
     * Deterministic selection catalog: the 16 built-ins in exact {@link BuiltinBogeyModel} declaration
     * order, followed by any additional non-addon entries sorted by ID, followed by {@code "addon"}
     * entries sorted by ID. Ordering is identical on client and server regardless of registration order.
     */
    public synchronized List<BogeyType> selectionCatalog() {
        List<BogeyType> ordered = new ArrayList<>(byId.size());
        Set<BlockId> emitted = new HashSet<>(byId.size());

        for (BuiltinBogeyModel builtin : BuiltinBogeyModel.values()) {
            BogeyType type = byId.get(builtin.id());
            if (type != null) {
                ordered.add(type);
                emitted.add(type.id());
            }
        }

        List<BogeyType> extraBuiltins = new ArrayList<>();
        List<BogeyType> addons = new ArrayList<>();
        for (BogeyType type : byId.values()) {
            if (emitted.contains(type.id())) continue;
            if (CATEGORY_ADDON.equals(type.category())) addons.add(type);
            else extraBuiltins.add(type);
        }
        Comparator<BogeyType> byIdString = Comparator.comparing(t -> t.id().toString());
        extraBuiltins.sort(byIdString);
        addons.sort(byIdString);
        ordered.addAll(extraBuiltins);
        ordered.addAll(addons);
        return List.copyOf(ordered);
    }
}
