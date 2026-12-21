package willow.train.hexie.mc.neoforge1211.packs.creative;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.creative.CreativeCatalog;
import willow.train.hexie.creative.ItemBackgroundSpec;
import willow.train.hexie.creative.SectionedGridPlanner;

/**
 * Thin NeoForge 1.21.1 adapter bridging pure-Java {@code :core} {@link CreativeCatalog},
 * {@link ItemBackgroundSpec}, and {@link SectionedGridPlanner} to Minecraft {@link ItemStack},
 * {@link ResourceLocation}, {@link CreativeModeTab.TabVisibility}, and {@link ModList}.
 *
 * <p>All JSON loading, {@link CreativeCatalog#BANNED_ITEMS} enforcement, {@code when_mod_loaded}
 * filtering, cross-tab deduplication, V3 section extras, and 9-column grid planning live in
 * {@code :core}.
 */
public final class NeoForgeCreativeCatalogAdapter {
    private static final ConcurrentHashMap<BlockId, ResourceLocation> BLOCK_ID_RL_CACHE = new ConcurrentHashMap<>(64);
    private static volatile CatalogState current;

    // The optional registration can finish after the first request for a tab.
    private static final class CatalogState {
        final boolean simurail = CreativeCatalog.isSimurailCompatEnabled();
        final CreativeCatalog catalog = load();
        final ConcurrentHashMap<Item, Optional<ItemBackgroundSpec>> backgrounds = new ConcurrentHashMap<>(256);

        ItemBackgroundSpec background(Item item) {
            Optional<ItemBackgroundSpec> known = backgrounds.get(item);
            if (known != null) return known.orElse(null);
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
            ItemBackgroundSpec spec = catalog.itemBackground(toBlockId(key));
            backgrounds.put(item, Optional.ofNullable(spec));
            return spec;
        }
    }

    private NeoForgeCreativeCatalogAdapter() {}

    /**
     * Returns the lazily loaded singleton {@link CreativeCatalog}, evaluating
     * {@code when_mod_loaded} predicates against {@link ModList}.
     */
    public static CreativeCatalog catalog() {
        return state().catalog;
    }

    private static CatalogState state() {
        CatalogState loaded = current;
        if (loaded != null && loaded.simurail == CreativeCatalog.isSimurailCompatEnabled()) return loaded;
        synchronized (NeoForgeCreativeCatalogAdapter.class) {
            loaded = current;
            if (loaded == null || loaded.simurail != CreativeCatalog.isSimurailCompatEnabled()) {
                current = loaded = new CatalogState();
            }
            return loaded;
        }
    }

    @Nullable
    public static ResourceLocation toResourceLocation(@Nullable BlockId id) {
        if (id == null) return null;
        return BLOCK_ID_RL_CACHE.computeIfAbsent(id, k -> ResourceLocation.fromNamespaceAndPath(k.namespace(), k.path()));
    }

    @Nullable
    public static BlockId toBlockId(@Nullable ResourceLocation id) {
        return id == null ? null : new BlockId(id.getNamespace(), id.getPath());
    }

    public static CreativeModeTab.TabVisibility toMcVisibility(@Nullable CreativeCatalog.TabVisibility visibility) {
        if (visibility == null) {
            return CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS;
        }
        return switch (visibility) {
            case PARENT_ONLY -> CreativeModeTab.TabVisibility.PARENT_TAB_ONLY;
            case SEARCH_ONLY -> CreativeModeTab.TabVisibility.SEARCH_TAB_ONLY;
            case PARENT_AND_SEARCH -> CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS;
        };
    }

    /**
     * Resolves a registered, non-banned {@link ItemStack} for a {@code :core} {@link BlockId},
     * returning {@link ItemStack#EMPTY} for null, banned, missing, or air entries.
     */
    public static ItemStack stackFor(@Nullable BlockId itemId) {
        if (itemId == null || CreativeCatalog.isBanned(itemId)) {
            return ItemStack.EMPTY;
        }
        return stackFor(toResourceLocation(itemId));
    }

