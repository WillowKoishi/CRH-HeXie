package willow.train.hexie.mc.forge1201.signage;

import java.util.List;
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
import willow.train.hexie.mc.forge1201.base.ItemData;
import willow.train.hexie.mc.forge1201.base.ToolTipsItemHelper;

/** BlockItem for {@link TrainPanelBlock}; sneak-right-click in air cycles {@link PanelTypes}. */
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
        if (!result.consumesAction() && this.isEdible() && context.getPlayer() != null) {
            InteractionResult useResult = this.use(context.getLevel(), context.getPlayer(), context.getHand()).getResult();
            return useResult == InteractionResult.CONSUME ? InteractionResult.CONSUME_PARTIAL : useResult;
        }
        return result;
    }

    @Override
    public ItemStack getDefaultInstance() {
        ItemStack stack = super.getDefaultInstance();
        ItemData.updateTagElement(stack, "type", data -> data.putString("type", "p25b"));
        return stack;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (!level.isClientSide()) {
            if (player.isShiftKeyDown()) {
                ItemStack stack = player.getItemInHand(hand);
                CompoundTag tag = ItemData.getOrCreateTagElement(stack, "type");
                PanelTypes[] types = PanelTypes.values();
                int idx = 0;
                for (; idx < types.length; idx++) {
                    if (types[idx].getSerializedName().equals(tag.getString("type"))) break;
                }
                tag.putString("type", types[(idx + 1) % types.length].getSerializedName());
                ItemData.setTagElement(stack, "type", tag);
                return InteractionResultHolder.sidedSuccess(stack, true);
            }
        } else if (player.isShiftKeyDown()) {
            return InteractionResultHolder.fail(player.getItemInHand(hand));
        }
        return super.use(level, player, hand);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable Level context,
                                List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.train_panel_item.tooltip"));
        super.appendHoverText(stack, context, tooltips, flag);
    }
}
