package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import willow.train.hexie.base.space.payload.TableMealData;
import willow.train.hexie.station.facilities.NoodleMesh;

public final class NoodleItem extends Item {
    public final TableMealData.Flavor flavor;
    private static final String STAGE = "HexieNoodleStage", READY = "HexieNoodleReady";

    NoodleItem(TableMealData.Flavor flavor) {
        super(new Properties());
        this.flavor = flavor;
    }

    public static int stage(ItemStack stack) {
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        return data.contains(STAGE) ? data.copyTag().getInt(STAGE) : NoodleMesh.SEALED;
    }

    public static long readyAt(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getLong(READY);
    }

    static void set(ItemStack stack, int stage, long readyAt) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putInt(STAGE, stage);
            tag.putLong(READY, readyAt);
        });
    }

    @Override public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return stage(stack) == NoodleMesh.SEALED ? 16 : 30;
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (stage(stack) == NoodleMesh.SEALED) player.startUsingItem(hand);
        else if (!level.isClientSide) player.displayClientMessage(Component.translatable(
                stage(stack) == NoodleMesh.DRY ? "hud.hexie.cup.fill" : "hud.hexie.cup.place"),true);
        return InteractionResultHolder.consume(stack);
    }

    @Override public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        if (!(entity instanceof ServerPlayer player)) return stack;
        boolean open = stage(stack) == NoodleMesh.SEALED;
        if (!open && !NoodleDining.finishFill(player)) return stack;
        var rest = stack.split(stack.getCount()-1);
        set(stack, open ? NoodleMesh.DRY : NoodleMesh.STEEPING,
                open ? 0 : level.getGameTime()+TableMealData.STEEP_TICKS);
        level.playSound(null, player.blockPosition(), open ? SoundEvents.BOOK_PAGE_TURN : SoundEvents.BOTTLE_FILL,
                SoundSource.PLAYERS, .8f, 1);
        player.displayClientMessage(Component.translatable(open ? "hud.hexie.cup.fill" : "hud.hexie.cup.place"), true);
        if (!rest.isEmpty()) player.getInventory().placeItemBackInInventory(rest);
        return stack;
    }
}
