package willow.train.hexie.ui.events.inventory;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.creative.CreativeCatalog;
import willow.train.hexie.core.creative.SectionedGridLayout;

/**
 * Data-driven continuous layout controller for {@code hexie:hexie_normalspeedpassagecarriagetab}.
 * Combines all sub-tabs from {@link CreativeCatalog} into one continuous scrollable
 * {@link SectionedGridLayout} so scrolling in the main grid flows seamlessly across all coach
 * families while staying synced with the left sidebar anchors.
 */
final class CarriageInventoryFilter {
    private static final ResourceLocation CARRIAGE_TAB_ID =
            ResourceLocation.fromNamespaceAndPath(HexieConstants.MOD_ID, "hexie_normalspeedpassagecarriagetab");

    private SectionedGridLayout unifiedLayout = SectionedGridLayout.EMPTY;
    private float savedScroll = 0.0F;
    private List<ItemStack> appliedItems = List.of();
    private boolean initialized;

    void ensureMapping() {
        if (initialized) {
            return;
        }
        CreativeCatalog catalog = CreativeCatalog.get();
        CreativeCatalog.TabSpec tabSpec = catalog.tab(CARRIAGE_TAB_ID);
        List<CreativeCatalog.SubTabSpec> subTabs = tabSpec != null ? tabSpec.subTabs() : List.of();
        unifiedLayout = subTabs.isEmpty()
                ? SectionedGridLayout.EMPTY
                : catalog.buildContinuousSubTabLayout(subTabs);
        initialized = true;
    }

    void resetSession() {
        savedScroll = 0.0F;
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
        appliedItems = new ArrayList<>(menu.items);
    }

    SectionedGridLayout activeLayout() {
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
