package willow.train.hexie.mc.neoforge1211.packs.blocks;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackHeadCollisionGeometry;

/** Full-cube floor shared by the six-cell CRH1A and SS7D heads. */
public final class HeadFloor6Block extends HeadFloorBlock {
    public static final DirectionProperty FACING = PackBlockProperties.FACING;
    public static final IntegerProperty PART = PackBlockProperties.PART_6;

    public HeadFloor6Block(BlockBehaviour.Properties properties) {
        super(properties, PART);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    @Override
    int mirrorPart(int index) {
        return HeadLayoutMath.mirrorPart6(index);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return Shapes.block();
    }

    @Override
    public BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state) {
        return pos.subtract(PackHeadCollisionGeometry.offset6(state.getValue(PART), state.getValue(FACING)));
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos,
                                   Block block, BlockPos from, boolean moving) {
        if (level.isClientSide || moving || PartInstallation.mutating()) return;
        BlockPos root = partRoot(level, pos, state);
        if (level.isLoaded(root)) {
            BlockState owner = level.getBlockState(root);
            if (owner.getBlock() instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock crh1
                    && crh1.floorBlock() == this) {
                level.scheduleTick(root, crh1, 1);
            }
        }
    }
}
