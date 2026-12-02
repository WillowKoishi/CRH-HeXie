package willow.train.hexie.ui.screens.itrains.pane;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.core.itrains.iTrainsCarriage;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.iTrainsSummary;
import willow.train.hexie.core.itrains.data.EndFace25gData;
import willow.train.hexie.core.itrains.data.LacqueredBoardData;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;
import willow.train.hexie.ui.screens.itrains.carriageflow.iTrainsCarriageFlowViewport;

/**
 * Always-available "当前车厢总体状态" (Carriage Overview) dashboard pane.
 * Summarizes train name, carriage identity, block count, length, conversion length (换长),
 * bogeys, and other editable carriage data; renders the live route board (水牌) when present;
 * and jumps directly to the corresponding editing pane when clicking any editable metric.
 */
public final class OverviewPane implements iTrainsCategoryPane {
    private static final int CARD_H = 26;
    private static final int CARD_GAP_X = 4;
    private static final int CARD_GAP_Y = 4;
    private static final int SCROLL_STEP = 18;
    private static final int VIEWPORT_GAP = 4;

    private record StatCard(
            Component label,
            String value,
            @Nullable iTrainsCategory targetCategory,
            int targetCarriageIndex) {
        boolean clickable() {
            return targetCategory != null;
        }
    }

    private record BoardSource(LacqueredBoardData data, int carriageIndex, boolean borrowed) {}

    private record HitTarget(int x, int y, int w, int h, int carriageIndex, iTrainsCategory category, Component tooltip) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final iTrainsCarriageFlowViewport carriageFlowViewport = new iTrainsCarriageFlowViewport();
    private final List<HitTarget> hitTargets = new ArrayList<>();
    private int lastTotalContentH = 0;
    private int lastListH = 0;

    @Override
    public void build(iTrainsPaneContext ctx, int x, int y, int w) {
        // Pure custom-rendered Aqua inspector dashboard + optional 3D CarriageFlow showcase.
    }

    @Override
    public void clearRefs() {
        hitTargets.clear();
        carriageFlowViewport.dismissPopup();
    }

    @Override
    public boolean hasActiveOverlay() {
        return carriageFlowViewport.hasOpenPopup();
    }

    @Override
    public void onWindowMoved(int dx, int dy) {
        carriageFlowViewport.onWindowMoved(dx, dy);
    }

    @Override
    public void onApplied() {
        carriageFlowViewport.markDirty();
    }

    @Override
    public void onClose() {
        hitTargets.clear();
        carriageFlowViewport.close();
    }

