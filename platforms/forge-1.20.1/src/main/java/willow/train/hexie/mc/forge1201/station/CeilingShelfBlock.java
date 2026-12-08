package willow.train.hexie.mc.forge1201.station;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.forge1201.carbody.HorizontalBlockBase;

/** Illuminated overhead luggage rack ({@code hexie:ceilin_shelf}, light level 12). */
public class CeilingShelfBlock extends HorizontalBlockBase {
    public CeilingShelfBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FacilityCollision.ForCeilingShelfBlock.getShape(state, level, pos, context);
    }
}
