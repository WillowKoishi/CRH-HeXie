package willow.train.hexie.mc.neoforge1211.traincontrol;

import com.mojang.blaze3d.platform.Window;
import com.mojang.math.Axis;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.SliderTrack;
import willow.train.hexie.traincontrol.cab.CabCaptureController;

/**
 * Thin MC 1.21.1 2D slider overlay faithfully matching original {@code SurfaceHandleDrag}:
 * renders the horizontal/vertical Z0 {@link SliderTrack}, detent tick marks, detent labels,
 * and live caption tooltip while delegating all drag state, snapping, heartbeat cadence, and
 * spring-return command dispatch to {@code :core} {@link CabCaptureController}.
 */
final class SurfaceHandleDrag {
    private static final ResourceLocation TRACK = ResourceLocation.withDefaultNamespace("widget/slider");
    private static final ResourceLocation THUMB = ResourceLocation.withDefaultNamespace("widget/slider_handle_highlighted");

    final int button;
    final Object identity;
    final boolean pointer;
    final BlockControl.Handle handle;

    private final CabCaptureController controller;
    private final CabCaptureController.DragSession session;
    private final Supplier<BlockControl> currentControlSupplier;
    private final int guiWidth;
    private final int guiHeight;
    private final SurfaceControlCaption.Box caption;
    private final SliderTrack track;
    private final int trackCross;
    private final List<NotchLabel> labels;
    private final float labelScale;
    private final double originalX;
    private final double originalY;
    private final double[] mouseX = new double[1];
    private final double[] mouseY = new double[1];

    private record NotchLabel(int value, Component text, int width) {}

    static boolean canStart(BlockControl.Handle handle) {
        return handle != null && !SliderTrack.interactiveNotches(handle).isEmpty();
    }

    SurfaceHandleDrag(Minecraft mc,
                      CabCaptureController controller,
                      CabCaptureController.DragSession session,
                      Supplier<BlockControl> currentControlSupplier) {
        this.controller = Objects.requireNonNull(controller, "controller");
        this.session = Objects.requireNonNull(session, "session");
        this.currentControlSupplier = Objects.requireNonNull(currentControlSupplier, "currentControlSupplier");
        this.button = session.mouseButton();
        this.identity = session.captureIdentity();
        this.pointer = session.pointerMode();
        this.handle = session.handle();

        Window window = mc.getWindow();
        this.guiWidth = window.getGuiScaledWidth();
        this.guiHeight = window.getGuiScaledHeight();
        this.originalX = pointer ? mc.mouseHandler.xpos() / Math.max(1, window.getScreenWidth()) : 0.5;
        this.originalY = pointer ? mc.mouseHandler.ypos() / Math.max(1, window.getScreenHeight()) : 0.5;

        boolean horizontal = handle.dragSpec().axis() == BlockControl.Handle.DragAxis.HORIZONTAL;
        this.labels = SliderTrack.interactiveNotches(handle).stream().map(value -> {
            Component text = SurfaceControlCaption.toComponent(handle.detentText(value));
            return new NotchLabel(value, text, mc.font.width(text));
        }).toList();
        int maxLabelWidth = labels.stream().mapToInt(NotchLabel::width).max().orElse(0);
        int leftMargin = horizontal ? Math.min(22, guiWidth / 2)
                : Math.max(Math.min(22, guiWidth / 2), Math.min(maxLabelWidth + 28, guiWidth * 2 / 5));
        this.caption = SurfaceControlCaption.at(mc.font, handle, guiWidth, guiHeight,
                (int) (originalX * guiWidth), (int) (originalY * guiHeight), leftMargin);
        this.track = SliderTrack.at(handle, session.currentNotch(),
                horizontal ? caption.x() + caption.width() / 2.0 : caption.y() + caption.height() / 2.0,
                horizontal ? guiWidth : guiHeight);
        // Align :core DragSession to the exact font-measured SliderTrack so snapping and visual rail match 1:1.
        session.reanchorTrack(this.track);
        int notch = session.currentNotch();

        if (horizontal) {
            int below = caption.y() + caption.height() + 14;
            int margin = Math.min(8, guiHeight / 2);
            this.trackCross = Math.clamp(below < guiHeight - margin ? below : caption.y() - 14,
                    margin, Math.max(margin, guiHeight - 1 - margin));
        } else {
            this.trackCross = caption.trackX();
        }
        this.labelScale = labelScale(mc.font, track, labels, trackCross, guiWidth);

        if (mc.mouseHandler.isMouseGrabbed()) {
            mc.mouseHandler.releaseMouse();
        }
        // Shift the thumb and cursor together when the full track would extend beyond the screen.
        double x = horizontal ? track.coordinate(notch) : trackCross;
        double y = horizontal ? trackCross : track.coordinate(notch);
        GLFW.glfwSetCursorPos(window.getWindow(),
                x * window.getScreenWidth() / Math.max(1, guiWidth),
                y * window.getScreenHeight() / Math.max(1, guiHeight));
    }

    boolean matchesSession(CabCaptureController.DragSession other) {
        return session == other;
    }

