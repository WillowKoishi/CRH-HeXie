package willow.train.hexie.mc.forge1201.custom;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.FreePaintRoofGeometry;
import willow.train.hexie.mc.forge1201.base.ItemData;
import willow.train.hexie.mc.forge1201.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;

/**
 * Free Paint Roof Block (随心涂·车棚): 3-zone parametric roof whose exact VoxelShape comes from
 * `:core` {@link FreePaintRoofGeometry#computeCollisionBoxes}, with Harmony Wrench AC-cutout toggle.
 */
public class FreePaintRoofBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;

    public FreePaintRoofBlock(Properties properties) {
        super(properties.noOcclusion().dynamicShape().forceSolidOn());
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN);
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
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FreePaintRoofBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (placer == null) return;
        if (level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be) {
            if (ItemData.getTagElement(stack, FreePaintNbtCodec.ROOF_NBT_KEY) != null) {
                be.setConfig(FreePaintNbtCodec.readRoof(ItemData.getTag(stack)));
            }
        }
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        RoofConfig cfg = level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be
                ? be.config() : RoofConfig.DEFAULT;
        return computeShape(state.getValue(FACING), cfg, state.getValue(OPEN));
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    public static VoxelShape computeShape(Direction facing, RoofConfig cfg, boolean open) {
        List<AABB> boxes = FreePaintRoofGeometry.computeCollisionBoxes(
                ForgeLevelBlockSpace.toFace(facing), cfg, open);
        VoxelShape shape = Shapes.empty();
        for (AABB b : boxes) {
            shape = Shapes.or(shape, Shapes.box(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()));
        }
        return shape;
    }

    public static BlockState toggleAcCutout(BlockState state) {
        return state.cycle(OPEN);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        ItemStack wrench = (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) ? player.getOffhandItem() : stack;
        if (isHarmonyWrench(wrench) && !player.isShiftKeyDown()) {
            if (!canEdit(player, level, pos, hit, wrench)) return InteractionResult.FAIL;
            if (!level.isClientSide) {
                BlockState next = toggleAcCutout(state);
                if (!level.setBlock(pos, next, Block.UPDATE_ALL)) return InteractionResult.FAIL;
                level.playSound(null, pos,
                        next.getValue(OPEN) ? SoundEvents.IRON_TRAPDOOR_OPEN : SoundEvents.IRON_TRAPDOOR_CLOSE,
                        SoundSource.BLOCKS, 0.7f, next.getValue(OPEN) ? 1.15f : 0.92f);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (!stack.isEmpty()) {
            InteractionResult placement = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
            if (placement != null) return placement;
            if (stack.is(ForgeCustomRegistries.FREE_PAINT_BRUSH.get())) {
                return InteractionResult.PASS;
            }
            if (player.isShiftKeyDown() && FreePaintPanelBlock.isEditorHelperItem(stack)) {
                if (level.isClientSide()) CustomClientHooks.openFreePaintRoof(pos);
                return InteractionResult.sidedSuccess(level.isClientSide());
            }
            return InteractionResult.PASS;
        }
        if (!player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide()) CustomClientHooks.openFreePaintRoof(pos);
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    private static boolean isHarmonyWrench(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null || !HexieCore.MOD_ID.equals(id.getNamespace())) return false;
        return "harmony_wrench".equals(id.getPath()) || "floor_switcher".equals(id.getPath());
    }

    private static boolean canEdit(Player player, Level level, BlockPos pos, BlockHitResult hit, ItemStack stack) {
        return !player.isSpectator() && player.mayBuild() && player.level() == level
                && level.mayInteract(player, pos) && player.mayUseItemAt(pos, hit.getDirection(), stack);
    }
}
