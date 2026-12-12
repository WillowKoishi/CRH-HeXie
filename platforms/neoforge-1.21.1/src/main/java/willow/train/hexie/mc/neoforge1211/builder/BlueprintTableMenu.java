package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerLevelAccess;

/**
 * MC 1.21.1 native container menu for the Blueprint Table (蓝图台) supporting bidirectional
 * {@code hexie_blueprints/*.crh} export and import onto Harmony Floppy / Harmony Magneto-Optical Disc.
 */
public final class BlueprintTableMenu extends MediaSlotMenu {
    public static final int GUI_WIDTH = 348;
    public static final int GUI_HEIGHT = 264;
    public static final int MEDIA_SLOT_X = 166;
    public static final int MEDIA_SLOT_Y = 227;
    public static final int INV_START_X = 93;
    public static final int INV_START_Y = 134;
    public static final int HOTBAR_OFFSET_Y = 56;

    public BlueprintTableMenu(int containerId, Inventory playerInv, FriendlyByteBuf extraData) {
        this(containerId, playerInv, extraData.readBlockPos());
    }

    public BlueprintTableMenu(int containerId, Inventory playerInv, BlockPos tablePos) {
        this(containerId, playerInv, tablePos, createAccess(playerInv, tablePos));
    }

    public BlueprintTableMenu(int containerId, Inventory playerInv, BlockPos tablePos, ContainerLevelAccess access) {
        super(NeoForgeBuilderRegistries.BLUEPRINT_TABLE_MENU.get(), NeoForgeBuilderRegistries.BLUEPRINT_TABLE.get(),
                containerId, playerInv, tablePos, access, MEDIA_SLOT_X, MEDIA_SLOT_Y, INV_START_X, INV_START_Y);
    }
}
