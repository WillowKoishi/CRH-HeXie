package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.codec.StationNbtCodec;
import willow.train.hexie.station.ticketing.TicketSystem;

/**
 * The shared ticket transaction, strictly reproducing original {@code H:\hexie}
 * {@code TurnstilePayment.accept} verbatim via {@link TicketSystem} and {@link StationNbtCodec};
 * each gate retains its own shape and opening animation.
 */
public final class TurnstilePayment {
    /** Marker interface for fare media (single-trip tickets and stored-value cards). */
    public interface Ticketable {}

    private TurnstilePayment() {}

    public static boolean accept(ItemStack stack, boolean exit) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.getItem() instanceof TicketItem) {
            TicketSystem.TicketResult result = TicketSystem.swipeTicket(StationNbtCodec.readTicket(stack), exit);
            if (!result.accepted()) return false;
            StationNbtCodec.writeTicket(stack, result.updated());
            return true;
        }
        if (stack.getItem() instanceof CardItem) {
            TicketSystem.CardResult result = TicketSystem.swipeCard(StationNbtCodec.readCard(stack), exit);
            if (!result.accepted()) return false;
            StationNbtCodec.writeCard(stack, result.updated());
            return true;
        }
        if (exit && stack.getItem() instanceof Ticketable) {
            CompoundTag data = ItemData.getTag(stack);
            CompoundTag station = data.getCompound(StationNbtCodec.KEY_STATION_INFO);
            if (!station.getBoolean(StationNbtCodec.KEY_ENTERED_STATION)) return false;
            station.putBoolean(StationNbtCodec.KEY_ENTERED_STATION, false);
            data.put(StationNbtCodec.KEY_STATION_INFO, station);
            ItemData.setTag(stack, data);
            return true;
        }
        return false;
    }
}
