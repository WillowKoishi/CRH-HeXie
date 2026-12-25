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
 * renders native handles (and {@code rotDeg == 0°} custom handles) strictly axis-aligned
 * (horizontal/vertical), and renders rotated custom handles at their exact fixed placement
 * rotation {@code rotDeg} (never tilting with camera angle).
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
    private final boolean rotated;
    private final int trackCross;
    private final double dirX;
    private final double dirY;
    private final double angleRad;
    private final double perpX;
    private final double perpY;
    private final double originX;
    private final double originY;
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
        this(mc, controller, session, currentControlSupplier, 0.0);
    }

    SurfaceHandleDrag(Minecraft mc,
                      CabCaptureController controller,
                      CabCaptureController.DragSession session,
                      Supplier<BlockControl> currentControlSupplier,
                      double placementRotDeg) {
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

        double normDeg = Double.isFinite(placementRotDeg)
                ? ((placementRotDeg % 360.0) + 540.0) % 360.0 - 180.0
                : 0.0;
        boolean horizontal = handle.dragSpec().axis() == BlockControl.Handle.DragAxis.HORIZONTAL;
        this.rotated = Math.abs(normDeg) >= 1e-3;

        this.labels = SliderTrack.interactiveNotches(handle).stream().map(value -> {
            Component text = SurfaceControlCaption.toComponent(handle.detentText(value));
            return new NotchLabel(value, text, mc.font.width(text));
        }).toList();
        int maxLabelWidth = labels.stream().mapToInt(NotchLabel::width).max().orElse(0);

        if (!rotated) {
            // 100% original axis-aligned SurfaceHandleDrag layout (native CRH1A/CRH2A and rotDeg == 0° custom handles)
            int leftMargin = horizontal ? Math.min(22, guiWidth / 2)
                    : Math.max(Math.min(22, guiWidth / 2), Math.min(maxLabelWidth + 28, guiWidth * 2 / 5));
            this.caption = SurfaceControlCaption.at(mc.font, handle, guiWidth, guiHeight,
                    (int) (originalX * guiWidth), (int) (originalY * guiHeight), leftMargin);
            this.track = SliderTrack.at(handle, session.currentNotch(),
                    horizontal ? caption.x() + caption.width() / 2.0 : caption.y() + caption.height() / 2.0,
                    horizontal ? guiWidth : guiHeight);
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
            this.dirX = horizontal ? 1.0 : 0.0;
            this.dirY = horizontal ? 0.0 : 1.0;
            this.angleRad = horizontal ? 0.0 : Math.PI * 0.5;
            this.perpX = horizontal ? 0.0 : -1.0;
            this.perpY = horizontal ? 1.0 : 0.0;
            this.originX = horizontal ? track.top() : trackCross;
            this.originY = horizontal ? trackCross : track.top();
            this.labelScale = axisLabelScale(mc.font, track, labels, trackCross, guiWidth);

            if (mc.mouseHandler.isMouseGrabbed()) {
                mc.mouseHandler.releaseMouse();
            }
            double x = horizontal ? track.coordinate(notch) : trackCross;
            double y = horizontal ? trackCross : track.coordinate(notch);
            GLFW.glfwSetCursorPos(window.getWindow(),
                    x * window.getScreenWidth() / Math.max(1, guiWidth),
                    y * window.getScreenHeight() / Math.max(1, guiHeight));
            return;
        }

        // Fixed placement-angle layout strictly matching the control's placed rotDeg (zero camera/screen tilt)
        double rad = Math.toRadians(normDeg);
        double dx = horizontal ? Math.cos(rad) : -Math.sin(rad);
        double dy = horizontal ? Math.sin(rad) : Math.cos(rad);
        this.dirX = dx;
        this.dirY = dy;
        this.angleRad = Math.atan2(dy, dx);
        this.trackCross = 0;

        int marginX = Math.min(28, guiWidth / 6);
        int marginY = Math.min(24, guiHeight / 6);
        int availW = Math.max(24, guiWidth - 2 * marginX);
        int availH = Math.max(24, guiHeight - 2 * marginY);
        double maxFitX = Math.abs(dx) > 1e-4 ? availW / Math.abs(dx) : Double.POSITIVE_INFINITY;
        double maxFitY = Math.abs(dy) > 1e-4 ? availH / Math.abs(dy) : Double.POSITIVE_INFINITY;
        int maxFitTravel = Math.max(16, (int) Math.floor(Math.min(maxFitX, maxFitY)));

        int preferredTravel = handle.dragSpec().travel();
        double smallestPosGap = smallestPositionGap(handle);
        if (Double.isFinite(smallestPosGap) && smallestPosGap > 1e-5) {
            double horizNeed = Math.abs(dx) > 1e-3 ? (Math.min(maxLabelWidth, 28) + 4.0) / Math.abs(dx) : Double.POSITIVE_INFINITY;
            double vertNeed = Math.abs(dy) > 1e-3 ? (mc.font.lineHeight + 3.0) / Math.abs(dy) : Double.POSITIVE_INFINITY;
            double perNotchNeed = Math.min(horizNeed, vertNeed);
            if (Double.isFinite(perNotchNeed)) {
                int labelDrivenTravel = (int) Math.ceil(perNotchNeed / smallestPosGap);
                preferredTravel = Math.max(preferredTravel, Math.min(labelDrivenTravel, 280));
            }
        }
        int travel = Math.clamp(preferredTravel, 16, maxFitTravel);

        this.track = new SliderTrack(handle, 0, travel);
        session.reanchorTrack(this.track);
        int notch = session.currentNotch();

        double anchorX = originalX * guiWidth;
        double anchorY = originalY * guiHeight;
        double initCoord = track.coordinate(notch);
        double rawOx = anchorX - initCoord * dx;
        double rawOy = anchorY - initCoord * dy;
        double endDx = travel * dx;
        double endDy = travel * dy;

        double minOx = marginX - Math.min(0.0, endDx);
        double maxOx = (guiWidth - marginX) - Math.max(0.0, endDx);
        double minOy = marginY - Math.min(0.0, endDy);
        double maxOy = (guiHeight - marginY) - Math.max(0.0, endDy);
        this.originX = minOx <= maxOx ? Math.clamp(rawOx, minOx, maxOx) : (minOx + maxOx) * 0.5;
        this.originY = minOy <= maxOy ? Math.clamp(rawOy, minOy, maxOy) : (minOy + maxOy) * 0.5;

        double midX = this.originX + 0.5 * endDx;
        double midY = this.originY + 0.5 * endDy;
        double candPx = -dy;
        double candPy = dx;
        double needLabelRoom = 12.0 + Math.abs(candPx) * maxLabelWidth + Math.abs(candPy) * (mc.font.lineHeight + 4.0);
        double spacePos = distanceToScreenEdge(midX, midY, candPx, candPy, guiWidth, guiHeight);
        double spaceNeg = distanceToScreenEdge(midX, midY, -candPx, -candPy, guiWidth, guiHeight);
        if (spacePos < needLabelRoom && spaceNeg > spacePos) {
            this.perpX = -candPx;
            this.perpY = -candPy;
        } else {
            this.perpX = candPx;
            this.perpY = candPy;
        }

        this.labelScale = rotatedLabelScale(mc.font, track, labels, dx, dy, perpX, perpY, midX, midY, guiWidth, guiHeight);

        SurfaceControlCaption.Box measured = SurfaceControlCaption.at(
                mc.font, handle, guiWidth, guiHeight, (int) Math.round(midX), (int) Math.round(midY), 4);
        double capHalfPerp = Math.abs(perpX) * (measured.width() * 0.5) + Math.abs(perpY) * (measured.height() * 0.5);
        double capOffset = 15.0 + capHalfPerp;
        double capCx = midX - perpX * capOffset;
        double capCy = midY - perpY * capOffset;
        int capX = Math.clamp((int) Math.round(capCx - measured.width() * 0.5), 4, Math.max(4, guiWidth - measured.width() - 4));
        int capY = Math.clamp((int) Math.round(capCy - measured.height() * 0.5), 4, Math.max(4, guiHeight - measured.height() - 4));
        this.caption = new SurfaceControlCaption.Box(capX, capY, measured.width(), measured.height());

        if (mc.mouseHandler.isMouseGrabbed()) {
            mc.mouseHandler.releaseMouse();
        }
        double startCursorX = this.originX + initCoord * dx;
        double startCursorY = this.originY + initCoord * dy;
        GLFW.glfwSetCursorPos(window.getWindow(),
                startCursorX * window.getScreenWidth() / Math.max(1, guiWidth),
                startCursorY * window.getScreenHeight() / Math.max(1, guiHeight));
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
        if (!rotated) {
            return track.axis() == BlockControl.Handle.DragAxis.HORIZONTAL
                    ? mouseX[0] * guiWidth / Math.max(1, window.getScreenWidth())
                    : mouseY[0] * guiHeight / Math.max(1, window.getScreenHeight());
        }
        double gx = mouseX[0] * guiWidth / Math.max(1, window.getScreenWidth());
        double gy = mouseY[0] * guiHeight / Math.max(1, window.getScreenHeight());
        return (gx - originX) * dirX + (gy - originY) * dirY;
    }

    void render(Minecraft mc, GuiGraphics graphics) {
        var level = mc.level;
        long now = level == null ? 0L : level.getGameTime();
        controller.updateDragAxis(sampleAxisGuiCoordinate(mc.getWindow()), now);
        int notch = session.currentNotch();
        if (!rotated) {
            renderAxisTrack(graphics, trackCross, track, notch);
            if (handle.showDetentLabels()) renderAxisLabels(mc.font, graphics, notch);
        } else {
            renderRotatedTrack(graphics, originX, originY, angleRad, track, notch);
            if (handle.showDetentLabels()) renderRotatedLabels(mc.font, graphics, notch);
        }
        if (handle.showTooltip()) {
            caption.render(mc.font, graphics,
                    SurfaceControlCaption.label(handle, SurfaceControlCaption.toComponent(handle.notchText(notch))));
        }
    }

    private static float axisLabelScale(Font font, SliderTrack track, List<NotchLabel> labels, int cross, int width) {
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

    private void renderAxisLabels(Font font, GuiGraphics graphics, int notch) {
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

    static void renderAxisTrack(GuiGraphics graphics, int cross, SliderTrack track, int notch) {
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

    private static double smallestPositionGap(BlockControl.Handle handle) {
        double[] pos = SliderTrack.interactiveNotches(handle).stream()
                .mapToDouble(handle::sliderPosition).sorted().toArray();
        double smallest = Double.POSITIVE_INFINITY;
        for (int i = 1; i < pos.length; i++) {
            double gap = pos[i] - pos[i - 1];
            if (gap > 1e-6) smallest = Math.min(smallest, gap);
        }
        return smallest;
    }

    private static double distanceToScreenEdge(double x, double y, double nx, double ny, int w, int h) {
        double tx = nx > 1e-5 ? (w - 4 - x) / nx : (nx < -1e-5 ? (4 - x) / nx : Double.POSITIVE_INFINITY);
        double ty = ny > 1e-5 ? (h - 4 - y) / ny : (ny < -1e-5 ? (4 - y) / ny : Double.POSITIVE_INFINITY);
        return Math.max(0.0, Math.min(tx, ty));
    }

    private static float rotatedLabelScale(Font font, SliderTrack track, List<NotchLabel> labels,
                                           double dirX, double dirY, double perpX, double perpY,
                                           double midX, double midY, int guiW, int guiH) {
        double[] coords = labels.stream().mapToDouble(l -> track.coordinate(l.value())).sorted().toArray();
        double smallestGap = Double.POSITIVE_INFINITY;
        for (int i = 1; i < coords.length; i++) {
            smallestGap = Math.min(smallestGap, coords[i] - coords[i - 1]);
        }
        int maxWidth = labels.stream().mapToInt(NotchLabel::width).max().orElse(0);
        double scale = 1.0;
        if (maxWidth > 0 && Math.abs(perpX) > 0.25) {
            double avail = Math.max(16.0, distanceToScreenEdge(midX, midY, perpX, perpY, guiW, guiH) - 12.0);
            scale = Math.min(scale, avail / maxWidth);
        }
        if (Double.isFinite(smallestGap) && smallestGap > 0.0) {
            double gapX = smallestGap * Math.abs(dirX);
            double gapY = smallestGap * Math.abs(dirY);
            double scaleX = maxWidth > 0 ? Math.max(0.01, gapX - 2.0) / (maxWidth + 2.0) : 1.0;
            double scaleY = Math.max(0.01, gapY - 1.5) / (font.lineHeight + 1.5);
            scale = Math.min(scale, Math.max(scaleX, scaleY));
        }
        return (float) Math.clamp(scale, 0.35, 1.0);
    }

    private void renderRotatedLabels(Font font, GuiGraphics graphics, int notch) {
        float height = font.lineHeight * labelScale;
        for (var label : labels) {
            double dist = track.coordinate(label.value());
            double px = originX + dist * dirX;
            double py = originY + dist * dirY;
            float textWidth = label.width() * labelScale;
            double boxHalfPerp = Math.abs(perpX) * (textWidth * 0.5) + Math.abs(perpY) * (height * 0.5);
            double offset = 10.0 + boxHalfPerp;
            double cx = px + perpX * offset;
            double cy = py + perpY * offset;
            float x = (float) Math.clamp(cx - textWidth * 0.5, 2.0, Math.max(2.0, guiWidth - textWidth - 2.0));
            float y = (float) Math.clamp(cy - height * 0.5, 2.0, Math.max(2.0, guiHeight - height - 2.0));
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

    static void renderRotatedTrack(GuiGraphics graphics, double originX, double originY, double angleRad,
                                   SliderTrack track, int notch) {
        var pose = graphics.pose();
        int thumb = (int) Math.round(track.coordinate(notch));
        pose.pushPose();
        pose.translate((float) originX, (float) originY, 0f);
        pose.mulPose(Axis.ZP.rotation((float) angleRad));
        graphics.blitSprite(TRACK, -4, -6, track.travel() + 8, 12);
        graphics.blitSprite(THUMB, thumb - 4, -6, 8, 12);
        for (int value : track.notches()) {
            int pt = (int) Math.round(track.coordinate(value));
            int color = value == notch ? 0xFFFFFFFF : 0xFF9A9A9A;
            graphics.fill(pt, -6, pt + 1, -3, color);
        }
        pose.popPose();
    }
}
