package willow.train.hexie.interaction.item.tools;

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
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.ModelWorkbenchBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.ModelWorkbenchColliderBlockEntityView;

/**
 * Tool & placement item for the Model Workbench ("忘了"):
 * - Right-clicking an existing workbench block (or one of its cross-block collider proxies) opens the 3D editor.
 * - Right-clicking any other block face places a new workbench anchor block and immediately enters the 3D editor
 *   centered on that newly placed block!
 */
public class ModelWorkbenchItem extends BlockItem {
    public ModelWorkbenchItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        BlockPos clicked = context.getClickedPos();
        BlockEntity be = level.getBlockEntity(clicked);

        // Clicking an existing workbench block -> open editor directly
        if (be instanceof ModelWorkbenchBlockEntityView) {
            if (level.isClientSide) openClientEditor(clicked);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        // Clicking a cross-block collider proxy -> open editor for its anchor block
        if (be instanceof ModelWorkbenchColliderBlockEntityView proxy && proxy.anchorPos() != null) {
            if (level.isClientSide) openClientEditor(proxy.anchorPos());
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // Otherwise place a new workbench block and open the editor centered on the placed position
        BlockPlaceContext placeCtx = new BlockPlaceContext(context);
        BlockPos placedPos = placeCtx.getClickedPos().immutable();
        InteractionResult res = super.useOn(context);
        if (res.consumesAction() && level.isClientSide) {
            openClientEditor(placedPos);
        }
        return res;
    }

    private static void openClientEditor(BlockPos pos) {
        var client = HexieBridges.Client.modelWorkbenchClient();
        if (client != null) {
            client.openEditor(pos);
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.hexie.model_workbench.line1").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.model_workbench.line2").withStyle(ChatFormatting.DARK_GRAY));
    }
}
