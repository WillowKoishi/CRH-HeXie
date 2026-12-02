package willow.train.hexie.ui.screens.itrains.consist;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.itrains.iTrainsCarriage;
import willow.train.hexie.core.itrains.iTrainsConsistAction;
import willow.train.hexie.core.itrains.iTrainsConsistResult;
import willow.train.hexie.core.itrains.iTrainsCouplerEnd;
import willow.train.hexie.ui.menu.iTrainsMenu;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;
import willow.train.hexie.ui.screens.itrains.aqua.AquaButton;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/**
 * Self-contained controller and renderer for the assembled-train consist strip:
 * carriage pills, scrolling, click-to-switch, drag-and-drop reordering,
 * real-time client coupler compatibility preview, tooltips, and server result handling.
 */
public final class iTrainsConsistBar {
    public static final int BAR_H = 22;
    private static final int PILL_W = 44;
    private static final int PILL_H = 16;
    private static final int PILL_GAP = 4;
    private static final int ARROW_W = 14;
    private static final int DRAG_THRESHOLD_PX = 4;
    private static final long DRAG_AUTOSCROLL_INTERVAL_MS = 180L;

    public interface Host {
        iTrainsMenu menu();
        iTrainsDraftState[] carriageStates();
        int activeCarriageIndex();
        int clickedCarriageIndex();
        void setActiveCarriageIndex(int index);
        void setClickedCarriageIndex(int index);
        int leftPos();
        int topPos();
        int imageWidth();
        int headerH();
        Font font();
        void flushActiveTab();
        void switchCarriage(int nextIndex);
        void requestRebuild();
        void showStatusFeedback(Component message, int color, long durationMs);
        void setScreenDragging(boolean dragging);
    }

    private final Host host;
    private int scroll = 0;

    // Drag-and-drop consist reorder state
    private int dragSourceIndex = -1;
    private int dragTargetIndex = -1;
    private boolean dragActive = false;
    private double dragStartX = 0.0;
    private double dragStartY = 0.0;
    private double dragMouseX = 0.0;
    private double dragMouseY = 0.0;
    private long lastDragAutoScrollMs = 0L;
    private @Nullable Component dragPreviewError = null;
    private boolean opInFlight = false;

    public iTrainsConsistBar(Host host) {
        this.host = host;
    }

    public boolean isDragActive() {
        return dragActive;
    }

    public boolean isOpInFlight() {
        return opInFlight;
    }

    public void setOpInFlight(boolean inFlight) {
        this.opInFlight = inFlight;
    }

    public @Nullable Component dragPreviewError() {
        return dragPreviewError;
    }

    public void cancelDrag() {
        this.dragSourceIndex = -1;
        this.dragTargetIndex = -1;
        this.dragActive = false;
        this.dragPreviewError = null;
    }

    public void onConsistResult(iTrainsConsistResult result) {
        this.opInFlight = false;
        cancelDrag();
        iTrainsDraftState[] states = host.carriageStates();
        if (result.success()) {
            if (result.action() == iTrainsConsistAction.REORDER
                    && result.fromIndex() >= 0 && result.fromIndex() < states.length
                    && result.toIndex() >= 0 && result.toIndex() < states.length
                    && result.fromIndex() != result.toIndex()) {
                host.flushActiveTab();
                int from = result.fromIndex();
                int to = result.toIndex();
                iTrainsDraftState moved = states[from];
                if (from < to) {
                    System.arraycopy(states, from + 1, states, from, to - from);
                } else {
                    System.arraycopy(states, to, states, to + 1, from - to);
                }
                states[to] = moved;

                int clicked = host.clickedCarriageIndex();
                if (clicked == from) {
                    host.setClickedCarriageIndex(to);
                } else if (from < to && clicked > from && clicked <= to) {
                    host.setClickedCarriageIndex(clicked - 1);
                } else if (from > to && clicked >= to && clicked < from) {
                    host.setClickedCarriageIndex(clicked + 1);
                }
                host.setActiveCarriageIndex(Mth.clamp(result.activeIndex(), 0, states.length - 1));
                ensureActiveCarriageVisible();
            } else if (result.action() == iTrainsConsistAction.FLIP_180
                    && result.fromIndex() >= 0 && result.fromIndex() < states.length) {
                states[result.fromIndex()].flippedLocally = !states[result.fromIndex()].flippedLocally;
            }
            applyUpdatedCouplerEnds(result);
            host.showStatusFeedback(result.message(), AquaTheme.AQUA_GREEN, 2500L);
        } else {
            applyUpdatedCouplerEnds(result);
            host.showStatusFeedback(result.message(), AquaTheme.AQUA_RED, 3500L);
        }
        host.requestRebuild();
    }

