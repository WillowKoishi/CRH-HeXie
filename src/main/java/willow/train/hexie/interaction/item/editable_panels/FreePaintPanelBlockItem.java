package willow.train.hexie.interaction.item.editable_panels;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.util.general.ItemData;

/**
 * BlockItem for {@code free_paint_panel}.
 * Supports carrying a saved {@link FreePaintConfig} preset in item custom data so Creative Mode
 * saved livery items place directly with that custom texture, thickness, and depth offset.
 */
public class FreePaintPanelBlockItem extends BlockItem {
    public FreePaintPanelBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    public static ItemStack withConfig(Item item, FreePaintConfig config) {
        ItemStack stack = new ItemStack(item);
        if (config != null) {
            ItemData.setTagElement(stack, FreePaintConfig.NBT_KEY, config.writeNbt());
        }
        return stack;
    }

    @Override
    public Component getName(ItemStack stack) {
        var tag = ItemData.getTagElement(stack, FreePaintConfig.NBT_KEY);
        if (tag != null) {
            String presetName = tag.getString("PresetName");
            if (!presetName.isEmpty()) {
                return Component.translatable("block.hexie.free_paint_panel.preset", presetName);
            }
        }
        return super.getName(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        var tag = ItemData.getTagElement(stack, FreePaintConfig.NBT_KEY);
        if (tag != null) {
            FreePaintConfig cfg = FreePaintConfig.readNbt(tag);
            tooltip.add(Component.translatable("tooltip.hexie.free_paint.spec",
                    cfg.resolution().size(), cfg.thickness(), cfg.depthOffset())
                    .withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.translatable("tooltip.hexie.free_paint.place_hint")
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
