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
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.codec.StationNbtCodec;

/**
 * Stored-value transit card item ({@code hexie:card}),
 * reproducing original {@code H:\hexie} {@code CardItem} NBT and tooltip logic verbatim.
 */
public class CardItem extends Item implements TurnstilePayment.Ticketable {
    public CardItem(Properties properties) {
        super(properties);
    }

    @Override
    public @NotNull ItemStack getDefaultInstance() {
        ItemStack stack = super.getDefaultInstance();
        StationNbtCodec.writeCard(stack, StationNbtCodec.defaultLegacyCard());
        return stack;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable TooltipContext world,
                                @NotNull List<Component> tooltip, @NotNull TooltipFlag context) {
        CompoundTag nbt = ItemData.getTagElement(stack, StationNbtCodec.KEY_CARD_INFO);
        CompoundTag nbt2 = ItemData.getTagElement(stack, StationNbtCodec.KEY_STATION_INFO);
        if (nbt == null || nbt2 == null || !nbt.contains(StationNbtCodec.KEY_VALID)) return;

        boolean valid = nbt.getBoolean(StationNbtCodec.KEY_VALID);
        if (valid
                && nbt2.contains(StationNbtCodec.KEY_ENTERED_STATION)
                && nbt2.contains(StationNbtCodec.KEY_STATION_IN)) {
            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".card.money")
                    .copy().append(Long.toString(nbt.getLong(StationNbtCodec.KEY_MONEY)))
                    .withStyle(ChatFormatting.YELLOW));
            if (nbt2.getBoolean(StationNbtCodec.KEY_ENTERED_STATION)) {
                tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.station_in")
                        .copy().append(nbt2.getString(StationNbtCodec.KEY_STATION_IN))
                        .withStyle(ChatFormatting.AQUA));
            }
        }
        if (valid) {
            if (nbt2.getBoolean(StationNbtCodec.KEY_ENTERED_STATION)) {
                tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".card.using")
                        .withStyle(ChatFormatting.BLUE));
            } else {
                tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.valid")
                        .withStyle(ChatFormatting.GREEN));
            }
        } else {
            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.in_valid")
                    .withStyle(ChatFormatting.RED));
        }
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        return InteractionResult.PASS;
    }
}