    private void applyUpdatedCouplerEnds(iTrainsConsistResult result) {
        iTrainsDraftState[] states = host.carriageStates();
        var pairs = result.updatedEnds();
        if (pairs.size() == states.length) {
            for (int i = 0; i < states.length; i++) {
                states[i].leftEnd = pairs.get(i).leftEnd();
                states[i].rightEnd = pairs.get(i).rightEnd();
            }
        }
    }

    private int stripLeft() {
        return host.leftPos() + 36;
    }

    private int stripWidth() {
        return Math.max(PILL_W, host.imageWidth() - 42);
    }

    private boolean needsScroll() {
        int count = host.carriageStates().length;
        int totalNeeded = count * PILL_W + Math.max(0, count - 1) * PILL_GAP;
        return totalNeeded > stripWidth();
    }

    private int visiblePills() {
        int available = stripWidth();
        if (needsScroll()) {
            available = Math.max(PILL_W, available - (ARROW_W + 2) * 2);
        }
        return Math.max(1, (available + PILL_GAP) / (PILL_W + PILL_GAP));
    }

    public void ensureActiveCarriageVisible() {
        int visible = visiblePills();
        int maxScroll = Math.max(0, host.carriageStates().length - visible);
        int active = host.activeCarriageIndex();
        if (active < scroll) {
            scroll = active;
        } else if (active >= scroll + visible) {
            scroll = active - visible + 1;
        }
        scroll = Mth.clamp(scroll, 0, maxScroll);
    }

    private int pillsStartX() {
        return stripLeft() + (needsScroll() ? ARROW_W + 2 : 0);
    }

    private int pillY() {
        return host.topPos() + host.headerH() + 3;
    }

    public void buildWidgets(Consumer<AbstractWidget> adder) {
        int barY = pillY();
        int sLeft = stripLeft();
        int sW = stripWidth();
        int count = host.carriageStates().length;
        boolean scrollable = needsScroll();
        int visible = visiblePills();
        int maxScroll = Math.max(0, count - visible);
        scroll = Mth.clamp(scroll, 0, maxScroll);

        if (scrollable) {
            AquaButton prevBtn = AquaButton.toolbar(sLeft, barY, ARROW_W, PILL_H,
                    Component.literal("<"), b -> {
                        if (scroll > 0) {
                            host.flushActiveTab();
                            scroll--;
                            host.requestRebuild();
                        }
                    });
            prevBtn.active = scroll > 0;
            adder.accept(prevBtn);

            AquaButton nextBtn = AquaButton.toolbar(sLeft + sW - ARROW_W, barY, ARROW_W, PILL_H,
                    Component.literal(">"), b -> {
                        if (scroll < maxScroll) {
                            host.flushActiveTab();
                            scroll++;
                            host.requestRebuild();
                        }
                    });
            nextBtn.active = scroll < maxScroll;
            adder.accept(nextBtn);
        }
    }

    public int hitTestPill(double mouseX, double mouseY) {
        int barY = pillY();
        if (mouseY < barY || mouseY >= barY + PILL_H) return -1;
        int startX = pillsStartX();
        int visible = visiblePills();
        int visibleEnd = Math.min(host.carriageStates().length, scroll + visible);
        for (int idx = scroll; idx < visibleEnd; idx++) {
            int pillX = startX + (idx - scroll) * (PILL_W + PILL_GAP);
            if (mouseX >= pillX && mouseX < pillX + PILL_W) {
                return idx;
            }
        }
        return -1;
    }

