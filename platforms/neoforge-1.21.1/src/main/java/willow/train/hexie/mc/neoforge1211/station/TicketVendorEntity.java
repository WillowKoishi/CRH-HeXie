package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/** Ticket Vending Machine BlockEntity providing {@link TicketVendorMenu}. */
public class TicketVendorEntity extends BlockEntity implements MenuProvider {
    public TicketVendorEntity(BlockPos pos, BlockState state) {
        super(NeoForgeStationRegistries.TICKET_VENDOR_BE.get(), pos, state);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.hexie.ticket_vendor");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new TicketVendorMenu(containerId, playerInventory, this, new SimpleContainerData(2));
    }
}
