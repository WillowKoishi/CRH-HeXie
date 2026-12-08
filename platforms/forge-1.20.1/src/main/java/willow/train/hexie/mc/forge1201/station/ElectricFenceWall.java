package willow.train.hexie.mc.forge1201.station;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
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
import willow.train.hexie.mc.forge1201.base.HexieWrenchable;
import willow.train.hexie.mc.forge1201.carbody.HorizontalBlockBase;
import willow.train.hexie.station.facilities.StationFacilities;

/**
 * Platform screen wall ({@code hexie:electric_fence_wall_block}).
 * Fixes legacy bug #1: cycles {@code TYPE 0..2} using native Harmony Wrench ({@link HexieWrenchable#isHarmonyWrench})
 * instead of hardcoded {@code create:wrench}.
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

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        if (HexieWrenchable.isHarmonyWrench(stack)) {
            if (!level.isClientSide) {
                // Match original FacilityBlockInteract: shift -> next (+1), normal -> prev (-1)
                int nextType = StationFacilities.cycleElectricFenceWallType(state.getValue(TYPE), !player.isShiftKeyDown());
                level.setBlock(pos, state.setValue(TYPE, nextType), Block.UPDATE_CLIENTS);
                HexieWrenchable.playRotateSound(level, pos);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return super.use(state, level, pos, player, hand, hit);
    }
}