    private int computeDragTargetIndex(double mouseX) {
        int count = host.carriageStates().length;
        if (count <= 1) return 0;
        int stride = PILL_W + PILL_GAP;
        double rel = (mouseX - pillsStartX()) / (double) stride;
        int raw = scroll + (int) Math.floor(rel + 0.5);
        return Mth.clamp(raw, 0, count - 1);
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (scrollY == 0.0) return false;
        if (mouseX < host.leftPos() || mouseX >= host.leftPos() + host.imageWidth()
                || mouseY < host.topPos() + host.headerH()
                || mouseY >= host.topPos() + host.headerH() + BAR_H) {
            return false;
        }
        int maxTrainScroll = Math.max(0, host.carriageStates().length - visiblePills());
        if (maxTrainScroll <= 0) return false;
        int next = Mth.clamp(scroll + (scrollY > 0.0 ? -1 : 1), 0, maxTrainScroll);
        if (next != scroll) {
            host.flushActiveTab();
            scroll = next;
            host.requestRebuild();
        }
        return true;
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return false;
        int hit = hitTestPill(mouseX, mouseY);
        if (hit < 0) return false;
        dragSourceIndex = hit;
        dragTargetIndex = hit;
        dragActive = false;
        dragStartX = mouseX;
        dragStartY = mouseY;
        dragMouseX = mouseX;
        dragMouseY = mouseY;
        dragPreviewError = null;
        host.setScreenDragging(true);
        return true;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button) {
        if (button != 0 || dragSourceIndex < 0) return false;
        dragMouseX = mouseX;
        dragMouseY = mouseY;
        if (!dragActive && host.menu().supportsConsistEdit && host.carriageStates().length > 1 && !opInFlight) {
            double dx = mouseX - dragStartX;
            double dy = mouseY - dragStartY;
            if (dx * dx + dy * dy >= DRAG_THRESHOLD_PX * DRAG_THRESHOLD_PX) {
                dragActive = true;
            }
        }
        if (dragActive) {
            maybeAutoScrollDuringDrag(mouseX);
            int nextTarget = computeDragTargetIndex(mouseX);
            if (nextTarget != dragTargetIndex || dragPreviewError == null) {
                dragTargetIndex = nextTarget;
                dragPreviewError = dragTargetIndex == dragSourceIndex
                        ? null
                        : validateReorder(dragSourceIndex, dragTargetIndex);
            }
        }
        return true;
    }

    public boolean mouseReleased(int button) {
        if (button != 0 || dragSourceIndex < 0) return false;
        int source = dragSourceIndex;
        int target = dragTargetIndex;
        boolean wasDrag = dragActive;
        cancelDrag();
        host.setScreenDragging(false);
        if (!wasDrag) {
            host.switchCarriage(source);
        } else if (target >= 0 && target < host.carriageStates().length && target != source) {
            Component err = validateReorder(source, target);
            if (err != null) {
                host.showStatusFeedback(err, AquaTheme.AQUA_RED, 3000L);
            } else if (!opInFlight) {
                opInFlight = true;
                HexieBridges.sync().sendiTrainsConsistOp(
                        host.menu().containerId, iTrainsConsistAction.REORDER, source, target);
                host.requestRebuild();
            }
        }
        return true;
    }

    private void maybeAutoScrollDuringDrag(double mouseX) {
        if (!needsScroll()) return;
        long now = System.currentTimeMillis();
        if (now - lastDragAutoScrollMs < DRAG_AUTOSCROLL_INTERVAL_MS) return;
        int sLeft = stripLeft();
        int sRight = sLeft + stripWidth();
        int maxScroll = Math.max(0, host.carriageStates().length - visiblePills());
        if (mouseX < sLeft + ARROW_W + 10 && scroll > 0) {
            scroll--;
            lastDragAutoScrollMs = now;
        } else if (mouseX > sRight - ARROW_W - 10 && scroll < maxScroll) {
            scroll++;
            lastDragAutoScrollMs = now;
        }
    }

