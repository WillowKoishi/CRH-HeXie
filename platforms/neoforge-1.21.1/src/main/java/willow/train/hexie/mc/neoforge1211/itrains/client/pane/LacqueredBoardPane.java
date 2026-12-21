package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsTemplateModel.LacqueredBoardData;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** Editing pane for LacqueredBoardEntity (方向水牌) with live enamel route board preview. */
public final class LacqueredBoardPane implements ITrainsCategoryPane {
    private EditBox lbLeftChs, lbRightChs, lbLeftPy, lbRightPy, lbType, lbNo, lbBeltCol, lbTextCol, lbPyCol, lbXOff;

    public LacqueredBoardPane() {}

    private static int previewHeight(ITrainsPaneContext ctx) {
        return ctx.isCompact() ? 22 : 34;
    }

    @Override
    public void clearRefs() {
        lbLeftChs = lbRightChs = lbLeftPy = lbRightPy = lbType = lbNo = lbBeltCol = lbTextCol = lbPyCol = lbXOff = null;
    }

    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {
        ITrainsDraftState draft = ctx.draft();
        LacqueredBoardData lb = draft.lacqueredBoard;
        int half = (w - 6) / 2;
        boolean compact = ctx.isCompact();
        int y0 = y + previewHeight(ctx) + (compact ? 2 : 3);
        int rowStride = compact ? 22 : 25;
        int boxH = compact ? 13 : 14;
        int y1 = y0 + (compact ? 8 : 9);
        int y2 = y1 + rowStride;
        int y3 = y2 + rowStride;
        int colY = y3 + rowStride;
        int presetY = colY + boxH + (compact ? 2 : 4);
        int offY = presetY + (compact ? 16 : 19);

        lbLeftChs = ctx.addTextBox(x, y1, half, boxH, lb.leftChs(), 64);
        lbRightChs = ctx.addTextBox(x + half + 6, y1, half, boxH, lb.rightChs(), 64);
        lbLeftPy = ctx.addTextBox(x, y2, half, boxH, lb.leftPinyin(), 64);
        lbRightPy = ctx.addTextBox(x + half + 6, y2, half, boxH, lb.rightPinyin(), 64);
        lbType = ctx.addTextBox(x, y3, half, boxH, lb.trainType(), 64);
        lbNo = ctx.addTextBox(x + half + 6, y3, half, boxH, lb.trainNo(), 64);

        int third = (w - 12) / 3;
        lbBeltCol = ctx.addBox(x, colY, third - 18, boxH, ITrainsPresets.formatHexColor(lb.beltColor()), 16);
        lbTextCol = ctx.addBox(x + third + 6, colY, third - 18, boxH, ITrainsPresets.formatHexColor(lb.textColor()), 16);
        lbPyCol = ctx.addBox(x + (third + 6) * 2, colY, third - 18, boxH, ITrainsPresets.formatHexColor(lb.pinyinColor()), 16);

        int swH = Math.min(14, boxH);
        int swY = colY + Math.max(0, (boxH - swH) / 2);
        ctx.addColorSwatch(new ITrainsPaneContext.ColorSwatchSpot(
                x + third - 15, swY, 14, swH, true,
                () -> lbBeltCol != null ? ITrainsPresets.parseColor(lbBeltCol.getValue(), draft.lacqueredBoard.beltColor()) : draft.lacqueredBoard.beltColor(),
                rgb -> {
                    if (lbBeltCol != null) lbBeltCol.setValue(ITrainsPresets.formatHexColor(rgb));
                    LacqueredBoardData cur = draft.lacqueredBoard;
                    draft.lacqueredBoard = new LacqueredBoardData(cur.leftChs(), cur.rightChs(),
                            cur.leftPinyin(), cur.rightPinyin(), cur.trainType(), cur.trainNo(),
                            rgb, cur.textColor(), cur.pinyinColor(), cur.applyXOffset(), cur.xOffset());
                }));
        ctx.addColorSwatch(new ITrainsPaneContext.ColorSwatchSpot(
                x + third + 6 + third - 15, swY, 14, swH, true,
                () -> lbTextCol != null ? ITrainsPresets.parseColor(lbTextCol.getValue(), draft.lacqueredBoard.textColor()) : draft.lacqueredBoard.textColor(),
                rgb -> {
                    if (lbTextCol != null) lbTextCol.setValue(ITrainsPresets.formatHexColor(rgb));
                    LacqueredBoardData cur = draft.lacqueredBoard;
                    draft.lacqueredBoard = new LacqueredBoardData(cur.leftChs(), cur.rightChs(),
                            cur.leftPinyin(), cur.rightPinyin(), cur.trainType(), cur.trainNo(),
                            cur.beltColor(), rgb, cur.pinyinColor(), cur.applyXOffset(), cur.xOffset());
                }));
        ctx.addColorSwatch(new ITrainsPaneContext.ColorSwatchSpot(
                x + (third + 6) * 2 + third - 15, swY, 14, swH, true,
                () -> lbPyCol != null ? ITrainsPresets.parseColor(lbPyCol.getValue(), draft.lacqueredBoard.pinyinColor()) : draft.lacqueredBoard.pinyinColor(),
                rgb -> {
                    if (lbPyCol != null) lbPyCol.setValue(ITrainsPresets.formatHexColor(rgb));
                    LacqueredBoardData cur = draft.lacqueredBoard;
                    draft.lacqueredBoard = new LacqueredBoardData(cur.leftChs(), cur.rightChs(),
                            cur.leftPinyin(), cur.rightPinyin(), cur.trainType(), cur.trainNo(),
                            cur.beltColor(), cur.textColor(), rgb, cur.applyXOffset(), cur.xOffset());
                }));

        ctx.addColorPresetRow(x, presetY, w, color -> {
            if (lbBeltCol != null) lbBeltCol.setValue(ITrainsPresets.formatHexColor(color));
            LacqueredBoardData cur = draft.lacqueredBoard;
            draft.lacqueredBoard = new LacqueredBoardData(cur.leftChs(), cur.rightChs(),
                    cur.leftPinyin(), cur.rightPinyin(), cur.trainType(), cur.trainNo(),
                    color, cur.textColor(), cur.pinyinColor(), cur.applyXOffset(), cur.xOffset());
        });

        boolean allowOffset = !draft.initial.contraption();
        boolean offsetActive = allowOffset && lb.applyXOffset();
        int offH = compact ? 14 : 15;
        AquaButton syncOffBtn = AquaButton.toggle(x, offY, 110, offH,
                Component.translatable(offsetActive ? "gui.hexie.itrains.sync_offset_on" : "gui.hexie.itrains.sync_offset_off"),
                offsetActive,
                b -> {
                    ctx.flushActive();
                    LacqueredBoardData cur = draft.lacqueredBoard;
                    draft.lacqueredBoard = new LacqueredBoardData(cur.leftChs(), cur.rightChs(),
                            cur.leftPinyin(), cur.rightPinyin(), cur.trainType(), cur.trainNo(),
                            cur.beltColor(), cur.textColor(), cur.pinyinColor(), !cur.applyXOffset(), cur.xOffset());
                    ctx.requestRebuild();
                });
        syncOffBtn.active = allowOffset;
        ctx.addWidget(syncOffBtn);
        lbXOff = ctx.addBox(x + 116, offY, 74, offH, Double.toString(lb.xOffset()), 16);
        lbXOff.setEditable(offsetActive);
        lbXOff.active = offsetActive;
    }

