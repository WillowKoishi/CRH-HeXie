package willow.train.hexie.mc.neoforge1211.carbody;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.NotNull;
import willow.train.hexie.carbody.geometry.PackShapeCatalog.BuiltinShape;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;

/**
 * Thin MC 1.21.1 roof pantograph block with static {@code OPEN} model-swap toggle only
 * (zero CEE dependency, zero animation/BlockEntity bloat), delegating raised (4-box) and
 * lowered shapes to {@code :core} {@code PackShapeCatalog} via {@link PackCollisionShapes}.
 */
public class PantographBlock extends TrapDoorBlock {
    private static final VoxelShape LOWERED_SHAPE =
            PackCollisionShapes.builtin(BuiltinShape.PANTOGRAPH_LOWERED);
    private static final Map<Direction, VoxelShape> RAISED_SHAPES =
            PackCollisionShapes.builtinMap(BuiltinShape.PANTOGRAPH_RAISED);

    public PantographBlock(BlockBehaviour.Properties properties) {
        super(BlockSetType.OAK, properties);
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(HALF, Half.BOTTOM)
                .setValue(POWERED, false)
                .setValue(WATERLOGGED, false));
    }

    private static VoxelShape shapeFor(BlockState state) {
        return state.getValue(OPEN)
                ? PackCollisionShapes.get(RAISED_SHAPES, state.getValue(FACING))
                : LOWERED_SHAPE;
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
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        BlockState next = state.cycle(OPEN);
        level.setBlock(pos, next, 10);
        level.gameEvent(player, isOpen(next) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        return toItemResult(useWithoutItem(state, level, pos, player, hit));
    }

    private static ItemInteractionResult toItemResult(InteractionResult result) {
        return switch (result) {
            case SUCCESS, SUCCESS_NO_ITEM_USED -> ItemInteractionResult.SUCCESS;
            case CONSUME -> ItemInteractionResult.CONSUME;
            case CONSUME_PARTIAL -> ItemInteractionResult.CONSUME_PARTIAL;
            case PASS -> ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
            case FAIL -> ItemInteractionResult.FAIL;
        };
    }
}
