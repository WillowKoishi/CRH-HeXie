package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.itrains.ITrainsCategory;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsSnapshot;
import willow.train.hexie.itrains.ITrainsTemplateModel.EndFace25gData;
import willow.train.hexie.itrains.ITrainsTemplateModel.LacqueredBoardData;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsOverview3DStageAdapter;

/**
 * Always-available "当前车厢总体状态" (Carriage Overview) dashboard pane.
 * Summarizes train name, carriage identity, block count, length, conversion length (换长),
 * bogeys, and other editable carriage data; renders the live 3D Overview stage and live
 * route board (水牌) when present; and jumps directly to the corresponding editing pane
 * when clicking any editable metric.
 */
public final class OverviewPane implements ITrainsCategoryPane {
    private static final int CARD_H = 26;
    private static final int CARD_GAP_X = 4;
    private static final int CARD_GAP_Y = 4;
    private static final int SCROLL_STEP = 18;
    private static final int VIEWPORT_GAP = 4;

    private record StatCard(
            Component label,
            String value,
            @Nullable ITrainsCategory targetCategory,
            int targetCarriageIndex) {
        boolean clickable() {
            return targetCategory != null;
        }
    }

    private record BoardSource(LacqueredBoardData data, int carriageIndex, boolean borrowed) {}

    private record HitTarget(int x, int y, int w, int h, int carriageIndex, ITrainsCategory category, Component tooltip) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final ITrainsOverview3DStageAdapter stageAdapter = new ITrainsOverview3DStageAdapter();
    private final List<HitTarget> hitTargets = new ArrayList<>();
    private int lastTotalContentH = 0;
    private int lastListH = 0;

    public OverviewPane() {}

    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {
        // Pure custom-rendered Aqua inspector dashboard + live 3D Overview stage.
    }

    @Override
    public void clearRefs() {
        hitTargets.clear();
        stageAdapter.dismissPopup();
    }

    @Override
    public boolean hasActiveOverlay() {
        return stageAdapter.hasOpenPopup();
    }

    @Override
    public void onWindowMoved(int dx, int dy) {
        stageAdapter.onWindowMoved(dx, dy);
    }

    @Override
    public void onApplied() {
        stageAdapter.markDirty();
    }

    @Override
    public void onClose() {
        hitTargets.clear();
        stageAdapter.close();
    }

