package willow.train.hexie.world.blocks.carriage;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.FloorSwitcherItemView;
import willow.train.hexie.core.api.carriage.Carriage25CarportView;
import willow.train.hexie.world.blocks.base.HorizontalBlockBase;
import willow.train.hexie.world.blocks.parts.ModelRenderBounds;
import willow.train.hexie.world.collision.DirectionalShape;

/** The authored skeleton is permanent; opening the roof hides only its complete shell. */
public final class Carriage25GCarportBlock extends HorizontalBlockBase
        implements ModelRenderBounds, Carriage25CarportView {
    // OPEN also lets the shared SS7D roof placement helper copy the shell selection.
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;
    private final DirectionalShape[] shapes = new DirectionalShape[2];
    private final AABB renderBounds;

    public Carriage25GCarportBlock(Properties properties, String model) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(OPEN, false).setValue(HINGE, DoorHingeSide.LEFT));
        try (var stream = Carriage25GCarportBlock.class.getResourceAsStream(
                "/data/hexie/carriage25/" + model + ".json")) {
            if (stream == null) throw new IllegalStateException("Missing 25G roof geometry: " + model);
            var geometry = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            for (int open = 0; open < 2; open++) {
                VoxelShape shape = Shapes.empty();
                for (var entry : geometry.getAsJsonArray(open == 0 ? "full" : "skeleton")) {
                    var box = entry.getAsJsonArray();
                    shape = Shapes.or(shape, Shapes.box(box.get(0).getAsDouble(), box.get(1).getAsDouble(),
                            box.get(2).getAsDouble(), box.get(3).getAsDouble(), box.get(4).getAsDouble(), box.get(5).getAsDouble()));
                }
                shapes[open] = new DirectionalShape(shape);
            }
            renderBounds = shapes[0].get(net.minecraft.core.Direction.NORTH).bounds();
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read 25G roof geometry: " + model, failure);
        }
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(OPEN, HINGE);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override public BlockState toggleRoof(BlockState state) { return state.cycle(OPEN); }
    @Override public BlockState mirrorRoof(BlockState state) { return state.cycle(HINGE); }

    @Override public BlockState mirror(BlockState state, Mirror mirror) {
        return mirror == Mirror.NONE ? state : super.mirror(state, mirror).cycle(HINGE);
    }

    @Override public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                     Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack wrench = stack;
        if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) wrench = player.getOffhandItem();
        if (wrench.getItem() instanceof FloorSwitcherItemView && !player.isShiftKeyDown()) {
            if (!canEdit(player, level, pos, hit, wrench)) return ItemInteractionResult.FAIL;
            if (!level.isClientSide && !level.setBlock(pos, toggleRoof(state), Block.UPDATE_ALL)) return ItemInteractionResult.FAIL;
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    @Override public InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                       Player player, BlockHitResult hit) {
        // Match SS7D: two empty hands switch the mirrored roof, without changing its shell.
        if (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty()) return InteractionResult.PASS;
        if (!canEdit(player, level, pos, hit, ItemStack.EMPTY)) return InteractionResult.FAIL;
        if (!level.isClientSide && !level.setBlock(pos, mirrorRoof(state), Block.UPDATE_ALL)) return InteractionResult.FAIL;
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static boolean canEdit(Player player, Level level, BlockPos pos, BlockHitResult hit, ItemStack stack) {
        return !player.isSpectator() && player.mayBuild() && player.level() == level
                && level.mayInteract(player, pos) && player.mayUseItemAt(pos, hit.getDirection(), stack);
    }

    @Override public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        // Both source meshes are extruded uniformly along the mirrored (longitudinal) axis.
        return shapes[state.getValue(OPEN) ? 1 : 0].get(state.getValue(FACING));
    }

    @Override public AABB modelRenderBounds(BlockState state) {
        return DirectionalShape.rotate(renderBounds, state.getValue(FACING));
    }
}
