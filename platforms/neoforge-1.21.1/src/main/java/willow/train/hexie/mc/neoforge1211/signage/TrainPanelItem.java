package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.base.ToolTipsItemHelper;
import willow.train.hexie.signage.SignagePanelEnums;

/**
 * BlockItem for {@link TrainPanelBlock}; sneak-right-click in air cycles all 21 livery types via
 * {@code :core} {@link SignagePanelEnums.PanelTypes#next()}.
 */
public class TrainPanelItem extends ToolTipsItemHelper {
    public TrainPanelItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getPlayer() != null && context.getPlayer().isShiftKeyDown()) {
            return InteractionResult.FAIL;
        }
        InteractionResult result = this.place(new BlockPlaceContext(context));
        if (!result.consumesAction() && context.getItemInHand().has(DataComponents.FOOD) && context.getPlayer() != null) {
            InteractionResult useResult = this.use(context.getLevel(), context.getPlayer(), context.getHand()).getResult();
            return useResult == InteractionResult.CONSUME ? InteractionResult.CONSUME_PARTIAL : useResult;
        }
        return result;
    }

    @Override
    public ItemStack getDefaultInstance() {
        ItemStack stack = super.getDefaultInstance();
        ItemData.updateTagElement(stack, "type",
                data -> data.putString("type", SignagePanelEnums.PanelTypes.P25B.serializedName()));
        return stack;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (!level.isClientSide()) {
            if (player.isShiftKeyDown()) {
                ItemStack stack = player.getItemInHand(hand);
                CompoundTag tag = ItemData.getOrCreateTagElement(stack, "type");
                SignagePanelEnums.PanelTypes current =
                        SignagePanelEnums.PanelTypes.fromName(tag.getString("type"), null);
                SignagePanelEnums.PanelTypes next = current == null
                        ? SignagePanelEnums.PanelTypes.P25B
                        : current.next();
                tag.putString("type", next.serializedName());
                ItemData.setTagElement(stack, "type", tag);
                return InteractionResultHolder.sidedSuccess(stack, true);
            }
        } else if (player.isShiftKeyDown()) {
            return InteractionResultHolder.fail(player.getItemInHand(hand));
        }
        return super.use(level, player, hand);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable TooltipContext context,
                                List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.train_panel_item.tooltip"));
        super.appendHoverText(stack, context, tooltips, flag);
    }
}
