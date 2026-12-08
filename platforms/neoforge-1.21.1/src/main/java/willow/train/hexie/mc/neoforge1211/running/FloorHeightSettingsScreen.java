package willow.train.hexie.mc.neoforge1211.running;

import java.util.Objects;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.HexieCore;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.WrenchProtocol;
import willow.train.hexie.running.bogey.WrenchSessionController;

/**
 * Thin MC 1.21.1 Harmony Wrench value slider screen (zero Create / Catnip dependency, zero client-supplied
 * target coordinates). Delegates ranges, coordinate mapping, formatting, and C2S packets strictly to
 * {@code :core} {@link WrenchSessionController} and {@link WrenchProtocol}.
 *
 * <p>Supports {@code HEIGHT} ({@code 10..30}, {@code 24 = Original Height}), {@code LONGITUDINAL}
 * ({@code -8..8}), and {@code DOOR_DIRECTION} ({@code 0 = Forward}, {@code 1 = Reverse}).
 */
public final class FloorHeightSettingsScreen extends Screen {
    private static final int TRACK_W = 228;
    private static final int PANEL_W = 264;
    private static final int PANEL_H = 88;

    private final InteractionHand hand;
    private final int hotbarSlot;
    private final WrenchSessionController.Mode mode;
    private final int initialValue;
    private final int minVal;
    private final int maxVal;
    private final int majorStep;

    private int selectedValue;
    private boolean confirmed;
    private boolean dragging;
    private boolean cursorMoved;
    private boolean initialCursorPositioned;
    private double startingCursorX = Double.NaN;
    private double startingCursorY = Double.NaN;
    private int lastHoverMouseX = Integer.MIN_VALUE;
    private int lastHoverMouseY = Integer.MIN_VALUE;

    public FloorHeightSettingsScreen(InteractionHand hand, int hotbarSlot, int height) {
        this(hand, hotbarSlot, height, false);
    }

    public FloorHeightSettingsScreen(InteractionHand hand, int hotbarSlot, int value, boolean longitudinal) {
        this(hand, hotbarSlot, new WrenchSessionController.Slider(
                longitudinal ? WrenchSessionController.Mode.LONGITUDINAL : WrenchSessionController.Mode.HEIGHT,
                value));
    }

    public FloorHeightSettingsScreen(
            InteractionHand hand,
            int hotbarSlot,
            WrenchSessionController.Mode mode,
            int initialValue) {
        this(hand, hotbarSlot, new WrenchSessionController.Slider(mode, initialValue));
    }

    public FloorHeightSettingsScreen(InteractionHand hand, int hotbarSlot, WrenchSessionController.Slider slider) {
        super(HarmonyWrenchItem.toComponent(
                WrenchSessionController.modeTitle(Objects.requireNonNull(slider, "slider").mode())));
        this.hand = Objects.requireNonNull(hand, "hand");
        this.hotbarSlot = hotbarSlot;
        this.mode = slider.mode();
        this.initialValue = slider.value();
        this.minVal = WrenchSessionController.minValue(mode);
        this.maxVal = WrenchSessionController.maxValue(mode);
        this.majorStep = WrenchSessionController.majorTick(mode);
        this.selectedValue = WrenchSessionController.clampValue(mode, initialValue);
    }

    boolean hasUserInteracted() {
        return cursorMoved || dragging || confirmed;
    }

    private Component axisLabel() {
        return HarmonyWrenchItem.toComponent(WrenchSessionController.axisLabel(mode));
    }

    private Component formatValue(int value) {
        return HarmonyWrenchItem.toComponent(WrenchSessionController.formatSliderValue(mode, value));
    }

    private int panelLeft() { return (width - PANEL_W) / 2; }
    private int panelTop() { return (height - PANEL_H) / 2; }
    private int trackLeft() { return panelLeft() + (PANEL_W - TRACK_W) / 2; }
    private int trackY() { return panelTop() + 48; }

    private int valueAtX(double mouseX) {
        double t = Mth.clamp((mouseX - trackLeft()) / (double) TRACK_W, 0.0, 1.0);
        int coord = (int) Math.round(t * WrenchSessionController.range(mode));
        return WrenchSessionController.valueFromCoordinate(mode, coord);
    }

