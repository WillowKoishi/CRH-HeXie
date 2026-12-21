package willow.train.hexie.mc.neoforge1211.packs;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.creative.BannerSpec;
import willow.train.hexie.creative.CreativeCatalog;
import willow.train.hexie.mc.neoforge1211.packs.creative.NeoForgeCreativeCatalogAdapter;
import willow.train.hexie.mc.neoforge1211.packs.creative.SectionedCreativeTab;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;

/**
 * Registers all 5 canonical HeXie Creative Mode Tabs ({@code hexie_main}, {@code hexie_emu},
 * {@code hexie_normalspeedpassagecarriagetab}, {@code hexie_locos}, and intentionally empty
 * {@code hexie_diet}) backed directly by {@code :core} {@link CreativeCatalog} via
 * {@link NeoForgeCreativeCatalogAdapter}.
 *
 * <p>All retired/phantom {@link CreativeCatalog#BANNED_ITEMS}, cross-tab deduplication,
 * {@code when_mod_loaded} filtering, and V3 native bogey/builder extras are enforced centrally in
 * {@code :core}.
 */
public final class NeoForgeCreativeTabs {
    private static final ResourceLocation TAB_MAIN_ID = Objects.requireNonNull(
            NeoForgeCreativeCatalogAdapter.toResourceLocation(CreativeCatalog.TAB_MAIN_ID));
    private static final ResourceLocation TAB_EMU_ID = Objects.requireNonNull(
            NeoForgeCreativeCatalogAdapter.toResourceLocation(CreativeCatalog.TAB_EMU_ID));
    private static final ResourceLocation TAB_CARRIAGE_ID = Objects.requireNonNull(
            NeoForgeCreativeCatalogAdapter.toResourceLocation(CreativeCatalog.TAB_NORMAL_SPEED_ID));
    private static final ResourceLocation TAB_LOCOS_ID = Objects.requireNonNull(
            NeoForgeCreativeCatalogAdapter.toResourceLocation(CreativeCatalog.TAB_LOCOS_ID));

    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, HexieCore.MOD_ID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> HEXIE_MAIN = registerSectionedTab(
            canonicalTab(CreativeCatalog.TAB_MAIN_ID));

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> HEXIE_EMU = registerSectionedTab(
            canonicalTab(CreativeCatalog.TAB_EMU_ID),
            TAB_MAIN_ID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> HEXIE_NORMAL_SPEED = registerFlatTab(
            canonicalTab(CreativeCatalog.TAB_NORMAL_SPEED_ID),
            TAB_EMU_ID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> HEXIE_LOCOS = registerSectionedTab(
            canonicalTab(CreativeCatalog.TAB_LOCOS_ID),
            TAB_CARRIAGE_ID);

    /** Verbatim original 5th tab ({@code CreativeTabsInit.DietTab}): intentionally empty; MC 1.21.1 hides empty tabs. */
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> HEXIE_DIET = registerEmptyTab(
            canonicalTab(CreativeCatalog.TAB_DIET_ID),
            TAB_LOCOS_ID);

    private NeoForgeCreativeTabs() {}

    public static void register(IEventBus modBus) {
        TABS.register(modBus);
    }

    private static CreativeCatalog.CanonicalTab canonicalTab(BlockId id) {
        for (CreativeCatalog.CanonicalTab tab : CreativeCatalog.CANONICAL_TABS) {
            if (tab.id().equals(id)) {
                return tab;
            }
        }
        throw new IllegalStateException("Missing canonical creative tab definition: " + id);
    }

    private static DeferredHolder<CreativeModeTab, CreativeModeTab> registerSectionedTab(
            CreativeCatalog.CanonicalTab canonicalTab,
            ResourceLocation... tabsBefore
    ) {
        BlockId tabId = canonicalTab.id();
        return TABS.register(tabId.path(), () -> {
            CreativeCatalog catalog = NeoForgeCreativeCatalogAdapter.catalog();
            CreativeCatalog.TabSpec spec = catalog.tab(tabId);
            SectionedCreativeTab.Builder builder = SectionedCreativeTab.sectionedBuilder()
                    .title(Component.translatable("itemGroup." + HexieCore.MOD_ID + "." + canonicalTab.translationKey()))
                    .icon(() -> iconOrFallback(canonicalTab.iconItemId()));
            if (tabsBefore.length > 0) {
                builder.withTabsBefore(tabsBefore);
            }
            if (spec != null) {
                if (spec.hideTitle()) {
                    builder.hideTitle();
                }
                for (CreativeCatalog.SectionRef ref : spec.sections()) {
                    BannerSpec banner = catalog.resolveBanner(ref);
                    BlockId secIconId = catalog.resolveIcon(ref.categoryId());
                    BlockId secIconTex = catalog.resolveIconTexture(ref.categoryId());
                    builder.section(banner, secIconId, secIconTex, output ->
                            acceptResolvedEntries(NeoForgeCreativeCatalogAdapter.catalog()
                                    .resolveTabSectionItems(tabId, ref.categoryId()), output));
                    if (banner != null && ref.categoryId().equals(spec.extraItemsCategory())) {
                        builder.appendExtraItemsTo(banner);
                    }
                }
            }
            return builder.build();
        });
    }

    private static DeferredHolder<CreativeModeTab, CreativeModeTab> registerFlatTab(
            CreativeCatalog.CanonicalTab canonicalTab,
            ResourceLocation... tabsBefore
    ) {
        BlockId tabId = canonicalTab.id();
        return TABS.register(tabId.path(), () -> {
            CreativeModeTab.Builder builder = CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup." + HexieCore.MOD_ID + "." + canonicalTab.translationKey()))
                    .icon(() -> iconOrFallback(canonicalTab.iconItemId()))
                    .displayItems((parameters, output) ->
                            acceptResolvedEntries(NeoForgeCreativeCatalogAdapter.catalog().resolveTabItems(tabId), output));
            if (tabsBefore.length > 0) {
                builder.withTabsBefore(tabsBefore);
            }
            return builder.build();
        });
    }

    private static DeferredHolder<CreativeModeTab, CreativeModeTab> registerEmptyTab(
            CreativeCatalog.CanonicalTab canonicalTab,
            ResourceLocation... tabsBefore
    ) {
        return TABS.register(canonicalTab.id().path(), () -> {
            CreativeModeTab.Builder builder = CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup." + HexieCore.MOD_ID + "." + canonicalTab.translationKey()))
                    .icon(() -> iconOrFallback(canonicalTab.iconItemId()))
                    .displayItems((parameters, output) -> {});
            if (tabsBefore.length > 0) {
                builder.withTabsBefore(tabsBefore);
            }
            return builder.build();
        });
    }

    private static void acceptResolvedEntries(
            List<CreativeCatalog.ItemEntry> entries,
            CreativeModeTab.Output output
    ) {
        Set<Item> emitted = new HashSet<>();
        for (CreativeCatalog.ItemEntry entry : entries) {
            if (CreativeCatalog.isBanned(entry.itemId())) {
                continue;
            }
            ItemStack stack = NeoForgeCreativeCatalogAdapter.stackFor(entry.itemId());
            if (!stack.isEmpty() && emitted.add(stack.getItem())) {
                output.accept(stack, NeoForgeCreativeCatalogAdapter.toMcVisibility(entry.visibility()));
            }
        }
    }

    private static ItemStack iconOrFallback(BlockId iconId) {
        ItemStack stack = NeoForgeCreativeCatalogAdapter.stackFor(iconId);
        if (!stack.isEmpty()) {
            return stack;
        }
        return new ItemStack(NeoForgeRunningRegistries.HARMONY_WRENCH.get());
    }
}
