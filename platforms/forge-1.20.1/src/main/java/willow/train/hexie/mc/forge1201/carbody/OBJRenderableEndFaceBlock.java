package willow.train.hexie.mc.forge1201.carbody;

import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.forge1201.base.HexieWrenchable;

/**
 * Z7 OBJ-rendered carriage end-face block with verbatim 9-box closed and 18-box open collision shapes.
 */
public class OBJRenderableEndFaceBlock extends BaseEntityBlock implements HexieWrenchable {
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty OPEN = DoorBlock.OPEN;
    public static final EnumProperty<Half> HALF = BlockStateProperties.HALF;
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    private static final VoxelShape NORTH_AABB = Shapes.or(
            Block.box(-16, -16, -1, 32, 21, 1),
            Block.box(-1, 17.75, -7.975, 17, 19, -1),
            Block.box(15.2, -14, -7.975, 17.2, 18, -1),
            Block.box(0, -16, -7.7, 2, -11, -1.25),
            Block.box(-1.2, -14, -7.975, 0.8, 18, -1),
            Block.box(-1, -16, -7.75, 17, -14, -6.15),
            Block.box(-1, -16, -6.375, 17, -14, 1),
            Block.box(1, 18, -1, 15, 21, 1),
            Block.box(14, -16, -7.7, 16, -11, -1.25));
    private static final VoxelShape SOUTH_AABB = Shapes.or(
            Block.box(-16, -16, 15, 32, 21, 17),
            Block.box(-1, 17.75, 17, 17, 19, 23.975),
            Block.box(-1.2, -14, 17, 0.8, 18, 23.975),
            Block.box(14, -16, 17.25, 16, -11, 23.7),
            Block.box(15.2, -14, 17, 17.2, 18, 23.975),
            Block.box(-1, -16, 22.15, 17, -14, 23.75),
            Block.box(-1, -16, 15, 17, -14, 22.375),
            Block.box(1, 18, 15, 15, 21, 17),
            Block.box(0, -16, 17.25, 2, -11, 23.7));
    private static final VoxelShape EAST_AABB = Shapes.or(
            Block.box(15, -16, -16, 17, 21, 32),
            Block.box(17, 17.75, -1, 23.975, 19, 17),
            Block.box(17, -14, 15.2, 23.975, 18, 17.2),
            Block.box(17.25, -16, 0, 23.7, -11, 2),
            Block.box(17, -14, -1.2, 23.975, 18, 0.8),
            Block.box(22.15, -16, -1, 23.75, -14, 17),
            Block.box(15, -16, -1, 22.375, -14, 17),
            Block.box(15, 18, 1, 17, 21, 15),
            Block.box(17.25, -16, 14, 23.7, -11, 16));
    private static final VoxelShape WEST_AABB = Shapes.or(
            Block.box(-1, -16, -16, 1, 21, 32),
            Block.box(-7.975, 17.75, -1, -1, 19, 17),
            Block.box(-7.975, -14, -1.2, -1, 18, 0.8),
            Block.box(-7.699999999999999, -16, 14, -1.25, -11, 16),
            Block.box(-7.975, -14, 15.2, -1, 18, 17.2),
            Block.box(-7.75, -16, -1, -6.15, -14, 17),
            Block.box(-6.375, -16, -1, 1, -14, 17),
            Block.box(-1, 18, 1, 1, 21, 15),
            Block.box(-7.7, -16, 0, -1.25, -11, 2));

