package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

/** Ticket Vending Machine menu carrying the vendor BlockPos for {@code TicketVendorScreen}. */
public class TicketVendorMenu extends AbstractContainerMenu {
    public final BlockPos vendorPos;
    private final TicketVendorEntity vendor;

    public TicketVendorMenu(int containerId, Inventory inv, FriendlyByteBuf extraData) {
        this(containerId, inv, extraData.isReadable() ? extraData.readBlockPos() : BlockPos.ZERO,
                new SimpleContainerData(2));
    }

    private TicketVendorMenu(int containerId, Inventory inv, BlockPos pos, ContainerData data) {
        this(containerId, inv, inv.player.level().getBlockEntity(pos), pos, data);
    }

    public TicketVendorMenu(int containerId, Inventory inv, BlockEntity entity, ContainerData data) {
        this(containerId, inv, entity, entity != null ? entity.getBlockPos() : BlockPos.ZERO, data);
    }

    private TicketVendorMenu(int containerId, Inventory inv, BlockEntity entity, BlockPos pos, ContainerData data) {
        super(NeoForgeStationRegistries.TICKET_VENDOR_MENU.get(), containerId);
        this.vendorPos = pos.immutable();
        this.vendor = entity instanceof TicketVendorEntity tv ? tv : null;
    }

    public TicketVendorEntity vendor() { return vendor; }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        if (player.isSpectator() || !player.level().hasChunkAt(vendorPos)) return false;
        BlockEntity be = player.level().getBlockEntity(vendorPos);
        return be instanceof TicketVendorEntity && !be.isRemoved()
                && player.distanceToSqr(Vec3.atCenterOf(vendorPos)) <= 64.0;
    }
}
