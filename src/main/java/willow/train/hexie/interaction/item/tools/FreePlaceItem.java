package willow.train.hexie.interaction.item.tools;

import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.freeplace.FreePlaceModel;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;
import willow.train.hexie.core.freeplace.FreePlaceConfig;

/**
 * Item for the Free Place (随心放) block:
 * Each item places one fixed seat type, with Ctrl fine-grid placement and a transform editor.
 */
public class FreePlaceItem extends BlockItem implements FreePlaceBlockType {
    private final FreePlaceModel model;

    public FreePlaceItem(Block block, Properties properties, FreePlaceModel model) {
        super(block, properties);
        this.model = model;
    }

    @Override
    public String getDescriptionId() {
        return model == null ? super.getDescriptionId() : "item.hexie." + model.itemId().getPath();
    }

    @Override
    public void registerBlocks(Map<Block, Item> blockToItemMap, Item item) {
        // Keep the hard-seat item as the block's canonical item; clone/drop use the stored model.
        if (model == null || model == FreePlaceModel.HARD_SEAT) super.registerBlocks(blockToItemMap, item);
    }

    @Override
    public String defaultModelId() {
        if (model != null) return model.id();
        return getBlock() instanceof FreePlaceBlockType type ? type.defaultModelId() : FreePlaceModel.HARD_SEAT.id();
    }

    @Override
    public FreePlaceModel[] placementModels() {
        if (model != null) return new FreePlaceModel[] {model};
        return getBlock() instanceof FreePlaceBlockType type ? type.placementModels()
                : FreePlaceBlockType.super.placementModels();
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        var player = context.getPlayer();
        var clickedBlock = context.getLevel().getBlockState(context.getClickedPos()).getBlock();
        // Clicking an already-placed Free Place block without sneaking should open its editor via FreePlaceBlock.useItemOn.
        if ((player == null || !player.isShiftKeyDown()) && clickedBlock instanceof FreePlaceBlockType) {
            return InteractionResult.PASS;
        }
        return handlePlaceUse(context);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        return handlePlaceUse(context);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            var client = HexieBridges.Client.freePlaceClient();
            if (client != null && client.handlePlaceAir(hand)) {
                return InteractionResultHolder.success(stack);
            }
        }
        return super.use(level, player, hand);
    }

    private InteractionResult handlePlaceUse(UseOnContext context) {
        if (context.getLevel().isClientSide) {
            boolean handled = HexieBridges.Client.freePlaceClient().handlePlaceBlock(
                    context.getClickedPos(), context.getClickedFace(), context.getClickLocation(), context.getHand());
            return handled ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        FreePlaceModel placedModel = FreePlaceModel.fromId(FreePlaceConfig.readItemModelId(stack));
        tooltip.add(Component.literal("当前模型：" + placedModel.displayName()).withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("右键放下（按住 Ctrl 启用 16×16 细分网格）").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("持工具再次右键：调整角度与偏移").withStyle(ChatFormatting.GRAY));
    }
}
