package willow.train.hexie.mc.neoforge1211.custom;

import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.custom.workbench.WorkbenchColliderPlanner;

/** Invisible cross-block collision proxy spawned and synced by {@link ModelWorkbenchBlockEntity}. */
public class ModelWorkbenchColliderBlock extends Block implements EntityBlock {
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;

    public ModelWorkbenchColliderBlock(Properties properties) {
        // Ensure every collider cell is breakable in survival with the same strength/sound as ModelWorkbenchBlock.
        super(properties.strength(1.5f, 3.0f).sound(SoundType.METAL).noOcclusion().dynamicShape().forceSolidOn());
        this.registerDefaultState(this.stateDefinition.any().setValue(OPEN, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(OPEN);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ModelWorkbenchColliderBlockEntity(pos, state);
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity proxy) {
            BlockPos anchor = proxy.anchorPos();
            if (anchor != null && level.getBlockEntity(anchor) instanceof ModelWorkbenchBlockEntity be
                    && !be.config().isEmpty()) {
                BlockState aState = level.getBlockState(anchor);
                Direction facing = aState.hasProperty(ModelWorkbenchBlock.FACING)
                        ? aState.getValue(ModelWorkbenchBlock.FACING) : Direction.NORTH;
                Half half = aState.hasProperty(ModelWorkbenchBlock.HALF)
                        ? aState.getValue(ModelWorkbenchBlock.HALF) : Half.BOTTOM;
                return ModelWorkbenchItem.withConfig(
                        NeoForgeCustomRegistries.MODEL_WORKBENCH_ITEM.get(), be.config(), facing, half);
            }
        }
        return new ItemStack(NeoForgeCustomRegistries.MODEL_WORKBENCH_ITEM.get());
    }

    @Override
    protected float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity proxy) {
            BlockPos anchor = proxy.anchorPos();
            if (anchor != null && !anchor.equals(pos)
                    && (!(level instanceof LevelReader lr) || lr.isAreaLoaded(anchor, 0))) {
                BlockState anchorState = level.getBlockState(anchor);
                if (anchorState.getBlock() instanceof ModelWorkbenchBlock) {
                    return anchorState.getDestroyProgress(player, level, anchor);
                }
            }
        }
        return NeoForgeCustomRegistries.MODEL_WORKBENCH.get().defaultBlockState()
                .getDestroyProgress(player, level, pos);
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity be) {
            return be.dynamicShape(level, state.getValue(OPEN));
        }
        return Shapes.empty();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity be) {
            VoxelShape s = be.dynamicShape(level, state.getValue(OPEN));
            if (!s.isEmpty()) return s;
        }
        return Shapes.empty();
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.is(NeoForgeCustomRegistries.MODEL_WORKBENCH_ITEM.get())
                && !ModelWorkbenchItem.hasCopiedScene(stack)
                && level.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity proxy) {
            BlockPos anchor = proxy.anchorPos();
            if (anchor != null) {
                if (level.isClientSide) CustomClientHooks.openWorkbenchEditor(anchor);
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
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
                    var doorBoxes = be.config().doorCollisionBoxes(be.currentDoorProgress());
                    if (!doorBoxes.isEmpty()) {
                        if (hit != null) {
                            if (!ModelWorkbenchBlock.hitsDoorBox(anchor, doorBoxes, hit)) {
                                return InteractionResult.PASS;
                            }
                        } else {
                            int dx = pos.getX() - anchor.getX();
                            int dy = pos.getY() - anchor.getY();
                            int dz = pos.getZ() - anchor.getZ();
                            if (WorkbenchColliderPlanner.clipToCell(doorBoxes, dx, dy, dz).isEmpty()) {
                                return InteractionResult.PASS;
                            }
                        }
                    }
                    if (!level.isClientSide) {
                        ModelWorkbenchBlock.toggleOpen(level, anchor, aState, !aState.getValue(ModelWorkbenchBlock.OPEN));
                    }
                    return InteractionResult.sidedSuccess(level.isClientSide);
                }
            }
        }
        return InteractionResult.PASS;
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (level instanceof ServerLevel sl && !ModelWorkbenchBlockEntity.isInternalColliderMutation()) {
            destroyOwningAnchor(sl, pos, !player.isCreative(), player);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock())
                && !movedByPiston
                && level instanceof ServerLevel sl
                && !ModelWorkbenchBlockEntity.isInternalColliderMutation()) {
            destroyOwningAnchor(sl, pos, true, null);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    private static void destroyOwningAnchor(ServerLevel sl, BlockPos colliderPos, boolean dropAnchor, @Nullable Player breaker) {
        if (!(sl.getBlockEntity(colliderPos) instanceof ModelWorkbenchColliderBlockEntity proxy)) return;
        BlockPos anchor = proxy.anchorPos();
        if (anchor == null || anchor.equals(colliderPos) || !sl.isLoaded(anchor)) return;
        BlockState anchorState = sl.getBlockState(anchor);
        if (!(anchorState.getBlock() instanceof ModelWorkbenchBlock)) return;
        if (breaker != null) {
            sl.destroyBlock(anchor, dropAnchor, breaker);
        } else {
            sl.destroyBlock(anchor, dropAnchor);
        }
    }
}
