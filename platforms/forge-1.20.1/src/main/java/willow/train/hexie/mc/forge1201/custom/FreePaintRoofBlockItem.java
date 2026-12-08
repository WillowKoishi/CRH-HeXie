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
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.mc.forge1201.base.ItemData;

public class FreePaintRoofBlockItem extends BlockItem {
    public FreePaintRoofBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        if (ItemData.getTagElement(stack, FreePaintNbtCodec.ROOF_NBT_KEY) != null) {
            RoofConfig cfg = FreePaintNbtCodec.readRoof(ItemData.getTag(stack));
            if (!cfg.presetName().isEmpty()) {
                tooltip.add(Component.literal("预设: " + cfg.presetName()).withStyle(ChatFormatting.AQUA));
            }
            tooltip.add(Component.literal("侧墙高: " + cfg.wallHeight() + "/16  垂直偏移: " + cfg.verticalOffset())
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
