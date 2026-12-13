package willow.train.hexie.creative;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.util.MiniJson;

/**
 * Pure-Java 17 creative catalog loader and resolver backed by {@link MiniJson} (zero Gson/MC).
 *
 * <p>Enforces the exact 6 retired/Simurail/phantom {@link #BANNED_ITEMS}, preserves
 * {@code when_mod_loaded} predicate filtering, exposes all 5 canonical HeXie creative tabs
 * (including empty {@code hexie:hexie_diet}), provides cross-tab duplicate-free tab resolution
 * with clean V3 bogey/builder extras, and exposes all 8 legacy carriage palette lookups.
 */
public final class CreativeCatalog {
    public static final String RESOURCE_PATH = "/data/hexie/creative_catalog.json";

    public static final BlockId TAB_MAIN_ID = BlockId.hexie("hexie_main");
    public static final BlockId TAB_EMU_ID = BlockId.hexie("hexie_emu");
    public static final BlockId TAB_NORMAL_SPEED_ID = BlockId.hexie("hexie_normalspeedpassagecarriagetab");
    public static final BlockId TAB_LOCOS_ID = BlockId.hexie("hexie_locos");
    public static final BlockId TAB_DIET_ID = BlockId.hexie("hexie_diet");

    public static final List<BlockId> CANONICAL_TAB_IDS = List.of(
            TAB_MAIN_ID,
            TAB_EMU_ID,
            TAB_NORMAL_SPEED_ID,
            TAB_LOCOS_ID,
            TAB_DIET_ID
    );

    public record CanonicalTab(
            BlockId id,
            String translationKey,
            BlockId iconItemId,
            boolean sectioned,
            boolean empty
    ) {
        public CanonicalTab {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(translationKey, "translationKey");
            Objects.requireNonNull(iconItemId, "iconItemId");
        }
    }

    public static final List<CanonicalTab> CANONICAL_TABS = List.of(
            new CanonicalTab(TAB_MAIN_ID, "item_group_main", BlockId.hexie("cr_logo"), true, false),
            new CanonicalTab(TAB_EMU_ID, "item_group_emu", BlockId.hexie("crh_logo"), true, false),
            new CanonicalTab(TAB_NORMAL_SPEED_ID, "item_group_normal_speed_passage_carriage", BlockId.hexie("series25_logos"), false, false),
            new CanonicalTab(TAB_LOCOS_ID, "item_locos", BlockId.hexie("loco_logos"), true, false),
            new CanonicalTab(TAB_DIET_ID, "item_group_diet", BlockId.hexie("ca_25t"), false, true)
    );

    /**
     * Retired / Simurail / phantom item IDs banned from all creative tabs, categories,
     * backgrounds, legacy palettes, and legacy creative lists.
     */
    public static final Set<BlockId> BANNED_ITEMS = Set.of(
            BlockId.hexie("fake_df11g_bogey"),
            BlockId.hexie("universal_coupler"),
            BlockId.hexie("crh2a_physical_head"),
            BlockId.hexie("crh2a_physical_head_floor"),
            BlockId.hexie("crh2a_physical_head_bogey")
    );

    private static final BlockId CATEGORY_UTILITY = BlockId.hexie("utility");
    private static final BlockId CATEGORY_LOCOS_SHARED = BlockId.hexie("locos_shared");
    private static final BlockId CATEGORY_EMU_CRH2A = BlockId.hexie("emu_crh2a");
    private static final BlockId ITEM_CRH2A_PHYSICAL_HEAD = BlockId.hexie("crh2a_physical_head");
    private static volatile boolean simurailCompatEnabled;

    public static void setSimurailCompatEnabled(boolean enabled) {
        simurailCompatEnabled = enabled;
    }

    public static boolean isSimurailCompatEnabled() {
        return simurailCompatEnabled;
    }

    private static final Map<BlockId, List<BlockId>> V3_SECTION_EXTRAS = Map.of(
            CATEGORY_UTILITY, List.of(
                    BlockId.hexie("carriage_assembly_bench"),
                    BlockId.hexie("mcintosh128k"),
                    BlockId.hexie("harmony_floppy"),
                    BlockId.hexie("harmony_magneto_optical_disc"),
                    BlockId.hexie("bogey_tool")
            ),
            CATEGORY_LOCOS_SHARED, List.of(
                    BlockId.hexie("qj_pot_carcass")
            )
    );

    private static final Map<String, String> LEGACY_PALETTE_ALIASES = Map.ofEntries(
            Map.entry("25b", "Carriage25B"),
            Map.entry("carriage25b", "Carriage25B"),
            Map.entry("25bgzk", "Carriage25BGZK"),
            Map.entry("carriage25bgzk", "Carriage25BGZK"),
            Map.entry("25g", "Carriage25G"),
            Map.entry("carriage25g", "Carriage25G"),
            Map.entry("25g_scale", "Carriage25GScale"),
            Map.entry("carriage25gscale", "Carriage25GScale"),
            Map.entry("25k", "Carriage25K"),
            Map.entry("carriage25k", "Carriage25K"),
            Map.entry("25t", "Carriage25T"),
            Map.entry("carriage25t", "Carriage25T"),
            Map.entry("25z", "Carriage25Z"),
            Map.entry("carriage25z", "Carriage25Z"),
            Map.entry("cr200j", "CarriageCR200j"),
            Map.entry("carriagecr200j", "CarriageCR200j"),
            Map.entry("marshalled_25", "Marshalled25Series"),
            Map.entry("marshalled25series", "Marshalled25Series")
    );

