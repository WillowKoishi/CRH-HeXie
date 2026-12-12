package willow.train.hexie.mc.neoforge1211.builder;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.world.ContainerListener;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

/** A single, temporary player-owned media slot. Always return the actual input on close. */
public abstract class MediaSlotMenu extends AbstractContainerMenu {
    private final Block table;
    private final BlockPos tablePos;
    private final ContainerLevelAccess access;
    private final SimpleContainer mediaContainer;

    protected MediaSlotMenu(MenuType<?> type, Block table, int containerId, Inventory playerInv, BlockPos tablePos,
                            ContainerLevelAccess access, int slotX, int slotY, int invX, int invY) {
        super(type, containerId);
        this.table = table;
        this.tablePos = Objects.requireNonNull(tablePos, "tablePos").immutable();
        this.access = access != null ? access : createAccess(playerInv, this.tablePos);
        SimpleContainer input = new SimpleContainer(1);
        this.mediaContainer = input;
        input.addListener(changed -> mediaChanged(playerInv.player));

        addSlot(new Slot(mediaContainer, 0, slotX, slotY) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return stack.getItem() instanceof HarmonyMediaItem;
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }
        });

        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(playerInv, col + row * 9 + 9, invX + col * 18, invY + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(playerInv, col, invX + col * 18, invY + 56));
        }
    }

    protected static ContainerLevelAccess createAccess(Inventory playerInv, BlockPos pos) {
        if (playerInv != null && playerInv.player != null && playerInv.player.level() != null && pos != null) {
            return ContainerLevelAccess.create(playerInv.player.level(), pos.immutable());
        }
        return ContainerLevelAccess.NULL;
    }

    protected void mediaChanged(Player player) {}

    public BlockPos tablePos() { return tablePos; }

    public ItemStack mediaStack() { return mediaContainer.getItem(0); }

    public void setMediaStack(ItemStack stack) {
        mediaContainer.setItem(0, stack);
    }

    /** Initialize once and follow slot updates, including menu sync and quick moves. */
    void observeMedia(ContainerListener listener) {
        mediaContainer.addListener(listener);
        listener.containerChanged(mediaContainer);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (index == 0) {
            if (!moveItemStackTo(stack, 1, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            if (!(stack.getItem() instanceof HarmonyMediaItem)) return ItemStack.EMPTY;
            if (!moveItemStackTo(stack, 0, 1, false)) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        if (stack.getCount() == copy.getCount()) return ItemStack.EMPTY;
        slot.onTake(player, stack);
        return copy;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (access == ContainerLevelAccess.NULL) {
            if (player != null && player.level() != null && !player.level().isClientSide) {
                clearContainer(player, mediaContainer);
            }
        } else {
            access.execute((level, pos) -> {
                if (!level.isClientSide) {
                    clearContainer(player, mediaContainer);
                }
            });
        }
    }

    @Override
    public boolean stillValid(Player player) {
        if (player == null || player.level() == null || player.isSpectator()) return false;
        if (!access.evaluate((level, pos) -> level == player.level() && level.isLoaded(pos), false)) {
            return false;
        }
        return stillValid(access, player, table);
    }
}
