package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Free Paint Brush (随心涂画笔):
 * - Right-click on {@code free_paint_panel} / {@code free_paint_roof}: opens editor.
 * - Shift + Right-click: stamps active brush livery if non-default (uploading missing blobs first),
 *   otherwise samples the clicked panel/roof into the brush.
 * - Right-click in air: opens the standalone Free Paint studio.
 */
public class FreePaintBrushItem extends Item {
    public FreePaintBrushItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        Player player = ctx.getPlayer();
        if (player == null) return InteractionResult.PASS;
        BlockEntity be = level.getBlockEntity(pos);
        boolean isPanel = be instanceof FreePaintPanelBlockEntity;
        boolean isRoof = be instanceof FreePaintRoofBlockEntity;
        boolean isOmni = be instanceof FreePaintOmniBlockEntity;
        if (!isPanel && !isRoof && !isOmni) return InteractionResult.PASS;
        if (level.isClientSide()) {
            if (isOmni) {
                if (player.isShiftKeyDown()) {
                    CustomClientHooks.handleOmniBrushAction(level, pos, false);
                } else {
                    CustomClientHooks.openFreePaintOmni(pos);
                }
            } else if (player.isShiftKeyDown()) {
                CustomClientHooks.handleBrushAction(level, pos, isRoof, false);
            } else if (isRoof) {
                CustomClientHooks.openFreePaintRoof(pos);
            } else {
                CustomClientHooks.openFreePaintPanel(pos);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            CustomClientHooks.openFreePaintBrushStudio();
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.hexie.free_paint_brush.use").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.free_paint_brush.stamp").withStyle(ChatFormatting.DARK_GRAY));
    }
}
