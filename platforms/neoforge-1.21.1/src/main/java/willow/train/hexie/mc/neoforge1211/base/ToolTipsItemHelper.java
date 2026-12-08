package willow.train.hexie.mc.neoforge1211.base;

import java.util.List;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.mc.neoforge1211.carbody.PartBlockItem;

/** BlockItem with automatic {@code .tooltip}, {@code .tooltip2}, {@code .tooltip3} localization keys. */
public class ToolTipsItemHelper extends PartBlockItem {
    public ToolTipsItemHelper(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable TooltipContext context,
                                List<Component> tooltips, TooltipFlag flag) {
        addIfTranslated(tooltips, stack.getDescriptionId() + ".tooltip");
        addIfTranslated(tooltips, stack.getDescriptionId() + ".tooltip2");
        addIfTranslated(tooltips, stack.getDescriptionId() + ".tooltip3");
        super.appendHoverText(stack, context, tooltips, flag);
    }

    private static void addIfTranslated(List<Component> tooltips, String key) {
        if (!Language.getInstance().has(key)) return;
        Component comp = Component.translatable(key);
        String rendered = comp.getString();
        if (!rendered.isEmpty() && !rendered.equals(key)) {
            tooltips.add(comp);
        }
    }
}