    private int xForValue(int value) {
        int range = WrenchSessionController.range(mode);
        double t = (range == 0) ? 0.5 : WrenchSessionController.sliderCoordinate(mode, value) / (double) range;
        return trackLeft() + (int) Math.round(t * TRACK_W);
    }

    @Override
    protected void init() {
        super.init();
        if (!initialCursorPositioned) {
            initialCursorPositioned = true;
            // Position cursor directly over the initially selected value (1:1 CenteredSemaphoreValueSettingsScreen)
            startingCursorX = xForValue(selectedValue);
            startingCursorY = trackY();
            cursorMoved = false;
            if (minecraft != null && minecraft.getWindow() != null) {
                var win = minecraft.getWindow();
                double sx = startingCursorX * win.getScreenWidth() / Math.max(1, win.getGuiScaledWidth());
                double sy = startingCursorY * win.getScreenHeight() / Math.max(1, win.getGuiScaledHeight());
                GLFW.glfwSetCursorPos(win.getWindow(), sx, sy);
            }
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int px = panelLeft();
        int py = panelTop();
        int tx = trackLeft();
        int ty = trackY();

        if (!Double.isNaN(startingCursorX)
                && (Math.abs(mouseX - startingCursorX) > 1.0 || Math.abs(mouseY - startingCursorY) > 1.0)) {
            cursorMoved = true;
        }
        boolean mouseMoved = (lastHoverMouseX != Integer.MIN_VALUE)
                && (mouseX != lastHoverMouseX || mouseY != lastHoverMouseY);
        lastHoverMouseX = mouseX;
        lastHoverMouseY = mouseY;
        if (dragging || (cursorMoved && mouseMoved
                && mouseX >= tx - 10 && mouseX <= tx + TRACK_W + 10
                && mouseY >= ty - 18 && mouseY <= ty + 20)) {
            selectedValue = valueAtX(mouseX);
        }

        // Translucent dark-slate & brass-bordered backdrop (vanilla GuiGraphics only)
        g.fill(px - 2, py - 2, px + PANEL_W + 2, py + PANEL_H + 2, 0xD91A1D24);
        g.renderOutline(px - 2, py - 2, PANEL_W + 4, PANEL_H + 4, 0xFFE0B25A);
        g.fill(px, py, px + PANEL_W, py + 20, 0xFF282D38);

        g.drawCenteredString(font, title, px + PANEL_W / 2, py + 6, 0xFFF5D88C);
        g.drawString(font, axisLabel(), tx, py + 26, 0xFFAEB8CC, false);

        Component readout = formatValue(selectedValue);
        g.drawString(font, readout, tx + TRACK_W - font.width(readout), py + 26, 0xFFFFFFFF, true);

        // Slider bar track
        g.fill(tx, ty - 2, tx + TRACK_W, ty + 3, 0xFF3A4152);
        g.renderOutline(tx - 1, ty - 3, TRACK_W + 2, 7, 0xFF6A758D);

        // Filled active bar segment
        int knobX = xForValue(selectedValue);
        if (mode == WrenchSessionController.Mode.LONGITUDINAL) {
            int zeroX = xForValue(0);
            g.fill(Math.min(zeroX, knobX), ty - 1, Math.max(zeroX, knobX), ty + 2, 0xFFE5B354);
        } else {
            g.fill(tx, ty - 1, knobX, ty + 2, 0xFFE5B354);
        }

        // Tick marks & labels
        int span = maxVal - minVal;
        for (int v = minVal; v <= maxVal; v++) {
            int x = xForValue(v);
            boolean isOriginal = mode == WrenchSessionController.Mode.HEIGHT && v == BogeyTuning.ORIGINAL_HEIGHT;
            boolean major = ((v - minVal) % majorStep == 0) || v == maxVal || isOriginal;
            int h = major ? 7 : 4;
            int col = isOriginal ? 0xFF5EE89A : (major ? 0xFFD9C080 : 0xFF6B7385);
            g.fill(x, ty + 5, x + 1, ty + 5 + h, col);
            if (major && (span <= 2 || (v - minVal) % majorStep == 0 || v == maxVal)) {
                String lbl = mode == WrenchSessionController.Mode.DOOR_DIRECTION
                        ? formatValue(v).getString()
                        : (mode == WrenchSessionController.Mode.HEIGHT
                                ? (v / 10) + "." + (v % 10)
                                : Integer.toString(v));
                g.drawCenteredString(font, lbl, x, ty + 14, 0xFF9EA8BC);
            }
        }

        // Brass slider thumb knob
        g.fill(knobX - 4, ty - 7, knobX + 5, ty + 8, 0xFFE8BE6A);
        g.renderOutline(knobX - 4, ty - 7, 9, 15, 0xFF3E2D12);
        g.fill(knobX - 1, ty - 4, knobX + 2, ty + 5, 0xFFFFF4D2);

        g.drawCenteredString(font, Component.translatable("gui.hexie.floor_height.hint"),
                px + PANEL_W / 2, py + PANEL_H - 11, 0xFF7B8599);

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT || button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            int px = panelLeft();
            int py = panelTop();
            int trackPad = (PANEL_W - TRACK_W) / 2;
            boolean onSlider = mouseX >= px + trackPad - 8 && mouseX <= px + PANEL_W - trackPad + 8
                    && mouseY >= py + 24 && mouseY <= py + PANEL_H - 12;
            if (onSlider) {
                selectedValue = valueAtX(mouseX);
                dragging = true;
                cursorMoved = true;
            } else {
                // Clicking outside the slider track confirms current scroll/keyboard value without overwriting it
                confirmAndClose();
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragging && (button == GLFW.GLFW_MOUSE_BUTTON_LEFT || button == GLFW.GLFW_MOUSE_BUTTON_RIGHT)) {
            selectedValue = valueAtX(mouseX);
            cursorMoved = true;
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT || button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (!Double.isNaN(startingCursorX)
                    && (Math.abs(mouseX - startingCursorX) > 1.0 || Math.abs(mouseY - startingCursorY) > 1.0)) {
                cursorMoved = true;
            }
            if (dragging) {
                selectedValue = valueAtX(mouseX);
                dragging = false;
            }
            // Opening and immediately releasing without moving must NOT overwrite existing wrench setting
            if (!cursorMoved) {
                onClose();
                return true;
            }
            confirmAndClose();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0) {
            selectedValue = WrenchSessionController.clampValue(mode, selectedValue + (scrollY > 0 ? 1 : -1));
            cursorMoved = true;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_A) {
            selectedValue = WrenchSessionController.clampValue(mode, selectedValue - 1);
            cursorMoved = true;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_D) {
            selectedValue = WrenchSessionController.clampValue(mode, selectedValue + 1);
            cursorMoved = true;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            cursorMoved = true;
            confirmAndClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void confirmAndClose() {
        if (confirmed) return;
        confirmed = true;
        WrenchProtocol.ApplyMsg msg = WrenchSessionController.confirmPacket(
                hand == InteractionHand.OFF_HAND, hotbarSlot, mode, selectedValue);
        HexieCore.network().sendToServer(WrenchProtocol.APPLY_C2S, WrenchProtocol.APPLY_CODEC.encode(msg));
        onClose();
    }

    @Override
    public void onClose() {
        if (!confirmed) {
            WrenchProtocol.ApplyMsg cancelMsg = WrenchSessionController.cancelPacket(
                    hand == InteractionHand.OFF_HAND, hotbarSlot, initialValue);
            HexieCore.network().sendToServer(WrenchProtocol.APPLY_C2S, WrenchProtocol.APPLY_CODEC.encode(cancelMsg));
        }
        HarmonyWrenchItem.clientSession().cancelPending();
        if (minecraft != null && minecraft.player != null && minecraft.gameMode != null
                && minecraft.player.isUsingItem()
                && minecraft.player.getUseItem().getItem() instanceof HarmonyWrenchItem) {
            minecraft.gameMode.releaseUsingItem(minecraft.player);
        }
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
