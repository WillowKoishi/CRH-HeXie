package willow.train.hexie.core.creative;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;

/**
 * Common-safe loader for the Gradle-merged four-module creative catalog
 * ({@code /data/hexie/creative_catalog.json}: index, banners, item categories, item IDs).
 */
public final class CreativeCatalog {
    private static final String RESOURCE_PATH = "/data/hexie/creative_catalog.json";
    private static volatile CreativeCatalog INSTANCE;

    public record SectionRef(
            ResourceLocation categoryId,
            @Nullable ResourceLocation bannerOverride,
            boolean clearBanner
    ) {}

    public record SubTabSpec(
            String id,
            String labelKey,
            @Nullable ResourceLocation iconItemId,
            @Nullable ResourceLocation iconTexture,
            List<SectionRef> sections
    ) {}

    public record TabSpec(
            ResourceLocation id,
            boolean hideTitle,
            boolean showSidebar,
            @Nullable ResourceLocation extraItemsCategory,
            @Nullable ResourceLocation createRegistrateCategory,
            @Nullable String defaultSubTab,
            List<SectionRef> sections,
            List<SubTabSpec> subTabs,
            List<ResourceLocation> extraCreativeCategories
    ) {
        public boolean hasSubTabs() {
            return !this.subTabs.isEmpty();
        }
    }

    public record ItemEntry(
            ResourceLocation itemId,
            int order,
            @Nullable String whenModLoaded,
            CreativeModeTab.TabVisibility visibility,
            @Nullable ItemBackground guiBackground
    ) {}

    public record CategorySpec(
            ResourceLocation id,
            @Nullable ResourceLocation bannerId,
            @Nullable ResourceLocation iconItemId,
            @Nullable ResourceLocation iconTexture,
            List<ResourceLocation> includeCategories,
            List<ResourceLocation> excludeCategories,
            List<ItemEntry> items
    ) {}

    private final Map<ResourceLocation, BannerSection> banners;
    private final Map<ResourceLocation, CategorySpec> categories;
    private final Map<ResourceLocation, TabSpec> tabs;
    private final Map<ResourceLocation, ItemBackground> itemBackgrounds;
    private final Map<String, List<ResourceLocation>> legacyPalettes;
    private final String[] legacyCreativeNames;

    private CreativeCatalog(
            Map<ResourceLocation, BannerSection> banners,
            Map<ResourceLocation, CategorySpec> categories,
            Map<ResourceLocation, TabSpec> tabs,
            Map<String, List<ResourceLocation>> legacyPalettes,
            String[] legacyCreativeNames
    ) {
        this.banners = Collections.unmodifiableMap(banners);
        this.categories = Collections.unmodifiableMap(categories);
        this.tabs = Collections.unmodifiableMap(tabs);
        Map<ResourceLocation, ItemBackground> backgrounds = new LinkedHashMap<>();
        for (CategorySpec category : categories.values()) {
            for (ItemEntry entry : category.items()) {
                if (entry.guiBackground() == null || !isModRequirementMet(entry.whenModLoaded())) {
                    continue;
                }
                ItemBackground previous = backgrounds.putIfAbsent(entry.itemId(), entry.guiBackground());
                if (previous != null && !previous.equals(entry.guiBackground())) {
                    throw new IllegalStateException("Conflicting GUI backgrounds for " + entry.itemId());
                }
            }
        }
        this.itemBackgrounds = Map.copyOf(backgrounds);
        this.legacyPalettes = Collections.unmodifiableMap(legacyPalettes);
        this.legacyCreativeNames = legacyCreativeNames;
    }

    public static CreativeCatalog get() {
        CreativeCatalog current = INSTANCE;
        if (current == null) {
            synchronized (CreativeCatalog.class) {
                current = INSTANCE;
                if (current == null) {
                    current = load();
                    INSTANCE = current;
                }
            }
        }
        return current;
    }

    @Nullable
    public BannerSection banner(@Nullable ResourceLocation id) {
        return id == null ? null : this.banners.get(id);
    }

    @Nullable
    public CategorySpec category(@Nullable ResourceLocation id) {
        return id == null ? null : this.categories.get(id);
    }

    @Nullable
    public TabSpec tab(@Nullable ResourceLocation id) {
        return id == null ? null : this.tabs.get(id);
    }

