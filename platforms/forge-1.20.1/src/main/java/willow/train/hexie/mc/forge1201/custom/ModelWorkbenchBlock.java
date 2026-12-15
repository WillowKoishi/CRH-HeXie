package willow.train.hexie.mc.forge1201.custom;

import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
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
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;

/** Model Workbench ("忘了") anchor block supporting redstone/click door toggle &amp; cross-block colliders. */
public class ModelWorkbenchBlock extends Block implements EntityBlock {
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    private static final VoxelShape DEFAULT_INTERACT_SHAPE = Block.box(3, 3, 3, 13, 13, 13);

    public ModelWorkbenchBlock(Properties properties) {
        super(properties.noOcclusion().dynamicShape().forceSolidOn());
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(OPEN, false)
                .setValue(POWERED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(OPEN, POWERED);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ModelWorkbenchBlockEntity(pos, state);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be) {
            return be.anchorCellCollisionShape();
        }
        return Shapes.empty();
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be) {
            VoxelShape s = be.anchorCellSelectionShape();
            if (!s.isEmpty()) return s;
            if (!be.config().allCollisionBoxesIncludingDoors().isEmpty()
                    && (context == null || !context.isHoldingItem(ForgeCustomRegistries.MODEL_WORKBENCH_ITEM.get()))) {
                return Shapes.empty();
            }
        }
        return DEFAULT_INTERACT_SHAPE;
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        if (stack.is(ForgeCustomRegistries.MODEL_WORKBENCH_ITEM.get()) || player.isShiftKeyDown()) {
            if (level.isClientSide) CustomClientHooks.openWorkbenchEditor(pos);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be && be.config().hasDoorRoots()) {
            List<CollisionBox> doorBoxes = be.config().doorCollisionBoxes(be.currentDoorProgress());
            if (!doorBoxes.isEmpty() && hit != null && !hitsDoorBox(pos, doorBoxes, hit)) {
                return InteractionResult.PASS;
            }
            if (!level.isClientSide) toggleOpen(level, pos, state, !state.getValue(OPEN));
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }

    static boolean hitsDoorBox(BlockPos anchorPos, List<CollisionBox> doorBoxes, BlockHitResult hit) {
        net.minecraft.world.phys.Vec3 loc = hit.getLocation();
        double lx = loc.x - anchorPos.getX();
        double ly = loc.y - anchorPos.getY();
        double lz = loc.z - anchorPos.getZ();
        double pad = 0.15;
        for (CollisionBox cb : doorBoxes) {
            if (lx >= cb.minX() - pad && lx <= cb.maxX() + pad
                    && ly >= cb.minY() - pad && ly <= cb.maxY() + pad
                    && lz >= cb.minZ() - pad && lz <= cb.maxZ() + pad) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
                                   BlockPos neighborPos, boolean movedByPiston) {
        if (level.isClientSide) return;
        boolean powered = level.hasNeighborSignal(pos);
        if (powered != state.getValue(POWERED)) {
            if (level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be && be.config().hasDoorRoots()) {
                BlockState next = state.setValue(POWERED, powered).setValue(OPEN, powered);
                level.setBlock(pos, next, Block.UPDATE_ALL);
                be.syncColliderOpenState((ServerLevel) level, powered);
            } else {
                level.setBlock(pos, state.setValue(POWERED, powered), Block.UPDATE_CLIENTS);
            }
        }
    }

    public static void toggleOpen(Level level, BlockPos pos, BlockState state, boolean open) {
        if (state.getValue(OPEN) == open) return;
        level.setBlock(pos, state.setValue(OPEN, open), Block.UPDATE_ALL);
        if (level instanceof ServerLevel sl && level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be) {
            be.syncColliderOpenState(sl, open);
        }
        level.playSound(null, pos,
                open ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE,
                SoundSource.BLOCKS, 0.7f, 1.0f);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level instanceof ServerLevel sl) {
            if (level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be) {
                be.removeAllCrossBlockColliders(sl);
                FreePaintServerStore.releaseHashes(be.config().referencedAssetHashes());
            }
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }
}
