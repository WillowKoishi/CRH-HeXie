package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase;

/** 22.5-degree sloped quartz angle block ({@code hexie:smooth_quartz_angle_22_up}). */
public class AngleBlock22 extends HorizontalBlockBase {
    public AngleBlock22(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FacilityCollision.ForAngleBlock22.getShape(state, level, pos, context);
    }
}
