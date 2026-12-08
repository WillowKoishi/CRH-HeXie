package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Green Brush ({@code green_brush}). */
public class GreenBrushItem extends Item {
    public GreenBrushItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable TooltipContext context,
                                List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.green_brush.tooltip")
                .withStyle(ChatFormatting.DARK_GREEN, ChatFormatting.ITALIC));
        super.appendHoverText(stack, context, tooltips, flag);
    }
}
