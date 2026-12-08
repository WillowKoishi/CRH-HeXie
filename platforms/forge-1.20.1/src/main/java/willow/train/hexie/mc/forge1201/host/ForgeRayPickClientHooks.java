package willow.train.hexie.mc.forge1201.host;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.function.BiPredicate;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.base.picking.CaptureSession;
import willow.train.hexie.base.picking.ControlInputLayout.Device;

/**
 * Thin MC 1.20.1 client input hook forwarding GLFW keyboard/mouse/scroll events directly into Z0 {@link CaptureSession}.
 */
public final class ForgeRayPickClientHooks {
    private static final CaptureSession SESSION = new CaptureSession();
    private static volatile CaptureSession.Callbacks activeCallbacks = new CaptureSession.Callbacks() {};

    private ForgeRayPickClientHooks() {}

    public static CaptureSession captureSession() { return SESSION; }

    public static void setCallbacks(CaptureSession.Callbacks callbacks) {
        activeCallbacks = callbacks != null ? callbacks : new CaptureSession.Callbacks() {};
    }

    public static void install() {
        MinecraftForge.EVENT_BUS.addListener(ForgeRayPickClientHooks::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(ForgeRayPickClientHooks::onKey);
        MinecraftForge.EVENT_BUS.addListener(ForgeRayPickClientHooks::onMouseButton);
        MinecraftForge.EVENT_BUS.addListener(ForgeRayPickClientHooks::onMouseScroll);
        MinecraftForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) ->
                SESSION.close(CaptureSession.Phase.CLOSE, activeCallbacks));
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        boolean active = mc.level != null && mc.player != null;
        boolean blocked = mc.screen != null || mc.isPaused();
        long time = mc.level != null ? mc.level.getGameTime() : 0L;
        SESSION.tick(active, blocked, time, physicallyDown(mc), activeCallbacks);
    }

    private static void onKey(InputEvent.Key event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || !SESSION.isCapturing()) return;
        boolean pressed = event.getAction() == GLFW.GLFW_PRESS;
        boolean repeat = event.getAction() == GLFW.GLFW_REPEAT;
        SESSION.onKey(event.getKey(), event.getScanCode(), pressed, repeat, physicallyDown(mc), activeCallbacks);
    }

    private static void onMouseButton(InputEvent.MouseButton.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || !SESSION.isCapturing()) return;
        boolean pressed = event.getAction() == GLFW.GLFW_PRESS;
        if (SESSION.onMouseButton(event.getButton(), pressed, physicallyDown(mc), activeCallbacks)) {
            event.setCanceled(true);
        }
    }

    private static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || !SESSION.isCapturing()) return;
        if (SESSION.onScroll(event.getScrollDelta(), physicallyDown(mc), activeCallbacks)) {
            event.setCanceled(true);
        }
    }

    private static BiPredicate<Device, Integer> physicallyDown(Minecraft mc) {
        long window = mc.getWindow().getWindow();
        return (device, code) -> switch (device) {
            case KEY -> code >= 0 && InputConstants.isKeyDown(window, code);
            case MOUSE -> code >= 0 && GLFW.glfwGetMouseButton(window, code) == GLFW.GLFW_PRESS;
            case SCROLL -> false;
        };
    }
}
