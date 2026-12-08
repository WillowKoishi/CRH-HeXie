package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.carbody.LegacyPartLayout;
import willow.train.hexie.mc.neoforge1211.carbody.SideMirrorBlockBase;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayColumn;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayMount;

/** Railway right-of-way green safety fence ({@code hexie:green_fence} type 0, {@code hexie:green_fence_45} type 1). */
public class GreenInsulationFenceBlock extends SideMirrorBlockBase {
    private final int variantType;

    public GreenInsulationFenceBlock(BlockBehaviour.Properties properties, int variantType) {
        super(properties);
        this.variantType = variantType;
        registerDefaultState(this.stateDefinition.any()
                .setValue(LegacyPartLayout.OCCUPIED, false)
                .setValue(FACING, Direction.NORTH)
                .setValue(HINGE, DoorHingeSide.LEFT)
                .setValue(PanelDisplayMount.PROPERTY, PanelDisplayMount.NONE)
                .setValue(PanelDisplayColumn.PROPERTY, PanelDisplayColumn.ROOT));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(PanelDisplayMount.PROPERTY, PanelDisplayColumn.PROPERTY);
    }

    public final int variantType() { return variantType; }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FacilityCollision.ForGreenInsulationFenceBlock.getShape(variantType, state);
    }
}
