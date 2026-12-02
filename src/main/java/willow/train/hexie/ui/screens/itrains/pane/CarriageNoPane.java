package willow.train.hexie.ui.screens.itrains.pane;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.data.CarriageNoData;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;
import willow.train.hexie.ui.screens.itrains.aqua.AquaButton;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/** Editing pane for CarriageNoSignEntity (厢号牌). */
public final class CarriageNoPane implements iTrainsCategoryPane {
    private EditBox cnMsg, cnColor;

    @Override
    public void clearRefs() {
        cnMsg = cnColor = null;
    }

    @Override
    public void build(iTrainsPaneContext ctx, int x, int y, int w) {
        iTrainsDraftState draft = ctx.draft();
        CarriageNoData cn = draft.carriageNo;
        cnMsg = ctx.addBox(x, y + 12, w, 18, cn.message(), 64);
        cnColor = ctx.addBox(x, y + 46, 108, 16, iTrainsPresets.formatHexColor(cn.color()), 16);
        ctx.addColorSwatch(new ColorSwatchSpot(
                x + 112, y + 47, 14, 14, true,
                () -> cnColor != null ? iTrainsPresets.parseColor(cnColor.getValue(), draft.carriageNo.color()) : draft.carriageNo.color(),
                rgb -> {
                    if (cnColor != null) cnColor.setValue(iTrainsPresets.formatHexColor(rgb));
                    CarriageNoData cur = draft.carriageNo;
                    draft.carriageNo = new CarriageNoData(cur.message(), rgb, cur.applySide(), cur.leftSide());
                }));

        ctx.addColorPresetRow(x, y + 70, w, color -> {
            if (cnColor != null) cnColor.setValue(iTrainsPresets.formatHexColor(color));
            CarriageNoData cur = draft.carriageNo;
            draft.carriageNo = new CarriageNoData(cur.message(), color, cur.applySide(), cur.leftSide());
        });

        boolean allowSide = !draft.summary.contraption();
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
    public void flush(iTrainsDraftState draft) {
        if (cnMsg == null) return;
        CarriageNoData cur = draft.carriageNo;
        draft.carriageNo = new CarriageNoData(
                cnMsg.getValue(),
                iTrainsPresets.parseColor(cnColor.getValue(), cur.color()),
                cur.applySide(), cur.leftSide());
    }

    @Override
    public void renderLabels(GuiGraphics gui, iTrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.carriage_no_label"), cx, cy + 2, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.color_label"), cx, cy + 36, AquaTheme.TEXT_PRIMARY);
    }
}
