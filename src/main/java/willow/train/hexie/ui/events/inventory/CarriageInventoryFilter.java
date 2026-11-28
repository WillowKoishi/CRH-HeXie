package willow.train.hexie.ui.events.inventory;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.creative.BannerSection;
import willow.train.hexie.core.creative.SectionedCreativeTab;
import willow.train.hexie.ui.flow.Carriage25B;
import willow.train.hexie.ui.flow.Carriage25BGZK;
import willow.train.hexie.ui.flow.Carriage25G;
import willow.train.hexie.ui.flow.Carriage25K;
import willow.train.hexie.ui.flow.Carriage25T;
import willow.train.hexie.ui.flow.Carriage25Z;
import willow.train.hexie.ui.flow.CarriageCR200j;
import willow.train.hexie.ui.flow.Marshalled25Series;

// split from willow/train/hexie/event/client/HXInventoryEvents.java
final class CarriageInventoryFilter {
    static int carriageType = 1;

    private static final BannerSection BANNER_25G_SCALE = staticBanner("carriage_25g_scale");
    private static final BannerSection BANNER_25G_LEGACY = staticBanner("carriage_25g_legacy");

    private static BannerSection staticBanner(String id) {
        return BannerSection.of(
                Component.translatable("itemGroup." + HexieConstants.MOD_ID + ".section." + id),
                ResourceLocation.fromNamespaceAndPath(HexieConstants.MOD_ID, "textures/gui/creative_banners/" + id + ".png")
        );
    }

    ArrayList<List<ItemStack>> itemList = new ArrayList<>();
    private List<ItemStack> carriage25GScale = List.of();
    private Set<Item> carriage25GScaleItems = Set.of();
    private List<ItemStack> appliedItems = List.of();
    private final Int2ObjectMap<BannerSection> activeBanners = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectMap<List<ItemStack>> activeSectionItems = new Int2ObjectOpenHashMap<>();
    private boolean mappingInitialized;

    public void updateMenuItem(CreativeModeInventoryScreen.ItemPickerMenu menu) {
        ensureMapping();
        activeBanners.clear();
        activeSectionItems.clear();
        switch (carriageType) {
            case 1: // B
                menu.items.clear();
                menu.items.addAll(itemList.get(0));
                menu.items.addAll(itemList.get(7));
                menu.items.addAll(itemList.get(8));
                break;
            case 2: // G: 等比例25G (/packs/carriage25) + 旧资产 (其他25G方块)
                menu.items.clear();
                appendSection(menu.items, BANNER_25G_SCALE, carriage25GScale);
                List<ItemStack> legacy25G = new ArrayList<>(
                        itemList.get(1).size() + itemList.get(7).size() + itemList.get(8).size());
                for (ItemStack stack : itemList.get(1)) {
                    if (!carriage25GScaleItems.contains(stack.getItem())) {
                        legacy25G.add(stack);
                    }
                }
                legacy25G.addAll(itemList.get(7));
                legacy25G.addAll(itemList.get(8));
                appendSection(menu.items, BANNER_25G_LEGACY, legacy25G);
                break;
            case 3: // K
                menu.items.clear();
                menu.items.addAll(itemList.get(2));
                menu.items.addAll(itemList.get(7));
                menu.items.addAll(itemList.get(8));
                break;
            case 4: // Z
                menu.items.clear();
                menu.items.addAll(itemList.get(3));
                menu.items.addAll(itemList.get(7));
                menu.items.addAll(itemList.get(8));
                break;
            case 5: // T
                menu.items.clear();
                menu.items.addAll(itemList.get(4));
                menu.items.addAll(itemList.get(7));
                break;
            case 6: // M
                menu.items.clear();
                menu.items.addAll(itemList.get(5));
                menu.items.addAll(itemList.get(7));
                break;
            case 7: // M
                menu.items.clear();
                menu.items.addAll(itemList.get(6));
                menu.items.addAll(itemList.get(7));
                break;
            default:
                menu.items.clear();
                menu.items.addAll(itemList.get(0)); // B
                menu.items.addAll(itemList.get(1)); // G (includes Carriage25GScale)
                menu.items.addAll(itemList.get(2)); // K
                menu.items.addAll(itemList.get(3)); // Z
                menu.items.addAll(itemList.get(4)); // T
                menu.items.addAll(itemList.get(5)); // M
                menu.items.addAll(itemList.get(6));  // cr200j
                menu.items.addAll(itemList.get(7)); // general
                menu.items.addAll(itemList.get(8)); // bgzk
        }
        rememberAppliedItems(menu);
    }

