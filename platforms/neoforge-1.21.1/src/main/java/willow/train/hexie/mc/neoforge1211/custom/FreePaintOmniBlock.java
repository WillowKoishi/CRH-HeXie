package willow.train.hexie.mc.neoforge1211.custom;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintOmniGeometry;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Free Paint Omni Block (随心涂·万象方块): arbitrary 3-axis size/offset 6-face customizable cuboid
 * whose outline and collision VoxelShape come directly from `:core` {@link FreePaintOmniGeometry}.
 */
public class FreePaintOmniBlock extends BaseEntityBlock {
    public static final MapCodec<FreePaintOmniBlock> CODEC = simpleCodec(FreePaintOmniBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    public FreePaintOmniBlock(Properties properties) {
        super(properties.noOcclusion().dynamicShape().forceSolidOn());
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
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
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
    public RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FreePaintOmniBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (placer == null) return;
        if (level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be) {
            if (ItemData.getTagElement(stack, FreePaintNbtCodec.OMNI_NBT_KEY) != null) {
                be.setConfig(FreePaintNbtCodec.readOmni(ItemData.getTag(stack)));
            }
        }
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        if (level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be) {
            return FreePaintOmniBlockItem.withConfig(asItem(), be.config());
        }
        return super.getCloneItemStack(state, target, level, pos, player);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide()) {
            FreePaintServerStore.releaseWorldCell(level, pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        OmniConfig cfg = level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be
                ? be.config() : OmniConfig.DEFAULT;
        return computeOutlineShape(state.getValue(FACING), cfg);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        OmniConfig cfg = level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be
                ? be.config() : OmniConfig.DEFAULT;
        if (cfg.noCollision()) return Shapes.empty();
        return computeOutlineShape(state.getValue(FACING), cfg);
    }

    private record ShapeKey(Direction dir, int sx, int sy, int sz, int ox, int oy, int oz) {}
    private static final int MAX_SHAPE_CACHE = 512;
    private static final java.util.concurrent.ConcurrentHashMap<ShapeKey, VoxelShape> SHAPE_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>(64);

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
        if (SHAPE_CACHE.size() >= MAX_SHAPE_CACHE) {
            SHAPE_CACHE.clear();
        }
        VoxelShape prev = SHAPE_CACHE.putIfAbsent(key, built);
        return prev != null ? prev : built;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide()) CustomClientHooks.openFreePaintOmni(pos);
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (stack.is(NeoForgeCustomRegistries.FREE_PAINT_BRUSH.get())) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (player.isShiftKeyDown() && FreePaintPanelBlock.isEditorHelperItem(stack)) {
            if (level.isClientSide()) CustomClientHooks.openFreePaintOmni(pos);
            return ItemInteractionResult.sidedSuccess(level.isClientSide());
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }
}
