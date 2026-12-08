package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.entity.BlockEntity;
import willow.train.hexie.mc.forge1201.base.BlockEntityEditMenu;

/** Menu for editing a {@link CarriageNoSignEntity} (supports both static world blocks and moving carriages). */
public class CarriageNoSignEditMenu extends BlockEntityEditMenu<CarriageNoSignEntity> {
    public final BlockPos pos;
    public final CarriageNoSignEntity blockEntity;

    public CarriageNoSignEditMenu(int id, Inventory inv, FriendlyByteBuf extraData) {
        super(ForgeSignageRegistries.CARRIAGE_NO_SIGN_EDIT_MENU.get(), id, inv, extraData, CarriageNoSignEntity.class);
        this.blockEntity = this.target;
        this.pos = this.blockEntity != null ? this.blockEntity.getBlockPos() : BlockPos.ZERO;
    }

    public CarriageNoSignEditMenu(int id, Inventory inv, BlockEntity entity) {
        super(ForgeSignageRegistries.CARRIAGE_NO_SIGN_EDIT_MENU.get(), id, entity, CarriageNoSignEntity.class);
        this.blockEntity = this.target;
        this.pos = this.blockEntity != null ? this.blockEntity.getBlockPos() : BlockPos.ZERO;
    }
}
