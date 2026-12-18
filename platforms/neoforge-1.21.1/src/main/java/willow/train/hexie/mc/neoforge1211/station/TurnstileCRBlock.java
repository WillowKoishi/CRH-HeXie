package willow.train.hexie.mc.neoforge1211.station;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.station.facilities.StationFacilities;

/** China Railway turnstile ({@code hexie:turns_b_block}) with 3 hinge variants and native Harmony Wrench support. */
public class TurnstileCRBlock extends AbstractTurnstileBlock {
    public static final IntegerProperty HINGE = IntegerProperty.create("hinge", 0, 2);

    public TurnstileCRBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(HINGE, 0));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(TurnstileCRBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(HINGE);
    }

    public BlockState getStateForPlacement(Direction direction, int hinge) {
        return defaultBlockState()
                .setValue(FACING, direction)
                .setValue(OPEN, false)
                .setValue(HINGE, Math.floorMod(hinge, StationFacilities.TURNSTILE_CR_HINGE_COUNT));
    }

    public int nextHinge(BlockState state) {
        return StationFacilities.cycleTurnstileCrHinge(state.getValue(HINGE));
    }

    @Override
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        if (context.getPlayer() == null) return InteractionResult.FAIL;
        Level world = context.getLevel();
        if (!world.isClientSide) {
            world.setBlock(context.getClickedPos(), state.setValue(HINGE, nextHinge(state)), Block.UPDATE_CLIENTS);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter view, BlockPos pos, CollisionContext ctx) {
        return FacilityCollision.ForTurnstileCRBlock.getShape(state, view, pos, ctx);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TurnstileCRBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level world, BlockState state, BlockEntityType<T> type) {
        return createTickerHelper(type, NeoForgeStationRegistries.TURNS_B_BE.get(), TurnstileCRBlockEntity::tick);
    }
}
