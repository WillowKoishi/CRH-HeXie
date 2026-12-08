package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.mc.neoforge1211.base.ItemData;

public class FreePaintPanelBlockItem extends BlockItem {
    public FreePaintPanelBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        var player = ctx.getPlayer();
        var level = ctx.getLevel();
        var pos = ctx.getClickedPos();
        if (player != null && player.isShiftKeyDown()
                && level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity) {
            if (level.isClientSide()) {
                CustomClientHooks.openFreePaintPanel(pos);
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        return super.useOn(ctx);
    }

    public static ItemStack withConfig(Item item, PanelConfig config) {
        ItemStack stack = new ItemStack(item);
        if (config != null) {
            ItemData.setTagElement(stack, FreePaintNbtCodec.PANEL_NBT_KEY, FreePaintNbtCodec.writePanel(config));
        }
        return stack;
    }

    @Override
    public Component getName(ItemStack stack) {
        var tag = ItemData.getTagElement(stack, FreePaintNbtCodec.PANEL_NBT_KEY);
        if (tag != null) {
            String presetName = tag.getString("PresetName");
            if (!presetName.isEmpty()) {
                return Component.translatable("block.hexie.free_paint_panel.preset", presetName);
            }
        }
        return super.getName(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        var tag = ItemData.getTagElement(stack, FreePaintNbtCodec.PANEL_NBT_KEY);
        if (tag != null) {
            PanelConfig cfg = FreePaintNbtCodec.readPanel(tag);
            tooltip.add(Component.translatable("tooltip.hexie.free_paint.spec",
                    cfg.resolution().size(),
                    PaintLimits.formatTenth(cfg.thickness()),
                    PaintLimits.formatSignedTenth(cfg.depthOffset()))
                    .withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.translatable("tooltip.hexie.free_paint.place_hint")
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
