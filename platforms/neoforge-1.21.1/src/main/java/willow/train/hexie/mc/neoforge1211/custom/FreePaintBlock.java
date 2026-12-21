package willow.train.hexie.mc.neoforge1211.custom;

import com.google.common.cache.CacheBuilder;
import java.util.concurrent.ConcurrentMap;
import net.minecraft.core.BlockPos;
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
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;

/** Shared placement, item transfer and editing for the three configurable paint blocks. */
public abstract class FreePaintBlock<C extends PaintConfig> extends BaseEntityBlock {
    private final DirectionProperty facing;
    private final FreePaintVariant<C> variant;

    FreePaintBlock(Properties properties, DirectionProperty facing, FreePaintVariant<C> variant) {
        super(properties.noOcclusion().dynamicShape().forceSolidOn());
        this.facing = facing;
        this.variant = variant;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(facing, ctx.getHorizontalDirection().getOpposite());
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(facing, rotation.rotate(state.getValue(facing)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(facing)));
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (placer == null) return;
        var entity = variant.entity(level, pos);
        if (entity == null) return;
        var format = variant.format();
        var tag = ItemData.getTagElement(stack, format.key());
        if (tag != null) entity.setConfig(format.reader().apply(tag));
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        var entity = variant.entity(level, pos);
        return entity == null ? super.getCloneItemStack(state, target, level, pos, player)
                : variant.stack(asItem(), entity.config());
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide()) {
            FreePaintServerStore.releaseWorldCell(level, pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    protected C config(BlockGetter level, BlockPos pos) {
        var entity = variant.entity(level, pos);
        return entity == null ? variant.format().defaults() : entity.config();
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    /** Evict individual shapes instead of discarding a whole warm cache on the next miss. */
    protected static <K> ConcurrentMap<K, VoxelShape> shapeCache() {
        return CacheBuilder.newBuilder().maximumSize(512).<K, VoxelShape>build().asMap();
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide()) variant.openEditor().accept(pos);
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (variant != FreePaintVariant.OMNI) {
            ItemInteractionResult placement = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
            if (placement != null) return placement;
        }
        if (stack.is(NeoForgeCustomRegistries.FREE_PAINT_BRUSH.get())) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (player.isShiftKeyDown() && isEditorHelperItem(stack)) {
            if (level.isClientSide()) variant.openEditor().accept(pos);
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
