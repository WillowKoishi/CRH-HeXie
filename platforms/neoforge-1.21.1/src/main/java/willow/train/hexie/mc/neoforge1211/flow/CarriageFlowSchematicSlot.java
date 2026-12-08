package willow.train.hexie.mc.neoforge1211.flow;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Verbatim CarriageFlow portable prefab media/schematic dispenser slot mounted at {@code (173, 112)}
 * by reusing creative slot 0 without shifting vanilla hotbar slot indices.
 */
final class CarriageFlowSchematicSlot {
    static final int SCHEMATIC_X = 173;
    static final int SCHEMATIC_Y = 112;

    private final CarriageFlowView view;
    private Slot originalSchematicSlot;
    private Slot schematicSlot;
    private ItemStack schematicPrototype;
    private ItemStack schematicStack = ItemStack.EMPTY;

    CarriageFlowSchematicSlot(CarriageFlowView view) {
        this.view = view;
    }

    void syncSchematicSlot() {
        var menu = view.host.getMenu();
        if (menu.slots.isEmpty()) return;
        if (schematicSlot == null || menu.slots.getFirst() != schematicSlot) {
            restoreSchematicSlot();
            Slot original = menu.slots.getFirst();
            originalSchematicSlot = original;
            schematicSlot = new Slot(original.container, original.getContainerSlot(), SCHEMATIC_X, SCHEMATIC_Y) {
                @Override public boolean mayPlace(ItemStack stack) { return original.mayPlace(stack); }
                @Override public boolean mayPickup(Player player) { return original.mayPickup(player); }
            };
            schematicSlot.index = original.index;
            menu.slots.set(0, schematicSlot);
        }
        ItemStack schematic = view.selectedSchematic();
        if (schematicPrototype != schematic) {
            schematicPrototype = schematic;
            schematicStack = schematic.copy();
        }
        if (menu.items.size() != 1 || menu.items.getFirst() != schematicStack) {
            menu.items.clear();
            menu.items.add(schematicStack);
            menu.scrollTo(0);
        } else if (schematicSlot.getItem() != schematicStack) {
            // Palette screens share vanilla's creative container with this parent.
            // Refresh only this cell while rendering the parent behind a palette.
            schematicSlot.set(schematicStack);
        }
    }

    boolean isSchematicSlot(Slot slot) {
        return slot != null && slot == schematicSlot;
    }

    void restoreSchematicSlot() {
        if (originalSchematicSlot != null && !view.host.getMenu().slots.isEmpty()
                && view.host.getMenu().slots.getFirst() == schematicSlot) {
            view.host.getMenu().slots.set(0, originalSchematicSlot);
        }
        originalSchematicSlot = null;
        schematicSlot = null;
    }
}
