package willow.train.hexie.mc.forge1201.custom;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.mc.forge1201.base.ItemData;

public class FreePaintPanelBlockItem extends BlockItem {
    public FreePaintPanelBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        if (ItemData.getTagElement(stack, FreePaintNbtCodec.PANEL_NBT_KEY) != null) {
            PanelConfig cfg = FreePaintNbtCodec.readPanel(ItemData.getTag(stack));
            if (!cfg.presetName().isEmpty()) {
                tooltip.add(Component.literal("预设: " + cfg.presetName()).withStyle(ChatFormatting.AQUA));
            }
            tooltip.add(Component.literal("厚度: " + cfg.thickness() + "/16  偏移: " + cfg.depthOffset())
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
