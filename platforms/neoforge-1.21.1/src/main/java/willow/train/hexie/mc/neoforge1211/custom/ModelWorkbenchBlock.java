package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorOrientation;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.custom.workbench.WorkbenchTransform;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** Model Workbench ("忘了") anchor block supporting redstone/click door toggle &amp; cross-block colliders. */
public class ModelWorkbenchBlock extends Block implements EntityBlock {
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<Half> HALF = BlockStateProperties.HALF;
    public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;
    public static final BooleanProperty FACING_ENABLED = BooleanProperty.create("facing_enabled");
    public static final BooleanProperty HALF_ENABLED = BooleanProperty.create("half_enabled");
    public static final BooleanProperty MIRROR_ENABLED = BooleanProperty.create("mirror_enabled");
    private static final VoxelShape DEFAULT_INTERACT_SHAPE = Block.box(3, 3, 3, 13, 13, 13);

    public ModelWorkbenchBlock(Properties properties) {
        super(properties.noOcclusion().dynamicShape().forceSolidOn());
        this.registerDefaultState(withOrientation(this.stateDefinition.any()
                .setValue(OPEN, false).setValue(POWERED, false), AnchorOrientation.DEFAULT));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(OPEN, POWERED, FACING, HALF, HINGE, FACING_ENABLED, HALF_ENABLED, MIRROR_ENABLED);
    }

    public static AnchorOrientation orientation(@Nullable BlockState state) {
        if (state == null || !(state.getBlock() instanceof ModelWorkbenchBlock)) return AnchorOrientation.DEFAULT;
        return new AnchorOrientation(NeoForgeLevelBlockSpace.toFace(state.getValue(FACING)),
                state.getValue(HALF) == Half.TOP, state.getValue(HINGE) == DoorHingeSide.RIGHT,
                state.getValue(FACING_ENABLED), state.getValue(HALF_ENABLED), state.getValue(MIRROR_ENABLED));
    }

    public static BlockState withOrientation(BlockState state, AnchorOrientation orientation) {
        return state.setValue(FACING, NeoForgeLevelBlockSpace.toDirection(orientation.facing()))
                .setValue(HALF, orientation.topHalf() ? Half.TOP : Half.BOTTOM)
                .setValue(HINGE, orientation.rightSide() ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT)
                .setValue(FACING_ENABLED, orientation.facingEnabled())
                .setValue(HALF_ENABLED, orientation.halfEnabled())
                .setValue(MIRROR_ENABLED, orientation.mirrorEnabled());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        AnchorOrientation source = ModelWorkbenchItem.readSourceOrientation(ctx.getItemInHand());
        Direction facing = source.facingEnabled() ? ctx.getHorizontalDirection().getOpposite()
                : NeoForgeLevelBlockSpace.toDirection(source.facing());
        boolean top = source.halfEnabled() ? clickedTop(ctx) : source.topHalf();
        boolean right = source.mirrorEnabled() ? clickedRight(ctx, facing) : source.rightSide();
        return withOrientation(defaultBlockState(), new AnchorOrientation(NeoForgeLevelBlockSpace.toFace(facing),
                top, right, source.facingEnabled(), source.halfEnabled(), source.mirrorEnabled()));
    }

    private static boolean clickedTop(BlockPlaceContext ctx) {
        Direction clicked = ctx.getClickedFace();
        return clicked == Direction.DOWN
                || (clicked != Direction.UP && ctx.getClickLocation().y - ctx.getClickedPos().getY() > 0.5);
    }

    private static boolean clickedRight(BlockPlaceContext ctx, Direction facing) {
        // The block faces the viewer. Use the same frame for a fixed facing, regardless of player yaw.
        Direction right = facing.getOpposite().getClockWise();
        BlockPos pos = ctx.getClickedPos();
        double dx = ctx.getClickLocation().x - pos.getX() - 0.5;
        double dz = ctx.getClickLocation().z - pos.getZ() - 0.5;
        return dx * right.getStepX() + dz * right.getStepZ() > 0;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) return;
        if (!(level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be)) return;
        var tag = ModelWorkbenchItem.copiedSceneTag(stack);
        if (tag == null) return;
        SceneConfig copied = WorkbenchNbtCodec.readScene(tag);
        if (copied.isEmpty()) return;
        be.setConfig(WorkbenchTransform.forPlacement(copied,
                ModelWorkbenchItem.readSourceOrientation(tag), orientation(state)));
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        ItemStack model = configuredStack(state, level, pos);
        return model.isEmpty() ? super.getCloneItemStack(state, target, level, pos, player) : model;
    }

    ItemStack configuredStack(BlockState state, LevelReader level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be) || be.config().isEmpty()) {
            return ItemStack.EMPTY;
        }
        return ModelWorkbenchItem.withConfig(asItem(), be.config(), orientation(state));
    }

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                       boolean willHarvest, FluidState fluid) {
        // Capture the scene before removal clears the block entity and its colliders.
        ItemStack drop = level instanceof ServerLevel && player.isCreative()
                ? configuredStack(state, level, pos) : ItemStack.EMPTY;
        boolean removed = super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
        if (removed && !drop.isEmpty()) popResource(level, pos, drop);
        return removed;
    }

    public static int facingToCwIndex(Direction dir) {
        if (dir == null) return 0;
        return switch (dir) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ModelWorkbenchBlockEntity(pos, state);
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be) {
            return be.anchorCellCollisionShape();
        }
        return Shapes.empty();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be) {
            VoxelShape s = be.anchorCellSelectionShape();
            if (!s.isEmpty()) return s;
            if (!be.config().allCollisionBoxesIncludingDoors().isEmpty()
                    && (context == null || !context.isHoldingItem(NeoForgeCustomRegistries.MODEL_WORKBENCH_ITEM.get()))) {
                return Shapes.empty();
            }
        }
        return DEFAULT_INTERACT_SHAPE;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.is(NeoForgeCustomRegistries.MODEL_WORKBENCH_ITEM.get())
                && !ModelWorkbenchItem.hasCopiedScene(stack)) {
            if (level.isClientSide) CustomClientHooks.openWorkbenchEditor(pos);
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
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
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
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
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level instanceof ServerLevel sl) {
            if (level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be) {
                be.removeAllCrossBlockColliders(sl);
            }
            FreePaintServerStore.releaseWorldCell(sl, pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }
}
