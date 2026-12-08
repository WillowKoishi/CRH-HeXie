package willow.train.hexie.mc.forge1201.carbody;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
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
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Z7 custom-rendered carriage door block with exact sliding-door open shapes, Codec serialization,
 * and lazy game-time-driven {@link CustomRenderedDoorEntity} animation.
 */
public class CustomRenderedDoorBlock extends DoorBlock implements EntityBlock {
    private static final VoxelShape SOUTH_RIGHT = Block.box(-13, 0, 0, 3, 16, 3);
    private static final VoxelShape SOUTH_LEFT = Block.box(13, 0, 0, 29, 16, 3);
    private static final VoxelShape WEST_RIGHT = Block.box(13, 0, -13, 16, 16, 3);
    private static final VoxelShape WEST_LEFT = Block.box(13, 0, 13, 16, 16, 29);
    private static final VoxelShape NORTH_RIGHT = Block.box(13, 0, 13, 29, 16, 16);
    private static final VoxelShape NORTH_LEFT = Block.box(-13, 0, 13, 3, 16, 16);
    private static final VoxelShape EAST_RIGHT = Block.box(0, 0, 13, 3, 16, 29);
    private static final VoxelShape EAST_LEFT = Block.box(0, 0, -13, 3, 16, 3);

    private final DoorModelLocations leftDoorModelLocations;
    private final DoorModelLocations rightDoorModelLocations;
    public final boolean isSlideDoor;
    private final RenderShape renderShape;

    public CustomRenderedDoorBlock(BlockBehaviour.Properties properties,
                                   DoorModelLocations leftDoorModels,
                                   DoorModelLocations rightDoorModels,
                                   RenderShape renderShape,
                                   boolean isSlideDoor) {
        super(properties, BlockSetType.OAK);
        this.leftDoorModelLocations = leftDoorModels;
        this.rightDoorModelLocations = rightDoorModels;
        this.renderShape = renderShape;
        this.isSlideDoor = isSlideDoor;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (!isSlideDoor || !state.getValue(DoorBlock.OPEN)) {
            return super.getShape(state, level, pos, context);
        }
        boolean right = state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT;
        return switch (state.getValue(DoorBlock.FACING)) {
            case SOUTH -> right ? SOUTH_RIGHT : SOUTH_LEFT;
            case WEST -> right ? WEST_RIGHT : WEST_LEFT;
            case NORTH -> right ? NORTH_RIGHT : NORTH_LEFT;
            default -> right ? EAST_RIGHT : EAST_LEFT;
        };
    }

    public DoorModelLocations getLeftDoorModelLocations() { return leftDoorModelLocations; }
    public DoorModelLocations getRightDoorModelLocations() { return rightDoorModelLocations; }
    public boolean isSlideDoor() { return isSlideDoor; }

    /** Positive duration opts into exact tick-counted animation; 0 retains chaser speed. */
    public int animationDurationTicks() { return 0; }

    /** Overridden by CRH2 sliding passenger doors supporting inner frame & reverse slide flags. */
    public boolean supportsPassengerFrame() { return false; }

    /** Chaser animation speed per tick when {@link #animationDurationTicks()} == 0. */
    public float chaserSpeed() { return isSlideDoor ? 0.075f : 0.15f; }

    @Override
    public boolean isPathfindable(BlockState state, BlockGetter level, BlockPos pos, PathComputationType type) {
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
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        return super.use(state, level, pos, player, hand, hit);
    }
}
