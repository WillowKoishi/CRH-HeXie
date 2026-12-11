package willow.train.hexie.mc.neoforge1211.running;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.mc.neoforge1211.builder.CarriageAssemblyBenchBlockEntity;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Standalone MC 1.21.1 bogey block preserving exact {@link BogeyTuning} floor offset ({@code 10..30},
 * default {@code 20}, original {@code 24 -> 0.4074}), longitudinal offset ({@code -8..8 / 16}),
 * head-mounted shape semantics, and top-face Harmony Wrench {@link BogeySelectionMenu} opening
 * with ZERO Create dependencies.
 */
public final class StandaloneBogeyBlock extends Block implements EntityBlock, SimpleWaterloggedBlock {
    public static final EnumProperty<Direction.Axis> HORIZONTAL_AXIS = BlockStateProperties.HORIZONTAL_AXIS;
    public static final BooleanProperty HEAD_MOUNTED = BooleanProperty.create("head_mounted");
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    private static final VoxelShape HEAD_SHAPE = Shapes.box(0.0, 5.0 / 16.0, 0.0, 1.0, 1.0, 1.0);
    private final String defaultBogeyTypeId;
    private final NeoForgeRunningRegistries.BogeyFamily family;

    public StandaloneBogeyBlock(Properties properties) {
        this(properties, "hexie:cw2", NeoForgeRunningRegistries.BogeyFamily.STANDARD);
    }

    public StandaloneBogeyBlock(Properties properties, String defaultBogeyTypeId) {
        this(properties, defaultBogeyTypeId, NeoForgeRunningRegistries.BogeyFamily.STANDARD);
    }

    public StandaloneBogeyBlock(Properties properties, String defaultBogeyTypeId,
                                NeoForgeRunningRegistries.BogeyFamily family) {
        super(properties.dynamicShape());
        this.defaultBogeyTypeId = (defaultBogeyTypeId == null || defaultBogeyTypeId.isBlank()) ? "hexie:cw2" : defaultBogeyTypeId;
        this.family = family == null ? NeoForgeRunningRegistries.BogeyFamily.STANDARD : family;
        registerDefaultState(defaultBlockState()
                .setValue(HORIZONTAL_AXIS, Direction.Axis.X)
                .setValue(HEAD_MOUNTED, false)
                .setValue(WATERLOGGED, false));
    }

    public String defaultBogeyTypeId() {
        return defaultBogeyTypeId;
    }

    public NeoForgeRunningRegistries.BogeyFamily bogeyFamily() {
        return family;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HORIZONTAL_AXIS, HEAD_MOUNTED, WATERLOGGED);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction.Axis axis = CarriageAssemblyBenchBlockEntity
                .findContainingBenchAxis(context.getLevel(), context.getClickedPos())
                .orElse(context.getHorizontalDirection().getAxis());
        return defaultBlockState()
                .setValue(HORIZONTAL_AXIS, axis)
                .setValue(WATERLOGGED, context.getLevel().getFluidState(context.getClickedPos()).getType() == Fluids.WATER);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return switch (rotation) {
            case CLOCKWISE_90, COUNTERCLOCKWISE_90 -> state.cycle(HORIZONTAL_AXIS);
            default -> state;
        };
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
                                     LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (state.getValue(WATERLOGGED)) {
            level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        return super.updateShape(state, side, neighbor, level, pos, neighborPos);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new StandaloneBogeyBlockEntity(
                NeoForgeRunningRegistries.bogeyBeType(family), pos, state);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        // Bogey selection GUI is opened strictly by BogeyToolItem (NOT HarmonyWrenchItem).
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        boolean head = state.getValue(HEAD_MOUNTED);
        VoxelShape base = head ? HEAD_SHAPE : Shapes.block();
        if (!(level.getBlockEntity(pos) instanceof StandaloneBogeyBlockEntity be)) return base;
        if (!head) {
            // Keep floor collision strictly flush with the block cell; the bogey underneath shifts by -floorOffset.
            return base;
        }
        boolean xAxis = state.getValue(HORIZONTAL_AXIS) == Direction.Axis.X;
        Point3 shift = BogeyTuning.longitudinalDisplacement(xAxis, be.longitudinal());
        return base.move(shift.x(), 0.0, shift.z());
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(HEAD_MOUNTED) ? Shapes.empty() : getShape(state, level, pos, context);
    }
}
