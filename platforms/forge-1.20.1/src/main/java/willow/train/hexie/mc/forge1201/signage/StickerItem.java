package willow.train.hexie.mc.forge1201.signage;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Carriage Number Sticker item ({@code sticker_item}). */
public class StickerItem extends Item {
    public StickerItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable Level context,
                                List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.sticker_item_tooltip"));
        super.appendHoverText(stack, context, tooltips, flag);
    }
}
