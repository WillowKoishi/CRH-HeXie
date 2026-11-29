package willow.train.hexie.world.blocks.carriage;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.mojang.serialization.MapCodec;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.FloorSwitcherItemView;
import willow.train.hexie.core.api.carriage.Carriage25LadderView;
import willow.train.hexie.core.api.interaction.HexieWrenchable;
import willow.train.hexie.world.blocks.parts.ModelRenderBounds;
import willow.train.hexie.world.collision.DirectionalShape;

/** A full cube when closed, walkable stair treads when the hinged cover is open. */
public final class Carriage25GFoldingDoorLadderBlock extends HorizontalDirectionalBlock
        implements HexieWrenchable, ModelRenderBounds, Carriage25LadderView {
    public static final MapCodec<Carriage25GFoldingDoorLadderBlock> CODEC = simpleCodec(Carriage25GFoldingDoorLadderBlock::new);
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;
    private final DirectionalShape steps;
    private final DirectionalShape[] openOutlines = new DirectionalShape[2];
    private final AABB renderBounds;

    public Carriage25GFoldingDoorLadderBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false).setValue(HINGE, DoorHingeSide.LEFT));
        try (var stream = Carriage25GFoldingDoorLadderBlock.class.getResourceAsStream(
                "/data/hexie/carriage25/carriage25g_foldingdoor_ladder.json")) {
            if (stream == null) throw new IllegalStateException("Missing 25G boarding-step geometry");
            var data = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            VoxelShape stair = Shapes.empty();
            for (var box : data.getAsJsonArray("open_collision")) stair = Shapes.or(stair, Shapes.create(box(box.getAsJsonArray())));
            steps = new DirectionalShape(stair);
            AABB cover = box(data.getAsJsonArray("open_cover"));
            openOutlines[0] = new DirectionalShape(Shapes.or(stair, Shapes.create(cover)));
            openOutlines[1] = new DirectionalShape(Shapes.or(stair, Shapes.create(new AABB(
                    1 - cover.maxX, cover.minY, cover.minZ, 1 - cover.minX, cover.maxY, cover.maxZ))));
            renderBounds = box(data.getAsJsonArray("render_bounds"));
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read 25G boarding-step geometry", failure);
        }
    }

    private static AABB box(JsonArray box) {
        return new AABB(box.get(0).getAsDouble(), box.get(1).getAsDouble(), box.get(2).getAsDouble(),
                box.get(3).getAsDouble(), box.get(4).getAsDouble(), box.get(5).getAsDouble());
    }

    @Override protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN, HINGE);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing = context.getHorizontalDirection().getOpposite();
        Direction sideAxis = facing.getClockWise();
        BlockPos pos = context.getClickedPos();
        var hit = context.getClickLocation();
        double side = (hit.x - pos.getX() - .5) * sideAxis.getStepX()
                + (hit.z - pos.getZ() - .5) * sideAxis.getStepZ();
        // The authored pivot is on negative local X; its mirrored variant puts
        // the axis on positive local X. Choose the same half as the placement hit.
        return defaultBlockState().setValue(FACING, facing)
                .setValue(HINGE, side > 0 ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT);
    }

    @Override public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override public BlockState mirror(BlockState state, Mirror mirror) {
        return mirror == Mirror.NONE ? state : state.setValue(FACING, mirror.mirror(state.getValue(FACING))).cycle(HINGE);
    }

    @Override public BlockState toggleCover(BlockState state) { return state.cycle(OPEN); }
    @Override public BlockState mirrorLadder(BlockState state) { return state.cycle(HINGE); }

    @Override public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                     Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack wrench = stack;
        if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) wrench = player.getOffhandItem();
        if (wrench.getItem() instanceof FloorSwitcherItemView && !player.isShiftKeyDown()) {
            if (!canEdit(player, level, pos, hit, wrench)) return ItemInteractionResult.FAIL;
            if (!level.isClientSide && !level.setBlock(pos, mirrorLadder(state), Block.UPDATE_ALL)) return ItemInteractionResult.FAIL;
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override public InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                       Player player, BlockHitResult hit) {
        if (player.isShiftKeyDown() || player.getMainHandItem().getItem() instanceof FloorSwitcherItemView
                || player.getOffhandItem().getItem() instanceof FloorSwitcherItemView) return InteractionResult.PASS;
        if (!canEdit(player, level, pos, hit, player.getMainHandItem())) return InteractionResult.FAIL;
        var next = toggleCover(state);
        if (!level.isClientSide) {
            if (!level.setBlock(pos, next, Block.UPDATE_ALL)) return InteractionResult.FAIL;
            level.playSound(null, pos, next.getValue(OPEN) ? SoundEvents.IRON_TRAPDOOR_OPEN : SoundEvents.IRON_TRAPDOOR_CLOSE,
                    SoundSource.BLOCKS, 1, 1);
            level.gameEvent(player, next.getValue(OPEN) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static boolean canEdit(Player player, Level level, BlockPos pos, BlockHitResult hit, ItemStack stack) {
        return !player.isSpectator() && player.mayBuild() && player.level() == level
                && level.mayInteract(player, pos) && player.mayUseItemAt(pos, hit.getDirection(), stack);
    }

    @Override public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (!state.getValue(OPEN)) return Shapes.block();
        return openOutlines[state.getValue(HINGE) == DoorHingeSide.RIGHT ? 1 : 0].get(state.getValue(FACING));
    }

    @Override public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(OPEN) ? steps.get(state.getValue(FACING)) : Shapes.block();
    }

    @Override public AABB modelRenderBounds(BlockState state) {
        return DirectionalShape.rotate(renderBounds, state.getValue(FACING));
    }
}
