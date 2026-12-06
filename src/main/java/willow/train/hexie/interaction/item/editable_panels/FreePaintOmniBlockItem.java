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
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintOmniBlockEntityView;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.util.general.ItemData;

/**
 * BlockItem for {@code free_paint_omni} (随心涂·万象方块).
 * Carries saved {@link FreePaintOmniConfig} presets in item custom data for Creative Mode inventory & placement.
 */
public class FreePaintOmniBlockItem extends BlockItem {
    public FreePaintOmniBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        var player = ctx.getPlayer();
        var level = ctx.getLevel();
        var pos = ctx.getClickedPos();
        if (player != null && player.isShiftKeyDown()
                && level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntityView) {
            if (level.isClientSide()) {
                var client = HexieBridges.Client.freePaintClient();
                if (client != null) {
                    client.openWorldOmniEditor(pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        return super.useOn(ctx);
    }

    public static ItemStack withConfig(Item item, FreePaintOmniConfig config) {
        ItemStack stack = new ItemStack(item);
        if (config != null) {
            ItemData.setTagElement(stack, FreePaintOmniConfig.NBT_KEY, config.writeNbt());
        }
        return stack;
    }

    @Override
    public Component getName(ItemStack stack) {
        var tag = ItemData.getTagElement(stack, FreePaintOmniConfig.NBT_KEY);
        if (tag != null) {
            String presetName = tag.getString("PresetName");
            if (!presetName.isEmpty()) {
                return Component.translatable("block.hexie.free_paint_omni.preset", presetName);
            }
        }
        return super.getName(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        var tag = ItemData.getTagElement(stack, FreePaintOmniConfig.NBT_KEY);
        if (tag != null) {
            FreePaintOmniConfig cfg = FreePaintOmniConfig.readNbt(tag);
            tooltip.add(Component.translatable("tooltip.hexie.free_paint_omni.spec",
                    cfg.resolution().size(),
                    PaintLimits.formatTenth(cfg.sizeX()), PaintLimits.formatTenth(cfg.sizeY()), PaintLimits.formatTenth(cfg.sizeZ()),
                    PaintLimits.formatSignedTenth(cfg.offsetX()), PaintLimits.formatSignedTenth(cfg.offsetY()), PaintLimits.formatSignedTenth(cfg.offsetZ()))
                    .withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.translatable("tooltip.hexie.free_paint_omni.place_hint")
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
