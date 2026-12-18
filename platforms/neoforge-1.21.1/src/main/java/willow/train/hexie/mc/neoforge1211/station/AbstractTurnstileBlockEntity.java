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

/** Open and hinge are block properties. Only the timer and gate direction are persisted here. */
public abstract class AbstractTurnstileBlockEntity extends BlockEntity {
    private final TicketSystem.TurnstileController controller = new TicketSystem.TurnstileController();

    protected AbstractTurnstileBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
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
        BlockState state = getBlockState();
        controller.restore(nbt.getInt(StationNbtCodec.KEY_TIMER), state.getValue(AbstractTurnstileBlock.OPEN),
                nbt.getBoolean(StationNbtCodec.KEY_EXIT), state.getOptionalValue(TurnstileCRBlock.HINGE).orElse(0));
    }

    @Override
    protected void saveAdditional(CompoundTag nbt, HolderLookup.Provider registries) {
        StationNbtCodec.writeTurnstile(nbt, controller.timer(), controller.isExitMode());
        super.saveAdditional(nbt, registries);
    }

    final void tickGate(Level world, BlockPos pos, BlockState state) {
        if (world.isClientSide()) return;
        var transition = controller.tickTransition(state.getValue(AbstractTurnstileBlock.OPEN));
        if (transition == TicketSystem.GateTransition.NONE) return;
        if (transition != TicketSystem.GateTransition.TICKING) {
            boolean open = controller.isOpen();
            world.playSound(null, pos, open ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE,
                    SoundSource.BLOCKS, StationFacilities.TURNSTILE_DOOR_SOUND_VOLUME,
                    StationFacilities.TURNSTILE_DOOR_SOUND_PITCH);
            world.setBlockAndUpdate(pos, state.setValue(AbstractTurnstileBlock.OPEN, open));
        }
        setChanged();
    }
}
