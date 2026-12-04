package willow.train.hexie.world.blocks.modelworkbench;

import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.world.blockentity.modelworkbench.ModelWorkbenchBlockEntity;
import willow.train.hexie.world.blockentity.modelworkbench.ModelWorkbenchColliderBlockEntity;

/**
 * Invisible cross-block collision proxy automatically spawned and cleaned up by {@link ModelWorkbenchBlockEntity}
 * whenever custom collision boxes extend beyond the anchor 1x1x1 block cell.
 * Works natively for both world physics and Create contraption colliders.
 */
public class ModelWorkbenchColliderBlock extends Block implements EntityBlock {
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;

    public ModelWorkbenchColliderBlock(Properties properties) {
        super(properties);
        this.registerDefaultState(this.stateDefinition.any().setValue(OPEN, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(OPEN);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ModelWorkbenchColliderBlockEntity(pos, state);
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity be) {
            return be.collisionShape(state.getValue(OPEN));
        }
        return Shapes.empty();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity be) {
            VoxelShape s = be.collisionShape(state.getValue(OPEN));
            if (!s.isEmpty()) return s;
        }
        return Shapes.empty();
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity proxy) {
            BlockPos anchor = proxy.anchorPos();
            if (anchor != null && !anchor.equals(pos)) {
                BlockState aState = level.getBlockState(anchor);
                if (aState.getBlock() instanceof ModelWorkbenchBlock
                        && level.getBlockEntity(anchor) instanceof ModelWorkbenchBlockEntity be
                        && be.config().hasDoorRoots()) {
                    if (!level.isClientSide) {
                        ModelWorkbenchBlock.toggleOpen(level, anchor, aState, !aState.getValue(ModelWorkbenchBlock.OPEN));
                    }
                    return InteractionResult.sidedSuccess(level.isClientSide);
                }
            }
        }
        return InteractionResult.PASS;
    }
}
