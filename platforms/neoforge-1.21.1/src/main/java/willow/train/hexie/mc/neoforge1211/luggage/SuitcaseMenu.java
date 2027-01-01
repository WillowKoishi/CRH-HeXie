package willow.train.hexie.mc.neoforge1211.luggage;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * 18-slot (2x9) suitcase container menu using vanilla {@link MenuType#GENERIC_9x2} for seamless
 * multiplayer compatibility while strictly blocking nested containers in both click and shift-click.
 */
public final class SuitcaseMenu extends AbstractContainerMenu {
    public static final int ROWS = 2;
    public static final int COLS = 9;
    public static final int SLOTS = ROWS * COLS;

    private final Container container;

    public SuitcaseMenu(int syncId, Inventory playerInv, Container container) {
        super(MenuType.GENERIC_9x2, syncId);
        checkContainerSize(container, SLOTS);
        this.container = container;
        container.startOpen(playerInv.player);

        int yOffset = (ROWS - 4) * 18;
        for (int row = 0; row < ROWS; row++) {
            for (int col = 0; col < COLS; col++) {
                addSlot(new SuitcaseSlot(container, col + row * COLS, 8 + col * 18, 18 + row * 18));
            }
        }
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(playerInv, col + row * 9 + 9, 8 + col * 18, 103 + row * 18 + yOffset));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(playerInv, col, 8 + col * 18, 161 + yOffset));
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return container.stillValid(player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack result = ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (slot != null && slot.hasItem()) {
            ItemStack current = slot.getItem();
            result = current.copy();
            if (index < SLOTS) {
                if (!moveItemStackTo(current, SLOTS, slots.size(), true)) {
                    return ItemStack.EMPTY;
                }
            } else {
                if (SuitcaseDataComponents.isForbiddenNestedContainer(current)) {
                    return ItemStack.EMPTY;
                }
                if (!moveItemStackTo(current, 0, SLOTS, false)) {
                    return ItemStack.EMPTY;
                }
            }
            if (current.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
        }
        return result;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        container.stopOpen(player);
    }

    private static final class SuitcaseSlot extends Slot {
        SuitcaseSlot(Container container, int slot, int x, int y) {
            super(container, slot, x, y);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return !SuitcaseDataComponents.isForbiddenNestedContainer(stack) && container.canPlaceItem(getSlotIndex(), stack);
        }
    }
}
