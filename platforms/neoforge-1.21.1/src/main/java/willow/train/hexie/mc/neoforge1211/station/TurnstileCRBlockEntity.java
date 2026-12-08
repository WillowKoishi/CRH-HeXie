package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.codec.StationNbtCodec;
import willow.train.hexie.station.facilities.StationFacilities;
import willow.train.hexie.station.ticketing.TicketSystem;

/** China Railway (CR) turnstile BlockEntity backed by {@link TicketSystem.TurnstileController}. */
public class TurnstileCRBlockEntity extends BlockEntity {
    private final TicketSystem.TurnstileController controller = new TicketSystem.TurnstileController();

    public TurnstileCRBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public TurnstileCRBlockEntity(BlockPos pos, BlockState state) {
        this(NeoForgeStationRegistries.TURNS_B_BE.get(), pos, state);
    }

    public TicketSystem.TurnstileController controller() { return controller; }
    public boolean isExit() { return controller.isExitMode(); }

    public boolean toggleExit() {
        boolean next = controller.toggleExitMode();
        setChanged();
        return next;
    }

    public void setTimer(int ticks) {
        if (controller.timer() == ticks) return;
        controller.setTimer(ticks);
        setChanged();
    }

    @Override
    protected void loadAdditional(CompoundTag nbt, HolderLookup.Provider registries) {
        super.loadAdditional(nbt, registries);
        controller.restore(
                nbt.getInt(StationNbtCodec.KEY_TIMER),
                false,
                nbt.getBoolean(StationNbtCodec.KEY_EXIT),
                0);
    }

    @Override
    protected void saveAdditional(CompoundTag nbt, HolderLookup.Provider registries) {
        StationNbtCodec.writeTurnstile(nbt, controller.timer(), controller.isExitMode());
        super.saveAdditional(nbt, registries);
    }

    public static void tick(Level world, BlockPos pos, BlockState state, TurnstileCRBlockEntity be) {
        if (world.isClientSide()) return;
        boolean currentlyOpen = state.getValue(TurnstileCRBlock.OPEN);
        TicketSystem.GateTransition transition = be.controller.tickTransition(currentlyOpen);
        switch (transition) {
            case OPENED -> {
                world.playSound(null, pos, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS,
                        StationFacilities.TURNSTILE_DOOR_SOUND_VOLUME, StationFacilities.TURNSTILE_DOOR_SOUND_PITCH);
                world.setBlockAndUpdate(pos, state.setValue(TurnstileCRBlock.OPEN, true));
                be.setChanged();
            }
            case CLOSED -> {
                world.playSound(null, pos, SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS,
                        StationFacilities.TURNSTILE_DOOR_SOUND_VOLUME, StationFacilities.TURNSTILE_DOOR_SOUND_PITCH);
                world.setBlockAndUpdate(pos, state.setValue(TurnstileCRBlock.OPEN, false));
                be.setChanged();
            }
            case TICKING -> be.setChanged();
            case NONE -> {}
        }
    }
}
