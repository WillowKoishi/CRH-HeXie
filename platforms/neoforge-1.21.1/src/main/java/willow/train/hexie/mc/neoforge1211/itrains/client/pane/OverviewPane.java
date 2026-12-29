package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.itrains.ITrainsCategory;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsTemplateModel.LacqueredBoardData;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsOverview3DStageAdapter;

import static willow.train.hexie.mc.neoforge1211.itrains.client.pane.OverviewLayout.CARD_H;

/** Carriage preview, route board and shortcuts to the active draft's editable values. */
public final class OverviewPane implements ITrainsCategoryPane {
    private static final int SCROLL_STEP = 18;
    private static final String PREFIX = "gui.hexie.itrains.overview.";
    private static final String MISSING = "\u2014";
    private static final List<ITrainsCategory> SHORTCUTS = List.of(
            ITrainsCategory.CARRIAGE_NO, ITrainsCategory.ELECTRONIC_NUMBER, ITrainsCategory.TRAIN_SPEED,
            ITrainsCategory.MODERN_MARKING, ITrainsCategory.HEAD_NUMBER, ITrainsCategory.ENDFACE_25G,
            ITrainsCategory.PANEL_TEXT, ITrainsCategory.APPEARANCE, ITrainsCategory.EXTRA_FACETS);

    private record Jump(int carriageIndex, ITrainsCategory category, boolean borrowed) {
        Component tooltip() {
            return borrowed ? Component.translatable(PREFIX + "jump_board_car", carriageIndex + 1)
                    : Component.translatable(PREFIX + "jump_hint", Component.translatable(category.langKey()));
        }
    }

    private record StatCard(Component label, String value, @Nullable Jump target) {
        boolean clickable() { return target != null; }
    }

    private record BoardSource(LacqueredBoardData data, int carriageIndex, boolean borrowed) {
        Jump jump() { return new Jump(carriageIndex, ITrainsCategory.LACQUERED_BOARD, borrowed); }
    }

    private final ITrainsOverview3DStageAdapter stageAdapter;

    public OverviewPane(ITrainsOverview3DStageAdapter stageAdapter) {
        this.stageAdapter = stageAdapter;
    }
    private @Nullable OverviewLayout layout;
    private @Nullable BoardSource board;
    private List<StatCard> cards = List.of();

    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {}

    @Override
    public void clearRefs() {
        layout = null;
        board = null;
        cards = List.of();
        stageAdapter.clearFrameState();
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
        clearRefs();
        stageAdapter.close();
    }