    /**
     * Resolves a registered, non-banned {@link ItemStack} for a Minecraft {@link ResourceLocation},
     * returning {@link ItemStack#EMPTY} for null, banned, missing, or air entries.
     */
    public static ItemStack stackFor(@Nullable ResourceLocation itemId) {
        if (itemId == null || CreativeCatalog.isBanned(toBlockId(itemId))
                || !BuiltInRegistries.ITEM.containsKey(itemId)) {
            return ItemStack.EMPTY;
        }
        Item item = BuiltInRegistries.ITEM.get(itemId);
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    /**
     * Type-and-components deduplication key matching {@code ItemStackLinkedSet.createTypeAndComponentsSet()}
     * for pure-Java {@link SectionedGridPlanner} over {@link ItemStack} slots.
     */
    @Nullable
    public static Object itemStackDedupKey(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        return new StackKey(stack);
    }

    @Nullable
    public static CreativeCatalog.TabSpec tab(@Nullable ResourceLocation tabId) {
        return catalog().tab(toBlockId(tabId));
    }

    @Nullable
    public static CreativeCatalog.TabSpec tab(@Nullable BlockId tabId) {
        return catalog().tab(tabId);
    }

    /** GUI decorations are shared by all stacks of the same item. */
    @Nullable
    public static ItemBackgroundSpec itemBackground(@Nullable ItemStack stack) {
        return stack == null || stack.isEmpty() ? null : state().background(stack.getItem());
    }

    public static List<ItemStack> resolveCategoryStacks(@Nullable BlockId categoryId) {
        if (categoryId == null) {
            return List.of();
        }
        List<CreativeCatalog.ItemEntry> entries = catalog().resolveCategoryItems(categoryId);
        List<ItemStack> stacks = new ArrayList<>(entries.size());
        for (CreativeCatalog.ItemEntry entry : entries) {
            ItemStack stack = stackFor(entry.itemId());
            if (!stack.isEmpty()) {
                stacks.add(stack);
            }
        }
        return List.copyOf(stacks);
    }

    public static SectionedGridPlanner.PlannedGrid<ItemStack> buildLayout(
            List<CreativeCatalog.SectionRef> sections
    ) {
        return catalog().buildLayout(
                sections,
                NeoForgeCreativeCatalogAdapter::stackFor,
                ItemStack.EMPTY,
                NeoForgeCreativeCatalogAdapter::itemStackDedupKey
        );
    }

    public static SectionedGridPlanner.PlannedGrid<ItemStack> buildContinuousSubTabLayout(
            List<CreativeCatalog.SubTabSpec> subTabs
    ) {
        return catalog().buildContinuousSubTabLayout(
                subTabs,
                NeoForgeCreativeCatalogAdapter::stackFor,
                ItemStack.EMPTY,
                NeoForgeCreativeCatalogAdapter::itemStackDedupKey
        );
    }

    /** Fresh non-empty stacks for legacy carriage picker palette names and short aliases. */
    public static List<ItemStack> legacyPaletteStacks(String name) {
        List<BlockId> ids = catalog().legacyPalette(name);
        if (ids.isEmpty()) {
            return List.of();
        }
        List<ItemStack> out = new ArrayList<>(ids.size());
        for (BlockId id : ids) {
            ItemStack stack = stackFor(id);
            if (!stack.isEmpty()) {
                out.add(stack);
            }
        }
        return List.copyOf(out);
    }

    private static CreativeCatalog load() {
        try (InputStream stream = NeoForgeCreativeCatalogAdapter.class.getResourceAsStream(
                CreativeCatalog.RESOURCE_PATH)) {
            if (stream != null) {
                String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                return CreativeCatalog.parse(json, NeoForgeCreativeCatalogAdapter::isModLoaded);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read merged creative catalog: " + CreativeCatalog.RESOURCE_PATH, e);
        }
        return CreativeCatalog.loadFromClasspath(NeoForgeCreativeCatalogAdapter::isModLoaded);
    }

    private static boolean isModLoaded(@Nullable String modId) {
        if (modId == null || modId.isEmpty()) {
            return true;
        }
        ModList list = ModList.get();
        return list != null && list.isLoaded(modId);
    }

    private static final class StackKey {
        private final ItemStack stack;
        private final int hash;

        private StackKey(ItemStack stack) {
            this.stack = stack;
            this.hash = ItemStack.hashItemAndComponents(stack);
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof StackKey that)) {
                return false;
            }
            return ItemStack.isSameItemSameComponents(this.stack, that.stack);
        }
    }
}
