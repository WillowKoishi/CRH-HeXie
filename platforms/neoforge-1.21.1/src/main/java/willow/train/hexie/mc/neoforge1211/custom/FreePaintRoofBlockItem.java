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
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.mc.neoforge1211.base.ItemData;

public class FreePaintRoofBlockItem extends BlockItem {
    public FreePaintRoofBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        var player = ctx.getPlayer();
        var level = ctx.getLevel();
        var pos = ctx.getClickedPos();
        if (player != null && player.isShiftKeyDown()
                && level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity) {
            if (level.isClientSide()) {
                CustomClientHooks.openFreePaintRoof(pos);
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        return super.useOn(ctx);
    }

    public static ItemStack withConfig(Item item, RoofConfig config) {
        ItemStack stack = new ItemStack(item);
        if (config != null) {
            ItemData.setTagElement(stack, FreePaintNbtCodec.ROOF_NBT_KEY, FreePaintNbtCodec.writeRoof(config));
        }
        return stack;
    }

    @Override
    public Component getName(ItemStack stack) {
        var tag = ItemData.getTagElement(stack, FreePaintNbtCodec.ROOF_NBT_KEY);
        if (tag != null) {
            String presetName = tag.getString("PresetName");
            if (!presetName.isEmpty()) {
                return Component.translatable("block.hexie.free_paint_roof.preset", presetName);
            }
        }
        return super.getName(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        var tag = ItemData.getTagElement(stack, FreePaintNbtCodec.ROOF_NBT_KEY);
        if (tag != null) {
            RoofConfig cfg = FreePaintNbtCodec.readRoof(tag);
            tooltip.add(Component.translatable("tooltip.hexie.free_paint_roof.spec",
                    cfg.resolution().size(),
                    PaintLimits.formatTenth(cfg.wallHeight()),
                    PaintLimits.formatSignedTenth(cfg.verticalOffset()))
                    .withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.translatable("tooltip.hexie.free_paint_roof.place_hint")
                    .withStyle(ChatFormatting.GRAY));
        }
        tooltip.add(Component.translatable("tooltip.hexie.free_paint_roof.wrench_hint")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
