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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintOmniGeometry;
import willow.train.hexie.core.util.general.ItemData;
import willow.train.hexie.world.blockentity.paint.FreePaintOmniBlockEntity;
import willow.train.hexie.world.blocks.parts.ModelRenderBounds;

/**
 * Free Paint Omni Block (随心涂·万象方块):
 * <ul>
 *   <li>Universal 6-face customizable cuboid supporting 4-way horizontal facing (so local Y / height is always
 *       world-vertical UP matching the 3D studio viewport), custom 3-axis size (1..32 sixteenths),
 *       3-axis offset (-16..+16 sixteenths), dual UV modes (pixel-lock / stretch-fit), and optional no-collision mode.</li>
 *   <li>Uses standard placement facing the player horizontally without auto-extending so intricate fixtures place accurately.</li>
 *   <li>Shift+Right-Click with empty hand / wrench / colored brush, or plain Right-Click with FreePaint Brush,
 *       opens the Mac OS X Tiger Aqua 3D Omni studio editor.</li>
 * </ul>
 */
public class FreePaintOmniBlock extends BaseEntityBlock implements ModelRenderBounds {
    public static final MapCodec<FreePaintOmniBlock> CODEC = simpleCodec(FreePaintOmniBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    public FreePaintOmniBlock(Properties properties) {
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
        return new FreePaintOmniBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (placer == null) return;
        if (level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be) {
            if (ItemData.getTagElement(stack, FreePaintOmniConfig.NBT_KEY) != null) {
                FreePaintOmniConfig itemCfg = FreePaintOmniConfig.readNbt(ItemData.getTag(stack));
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
        if (level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be) {
            FreePaintOmniConfig cfg = be.config();
            if (!cfg.equals(FreePaintOmniConfig.DEFAULT)) {
                ItemStack configured = new ItemStack(this);
                ItemData.setTagElement(configured, FreePaintOmniConfig.NBT_KEY, cfg.writeNbt());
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
        FreePaintOmniConfig cfg = FreePaintOmniConfig.DEFAULT;
        if (level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be) {
            cfg = be.config();
        }
        return FreePaintOmniGeometry.computeShape(state.getValue(FACING), cfg);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be && be.config().noCollision()) {
            return Shapes.empty();
        }
        return getShape(state, level, pos, context);
    }

    @Override
    public AABB modelRenderBounds(BlockState state) {
        // Worst-case expanded local bounds for culling when BE config is unavailable
        return new AABB(-1.5, -1.5, -1.5, 2.5, 2.5, 2.5);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide()) {
            var client = HexieBridges.Client.freePaintClient();
            if (client != null) {
                client.openWorldOmniEditor(pos);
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
        if (stack.getItem() == HexieBridges.worldRegistry().editablePanelItemInit().freePaintBrush()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (player.isShiftKeyDown() && (stack.getItem() == HexieBridges.worldRegistry().allItemsInit().harmonyWrench()
                || stack.getItem() == HexieBridges.worldRegistry().editablePanelItemInit().coloredBrush())) {
            if (level.isClientSide()) {
                var client = HexieBridges.Client.freePaintClient();
                if (client != null) client.openWorldOmniEditor(pos);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide());
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }
}