    private static final VoxelShape NORTH_OPEN = Shapes.or(
            Block.box(15, -16, -1, 32, 21, 1), Block.box(-16, -16, -1, 1, 21, 1),
            Block.box(1, 18, -1, 15, 21, 1), Block.box(-1, 17.75, -7.975, 17, 19, -1),
            Block.box(15.2, -14, -7.975, 17.2, 18, -1), Block.box(0, -16, -7.7, 2, -11, -1.25),
            Block.box(-1.2, -14, -7.975, 0.8, 18, -1), Block.box(-1, -16, -7.75, 17, -14, -6.15),
            Block.box(-1, -16, -6.375, 17, -14, 1), Block.box(14, -16, -7.7, 16, -11, -1.25),
            Block.box(-6, -14, 1, 1, 1, 2), Block.box(-4.75, 15, 1, -0.25, 18, 2),
            Block.box(-0.25, 1, 1, 1, 18, 2), Block.box(-6, 1, 1, -4.75, 18, 2),
            Block.box(15, -14, 1, 22, 1, 2), Block.box(16.25, 15, 1, 20.75, 18, 2),
            Block.box(15, 1, 1, 16.25, 18, 2), Block.box(20.75, 1, 1, 22, 18, 2));
    private static final VoxelShape WEST_OPEN = Shapes.or(
            Block.box(-1, -16, -16, 1, 21, 1), Block.box(-1, -16, 15, 1, 21, 32),
            Block.box(-1, 18, 1, 1, 21, 15), Block.box(-7.975, 17.75, -1, -1, 19, 17),
            Block.box(-7.975, -14, -1.2, -1, 18, 0.8), Block.box(-7.7, -16, 14, -1.25, -11, 16),
            Block.box(-7.975, -14, 15.2, -1, 18, 17.2), Block.box(-7.75, -16, -1, -6.15, -14, 17),
            Block.box(-6.375, -16, -1, 1, -14, 17), Block.box(-7.7, -16, 0, -1.25, -11, 2),
            Block.box(1, -14, 15, 2, 1, 22), Block.box(1, 15, 16.25, 2, 18, 20.75),
            Block.box(1, 1, 15, 2, 18, 16.25), Block.box(1, 1, 20.75, 2, 18, 22),
            Block.box(1, -14, -6, 2, 1, 1), Block.box(1, 15, -4.75, 2, 18, -0.25),
            Block.box(1, 1, -0.25, 2, 18, 1), Block.box(1, 1, -6, 2, 18, -4.75));
    private static final VoxelShape SOUTH_OPEN = Shapes.or(
            Block.box(-16, -16, 15, 1, 21, 17), Block.box(15, -16, 15, 32, 21, 17),
            Block.box(1, 18, 15, 15, 21, 17), Block.box(-1, 17.75, 17, 17, 19, 23.975),
            Block.box(-1.2, -14, 17, 0.8, 18, 23.975), Block.box(14, -16, 17.25, 16, -11, 23.7),
            Block.box(15.2, -14, 17, 17.2, 18, 23.975), Block.box(-1, -16, 22.15, 17, -14, 23.75),
            Block.box(-1, -16, 15, 17, -14, 22.375), Block.box(0, -16, 17.25, 2, -11, 23.7),
            Block.box(15, -14, 14, 22, 1, 15), Block.box(16.25, 15, 14, 20.75, 18, 15),
            Block.box(15, 1, 14, 16.25, 18, 15), Block.box(20.75, 1, 14, 22, 18, 15),
            Block.box(-6, -14, 14, 1, 1, 15), Block.box(-4.75, 15, 14, -0.25, 18, 15),
            Block.box(-0.25, 1, 14, 1, 18, 15), Block.box(-6, 1, 14, -4.75, 18, 15));
    private static final VoxelShape EAST_OPEN = Shapes.or(
            Block.box(15, -16, 15, 17, 21, 32), Block.box(15, -16, -16, 17, 21, 1),
            Block.box(15, 18, 1, 17, 21, 15), Block.box(17, 17.75, -1, 23.975, 19, 17),
            Block.box(17, -14, 15.2, 23.975, 18, 17.2), Block.box(17.25, -16, 0, 23.7, -11, 2),
            Block.box(17, -14, -1.2, 23.975, 18, 0.8), Block.box(22.15, -16, -1, 23.75, -14, 17),
            Block.box(15, -16, -1, 22.375, -14, 17), Block.box(17.25, -16, 14, 23.7, -11, 16),
            Block.box(14, -14, -6, 15, 1, 1), Block.box(14, 15, -4.75, 15, 18, -0.25),
            Block.box(14, 1, -0.25, 15, 18, 1), Block.box(14, 1, -6, 15, 18, -4.75),
            Block.box(14, -14, 15, 15, 1, 22), Block.box(14, 15, 16.25, 15, 18, 20.75),
            Block.box(14, 1, 15, 15, 18, 16.25), Block.box(14, 1, 20.75, 15, 18, 22));

    private final DoorModelLocations doorModelLocations;
    public final boolean isRotateDoor;

    public OBJRenderableEndFaceBlock(BlockBehaviour.Properties properties,
                                     DoorModelLocations doorModelLocations,
                                     boolean isRotateDoor) {
        super(properties);
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(HALF, Half.BOTTOM)
                .setValue(POWERED, false)
                .setValue(WATERLOGGED, false));
        this.doorModelLocations = doorModelLocations;
        this.isRotateDoor = isRotateDoor;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN, HALF, POWERED, WATERLOGGED);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    public DoorModelLocations getDoorModelLocations() { return doorModelLocations; }
    public boolean isRotateDoor() { return isRotateDoor; }
    public boolean isOpen(BlockState state) { return state.getValue(OPEN); }

    private static VoxelShape shapeFor(BlockState state) {
        boolean open = state.getValue(OPEN);
        return switch (state.getValue(FACING)) {
            case NORTH -> open ? NORTH_OPEN : NORTH_AABB;
            case SOUTH -> open ? SOUTH_OPEN : SOUTH_AABB;
            case WEST -> open ? WEST_OPEN : WEST_AABB;
            default -> open ? EAST_OPEN : EAST_AABB;
        };
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapeFor(state);
    }

    @Override
    public VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return shapeFor(state);
    }

    public static Half getHinge(BlockPlaceContext context) {
        return SideMirrorBlockBase.getHinge(context) == DoorHingeSide.LEFT ? Half.BOTTOM : Half.TOP;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        FluidState fluid = context.getLevel().getFluidState(context.getClickedPos());
        return defaultBlockState()
                .setValue(FACING, context.getHorizontalDirection())
                .setValue(HALF, getHinge(context))
                .setValue(OPEN, false)
                .setValue(POWERED, false)
                .setValue(WATERLOGGED, fluid.getType() == Fluids.WATER);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new OBJRenderableEndFaceEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return createTickerHelper(type, ForgeCarbodyRegistries.OBJ_RENDERABLE_END_FACE_BE.get(),
                (world, pos, current, entity) -> entity.tick());
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        BlockState next = state.cycle(OPEN);
        level.setBlock(pos, next, 10);
        level.gameEvent(player, next.getValue(OPEN) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
        level.playSound(player, pos,
                next.getValue(OPEN) ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE,
                SoundSource.BLOCKS, 10.0f, 10.0f);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
