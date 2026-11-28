package willow.train.hexie.interaction.item.tools;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.freeplace.FreePlaceModel;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;

/**
 * Item for the Free Place (随心放) block:
 * - Right-clicking air opens the model selector (硬座 / 软座).
 * - Right-clicking a block places the selected model (hold Ctrl for 16x16 fine-grid snapping).
 * - Right-clicking an already-placed Free Place block opens its rotation/offset/model editor.
 */
public class FreePlaceItem extends BlockItem {
    public FreePlaceItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (getBlock() instanceof FreePlaceBlockType type && type.placementModels().length == 1)
            return InteractionResultHolder.pass(stack);
        if (level.isClientSide) {
            HexieBridges.Client.freePlaceClient().openSelectScreen(hand);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getLevel().isClientSide) {
            boolean handled = HexieBridges.Client.freePlaceClient().handlePlaceBlock(
                    context.getClickedPos(), context.getClickedFace(), context.getClickLocation(), context.getHand());
            return handled ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public Component getName(ItemStack stack) {
        if (getBlock() instanceof FreePlaceBlockType type && type.placementModels().length == 1)
            return super.getName(stack);
        FreePlaceModel model = FreePlaceModel.fromId(FreePlaceConfig.readItemModelId(stack));
        return Component.literal("随心放 · " + model.displayName());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        FreePlaceModel model = FreePlaceModel.fromId(FreePlaceConfig.readItemModelId(stack));
        tooltip.add(Component.literal("当前模型：" + model.displayName()).withStyle(ChatFormatting.AQUA));
        boolean selectable = getBlock() instanceof FreePlaceBlockType type && type.placementModels().length > 1;
        if (selectable) tooltip.add(Component.literal("对空气右键：选择模型").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("右键放下（按住 Ctrl 启用 16×16 细分网格）").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal(selectable ? "持工具再次右键：调整角度、偏移、模型"
                : "持工具再次右键：调整角度、偏移").withStyle(ChatFormatting.GRAY));
    }
}
