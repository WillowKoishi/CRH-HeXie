package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Lacquered Route Board item ({@code laquered_board_item}). */
public class LacqueredBoardItem extends Item {
    public LacqueredBoardItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable TooltipContext context,
                                List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.laquered_board_tooltip"));
        super.appendHoverText(stack, context, tooltips, flag);
    }
}
