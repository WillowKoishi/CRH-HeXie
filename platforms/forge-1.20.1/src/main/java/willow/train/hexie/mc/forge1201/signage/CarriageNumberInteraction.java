package willow.train.hexie.mc.forge1201.signage;

import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.carbody.PartStructures;

/** The Harmony Wrench edits the local electronic carriage-number screen on display-capable panels. */
@Mod.EventBusSubscriber(modid = HexieCore.MOD_ID)
public final class CarriageNumberInteraction {
    private static volatile Predicate<ItemStack> wrenchMatcher = stack -> false;
    private static volatile Consumer<Player> cancelPendingWrench = player -> {};

    private CarriageNumberInteraction() {}

    /** Registers the Harmony Wrench item predicate and hold-canceller from the tool module. */
    public static void registerWrenchHook(Predicate<ItemStack> matcher, Consumer<Player> cancelPending) {
        wrenchMatcher = matcher == null ? stack -> false : matcher;
        cancelPendingWrench = cancelPending == null ? player -> {} : cancelPending;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        Predicate<ItemStack> matcher = wrenchMatcher;
        if (!matcher.test(event.getItemStack())) {
            if (event.getHand() != InteractionHand.MAIN_HAND || !player.getMainHandItem().isEmpty()
                    || !matcher.test(player.getOffhandItem())) {
                return;
            }
        }
        Level level = event.getLevel();
        if (level != player.level()) return;
        PartStructures.Root root = PartStructures.resolve(level, event.getPos());
        if (root == null || !PassengerDisplayPanel.supports(root.state().getBlock())
                || !PanelDisplayMount.get(root.state()).hasNumber()) {
            return;
        }
        event.setCanceled(true);
        if (!player.mayBuild() || player.isSpectator()) {
            event.setCancellationResult(InteractionResult.FAIL);
            return;
        }
        cancelPendingWrench.accept(player);
        boolean opened = level.isClientSide || (player instanceof ServerPlayer server
                && CarriageNumberMenu.openStatic(server, level.getBlockEntity(root.pos())));
        event.setCancellationResult(opened
                ? InteractionResult.sidedSuccess(level.isClientSide)
                : InteractionResult.FAIL);
    }
}
