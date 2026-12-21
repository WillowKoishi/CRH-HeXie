package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;

public class FreePaintRoofBlockItem extends FreePaintBlockItem<RoofConfig> {
    public FreePaintRoofBlockItem(Block block, Properties properties) {
        super(block, properties, FreePaintVariant.ROOF);
    }

    public static ItemStack withConfig(Item item, RoofConfig config) {
        return FreePaintVariant.ROOF.stack(item, config);
    }

    @Override
    protected MutableComponent specification(RoofConfig cfg) {
        return Component.translatable("tooltip.hexie.free_paint_roof.spec",
                cfg.resolution().size(),
                PaintLimits.formatTenth(cfg.wallHeight()),
                PaintLimits.formatSignedTenth(cfg.verticalOffset()));
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.hexie.free_paint_roof.wrench_hint")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
