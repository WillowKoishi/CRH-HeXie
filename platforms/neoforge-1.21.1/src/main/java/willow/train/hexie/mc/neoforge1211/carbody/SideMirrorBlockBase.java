package willow.train.hexie.mc.neoforge1211.carbody;

import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.Vec3;

/** Carbody horizontal block with left/right hinge side mirroring (verbatim placement hinge heuristic). */
public class SideMirrorBlockBase extends HorizontalBlockBase {
    public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;

    public SideMirrorBlockBase(BlockBehaviour.Properties properties) {
        super(properties);
    }

    public static DoorHingeSide getHinge(BlockPlaceContext context) {
        BlockGetter level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction direction = context.getHorizontalDirection();
        BlockPos above = pos.above();
        Direction ccw = direction.getCounterClockWise();
        BlockPos ccwPos = pos.relative(ccw);
        BlockPos ccwAbove = above.relative(ccw);
        Direction cw = direction.getClockWise();
        BlockPos cwPos = pos.relative(cw);
        BlockPos cwAbove = above.relative(cw);
        int score =
                (level.getBlockState(ccwPos).isCollisionShapeFullBlock(level, ccwPos) ? -1 : 0)
                        + (level.getBlockState(ccwAbove).isCollisionShapeFullBlock(level, ccwAbove) ? -1 : 0)
                        + (level.getBlockState(cwPos).isCollisionShapeFullBlock(level, cwPos) ? 1 : 0)
                        + (level.getBlockState(cwAbove).isCollisionShapeFullBlock(level, cwAbove) ? 1 : 0);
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
                ? DoorHingeSide.LEFT
                : DoorHingeSide.RIGHT;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState()
                .setValue(FACING, context.getHorizontalDirection())
                .setValue(HINGE, getHinge(context));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(HINGE);
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        if (mirror == Mirror.NONE) return state;
        BlockState cycled = rotate(state, mirror.getRotation(state.getValue(FACING))).cycle(HINGE);
        return (this instanceof DisplayMountSupport support) ? support.mirrorDisplay(cycled, mirror) : cycled;
    }
}
