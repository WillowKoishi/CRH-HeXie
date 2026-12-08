package willow.train.hexie.mc.forge1201.station;

import net.minecraft.world.item.ItemStack;
import willow.train.hexie.mc.forge1201.base.ItemData;

/**
 * The shared ticket transaction, strictly reproducing original {@code H:\hexie}
 * {@code TurnstilePayment.accept} verbatim; each gate retains its own shape and opening animation.
 */
public final class TurnstilePayment {
    private TurnstilePayment() {}

    public static boolean accept(ItemStack stack, boolean exit) {
        var data = ItemData.getTag(stack);
        var station = data.getCompound("stationInfo");
        if (exit) {
            if (!(stack.getItem() instanceof Ticketable) || !station.getBoolean("enteredStation")) return false;
            station.putBoolean("enteredStation", false);
        } else {
            if (stack.getItem() instanceof TicketItem) {
                var ticket = data.getCompound("ticketInfo");
                if (ticket.getBoolean("used")) return false;
                ticket.putBoolean("used", true);
                data.put("ticketInfo", ticket);
            } else if (stack.getItem() instanceof CardItem) {
                var card = data.getCompound("cardInfo");
                long money = card.getLong("money");
                if (money < 100) return false;
                card.putLong("money", money - 100);
                data.put("cardInfo", card);
            } else {
                return false;
            }
            station.putBoolean("enteredStation", true);
        }
        data.put("stationInfo", station);
        ItemData.setTag(stack, data);
        return true;
    }
}
