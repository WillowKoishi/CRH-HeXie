package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.mc.neoforge1211.base.ItemData;

/** The same item tag supplies the preset name, tooltip and placed block configuration. */
public abstract class FreePaintBlockItem<C extends PaintConfig> extends BlockItem {
    private final FreePaintVariant<C> variant;

    FreePaintBlockItem(Block block, Properties properties, FreePaintVariant<C> variant) {
        super(block, properties);
        this.variant = variant;
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        var player = ctx.getPlayer();
        var level = ctx.getLevel();
        var pos = ctx.getClickedPos();
        if (player != null && player.isShiftKeyDown()
                && variant.entity(level, pos) != null) {
            if (level.isClientSide()) variant.openEditor().accept(pos);
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        return super.useOn(ctx);
    }

    @Override
    public Component getName(ItemStack stack) {
        var tag = ItemData.getTagElement(stack, variant.format().key());
        String name = tag == null ? "" : tag.getString("PresetName");
        return name.isEmpty() ? super.getName(stack) : Component.translatable(variant.presetKey(), name);
    }

    protected abstract MutableComponent specification(C config);

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        var format = variant.format();
        var tag = ItemData.getTagElement(stack, format.key());
        MutableComponent description = tag == null
                ? Component.translatable(variant.hintKey())
                : specification(format.reader().apply(tag));
        tooltip.add(description.withStyle(ChatFormatting.GRAY));
    }
}
