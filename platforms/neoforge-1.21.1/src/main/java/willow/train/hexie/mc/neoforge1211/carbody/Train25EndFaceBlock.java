package willow.train.hexie.mc.neoforge1211.carbody;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;

/**
 * Standard blockstate-rendered 25-series carriage end face ({@code end_face_25b/g/k/t/z_original*})
 * extending {@link TrapDoorBlock} with exact {@code facing/open/half/powered/waterlogged} states matching
 * original HeXie {@code Train25BGEndFaceBlock} (swing) and {@code Train25KTEndFaceBlock} (18-box sliding).
 */
public class Train25EndFaceBlock extends TrapDoorBlock implements HexieWrenchable {
    private final boolean sliding25kt;

    public Train25EndFaceBlock(BlockBehaviour.Properties properties) {
        this(properties, false);
    }

    public Train25EndFaceBlock(BlockBehaviour.Properties properties, boolean sliding25kt) {
        super(BlockSetType.OAK, properties);
        this.sliding25kt = sliding25kt;
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(HALF, Half.BOTTOM)
                .setValue(POWERED, false)
                .setValue(WATERLOGGED, false));
    }

    public boolean isSliding25kt() { return sliding25kt; }

    /** Exact horizontal left/right hinge heuristic from original {@code CarriagePlacement.ForTrain25BGEndFaceBlock.getHinge}. */
    public static Half horizontalHalf(BlockPlaceContext ctx) {
        BlockGetter level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        Direction direction = ctx.getHorizontalDirection();
        BlockPos above = pos.above();
        Direction ccw = direction.getCounterClockWise();
        Direction cw = direction.getClockWise();
        int score = (level.getBlockState(pos.relative(ccw)).isCollisionShapeFullBlock(level, pos.relative(ccw)) ? -1 : 0)
                + (level.getBlockState(above.relative(ccw)).isCollisionShapeFullBlock(level, above.relative(ccw)) ? -1 : 0)
                + (level.getBlockState(pos.relative(cw)).isCollisionShapeFullBlock(level, pos.relative(cw)) ? 1 : 0)
                + (level.getBlockState(above.relative(cw)).isCollisionShapeFullBlock(level, above.relative(cw)) ? 1 : 0);
        if (score < 0) return Half.BOTTOM;
        if (score > 0) return Half.TOP;
        int j = direction.getStepX();
        int k = direction.getStepZ();
        Vec3 hit = ctx.getClickLocation();
        double d0 = hit.x - pos.getX();
        double d1 = hit.z - pos.getZ();
        return (j >= 0 || !(d1 < 0.5D))
                && (j <= 0 || !(d1 > 0.5D))
                && (k >= 0 || !(d0 > 0.5D))
                && (k <= 0 || !(d0 < 0.5D))
                ? Half.BOTTOM : Half.TOP;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        FluidState fluid = ctx.getLevel().getFluidState(ctx.getClickedPos());
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection())
                .setValue(HALF, horizontalHalf(ctx))
                .setValue(OPEN, false)
                .setValue(POWERED, false)
                .setValue(WATERLOGGED, fluid.getType() == Fluids.WATER);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction facing, BlockState facingState,
                                     LevelAccessor level, BlockPos currentPos, BlockPos facingPos) {
        return state;
    }

    private VoxelShape resolveShape(BlockState state) {
        boolean open = state.getValue(OPEN);
        if (sliding25kt) {
            return PackCollisionShapes.get(
                    open ? PackCollisionShapes.ENDFACE_25KT_OPEN : PackCollisionShapes.ENDFACE_25KT_CLOSED,
                    state.getValue(FACING));
        }
        return PackCollisionShapes.get(
                open ? PackCollisionShapes.ENDFACE_25BG_OPEN : PackCollisionShapes.ENDFACE_25BG_CLOSED,
                state.getValue(FACING));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return resolveShape(state);
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return resolveShape(state);
    }

    private InteractionResult toggleDoor(BlockState state, Level level, BlockPos pos, Player player) {
        BlockState next = state.cycle(OPEN);
        level.setBlock(pos, next, 10);
        level.gameEvent(player, next.getValue(OPEN) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos,
                                   net.minecraft.world.level.block.Block neighborBlock, BlockPos neighborPos, boolean movedByPiston) {
        if (level.isClientSide) return;
        boolean powered = level.hasNeighborSignal(pos);
        if (powered != state.getValue(POWERED)) {
            if (state.getValue(OPEN) != powered) {
                state = state.setValue(OPEN, powered);
                level.gameEvent(null, powered ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            }
            level.setBlock(pos, state.setValue(POWERED, powered), 2);
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        return toggleDoor(state, level, pos, player);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (HexieWrenchable.isHarmonyWrench(stack)) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        InteractionResult r = toggleDoor(state, level, pos, player);
        return r.consumesAction() ? ItemInteractionResult.sidedSuccess(level.isClientSide) : ItemInteractionResult.FAIL;
    }
}
