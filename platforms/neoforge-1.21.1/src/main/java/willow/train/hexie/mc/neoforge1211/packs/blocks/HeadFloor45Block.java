package willow.train.hexie.mc.neoforge1211.packs.blocks;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackHeadCollisionGeometry;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;
import willow.train.hexie.mc.neoforge1211.signage.HeadNumberInteraction;

/** CRH2A floors have clipped collision shapes and an integrated bogey mount at part 17. */
public final class HeadFloor45Block extends HeadFloorBlock {
    public static final DirectionProperty FACING = PackBlockProperties.FACING;
    public static final IntegerProperty PART = PackBlockProperties.PART_45;

    public HeadFloor45Block(BlockBehaviour.Properties properties) {
        super(properties, PART);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    @Override
    int mirrorPart(int index) {
        return HeadLayoutMath.mirrorPart45(index);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return PackHeadCollisionGeometry.crh2aHeadFloor(state.getValue(PART), state.getValue(FACING));
    }

    @Override
    public BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state) {
        return pos.subtract(PackHeadCollisionGeometry.offset45(state.getValue(PART), state.getValue(FACING)));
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
    protected void onMemberReplaced(Level level, BlockPos pos, BlockState state, BlockState next, boolean moving) {
        if (state.getValue(PART) == HeadLayoutMath.CRH2A_BOGEY_PART && Crh2aHeadBlocks.isHeadMountedBogey(next)) {
            scheduleRepair(level, pos, state);
            return;
        }
        if (moving || PartInstallation.mutating()) return;
        BlockPos root = Crh2aHeadBlocks.owner(level, pos, state);
        if (root == null) return;
        BlockState head = level.getBlockState(root);
        Crh2aHeadBlocks.Crh2aHeadBlock.removeOtherParts(level, pos, root, head, partCells(level, root, head));
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos,
                                   Block block, BlockPos from, boolean moving) {
        if (level.isClientSide || moving || PartInstallation.mutating()) return;
        scheduleRepair(level, pos, state);
    }

    private static void scheduleRepair(Level level, BlockPos pos, BlockState state) {
        BlockPos root = Crh2aHeadBlocks.owner(level, pos, state);
        if (root != null) level.scheduleTick(root, level.getBlockState(root).getBlock(), 1);
    }
}
