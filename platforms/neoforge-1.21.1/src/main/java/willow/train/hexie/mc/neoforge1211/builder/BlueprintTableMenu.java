package willow.train.hexie.mc.neoforge1211.builder;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * MC 1.21.1 native container menu for the Blueprint Table (蓝图台) supporting bidirectional
 * {@code hexie_blueprints/*.crh} export and import onto Harmony Floppy / Harmony Magneto-Optical Disc.
 */
public final class BlueprintTableMenu extends AbstractContainerMenu {
    public static final int GUI_WIDTH = 348;
    public static final int GUI_HEIGHT = 264;
    public static final int MEDIA_SLOT_X = 245;
    public static final int MEDIA_SLOT_Y = 227;
    public static final int INV_START_X = 93;
    public static final int INV_START_Y = 134;
    public static final int HOTBAR_OFFSET_Y = 56;

    private final BlockPos tablePos;
    private final ContainerLevelAccess access;
    private final Container mediaContainer;

    public BlueprintTableMenu(int containerId, Inventory playerInv, FriendlyByteBuf extraData) {
        this(containerId, playerInv, extraData.readBlockPos());
    }

    public BlueprintTableMenu(int containerId, Inventory playerInv, BlockPos tablePos) {
        this(containerId, playerInv, tablePos, createAccess(playerInv, tablePos));
    }

    public BlueprintTableMenu(int containerId, Inventory playerInv, BlockPos tablePos, ContainerLevelAccess access) {
        super(NeoForgeBuilderRegistries.BLUEPRINT_TABLE_MENU.get(), containerId);
        this.tablePos = Objects.requireNonNull(tablePos, "tablePos").immutable();
        this.access = access != null ? access : createAccess(playerInv, this.tablePos);
        this.mediaContainer = new SimpleContainer(1);

        addSlot(new Slot(mediaContainer, 0, MEDIA_SLOT_X, MEDIA_SLOT_Y) {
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
                addSlot(new Slot(playerInv, col + row * 9 + 9, INV_START_X + col * 18, INV_START_Y + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(playerInv, col, INV_START_X + col * 18, INV_START_Y + HOTBAR_OFFSET_Y));
        }
    }

    private static ContainerLevelAccess createAccess(Inventory playerInv, BlockPos pos) {
        if (playerInv != null && playerInv.player != null && playerInv.player.level() != null && pos != null) {
            return ContainerLevelAccess.create(playerInv.player.level(), pos.immutable());
        }
        return ContainerLevelAccess.NULL;
    }

    public BlockPos tablePos() { return tablePos; }

    public ItemStack mediaStack() { return mediaContainer.getItem(0); }

    public void setMediaStack(ItemStack stack) {
        mediaContainer.setItem(0, stack);
        mediaContainer.setChanged();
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
        return stillValid(access, player, NeoForgeBuilderRegistries.BLUEPRINT_TABLE.get());
    }
}
