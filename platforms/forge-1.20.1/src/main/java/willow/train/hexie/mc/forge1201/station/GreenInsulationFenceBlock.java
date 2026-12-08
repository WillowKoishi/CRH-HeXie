package willow.train.hexie.mc.forge1201.station;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.forge1201.carbody.LegacyPartLayout;
import willow.train.hexie.mc.forge1201.carbody.SideMirrorBlockBase;

/** Railway right-of-way green safety fence ({@code hexie:green_fence} type 0, {@code hexie:green_fence_45} type 1). */
public class GreenInsulationFenceBlock extends SideMirrorBlockBase {
    private final int variantType;

    public GreenInsulationFenceBlock(BlockBehaviour.Properties properties, int variantType) {
        super(properties);
        this.variantType = variantType;
        registerDefaultState(this.stateDefinition.any()
                .setValue(LegacyPartLayout.OCCUPIED, false)
                .setValue(FACING, Direction.NORTH)
                .setValue(HINGE, DoorHingeSide.LEFT));
    }

    public int variantType() { return variantType; }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FacilityCollision.ForGreenInsulationFenceBlock.getShape(variantType, state);
    }
}