    private void appendSection(List<ItemStack> target, BannerSection banner, List<ItemStack> sectionItems) {
        int remainder = target.size() % SectionedCreativeTab.COLUMNS;
        if (remainder != 0) {
            int pad = SectionedCreativeTab.COLUMNS - remainder;
            for (int i = 0; i < pad; i++) {
                target.add(ItemStack.EMPTY);
            }
        }
        int bannerRow = target.size() / SectionedCreativeTab.COLUMNS;
        activeBanners.put(bannerRow, banner);
        for (int i = 0; i < SectionedCreativeTab.COLUMNS; i++) {
            target.add(ItemStack.EMPTY);
        }
        List<ItemStack> placed = new ArrayList<>(sectionItems.size());
        for (ItemStack stack : sectionItems) {
            if (stack != null && !stack.isEmpty()) {
                target.add(stack);
                placed.add(stack);
            }
        }
        activeSectionItems.put(bannerRow, List.copyOf(placed));
    }

    boolean hasActiveBanners() {
        return !activeBanners.isEmpty();
    }

    @Nullable
    BannerSection bannerAtRow(int row) {
        return activeBanners.get(row);
    }

    List<ItemStack> sectionItemsAtRow(int row) {
        return activeSectionItems.getOrDefault(row, List.of());
    }

    boolean hasAppliedFilter(CreativeModeInventoryScreen.ItemPickerMenu menu) {
        if (appliedItems.size() != menu.items.size()) return false;
        for (int index = 0; index < appliedItems.size(); index++) {
            if (appliedItems.get(index) != menu.items.get(index)) return false;
        }
        return true;
    }

    private void rememberAppliedItems(CreativeModeInventoryScreen.ItemPickerMenu menu) {
        appliedItems = new ArrayList<>(menu.items);
    }

    public void initMapping() {
        if (mappingInitialized) return;
        carriage25GScale = HexieBridges.toolOps().carriagePartCatalog().palette("Carriage25GScale");
        Set<Item> scaleItems = new HashSet<>(carriage25GScale.size());
        for (ItemStack stack : carriage25GScale) {
            if (!stack.isEmpty()) {
                scaleItems.add(stack.getItem());
            }
        }
        carriage25GScaleItems = Set.copyOf(scaleItems);
        itemList =
                new ArrayList<>() {
                    {
                        add(Carriage25B.getList());  // 25B 0
                        add(Carriage25G.getList());  // 25G 1
                        add(Carriage25K.getList());  // 25K 2
                        add(Carriage25Z.getList());  // 25Z 3
                        add(Carriage25T.getList());  // 25T 4
                        add(Marshalled25Series.getList());  // 25 Marshalled Series 5
                        add(CarriageCR200j.getList()); // cr200j 6
                        add(
                                List.of(
                                        // BlockInit.ORIGINAL_COLOR_WINDOW_25.get().asItem().getDefaultInstance(),
                                        // BlockInit.ORIGINAL_COLOR_WINDOW_25_SEALED.get().asItem().getDefaultInstance()
                                        )); // 通用 7

                        add(Carriage25BGZK.getList()); // BGZK 8
                    }
                };
        mappingInitialized = true;
    }

    void ensureMapping() {
        if (!mappingInitialized) initMapping();
    }
}