    boolean fits(Window window) {
        return guiWidth == window.getGuiScaledWidth()
                && guiHeight == window.getGuiScaledHeight()
                && session.fits(currentControlSupplier.get());
    }

    void restorePointer(Window window) {
        GLFW.glfwSetCursorPos(window.getWindow(),
                originalX * window.getScreenWidth(),
                originalY * window.getScreenHeight());
    }

    double sampleAxisGuiCoordinate(Window window) {
        GLFW.glfwGetCursorPos(window.getWindow(), mouseX, mouseY);
        return track.axis() == BlockControl.Handle.DragAxis.HORIZONTAL
                ? mouseX[0] * guiWidth / Math.max(1, window.getScreenWidth())
                : mouseY[0] * guiHeight / Math.max(1, window.getScreenHeight());
    }

    void render(Minecraft mc, GuiGraphics graphics) {
        var level = mc.level;
        long now = level == null ? 0L : level.getGameTime();
        controller.updateDragAxis(sampleAxisGuiCoordinate(mc.getWindow()), now);
        int notch = session.currentNotch();
        renderTrack(graphics, trackCross, track, notch);
        if (handle.showDetentLabels()) renderLabels(mc.font, graphics, notch);
        if (handle.showTooltip()) {
            caption.render(mc.font, graphics,
                    SurfaceControlCaption.label(handle, SurfaceControlCaption.toComponent(handle.notchText(notch))));
        }
    }

    private static float labelScale(Font font, SliderTrack track, List<NotchLabel> labels, int cross, int width) {
        double[] coords = labels.stream().mapToDouble(l -> track.coordinate(l.value())).sorted().toArray();
        double smallestGap = Double.POSITIVE_INFINITY;
        for (int i = 1; i < coords.length; i++) {
            smallestGap = Math.min(smallestGap, coords[i] - coords[i - 1]);
        }
        int maxWidth = labels.stream().mapToInt(NotchLabel::width).max().orElse(0);
        boolean horizontal = track.axis() == BlockControl.Handle.DragAxis.HORIZONTAL;
        double availableWidth = horizontal ? Math.max(1, width - 4) : Math.max(1, cross - 14);
        double scale = maxWidth == 0 ? 1.0 : Math.min(1.0, availableWidth / maxWidth);
        if (Double.isFinite(smallestGap)) {
            int naturalSize = horizontal ? Math.max(1, maxWidth) : font.lineHeight;
            scale = Math.min(scale, Math.max(0.01, smallestGap - 1.0) / (naturalSize + 1.0));
        }
        return (float) Math.max(0.01, scale);
    }

    private void renderLabels(Font font, GuiGraphics graphics, int notch) {
        boolean horizontal = track.axis() == BlockControl.Handle.DragAxis.HORIZONTAL;
        float height = font.lineHeight * labelScale;
        for (var label : labels) {
            float point = (float) track.coordinate(label.value());
            float textWidth = label.width() * labelScale;
            float x = horizontal ? Math.clamp(point - textWidth / 2f, 2f, Math.max(2f, guiWidth - textWidth - 2f))
                    : trackCross - 10f - textWidth;
            float y = horizontal ? trackCross + 9f : point - height / 2f;
            if (horizontal && y + height > guiHeight - 2f) y = trackCross - 9f - height;
            graphics.fill((int) Math.floor(x - 2f), (int) Math.floor(y - 1f),
                    (int) Math.ceil(x + textWidth + 2f), (int) Math.ceil(y + height + 1f), 0xA0000000);
            var pose = graphics.pose();
            pose.pushPose();
            pose.translate(x, y, 0f);
            pose.scale(labelScale, labelScale, 1f);
            graphics.drawString(font, label.text(), 0, 0, label.value() == notch ? 0xFFFFFF55 : 0xFFE0E0E0, true);
            pose.popPose();
        }
    }

    static void renderTrack(GuiGraphics graphics, int cross, SliderTrack track, int notch) {
        var pose = graphics.pose();
        int bottom = track.top() + track.travel();
        int thumb = (int) Math.round(track.coordinate(notch));
        boolean horizontal = track.axis() == BlockControl.Handle.DragAxis.HORIZONTAL;
        pose.pushPose();
        if (horizontal) {
            pose.translate(track.top() - 4, cross - 6, 0);
        } else {
            pose.translate(cross - 6, bottom + 4, 0);
            pose.mulPose(Axis.ZP.rotationDegrees(-90));
        }
        graphics.blitSprite(TRACK, 0, 0, track.travel() + 8, 12);
        graphics.blitSprite(THUMB, horizontal ? thumb - track.top() : bottom - thumb, 0, 8, 12);
        pose.popPose();
        for (int value : track.notches()) {
            int point = (int) Math.round(track.coordinate(value));
            int color = value == notch ? 0xFFFFFFFF : 0xFF9A9A9A;
            if (horizontal) graphics.fill(point, cross - 6, point + 1, cross - 3, color);
            else graphics.fill(cross - 6, point, cross - 3, point + 1, color);
        }
    }
}
