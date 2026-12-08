package willow.train.hexie.mc.forge1201.station;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Sliding electric platform screen door BlockEntity tracking smooth horizontal slide offset. */
public class ElectricFenceDoorEntity extends BlockEntity {
    public float xOffset = 0.0f;

    public ElectricFenceDoorEntity(BlockPos pos, BlockState state) {
        super(ForgeStationRegistries.ELECTRIC_FENCE_DOOR_BE.get(), pos, state);
    }
}
