package willow.train.hexie.mc.forge1201.station;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.base.ItemData;

/**
 * Stored-value transit card item ({@code hexie:card}),
 * reproducing original {@code H:\hexie} {@code CardItem} NBT and tooltip logic verbatim.
 */
public class CardItem extends Item implements Ticketable {
    public CardItem(Properties properties) {
        super(properties);
    }

    @Override
    public @NotNull ItemStack getDefaultInstance() {
        ItemStack stack = super.getDefaultInstance();
        ItemData.updateTagElement(stack, "cardInfo", data -> data.putLong("money", 0));
        ItemData.updateTagElement(stack, "cardInfo", data -> data.putBoolean("valid", true));
        ItemData.updateTagElement(stack, "stationInfo", data -> data.putBoolean("enteredStation", true));
        ItemData.updateTagElement(stack, "stationInfo", data -> data.putString("station_in", "太原"));
        return stack;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level world,
                                @NotNull List<Component> tooltip, @NotNull TooltipFlag context) {
        CompoundTag nbt = ItemData.getTagElement(stack, "cardInfo");
        CompoundTag nbt2 = ItemData.getTagElement(stack, "stationInfo");
        if (nbt == null || nbt2 == null || !nbt.contains("valid")) return;

        boolean valid = nbt.getBoolean("valid");
        if (valid && nbt2.contains("enteredStation") && nbt2.contains("station_in")) {
            tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".card.money")
                    .copy().append(Long.toString(nbt.getLong("money"))).withStyle(ChatFormatting.YELLOW));
            if (nbt2.getBoolean("enteredStation")) {
                tooltip.add(Component.translatable("tooltip." + HexieCore.MOD_ID + ".ticket.station_in")
                        .copy().append(nbt2.getString("station_in")).withStyle(ChatFormatting.AQUA));
            }
        }
        if (valid) {
            if (nbt2.getBoolean("enteredStation")) {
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
}
