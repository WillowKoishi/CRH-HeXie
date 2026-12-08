package willow.train.hexie.mc.forge1201.carbody;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.NotNull;

/**
 * Z7 roof pantograph block with verbatim 4-box raised and lowered collision shapes (zero CEE dependency).
 */
public class PantographBlock extends TrapDoorBlock {
    private static final VoxelShape LOWERED_AABB = Block.box(0, 0, 0, 16, 8, 16);
    private static final VoxelShape SOUTH_AABB = Shapes.or(
            Block.box(0, 0, 0, 16, 1, 19),
            Block.box(6.5, 1, -2, 9.5, 16, 11),
            Block.box(2.5, 16, -2, 13.5, 24, 6),
            Block.box(-2.5, 24, 6, 18.5, 32, 13));
    private static final VoxelShape WEST_AABB = Shapes.or(
            Block.box(-3, 0, 0, 16, 1, 16),
            Block.box(5, 1, 6.5, 18, 16, 9.5),
            Block.box(10, 16, 2.5, 18, 24, 13.5),
            Block.box(3, 24, -2.5, 10, 32, 18.5));
    private static final VoxelShape NORTH_AABB = Shapes.or(
            Block.box(0, 0, -3, 16, 1, 16),
            Block.box(6.5, 1, 5, 9.5, 16, 18),
            Block.box(2.5, 16, 10, 13.5, 24, 18),
            Block.box(-2.5, 24, 3, 18.5, 32, 10));
    private static final VoxelShape EAST_AABB = Shapes.or(
            Block.box(0, 0, 0, 19, 1, 16),
            Block.box(-2, 1, 6.5, 11, 16, 9.5),
            Block.box(-2, 16, 2.5, 6, 24, 13.5),
            Block.box(6, 24, -2.5, 13, 32, 18.5));

    public PantographBlock(BlockBehaviour.Properties properties) {
        super(properties, BlockSetType.OAK);
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(HALF, Half.BOTTOM)
                .setValue(POWERED, false)
                .setValue(WATERLOGGED, false));
    }

    private static VoxelShape shapeFor(BlockState state) {
        if (!state.getValue(OPEN)) return LOWERED_AABB;
        return switch (state.getValue(HorizontalDirectionalBlock.FACING)) {
            case NORTH -> NORTH_AABB;
            case SOUTH -> SOUTH_AABB;
            case WEST -> WEST_AABB;
            default -> EAST_AABB;
        };
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapeFor(state);
    }

    @Override
    public @NotNull VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapeFor(state);
    }

    public boolean isOpen(BlockState state) { return state.getValue(OPEN); }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        BlockState next = state.cycle(OPEN);
        level.setBlock(pos, next, 10);
        level.gameEvent(player, next.getValue(OPEN) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
