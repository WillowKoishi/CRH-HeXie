package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.signage.SignageToolService;

/**
 * Colored Brush ({@code colored_brush}) — converts 25-series panels to editable signs, opens sign editors,
 * and opens locomotive/EMU head number editors via a decoupled pack hook.
 * Delegates durability (256 uses -> White {@code brush} when {@code < 2}) and bar math to {@code :core}
 * {@link SignageToolService}.
 */
public class ColoredBrushItem extends Item {
    public interface HeadNumberHook {
        BlockPos pick(Level level, Player player);

        BlockPos owner(Level level, BlockPos pos);

        InteractionResult open(Level level, Player player, BlockPos root);
    }

    private static volatile HeadNumberHook headNumberHook;

    public ColoredBrushItem(Properties properties) {
        super(properties);
    }

    /** Decoupled hook registered by EMU/locomotive packs (Z11) so Z8 never imports Z11. */
    public static void setHeadNumberHook(HeadNumberHook hook) {
        headNumberHook = hook;
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable TooltipContext context,
                                List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.colored_brush.tooltip_1").withStyle(ChatFormatting.RED));
        tooltips.add(Component.translatable("item.hexie.colored_brush.tooltip_2").withStyle(ChatFormatting.GOLD));
        tooltips.add(Component.translatable("item.hexie.colored_brush.tooltip_3").withStyle(ChatFormatting.GREEN));
        tooltips.add(Component.translatable("item.hexie.colored_brush.tooltip_4").withStyle(ChatFormatting.BLUE));
        super.appendHoverText(stack, context, tooltips, flag);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        HeadNumberHook hook = headNumberHook;
        if (hook != null) {
            BlockPos picked = hook.pick(level, player);
            if (picked != null) {
                InteractionResult result = hook.open(level, player, picked);
                return new InteractionResultHolder<>(result, player.getItemInHand(hand));
            }
        }
        return InteractionResultHolder.pass(player.getItemInHand(hand));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;
        HeadNumberHook hook = headNumberHook;
        if (hook != null) {
            BlockPos root = hook.pick(context.getLevel(), player);
            if (root == null) root = hook.owner(context.getLevel(), context.getClickedPos());
            if (root != null) return hook.open(context.getLevel(), player, root);
        }
        return InteractionResult.PASS;
    }

    @Override
    public ItemStack getDefaultInstance() {
        ItemStack stack = super.getDefaultInstance();
        ItemData.updateTag(stack, data -> data.putInt("durability", SignageToolService.COLORED_BRUSH_MAX_DURABILITY));
        return stack;
    }

    @Override
    public void onCraftedBy(ItemStack stack, Level level, Player player) {
        ItemData.updateTag(stack, data -> data.putInt("durability", SignageToolService.COLORED_BRUSH_MAX_DURABILITY));
        super.onCraftedBy(stack, level, player);
    }

    public static int getDurability(ItemStack stack) {
        if (!stack.is(NeoForgeSignageRegistries.COLORED_BRUSH.get())) return -1;
        return ItemData.getTag(stack).getInt("durability");
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        if (!stack.is(NeoForgeSignageRegistries.COLORED_BRUSH.get())) return false;
        return SignageToolService.isColoredBrushBarVisible(ItemData.getTag(stack).getInt("durability"));
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        if (!stack.is(NeoForgeSignageRegistries.COLORED_BRUSH.get())) return 0;
        return SignageToolService.coloredBrushBarWidth(ItemData.getTag(stack).getInt("durability"));
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return Mth.hsvToRgb(
                SignageToolService.coloredBrushBarHue(ItemData.getTag(stack).getInt("durability")),
                1.0F,
                1.0F);
    }

    public static ItemStack onEffectiveUse(ItemStack stack) {
        if (!stack.is(NeoForgeSignageRegistries.COLORED_BRUSH.get())) return stack;
        SignageToolService.BrushDurabilityResult step =
                SignageToolService.consumeColoredBrushDurability(getDurability(stack));
        if (step.convertedToWhiteBrush()) {
            return NeoForgeSignageRegistries.BRUSH.get().getDefaultInstance();
        }
        ItemData.updateTag(stack, data -> data.putInt("durability", step.remainingDurability()));
        return stack;
    }
}
