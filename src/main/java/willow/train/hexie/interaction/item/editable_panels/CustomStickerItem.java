package willow.train.hexie.interaction.item.editable_panels;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.sticker.StickerMode;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.TooltipFlag;

/**
 * A dedicated parameterized-window or image-decal tool, with function fixed by item registration.
 */
public class CustomStickerItem extends Item {
    private final StickerMode mode;

    public CustomStickerItem(Properties properties, StickerMode mode) {
        super(properties);
        this.mode = mode;
    }

    /** Right-clicking air opens this item's own parameters. */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            HexieBridges.Client.stickerClient().openSettingsScreen(mode);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    /**
     * Intercepts block right-clicks BEFORE target blocks consume them (e.g. doors, signs, endfaces, seats)
     * so placing or editing a sticker always succeeds on the very first right-click.
     */
    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        return handleBlockUse(context);
    }

    /** Fallback for programmatic callers invoking {@link Item#useOn} directly. */
    @Override
    public InteractionResult useOn(UseOnContext context) {
        return handleBlockUse(context);
    }

    private InteractionResult handleBlockUse(UseOnContext context) {
        if (context.getPlayer() != null && context.getPlayer().isShiftKeyDown()) {
            if (context.getLevel().isClientSide) {
                HexieBridges.Client.stickerClient().openSettingsScreen(mode);
            }
            return InteractionResult.sidedSuccess(context.getLevel().isClientSide);
        }
        if (context.getLevel().isClientSide) {
            boolean handled = HexieBridges.Client.stickerClient().handleRightClickBlock(
                    context.getClickedPos(), context.getClickedFace(), context.getClickLocation(), mode);
            return handled ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal(mode == StickerMode.WINDOW ? "对空气右键：设置车窗参数" : "对空气右键：选择本地图片")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("右键放置，潜行右键打开设置；Ctrl 启用 16×16 对齐")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal(mode == StickerMode.WINDOW ? "右键已放置车窗：编辑尺寸与位置" : "滚轮缩放，Ctrl + 滚轮旋转")
                .withStyle(ChatFormatting.GRAY));
    }
}
