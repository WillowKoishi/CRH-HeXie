package willow.train.hexie.mc.neoforge1211.running;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.carbody.DirectionalShape;

/** Lower articulation bearing. The rear flange mounts against the carriage with the contact face on top. */
public final class ArticulatedSeatBlock extends HorizontalDirectionalBlock implements HexieWrenchable {
    private static final MapCodec<ArticulatedSeatBlock> CODEC = simpleCodec(ArticulatedSeatBlock::new);
    private static final DirectionalShape SHAPE = new DirectionalShape(northShape());

    public ArticulatedSeatBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.hexie.articulated_seat.mount").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.articulated_seat.couple").withStyle(ChatFormatting.GRAY));
    }

    private static VoxelShape northShape() {
        VoxelShape shape = Shapes.empty();
        for (var box : CarriageCollisionShapeCatalog.ARTICULATED_SEAT.get(Face.NORTH)) {
            shape = Shapes.or(shape, Shapes.box(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()));
        }
        return shape;
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        return defaultBlockState().setValue(FACING,
                face.getAxis().isHorizontal() ? face : context.getHorizontalDirection());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE.get(state.getValue(FACING));
    }
}
