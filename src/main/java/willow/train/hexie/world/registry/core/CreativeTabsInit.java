package willow.train.hexie.world.registry.core;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.creative.BannerSection;
import willow.train.hexie.core.creative.CreativeCatalog;
import willow.train.hexie.core.creative.SectionedCreativeTab;
import willow.train.hexie.core.util.general.CreativeTabGroup;
import willow.train.hexie.world.registry.creative.HexieCreativeTabs;

/**
 * Registers all HeXie creative mode tabs directly from the Gradle-merged {@link CreativeCatalog}.
 */
public final class CreativeTabsInit {
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, HexieConstants.MOD_ID);

    private CreativeTabsInit() {}

    public static void register(IEventBus bus) {
        registerSectionedTab("hexie_main", HexieCreativeTabs.HEXIE_MAIN);
        registerSectionedTab("hexie_emu", HexieCreativeTabs.HEXIE_EMU,
                HexieCreativeTabs.HEXIE_MAIN.holder().getId());
        registerCarriageTab("hexie_normalspeedpassagecarriagetab",
                HexieCreativeTabs.HEXIE_NORMAL_SPEED_PASSAGE_CARRIAGE_TAB,
                HexieCreativeTabs.HEXIE_EMU.holder().getId());
        registerSectionedTab("hexie_locos", HexieCreativeTabs.HEXIE_LOCOS,
                HexieCreativeTabs.HEXIE_NORMAL_SPEED_PASSAGE_CARRIAGE_TAB.holder().getId());
        // Dining items live inside hexie_main's dining section; keeping the tab empty hides it automatically in 1.21.1.
        registerEmptyTab("hexie_diet", HexieCreativeTabs.HEXIE_DIET,
                HexieCreativeTabs.HEXIE_LOCOS.holder().getId());
        TABS.register(bus);
    }

    private static void registerSectionedTab(String id, CreativeTabGroup group, ResourceLocation... tabsBefore) {
        ResourceLocation tabId = ResourceLocation.fromNamespaceAndPath(HexieConstants.MOD_ID, id);
        group.bind(TABS.register(id, () -> {
            CreativeCatalog catalog = CreativeCatalog.get();
            CreativeCatalog.TabSpec spec = catalog.tab(tabId);
            SectionedCreativeTab.Builder builder = SectionedCreativeTab.sectionedBuilder()
                    .title(Component.translatable("itemGroup." + HexieConstants.MOD_ID + "." + group.translationKey()))
                    .icon(group::makeIcon);
            if (tabsBefore.length > 0) {
                builder.withTabsBefore(tabsBefore);
            }
            if (spec != null) {
                if (spec.hideTitle()) {
                    builder.hideTitle();
                }
                for (CreativeCatalog.SectionRef ref : spec.sections()) {
                    BannerSection banner = catalog.resolveBanner(ref);
                    ResourceLocation iconId = catalog.resolveIcon(ref.categoryId());
                    ResourceLocation iconTexture = catalog.resolveIconTexture(ref.categoryId());
                    boolean appendCreateHere = ref.categoryId().equals(spec.createRegistrateCategory());
                    builder.section(banner, iconId, iconTexture, output -> {
                        Set<ResourceLocation> added = new HashSet<>();
                        acceptCategoryItems(catalog, ref.categoryId(), added, output);
                        if (appendCreateHere && ModList.get().isLoaded("create")) {
                            HexieBridges.createTrain().appendCreativeTabItems(group, added, output);
                        }
                    });
                    if (banner != null && ref.categoryId().equals(spec.extraItemsCategory())) {
                        builder.appendExtraItemsTo(banner);
                    }
                }
            }
            return builder.build();
        }));
    }

    private static void registerCarriageTab(String id, CreativeTabGroup group, ResourceLocation... tabsBefore) {
        group.bind(TABS.register(id, () -> CreativeModeTab.builder()
                .withTabsBefore(tabsBefore)
                .title(Component.translatable("itemGroup." + HexieConstants.MOD_ID + "." + group.translationKey()))
                .icon(group::makeIcon)
                .displayItems((parameters, output) -> {
                    Set<ResourceLocation> added = new HashSet<>();
                    for (String name : CreativeCatalog.get().legacyCreativeNames()) {
                        ResourceLocation key = ResourceLocation.fromNamespaceAndPath(HexieConstants.MOD_ID, name);
                        if (BuiltInRegistries.ITEM.containsKey(key) && added.add(key)) {
                            output.accept(BuiltInRegistries.ITEM.get(key));
                        }
                    }
                    if (ModList.get().isLoaded("create")) {
                        HexieBridges.createTrain().appendCreativeTabItems(group, added, output);
                    }
                }).build()));
    }

    private static void registerEmptyTab(String id, CreativeTabGroup group, ResourceLocation... tabsBefore) {
        group.bind(TABS.register(id, () -> CreativeModeTab.builder()
                .withTabsBefore(tabsBefore)
                .title(Component.translatable("itemGroup." + HexieConstants.MOD_ID + "." + group.translationKey()))
                .icon(group::makeIcon)
                .displayItems((parameters, output) -> {})
                .build()));
    }

    private static void acceptCategoryItems(
            CreativeCatalog catalog,
            ResourceLocation categoryId,
            Set<ResourceLocation> added,
            CreativeModeTab.Output output
    ) {
        for (CreativeCatalog.ItemEntry entry : catalog.resolveCategoryItems(categoryId)) {
            ResourceLocation key = entry.itemId();
            if (BuiltInRegistries.ITEM.containsKey(key) && added.add(key)) {
                ItemStack stack = CreativeCatalog.stackFor(key);
                if (!stack.isEmpty()) {
                    output.accept(stack, entry.visibility());
                }
            }
        }
    }
}
