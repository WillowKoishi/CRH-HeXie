package willow.train.hexie.mc.neoforge1211.signage;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Base horizontal entity-bearing sign block shared by all legacy editable signs. */
public class SignBlockBase extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;

    public SignBlockBase(BlockBehaviour.Properties properties) {
        super(properties);
        this.registerDefaultState(this.stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(SignBlockBase::new);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return this.defaultBlockState().setValue(FACING, context.getHorizontalDirection());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public MenuProvider getMenuProvider(BlockState state, Level level, BlockPos pos) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        return blockEntity instanceof MenuProvider provider ? provider : null;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return null;
    }

    /** Verbatim door-hinge placement heuristic shared by panel/board/number sign blocks. */
    public static DoorHingeSide computeHinge(BlockPlaceContext context) {
        BlockGetter getter = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction direction = context.getHorizontalDirection();
        BlockPos above = pos.above();
        Direction ccw = direction.getCounterClockWise();
        BlockPos ccwPos = pos.relative(ccw);
        BlockPos ccwAbove = above.relative(ccw);
        Direction cw = direction.getClockWise();
        BlockPos cwPos = pos.relative(cw);
        BlockPos cwAbove = above.relative(cw);
        int score = (getter.getBlockState(ccwPos).isCollisionShapeFullBlock(getter, ccwPos) ? -1 : 0)
                + (getter.getBlockState(ccwAbove).isCollisionShapeFullBlock(getter, ccwAbove) ? -1 : 0)
                + (getter.getBlockState(cwPos).isCollisionShapeFullBlock(getter, cwPos) ? 1 : 0)
                + (getter.getBlockState(cwAbove).isCollisionShapeFullBlock(getter, cwAbove) ? 1 : 0);
        if (score < 0) return DoorHingeSide.LEFT;
        if (score > 0) return DoorHingeSide.RIGHT;
        int sx = direction.getStepX();
        int sz = direction.getStepZ();
        Vec3 click = context.getClickLocation();
        double dx = click.x - pos.getX();
        double dz = click.z - pos.getZ();
        return (sx >= 0 || !(dz < 0.5D))
                && (sx <= 0 || !(dz > 0.5D))
                && (sz >= 0 || !(dx > 0.5D))
                && (sz <= 0 || !(dx < 0.5D))
                ? DoorHingeSide.LEFT : DoorHingeSide.RIGHT;
    }
}
