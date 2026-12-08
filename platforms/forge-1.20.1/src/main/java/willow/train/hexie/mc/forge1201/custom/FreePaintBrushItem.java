package willow.train.hexie.mc.forge1201.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Free Paint Brush (随心涂画笔):
 * - Right-click on {@code free_paint_panel} / {@code free_paint_roof}: opens editor (or stamps when sneaking).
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
        BlockEntity be = level.getBlockEntity(pos);
        boolean isPanel = be instanceof FreePaintPanelBlockEntity;
        boolean isRoof = be instanceof FreePaintRoofBlockEntity;
        if (!isPanel && !isRoof) return InteractionResult.PASS;
        if (level.isClientSide()) {
            if (player != null && player.isShiftKeyDown()) {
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
}
