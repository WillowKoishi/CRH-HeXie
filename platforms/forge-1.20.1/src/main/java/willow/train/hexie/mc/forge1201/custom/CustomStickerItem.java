package willow.train.hexie.mc.forge1201.custom;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;

/**
 * Free Sticker Tool ({@code window_sticker} = parametric cutout window, {@code custom_sticker} = image decal).
 * Right-clicking any block face opens the live Sticker Editor anchored to that block &amp; face;
 * right-clicking in air (or sneaking) opens the parameter &amp; image-picker mode screen.
 */
public class CustomStickerItem extends Item {
    private final StickerMode mode;

    public CustomStickerItem(StickerMode mode, Properties properties) {
        super(properties);
        this.mode = mode == null ? StickerMode.WINDOW : mode;
    }

    public StickerMode mode() {
        return mode;
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext ctx) {
        if (ctx.getPlayer() == null || !ctx.getPlayer().mayBuild()) return InteractionResult.PASS;
        if (ctx.getLevel().isClientSide()) {
            if (ctx.getPlayer().isShiftKeyDown()) {
                CustomClientHooks.openStickerMode(mode);
            } else {
                CustomClientHooks.openStickerEditor(ctx.getClickedPos(), ctx.getClickedFace(), mode);
            }
        }
        return InteractionResult.sidedSuccess(ctx.getLevel().isClientSide());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            CustomClientHooks.openStickerMode(mode);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }
}