    public @Nullable Component validateFlip180(int carIdx) {
        iTrainsMenu menu = host.menu();
        iTrainsDraftState[] states = host.carriageStates();
        if (!menu.supportsConsistEdit || carIdx < 0 || carIdx >= states.length) {
            return Component.translatable("gui.hexie.itrains.consist_unsupported");
        }
        if (!menu.trainStopped) {
            return Component.translatable("gui.hexie.itrains.consist_err_moving");
        }
        iTrainsDraftState target = states[carIdx];
        iTrainsCouplerEnd flippedLeft = target.rightEnd;
        iTrainsCouplerEnd flippedRight = target.leftEnd;
        if (carIdx > 0) {
            iTrainsDraftState prev = states[carIdx - 1];
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(prev.rightEnd, flippedLeft),
                    carIdx, carIdx + 1, prev.rightEnd, flippedLeft);
            if (err != null) return err;
        } else if (menu.hasBoundaryBeforeFirst) {
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(menu.boundaryBeforeFirst, flippedLeft),
                    0, 1, menu.boundaryBeforeFirst, flippedLeft);
            if (err != null) return err;
        }
        if (carIdx + 1 < states.length) {
            iTrainsDraftState next = states[carIdx + 1];
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(flippedRight, next.leftEnd),
                    carIdx + 1, carIdx + 2, flippedRight, next.leftEnd);
            if (err != null) return err;
        } else if (menu.hasBoundaryAfterLast) {
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(flippedRight, menu.boundaryAfterLast),
                    states.length, states.length + 1, flippedRight, menu.boundaryAfterLast);
            if (err != null) return err;
        }
        return null;
    }

    public @Nullable Component validateReorder(int fromIdx, int toIdx) {
        iTrainsMenu menu = host.menu();
        iTrainsDraftState[] states = host.carriageStates();
        if (!menu.supportsConsistEdit || states.length < 2) {
            return Component.translatable("gui.hexie.itrains.consist_unsupported");
        }
        if (!menu.trainStopped) {
            return Component.translatable("gui.hexie.itrains.consist_err_moving");
        }
        if (fromIdx < 0 || fromIdx >= states.length
                || toIdx < 0 || toIdx >= states.length || fromIdx == toIdx) {
            return null;
        }
        List<iTrainsDraftState> simulated = new ArrayList<>(states.length);
        for (iTrainsDraftState s : states) simulated.add(s);
        iTrainsDraftState moved = simulated.remove(fromIdx);
        simulated.add(toIdx, moved);

        if (menu.hasBoundaryBeforeFirst) {
            iTrainsDraftState first = simulated.getFirst();
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(menu.boundaryBeforeFirst, first.leftEnd),
                    0, 1, menu.boundaryBeforeFirst, first.leftEnd);
            if (err != null) return err;
        }
        for (int i = 0; i < simulated.size() - 1; i++) {
            iTrainsDraftState left = simulated.get(i);
            iTrainsDraftState right = simulated.get(i + 1);
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(left.rightEnd, right.leftEnd),
                    i + 1, i + 2, left.rightEnd, right.leftEnd);
            if (err != null) return err;
        }
        if (menu.hasBoundaryAfterLast) {
            iTrainsDraftState last = simulated.getLast();
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(last.rightEnd, menu.boundaryAfterLast),
                    simulated.size(), simulated.size() + 1, last.rightEnd, menu.boundaryAfterLast);
            if (err != null) return err;
        }
        return null;
    }

    private static @Nullable Component formatMateFailure(
            @Nullable iTrainsCouplerEnd.MateFailure failure,
            int leftCarNo, int rightCarNo,
            iTrainsCouplerEnd leftEnd, iTrainsCouplerEnd rightEnd) {
        if (failure == null) return null;
        return switch (failure) {
            case MISSING_LEFT, MISSING_RIGHT ->
                    Component.translatable("gui.hexie.itrains.consist_err_missing_coupler", leftCarNo, rightCarNo);
            case NON_RIGID ->
                    Component.translatable("gui.hexie.itrains.consist_err_non_rigid", leftCarNo, rightCarNo);
            case NOT_READY ->
                    Component.translatable("gui.hexie.itrains.consist_err_not_ready", leftCarNo, rightCarNo);
            case DIRECT_ONLY_ADAPTER ->
                    Component.translatable("gui.hexie.itrains.consist_err_direct_only", leftCarNo, rightCarNo);
            case MODEL_MISMATCH ->
                    Component.translatable("gui.hexie.itrains.consist_err_mismatch",
                            leftCarNo, rightCarNo, leftEnd.effectiveModel(), rightEnd.effectiveModel());
        };
    }

    public void renderBg(GuiGraphics gui, int mouseX, int mouseY) {
        renderScrollbarBg(gui);
        renderPills(gui, mouseX, mouseY);
    }

    public void renderOverlay(GuiGraphics gui, int mouseX, int mouseY) {
        iTrainsDraftState[] states = host.carriageStates();
        if (dragActive && dragSourceIndex >= 0 && dragSourceIndex < states.length) {
            renderDragOverlay(gui, mouseX, mouseY);
        } else {
            int hovered = hitTestPill(mouseX, mouseY);
            if (hovered >= 0 && hovered < states.length) {
                gui.renderTooltip(host.font(), host.font().split(buildCarriageTooltip(hovered), 220), mouseX, mouseY);
            }
        }
    }

    private void renderScrollbarBg(GuiGraphics gui) {
        int visible = visiblePills();
        int count = host.carriageStates().length;
        int maxScroll = Math.max(0, count - visible);
        if (maxScroll <= 0) return;
        int trackLeft = stripLeft() + ARROW_W + 2;
        int trackWidth = Math.max(24, stripWidth() - (ARROW_W + 2) * 2);
        int trackY = host.topPos() + host.headerH() + BAR_H - 3;
        AquaTheme.drawHorizontalScrollbar(gui, trackLeft, trackY, trackWidth, scroll, maxScroll, visible, count);
    }

    private void renderPills(GuiGraphics gui, int mouseX, int mouseY) {
        iTrainsDraftState[] states = host.carriageStates();
        int startX = pillsStartX();
        int barY = pillY();
        int visible = visiblePills();
        int visibleEnd = Math.min(states.length, scroll + visible);
        int hovered = dragActive ? -1 : hitTestPill(mouseX, mouseY);
        boolean draggable = host.menu().supportsConsistEdit && states.length > 1;

        for (int idx = scroll; idx < visibleEnd; idx++) {
            int pillX = startX + (idx - scroll) * (PILL_W + PILL_GAP);
            if (idx + 1 < visibleEnd) {
                int linkX = pillX + PILL_W;
                int linkY = barY + PILL_H / 2 - 1;
                gui.fill(linkX, linkY, linkX + PILL_GAP, linkY + 2, 0xFF7B8797);
                gui.fill(linkX, linkY, linkX + PILL_GAP, linkY + 1, 0xAAFFFFFF);
            }
            boolean isDraggedOrigin = dragActive && idx == dragSourceIndex;
            boolean isActive = idx == host.activeCarriageIndex();
            boolean isHovered = idx == hovered;
            drawPill(gui, idx, states[idx], pillX, barY, isActive, isHovered, isDraggedOrigin, draggable);
        }

        if (dragActive && dragSourceIndex >= 0 && dragTargetIndex >= 0 && dragTargetIndex != dragSourceIndex) {
            int insertSlot = dragTargetIndex > dragSourceIndex ? dragTargetIndex + 1 : dragTargetIndex;
            int relSlot = insertSlot - scroll;
            if (relSlot >= 0 && relSlot <= visible) {
                int lineX = startX + relSlot * (PILL_W + PILL_GAP) - (PILL_GAP / 2) - 1;
                int indicatorCol = dragPreviewError == null ? 0xFF1EA84F : 0xFFE03131;
                gui.fill(lineX, barY - 2, lineX + 2, barY + PILL_H + 2, indicatorCol);
                gui.fill(lineX - 2, barY - 2, lineX + 4, barY - 1, indicatorCol);
                gui.fill(lineX - 2, barY + PILL_H + 1, lineX + 4, barY + PILL_H + 2, indicatorCol);
            }
        }
    }

    private void drawPill(
            GuiGraphics gui, int idx, iTrainsDraftState state,
            int pillX, int barY,
            boolean isActive, boolean isHovered, boolean isDraggedOrigin, boolean draggable) {
        if (isDraggedOrigin) {
            gui.fill(pillX + 1, barY + 1, pillX + PILL_W - 1, barY + PILL_H - 1, 0x558AA4C8);
            gui.renderOutline(pillX, barY, PILL_W, PILL_H, 0xAA5A79A4);
            return;
        }
        int pillState = isActive ? 2 : (isHovered ? 1 : 0);
        AquaTheme.drawCompactPill(gui, pillX, barY, PILL_W, PILL_H, pillState);

        boolean faceRight = idx == host.carriageStates().length - 1 && idx > 0;
        if (state.flippedLocally) {
            faceRight = !faceRight;
        }
        if (state.role == iTrainsCarriage.Role.LOCOMOTIVE) {
            drawLocomotiveBadge(gui, faceRight ? pillX + PILL_W - 8 : pillX + 4, barY + 5);
        } else if (state.role == iTrainsCarriage.Role.HEAD) {
            drawHeadBadge(gui, faceRight ? pillX + PILL_W - 8 : pillX + 4, barY + 5, faceRight, isActive);
        } else if (draggable) {
            int gx = pillX + 4;
            int dotCol = isActive ? 0xBBFFFFFF : 0x8864748B;
            gui.fill(gx, barY + 4, gx + 1, barY + 5, dotCol);
            gui.fill(gx, barY + 7, gx + 1, barY + 8, dotCol);
            gui.fill(gx, barY + 10, gx + 1, barY + 11, dotCol);
        }

        Font font = host.font();
        Component label = Component.translatable("gui.hexie.itrains.car_tab", idx + 1);
        int textW = AquaTheme.textWidth(font, label);
        int textX = pillX + (PILL_W - textW) / 2 + (state.role != iTrainsCarriage.Role.COACH && !faceRight ? 2 : 0);
        if (isActive) {
            AquaTheme.drawText(gui, font, label, textX, barY + 2.5f, 0x550B2A5A);
            AquaTheme.drawText(gui, font, label, textX, barY + 3.5f, 0xFFFFFFFF);
        } else {
            AquaTheme.drawText(gui, font, label, textX, barY + 4.5f, 0x88FFFFFF);
            AquaTheme.drawText(gui, font, label, textX, barY + 3.5f, AquaTheme.TEXT_PRIMARY);
        }

        if (idx == host.clickedCarriageIndex()) {
            gui.fill(pillX + PILL_W - 7, barY + 2, pillX + PILL_W - 4, barY + 5, 0xFF22B854);
        }
        if (state.isDirty()) {
            gui.fill(pillX + 3, barY + 2, pillX + 6, barY + 5, 0xFFE6991A);
        }
    }

    private void renderDragOverlay(GuiGraphics gui, int mouseX, int mouseY) {
        Font font = host.font();
        int gx = Mth.clamp(mouseX - PILL_W / 2, host.leftPos() + 4, host.leftPos() + host.imageWidth() - PILL_W - 4);
        int gy = Mth.clamp(mouseY - PILL_H / 2, host.topPos() + host.headerH() - 2, host.topPos() + host.headerH() + BAR_H + 6);
        boolean legal = dragPreviewError == null;
        int ring = dragTargetIndex == dragSourceIndex ? AquaTheme.AQUA_BLUE : (legal ? 0xFF1EA84F : 0xFFE03131);
        gui.pose().pushPose();
        gui.pose().translate(0, 0, 250);
        gui.fill(gx + 2, gy + 2, gx + PILL_W + 2, gy + PILL_H + 2, 0x44000000);
        AquaTheme.drawCompactPill(gui, gx, gy, PILL_W, PILL_H, 2);
        gui.renderOutline(gx - 1, gy - 1, PILL_W + 2, PILL_H + 2, ring);
        Component label = Component.translatable("gui.hexie.itrains.car_tab", dragSourceIndex + 1);
        AquaTheme.drawText(gui, font, label, gx + (PILL_W - AquaTheme.textWidth(font, label)) / 2f, gy + 3.5f, 0xFFFFFFFF);
        if (dragPreviewError != null) {
            var lines = font.split(dragPreviewError, 240);
            int maxLineW = 0;
            for (var line : lines) {
                maxLineW = Math.max(maxLineW, font.width(line));
            }
            int msgW = Math.min(250, maxLineW + 12);
            int msgH = lines.size() * 10 + 6;
            int mx = Mth.clamp(mouseX - msgW / 2, host.leftPos() + 4, host.leftPos() + host.imageWidth() - msgW - 4);
            int my = gy + PILL_H + 5;
            gui.fill(mx + 1, my + 1, mx + msgW + 2, my + msgH + 2, 0x33000000);
            gui.fill(mx, my, mx + msgW, my + msgH, 0xF8FFF5F5);
            gui.renderOutline(mx, my, msgW, msgH, AquaTheme.AQUA_RED);
            for (int i = 0; i < lines.size(); i++) {
                gui.drawString(font, lines.get(i), mx + 6, my + 3 + i * 10, 0xFF9E1C22, false);
            }
        }
        gui.pose().popPose();
    }

    private Component buildCarriageTooltip(int carIdx) {
        iTrainsDraftState state = host.carriageStates()[carIdx];
        var tip = Component.translatable("gui.hexie.itrains.car_tooltip_title", carIdx + 1);
        if (state.role == iTrainsCarriage.Role.LOCOMOTIVE) {
            tip = tip.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.itrains.role.locomotive"));
        } else if (state.role == iTrainsCarriage.Role.HEAD) {
            tip = tip.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.itrains.role.head"));
        }
        if (carIdx == host.clickedCarriageIndex()) {
            tip = tip.append(Component.literal(" "))
                    .append(Component.translatable("gui.hexie.itrains.car_tooltip_clicked"));
        }
        String extraId = state.summarizeIdentity();
        if (!extraId.isEmpty()) {
            tip = tip.append(Component.literal("\n" + extraId));
        }
        tip = tip.append(Component.literal("\n"))
                .append(Component.translatable("gui.hexie.itrains.car_tooltip_stats",
                        state.summary.scannedBlocks(), state.summary.totalEditableTargets()));
        if (state.isDirty()) {
            tip = tip.append(Component.literal("\n"))
                    .append(Component.translatable("gui.hexie.itrains.car_tooltip_dirty"));
        }
        if (host.menu().supportsConsistEdit && host.carriageStates().length > 1) {
            tip = tip.append(Component.literal("\n"))
                    .append(Component.translatable(host.menu().trainStopped
                            ? "gui.hexie.itrains.drag_hint"
                            : "gui.hexie.itrains.drag_hint_moving"));
        }
        return tip;
    }

    private static void drawLocomotiveBadge(GuiGraphics gui, int x, int y) {
        gui.fill(x, y, x + 4, y + 5, 0xFFE39E25);
        gui.fill(x + 1, y + 1, x + 3, y + 2, 0xFF1C2C42);
        gui.fill(x, y + 3, x + 1, y + 4, 0xFFFFF5C2);
        gui.fill(x + 3, y + 3, x + 4, y + 4, 0xFFFFF5C2);
    }

    private static void drawHeadBadge(GuiGraphics gui, int x, int y, boolean faceRight, boolean onBlueBg) {
        int col = onBlueBg ? 0xFFEAF7FF : 0xFF1F74DB;
        int tip = onBlueBg ? 0xFFFFFFFF : 0xFF6BBFFF;
        if (faceRight) {
            gui.fill(x, y, x + 2, y + 5, col);
            gui.fill(x + 2, y + 1, x + 3, y + 4, col);
            gui.fill(x + 3, y + 2, x + 4, y + 3, tip);
        } else {
            gui.fill(x + 2, y, x + 4, y + 5, col);
            gui.fill(x + 1, y + 1, x + 2, y + 4, col);
            gui.fill(x, y + 2, x + 1, y + 3, tip);
        }
    }
}