    /** Item identity, rather than category or stack components, controls GUI decoration everywhere. */
    @Nullable
    public ItemBackground itemBackground(ItemStack stack) {
        return stack.isEmpty() ? null : this.itemBackgrounds.get(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    @Nullable
    public BannerSection resolveBanner(SectionRef ref) {
        if (ref.clearBanner()) {
            return null;
        }
        if (ref.bannerOverride() != null) {
            return banner(ref.bannerOverride());
        }
        CategorySpec cat = category(ref.categoryId());
        return cat == null ? null : banner(cat.bannerId());
    }

    @Nullable
    public ResourceLocation resolveIcon(ResourceLocation categoryId) {
        CategorySpec cat = category(categoryId);
        if (cat == null) {
            return null;
        }
        if (cat.iconItemId() != null) {
            return cat.iconItemId();
        }
        List<ItemEntry> resolved = resolveCategoryItems(categoryId);
        return resolved.isEmpty() ? null : resolved.getFirst().itemId();
    }

    @Nullable
    public ResourceLocation resolveIconTexture(ResourceLocation categoryId) {
        CategorySpec cat = category(categoryId);
        return cat == null ? null : cat.iconTexture();
    }

    /**
     * Resolves all active {@link ItemEntry}s in a category: own entries + {@code include_categories}
     * minus {@code exclude_categories}, deduplicated and filtered by {@code when_mod_loaded}.
     */
    public List<ItemEntry> resolveCategoryItems(ResourceLocation categoryId) {
        CategorySpec root = category(categoryId);
        if (root == null) {
            return List.of();
        }
        Set<ResourceLocation> excluded = new LinkedHashSet<>();
        for (ResourceLocation excId : root.excludeCategories()) {
            collectItemIds(excId, excluded, new LinkedHashSet<>());
        }

        Map<ResourceLocation, ItemEntry> resolved = new LinkedHashMap<>();
        collectEntries(categoryId, resolved, new LinkedHashSet<>());
        for (ResourceLocation exc : excluded) {
            resolved.remove(exc);
        }
        return List.copyOf(resolved.values());
    }

    public List<ItemStack> resolveCategoryStacks(ResourceLocation categoryId) {
        List<ItemEntry> entries = resolveCategoryItems(categoryId);
        List<ItemStack> stacks = new ArrayList<>(entries.size());
        for (ItemEntry entry : entries) {
            ItemStack stack = stackFor(entry.itemId());
            if (!stack.isEmpty()) {
                stacks.add(stack);
            }
        }
        return stacks;
    }

    public SectionedGridLayout buildLayout(List<SectionRef> sections) {
        List<SectionedGridLayout.SectionInput> inputs = new ArrayList<>(sections.size());
        for (SectionRef ref : sections) {
            BannerSection banner = resolveBanner(ref);
            ResourceLocation iconId = resolveIcon(ref.categoryId());
            ResourceLocation iconTexture = resolveIconTexture(ref.categoryId());
            List<ItemStack> stacks = resolveCategoryStacks(ref.categoryId());
            inputs.add(new SectionedGridLayout.SectionInput(banner, iconId, iconTexture, stacks));
        }
        return SectionedGridLayout.build(inputs);
    }

    /**
     * Builds a single continuous scrollable layout spanning all {@code subTabs}, with one sidebar
     * anchor per sub-tab pointing to its top banner row.
     */
    public SectionedGridLayout buildContinuousSubTabLayout(List<SubTabSpec> subTabs) {
        List<SectionedGridLayout.GroupInput> groups = new ArrayList<>(subTabs.size());
        for (SubTabSpec sub : subTabs) {
            List<SectionedGridLayout.SectionInput> inputs = new ArrayList<>(sub.sections().size());
            for (SectionRef ref : sub.sections()) {
                BannerSection banner = resolveBanner(ref);
                ResourceLocation iconId = resolveIcon(ref.categoryId());
                ResourceLocation iconTexture = resolveIconTexture(ref.categoryId());
                List<ItemStack> stacks = resolveCategoryStacks(ref.categoryId());
                inputs.add(new SectionedGridLayout.SectionInput(banner, iconId, iconTexture, stacks));
            }
            groups.add(new SectionedGridLayout.GroupInput(
                    Component.translatable(sub.labelKey()), sub.iconItemId(), sub.iconTexture(), inputs));
        }
        return SectionedGridLayout.buildContinuousGroups(groups);
    }

    /** Fresh stacks for legacy CarriagePartCatalog callers and GameTests. */
    public List<ItemStack> legacyPalette(String name) {
        List<ResourceLocation> ids = this.legacyPalettes.get(name);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<ItemStack> out = new ArrayList<>(ids.size());
        for (ResourceLocation id : ids) {
            Item item = BuiltInRegistries.ITEM.get(id);
            out.add(new ItemStack(item));
        }
        return List.copyOf(out);
    }

    public String[] legacyCreativeNames() {
        return this.legacyCreativeNames.clone();
    }

    public static ItemStack stackFor(@Nullable ResourceLocation itemId) {
        if (itemId == null || !BuiltInRegistries.ITEM.containsKey(itemId)) {
            return ItemStack.EMPTY;
        }
        Item item = BuiltInRegistries.ITEM.get(itemId);
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    private void collectEntries(
            ResourceLocation categoryId,
            Map<ResourceLocation, ItemEntry> out,
            Set<ResourceLocation> visited
    ) {
        if (!visited.add(categoryId)) {
            return;
        }
        CategorySpec spec = category(categoryId);
        if (spec == null) {
            return;
        }
        for (ItemEntry entry : spec.items()) {
            if (isModRequirementMet(entry.whenModLoaded())) {
                out.putIfAbsent(entry.itemId(), entry);
            }
        }
        for (ResourceLocation includeId : spec.includeCategories()) {
            collectEntries(includeId, out, visited);
        }
    }

    private void collectItemIds(
            ResourceLocation categoryId,
            Set<ResourceLocation> out,
            Set<ResourceLocation> visited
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
        for (ResourceLocation includeId : spec.includeCategories()) {
            collectItemIds(includeId, out, visited);
        }
    }

    private static boolean isModRequirementMet(@Nullable String modId) {
        if (modId == null || modId.isEmpty()) {
            return true;
        }
        ModList list = ModList.get();
        return list != null && list.isLoaded(modId);
    }

    private static CreativeCatalog load() {
        try (InputStream stream = CreativeCatalog.class.getResourceAsStream(RESOURCE_PATH)) {
            if (stream == null) {
                throw new IllegalStateException("Missing merged creative catalog: " + RESOURCE_PATH);
            }
            JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();

            Map<ResourceLocation, BannerSection> banners = new LinkedHashMap<>();
            JsonObject bannersObj = root.getAsJsonObject("banners");
            if (bannersObj != null) {
                for (var entry : bannersObj.entrySet()) {
                    ResourceLocation id = ResourceLocation.parse(entry.getKey());
                    banners.put(id, parseBanner(entry.getValue().getAsJsonObject()));
                }
            }

            Map<ResourceLocation, CategorySpec> categories = new LinkedHashMap<>();
            JsonObject categoriesObj = root.getAsJsonObject("categories");
            if (categoriesObj != null) {
                for (var entry : categoriesObj.entrySet()) {
                    ResourceLocation id = ResourceLocation.parse(entry.getKey());
                    categories.put(id, parseCategory(id, entry.getValue().getAsJsonObject()));
                }
            }

            Map<ResourceLocation, TabSpec> tabs = new LinkedHashMap<>();
            JsonArray tabsArr = root.getAsJsonArray("tabs");
            if (tabsArr != null) {
                for (JsonElement elem : tabsArr) {
                    TabSpec tab = parseTab(elem.getAsJsonObject());
                    tabs.put(tab.id(), tab);
                }
            }

            Map<String, List<ResourceLocation>> legacyPalettes = new LinkedHashMap<>();
            JsonObject palsObj = root.getAsJsonObject("legacy_palettes");
            if (palsObj != null) {
                for (var entry : palsObj.entrySet()) {
                    List<ResourceLocation> ids = new ArrayList<>();
                    for (JsonElement itemEl : entry.getValue().getAsJsonArray()) {
                        ids.add(ResourceLocation.parse(itemEl.getAsString()));
                    }
                    legacyPalettes.put(entry.getKey(), List.copyOf(ids));
                }
            }

            List<String> creativeNames = new ArrayList<>();
            JsonArray namesArr = root.getAsJsonArray("legacy_creative_names");
            if (namesArr != null) {
                for (JsonElement el : namesArr) {
                    creativeNames.add(el.getAsString());
                }
            }

            return new CreativeCatalog(banners, categories, tabs, legacyPalettes, creativeNames.toArray(String[]::new));
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static BannerSection parseBanner(JsonObject obj) {
        Component title = Component.translatable(obj.get("title").getAsString());
        ResourceLocation texture = ResourceLocation.parse(obj.get("texture").getAsString());
        int overlayColor = parseColor(obj, "overlay_color", BannerSection.DEFAULT_OVERLAY_COLOR);
        int textColor = parseColor(obj, "text_color", BannerSection.DEFAULT_TEXT_COLOR);
        int borderColor = parseColor(obj, "border_color", BannerSection.DEFAULT_BORDER_COLOR);

        String mode = obj.has("mode") ? obj.get("mode").getAsString() : "static";
        List<BannerSection.ParallaxLayer> layers = new ArrayList<>();
        if ("parallax".equals(mode) && obj.has("layers") && obj.get("layers").isJsonArray()) {
            for (JsonElement layerEl : obj.getAsJsonArray("layers")) {
                JsonObject lo = layerEl.getAsJsonObject();
                ResourceLocation tex = ResourceLocation.parse(lo.get("texture").getAsString());
                int tw = lo.has("width") ? lo.get("width").getAsInt() : BannerSection.INNER_WIDTH;
                int th = lo.has("height") ? lo.get("height").getAsInt() : BannerSection.INNER_HEIGHT;
                float speed = lo.has("speed") ? lo.get("speed").getAsFloat() : 0.0F;
                float scroll = lo.has("scroll_parallax") ? lo.get("scroll_parallax").getAsFloat() : 0.0F;
                layers.add(new BannerSection.ParallaxLayer(tex, tw, th, speed, scroll));
            }
        }

        BannerSection.ItemShowcase showcase = BannerSection.ItemShowcase.DISABLED;
        if (obj.has("item_showcase") && obj.get("item_showcase").isJsonObject()) {
            JsonObject sc = obj.getAsJsonObject("item_showcase");
            boolean enabled = sc.has("enabled") && sc.get("enabled").getAsBoolean();
            if (enabled) {
                boolean randomize = !sc.has("randomize") || sc.get("randomize").getAsBoolean();
                float speed = sc.has("speed") ? sc.get("speed").getAsFloat() : 24.0F;
                float scroll = sc.has("scroll_parallax") ? sc.get("scroll_parallax").getAsFloat() : 30.0F;
                int pitch = sc.has("pitch") ? sc.get("pitch").getAsInt() : 24;
                float scale = sc.has("scale") ? sc.get("scale").getAsFloat() : 0.875F;
                showcase = new BannerSection.ItemShowcase(true, randomize, speed, scroll, pitch, scale);
            }
        }

        return new BannerSection(title, texture, overlayColor, textColor, borderColor, layers, showcase);
    }

    private static CategorySpec parseCategory(ResourceLocation id, JsonObject obj) {
        ResourceLocation bannerId = parseOptionalRl(obj, "banner");
        ResourceLocation iconId = parseOptionalRl(obj, "icon");
        ResourceLocation iconTexture = parseOptionalRl(obj, "icon_texture");
        List<ResourceLocation> includes = parseRlList(obj, "include_categories");
        List<ResourceLocation> excludes = parseRlList(obj, "exclude_categories");
        List<ItemEntry> items = new ArrayList<>();
        if (obj.has("items") && obj.get("items").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("items")) {
                JsonObject io = el.getAsJsonObject();
                ResourceLocation itemId = ResourceLocation.parse(io.get("item").getAsString());
                int order = io.has("order") ? io.get("order").getAsInt() : 0;
                String modReq = io.has("when_mod_loaded") && !io.get("when_mod_loaded").isJsonNull()
                        ? io.get("when_mod_loaded").getAsString() : null;
                CreativeModeTab.TabVisibility vis = parseVisibility(io);
                ItemBackground background = null;
                if (io.has("gui_background") && !io.get("gui_background").isJsonNull()) {
                    JsonObject bg = io.getAsJsonObject("gui_background");
                    background = new ItemBackground(ResourceLocation.parse(bg.get("texture").getAsString()),
                            bg.get("frames").getAsInt(), bg.get("frame_time").getAsInt());
                }
                items.add(new ItemEntry(itemId, order, modReq, vis, background));
            }
        }
        return new CategorySpec(id, bannerId, iconId, iconTexture, includes, excludes, List.copyOf(items));
    }

    private static TabSpec parseTab(JsonObject obj) {
        ResourceLocation id = ResourceLocation.parse(obj.get("id").getAsString());
        boolean hideTitle = obj.has("hide_title") && obj.get("hide_title").getAsBoolean();
        boolean showSidebar = !obj.has("show_sidebar") || obj.get("show_sidebar").getAsBoolean();
        ResourceLocation extraCat = parseOptionalRl(obj, "extra_items_category");
        ResourceLocation createCat = parseOptionalRl(obj, "create_registrate_category");
        String defaultSub = obj.has("default_sub_tab") && !obj.get("default_sub_tab").isJsonNull()
                ? obj.get("default_sub_tab").getAsString() : null;
        List<SectionRef> sections = parseSectionRefs(obj, "sections");
        List<ResourceLocation> extraCreative = parseRlList(obj, "extra_creative_categories");
        List<SubTabSpec> subTabs = new ArrayList<>();
        if (obj.has("sub_tabs") && obj.get("sub_tabs").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("sub_tabs")) {
                JsonObject so = el.getAsJsonObject();
                String subId = so.get("id").getAsString();
                String labelKey = so.get("label").getAsString();
                ResourceLocation icon = parseOptionalRl(so, "icon");
                ResourceLocation iconTexture = parseOptionalRl(so, "icon_texture");
                List<SectionRef> subSections = parseSectionRefs(so, "sections");
                subTabs.add(new SubTabSpec(subId, labelKey, icon, iconTexture, subSections));
            }
        }
        return new TabSpec(id, hideTitle, showSidebar, extraCat, createCat, defaultSub, sections, List.copyOf(subTabs), extraCreative);
    }

    private static List<SectionRef> parseSectionRefs(JsonObject obj, String field) {
        if (!obj.has(field) || !obj.get(field).isJsonArray()) {
            return List.of();
        }
        List<SectionRef> out = new ArrayList<>();
        for (JsonElement el : obj.getAsJsonArray(field)) {
            JsonObject so = el.getAsJsonObject();
            ResourceLocation catId = ResourceLocation.parse(so.get("category").getAsString());
            boolean hasBannerField = so.has("banner");
            boolean clearBanner = hasBannerField && so.get("banner").isJsonNull();
            ResourceLocation override = (hasBannerField && !clearBanner)
                    ? ResourceLocation.parse(so.get("banner").getAsString()) : null;
            out.add(new SectionRef(catId, override, clearBanner));
        }
        return List.copyOf(out);
    }

    private static CreativeModeTab.TabVisibility parseVisibility(JsonObject obj) {
        if (!obj.has("visibility") || obj.get("visibility").isJsonNull()) {
            return CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS;
        }
        return switch (obj.get("visibility").getAsString()) {
            case "parent_only" -> CreativeModeTab.TabVisibility.PARENT_TAB_ONLY;
            case "search_only" -> CreativeModeTab.TabVisibility.SEARCH_TAB_ONLY;
            default -> CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS;
        };
    }

    @Nullable
    private static ResourceLocation parseOptionalRl(JsonObject obj, String field) {
        if (!obj.has(field) || obj.get(field).isJsonNull()) {
            return null;
        }
        String raw = obj.get(field).getAsString();
        return raw.isEmpty() ? null : ResourceLocation.parse(raw);
    }

    private static List<ResourceLocation> parseRlList(JsonObject obj, String field) {
        if (!obj.has(field) || !obj.get(field).isJsonArray()) {
            return List.of();
        }
        List<ResourceLocation> out = new ArrayList<>();
        for (JsonElement el : obj.getAsJsonArray(field)) {
            out.add(ResourceLocation.parse(el.getAsString()));
        }
        return List.copyOf(out);
    }

    private static int parseColor(JsonObject obj, String field, int fallback) {
        if (!obj.has(field) || obj.get(field).isJsonNull()) {
            return fallback;
        }
        JsonElement el = obj.get(field);
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            return el.getAsInt();
        }
        String hex = el.getAsString().trim();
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
