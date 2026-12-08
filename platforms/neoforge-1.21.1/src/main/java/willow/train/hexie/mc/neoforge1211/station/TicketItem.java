package willow.train.hexie.mc.neoforge1211.station;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.codec.StationNbtCodec;

/**
 * Single-trip train ticket item ({@code hexie:ticket} / {@code hexie:red_ticket}),
 * reproducing original {@code H:\hexie} {@code TicketItem} NBT and tooltip logic verbatim.
 */
public class TicketItem extends Item implements TurnstilePayment.Ticketable {
    public TicketItem(Properties settings) {
        super(settings);
    }

    @Override
    public ItemStack getDefaultInstance() {
        ItemStack stack = super.getDefaultInstance();
        StationNbtCodec.writeTicket(stack, StationNbtCodec.defaultLegacyTicket());
        return stack;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable TooltipContext world,
                                List<Component> tooltip, TooltipFlag context) {
        CompoundTag nbt = ItemData.getTagElement(stack, StationNbtCodec.KEY_TICKET_INFO);
        CompoundTag nbt2 = ItemData.getTagElement(stack, StationNbtCodec.KEY_STATION_INFO);
        if (nbt != null && nbt2 != null) {
            if (nbt.contains(StationNbtCodec.KEY_VALID)) {
                if (nbt2.contains(StationNbtCodec.KEY_STATION_IN)
                        && nbt2.contains(StationNbtCodec.KEY_STATION_OUT)
                        && nbt2.contains(StationNbtCodec.KEY_ENTERED_STATION)) {
                    if (nbt2.getBoolean(StationNbtCodec.KEY_ENTERED_STATION)) {
                        if (nbt.getBoolean(StationNbtCodec.KEY_VALID)) {
                            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.station_in")
                                    .copy().append(nbt2.getString(StationNbtCodec.KEY_STATION_IN))
                                    .withStyle(ChatFormatting.AQUA, ChatFormatting.STRIKETHROUGH));
                            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.station_out")
                                    .copy().append(nbt2.getString(StationNbtCodec.KEY_STATION_OUT))
                                    .withStyle(ChatFormatting.GOLD));
                        } else {
                            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.station_in")
                                    .copy().append(nbt2.getString(StationNbtCodec.KEY_STATION_IN))
                                    .withStyle(ChatFormatting.AQUA, ChatFormatting.STRIKETHROUGH));
                            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.station_out")
                                    .copy().append(nbt2.getString(StationNbtCodec.KEY_STATION_OUT))
                                    .withStyle(ChatFormatting.GOLD, ChatFormatting.STRIKETHROUGH));
                        }
                    } else if (nbt2.getBoolean("valid")) {
                        tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.station_in")
                                .copy().append(nbt2.getString(StationNbtCodec.KEY_STATION_IN))
                                .withStyle(ChatFormatting.AQUA));
                        tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.station_out")
                                .copy().append(nbt2.getString(StationNbtCodec.KEY_STATION_OUT))
                                .withStyle(ChatFormatting.GOLD));
                    }
                    if (nbt.getBoolean(StationNbtCodec.KEY_VALID)) {
                        if (nbt2.getBoolean(StationNbtCodec.KEY_ENTERED_STATION)) {
                            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".card.using")
                                    .withStyle(ChatFormatting.BLUE));
                        } else {
                            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.valid")
                                    .withStyle(ChatFormatting.GREEN));
                        }
                    } else {
                        if (nbt2.getBoolean(StationNbtCodec.KEY_ENTERED_STATION)) {
                            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.exited")
                                    .withStyle(ChatFormatting.LIGHT_PURPLE));
                        } else {
                            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.in_valid")
                                    .withStyle(ChatFormatting.RED));
                        }
                    }
                }
            }
        }
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        return InteractionResult.PASS;
    }
}
