package willow.train.hexie.mc.neoforge1211.station;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.mc.neoforge1211.base.HexieSounds;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.station.facilities.StationFacilities;

/** Station / level-crossing megaphone ({@code hexie:megaphone}), unconditional setBlock(flag=2) and ZERO cooldown. */
public class MegaphoneBlock extends BaseEntityBlock {
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;

    public MegaphoneBlock(BlockBehaviour.Properties properties) {
        super(properties);
        this.registerDefaultState(this.stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(MegaphoneBlock::new);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, @NotNull BlockPos pos,
                                   @NotNull Block block, @NotNull BlockPos fromPos, boolean isMoving) {
        boolean flag = level.hasNeighborSignal(pos);
        level.setBlock(pos, state.setValue(POWERED, flag), 2);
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
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState()
                .setValue(FACING, context.getHorizontalDirection())
                .setValue(POWERED, false);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, POWERED);
    }

    private InteractionResult ring(Level level, BlockPos pos) {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        level.blockEvent(pos, this, 0, 0);
        return InteractionResult.CONSUME;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        return ring(level, pos);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        return InteractionResults.toItemResult(ring(level, pos));
    }

    @Override
    public boolean triggerEvent(@NotNull BlockState state, Level level, BlockPos pos, int id, int param) {
        level.playLocalSound(
                pos.getX(), pos.getY(), pos.getZ(),
                HexieSounds.CROSSING_RINGING.get(),
                SoundSource.BLOCKS,
                StationFacilities.MegaphoneController.RING_SOUND_VOLUME,
                StationFacilities.MegaphoneController.RING_SOUND_PITCH,
                false);
        level.addParticle(ParticleTypes.NOTE,
                pos.getX() + StationFacilities.MegaphoneController.NOTE_PARTICLE_OFFSET_X,
                pos.getY() + StationFacilities.MegaphoneController.NOTE_PARTICLE_OFFSET_Y,
                pos.getZ() + StationFacilities.MegaphoneController.NOTE_PARTICLE_OFFSET_Z,
                StationFacilities.MegaphoneController.NOTE_PARTICLE_COLOR,
                0.0D,
                0.0D);
        return true;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new MegaphoneBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return createTickerHelper(type, NeoForgeStationRegistries.MEGAPHONE_BE.get(), MegaphoneBlockEntity::tick);
    }
}
