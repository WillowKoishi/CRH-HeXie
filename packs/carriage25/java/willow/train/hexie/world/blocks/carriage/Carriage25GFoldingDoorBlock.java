package willow.train.hexie.world.blocks.carriage;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.FloorSwitcherItemView;
import willow.train.hexie.core.api.carriage.Carriage25DoorView;
import willow.train.hexie.core.api.interaction.HexieWrenchable;
import willow.train.hexie.world.blocks.parts.ModelRenderBounds;
import willow.train.hexie.world.collision.DirectionalShape;

/** A two-block door whose leaf pivots beside the narrow frame post and swings inward. */
public final class Carriage25GFoldingDoorBlock extends DoorBlock
        implements HexieWrenchable, ModelRenderBounds, Carriage25DoorView {
    public static final MapCodec<Carriage25GFoldingDoorBlock> CODEC = simpleCodec(Carriage25GFoldingDoorBlock::new);
    private static final DirectionalShape PLATE = new DirectionalShape(Shapes.box(0, 0, -1 / 16d, 1, 1, 2 / 16d));

    public Carriage25GFoldingDoorBlock(Properties properties) {
        super(BlockSetType.OAK, properties);
    }

    @Override public MapCodec<? extends DoorBlock> codec() { return CODEC; }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        if (state == null) return null; // DoorBlock checks that the upper cell is free.
        Direction face = context.getClickedFace();
        Direction facing = face.getAxis().isHorizontal() ? face : context.getHorizontalDirection().getOpposite();
        Direction right = facing.getClockWise();
        BlockPos pos = context.getClickedPos();
        var hit = context.getClickLocation();
        double side = (hit.x - pos.getX() - .5) * right.getStepX()
                + (hit.z - pos.getZ() - .5) * right.getStepZ();
        // The source's -Z edge is the left-hand axis in block coordinates;
        // reflecting the model puts that axis on the opposite clicked half.
        return state.setValue(FACING, facing)
                .setValue(HINGE, side > 0 ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT);
    }

    @Override public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return true; // Train doors attach to the carriage structure, not a sturdy floor face.
    }

    @Override public BlockState toggleDoor(BlockState state) { return state.cycle(OPEN); }
    @Override public BlockState mirrorDoor(BlockState state) { return state.cycle(HINGE); }

    @Override public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level,
            BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack wrench = stack;
        if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) wrench = player.getOffhandItem();
        if (wrench.getItem() instanceof FloorSwitcherItemView && !player.isShiftKeyDown()) {
            BlockPos lowerPos = state.getValue(HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
            BlockPos upperPos = lowerPos.above();
            BlockState lower = level.getBlockState(lowerPos);
            BlockState upper = level.getBlockState(upperPos);
            if (!lower.is(this) || !upper.is(this) || !canEdit(player, level, pos, hit, wrench))
                return ItemInteractionResult.FAIL;
            if (!level.isClientSide) {
                DoorHingeSide side = lower.getValue(HINGE) == DoorHingeSide.LEFT
                        ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT;
                level.setBlock(lowerPos, lower.setValue(HINGE, side), Block.UPDATE_ALL);
                level.setBlock(upperPos, level.getBlockState(upperPos).setValue(HINGE, side), Block.UPDATE_ALL);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override public InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
            Player player, BlockHitResult hit) {
        if (player.getMainHandItem().getItem() instanceof FloorSwitcherItemView
                || player.getOffhandItem().getItem() instanceof FloorSwitcherItemView) return InteractionResult.PASS;
        if (!canEdit(player, level, pos, hit, player.getMainHandItem())) return InteractionResult.FAIL;
        return super.useWithoutItem(state, level, pos, player, hit);
    }

    private static boolean canEdit(Player player, Level level, BlockPos pos, BlockHitResult hit, ItemStack stack) {
        return !player.isSpectator() && player.mayBuild() && player.level() == level
                && level.mayInteract(player, pos) && player.mayUseItemAt(pos, hit.getDirection(), stack);
    }

    @Override public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return PLATE.get(state.getValue(FACING));
    }

    @Override public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(OPEN) ? Shapes.empty() : PLATE.get(state.getValue(FACING));
    }

    @Override public AABB modelRenderBounds(BlockState state) {
        AABB north = new AABB(-.1, 0, -.1, 1.1, 2.02, state.getValue(OPEN) ? .94 : .13);
        if (state.getValue(HALF) == DoubleBlockHalf.UPPER) north = north.move(0, -1, 0);
        return DirectionalShape.rotate(north, state.getValue(FACING));
    }

    @Override public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        return state.getValue(HALF) == DoubleBlockHalf.UPPER ? List.of() : super.getDrops(state, builder);
    }
}
