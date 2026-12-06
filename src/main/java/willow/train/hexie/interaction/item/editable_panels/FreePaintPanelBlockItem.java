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
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintLimits;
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

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        var player = ctx.getPlayer();
        var level = ctx.getLevel();
        var pos = ctx.getClickedPos();
        // Crouch + right-click directly on an existing FreePaint panel opens its editor
        // (Minecraft skips block useWithoutItem/useItemOn when crouching while holding a BlockItem).
        if (player != null && player.isShiftKeyDown()
                && level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntityView) {
            if (level.isClientSide()) {
                var client = HexieBridges.Client.freePaintClient();
                if (client != null) {
                    client.openWorldEditor(pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        return super.useOn(ctx);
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
                    cfg.resolution().size(), PaintLimits.formatTenth(cfg.thickness()), PaintLimits.formatSignedTenth(cfg.depthOffset()))
                    .withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.translatable("tooltip.hexie.free_paint.place_hint")
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
