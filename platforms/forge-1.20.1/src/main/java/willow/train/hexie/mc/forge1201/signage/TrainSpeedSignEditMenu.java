package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.entity.BlockEntity;
import willow.train.hexie.mc.forge1201.base.BlockEntityEditMenu;

/** Menu for editing a {@link TrainSpeedSignEntity} (supports both static world blocks and moving carriages). */
public class TrainSpeedSignEditMenu extends BlockEntityEditMenu<TrainSpeedSignEntity> {
    public final BlockPos pos;
    public final TrainSpeedSignEntity blockEntity;

    public TrainSpeedSignEditMenu(int id, Inventory inv, FriendlyByteBuf extraData) {
        super(ForgeSignageRegistries.TRAIN_SPEED_SIGN_EDIT_MENU.get(), id, inv, extraData, TrainSpeedSignEntity.class);
        this.blockEntity = this.target;
        this.pos = this.blockEntity != null ? this.blockEntity.getBlockPos() : BlockPos.ZERO;
    }

    public TrainSpeedSignEditMenu(int id, Inventory inv, BlockEntity entity) {
        super(ForgeSignageRegistries.TRAIN_SPEED_SIGN_EDIT_MENU.get(), id, entity, TrainSpeedSignEntity.class);
        this.blockEntity = this.target;
        this.pos = this.blockEntity != null ? this.blockEntity.getBlockPos() : BlockPos.ZERO;
    }
}
