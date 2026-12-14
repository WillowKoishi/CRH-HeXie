package willow.train.hexie.mc.forge1201.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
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
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.mc.forge1201.base.ItemData;
import willow.train.hexie.mc.forge1201.carbody.PanelExtensionBridge;

/**
 * Free Paint Panel Block (随心涂方块): 6-facing dynamic-thickness sheet with coplanar panel extension,
 * NBT item config carryover, and Shift+Right-Click studio editor launch.
 */
public class FreePaintPanelBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    public FreePaintPanelBlock(Properties properties) {
        super(properties.noOcclusion().dynamicShape().forceSolidOn());
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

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
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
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
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        PanelConfig cfg = level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be
                ? be.config() : PanelConfig.DEFAULT;
        return computeShape(state.getValue(FACING), cfg);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    public static VoxelShape computeShape(Direction facing, PanelConfig cfg) {
        double min = cfg.minAlongNormal() * 16.0;
        double max = cfg.maxAlongNormal() * 16.0;
        return switch (facing) {
            case SOUTH -> box(0.0, 0.0, min, 16.0, 16.0, max);
            case NORTH -> box(0.0, 0.0, 16.0 - max, 16.0, 16.0, 16.0 - min);
            case EAST -> box(min, 0.0, 0.0, max, 16.0, 16.0);
            case WEST -> box(16.0 - max, 0.0, 0.0, 16.0 - min, 16.0, 16.0);
            case UP -> box(0.0, min, 0.0, 16.0, max, 16.0);
            case DOWN -> box(0.0, 16.0 - max, 0.0, 16.0, 16.0 - min, 16.0);
        };
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        if (!stack.isEmpty()) {
            InteractionResult placement = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
            if (placement != null) return placement;
            if (stack.is(ForgeCustomRegistries.FREE_PAINT_BRUSH.get())) {
                return InteractionResult.PASS;
            }
            if (player.isShiftKeyDown() && isEditorHelperItem(stack)) {
                if (level.isClientSide()) CustomClientHooks.openFreePaintPanel(pos);
                return InteractionResult.sidedSuccess(level.isClientSide());
            }
            return InteractionResult.PASS;
        }
        if (!player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide()) CustomClientHooks.openFreePaintPanel(pos);
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    static boolean isEditorHelperItem(ItemStack stack) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null || !HexieCore.MOD_ID.equals(id.getNamespace())) return false;
        String p = id.getPath();
        return "harmony_wrench".equals(p) || "floor_switcher".equals(p) || "colored_brush".equals(p);
    }
}
