package willow.train.hexie.mc.forge1201.station;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.station.ticketing.TicketSystem;

/** China Railway (CR) turnstile BlockEntity backed by {@link TicketSystem.TurnstileController}. */
public class TurnstileCRBlockEntity extends BlockEntity {
    private final TicketSystem.TurnstileController controller = new TicketSystem.TurnstileController();

    public TurnstileCRBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public TurnstileCRBlockEntity(BlockPos pos, BlockState state) {
        this(ForgeStationRegistries.TURNS_B_BE.get(), pos, state);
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
    public void load(CompoundTag nbt) {
        super.load(nbt);
        controller.restore(nbt.getInt("timer"), false, nbt.getBoolean("exit"), 0);
    }

    @Override
    protected void saveAdditional(CompoundTag nbt) {
        nbt.putInt("timer", controller.timer());
        nbt.putBoolean("exit", controller.isExitMode());
        super.saveAdditional(nbt);
    }

    public static void tick(Level world, BlockPos pos, BlockState state, TurnstileCRBlockEntity be) {
        if (world.isClientSide()) return;
        boolean currentlyOpen = state.getValue(TurnstileCRBlock.OPEN);
        TicketSystem.GateTransition transition = be.controller.tickTransition(currentlyOpen);
        switch (transition) {
            case OPENED -> {
                world.playSound(null, pos, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 1f, 1f);
                world.setBlockAndUpdate(pos, state.setValue(TurnstileCRBlock.OPEN, true));
                be.setChanged();
            }
            case CLOSED -> {
                world.playSound(null, pos, SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 1f, 1f);
                world.setBlockAndUpdate(pos, state.setValue(TurnstileCRBlock.OPEN, false));
                be.setChanged();
            }
            case TICKING -> be.setChanged();
            case NONE -> {}
        }
    }
}
