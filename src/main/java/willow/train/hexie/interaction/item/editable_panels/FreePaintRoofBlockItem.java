package willow.train.hexie.interaction.item.editable_panels;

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
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.util.general.ItemData;

/**
 * BlockItem for {@code free_paint_roof} (随心涂·车棚).
 * Carries saved {@link FreePaintRoofConfig} presets in item custom data for Creative Mode inventory & placement.
 */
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
                && level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntityView) {
            if (level.isClientSide()) {
                var client = HexieBridges.Client.freePaintClient();
                if (client != null) {
                    client.openWorldRoofEditor(pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        return super.useOn(ctx);
    }

    public static ItemStack withConfig(Item item, FreePaintRoofConfig config) {
        ItemStack stack = new ItemStack(item);
        if (config != null) {
            ItemData.setTagElement(stack, FreePaintRoofConfig.NBT_KEY, config.writeNbt());
        }
        return stack;
    }

    @Override
    public Component getName(ItemStack stack) {
        var tag = ItemData.getTagElement(stack, FreePaintRoofConfig.NBT_KEY);
        if (tag != null) {
            String presetName = tag.getString("PresetName");
            if (!presetName.isEmpty()) {
                return Component.translatable("block.hexie.free_paint_roof.preset", presetName);
            }
        }
        return super.getName(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        var tag = ItemData.getTagElement(stack, FreePaintRoofConfig.NBT_KEY);
        if (tag != null) {
            FreePaintRoofConfig cfg = FreePaintRoofConfig.readNbt(tag);
            tooltip.add(Component.translatable("tooltip.hexie.free_paint_roof.spec",
                    cfg.resolution().size(), PaintLimits.formatTenth(cfg.wallHeight()), PaintLimits.formatSignedTenth(cfg.verticalOffset()))
                    .withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.translatable("tooltip.hexie.free_paint_roof.place_hint")
                    .withStyle(ChatFormatting.GRAY));
        }
        tooltip.add(Component.translatable("tooltip.hexie.free_paint_roof.wrench_hint")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