    @Override
    public void renderBg(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {
        stageAdapter.pro().clear();
        boolean preview = stageAdapter.ensureLoaded(ctx);
        board = findRouteBoard(ctx);
        cards = buildCards(ctx, board);
        int boardHeight = board == null ? 0 : (ctx.isCompact() || preview ? 30 : 38);
        layout = new OverviewLayout(ctx.contentW(), ctx.contentH(), preview, boardHeight, cards.size(),
                ctx.draft().visibleCategories.isEmpty(), ctx.isFullscreen());
        int x = ctx.contentX(), y = ctx.contentY();
        boolean picker = ctx.isColorPickerOpen();
        if (layout.viewport > 0) {
            stageAdapter.render(gui, ctx, x, y, layout.width, layout.viewport, picker ? -1 : mouseX, picker ? -1 : mouseY);
        } else {
            stageAdapter.clearFrameState();
        }

        int scroll = Math.clamp(ctx.draft().overviewScroll, 0, layout.maxScroll);
        ctx.draft().overviewScroll = scroll;
        int hover = picker || stageAdapter.hasOpenPopup() ? OverviewLayout.NONE : layout.hit(mouseX - x, mouseY - y, scroll);
        int top = y + layout.top;
        gui.enableScissor(x - 1, top, x + layout.innerWidth + 1, top + layout.height);
        try {
            drawList(gui, ctx.font(), x, top - scroll, scroll, hover);
        } finally {
            gui.disableScissor();
        }
        if (layout.maxScroll > 0) {
            AquaTheme.drawVerticalScrollbar(gui, x + layout.width - 6, top, layout.height, scroll,
                    layout.maxScroll, layout.height, layout.totalHeight);
        }
    }

    private void drawList(GuiGraphics gui, Font font, int x, int y, int scroll, int hover) {
        if (board != null && scroll < layout.boardHeight) {
            drawBoard(gui, font, x, y, layout.innerWidth, layout.boardHeight, hover == OverviewLayout.BOARD);
        }
        for (int i = 0; i < cards.size(); i++) {
            int row = layout.y(i);
            if (row >= scroll + layout.height) break;
            if (row + CARD_H < scroll) continue;
            StatCard card = cards.get(i);
            drawCard(gui, font, card, x + layout.x(i), y + row, layout.width(i), card.clickable() && hover == i);
        }
        if (layout.hintTop >= 0) drawHint(gui, font, x, y + layout.hintTop, layout.innerWidth);
    }

    private void drawBoard(GuiGraphics gui, Font font, int cx, int cursorY, int innerW, int boardH, boolean hovered) {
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
    }

    private static void drawCard(GuiGraphics gui, Font font, StatCard card, int cardX, int cardY, int cardW, boolean hovered) {
        gui.fill(cardX + 1, cardY + 1, cardX + cardW + 1, cardY + CARD_H + 1, 0x1A000000);
        int fillTop = hovered ? 0xFFEEF6FF : 0xFFFAFCFF;
        int fillBot = hovered ? 0xFFE1EEFF : 0xFFF1F5FA;
        gui.fillGradient(cardX, cardY, cardX + cardW, cardY + CARD_H, fillTop, fillBot);
        gui.renderOutline(cardX, cardY, cardW, CARD_H, hovered ? AquaTheme.AQUA_BLUE : 0xFFBAC4D2);
        int accent = !card.clickable() ? 0xFFB8C2D0 : hovered ? AquaTheme.AQUA_BLUE : 0xFF6BA6E8;
        gui.fill(cardX + 1, cardY + 1, cardX + 3, cardY + CARD_H - 1, accent);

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
        if (card.clickable()) {
            AquaTheme.drawText(gui, font, "\u203A", cardX + cardW - 9, cardY + 9,
                    hovered ? AquaTheme.AQUA_BLUE : 0xFF7C95B4);
        }
    }

    private static void drawHint(GuiGraphics gui, Font font, int cx, int hintY, int innerW) {
        gui.fill(cx, hintY, cx + innerW, hintY + 16, 0xFFFFF8E6);
        gui.renderOutline(cx, hintY, innerW, 16, 0xFFD8BE7A);
        String hint = AquaTheme.trimText(font,
                Component.translatable("gui.hexie.itrains.no_targets").getString(), innerW - 8);
        AquaTheme.drawText(gui, font, hint, cx + 4, hintY + 4, 0xFF8A5A14);
    }

    private @Nullable Jump target(ITrainsPaneContext ctx, double x, double y) {
        if (layout == null) return null;
        int hit = layout.hit(x - ctx.contentX(), y - ctx.contentY(), ctx.draft().overviewScroll);
        if (hit == OverviewLayout.BOARD && board != null) return board.jump();
        return hit < 0 ? null : cards.get(hit).target;
    }

    @Override
    public void renderOverlay(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {
        if (ctx.isColorPickerOpen()) return;
        if (stageAdapter.hasOpenPopup() || stageAdapter.isInsideViewport(mouseX, mouseY)) {
            stageAdapter.renderOverlay(gui, ctx, mouseX, mouseY);
            return;
        }
        Jump jump = target(ctx, mouseX, mouseY);
        if (jump != null) gui.renderTooltip(ctx.font(), jump.tooltip(), mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(ITrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        if (ctx.isColorPickerOpen()) return false;
        if (stageAdapter.mouseClicked(ctx, mouseX, mouseY, button)) return true;
        Jump jump = button == 0 ? target(ctx, mouseX, mouseY) : null;
        if (jump == null) return false;
        ctx.jumpToCarriageCategory(jump.carriageIndex, jump.category);
        return true;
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
        if (layout == null || scrollY == 0.0 || ctx.isColorPickerOpen()) return false;
        if (stageAdapter.mouseScrolled(mouseX, mouseY, scrollY)) return true;
        if (layout.maxScroll == 0 || !layout.inList(mouseX - ctx.contentX(), mouseY - ctx.contentY())) return false;
        ITrainsDraftState draft = ctx.draft();
        int delta = scrollY > 0.0 ? -SCROLL_STEP : SCROLL_STEP;
        draft.overviewScroll = Math.clamp(draft.overviewScroll + delta, 0, layout.maxScroll);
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
        var counts = draft.counts;
        int index = ctx.activeCarriageIndex();
        int length = draft.structure.lengthBlocks();
        var identity = draft.identity();
        var end = counts.endFace25g() > 0 ? new Jump(index, ITrainsCategory.ENDFACE_25G, false) : null;
        List<StatCard> cards = new ArrayList<>(6 + SHORTCUTS.size());
        cards.add(new StatCard(Component.translatable(PREFIX + "train_name"), trainName(ctx),
                board == null ? null : new Jump(board.carriageIndex, ITrainsCategory.LACQUERED_BOARD, false)));
        cards.add(new StatCard(Component.translatable(PREFIX + "carriage_name"),
                identity.label().isEmpty() ? roleName(ctx) : identity.label(),
                identity.category() == null ? null : new Jump(index, identity.category(), false)));
        cards.add(new StatCard(Component.translatable(PREFIX + "block_count"),
                text("blocks_val", draft.structure.scannedBlocks(), counts.totalEditableTargets()), null));
        cards.add(new StatCard(Component.translatable(PREFIX + "length"), length(draft), end));
        String conversion = end != null && !draft.endFace25g.conversionLength().isBlank()
                ? draft.endFace25g.conversionLength() : length > 0 ? draft.structure.formattedConversionLength() : MISSING;
        cards.add(new StatCard(Component.translatable(PREFIX + "conversion_length"), conversion, end));
        boolean bogey = counts.bogey() > 0;
        cards.add(new StatCard(Component.translatable(ITrainsCategory.BOGEY.langKey()),
                bogey ? text("bogey_val", counts.bogey(), BogeyPane.formatFloorHeight(draft.bogey.floorHeight()).getString())
                        : text("none"), bogey ? new Jump(index, ITrainsCategory.BOGEY, false) : null));
        for (ITrainsCategory category : SHORTCUTS) {
            int hits = counts.countFor(category);
            if (hits == 0) continue;
            cards.add(new StatCard(Component.translatable(category.langKey()), shortcut(draft, category, hits),
                    new Jump(index, category, false)));
        }
        return cards;
    }

    private static String text(String key, Object... args) {
        return Component.translatable(PREFIX + key, args).getString();
    }

    private static String trainName(ITrainsPaneContext ctx) {
        if (!ctx.isAssembledTrain()) return text("static_bench");
        int cars = ctx.totalConsistSize();
        String name = ctx.trainName();
        if (name.isEmpty()) return text("unnamed_train", cars);
        return cars > 1 ? text("train_with_count", name, cars) : name;
    }

    private static String roleName(ITrainsPaneContext ctx) {
        String label = switch (ctx.draft().role) {
            case LOCOMOTIVE -> Component.translatable("gui.hexie.itrains.role.locomotive").getString();
            case HEAD -> Component.translatable("gui.hexie.itrains.role.head").getString();
            case COACH -> text("role_coach");
        };
        return ctx.allDrafts().length > 1 ? text("car_index_role", ctx.activeCarriageIndex() + 1, label) : label;
    }

    private static String length(ITrainsDraftState draft) {
        var structure = draft.structure;
        int meters = structure.lengthBlocks();
        String printed = draft.endFace25g.totalLength();
        if (draft.counts.endFace25g() > 0 && !printed.isBlank()) {
            return meters > 0 ? printed + " (" + meters + "m)" : printed;
        }
        return meters <= 0 ? MISSING : meters + " m (" + meters + "\u00D7" + structure.widthBlocks()
                + "\u00D7" + structure.heightBlocks() + ")";
    }

    private static String shortcut(ITrainsDraftState draft, ITrainsCategory category, int hits) {
        String label = draft.categoryPreviewSummary(category);
        if (!label.isEmpty()) return label;
        return switch (category) {
            case CARRIAGE_NO, ELECTRONIC_NUMBER, TRAIN_SPEED, HEAD_NUMBER -> MISSING;
            default -> Component.translatable("gui.hexie.itrains.hits", hits).getString();
        };
    }

    public static String categoryKey(ITrainsCategory category) {
        return category == null ? ITrainsCategory.OVERVIEW_LANG_KEY : category.langKey();
    }
}
