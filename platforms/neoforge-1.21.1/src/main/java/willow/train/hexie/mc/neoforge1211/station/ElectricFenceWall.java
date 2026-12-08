package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase;
import willow.train.hexie.station.facilities.StationFacilities;

/**
 * Platform screen wall ({@code hexie:electric_fence_wall_block}).
 * Cycles {@code TYPE 0..2} using native Harmony Wrench ({@link HexieWrenchable#isHarmonyWrench}).
 */
public class ElectricFenceWall extends HorizontalBlockBase implements HexieWrenchable {
    public static final IntegerProperty TYPE = IntegerProperty.create("type", 0, 2);

    public ElectricFenceWall(BlockBehaviour.Properties properties) {
        super(properties);
        this.registerDefaultState(this.defaultBlockState().setValue(TYPE, 0).setValue(FACING, Direction.NORTH));
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FacilityCollision.ForElectricFenceWall.getShape(state, level, pos, context);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(TYPE);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection()).setValue(TYPE, 0);
    }

    public BlockState getStateForPlacement(Direction direction, int type) {
        return defaultBlockState().setValue(FACING, direction).setValue(TYPE, Math.floorMod(type, 3));
    }

    private InteractionResult cycleWallType(BlockState state, Level level, BlockPos pos,
                                            Player player, Direction face, ItemStack stack, boolean reverse) {
        if (player != null && (player.isSpectator() || !player.mayBuild()
                || !level.mayInteract(player, pos) || !player.mayUseItemAt(pos, face, stack))) {
            return InteractionResult.FAIL;
        }
        if (!level.isClientSide) {
            int nextType = StationFacilities.cycleElectricFenceWallType(state.getValue(TYPE), reverse);
            level.setBlock(pos, state.setValue(TYPE, nextType), Block.UPDATE_CLIENTS);
            HexieWrenchable.playRotateSound(level, pos);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        return cycleWallType(state, context.getLevel(), context.getClickedPos(),
                context.getPlayer(), context.getClickedFace(), context.getItemInHand(), true);
    }

    @Override
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        return cycleWallType(state, context.getLevel(), context.getClickedPos(),
                context.getPlayer(), context.getClickedFace(), context.getItemInHand(), false);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (HexieWrenchable.isHarmonyWrench(stack)) {
            InteractionResult res = cycleWallType(state, level, pos, player, hit.getDirection(), stack, !player.isShiftKeyDown());
            return res.consumesAction() ? ItemInteractionResult.sidedSuccess(level.isClientSide) : ItemInteractionResult.FAIL;
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }
}