    @Override
    public void flush(ITrainsDraftState draft) {
        if (lbLeftChs == null) return;
        LacqueredBoardData cur = draft.lacqueredBoard;
        draft.lacqueredBoard = new LacqueredBoardData(
                lbLeftChs.getValue(), lbRightChs.getValue(),
                lbLeftPy.getValue(), lbRightPy.getValue(),
                lbType.getValue(), lbNo.getValue(),
                ITrainsPresets.parseColor(lbBeltCol.getValue(), cur.beltColor()),
                ITrainsPresets.parseColor(lbTextCol.getValue(), cur.textColor()),
                ITrainsPresets.parseColor(lbPyCol.getValue(), cur.pinyinColor()),
                cur.applyXOffset(),
                ITrainsPaneContext.parseDoubleSafe(lbXOff.getValue(), cur.xOffset()));
    }

    @Override
    public void renderBg(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {
        LacqueredBoardData lb = ctx.draft().lacqueredBoard;
        String leftChs = lbLeftChs != null ? lbLeftChs.getValue() : lb.leftChs();
        String rightChs = lbRightChs != null ? lbRightChs.getValue() : lb.rightChs();
        String leftPy = lbLeftPy != null ? lbLeftPy.getValue() : lb.leftPinyin();
        String rightPy = lbRightPy != null ? lbRightPy.getValue() : lb.rightPinyin();
        String typeStr = lbType != null ? lbType.getValue() : lb.trainType();
        String noStr = lbNo != null ? lbNo.getValue() : lb.trainNo();
        int beltRgb = lbBeltCol != null ? ITrainsPresets.parseColor(lbBeltCol.getValue(), lb.beltColor()) : lb.beltColor();
        int inkRgb = lbTextCol != null ? ITrainsPresets.parseColor(lbTextCol.getValue(), lb.textColor()) : lb.textColor();
        int pyRgb = lbPyCol != null ? ITrainsPresets.parseColor(lbPyCol.getValue(), lb.pinyinColor()) : lb.pinyinColor();

        CarriageSignPreviews.renderLacqueredBoardPreview(
                gui, ctx.font(), ctx.contentX(), ctx.contentY(), ctx.contentW(), previewHeight(ctx),
                leftChs, rightChs, leftPy, rightPy, typeStr, noStr, beltRgb, inkRgb, pyRgb);
    }

    @Override
    public void renderLabels(GuiGraphics gui, ITrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        int half = (cw - 6) / 2;
        boolean compact = ctx.isCompact();
        int y0 = cy + previewHeight(ctx) + (compact ? 2 : 3);
        int rowStride = compact ? 22 : 25;
        int y1 = y0;
        int y2 = y1 + rowStride;
        int y3 = y2 + rowStride;
        int colLblY = y3 + rowStride;
        int col = AquaTheme.TEXT_PRIMARY;
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.laquered_board_edit_menu.terminal_chs_l"), cx, y1, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.laquered_board_edit_menu.terminal_chs_r"), cx + half + 6, y1, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.laquered_board_edit_menu.terminal_pinyin_l"), cx, y2, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.laquered_board_edit_menu.terminal_pinyin_r"), cx + half + 6, y2, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.laquered_board_edit_menu.train_type"), cx, y3, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.laquered_board_edit_menu.no"), cx + half + 6, y3, col);
        int third = (cw - 12) / 3;
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.belt_color"), cx, colLblY, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.text_color"), cx + third + 6, colLblY, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.pinyin_color"), cx + (third + 6) * 2, colLblY, col);
    }
}
