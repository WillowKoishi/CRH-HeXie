package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.station.ticketing.TicketSystem;

/** China Railway (CR) turnstile BlockEntity backed by {@link TicketSystem.TurnstileController}. */
public class TurnstileCRBlockEntity extends AbstractTurnstileBlockEntity {
    public TurnstileCRBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public TurnstileCRBlockEntity(BlockPos pos, BlockState state) {
        this(NeoForgeStationRegistries.TURNS_B_BE.get(), pos, state);
    }

    public static void tick(Level world, BlockPos pos, BlockState state, TurnstileCRBlockEntity be) {
        be.tickGate(world, pos, state);
    }
}
