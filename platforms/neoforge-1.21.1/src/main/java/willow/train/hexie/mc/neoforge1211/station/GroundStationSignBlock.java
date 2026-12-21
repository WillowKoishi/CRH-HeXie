package willow.train.hexie.mc.neoforge1211.station;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.station.sign.GroundStationSignService;

/** Nine occupied cells (3x3), with a single editable {@link GroundStationSignEntity} at bottom center (part == 1). */
public class GroundStationSignBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = DirectionProperty.create("facing", Direction.Plane.HORIZONTAL);
    public static final IntegerProperty PART = IntegerProperty.create("part", 0, 8);

    public GroundStationSignBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(PART, GroundStationSignService.ROOT_PART_INDEX));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(GroundStationSignBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    public static BlockPos cell(BlockPos root, Direction facing, int part) {
        return root.relative(facing.getClockWise(), part % 3 - 1).above(part / 3);
    }

    public static BlockPos root(BlockPos pos, BlockState state) {
        return pos.relative(state.getValue(FACING).getClockWise(), 1 - state.getValue(PART) % 3)
                .below(state.getValue(PART) / 3);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing = context.getHorizontalDirection().getOpposite();
        for (int i = 0; i < 9; i++) {
            BlockPos p = cell(context.getClickedPos(), facing, i);
            if (context.getLevel().isOutsideBuildHeight(p)
                    || !context.getLevel().getBlockState(p).canBeReplaced(context)) {
                return null;
            }
        }
        return defaultBlockState().setValue(FACING, facing);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        if (!level.isClientSide) {
            Direction facing = state.getValue(FACING);
            for (int i = 0; i < 9; i++) {
                if (i != GroundStationSignService.ROOT_PART_INDEX) {
                    level.setBlock(cell(pos, facing, i), state.setValue(PART, i), Block.UPDATE_ALL);
                }
            }
        }
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == GroundStationSignService.ROOT_PART_INDEX
                ? new GroundStationSignEntity(pos, state)
                : null;
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return state.getValue(PART) == GroundStationSignService.ROOT_PART_INDEX
                ? RenderShape.MODEL
                : RenderShape.INVISIBLE;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FacilityCollision.ForGroundStationSignBlock.getShape(state, level, pos, context);
    }

    public InteractionResult edit(BlockState state, Level level, BlockPos pos, Player player) {
        if (!player.mayBuild() || player.isSpectator()) return InteractionResult.PASS;
        BlockPos origin = root(pos, state);
        if (!level.isClientSide && player instanceof ServerPlayer server
                && level.getBlockEntity(origin) instanceof GroundStationSignEntity sign) {
            server.openMenu(sign, buf -> {
                buf.writeBlockPos(origin);
                sign.writeFields(buf);
            });
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        return edit(state, level, pos, player);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        return InteractionResults.toItemResult(edit(state, level, pos, player));
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState replacement, boolean moving) {
        super.onRemove(state, level, pos, replacement, moving);
        if (level.isClientSide || replacement.is(this)) return;
        BlockPos origin = root(pos, state);
        if (state.getValue(PART) != GroundStationSignService.ROOT_PART_INDEX) {
            BlockState base = level.getBlockState(origin);
            if (base.is(this) && base.getValue(PART) == GroundStationSignService.ROOT_PART_INDEX) {
                level.destroyBlock(origin, true);
            }
        } else {
            Direction facing = state.getValue(FACING);
            for (int i = 0; i < 9; i++) {
                if (i != GroundStationSignService.ROOT_PART_INDEX) {
                    BlockPos p = cell(origin, facing, i);
                    BlockState other = level.getBlockState(p);
                    if (other.is(this) && root(p, other).equals(origin)) {
                        level.removeBlock(p, moving);
                    }
                }
            }
        }
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && player.isCreative() && state.getValue(PART) != GroundStationSignService.ROOT_PART_INDEX) {
            level.destroyBlock(root(pos, state), false);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return state.getValue(PART) == GroundStationSignService.ROOT_PART_INDEX
                ? List.of(new ItemStack(this))
                : List.of();
    }
}
