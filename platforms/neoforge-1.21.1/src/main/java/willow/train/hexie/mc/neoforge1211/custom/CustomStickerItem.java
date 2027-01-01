package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import net.minecraft.ChatFormatting;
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
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;

/**
 * Free Sticker Tool ({@code window_sticker} = parametric cutout window, {@code custom_sticker} = image decal).
 * Right-clicking a bare block face directly places with configured parameters (Ctrl snaps windows only);
 * right-clicking an existing window enters Free-Camera Edit Mode; right-clicking air or sneaking opens settings.
 */
public class CustomStickerItem extends Item {
    private final StickerMode mode;
    private final Style windowStyle;

    public CustomStickerItem(StickerMode mode, Properties properties) {
        super(properties);
        this.mode = mode == null ? StickerMode.WINDOW : mode;
        this.windowStyle = this.mode == StickerMode.WINDOW ? Style.SEALED : null;
    }

    public CustomStickerItem(Style style, Properties properties) {
        super(properties);
        this.mode = StickerMode.WINDOW;
        this.windowStyle = style;
    }

    public Style windowStyle() {
        return windowStyle;
    }

    public StickerMode mode() {
        return mode;
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext ctx) {
        return handleBlockUse(ctx);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        return handleBlockUse(ctx);
    }

    private InteractionResult handleBlockUse(UseOnContext ctx) {
        Player player = ctx.getPlayer();
        if (player != null && player.isShiftKeyDown()) {
            if (ctx.getLevel().isClientSide()) {
                CustomClientHooks.openStickerMode(mode);
            }
            return InteractionResult.sidedSuccess(ctx.getLevel().isClientSide());
        }
        if (player == null || player.isSpectator() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (ctx.getLevel().isClientSide()) {
            boolean handled = CustomClientHooks.handleStickerBlockClick(
                    ctx.getClickedPos(), ctx.getClickedFace(), ctx.getClickLocation(), mode);
            return handled ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            CustomClientHooks.openStickerMode(mode);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable(mode == StickerMode.WINDOW
                        ? "tooltip.hexie.sticker.window.air"
                        : "tooltip.hexie.sticker.decal.air")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(mode == StickerMode.WINDOW
                        ? "tooltip.hexie.sticker.place_hint"
                        : "tooltip.hexie.sticker.decal.place_hint")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(mode == StickerMode.WINDOW
                        ? "tooltip.hexie.sticker.window.edit_hint"
                        : "tooltip.hexie.sticker.decal.controls_hint")
                .withStyle(ChatFormatting.GRAY));
        if (windowStyle != null) {
            String key = switch (windowStyle) {
                case SEALED -> "tooltip.hexie.sticker.window.sealed";
                case INWARD_TILT -> "tooltip.hexie.sticker.window.tilt";
                case HALF_LIFT, DOUBLE_LIFT -> "tooltip.hexie.sticker.window.lift";
            };
            tooltip.add(Component.translatable(key).withStyle(ChatFormatting.AQUA));
        }
    }
}
