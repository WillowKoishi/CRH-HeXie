package willow.train.hexie.mc.neoforge1211.custom;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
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
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;

/**
 * Free Paint Panel Block (随心涂方块): 6-facing dynamic-thickness sheet with coplanar panel extension,
 * NBT item config carryover, and Shift+Right-Click studio editor launch.
 */
public class FreePaintPanelBlock extends BaseEntityBlock {
    public static final MapCodec<FreePaintPanelBlock> CODEC = simpleCodec(FreePaintPanelBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    public FreePaintPanelBlock(Properties properties) {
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
        if (ctx.isSecondaryUseActive()) {
            return defaultBlockState().setValue(FACING, ctx.getNearestLookingDirection().getOpposite());
        }
        return defaultBlockState().setValue(FACING, ctx.getClickedFace());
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
        return new FreePaintPanelBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (placer == null) return;
        if (level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be) {
            if (ItemData.getTagElement(stack, FreePaintNbtCodec.PANEL_NBT_KEY) != null) {
                be.setConfig(FreePaintNbtCodec.readPanel(ItemData.getTag(stack)));
            }
        }
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        if (level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be) {
            return FreePaintPanelBlockItem.withConfig(asItem(), be.config());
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
        PanelConfig cfg = level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be
                ? be.config() : PanelConfig.DEFAULT;
        return computeShape(state.getValue(FACING), cfg);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    private record ShapeKey(Direction dir, int minBits, int maxBits) {}
    private static final int MAX_SHAPE_CACHE = 512;
    private static final java.util.concurrent.ConcurrentHashMap<ShapeKey, VoxelShape> SHAPE_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>(64);

    public static VoxelShape computeShape(Direction facing, PanelConfig cfg) {
        PanelConfig safe = cfg != null ? cfg : PanelConfig.DEFAULT;
        Direction dir = facing != null ? facing : Direction.NORTH;
        float minF = safe.minAlongNormal();
        float maxF = safe.maxAlongNormal();
        ShapeKey key = new ShapeKey(dir, Float.floatToRawIntBits(minF), Float.floatToRawIntBits(maxF));
        VoxelShape cached = SHAPE_CACHE.get(key);
        if (cached != null) return cached;
        double min = minF * 16.0;
        double max = maxF * 16.0;
        VoxelShape built = switch (dir) {
            case SOUTH -> box(0.0, 0.0, min, 16.0, 16.0, max);
            case NORTH -> box(0.0, 0.0, 16.0 - max, 16.0, 16.0, 16.0 - min);
            case EAST -> box(min, 0.0, 0.0, max, 16.0, 16.0);
            case WEST -> box(16.0 - max, 0.0, 0.0, 16.0 - min, 16.0, 16.0);
            case UP -> box(0.0, min, 0.0, 16.0, max, 16.0);
            case DOWN -> box(0.0, 16.0 - max, 0.0, 16.0, 16.0 - min, 16.0);
        };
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
        if (level.isClientSide()) CustomClientHooks.openFreePaintPanel(pos);
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        ItemInteractionResult placement = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
        if (placement != null) return placement;
        if (stack.is(NeoForgeCustomRegistries.FREE_PAINT_BRUSH.get())) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (player.isShiftKeyDown() && isEditorHelperItem(stack)) {
            if (level.isClientSide()) CustomClientHooks.openFreePaintPanel(pos);
            return ItemInteractionResult.sidedSuccess(level.isClientSide());
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    static boolean isEditorHelperItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (HexieWrenchable.isHarmonyWrench(stack)) return true;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && HexieCore.MOD_ID.equals(id.getNamespace()) && "colored_brush".equals(id.getPath());
    }
}
