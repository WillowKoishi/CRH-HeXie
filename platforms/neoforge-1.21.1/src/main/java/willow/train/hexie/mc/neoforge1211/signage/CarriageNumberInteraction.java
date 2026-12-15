package willow.train.hexie.mc.neoforge1211.signage;

import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.signage.SignageToolService.SignageEditorKind;
import willow.train.hexie.signage.SignageToolService.SignageTool;
import willow.train.hexie.signage.SignageToolService;

/**
 * The Harmony Wrench edits the local electronic carriage-number screen on display-capable panels.
 * Thin MC shim delegating tool authorization to {@code :core} {@link SignageToolService} and
 * opening the container-validated {@link CarriageNumberMenu#openStatic}.
 */
@EventBusSubscriber(modid = HexieCore.MOD_ID)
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
        SignageTool activeTool = classifyTool(event.getItemStack());
        SignageTool otherTool = classifyTool(player.getItemInHand(
                event.getHand() == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND));
        if (activeTool != SignageTool.HARMONY_WRENCH) {
            if (event.getHand() != InteractionHand.MAIN_HAND || activeTool != SignageTool.EMPTY_HAND
                    || otherTool != SignageTool.HARMONY_WRENCH) {
                return;
            }
        }
        Level level = event.getLevel();
        if (level != player.level()) return;
        PartStructures.Root root = PartStructures.resolve(level, event.getPos());
        if (root == null || !PassengerDisplayPanel.supports(root.state().getBlock())
                || !PanelDisplayMount.get(root.state()).hasNumber()) {
            if (NeoForgeRayPickBridge.currentPick(event.getPos()) != null) return;
            var eye = player.getEyePosition();
            var look = player.getLookAngle();
            var overhang = PanelAttachmentSurface.pickNearbyOverhang(level, event.getPos(), eye, eye.add(look.scale(6.0)));
            if (overhang == null || overhang.control() != PanelAttachmentSurface.Control.NUMBER) {
                return;
            }
            root = PartStructures.resolve(level, overhang.owner());
            if (root == null || !PassengerDisplayPanel.supports(root.state().getBlock())
                    || !PanelDisplayMount.get(root.state()).hasNumber()) {
                return;
            }
        }
        event.setCanceled(true);
        if (!SignageToolService.canOpenEditor(
                SignageEditorKind.ELECTRONIC_CARRIAGE_NUMBER,
                activeTool,
                otherTool,
                player.isShiftKeyDown(),
                false,
                player.mayBuild(),
                player.isSpectator(),
                false)) {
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

    private static SignageTool classifyTool(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return SignageTool.EMPTY_HAND;
        if (wrenchMatcher.test(stack)) return SignageTool.HARMONY_WRENCH;
        return SignageTool.fromItemId(PanelConversion.itemId(stack));
    }
}
