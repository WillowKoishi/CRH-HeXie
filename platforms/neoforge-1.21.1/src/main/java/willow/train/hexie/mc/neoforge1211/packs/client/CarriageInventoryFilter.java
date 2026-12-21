package willow.train.hexie.mc.neoforge1211.packs.client;

import java.util.List;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.creative.CreativeCatalog;
import willow.train.hexie.creative.SectionedGridPlanner;
import willow.train.hexie.mc.neoforge1211.packs.creative.NeoForgeCreativeCatalogAdapter;

/**
 * Data-driven continuous layout controller for {@code hexie:hexie_normalspeedpassagecarriagetab}.
 * Combines all sub-tabs from {@code :core} {@link CreativeCatalog} via
 * {@link NeoForgeCreativeCatalogAdapter} into one continuous scrollable
 * {@link SectionedGridPlanner.PlannedGrid} so scrolling in the main grid flows seamlessly across
 * all coach families while staying synced with the left sidebar anchors.
 */
final class CarriageInventoryFilter {
    private SectionedGridPlanner.PlannedGrid<ItemStack> unifiedLayout = SectionedGridPlanner.PlannedGrid.empty();
    private float savedScroll = 0.0F;
    private List<ItemStack> appliedItems = List.of();
    private boolean initialized;

    void ensureMapping() {
        if (initialized) {
            return;
        }
        CreativeCatalog.TabSpec tabSpec = NeoForgeCreativeCatalogAdapter.tab(CreativeCatalog.TAB_NORMAL_SPEED_ID);
        List<CreativeCatalog.SubTabSpec> subTabs = tabSpec != null ? tabSpec.subTabs() : List.of();
        unifiedLayout = subTabs.isEmpty()
                ? SectionedGridPlanner.PlannedGrid.empty()
                : NeoForgeCreativeCatalogAdapter.buildContinuousSubTabLayout(subTabs);
        initialized = true;
    }

    void resetSession() {
        savedScroll = 0.0F;
        appliedItems = List.of();
        unifiedLayout = SectionedGridPlanner.PlannedGrid.empty();
        initialized = false;
    }

    float savedScroll() {
        return savedScroll;
    }

    void saveScroll(float scrollOffs) {
        savedScroll = scrollOffs;
    }

    public void updateMenuItem(CreativeModeInventoryScreen.ItemPickerMenu menu) {
        ensureMapping();
        menu.items.clear();
        menu.items.addAll(unifiedLayout.layoutItems());
        appliedItems = unifiedLayout.layoutItems();
    }

    SectionedGridPlanner.PlannedGrid<ItemStack> activeLayout() {
        ensureMapping();
        return unifiedLayout;
    }

    boolean hasAppliedFilter(CreativeModeInventoryScreen.ItemPickerMenu menu) {
        if (appliedItems.size() != menu.items.size()) {
            return false;
        }
        for (int index = 0; index < appliedItems.size(); index++) {
            if (appliedItems.get(index) != menu.items.get(index)) {
                return false;
            }
        }
        return true;
    }
}