    public enum TabVisibility {
        PARENT_AND_SEARCH,
        PARENT_ONLY,
        SEARCH_ONLY
    }

    public record SectionRef(
            BlockId categoryId,
            BlockId bannerOverride,
            boolean clearBanner
    ) {
        public SectionRef {
            Objects.requireNonNull(categoryId, "categoryId");
        }
    }

    public record SubTabSpec(
            String id,
            String labelKey,
            BlockId iconItemId,
            BlockId iconTexture,
            List<SectionRef> sections
    ) {
        public SubTabSpec {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(labelKey, "labelKey");
            sections = sections == null ? List.of() : List.copyOf(sections);
        }
    }

    public record TabSpec(
            BlockId id,
            boolean hideTitle,
            boolean showSidebar,
            BlockId extraItemsCategory,
            String defaultSubTab,
            List<SectionRef> sections,
            List<SubTabSpec> subTabs,
            List<BlockId> extraCreativeCategories
    ) {
        public TabSpec {
            Objects.requireNonNull(id, "id");
            sections = sections == null ? List.of() : List.copyOf(sections);
            subTabs = subTabs == null ? List.of() : List.copyOf(subTabs);
            extraCreativeCategories = extraCreativeCategories == null ? List.of() : List.copyOf(extraCreativeCategories);
        }

        public boolean hasSubTabs() {
            return !this.subTabs.isEmpty();
        }
    }

    public record ItemEntry(
            BlockId itemId,
            int order,
            String whenModLoaded,
            TabVisibility visibility,
            ItemBackgroundSpec guiBackground
    ) {
        public ItemEntry {
            Objects.requireNonNull(itemId, "itemId");
            visibility = visibility == null ? TabVisibility.PARENT_AND_SEARCH : visibility;
        }
    }

