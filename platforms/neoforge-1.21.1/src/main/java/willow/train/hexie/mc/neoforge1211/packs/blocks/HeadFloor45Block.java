package willow.train.hexie.mc.neoforge1211.packs.blocks;

import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackHeadCollisionGeometry;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;
import willow.train.hexie.mc.neoforge1211.signage.HeadNumberInteraction;

/**
 * Invisible load-bearing 45-part ({@code part=0..44}) CRH2A head floor cell, verbatim to
 * original {@code HeadFloorBlock}:
 * <ul>
 *   <li>Exact {@link HeadLayoutMath#offset45} root resolution and {@link HeadLayoutMath#mirrorPart45}
 *       horizontal mirroring ({@code P1-22});</li>
 *   <li>Exact per-part clipped floor outline/collision delegated to
 *       {@link PackHeadCollisionGeometry#crh2aHeadFloor};</li>
 *   <li>Exempts replacing {@code part == 17} ({@link HeadLayoutMath#CRH2A_BOGEY_PART}) with a
 *       {@code HEAD_MOUNTED} {@code StandaloneBogeyBlock} from head teardown and schedules a root
 *       refresh tick ({@code P1-23});</li>
 *   <li>ColoredBrush-only CRH2A head-number opening (zero bare-hand shortcuts).</li>
 * </ul>
 */
public final class HeadFloor45Block extends Block implements PartStructure {
    public static final DirectionProperty FACING = PackBlockProperties.FACING;
    public static final IntegerProperty PART = PackBlockProperties.PART_45;

    public HeadFloor45Block(BlockBehaviour.Properties properties) {
        super(properties.dynamicShape());
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(PART, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    /** P1-22: Mirrors both {@link #FACING} and {@link #PART} via {@link HeadLayoutMath#mirrorPart45(int)}. */
    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        if (mirror == Mirror.NONE) return state;
        int part = state.getValue(PART);
        return rotate(state, mirror.getRotation(state.getValue(FACING)))
                .setValue(PART, HeadLayoutMath.mirrorPart45(part));
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return PackHeadCollisionGeometry.crh2aHeadFloor(state.getValue(PART), state.getValue(FACING));
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return getShape(state, world, pos, context);
    }

    @Override
    public boolean isPartMember() {
        return true;
    }

    @Override
    public BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state) {
        return pos.subtract(PackHeadCollisionGeometry.offset45(state.getValue(PART), state.getValue(FACING)));
    }

    @Override
    public Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState ignored) {
        if (level == null || root == null) return Map.of();
        if (level instanceof Level world && !world.hasChunkAt(root)) return Map.of();
        BlockState owner = level.getBlockState(root);
        if (owner.getBlock() instanceof Crh2aHeadBlocks.Crh2aHeadBlock head && head.floorBlock() == this) {
            return head.partCells(level, root, owner);
        }
        return Map.of();
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.getItem() instanceof ColoredBrushItem) {
            BlockPos root = Crh2aHeadBlocks.owner(level, pos, state);
            if (root != null) {
                InteractionResult result = HeadNumberInteraction.open(level, player, root, hand);
                if (result.consumesAction()) {
                    return ItemInteractionResult.sidedSuccess(level.isClientSide);
                }
                if (result == InteractionResult.FAIL) {
                    return ItemInteractionResult.FAIL;
                }
            }
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        BlockPos root = Crh2aHeadBlocks.owner(level, pos, state);
        return root == null ? ItemStack.EMPTY : level.getBlockState(root).getBlock().asItem().getDefaultInstance();
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        var origin = builder.getOptionalParameter(LootContextParams.ORIGIN);
        BlockPos root = origin == null
                ? null
                : Crh2aHeadBlocks.owner(builder.getLevel(), BlockPos.containing(origin), state);
        return root == null
                ? List.of()
                : List.of(builder.getLevel().getBlockState(root).getBlock().asItem().getDefaultInstance());
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        BlockPos root = Crh2aHeadBlocks.owner(level, pos, state);
        if (!level.isClientSide && root != null) {
            level.destroyBlock(root, !player.isCreative(), player);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** P1-23: Exempts replacing {@code part == 17} with a {@code HEAD_MOUNTED} bogey from head teardown. */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        boolean installingBogeySupport = false;
        if (state.getValue(PART) == HeadLayoutMath.CRH2A_BOGEY_PART
                && Crh2aHeadBlocks.isHeadMountedBogey(next)) {
            BlockPos root = partRoot(level, pos, state);
            if (level.hasChunkAt(root)) {
                BlockState rootState = level.getBlockState(root);
                installingBogeySupport = rootState.getBlock() instanceof Crh2aHeadBlocks.Crh2aHeadBlock
                        && rootState.getValue(Crh2aHeadBlocks.Crh2aHeadBlock.FACING) == state.getValue(FACING);
                if (installingBogeySupport && !level.isClientSide) {
                    level.scheduleTick(root, rootState.getBlock(), 1);
                }
            }
        }
        if (!level.isClientSide && !moving && !state.is(next.getBlock())
                && !installingBogeySupport && !PartInstallation.mutating()) {
            BlockPos root = partRoot(level, pos, state);
            if (level.hasChunkAt(root)) {
                BlockState rootState = level.getBlockState(root);
                if (rootState.getBlock() instanceof Crh2aHeadBlocks.Crh2aHeadBlock head
                        && rootState.getValue(Crh2aHeadBlocks.Crh2aHeadBlock.FACING) == state.getValue(FACING)) {
                    Crh2aHeadBlocks.Crh2aHeadBlock.removeOtherParts(
                            level, pos, root, rootState, head.partCells(level, root, rootState));
                }
            }
        }
        super.onRemove(state, level, pos, next, moving);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos,
                                   Block block, BlockPos from, boolean moving) {
        if (level.isClientSide || moving || PartInstallation.mutating()) return;
        BlockPos root = Crh2aHeadBlocks.owner(level, pos, state);
        if (root != null) {
            level.scheduleTick(root, level.getBlockState(root).getBlock(), 1);
        }
    }
}
