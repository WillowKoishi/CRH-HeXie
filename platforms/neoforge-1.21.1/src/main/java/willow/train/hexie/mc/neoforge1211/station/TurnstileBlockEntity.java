package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.station.ticketing.TicketSystem;

/** Standard metro turnstile BlockEntity backed by {@link TicketSystem.TurnstileController}. */
public class TurnstileBlockEntity extends AbstractTurnstileBlockEntity {
    public TurnstileBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public TurnstileBlockEntity(BlockPos pos, BlockState state) {
        this(NeoForgeStationRegistries.TURNS_A_BE.get(), pos, state);
    }

    public static void tick(Level world, BlockPos pos, BlockState state, TurnstileBlockEntity be) {
        be.tickGate(world, pos, state);
    }
}
