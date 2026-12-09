package willow.train.hexie.compat.create.blocks;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.foundation.block.IBE;
import java.util.Locale;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.SignalGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/** HeXie color-light track signal block backed by Create's signal boundary system. */
public class ThroughSignalBlock extends HorizontalDirectionalBlock
        implements IBE<ThroughSignalBlockEntity>, IWrenchable {

    public static final EnumProperty<SignalType> THROUGH_TYPE =
            EnumProperty.create("through_type", SignalType.class);
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;

    public enum SignalType implements StringRepresentable {
        ENTRY_SIGNAL, CROSS_SIGNAL;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public ThroughSignalBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState()
                .setValue(THROUGH_TYPE, SignalType.ENTRY_SIGNAL)
                .setValue(POWERED, false));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return simpleCodec(ThroughSignalBlock::new);
    }

    @Override
    public Class<ThroughSignalBlockEntity> getBlockEntityClass() {
        return ThroughSignalBlockEntity.class;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder.add(FACING, THROUGH_TYPE, POWERED));
    }

    @Override
    public boolean shouldCheckWeakPower(BlockState state, SignalGetter world, BlockPos pos, Direction side) {
        return false;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        if (state == null) {
            return null;
        }
        Direction facing = SignalPlacementContext.consume(context, context.getHorizontalDirection().getOpposite());
        return defaultBlockState()
                .setValue(FACING, facing)
                .setValue(POWERED, context.getLevel().hasNeighborSignal(context.getClickedPos()));
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block changedBlock,
                                BlockPos changedPos, boolean moving) {
        if (!level.isClientSide) {
            updateFromRedstone(state, level, pos);
        }
    }

    private void updateFromRedstone(BlockState state, Level level, BlockPos pos) {
        boolean receivesPower = level.hasNeighborSignal(pos);
        if (receivesPower && !state.getValue(POWERED)) {
            level.setBlock(pos, state.setValue(POWERED, true), Block.UPDATE_CLIENTS);
        } else if (!receivesPower && state.getValue(POWERED)) {
            level.scheduleTick(pos, this, 4);
        }
    }

    @Override
    public void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!level.hasNeighborSignal(pos) && state.getValue(POWERED)) {
            level.setBlock(pos, state.setValue(POWERED, false), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    public void onRemove(BlockState state, Level worldIn, BlockPos pos, BlockState newState, boolean isMoving) {
        IBE.onRemove(state, worldIn, pos, newState);
    }

    @Override
    public BlockEntityType<? extends ThroughSignalBlockEntity> getBlockEntityType() {
        return SemaphoreEntityInit.HX_SEMAPHORE.get();
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        withBlockEntityDo(level, pos, ste -> {
            SignalBoundary signal = ste.getSignal();
            Player player = context.getPlayer();
            if (signal != null) {
                signal.cycleSignalType(pos);
                if (player != null) {
                    player.displayClientMessage(Component.translatable(
                            "create.through_signal.mode_change." + signal.getTypeFor(pos).getSerializedName()), true);
                }
            } else if (player != null) {
                player.displayClientMessage(Component.translatable("create.through_signal.cannot_change_mode"), true);
            }
        });
        return InteractionResult.SUCCESS;
    }

    @Override
    public boolean hasAnalogOutputSignal(BlockState state) {
        return true;
    }

    @Override
    public int getAnalogOutputSignal(BlockState state, Level blockAccess, BlockPos pos) {
        return getBlockEntityOptional(blockAccess, pos)
                .filter(ThroughSignalBlockEntity::isPowered)
                .map(ignored -> 15)
                .orElse(0);
    }
}
