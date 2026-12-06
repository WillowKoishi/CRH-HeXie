package willow.train.hexie.world.blocks.paint;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.FloorSwitcherItemView;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.FreePaintRoofGeometry;
import willow.train.hexie.core.util.general.ItemData;
import willow.train.hexie.world.blockentity.paint.FreePaintRoofBlockEntity;
import willow.train.hexie.world.blocks.parts.ModelRenderBounds;
import willow.train.hexie.world.placement.TrainPanelPlacement;

/**
 * Free Paint Roof Block (随心涂·车棚):
 * <ul>
 *   <li>3 customizable zones (Red wall panel with adjustable height 0..16, Yellow eave/ceiling/gutter/AC deck,
 *       Blue curved upper roof crown) plus independent vertical fine-adjustment offset (-8..+8).</li>
 *   <li>Right-clicking with Harmony Wrench (和谐扳手, {@link FloorSwitcherItemView}) without sneaking toggles
 *       {@link #OPEN}: {@code false} = full roof crown, {@code true} = blue crown cut out for FreePlace AC units.</li>
 *   <li>Shift+Right-Click with empty hand / wrench / brush, or plain Right-Click with FreePaint Brush, opens the
 *       Mac OS X Aqua 3D Free Paint Roof studio.</li>
 * </ul>
 */
public class FreePaintRoofBlock extends BaseEntityBlock implements ModelRenderBounds {
    public static final MapCodec<FreePaintRoofBlock> CODEC = simpleCodec(FreePaintRoofBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    /** false = full curved roof (blue zone ON); true = AC cutout mode (blue zone OFF). */
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;

    public FreePaintRoofBlock(Properties properties) {
        super(properties.noOcclusion().dynamicShape());
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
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
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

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
            if (ItemData.getTagElement(stack, FreePaintRoofConfig.NBT_KEY) != null) {
                FreePaintRoofConfig itemCfg = FreePaintRoofConfig.readNbt(ItemData.getTag(stack));
                be.setConfig(itemCfg);
            }
        }
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        return buildPickedStack(level, pos, player);
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        return buildPickedStack(level, pos, null);
    }

    private ItemStack buildPickedStack(LevelReader level, BlockPos pos, @Nullable Player player) {
        ItemStack base = new ItemStack(this);
        if (level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be) {
            FreePaintRoofConfig cfg = be.config();
            if (!cfg.equals(FreePaintRoofConfig.DEFAULT)) {
                ItemStack configured = new ItemStack(this);
                ItemData.setTagElement(configured, FreePaintRoofConfig.NBT_KEY, cfg.writeNbt());
                if (player == null || player.getAbilities().instabuild
                        || player.getInventory().findSlotMatchingItem(configured) != -1) {
                    return configured;
                }
            }
        }
        return base;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        FreePaintRoofConfig cfg = FreePaintRoofConfig.DEFAULT;
        if (level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be) {
            cfg = be.config();
        }
        return FreePaintRoofGeometry.computeShape(state.getValue(FACING), cfg, state.getValue(OPEN));
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    @Override
    public AABB modelRenderBounds(BlockState state) {
        return FreePaintRoofGeometry.computeRenderBounds(
                state.getValue(FACING), FreePaintRoofConfig.DEFAULT, state.getValue(OPEN));
    }

    public static BlockState toggleAcCutout(BlockState state) {
        return state.cycle(OPEN);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide()) {
            var client = HexieBridges.Client.freePaintClient();
            if (client != null) {
                client.openWorldRoofEditor(pos);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        // 1. Harmony Wrench (plain right-click, mainhand or offhand when mainhand empty) toggles the blue AC-cutout crown!
        ItemStack wrench = stack;
        if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) {
            wrench = player.getOffhandItem();
        }
        if (wrench.getItem() instanceof FloorSwitcherItemView && !player.isShiftKeyDown()) {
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

        if (stack.isEmpty()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        // 2. Assist-extend placement along roof axis (automatically copies FACING and OPEN)
        var placement = TrainPanelPlacement.place(stack, state, level, pos, player, hand, hit);
        if (placement != null) {
            return placement;
        }

        // 3. Let FreePaintBrushItem handle its own edit / shift-stamp interactions
        if (stack.getItem() == HexieBridges.worldRegistry().editablePanelItemInit().freePaintBrush()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        // 4. Crouch + right-click with Harmony Wrench or Colored Brush opens the Free Paint Roof editor
        if (player.isShiftKeyDown() && (stack.getItem() == HexieBridges.worldRegistry().allItemsInit().harmonyWrench()
                || stack.getItem() == HexieBridges.worldRegistry().editablePanelItemInit().coloredBrush())) {
            if (level.isClientSide()) {
                var client = HexieBridges.Client.freePaintClient();
                if (client != null) client.openWorldRoofEditor(pos);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide());
        }

        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    private static boolean canEdit(Player player, Level level, BlockPos pos, BlockHitResult hit, ItemStack stack) {
        return !player.isSpectator() && player.mayBuild() && player.level() == level
                && level.mayInteract(player, pos) && player.mayUseItemAt(pos, hit.getDirection(), stack);
    }
}
