package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsTemplateModel.TrainSpeedData;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** Editing pane for TrainSpeedSignEntity (限速标). */
public final class TrainSpeedPane implements ITrainsCategoryPane {
    private EditBox tsContent, tsColor, tsXOff, tsYOff;

    @Override
    public void clearRefs() {
        tsContent = tsColor = tsXOff = tsYOff = null;
    }

    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {
        ITrainsDraftState draft = ctx.draft();
        TrainSpeedData ts = draft.trainSpeed;
        boolean compact = ctx.isCompact();
        int boxH = compact ? 15 : 16;
        int contentY = y + (compact ? 9 : 10);
        int speedRowY = y + (compact ? 27 : 30);
        int colorY = y + (compact ? 54 : 60);
        int presetY = y + (compact ? 73 : 82);
        int syncY = y + (compact ? 94 : 112);
        int xyRowY = y + (compact ? 121 : 138);

        tsContent = ctx.addTextBox(x, contentY, w, boxH, ts.content(), 64);
        String[] quickSpeeds = { "120 km/h", "140 km/h", "160 km/h", "200 km/h" };
        int bw = (w - 12) / quickSpeeds.length;
        for (int i = 0; i < quickSpeeds.length; i++) {
            String preset = quickSpeeds[i];
            ctx.addWidget(AquaButton.silver(x + i * (bw + 4), speedRowY, bw, boxH,
                    Component.literal(preset), b -> tsContent.setValue(preset)));
        }

        tsColor = ctx.addBox(x, colorY, 108, boxH, ITrainsPresets.formatHexColor(ts.color()), 16);
        ctx.addColorSwatch(new ITrainsPaneContext.ColorSwatchSpot(
                x + 112, colorY + Math.max(0, (boxH - 14) / 2), 14, Math.min(14, boxH), true,
                () -> tsColor != null ? ITrainsPresets.parseColor(tsColor.getValue(), draft.trainSpeed.color()) : draft.trainSpeed.color(),
                rgb -> {
                    if (tsColor != null) tsColor.setValue(ITrainsPresets.formatHexColor(rgb));
                    TrainSpeedData cur = draft.trainSpeed;
                    draft.trainSpeed = new TrainSpeedData(cur.content(), rgb, cur.applyLayout(),
                            cur.xOffset(), cur.yOffset(), cur.xRevert(), cur.yRevert());
                }));
        ctx.addColorPresetRow(x, presetY, w, color -> {
            if (tsColor != null) tsColor.setValue(ITrainsPresets.formatHexColor(color));
            TrainSpeedData cur = draft.trainSpeed;
            draft.trainSpeed = new TrainSpeedData(cur.content(), color, cur.applyLayout(),
                    cur.xOffset(), cur.yOffset(), cur.xRevert(), cur.yRevert());
        });

        boolean allowLayout = !draft.initial.contraption();
        boolean layoutActive = allowLayout && ts.applyLayout();
        AquaButton syncLayoutBtn = AquaButton.toggle(x, syncY, 128, boxH,
                Component.translatable(layoutActive ? "gui.hexie.itrains.sync_layout_on" : "gui.hexie.itrains.sync_layout_off"),
                layoutActive,
                b -> {
                    ctx.flushActive();
                    TrainSpeedData cur = draft.trainSpeed;
                    draft.trainSpeed = new TrainSpeedData(cur.content(), cur.color(),
                            !cur.applyLayout(), cur.xOffset(), cur.yOffset(), cur.xRevert(), cur.yRevert());
                    ctx.requestRebuild();
                });
        syncLayoutBtn.active = allowLayout;
        ctx.addWidget(syncLayoutBtn);

        tsXOff = ctx.addBox(x, xyRowY, 60, boxH, Float.toString(ts.xOffset()), 12);
        tsYOff = ctx.addBox(x + 66, xyRowY, 60, boxH, Float.toString(ts.yOffset()), 12);
        tsXOff.setEditable(layoutActive);
        tsXOff.active = layoutActive;
        tsYOff.setEditable(layoutActive);
        tsYOff.active = layoutActive;

        AquaButton xrBtn = AquaButton.toggle(x + 132, xyRowY, 68, boxH,
                Component.translatable(ts.xRevert() ? "gui.hexie.itrains.x_revert_on" : "gui.hexie.itrains.x_revert_off"),
                ts.xRevert(),
                b -> {
                    ctx.flushActive();
                    TrainSpeedData cur = draft.trainSpeed;
                    draft.trainSpeed = new TrainSpeedData(cur.content(), cur.color(),
                            cur.applyLayout(), cur.xOffset(), cur.yOffset(), !cur.xRevert(), cur.yRevert());
                    ctx.requestRebuild();
                });
        xrBtn.active = layoutActive;
        ctx.addWidget(xrBtn);

        AquaButton yrBtn = AquaButton.toggle(x + 204, xyRowY, Math.max(64, w - 204), boxH,
                Component.translatable(ts.yRevert() ? "gui.hexie.itrains.y_revert_on" : "gui.hexie.itrains.y_revert_off"),
                ts.yRevert(),
                b -> {
                    ctx.flushActive();
                    TrainSpeedData cur = draft.trainSpeed;
                    draft.trainSpeed = new TrainSpeedData(cur.content(), cur.color(),
                            cur.applyLayout(), cur.xOffset(), cur.yOffset(), cur.xRevert(), !cur.yRevert());
                    ctx.requestRebuild();
                });
        yrBtn.active = layoutActive;
        ctx.addWidget(yrBtn);
    }

    @Override
    public void flush(ITrainsDraftState draft) {
        if (tsContent == null) return;
        TrainSpeedData cur = draft.trainSpeed;
        draft.trainSpeed = new TrainSpeedData(
                tsContent.getValue(),
                ITrainsPresets.parseColor(tsColor.getValue(), cur.color()),
                cur.applyLayout(),
                ITrainsPaneContext.parseFloatSafe(tsXOff.getValue(), cur.xOffset()),
                ITrainsPaneContext.parseFloatSafe(tsYOff.getValue(), cur.yOffset()),
                cur.xRevert(), cur.yRevert());
    }

    @Override
    public void renderLabels(GuiGraphics gui, ITrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        boolean compact = ctx.isCompact();
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.speed_label"), cx, cy, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.color_label"), cx, cy + (compact ? 45 : 50), AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(gui, ctx.font(), "X / Y", cx, cy + (compact ? 112 : 129), AquaTheme.TEXT_SECONDARY);
    }
}
