package willow.train.hexie.mc.neoforge1211.custom;

import com.mojang.serialization.MapCodec;
import java.util.concurrent.ConcurrentMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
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
import willow.train.hexie.base.spatial.FreePaintBounds;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Free Paint Panel Block (随心涂方块): 6-facing dynamic-thickness sheet with coplanar panel extension,
 * NBT item config carryover, and Shift+Right-Click studio editor launch.
 */
public class FreePaintPanelBlock extends FreePaintBlock<PanelConfig> {
    public static final MapCodec<FreePaintPanelBlock> CODEC = simpleCodec(FreePaintPanelBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    public FreePaintPanelBlock(Properties properties) {
        super(properties, FACING, FreePaintVariant.PANEL);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        if (ctx.isSecondaryUseActive()) {
            return defaultBlockState().setValue(FACING, ctx.getNearestLookingDirection().getOpposite());
        }
        return defaultBlockState().setValue(FACING, ctx.getClickedFace());
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FreePaintPanelBlockEntity(pos, state);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return computeShape(state.getValue(FACING), config(level, pos));
    }

    private record ShapeKey(Direction dir, int minBits, int maxBits) {}
    private static final ConcurrentMap<ShapeKey, VoxelShape> SHAPE_CACHE = shapeCache();

    public static VoxelShape computeShape(Direction facing, PanelConfig cfg) {
        PanelConfig safe = cfg != null ? cfg : PanelConfig.DEFAULT;
        Direction dir = facing != null ? facing : Direction.NORTH;
        float minF = safe.minAlongNormal();
        float maxF = safe.maxAlongNormal();
        ShapeKey key = new ShapeKey(dir, Float.floatToRawIntBits(minF), Float.floatToRawIntBits(maxF));
        VoxelShape cached = SHAPE_CACHE.get(key);
        if (cached != null) return cached;
        var b = FreePaintBounds.panel(NeoForgeLevelBlockSpace.toFace(dir), minF, maxF);
        VoxelShape built = Shapes.box(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
        VoxelShape prev = SHAPE_CACHE.putIfAbsent(key, built);
        return prev != null ? prev : built;
    }
}