    @Override
    public void renderBg(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {
        hitTargets.clear();
        ITrainsDraftState draft = ctx.draft();
        int cx = ctx.contentX();
        int cy = ctx.contentY();
        int cw = ctx.contentW();
        int ch = ctx.contentH();
        Font font = ctx.font();
        boolean popupOpen = stageAdapter.hasOpenPopup();
        boolean hoverEnabled = !ctx.isColorPickerOpen() && !popupOpen;

        // 0. Live 3D Overview stage (running consist & static world carriages; expanded showcase above cards)
        boolean hasCarriageFlow = stageAdapter.ensureLoaded(ctx);
        int listY = cy;
        int listH = ch;
        if (hasCarriageFlow && ch >= 120) {
            int viewportH = Mth.clamp((ch * 64) / 100, 100, 156);
            stageAdapter.render(gui, ctx, cx, cy, cw, viewportH,
                    ctx.isColorPickerOpen() ? -1 : mouseX,
                    ctx.isColorPickerOpen() ? -1 : mouseY);
            listY = cy + viewportH + VIEWPORT_GAP;
            listH = Math.max(28, ch - viewportH - VIEWPORT_GAP);
        } else {
            stageAdapter.clearFrameState();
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
                        board.carriageIndex(), ITrainsCategory.LACQUERED_BOARD, tip));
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
                AquaTheme.drawText(gui, font, "\u203A", cardX + cardW - 9, cardY + 9,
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
    public void renderOverlay(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {
        if (ctx.isColorPickerOpen()) return;
        if (stageAdapter.hasOpenPopup()) {
            stageAdapter.renderOverlay(gui, ctx, mouseX, mouseY);
            return;
        }
        if (stageAdapter.isInsideViewport(mouseX, mouseY)) {
            stageAdapter.renderOverlay(gui, ctx, mouseX, mouseY);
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
    public boolean mouseClicked(ITrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        if (ctx.isColorPickerOpen()) return false;
        if (stageAdapter.mouseClicked(ctx, mouseX, mouseY, button)) {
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
    public boolean mouseDragged(ITrainsPaneContext ctx, double mouseX, double mouseY, int button,
            double dragX, double dragY) {
        return stageAdapter.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(ITrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        return stageAdapter.mouseReleased(ctx, button);
    }

    @Override
    public boolean keyPressed(ITrainsPaneContext ctx, int keyCode, int scanCode, int modifiers) {
        return stageAdapter.keyPressed(keyCode);
    }

    @Override
    public boolean mouseScrolled(ITrainsPaneContext ctx, double mouseX, double mouseY, double scrollY) {
        if (scrollY == 0.0) return false;
        if (stageAdapter.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        int visibleH = lastListH > 0 ? lastListH : ctx.contentH();
        int maxScroll = Math.max(0, lastTotalContentH - visibleH);
        if (maxScroll <= 0) return false;
        ITrainsDraftState draft = ctx.draft();
        int delta = scrollY > 0.0 ? -SCROLL_STEP : SCROLL_STEP;
        int next = Mth.clamp(draft.overviewScroll + delta, 0, maxScroll);
        if (next != draft.overviewScroll) {
            draft.overviewScroll = next;
        }
        return true;
    }

    private static @Nullable BoardSource findRouteBoard(ITrainsPaneContext ctx) {
        ITrainsDraftState active = ctx.draft();
        if (active.counts.lacqueredBoard() > 0) {
            return new BoardSource(active.lacqueredBoard, ctx.activeCarriageIndex(), false);
        }
        ITrainsDraftState[] all = ctx.allDrafts();
        for (int i = 0; i < all.length; i++) {
            if (all[i].counts.lacqueredBoard() > 0) {
                return new BoardSource(all[i].lacqueredBoard, i, true);
            }
        }
        return null;
    }

    private static List<StatCard> buildCards(ITrainsPaneContext ctx, @Nullable BoardSource board) {
        ITrainsDraftState draft = ctx.draft();
        ITrainsSnapshot.CarriageStructure struct = draft.structure;
        ITrainsSnapshot.TargetCounts counts = draft.counts;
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
            trainDisplay = Component.translatable(struct.usedSuperGlue()
                    ? "gui.hexie.itrains.overview.static_glue"
                    : "gui.hexie.itrains.overview.static_bfs").getString();
        }
        ITrainsCategory trainTarget = board != null ? ITrainsCategory.LACQUERED_BOARD : null;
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
                struct.scannedBlocks(), counts.totalEditableTargets()).getString();
        cards.add(new StatCard(
                Component.translatable("gui.hexie.itrains.overview.block_count"),
                blockVal, null, activeIdx));

        // 4. Physical length & dimensions (plus 25G endface totalLength if configured)
        boolean hasEndFace = counts.endFace25g() > 0;
        EndFace25gData ef = draft.endFace25g;
        String lengthVal;
        if (hasEndFace && !ef.totalLength().isBlank()) {
            lengthVal = struct.lengthBlocks() > 0
                    ? ef.totalLength() + " (" + struct.lengthBlocks() + "m)"
                    : ef.totalLength();
        } else if (struct.lengthBlocks() > 0) {
            lengthVal = struct.lengthBlocks() + " m (" + struct.lengthBlocks()
                    + "\u00D7" + struct.widthBlocks() + "\u00D7" + struct.heightBlocks() + ")";
        } else {
            lengthVal = "\u2014";
        }
        cards.add(new StatCard(
                Component.translatable("gui.hexie.itrains.overview.length"),
                lengthVal, hasEndFace ? ITrainsCategory.ENDFACE_25G : null, activeIdx));

        // 5. Conversion length (换长 = 全长 / 11m, or 25G endface configured value)
        String convVal;
        if (hasEndFace && !ef.conversionLength().isBlank()) {
            convVal = ef.conversionLength();
        } else if (struct.lengthBlocks() > 0) {
            convVal = ITrainsPresets.formatConversionLength(struct.lengthBlocks());
        } else {
            convVal = "\u2014";
        }
        cards.add(new StatCard(
                Component.translatable("gui.hexie.itrains.overview.conversion_length"),
                convVal, hasEndFace ? ITrainsCategory.ENDFACE_25G : null, activeIdx));

        // 6. Bogeys & floor height
        String bogeyVal = counts.bogey() > 0
                ? Component.translatable("gui.hexie.itrains.overview.bogey_val",
                        counts.bogey(), BogeyPane.formatFloorHeight(draft.bogey.floorHeight()).getString()).getString()
                : Component.translatable("gui.hexie.itrains.overview.none").getString();
        cards.add(new StatCard(
                Component.translatable("gui.hexie.itrains.cat.bogey"),
                bogeyVal, counts.bogey() > 0 ? ITrainsCategory.BOGEY : null, activeIdx));

        // 7. Quick-jump cards for additional present editable categories on this carriage
        if (counts.carriageNo() > 0) {
            String val = draft.carriageNo.message().isBlank() ? "\u2014" : draft.carriageNo.message();
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.carriage_no"),
                    val, ITrainsCategory.CARRIAGE_NO, activeIdx));
        }
        if (counts.electronicNumber() > 0) {
            String val = draft.electronicNumber.carriageNumber().isBlank() ? "\u2014" : draft.electronicNumber.carriageNumber();
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.electronic_number"),
                    val, ITrainsCategory.ELECTRONIC_NUMBER, activeIdx));
        }
        if (counts.trainSpeed() > 0) {
            String val = draft.trainSpeed.content().isBlank() ? "\u2014" : draft.trainSpeed.content();
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.train_speed"),
                    val, ITrainsCategory.TRAIN_SPEED, activeIdx));
        }
        if (counts.modernMarking() > 0) {
            String val = draft.modernMarking.type25zMode()
                    ? firstNonBlank(draft.modernMarking.typeAbbr() + draft.modernMarking.subType(), draft.modernMarking.typeChs())
                    : firstNonBlank(draft.modernMarking.legacyNumber(), draft.modernMarking.legacyChinese());
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.modern_marking"),
                    val.isEmpty() ? Component.translatable("gui.hexie.itrains.hits", counts.modernMarking()).getString() : val,
                    ITrainsCategory.MODERN_MARKING, activeIdx));
        }
        if (counts.headTotal() > 0) {
            String val = counts.crh2Head() > 0 && !draft.headNumber.crh2Number().isBlank()
                    ? draft.headNumber.crh2Number()
                    : (counts.ss7dHead() > 0 ? "SS7D-" + draft.headNumber.ss7dDigits() : "\u2014");
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.head_number"),
                    val, ITrainsCategory.HEAD_NUMBER, activeIdx));
        }
        if (hasEndFace) {
            String val = firstNonBlank(ef.depot(), ef.capacity());
            if (val.isEmpty()) {
                val = Component.translatable("gui.hexie.itrains.hits", counts.endFace25g()).getString();
            }
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.endface_25g"),
                    val, ITrainsCategory.ENDFACE_25G, activeIdx));
        }
        if (counts.panelText() > 0) {
            String val = draft.panelText.text().isBlank()
                    ? Component.translatable("gui.hexie.itrains.hits", counts.panelText()).getString()
                    : draft.panelText.text();
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.panel_text"),
                    val, ITrainsCategory.PANEL_TEXT, activeIdx));
        }
        if (counts.appearanceTotal() > 0) {
            cards.add(new StatCard(Component.translatable("gui.hexie.itrains.cat.appearance"),
                    Component.translatable("gui.hexie.itrains.hits", counts.appearanceTotal()).getString(),
                    ITrainsCategory.APPEARANCE, activeIdx));
        }
        if (draft.initial.hasExtraFacets() && counts.extraFacets() > 0) {
            String val = draft.categoryPreviewSummary(ITrainsCategory.EXTRA_FACETS);
            if (val.isEmpty()) {
                val = Component.translatable("gui.hexie.itrains.hits", counts.extraFacets()).getString();
            }
            cards.add(new StatCard(Component.translatable(ITrainsCategory.EXTRA_FACETS.langKey()),
                    val, ITrainsCategory.EXTRA_FACETS, activeIdx));
        }

        return cards;
    }

    private static String roleLabel(ITrainsSnapshot.CarriageRole role) {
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

    public static String categoryKey(ITrainsCategory category) {
        return category == null ? ITrainsCategory.OVERVIEW_LANG_KEY : category.langKey();
    }
}