    public record CategorySpec(
            BlockId id,
            BlockId bannerId,
            BlockId iconItemId,
            BlockId iconTexture,
            List<BlockId> includeCategories,
            List<BlockId> excludeCategories,
            List<ItemEntry> items
    ) {
        public CategorySpec {
            Objects.requireNonNull(id, "id");
            includeCategories = includeCategories == null ? List.of() : List.copyOf(includeCategories);
            excludeCategories = excludeCategories == null ? List.of() : List.copyOf(excludeCategories);
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    private record ResolvedTabs(
            Map<BlockId, List<ItemEntry>> itemsByTab,
            Map<BlockId, Map<BlockId, List<ItemEntry>>> sectionItemsByTab
    ) {}

    private final Map<BlockId, BannerSpec> banners;
    private final Map<BlockId, CategorySpec> categories;
    private final Map<BlockId, TabSpec> tabs;
    private final Map<BlockId, ItemBackgroundSpec> itemBackgrounds;
    private final Map<String, List<BlockId>> legacyPalettes;
    private final List<String> legacyCreativeNames;
    private final Predicate<String> modLoaded;
    private final ResolvedTabs resolvedWithExtras;
    private final ResolvedTabs resolvedWithoutExtras;

    private CreativeCatalog(
            Map<BlockId, BannerSpec> banners,
            Map<BlockId, CategorySpec> categories,
            Map<BlockId, TabSpec> tabs,
            Map<String, List<BlockId>> legacyPalettes,
            List<String> legacyCreativeNames,
            Predicate<String> modLoaded
    ) {
        this.banners = Collections.unmodifiableMap(new LinkedHashMap<>(banners));
        this.categories = Collections.unmodifiableMap(new LinkedHashMap<>(categories));
        this.tabs = Collections.unmodifiableMap(new LinkedHashMap<>(tabs));
        this.modLoaded = modLoaded;

        Map<BlockId, ItemBackgroundSpec> backgrounds = new LinkedHashMap<>();
        for (CategorySpec category : this.categories.values()) {
            for (ItemEntry entry : category.items()) {
                if (isBanned(entry.itemId()) || entry.guiBackground() == null
                        || !isModRequirementMet(entry.whenModLoaded())) {
                    continue;
                }
                ItemBackgroundSpec previous = backgrounds.putIfAbsent(entry.itemId(), entry.guiBackground());
                if (previous != null && !previous.equals(entry.guiBackground())) {
                    throw new IllegalStateException("Conflicting GUI backgrounds for " + entry.itemId());
                }
            }
        }
        this.itemBackgrounds = Map.copyOf(backgrounds);
        this.legacyPalettes = Collections.unmodifiableMap(new LinkedHashMap<>(legacyPalettes));
        this.legacyCreativeNames = List.copyOf(legacyCreativeNames);
        this.resolvedWithExtras = computeResolvedTabs(true);
        this.resolvedWithoutExtras = computeResolvedTabs(false);
    }

    /**
     * Parses a merged creative catalog JSON document using pure-Java {@link MiniJson}.
     */
    public static CreativeCatalog parse(String jsonText, Predicate<String> isModLoaded) {
        Objects.requireNonNull(jsonText, "jsonText");
        Predicate<String> modCheck = isModLoaded != null ? isModLoaded : modId -> false;
        MiniJson.Obj root;
        try {
            root = MiniJson.parseObject(jsonText);
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to parse creative catalog JSON: " + e.getMessage(), e);
        }

        Map<BlockId, BannerSpec> banners = new LinkedHashMap<>();
        MiniJson.Obj bannersObj = root.getObj("banners");
        if (bannersObj != null) {
            for (Map.Entry<String, MiniJson.Value> entry : bannersObj.entries().entrySet()) {
                BlockId id = parseBlockId(entry.getKey());
                banners.put(id, parseBanner(entry.getValue().asObj()));
            }
        }

        Map<BlockId, CategorySpec> categories = new LinkedHashMap<>();
        MiniJson.Obj categoriesObj = root.getObj("categories");
        if (categoriesObj != null) {
            for (Map.Entry<String, MiniJson.Value> entry : categoriesObj.entries().entrySet()) {
                BlockId id = parseBlockId(entry.getKey());
                categories.put(id, parseCategory(id, entry.getValue().asObj()));
            }
        }

        Map<BlockId, TabSpec> tabs = new LinkedHashMap<>();
        MiniJson.Arr tabsArr = root.getArr("tabs");
        if (tabsArr != null) {
            for (MiniJson.Value elem : tabsArr.items()) {
                TabSpec tab = parseTab(elem.asObj());
                tabs.put(tab.id(), tab);
            }
        }
        // Guarantee all 5 canonical HeXie tabs (including empty hexie_diet) when the HeXie tab set is loaded.
        if (tabs.containsKey(TAB_MAIN_ID) && !tabs.containsKey(TAB_DIET_ID)) {
            tabs.put(TAB_DIET_ID, new TabSpec(TAB_DIET_ID, false, false, null, null, List.of(), List.of(), List.of()));
        }

        Map<String, List<BlockId>> legacyPalettes = new LinkedHashMap<>();
        MiniJson.Obj palsObj = root.getObj("legacy_palettes");
        if (palsObj != null) {
            for (Map.Entry<String, MiniJson.Value> entry : palsObj.entries().entrySet()) {
                MiniJson.Arr arr = entry.getValue().asArr();
                List<BlockId> ids = new ArrayList<>(arr.size());
                for (MiniJson.Value itemEl : arr.items()) {
                    BlockId id = parseBlockId(itemEl.asString());
                    if (!isBanned(id)) {
                        ids.add(id);
                    }
                }
                legacyPalettes.put(entry.getKey(), List.copyOf(ids));
            }
        }

        List<String> creativeNames = new ArrayList<>();
        MiniJson.Arr namesArr = root.getArr("legacy_creative_names");
        if (namesArr != null) {
            for (MiniJson.Value el : namesArr.items()) {
                String name = el.asString();
                if (name == null || name.isEmpty()) {
                    continue;
                }
                BlockId asId = name.indexOf(':') >= 0 ? parseBlockId(name) : BlockId.hexie(name);
                if (!isBanned(asId)) {
                    creativeNames.add(name);
                }
            }
        }

        return new CreativeCatalog(banners, categories, tabs, legacyPalettes, creativeNames, modCheck);
    }

    public static CreativeCatalog parse(String jsonText) {
        return parse(jsonText, modId -> false);
    }

    /**
     * Loads and parses the merged {@value #RESOURCE_PATH} resource from the classpath.
     */
    public static CreativeCatalog loadFromClasspath(Predicate<String> isModLoaded) {
        try (InputStream stream = CreativeCatalog.class.getResourceAsStream(RESOURCE_PATH)) {
            if (stream == null) {
                throw new IllegalStateException("Missing merged creative catalog: " + RESOURCE_PATH);
            }
            String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return parse(json, isModLoaded);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read merged creative catalog: " + RESOURCE_PATH, e);
        }
    }

    public static boolean isBanned(BlockId itemId) {
        if (itemId == null) return false;
        if (simurailCompatEnabled && ITEM_CRH2A_PHYSICAL_HEAD.equals(itemId)) {
            return false;
        }
        return BANNED_ITEMS.contains(itemId);
    }

    /**
     * Clean V3 native builder/bogey extras for a section or tab ID — strictly zero banned items
     * and zero cross-tab duplicates.
     */
    public static List<BlockId> v3SectionExtras(BlockId categoryOrTabId) {
        if (categoryOrTabId == null) return List.of();
        if (simurailCompatEnabled && CATEGORY_EMU_CRH2A.equals(categoryOrTabId)) {
            return List.of(ITEM_CRH2A_PHYSICAL_HEAD);
        }
        return V3_SECTION_EXTRAS.getOrDefault(categoryOrTabId, List.of());
    }

    public Map<BlockId, BannerSpec> banners() {
        return this.banners;
    }

    public Map<BlockId, CategorySpec> categories() {
        return this.categories;
    }

    public Map<BlockId, TabSpec> tabs() {
        return this.tabs;
    }

    public Map<BlockId, ItemBackgroundSpec> itemBackgrounds() {
        return this.itemBackgrounds;
    }

    public Map<String, List<BlockId>> legacyPalettes() {
        return this.legacyPalettes;
    }

    public BannerSpec banner(BlockId id) {
        return id == null ? null : this.banners.get(id);
    }

    public CategorySpec category(BlockId id) {
        return id == null ? null : this.categories.get(id);
    }

    public TabSpec tab(BlockId id) {
        return id == null ? null : this.tabs.get(id);
    }

    /**
     * Slot background rarity rank for sorting creative utility items from highest to lowest rarity:
     * {@code 0 = gold (elite_new)}, {@code 1 = purple (purple_new)}, {@code 2 = blue (blue_new)},
     * {@code 3 = default gray (none)}.
     */
    public static int backgroundRarityRank(ItemBackgroundSpec background) {
        if (background == null || background.texture() == null) {
            return 3;
        }
        String path = background.texture().path().toLowerCase(Locale.ROOT);
        if (path.contains("elite")) {
            return 0;
        }
        if (path.contains("purple")) {
            return 1;
        }
        if (path.contains("blue")) {
            return 2;
        }
        return 3;
    }

    /** Item identity, rather than category or stack components, controls GUI decoration everywhere. */
    public ItemBackgroundSpec itemBackground(BlockId itemId) {
        if (itemId == null || isBanned(itemId)) {
            return null;
        }
        return this.itemBackgrounds.get(itemId);
    }

    public BannerSpec resolveBanner(SectionRef ref) {
        if (ref == null || ref.clearBanner()) {
            return null;
        }
        if (ref.bannerOverride() != null) {
            return banner(ref.bannerOverride());
        }
        CategorySpec cat = category(ref.categoryId());
        return cat == null ? null : banner(cat.bannerId());
    }

    public BlockId resolveIcon(BlockId categoryId) {
        CategorySpec cat = category(categoryId);
        if (cat == null) {
            return null;
        }
        if (cat.iconItemId() != null) {
            return cat.iconItemId();
        }
        List<ItemEntry> resolved = resolveCategoryItems(categoryId);
        return resolved.isEmpty() ? null : resolved.get(0).itemId();
    }

    public BlockId resolveIconTexture(BlockId categoryId) {
        CategorySpec cat = category(categoryId);
        return cat == null ? null : cat.iconTexture();
    }

    /**
     * Resolves all active {@link ItemEntry}s in a single category: own entries +
     * {@code include_categories} minus {@code exclude_categories}, deduplicated and filtered by
     * {@code when_mod_loaded} and {@link #BANNED_ITEMS}.
     */
    public List<ItemEntry> resolveCategoryItems(BlockId categoryId) {
        CategorySpec root = category(categoryId);
        if (root == null) {
            return List.of();
        }
        Set<BlockId> excluded = new LinkedHashSet<>();
        for (BlockId excId : root.excludeCategories()) {
            collectItemIds(excId, excluded, new LinkedHashSet<>());
        }

        Map<BlockId, ItemEntry> resolved = new LinkedHashMap<>();
        collectEntries(categoryId, resolved, new LinkedHashSet<>());
        for (BlockId exc : excluded) {
            resolved.remove(exc);
        }
        return List.copyOf(resolved.values());
    }

    /**
     * Resolves cross-tab deduplicated items for one section within a tab, including clean
     * {@link #v3SectionExtras(BlockId)} and stripping all {@link #BANNED_ITEMS}.
     */
    public List<ItemEntry> resolveTabSectionItems(BlockId tabId, BlockId categoryId) {
        return resolveTabSectionItems(tabId, categoryId, true);
    }

    public List<ItemEntry> resolveTabSectionItems(BlockId tabId, BlockId categoryId, boolean includeV3Extras) {
        if (tabId == null || categoryId == null) {
            return List.of();
        }
        ResolvedTabs state = includeV3Extras ? this.resolvedWithExtras : this.resolvedWithoutExtras;
        Map<BlockId, List<ItemEntry>> sections = state.sectionItemsByTab().get(tabId);
        return sections == null ? List.of() : sections.getOrDefault(categoryId, List.of());
    }

    /**
     * Resolves all cross-tab deduplicated items for a creative tab (including clean V3 extras).
     * Returns an empty list for {@link #TAB_DIET_ID}.
     */
    public List<ItemEntry> resolveTabItems(BlockId tabId) {
        return resolveTabItems(tabId, true);
    }

    public List<ItemEntry> resolveTabItems(BlockId tabId, boolean includeV3Extras) {
        if (tabId == null) {
            return List.of();
        }
        ResolvedTabs state = includeV3Extras ? this.resolvedWithExtras : this.resolvedWithoutExtras;
        return state.itemsByTab().getOrDefault(tabId, List.of());
    }

    /**
     * Returns cross-tab deduplicated items for every tab in canonical tab order (zero banned items,
     * zero cross-tab duplicates).
     */
    public Map<BlockId, List<ItemEntry>> resolveAllTabItems() {
        return resolveAllTabItems(true);
    }

    public Map<BlockId, List<ItemEntry>> resolveAllTabItems(boolean includeV3Extras) {
        ResolvedTabs state = includeV3Extras ? this.resolvedWithExtras : this.resolvedWithoutExtras;
        return state.itemsByTab();
    }

    /**
     * Generic sectioned layout builder over any slot item type {@code T}.
     */
    public <T> SectionedGridPlanner.PlannedGrid<T> buildLayout(
            List<SectionRef> sections,
            Function<BlockId, T> itemResolver,
            T emptySlot,
            Function<T, Object> dedupKey
    ) {
        Objects.requireNonNull(itemResolver, "itemResolver");
        if (sections == null || sections.isEmpty()) {
            return SectionedGridPlanner.PlannedGrid.empty();
        }
        List<SectionedGridPlanner.SectionInput<T>> inputs = new ArrayList<>(sections.size());
        for (SectionRef ref : sections) {
            BannerSpec banner = resolveBanner(ref);
            BlockId iconId = resolveIcon(ref.categoryId());
            BlockId iconTexture = resolveIconTexture(ref.categoryId());
            List<ItemEntry> entries = resolveCategoryItems(ref.categoryId());
            List<T> items = new ArrayList<>(entries.size());
            for (ItemEntry entry : entries) {
                T resolved = itemResolver.apply(entry.itemId());
                if (resolved != null && resolved != emptySlot) {
                    items.add(resolved);
                }
            }
            inputs.add(new SectionedGridPlanner.SectionInput<>(banner, iconId, iconTexture, items));
        }
        return SectionedGridPlanner.build(inputs, emptySlot, dedupKey);
    }

    /**
     * Builds a single continuous scrollable layout spanning all {@code subTabs}, with one sidebar
     * anchor per sub-tab pointing to its top row.
     */
    public <T> SectionedGridPlanner.PlannedGrid<T> buildContinuousSubTabLayout(
            List<SubTabSpec> subTabs,
            Function<BlockId, T> itemResolver,
            T emptySlot,
            Function<T, Object> dedupKey
    ) {
        Objects.requireNonNull(itemResolver, "itemResolver");
        if (subTabs == null || subTabs.isEmpty()) {
            return SectionedGridPlanner.PlannedGrid.empty();
        }
        List<SectionedGridPlanner.GroupInput<T>> groups = new ArrayList<>(subTabs.size());
        for (SubTabSpec sub : subTabs) {
            List<SectionedGridPlanner.SectionInput<T>> inputs = new ArrayList<>(sub.sections().size());
            for (SectionRef ref : sub.sections()) {
                BannerSpec banner = resolveBanner(ref);
                BlockId iconId = resolveIcon(ref.categoryId());
                BlockId iconTexture = resolveIconTexture(ref.categoryId());
                List<ItemEntry> entries = resolveCategoryItems(ref.categoryId());
                List<T> items = new ArrayList<>(entries.size());
                for (ItemEntry entry : entries) {
                    T resolved = itemResolver.apply(entry.itemId());
                    if (resolved != null && resolved != emptySlot) {
                        items.add(resolved);
                    }
                }
                inputs.add(new SectionedGridPlanner.SectionInput<>(banner, iconId, iconTexture, items));
            }
            groups.add(new SectionedGridPlanner.GroupInput<>(
                    sub.labelKey(), sub.iconItemId(), sub.iconTexture(), inputs));
        }
        return SectionedGridPlanner.buildContinuousGroups(groups, emptySlot, dedupKey);
    }

    /**
     * Looks up a legacy carriage picker palette by canonical catalog name (e.g. {@code "Carriage25B"})
     * or short alias (e.g. {@code "25b"}, {@code "25bgzk"}, {@code "marshalled_25"}, {@code "cr200j"}).
     */
    public List<BlockId> legacyPalette(String name) {
        if (name == null || name.isEmpty()) {
            return List.of();
        }
        List<BlockId> exact = this.legacyPalettes.get(name);
        if (exact != null) {
            return exact;
        }
        String normalized = name.toLowerCase(Locale.ROOT);
        String canonical = LEGACY_PALETTE_ALIASES.get(normalized);
        if (canonical != null) {
            List<BlockId> aliased = this.legacyPalettes.get(canonical);
            if (aliased != null) {
                return aliased;
            }
        }
        for (Map.Entry<String, List<BlockId>> entry : this.legacyPalettes.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return List.of();
    }

    /** Legacy picker wrapper for original {@code ui/flow/Carriage25B}. */
    public List<BlockId> carriage25B() {
        return legacyPalette("Carriage25B");
    }

    /** Legacy picker wrapper for original {@code ui/flow/Carriage25BGZK}. */
    public List<BlockId> carriage25BGZK() {
        return legacyPalette("Carriage25BGZK");
    }

    /** Legacy picker wrapper for original {@code ui/flow/Carriage25G}. */
    public List<BlockId> carriage25G() {
        return legacyPalette("Carriage25G");
    }

    /** Legacy picker wrapper for original {@code ui/flow/Carriage25K}. */
    public List<BlockId> carriage25K() {
        return legacyPalette("Carriage25K");
    }

    /** Legacy picker wrapper for original {@code ui/flow/Carriage25T}. */
    public List<BlockId> carriage25T() {
        return legacyPalette("Carriage25T");
    }

    /** Legacy picker wrapper for original {@code ui/flow/Carriage25Z}. */
    public List<BlockId> carriage25Z() {
        return legacyPalette("Carriage25Z");
    }

    /** Legacy picker wrapper for original {@code ui/flow/CarriageCR200j}. */
    public List<BlockId> carriageCR200j() {
        return legacyPalette("CarriageCR200j");
    }

    /** Legacy picker wrapper for original {@code ui/flow/Marshalled25Series}. */
    public List<BlockId> marshalled25Series() {
        return legacyPalette("Marshalled25Series");
    }

    /** Immutable list of legacy normal-speed carriage creative item names with banned items stripped. */
    public List<String> legacyCreativeNames() {
        return this.legacyCreativeNames;
    }

    private ResolvedTabs computeResolvedTabs(boolean includeV3Extras) {
        // Claim specialized tabs before hexie_main so pack-specific items stay in their pack tab
        // without creating cross-tab duplicates in hexie_main.
        List<TabSpec> claimOrder = new ArrayList<>(this.tabs.size());
        TabSpec mainTab = null;
        for (TabSpec tab : this.tabs.values()) {
            if (TAB_MAIN_ID.equals(tab.id())) {
                mainTab = tab;
            } else {
                claimOrder.add(tab);
            }
        }
        if (mainTab != null) {
            claimOrder.add(mainTab);
        }

        Set<BlockId> claimedAcrossTabs = new LinkedHashSet<>();
        Map<BlockId, List<ItemEntry>> rawItemsByTab = new LinkedHashMap<>();
        Map<BlockId, Map<BlockId, List<ItemEntry>>> rawSectionsByTab = new LinkedHashMap<>();

        for (TabSpec tab : claimOrder) {
            BlockId tabId = tab.id();
            List<ItemEntry> tabList = new ArrayList<>();
            Map<BlockId, List<ItemEntry>> secMap = new LinkedHashMap<>();

            if (!tab.sections().isEmpty()) {
                for (SectionRef ref : tab.sections()) {
                    BlockId catId = ref.categoryId();
                    List<ItemEntry> secList = new ArrayList<>();
                    List<BlockId> extras = includeV3Extras ? v3SectionExtras(catId) : List.of();
                    if (CATEGORY_UTILITY.equals(catId)) {
                        // Utility section preserves items explicitly declared in hexie:utility (such as
                        // KLD29/KLD40 AC stickers also listed in carriage_25g_scale), deduplicates within
                        // the section, and stably sorts by slot background rarity: Gold -> Purple -> Blue -> Gray.
                        Set<BlockId> claimedInUtility = new LinkedHashSet<>();
                        for (ItemEntry entry : resolveCategoryItems(catId)) {
                            if (!isBanned(entry.itemId()) && claimedInUtility.add(entry.itemId())) {
                                claimedAcrossTabs.add(entry.itemId());
                                secList.add(entry);
                            }
                        }
                        for (BlockId id : extras) {
                            if (!isBanned(id) && claimedInUtility.add(id)) {
                                claimedAcrossTabs.add(id);
                                secList.add(new ItemEntry(id, Integer.MAX_VALUE, null,
                                        TabVisibility.PARENT_AND_SEARCH, itemBackground(id)));
                            }
                        }
                        secList.sort(Comparator.comparingInt(e -> backgroundRarityRank(
                                e.guiBackground() != null ? e.guiBackground() : itemBackground(e.itemId()))));
                        tabList.addAll(secList);
                    } else {
                        appendCategoryEntries(catId, claimedAcrossTabs, secList, tabList);
                        appendExtraEntries(extras, claimedAcrossTabs, secList, tabList);
                    }
                    secMap.put(catId, List.copyOf(secList));
                }
            } else if (tab.hasSubTabs() || (TAB_NORMAL_SPEED_ID.equals(tabId) && !this.legacyCreativeNames.isEmpty())) {
                Set<BlockId> declaredIds = new LinkedHashSet<>();
                Map<BlockId, ItemEntry> activeById = new LinkedHashMap<>();
                for (SubTabSpec sub : tab.subTabs()) {
                    for (SectionRef ref : sub.sections()) {
                        collectItemIds(ref.categoryId(), declaredIds, new LinkedHashSet<>());
                        for (ItemEntry entry : resolveCategoryItems(ref.categoryId())) {
                            activeById.putIfAbsent(entry.itemId(), entry);
                        }
                    }
                }
                for (BlockId extraCatId : tab.extraCreativeCategories()) {
                    collectItemIds(extraCatId, declaredIds, new LinkedHashSet<>());
                    for (ItemEntry entry : resolveCategoryItems(extraCatId)) {
                        activeById.putIfAbsent(entry.itemId(), entry);
                    }
                }

                if (TAB_NORMAL_SPEED_ID.equals(tabId) && !this.legacyCreativeNames.isEmpty()) {
                    for (String name : this.legacyCreativeNames) {
                        BlockId id = name.indexOf(':') >= 0 ? parseBlockId(name) : BlockId.hexie(name);
                        if (isBanned(id)) {
                            continue;
                        }
                        if (declaredIds.contains(id) && !activeById.containsKey(id)) {
                            continue;
                        }
                        if (claimedAcrossTabs.add(id)) {
                            ItemEntry entry = activeById.get(id);
                            if (entry == null) {
                                entry = new ItemEntry(id, tabList.size(), null, TabVisibility.PARENT_AND_SEARCH, itemBackground(id));
                            }
                            tabList.add(entry);
                        }
                    }
                }

                for (ItemEntry entry : activeById.values()) {
                    if (!isBanned(entry.itemId()) && claimedAcrossTabs.add(entry.itemId())) {
                        tabList.add(entry);
                    }
                }

                if (includeV3Extras) {
                    appendExtraEntries(v3SectionExtras(tabId), claimedAcrossTabs, null, tabList);
                }
            }

            rawItemsByTab.put(tabId, List.copyOf(tabList));
            rawSectionsByTab.put(tabId, Collections.unmodifiableMap(secMap));
        }

        // Preserve declared/canonical tab ordering in public views.
        Map<BlockId, List<ItemEntry>> orderedItems = new LinkedHashMap<>();
        Map<BlockId, Map<BlockId, List<ItemEntry>>> orderedSections = new LinkedHashMap<>();
        for (BlockId tabId : this.tabs.keySet()) {
            orderedItems.put(tabId, rawItemsByTab.getOrDefault(tabId, List.of()));
            orderedSections.put(tabId, rawSectionsByTab.getOrDefault(tabId, Map.of()));
        }
        return new ResolvedTabs(
                Collections.unmodifiableMap(orderedItems),
                Collections.unmodifiableMap(orderedSections)
        );
    }

    private void appendCategoryEntries(
            BlockId categoryId,
            Set<BlockId> claimedAcrossTabs,
            List<ItemEntry> sectionOut,
            List<ItemEntry> tabOut
    ) {
        for (ItemEntry entry : resolveCategoryItems(categoryId)) {
            if (!isBanned(entry.itemId()) && claimedAcrossTabs.add(entry.itemId())) {
                if (sectionOut != null) {
                    sectionOut.add(entry);
                }
                tabOut.add(entry);
            }
        }
    }

    private void appendExtraEntries(
            List<BlockId> extraIds,
            Set<BlockId> claimedAcrossTabs,
            List<ItemEntry> sectionOut,
            List<ItemEntry> tabOut
    ) {
        for (BlockId id : extraIds) {
            if (isBanned(id) || !claimedAcrossTabs.add(id)) {
                continue;
            }
            ItemEntry entry = new ItemEntry(id, tabOut.size(), null, TabVisibility.PARENT_AND_SEARCH, itemBackground(id));
            if (sectionOut != null) {
                sectionOut.add(entry);
            }
            tabOut.add(entry);
        }
    }

    private void collectEntries(
            BlockId categoryId,
            Map<BlockId, ItemEntry> out,
            Set<BlockId> visited
    ) {
        if (!visited.add(categoryId)) {
            return;
        }
        CategorySpec spec = category(categoryId);
        if (spec == null) {
            return;
        }
        for (ItemEntry entry : spec.items()) {
            if (!isBanned(entry.itemId()) && isModRequirementMet(entry.whenModLoaded())) {
                out.putIfAbsent(entry.itemId(), entry);
            }
        }
        for (BlockId includeId : spec.includeCategories()) {
            collectEntries(includeId, out, visited);
        }
    }

    private void collectItemIds(
            BlockId categoryId,
            Set<BlockId> out,
            Set<BlockId> visited
    ) {
        if (!visited.add(categoryId)) {
            return;
        }
        CategorySpec spec = category(categoryId);
        if (spec == null) {
            return;
        }
        for (ItemEntry entry : spec.items()) {
            out.add(entry.itemId());
        }
        for (BlockId includeId : spec.includeCategories()) {
            collectItemIds(includeId, out, visited);
        }
    }

    private boolean isModRequirementMet(String modId) {
        if (modId == null || modId.isEmpty()) {
            return true;
        }
        return this.modLoaded.test(modId);
    }

    private static BannerSpec parseBanner(MiniJson.Obj obj) {
        String titleKey = requireString(obj, "title");
        BlockId texture = parseBlockId(requireString(obj, "texture"));
        int overlayColor = parseColor(obj, "overlay_color", BannerSpec.DEFAULT_OVERLAY_COLOR);
        int textColor = parseColor(obj, "text_color", BannerSpec.DEFAULT_TEXT_COLOR);
        int borderColor = parseColor(obj, "border_color", BannerSpec.DEFAULT_BORDER_COLOR);

        String mode = obj.getString("mode", "static");
        List<BannerSpec.ParallaxLayer> layers = new ArrayList<>();
        if ("parallax".equals(mode)) {
            MiniJson.Arr layersArr = obj.getArr("layers");
            if (layersArr != null) {
                for (MiniJson.Value layerEl : layersArr.items()) {
                    MiniJson.Obj lo = layerEl.asObj();
                    BlockId tex = parseBlockId(requireString(lo, "texture"));
                    int tw = lo.getInt("width", BannerSpec.INNER_WIDTH);
                    int th = lo.getInt("height", BannerSpec.INNER_HEIGHT);
                    float speed = lo.getFloat("speed", 0.0F);
                    float scroll = lo.getFloat("scroll_parallax", 0.0F);
                    layers.add(new BannerSpec.ParallaxLayer(tex, tw, th, speed, scroll));
                }
            }
        }

        BannerSpec.ItemShowcase showcase = BannerSpec.ItemShowcase.DISABLED;
        MiniJson.Obj sc = obj.getObj("item_showcase");
        if (sc != null) {
            boolean enabled = sc.getBoolean("enabled", false);
            if (enabled) {
                boolean randomize = sc.getBoolean("randomize", true);
                float speed = sc.getFloat("speed", 24.0F);
                float scroll = sc.getFloat("scroll_parallax", 30.0F);
                int pitch = sc.getInt("pitch", 24);
                float scale = sc.getFloat("scale", 0.875F);
                showcase = new BannerSpec.ItemShowcase(true, randomize, speed, scroll, pitch, scale);
            }
        }

        return new BannerSpec(titleKey, texture, overlayColor, textColor, borderColor, layers, showcase);
    }

    private static CategorySpec parseCategory(BlockId id, MiniJson.Obj obj) {
        BlockId bannerId = parseOptionalBlockId(obj, "banner");
        BlockId iconId = parseOptionalBlockId(obj, "icon");
        BlockId iconTexture = parseOptionalBlockId(obj, "icon_texture");
        List<BlockId> includes = parseBlockIdList(obj, "include_categories");
        List<BlockId> excludes = parseBlockIdList(obj, "exclude_categories");
        List<ItemEntry> items = new ArrayList<>();
        MiniJson.Arr itemsArr = obj.getArr("items");
        if (itemsArr != null) {
            for (MiniJson.Value el : itemsArr.items()) {
                MiniJson.Obj io = el.asObj();
                BlockId itemId = parseBlockId(requireString(io, "item"));
                if (isBanned(itemId)) {
                    continue;
                }
                int order = io.getInt("order", 0);
                String modReq = parseOptionalNonEmptyString(io, "when_mod_loaded");
                TabVisibility vis = parseVisibility(io);
                ItemBackgroundSpec background = null;
                MiniJson.Obj bg = io.getObj("gui_background");
                if (bg != null) {
                    background = new ItemBackgroundSpec(
                            parseBlockId(requireString(bg, "texture")),
                            bg.getInt("frames", 0),
                            bg.getInt("frame_time", 0)
                    );
                }
                items.add(new ItemEntry(itemId, order, modReq, vis, background));
            }
        }
        return new CategorySpec(id, bannerId, iconId, iconTexture, includes, excludes, List.copyOf(items));
    }

    private static TabSpec parseTab(MiniJson.Obj obj) {
        BlockId id = parseBlockId(requireString(obj, "id"));
        boolean hideTitle = obj.getBoolean("hide_title", false);
        boolean showSidebar = obj.getBoolean("show_sidebar", true);
        BlockId extraCat = parseOptionalBlockId(obj, "extra_items_category");
        String defaultSub = parseOptionalNonEmptyString(obj, "default_sub_tab");
        List<SectionRef> sections = parseSectionRefs(obj, "sections");
        List<BlockId> extraCreative = parseBlockIdList(obj, "extra_creative_categories");
        List<SubTabSpec> subTabs = new ArrayList<>();
        MiniJson.Arr subArr = obj.getArr("sub_tabs");
        if (subArr != null) {
            for (MiniJson.Value el : subArr.items()) {
                MiniJson.Obj so = el.asObj();
                String subId = requireString(so, "id");
                String labelKey = requireString(so, "label");
                BlockId icon = parseOptionalBlockId(so, "icon");
                BlockId iconTexture = parseOptionalBlockId(so, "icon_texture");
                List<SectionRef> subSections = parseSectionRefs(so, "sections");
                subTabs.add(new SubTabSpec(subId, labelKey, icon, iconTexture, subSections));
            }
        }
        return new TabSpec(id, hideTitle, showSidebar, extraCat, defaultSub, sections, List.copyOf(subTabs), extraCreative);
    }

    private static List<SectionRef> parseSectionRefs(MiniJson.Obj obj, String field) {
        MiniJson.Arr arr = obj.getArr(field);
        if (arr == null) {
            return List.of();
        }
        List<SectionRef> out = new ArrayList<>(arr.size());
        for (MiniJson.Value el : arr.items()) {
            MiniJson.Obj so = el.asObj();
            BlockId catId = parseBlockId(requireString(so, "category"));
            boolean hasBannerField = so.has("banner");
            MiniJson.Value bannerVal = so.get("banner");
            boolean clearBanner = hasBannerField && (bannerVal == null || bannerVal.isNull());
            BlockId override = (hasBannerField && !clearBanner)
                    ? parseBlockId(bannerVal.asString())
                    : null;
            out.add(new SectionRef(catId, override, clearBanner));
        }
        return List.copyOf(out);
    }

    private static TabVisibility parseVisibility(MiniJson.Obj obj) {
        String raw = parseOptionalNonEmptyString(obj, "visibility");
        if (raw == null) {
            return TabVisibility.PARENT_AND_SEARCH;
        }
        return switch (raw) {
            case "parent_only" -> TabVisibility.PARENT_ONLY;
            case "search_only" -> TabVisibility.SEARCH_ONLY;
            default -> TabVisibility.PARENT_AND_SEARCH;
        };
    }

    private static String requireString(MiniJson.Obj obj, String field) {
        String value = obj.getString(field, null);
        if (value == null) {
            throw new IllegalArgumentException("Missing required string field '" + field + "'");
        }
        return value;
    }

    private static String parseOptionalNonEmptyString(MiniJson.Obj obj, String field) {
        String raw = obj.getString(field, null);
        return (raw == null || raw.isEmpty()) ? null : raw;
    }

    private static BlockId parseOptionalBlockId(MiniJson.Obj obj, String field) {
        String raw = parseOptionalNonEmptyString(obj, field);
        return raw == null ? null : parseBlockId(raw);
    }

    private static List<BlockId> parseBlockIdList(MiniJson.Obj obj, String field) {
        MiniJson.Arr arr = obj.getArr(field);
        if (arr == null) {
            return List.of();
        }
        List<BlockId> out = new ArrayList<>(arr.size());
        for (MiniJson.Value el : arr.items()) {
            out.add(parseBlockId(el.asString()));
        }
        return List.copyOf(out);
    }

    private static BlockId parseBlockId(String raw) {
        Objects.requireNonNull(raw, "raw");
        if (raw.indexOf(':') < 0) {
            return new BlockId("minecraft", raw);
        }
        return BlockId.parse(raw);
    }

    private static int parseColor(MiniJson.Obj obj, String field, int fallback) {
        MiniJson.Value el = obj.get(field);
        if (el == null || el.isNull()) {
            return fallback;
        }
        if (el instanceof MiniJson.Num num) {
            return (int) (long) num.value();
        }
        String hex = el.asString().trim();
        if (hex.startsWith("#")) {
            hex = hex.substring(1);
        } else if (hex.startsWith("0x") || hex.startsWith("0X")) {
            hex = hex.substring(2);
        }
        if (hex.length() == 6) {
            return (int) (0xFF000000L | Long.parseLong(hex, 16));
        }
        if (hex.length() == 8) {
            return (int) Long.parseLong(hex, 16);
        }
        return fallback;
    }
}
