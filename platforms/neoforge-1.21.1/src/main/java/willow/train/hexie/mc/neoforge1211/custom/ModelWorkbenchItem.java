package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Model Workbench ("忘了") tool item: edits existing anchor/collider or places a new anchor and opens studio (1:1 Ref). */
public class ModelWorkbenchItem extends BlockItem {
    public ModelWorkbenchItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos clicked = ctx.getClickedPos();
        BlockEntity be = level.getBlockEntity(clicked);
        if (be instanceof ModelWorkbenchBlockEntity) {
            if (level.isClientSide) CustomClientHooks.openWorkbenchEditor(clicked);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (be instanceof ModelWorkbenchColliderBlockEntity proxy) {
            BlockPos anchor = proxy.anchorPos();
            if (anchor != null) {
                if (level.isClientSide) CustomClientHooks.openWorkbenchEditor(anchor);
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
        }
        // Compute placedPos BEFORE super.useOn(ctx) so replaceable blocks (grass/snow/water) resolve to exact placed cell!
        BlockPos placedPos = new BlockPlaceContext(ctx).getClickedPos().immutable();
        InteractionResult placed = super.useOn(ctx);
        if (placed.consumesAction() && level.isClientSide) {
            CustomClientHooks.openWorkbenchEditor(placedPos);
        }
        return placed;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.hexie.model_workbench.line1").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.model_workbench.line2").withStyle(ChatFormatting.DARK_GRAY));
    }
}