    @Override
    public void renderBg(GuiGraphics gui, iTrainsPaneContext ctx, int mouseX, int mouseY) {
        hitTargets.clear();
        iTrainsDraftState draft = ctx.draft();
        int cx = ctx.contentX();
        int cy = ctx.contentY();
        int cw = ctx.contentW();
        int ch = ctx.contentH();
        Font font = ctx.font();
        boolean popupOpen = carriageFlowViewport.hasOpenPopup();
        boolean hoverEnabled = !ctx.isColorPickerOpen() && !popupOpen;

        // 0. Live 3D CarriageFlow viewport (assembled dynamic carriages only; expanded showcase above cards)
        boolean hasCarriageFlow = carriageFlowViewport.ensureLoaded(ctx);
        int listY = cy;
        int listH = ch;
        if (hasCarriageFlow && ch >= 120) {
            int viewportH = Mth.clamp((ch * 64) / 100, 100, 156);
            carriageFlowViewport.render(gui, ctx, cx, cy, cw, viewportH,
                    ctx.isColorPickerOpen() ? -1 : mouseX,
                    ctx.isColorPickerOpen() ? -1 : mouseY);
            listY = cy + viewportH + VIEWPORT_GAP;
            listH = Math.max(28, ch - viewportH - VIEWPORT_GAP);
        } else {
            carriageFlowViewport.clearFrameState();
        }
        this.lastListH = listH;

        BoardSource board = findRouteBoard(ctx);
        List<StatCard> cards = buildCards(ctx, board);

        int boardH = board != null ? ((ctx.isCompact() || hasCarriageFlow) ? 30 : 38) : 0;
        int boardBlockH = board != null ? (boardH + 5) : 0;
        int rows = (cards.size() + 1) / 2;
        int cardsH = rows * CARD_H + Math.max(0, rows - 1) * CARD_GAP_Y;
        int emptyHintH = draft.visibleCategories.isEmpty() ? 18 : 0;
        int totalH = boardBlockH + cardsH + (emptyHintH > 0 ? emptyHintH + 4 : 0);
        this.lastTotalContentH = totalH;

        int maxScroll = Math.max(0, totalH - listH);
        draft.overviewScroll = Mth.clamp(draft.overviewScroll, 0, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int innerW = cw - (hasScrollbar ? 8 : 0);
        int scrollY = draft.overviewScroll;

        gui.enableScissor(cx - 1, listY - 1, cx + innerW + 1, listY + listH + 1);
        int cursorY = listY - scrollY;

        // 1. Live Route Board (水牌) preview card if present on current carriage or train
        if (board != null) {
            boolean hovered = hoverEnabled
                    && mouseX >= cx && mouseX < cx + innerW
                    && mouseY >= Math.max(listY, cursorY) && mouseY < Math.min(listY + listH, cursorY + boardH);
            LacqueredBoardData lb = board.data();
            CarriageSignPreviews.renderLacqueredBoardPreview(
                    gui, font, cx, cursorY, innerW, boardH,
                    lb.leftChs(), lb.rightChs(), lb.leftPinyin(), lb.rightPinyin(),
                    lb.trainType(), lb.trainNo(), lb.beltColor(), lb.textColor(), lb.pinyinColor());

            if (hovered) {
                gui.renderOutline(cx, cursorY, innerW, boardH, AquaTheme.AQUA_BLUE);
                gui.renderOutline(cx + 1, cursorY + 1, innerW - 2, boardH - 2, 0x8858B9FF);
            }
            if (board.borrowed()) {
                Component tag = Component.translatable("gui.hexie.itrains.overview.board_from_car", board.carriageIndex() + 1);
                int tagW = AquaTheme.textWidth(font, tag) + 6;
                int tx = cx + innerW - tagW - 3;
                int ty = cursorY + 2;
                gui.fill(tx, ty, tx + tagW, ty + 10, 0xCC1E3A5F);
                AquaTheme.drawText(gui, font, tag, tx + 3, ty + 1, 0xFFFFFFFF);
            }
            int clipTop = Math.max(listY, cursorY);
            int clipBot = Math.min(listY + listH, cursorY + boardH);
            if (clipBot > clipTop) {
                Component tip = board.borrowed()
                        ? Component.translatable("gui.hexie.itrains.overview.jump_board_car", board.carriageIndex() + 1)
                        : Component.translatable("gui.hexie.itrains.overview.jump_hint",
                                Component.translatable("gui.hexie.itrains.cat.lacquered_board"));
                hitTargets.add(new HitTarget(cx, clipTop, innerW, clipBot - clipTop,
                        board.carriageIndex(), iTrainsCategory.LACQUERED_BOARD, tip));
            }
            cursorY += boardBlockH;
        }

        // 2. Two-column Aqua inspector metric grid
        int colW = (innerW - CARD_GAP_X) / 2;
        for (int i = 0; i < cards.size(); i++) {
            StatCard card = cards.get(i);
            int col = i % 2;
            int row = i / 2;
            int cardX = cx + col * (colW + CARD_GAP_X);
            int cardY = cursorY + row * (CARD_H + CARD_GAP_Y);
            int cardW = (col == 1) ? (innerW - colW - CARD_GAP_X) : colW;

            if (cardY + CARD_H < listY || cardY > listY + listH) continue;

            int clipTop = Math.max(listY, cardY);
            int clipBot = Math.min(listY + listH, cardY + CARD_H);
            boolean hovered = hoverEnabled && card.clickable()
                    && mouseX >= cardX && mouseX < cardX + cardW
                    && mouseY >= clipTop && mouseY < clipBot;

            // Subtle Aqua inspector card
            gui.fill(cardX + 1, cardY + 1, cardX + cardW + 1, cardY + CARD_H + 1, 0x1A000000);
            int fillTop = hovered ? 0xFFEEF6FF : 0xFFFAFCFF;
            int fillBot = hovered ? 0xFFE1EEFF : 0xFFF1F5FA;
            gui.fillGradient(cardX, cardY, cardX + cardW, cardY + CARD_H, fillTop, fillBot);
            gui.renderOutline(cardX, cardY, cardW, CARD_H, hovered ? AquaTheme.AQUA_BLUE : 0xFFBAC4D2);

            if (card.clickable()) {
                gui.fill(cardX + 1, cardY + 1, cardX + 3, cardY + CARD_H - 1,
                        hovered ? AquaTheme.AQUA_BLUE : 0xFF6BA6E8);
            } else {
                gui.fill(cardX + 1, cardY + 1, cardX + 3, cardY + CARD_H - 1, 0xFFB8C2D0);
            }

            // Label line
            int textX = cardX + 6;
            int maxTextW = Math.max(16, cardW - (card.clickable() ? 16 : 10));
            String lblStr = AquaTheme.trimText(font, card.label().getString(), maxTextW);
            AquaTheme.drawText(gui, font, lblStr, textX, cardY + 3, AquaTheme.TEXT_SECONDARY);

            // Value line
            String valStr = AquaTheme.trimText(font, card.value(), maxTextW);
            int valColor = card.clickable()
                    ? (hovered ? AquaTheme.AQUA_BLUE : AquaTheme.TEXT_HEADER_NAVY)
                    : AquaTheme.TEXT_PRIMARY;
            AquaTheme.drawText(gui, font, valStr, textX, cardY + 14, valColor);

            // Right chevron affordance for jumpable cards
            if (card.clickable()) {
                AquaTheme.drawText(gui, font, "›", cardX + cardW - 9, cardY + 9,
                        hovered ? AquaTheme.AQUA_BLUE : 0xFF7C95B4);
                if (clipBot > clipTop) {
                    Component tip = Component.translatable("gui.hexie.itrains.overview.jump_hint",
                            Component.translatable(categoryKey(card.targetCategory())));
                    hitTargets.add(new HitTarget(cardX, clipTop, cardW, clipBot - clipTop,
                            card.targetCarriageIndex(), card.targetCategory(), tip));
                }
            }
        }

        // 3. Gentle hint when the carriage currently has zero editable sign/variant targets
        if (emptyHintH > 0) {
            int hintY = cursorY + cardsH + 5;
            gui.fill(cx, hintY, cx + innerW, hintY + 16, 0xFFFFF8E6);
            gui.renderOutline(cx, hintY, innerW, 16, 0xFFD8BE7A);
            String hint = AquaTheme.trimText(font,
                    Component.translatable("gui.hexie.itrains.no_targets").getString(), innerW - 8);
            AquaTheme.drawText(gui, font, hint, cx + 4, hintY + 4, 0xFF8A5A14);
        }

        gui.disableScissor();

        if (hasScrollbar) {
            AquaTheme.drawVerticalScrollbar(
                    gui, cx + cw - 6, listY, listH,
                    scrollY, maxScroll, listH, totalH);
        }
    }

    @Override
    public void renderOverlay(GuiGraphics gui, iTrainsPaneContext ctx, int mouseX, int mouseY) {
        if (ctx.isColorPickerOpen()) return;
        if (carriageFlowViewport.hasOpenPopup()) {
            carriageFlowViewport.renderOverlay(gui, ctx, mouseX, mouseY);
            return;
        }
        if (carriageFlowViewport.isInsideViewport(mouseX, mouseY)) {
            carriageFlowViewport.renderOverlay(gui, ctx, mouseX, mouseY);
            return;
        }
        for (HitTarget target : hitTargets) {
            if (target.contains(mouseX, mouseY)) {
                gui.renderTooltip(ctx.font(), target.tooltip(), mouseX, mouseY);
                return;
            }
        }
    }

    @Override
    public boolean mouseClicked(iTrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        if (ctx.isColorPickerOpen()) return false;
        if (carriageFlowViewport.mouseClicked(ctx, mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0) return false;
        for (HitTarget target : hitTargets) {
            if (target.contains(mouseX, mouseY)) {
                ctx.jumpToCarriageCategory(target.carriageIndex(), target.category());
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(iTrainsPaneContext ctx, double mouseX, double mouseY, int button,
            double dragX, double dragY) {
        return carriageFlowViewport.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(iTrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        return carriageFlowViewport.mouseReleased(ctx, button);
    }

    @Override
    public boolean keyPressed(iTrainsPaneContext ctx, int keyCode, int scanCode, int modifiers) {
        return carriageFlowViewport.keyPressed(keyCode);
    }

    @Override
    public boolean mouseScrolled(iTrainsPaneContext ctx, double mouseX, double mouseY, double scrollY) {
        if (scrollY == 0.0) return false;
        if (carriageFlowViewport.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        int visibleH = lastListH > 0 ? lastListH : ctx.contentH();
        int maxScroll = Math.max(0, lastTotalContentH - visibleH);
        if (maxScroll <= 0) return false;
        iTrainsDraftState draft = ctx.draft();
        int delta = scrollY > 0.0 ? -SCROLL_STEP : SCROLL_STEP;
        int next = Mth.clamp(draft.overviewScroll + delta, 0, maxScroll);
        if (next != draft.overviewScroll) {
            draft.overviewScroll = next;
        }
        return true;
    }

    private static @Nullable BoardSource findRouteBoard(iTrainsPaneContext ctx) {
        iTrainsDraftState active = ctx.draft();
        if (active.summary.lacqueredBoardCount() > 0) {
            return new BoardSource(active.lacqueredBoard, ctx.activeCarriageIndex(), false);
        }
        iTrainsDraftState[] all = ctx.allDrafts();
        for (int i = 0; i < all.length; i++) {
            if (all[i].summary.lacqueredBoardCount() > 0) {
                return new BoardSource(all[i].lacqueredBoard, i, true);
            }
        }
        return null;
    }

    private static List<StatCard> buildCards(iTrainsPaneContext ctx, @Nullable BoardSource board) {
        iTrainsDraftState draft = ctx.draft();
        iTrainsSummary sum = draft.summary;
        int activeIdx = ctx.activeCarriageIndex();
        int totalCars = ctx.allDrafts().length;
        List<StatCard> cards = new ArrayList<>();

        // 1. Train name / mode
        String trainDisplay;
        if (ctx.isAssembledTrain()) {
            String tn = ctx.trainName();
            if (!tn.isEmpty()) {
                trainDisplay = totalCars > 1
                        ? Component.translatable("gui.hexie.itrains.overview.train_with_count", tn, totalCars).getString()
                        : tn;
            } else {
                trainDisplay = Component.translatable("gui.hexie.itrains.overview.unnamed_train", totalCars).getString();
            }
        } else {
            trainDisplay = Component.translatable(sum.usedSuperGlue()
                    ? "gui.hexie.itrains.overview.static_glue"
                    : "gui.hexie.itrains.overview.static_bfs").getString();
        }
        iTrainsCategory trainTarget = board != null ? iTrainsCategory.LACQUERED_BOARD : null;
        int trainTargetCar = board != null ? board.carriageIndex() : activeIdx;
        cards.add(new StatCard(
                Component.translatable("gui.hexie.itrains.overview.train_name"),
                trainDisplay, trainTarget, trainTargetCar));

        // 2. Current carriage name / identity
        String carName = draft.summarizeIdentity();
        if (carName.isEmpty()) {
            String roleStr = roleLabel(draft.role);
            carName = totalCars > 1
                    ? Component.translatable("gui.hexie.itrains.overview.car_index_role", activeIdx + 1, roleStr).getString()
                    : roleStr;
        }
        cards.add(new StatCard(
                Component.translatable("gui.hexie.itrains.overview.carriage_name"),
                carName, draft.primaryIdentityCategory(), activeIdx));

        // 3. Block count & editable target count
        String blockVal = Component.translatable("gui.hexie.itrains.overview.blocks_val",
                sum.scannedBlocks(), sum.totalEditableTargets()).getString();
        cards.add(new StatCard(
                Component.translatable("gui.hexie.itrains.overview.block_count"),
                blockVal, null, activeIdx));

        // 4. Physical length & dimensions (plus 25G endface totalLength if configured)
        boolean hasEndFace = sum.endFace25gCount() > 0;
        EndFace25gData ef = draft.endFace25g;
        String lengthVal;
        if (hasEndFace && !ef.totalLength().isBlank()) {
            lengthVal = sum.lengthBlocks() > 0
                    ? ef.totalLength() + " (" + sum.lengthBlocks() + "m)"
                    : ef.totalLength();
        } else if (sum.lengthBlocks() > 0) {
            lengthVal = sum.lengthBlocks() + " m (" + sum.lengthBlocks() + "×" + sum.widthBlocks() + "×" + sum.heightBlocks() + ")";
        } else {
            lengthVal = "—";
        }
        cards.add(new StatCard(
                Component.translatable("gui.hexie.itrains.overview.length"),
                lengthVal, hasEndFace ? iTrainsCategory.ENDFACE_25G : null, activeIdx));

        // 5. Conversion length (换长 = 全长 / 11m, or 25G endface configured value)
        String convVal;
        if (hasEndFace && !ef.conversionLength().isBlank()) {
            convVal = ef.conversionLength();
        } else if (sum.lengthBlocks() > 0) {
            convVal = iTrainsPresets.formatConversionLength(sum.lengthBlocks());
        } else {
            convVal = "—";
        }
        cards.add(new StatCard(
                Component.translatable("gui.hexie.itrains.overview.conversion_length"),
                convVal, hasEndFace ? iTrainsCategory.ENDFACE_25G : null, activeIdx));

        // 6. Bogeys & floor height
        String bogeyVal = sum.bogeyCount() > 0
                ? Component.translatable("gui.hexie.itrains.overview.bogey_val",
                        sum.bogeyCount(), BogeyPane.formatFloorHeight(draft.bogey.floorHeight()).getString()).getString()
                : Component.translatable("gui.hexie.itrains.overview.none").getString();
        cards.add(new StatCard(
                Component.translatable("gui.hexie.itrains.cat.bogey"),
                bogeyVal, sum.bogeyCount() > 0 ? iTrainsCategory.BOGEY : null, activeIdx));

        // 7. Quick-jump cards for additional present editable categories on this carriage
        if (sum.carriageNoCount() > 0) {
            String val = draft.carriageNo.message().isBlank() ? "—" : draft.carriageNo.message();
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.carriage_no"),
                    val, iTrainsCategory.CARRIAGE_NO, activeIdx));
        }
        if (sum.electronicNumberCount() > 0) {
            String val = draft.electronicNumber.carriageNumber().isBlank() ? "—" : draft.electronicNumber.carriageNumber();
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.electronic_number"),
                    val, iTrainsCategory.ELECTRONIC_NUMBER, activeIdx));
        }
        if (sum.trainSpeedCount() > 0) {
            String val = draft.trainSpeed.content().isBlank() ? "—" : draft.trainSpeed.content();
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.train_speed"),
                    val, iTrainsCategory.TRAIN_SPEED, activeIdx));
        }
        if (sum.modernMarkingCount() > 0) {
            String val = draft.modernMarking.type25zMode()
                    ? firstNonBlank(draft.modernMarking.typeAbbr() + draft.modernMarking.subType(), draft.modernMarking.typeChs())
                    : firstNonBlank(draft.modernMarking.legacyNumber(), draft.modernMarking.legacyChinese());
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.modern_marking"),
                    val.isEmpty() ? Component.translatable("gui.hexie.itrains.hits", sum.modernMarkingCount()).getString() : val,
                    iTrainsCategory.MODERN_MARKING, activeIdx));
        }
        if (sum.headTotal() > 0) {
            String val = sum.crh2HeadCount() > 0 && !draft.headNumber.crh2Number().isBlank()
                    ? draft.headNumber.crh2Number()
                    : (sum.ss7dHeadCount() > 0 ? "SS7D-" + draft.headNumber.ss7dDigits() : "—");
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.head_number"),
                    val, iTrainsCategory.HEAD_NUMBER, activeIdx));
        }
        if (hasEndFace) {
            String val = firstNonBlank(ef.depot(), ef.capacity());
            if (val.isEmpty()) {
                val = Component.translatable("gui.hexie.itrains.hits", sum.endFace25gCount()).getString();
            }
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.endface_25g"),
                    val, iTrainsCategory.ENDFACE_25G, activeIdx));
        }
        if (sum.panelTextSlotCount() > 0) {
            String val = draft.panelText.text().isBlank()
                    ? Component.translatable("gui.hexie.itrains.hits", sum.panelTextSlotCount()).getString()
                    : draft.panelText.text();
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.panel_text"),
                    val, iTrainsCategory.PANEL_TEXT, activeIdx));
        }
        if (sum.appearanceTotal() > 0) {
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.appearance"),
                    Component.translatable("gui.hexie.itrains.hits", sum.appearanceTotal()).getString(),
                    iTrainsCategory.APPEARANCE, activeIdx));
        }

        return cards;
    }

    private static String roleLabel(iTrainsCarriage.Role role) {
        return switch (role) {
            case LOCOMOTIVE -> Component.translatable("gui.hexie.itrains.role.locomotive").getString();
            case HEAD -> Component.translatable("gui.hexie.itrains.role.head").getString();
            case COACH -> Component.translatable("gui.hexie.itrains.overview.role_coach").getString();
        };
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        return "";
    }

    public static String categoryKey(iTrainsCategory category) {
        return switch (category) {
            case CARRIAGE_TYPE -> "gui.hexie.itrains.cat.carriage_type";
            case LACQUERED_BOARD -> "gui.hexie.itrains.cat.lacquered_board";
            case CARRIAGE_NO -> "gui.hexie.itrains.cat.carriage_no";
            case TRAIN_SPEED -> "gui.hexie.itrains.cat.train_speed";
            case MODERN_MARKING -> "gui.hexie.itrains.cat.modern_marking";
            case PANEL_TEXT -> "gui.hexie.itrains.cat.panel_text";
            case ELECTRONIC_NUMBER -> "gui.hexie.itrains.cat.electronic_number";
            case HEAD_NUMBER -> "gui.hexie.itrains.cat.head_number";
            case ENDFACE_25G -> "gui.hexie.itrains.cat.endface_25g";
            case APPEARANCE -> "gui.hexie.itrains.cat.appearance";
            case BOGEY -> "gui.hexie.itrains.cat.bogey";
        };
    }
}
