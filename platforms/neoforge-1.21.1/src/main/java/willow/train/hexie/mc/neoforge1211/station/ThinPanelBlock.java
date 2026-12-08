package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase;

/** Shared thin-panel block; thickness is expressed in sixteenths of a block. */
public class ThinPanelBlock extends HorizontalBlockBase {
    private final FacilityCollision.ForThinPanelBlock collisionShapes;

    public ThinPanelBlock(BlockBehaviour.Properties properties, double thickness) {
        super(properties);
        this.collisionShapes = new FacilityCollision.ForThinPanelBlock(thickness);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return collisionShapes.getShape(state, level, pos, context);
    }
}
