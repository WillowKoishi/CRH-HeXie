package willow.train.hexie.mc.neoforge1211.custom;

import com.mojang.serialization.MapCodec;
import java.util.concurrent.ConcurrentMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintOmniGeometry;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Free Paint Omni Block (随心涂·万象方块): arbitrary 3-axis size/offset 6-face customizable cuboid
 * whose outline and collision VoxelShape come directly from `:core` {@link FreePaintOmniGeometry}.
 */
public class FreePaintOmniBlock extends FreePaintBlock<OmniConfig> {
    public static final MapCodec<FreePaintOmniBlock> CODEC = simpleCodec(FreePaintOmniBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    public FreePaintOmniBlock(Properties properties) {
        super(properties, FACING, FreePaintVariant.OMNI);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FreePaintOmniBlockEntity(pos, state);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return computeOutlineShape(state.getValue(FACING), config(level, pos));
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        OmniConfig cfg = config(level, pos);
        if (cfg.noCollision()) return Shapes.empty();
        return computeOutlineShape(state.getValue(FACING), cfg);
    }

    private record ShapeKey(Direction dir, int sx, int sy, int sz, int ox, int oy, int oz) {}
    private static final ConcurrentMap<ShapeKey, VoxelShape> SHAPE_CACHE = shapeCache();

    public static VoxelShape computeOutlineShape(Direction facing, OmniConfig cfg) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        Direction dir = facing != null ? facing : Direction.NORTH;
        ShapeKey key = new ShapeKey(dir,
                Float.floatToRawIntBits(safe.sizeX()),
                Float.floatToRawIntBits(safe.sizeY()),
                Float.floatToRawIntBits(safe.sizeZ()),
                Float.floatToRawIntBits(safe.offsetX()),
                Float.floatToRawIntBits(safe.offsetY()),
                Float.floatToRawIntBits(safe.offsetZ()));
        VoxelShape cached = SHAPE_CACHE.get(key);
        if (cached != null) return cached;
        AABB b = FreePaintOmniGeometry.computeLocalBounds(NeoForgeLevelBlockSpace.toFace(dir), safe);
        VoxelShape built = Shapes.box(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
        VoxelShape prev = SHAPE_CACHE.putIfAbsent(key, built);
        return prev != null ? prev : built;
    }
}
