package willow.train.hexie.world.blocks.paint;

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
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.util.general.ItemData;
import willow.train.hexie.world.blockentity.paint.FreePaintPanelBlockEntity;
import willow.train.hexie.world.placement.TrainPanelPlacement;

/**
 * Free Paint Panel Block (随心涂方块):
 * - Modeled after the 25G carriage panel (1x1 sheet, default 2/16 thickness).
 * - Supports all 6 facings (NORTH/SOUTH/EAST/WEST/UP/DOWN).
 * - Dynamic VoxelShape reflects editable thickness (1..16) and translation along the thickness axis.
 * - Right-clicking with empty hand or FreePaint brush opens the pixel editor / saved preset switcher.
 * - Shift+Right-Click with FreePaint brush stamps the active livery; Alt+Right-Click samples this panel.
 */
public class FreePaintPanelBlock extends BaseEntityBlock {
    public static final MapCodec<FreePaintPanelBlock> CODEC = simpleCodec(FreePaintPanelBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    public FreePaintPanelBlock(Properties properties) {
        super(properties.noOcclusion().dynamicShape());
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        Direction face = ctx.getClickedFace();
        if (ctx.isSecondaryUseActive()) {
            return defaultBlockState().setValue(FACING, ctx.getNearestLookingDirection().getOpposite());
        }
        return defaultBlockState().setValue(FACING, face);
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
        return new FreePaintPanelBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (placer == null) return;
        if (level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be) {
            if (ItemData.getTagElement(stack, FreePaintConfig.NBT_KEY) != null) {
                FreePaintConfig itemCfg = FreePaintConfig.readNbt(ItemData.getTag(stack));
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
        if (level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be) {
            FreePaintConfig cfg = be.config();
            if (!cfg.equals(FreePaintConfig.DEFAULT)) {
                ItemStack configured = new ItemStack(this);
                ItemData.setTagElement(configured, FreePaintConfig.NBT_KEY, cfg.writeNbt());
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
        FreePaintConfig cfg = FreePaintConfig.DEFAULT;
        if (level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be) {
            cfg = be.config();
        }
        return computeShape(state.getValue(FACING), cfg);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    /**
     * Computes exact AABB VoxelShape matching the rendered panel geometry for any of the 6 facings,
     * thickness (1..16 sixteenths), and depthOffset along the thickness normal axis.
     * For facing F, the slab sits on the F-opposite side at [min..max] advancing toward F:
     *   - NORTH (front faces -Z): Z in [16 - max*16 .. 16 - min*16]
     *   - SOUTH (front faces +Z): Z in [min*16 .. max*16]
     *   - WEST  (front faces -X): X in [16 - max*16 .. 16 - min*16]
     *   - EAST  (front faces +X): X in [min*16 .. max*16]
     *   - DOWN  (front faces -Y): Y in [16 - max*16 .. 16 - min*16]
     *   - UP    (front faces +Y): Y in [min*16 .. max*16]
     */
    public static VoxelShape computeShape(Direction facing, FreePaintConfig cfg) {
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
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        // Only crouch + right-click opens the Free Paint studio on a placed panel, so plain right-clicking
        // never accidentally steals focus during building / placement.
        if (!player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide()) {
            var client = HexieBridges.Client.freePaintClient();
            if (client != null) {
                client.openWorldEditor(pos);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        // Assist-extend placement (same as all other carriage panels: extend along the panel's plane when not crouching)
        var placement = TrainPanelPlacement.place(stack, state, level, pos, player, hand, hit);
        if (placement != null) {
            return placement;
        }
        // Let the FreePaintBrushItem handle its own Shift-stamp / open-editor interactions
        if (stack.getItem() == HexieBridges.worldRegistry().editablePanelItemInit().freePaintBrush()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        // Crouch + right-click with wrench / colored brush also opens the Free Paint editor
        if (player.isShiftKeyDown() && (stack.getItem() == HexieBridges.worldRegistry().allItemsInit().harmonyWrench()
                || stack.getItem() == HexieBridges.worldRegistry().editablePanelItemInit().coloredBrush())) {
            if (level.isClientSide()) {
                var client = HexieBridges.Client.freePaintClient();
                if (client != null) client.openWorldEditor(pos);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide());
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }
}
