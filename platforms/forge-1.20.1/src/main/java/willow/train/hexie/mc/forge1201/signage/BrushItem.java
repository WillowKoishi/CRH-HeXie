package willow.train.hexie.mc.forge1201.signage;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.context.UseOnContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** White Brush ({@code brush}) — selectively removes signage attachments or free stickers. */
public class BrushItem extends Item {
    public BrushItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable Level context,
                                List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.brush.tooltip"));
        super.appendHoverText(stack, context, tooltips, flag);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        return PanelAttachmentRemoval.remove(context);
    }
}
