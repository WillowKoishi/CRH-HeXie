package willow.train.hexie.mc.neoforge1211.running;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketContext;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.WrenchProtocol;
import willow.train.hexie.running.bogey.WrenchSessionController;

/**
 * Thin MC 1.21.1 client hook adapter for {@code FloorSwitcherClient}, delegating all hold-to-slide
 * state and {@link WrenchProtocol#OPEN_SLIDER_S2C} handling to {@code :core}
 * {@link WrenchSessionController.ClientSession}.
 *
 * <p>Mode cycling is strictly {@code Shift + Right-Click} only — zero out-of-screen scroll switching.
 */
public final class HarmonyWrenchClientHooks {
    private static boolean installed;

    private HarmonyWrenchClientHooks() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(HarmonyWrenchClientHooks::onClientTick);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, HarmonyWrenchClientHooks::preventHeldPressRestart);
        NeoForge.EVENT_BUS.addListener(HarmonyWrenchClientHooks::onClientLogout);
        HexieCore.network().register(
                PacketDirection.S2C,
                WrenchProtocol.OPEN_SLIDER_S2C,
                HarmonyWrenchClientHooks::onServerOpenSlider);
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        boolean hasPlayerAndLevel = mc.player != null && mc.level != null;
        boolean screenOpen = mc.screen != null;
        boolean sliderScreenOpen = mc.screen instanceof FloorHeightSettingsScreen;
        boolean useKeyDown = hasPlayerAndLevel && useKeyPhysicallyDown(mc);
        boolean usingWrench = hasPlayerAndLevel
                && mc.player.isUsingItem()
                && mc.player.getUseItem().getItem() instanceof HarmonyWrenchItem;
        int ticksUsing = usingWrench ? mc.player.getTicksUsingItem() : 0;
        boolean offhand = usingWrench && mc.player.getUsedItemHand() == InteractionHand.OFF_HAND;
        int slot = !hasPlayerAndLevel
                ? 0
                : (offhand ? Inventory.SLOT_OFFHAND : mc.player.getInventory().selected);
        WrenchSessionController.Mode fallbackMode = usingWrench
                ? HarmonyWrenchItem.mode(mc.player.getUseItem())
                : WrenchSessionController.Mode.HEIGHT;
        int fallbackValue = usingWrench
                ? HarmonyWrenchItem.currentValue(mc.player.getUseItem())
                : BogeyTuning.DEFAULT_HEIGHT;

        HarmonyWrenchItem.clientSession().tickClient(
                hasPlayerAndLevel,
                screenOpen,
                sliderScreenOpen,
                useKeyDown,
                usingWrench,
                ticksUsing,
                offhand,
                slot,
                fallbackMode,
                fallbackValue
        ).ifPresent(req -> openSlider(mc, req));
    }

    private static void onServerOpenSlider(PacketContext ctx, byte[] payload) {
        WrenchProtocol.OpenSliderMsg msg;
        try {
            msg = WrenchProtocol.OPEN_SLIDER_CODEC.decode(payload);
        } catch (RuntimeException ignored) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player == null || mc.level == null) return;
            if (mc.screen != null) {
                if (!(mc.screen instanceof FloorHeightSettingsScreen existing) || existing.hasUserInteracted()) {
                    return;
                }
            }
            WrenchSessionController.OpenSliderRequest req =
                    HarmonyWrenchItem.clientSession().onServerOpenSlider(msg);
            openSlider(mc, req);
        });
    }

    private static void openSlider(Minecraft mc, WrenchSessionController.OpenSliderRequest req) {
        HexieCore.network().sendToServer(
                WrenchProtocol.APPLY_C2S,
                WrenchProtocol.APPLY_CODEC.encode(req.openHandshakePacket()));
        InteractionHand hand = req.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        mc.setScreen(new FloorHeightSettingsScreen(hand, req.hotbarSlot(), req.slider()));
    }

    private static void preventHeldPressRestart(InputEvent.InteractionKeyMappingTriggered event) {
        if (!HarmonyWrenchItem.clientSession().shouldSuppressUseRestart() || !event.isUseItem()) return;
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        var stack = player.getItemInHand(event.getHand());
        if (event.getHand() == InteractionHand.MAIN_HAND && stack.isEmpty()) stack = player.getOffhandItem();
        if (!(stack.getItem() instanceof HarmonyWrenchItem)) return;
        event.setCanceled(true);
        event.setSwingHand(false);
    }

    private static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        HarmonyWrenchItem.clientSession().reset();
    }

    private static boolean useKeyPhysicallyDown(Minecraft mc) {
        var key = mc.options.keyUse.getKey();
        long window = mc.getWindow().getWindow();
        if (key.getType() == InputConstants.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(window, key.getValue()) == GLFW.GLFW_PRESS;
        }
        if (key.getType() == InputConstants.Type.KEYSYM) {
            return InputConstants.isKeyDown(window, key.getValue());
        }
        return mc.options.keyUse.isDown();
    }
}
