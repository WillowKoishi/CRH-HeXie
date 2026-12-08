package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.station.facilities.StationFacilities;

/** Sliding electric platform screen door BlockEntity tracking smooth horizontal slide offset. */
public class ElectricFenceDoorEntity extends BlockEntity {
    public float xOffset = 0.0f;

    public ElectricFenceDoorEntity(BlockPos pos, BlockState state) {
        super(NeoForgeStationRegistries.ELECTRIC_FENCE_DOOR_BE.get(), pos, state);
    }

    public float stepOffset(boolean open) {
        xOffset = StationFacilities.ElectricFenceDoorAnimator.step(xOffset, open);
        return xOffset;
    }
}
