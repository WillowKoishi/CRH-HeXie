package willow.train.hexie.mc.neoforge1211.custom;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.concurrent.ConcurrentMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.FreePaintRoofGeometry;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Free Paint Roof Block (随心涂·车棚): 3-zone parametric roof whose exact VoxelShape comes from
 * `:core` {@link FreePaintRoofGeometry#computeCollisionBoxes}, with Harmony Wrench AC-cutout toggle.
 */
public class FreePaintRoofBlock extends FreePaintBlock<RoofConfig> {
    public static final MapCodec<FreePaintRoofBlock> CODEC = simpleCodec(FreePaintRoofBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;

    public FreePaintRoofBlock(Properties properties) {
        super(properties, FACING, FreePaintVariant.ROOF);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FreePaintRoofBlockEntity(pos, state);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return computeShape(state.getValue(FACING), config(level, pos), state.getValue(OPEN));
    }

    private record ShapeKey(Direction dir, boolean open, int wallHeightBits, int verticalOffsetBits) {}
    private static final ConcurrentMap<ShapeKey, VoxelShape> SHAPE_CACHE = shapeCache();

    public static VoxelShape computeShape(Direction facing, RoofConfig cfg, boolean open) {
        RoofConfig safe = cfg != null ? cfg : RoofConfig.DEFAULT;
        Direction dir = facing != null ? facing : Direction.NORTH;
        ShapeKey key = new ShapeKey(dir, open,
                Float.floatToRawIntBits(safe.wallHeight()),
                Float.floatToRawIntBits(safe.verticalOffset()));
        VoxelShape cached = SHAPE_CACHE.get(key);
        if (cached != null) return cached;
        List<AABB> boxes = FreePaintRoofGeometry.computeCollisionBoxes(
                NeoForgeLevelBlockSpace.toFace(dir), safe, open);
        VoxelShape shape = Shapes.empty();
        for (AABB b : boxes) {
            shape = Shapes.or(shape, Shapes.box(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()));
        }
        VoxelShape prev = SHAPE_CACHE.putIfAbsent(key, shape);
        return prev != null ? prev : shape;
    }

    public static BlockState toggleAcCutout(BlockState state) {
        return state.cycle(OPEN);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack wrench = (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) ? player.getOffhandItem() : stack;
        if (HexieWrenchable.isHarmonyWrench(wrench) && !player.isShiftKeyDown()) {
            if (!canEdit(player, level, pos, hit, wrench)) return ItemInteractionResult.FAIL;
            if (!level.isClientSide) {
                BlockState next = toggleAcCutout(state);
                if (!level.setBlock(pos, next, Block.UPDATE_ALL)) return ItemInteractionResult.FAIL;
                level.playSound(null, pos,
                        next.getValue(OPEN) ? SoundEvents.IRON_TRAPDOOR_OPEN : SoundEvents.IRON_TRAPDOOR_CLOSE,
                        SoundSource.BLOCKS, 0.7f, next.getValue(OPEN) ? 1.15f : 0.92f);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    private static boolean canEdit(Player player, Level level, BlockPos pos, BlockHitResult hit, ItemStack stack) {
        return !player.isSpectator() && player.mayBuild() && player.level() == level
                && level.mayInteract(player, pos) && player.mayUseItemAt(pos, hit.getDirection(), stack);
    }
}
