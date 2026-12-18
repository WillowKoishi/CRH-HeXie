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
import net.minecraft.world.item.Item;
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
import willow.train.hexie.mc.neoforge1211.audio.MegaphoneEasterEggAudioHooks;
import willow.train.hexie.mc.neoforge1211.audio.MegaphoneEasterEggRules;
import willow.train.hexie.mc.neoforge1211.base.HexieSounds;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.mc.neoforge1211.packs.df11g.Df11gPackRegistries;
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
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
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

    public static boolean isEasterEggTriggerItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        Item item = stack.getItem();
        return item == Df11gPackRegistries.DF11G_FRONT2.asItem()
                || item == Df11gPackRegistries.DF11G_COWCATCHER.asItem();
    }

    private InteractionResult handleRightClick(Level level, BlockPos pos, ItemStack stack) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        MegaphoneBlockEntity be = level.getBlockEntity(pos) instanceof MegaphoneBlockEntity m ? m : null;
        boolean playing = be != null && be.isEasterEggPlaying();
        int eventId = MegaphoneEasterEggRules.resolveRightClickEvent(playing, isEasterEggTriggerItem(stack));
        if (be != null) {
            if (eventId == MegaphoneEasterEggRules.EVENT_EASTER_EGG_START) {
                be.setEasterEggPlaying(true);
            } else if (eventId == MegaphoneEasterEggRules.EVENT_EASTER_EGG_STOP) {
                be.setEasterEggPlaying(false);
            }
        }
        level.blockEvent(pos, this, eventId, 0);
        return InteractionResult.CONSUME;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        return handleRightClick(level, pos, ItemStack.EMPTY);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        return InteractionResults.toItemResult(handleRightClick(level, pos, stack));
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock())) {
            if (level.getBlockEntity(pos) instanceof MegaphoneBlockEntity be) {
                be.setEasterEggPlaying(false);
            }
            if (level.isClientSide) {
                MegaphoneEasterEggAudioHooks.stopEasterEgg(pos);
            }
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    public boolean triggerEvent(@NotNull BlockState state, Level level, BlockPos pos, int id, int param) {
        if (id == MegaphoneEasterEggRules.EVENT_EASTER_EGG_START) {
            if (level.isClientSide) {
                MegaphoneEasterEggAudioHooks.startEasterEgg(pos);
                emitNoteParticle(level, pos);
            }
            return true;
        }
        if (id == MegaphoneEasterEggRules.EVENT_EASTER_EGG_STOP) {
            if (level.isClientSide) {
                MegaphoneEasterEggAudioHooks.stopEasterEgg(pos);
            }
            return true;
        }
        level.playLocalSound(
                pos.getX(), pos.getY(), pos.getZ(),
                HexieSounds.CROSSING_RINGING.get(),
                SoundSource.BLOCKS,
                StationFacilities.MegaphoneController.RING_SOUND_VOLUME,
                StationFacilities.MegaphoneController.RING_SOUND_PITCH,
                false);
        emitNoteParticle(level, pos);
        return true;
    }

    private static void emitNoteParticle(Level level, BlockPos pos) {
        level.addParticle(ParticleTypes.NOTE,
                pos.getX() + StationFacilities.MegaphoneController.NOTE_PARTICLE_OFFSET_X,
                pos.getY() + StationFacilities.MegaphoneController.NOTE_PARTICLE_OFFSET_Y,
                pos.getZ() + StationFacilities.MegaphoneController.NOTE_PARTICLE_OFFSET_Z,
                StationFacilities.MegaphoneController.NOTE_PARTICLE_COLOR,
                0.0D,
                0.0D);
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
