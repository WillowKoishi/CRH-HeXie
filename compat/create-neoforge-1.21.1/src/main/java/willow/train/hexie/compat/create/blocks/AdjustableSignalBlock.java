package willow.train.hexie.compat.create.blocks;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.trains.signal.SignalBlock;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/** Track-aligned and fine-angle-adjustable color-light signal block. */
public class AdjustableSignalBlock extends ThroughSignalBlock {
    public AdjustableSignalBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        // Create uses SignalBlock.TYPE to restore signal mode when a track point is recreated.
        builder.add(SignalBlock.TYPE);
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return simpleCodec(AdjustableSignalBlock::new);
    }

    @Override
    public BlockEntityType<? extends ThroughSignalBlockEntity> getBlockEntityType() {
        return SemaphoreEntityInit.ADJUSTABLE_SEMAPHORE.get();
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        if (context.getLevel().getBlockEntity(context.getClickedPos()) instanceof AdjustableSignalBlockEntity signal
                && context.getPlayer() != null && context.getPlayer().mayBuild()
                && !context.getLevel().isClientSide) {
            signal.orientation.rotateQuarterTurn();
        }
        return InteractionResult.SUCCESS;
    }
}
