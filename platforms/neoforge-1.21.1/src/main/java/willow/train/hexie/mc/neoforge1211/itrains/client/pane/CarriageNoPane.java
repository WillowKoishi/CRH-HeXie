package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsTemplateModel.CarriageNoData;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** Editing pane for CarriageNoSignEntity (厢号牌). */
public final class CarriageNoPane implements ITrainsCategoryPane {
    private EditBox cnMsg, cnColor;

    public CarriageNoPane() {}

    @Override
    public void clearRefs() {
        cnMsg = cnColor = null;
    }

    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {
        ITrainsDraftState draft = ctx.draft();
        CarriageNoData cn = draft.carriageNo;
        cnMsg = ctx.addTextBox(x, y + 12, w, 18, cn.message(), 64);
        cnColor = ctx.addBox(x, y + 46, 108, 16, ITrainsPresets.formatHexColor(cn.color()), 16);
        ctx.addColorSwatch(new ITrainsPaneContext.ColorSwatchSpot(
                x + 112, y + 47, 14, 14, true,
                () -> cnColor != null ? ITrainsPresets.parseColor(cnColor.getValue(), draft.carriageNo.color()) : draft.carriageNo.color(),
                rgb -> {
                    if (cnColor != null) cnColor.setValue(ITrainsPresets.formatHexColor(rgb));
                    CarriageNoData cur = draft.carriageNo;
                    draft.carriageNo = new CarriageNoData(cur.message(), rgb, cur.applySide(), cur.leftSide());
                }));

        ctx.addColorPresetRow(x, y + 70, w, color -> {
            if (cnColor != null) cnColor.setValue(ITrainsPresets.formatHexColor(color));
            CarriageNoData cur = draft.carriageNo;
            draft.carriageNo = new CarriageNoData(cur.message(), color, cur.applySide(), cur.leftSide());
        });

        boolean allowSide = !draft.initial.contraption();
        boolean sideActive = allowSide && cn.applySide();
        AquaButton syncSideBtn = AquaButton.toggle(x, y + 100, 118, 18,
                Component.translatable(sideActive ? "gui.hexie.itrains.sync_side_on" : "gui.hexie.itrains.sync_side_off"),
                sideActive,
                b -> {
                    ctx.flushActive();
                    CarriageNoData cur = draft.carriageNo;
                    draft.carriageNo = new CarriageNoData(cur.message(), cur.color(), !cur.applySide(), cur.leftSide());
                    ctx.requestRebuild();
                });
        syncSideBtn.active = allowSide;
        ctx.addWidget(syncSideBtn);

        AquaButton sideBtn = AquaButton.silver(x + 124, y + 100, 88, 18,
                Component.translatable(cn.leftSide() ? "gui.hexie.itrains.side_left" : "gui.hexie.itrains.side_right"),
                b -> {
                    ctx.flushActive();
                    CarriageNoData cur = draft.carriageNo;
                    draft.carriageNo = new CarriageNoData(cur.message(), cur.color(), cur.applySide(), !cur.leftSide());
                    ctx.requestRebuild();
                });
        sideBtn.active = sideActive;
        ctx.addWidget(sideBtn);
    }

    @Override
    public void flush(ITrainsDraftState draft) {
        if (cnMsg == null) return;
        CarriageNoData cur = draft.carriageNo;
        draft.carriageNo = new CarriageNoData(
                cnMsg.getValue(),
                ITrainsPresets.parseColor(cnColor.getValue(), cur.color()),
                cur.applySide(), cur.leftSide());
    }

    @Override
    public void renderLabels(GuiGraphics gui, ITrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.carriage_no_label"), cx, cy + 2, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.color_label"), cx, cy + 36, AquaTheme.TEXT_PRIMARY);
    }
}
