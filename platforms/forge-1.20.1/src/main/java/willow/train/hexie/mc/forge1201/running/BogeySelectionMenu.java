package willow.train.hexie.mc.forge1201.running;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.HexieCore;
import willow.train.hexie.running.bogey.BogeyType;

/**
 * Standalone MC 1.20.1 Forge container menu for selecting registered {@link BogeyType}s from {@link HexieCore#bogeys()}.
 */
public final class BogeySelectionMenu extends AbstractContainerMenu {
    public static final int ACTION_HEIGHT_DEC = 10001;
    public static final int ACTION_HEIGHT_INC = 10002;
    public static final int ACTION_OFFSET_DEC = 10003;
    public static final int ACTION_OFFSET_INC = 10004;
    public static final int ACTION_TOGGLE_REV = 10005;

    private final BlockPos bogeyPos;
    private final List<BogeyType> catalog;
    private int initialSelection;

    public BogeySelectionMenu(int containerId, Inventory inv, FriendlyByteBuf extraData) {
        this(containerId, inv, extraData.readBlockPos());
    }

    public BogeySelectionMenu(int containerId, Inventory inv, BlockPos bogeyPos) {
        super(ForgeRunningRegistries.BOGEY_SELECTION_MENU.get(), containerId);
        this.bogeyPos = bogeyPos;
        this.catalog = HexieCore.bogeys().selectionCatalog();
        this.initialSelection = 0;
        if (inv.player.level().getBlockEntity(bogeyPos) instanceof StandaloneBogeyBlockEntity be) {
            String cur = be.bogeyTypeId();
            for (int i = 0; i < catalog.size(); i++) {
                if (catalog.get(i).id().toString().equals(cur)) {
                    this.initialSelection = i;
                    break;
                }
            }
        }
    }

    public BlockPos bogeyPos() { return bogeyPos; }
    public List<BogeyType> catalog() { return catalog; }
    public int initialSelection() { return initialSelection; }

    @Override
    public boolean clickMenuButton(Player player, int buttonId) {
        if (!(player.level().getBlockEntity(bogeyPos) instanceof StandaloneBogeyBlockEntity be)) {
            return false;
        }
        if (buttonId >= 0 && buttonId < catalog.size()) {
            be.setBogeyTypeId(catalog.get(buttonId).id().toString());
            return true;
        }
        return switch (buttonId) {
            case ACTION_HEIGHT_DEC -> { be.cycleFloorHeight(-1); yield true; }
            case ACTION_HEIGHT_INC -> { be.cycleFloorHeight(1); yield true; }
            case ACTION_OFFSET_DEC -> { be.cycleLongitudinal(-1); yield true; }
            case ACTION_OFFSET_INC -> { be.cycleLongitudinal(1); yield true; }
            case ACTION_TOGGLE_REV -> { be.toggleReversed(); yield true; }
            default -> false;
        };
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return player.distanceToSqr(bogeyPos.getX() + 0.5, bogeyPos.getY() + 0.5, bogeyPos.getZ() + 0.5) <= 64.0;
    }
}
