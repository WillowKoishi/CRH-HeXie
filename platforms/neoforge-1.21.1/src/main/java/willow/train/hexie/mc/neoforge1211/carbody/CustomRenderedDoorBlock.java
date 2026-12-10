package willow.train.hexie.mc.neoforge1211.carbody;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.pathfinder.PathComputationType;
import org.jetbrains.annotations.Nullable;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.carbody.geometry.PackShapeCatalog.BuiltinShape;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;

/**
 * Thin MC 1.21.1 custom-rendered carriage door block delegating open sliding-door shapes to
 * {@code :core} {@code PackShapeCatalog} via {@link PackCollisionShapes}, with Codec serialization
 * and lazy game-time-driven {@link CustomRenderedDoorEntity} animation.
 */
public class CustomRenderedDoorBlock extends DoorBlock implements EntityBlock {
    private static final Map<Direction, VoxelShape> OPEN_LEFT_SHAPES =
            PackCollisionShapes.builtinMap(BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_LEFT);
    private static final Map<Direction, VoxelShape> OPEN_RIGHT_SHAPES =
            PackCollisionShapes.builtinMap(BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_RIGHT);

    private final DoorModelLocations leftDoorModelLocations;
    private final DoorModelLocations rightDoorModelLocations;
    public final boolean isSlideDoor;
    private final RenderShape renderShape;

    public CustomRenderedDoorBlock(BlockBehaviour.Properties properties,
                                   DoorModelLocations leftDoorModels,
                                   DoorModelLocations rightDoorModels,
                                   RenderShape renderShape,
                                   boolean isSlideDoor) {
        super(BlockSetType.OAK, properties);
        this.leftDoorModelLocations = leftDoorModels;
        this.rightDoorModelLocations = rightDoorModels;
        this.renderShape = renderShape;
        this.isSlideDoor = isSlideDoor;
    }

    @Override
    public MapCodec<? extends DoorBlock> codec() {
        return RecordCodecBuilder.<CustomRenderedDoorBlock>mapCodec(instance -> instance.group(
                propertiesCodec(),
                DoorModelLocations.CODEC.fieldOf("left_door_models").forGetter(b -> b.leftDoorModelLocations),
                DoorModelLocations.CODEC.fieldOf("right_door_models").forGetter(b -> b.rightDoorModelLocations),
                Codec.STRING.xmap(RenderShape::valueOf, RenderShape::name)
                        .fieldOf("render_shape").forGetter(b -> b.renderShape),
                Codec.BOOL.fieldOf("slide_door").forGetter(b -> b.isSlideDoor)
        ).apply(instance, CustomRenderedDoorBlock::new));
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (!isSlideDoor || !state.getValue(DoorBlock.OPEN)) {
            return super.getShape(state, level, pos, context);
        }
        boolean right = state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT;
        return PackCollisionShapes.get(right ? OPEN_RIGHT_SHAPES : OPEN_LEFT_SHAPES,
                state.getValue(DoorBlock.FACING));
    }

    public DoorModelLocations getLeftDoorModelLocations() { return leftDoorModelLocations; }

    public DoorModelLocations getRightDoorModelLocations() { return rightDoorModelLocations; }

    public boolean isSlideDoor() { return isSlideDoor; }

    /** Positive duration opts into exact tick-counted animation; 0 retains chaser speed. */
    public int animationDurationTicks() { return 0; }

    /** Overridden by CRH2 sliding passenger doors supporting inner frame &amp; reverse slide flags. */
    public boolean supportsPassengerFrame() { return false; }

    /** Chaser animation speed per tick when {@link #animationDurationTicks()} == 0. */
    public float chaserSpeed() { return isSlideDoor ? 0.075f : 0.15f; }

    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return true;
    }

    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return true;
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        if (state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) return List.of();
        return super.getDrops(state, builder);
    }

    @Override
    public CustomRenderedDoorEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CustomRenderedDoorEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        // Driven lazily on demand via level.getGameTime() inside CustomRenderedDoorEntity.
        return null;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return renderShape;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        BlockState next = state.cycle(OPEN);
        level.setBlock(pos, next, 10);
        level.gameEvent(player, next.getValue(OPEN) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public void setOpen(@Nullable Entity entity, Level level, BlockState state, BlockPos pos, boolean open) {
        if (state.is(this) && state.getValue(OPEN) != open) {
            level.setBlock(pos, state.setValue(OPEN, open), 10);
            level.gameEvent(entity, open ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
                                   BlockPos neighborPos, boolean movedByPiston) {
        boolean powered = level.hasNeighborSignal(pos)
                || level.hasNeighborSignal(pos.relative(state.getValue(HALF) == DoubleBlockHalf.LOWER
                        ? Direction.UP : Direction.DOWN));
        if (!this.defaultBlockState().is(neighborBlock) && powered != state.getValue(POWERED)) {
            if (powered != state.getValue(OPEN)) {
                level.gameEvent(null, powered ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            }
            level.setBlock(pos, state.setValue(POWERED, powered).setValue(OPEN, powered), 2);
        }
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
