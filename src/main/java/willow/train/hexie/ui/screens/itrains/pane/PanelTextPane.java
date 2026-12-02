package willow.train.hexie.ui.screens.itrains.pane;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.data.PanelTextData;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;
import willow.train.hexie.ui.screens.itrains.aqua.AquaButton;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/** Editing pane for PanelText slots (贴纸文字). */
public final class PanelTextPane implements iTrainsCategoryPane {
    private EditBox ptText, ptSize, ptSpacing;

    @Override
    public void clearRefs() {
        ptText = ptSize = ptSpacing = null;
    }

    @Override
    public void build(iTrainsPaneContext ctx, int x, int y, int w) {
        iTrainsDraftState draft = ctx.draft();
        PanelTextData pt = draft.panelText;
        ptText = ctx.addBox(x, y + 12, w, 18, pt.text(), 64);

        ctx.addWidget(AquaButton.toolbar(x, y + 46, 20, 16, Component.literal("-"), b -> stepSize(ctx, -0.25f)));
        ptSize = ctx.addBox(x + 24, y + 46, 62, 16, Float.toString(pt.fontSize()), 12);
        ctx.addWidget(AquaButton.toolbar(x + 90, y + 46, 20, 16, Component.literal("+"), b -> stepSize(ctx, 0.25f)));

        ctx.addWidget(AquaButton.toolbar(x + 128, y + 46, 20, 16, Component.literal("-"), b -> stepSpacing(ctx, -1)));
        ptSpacing = ctx.addBox(x + 152, y + 46, 62, 16, Integer.toString(pt.spacing()), 12);
        ctx.addWidget(AquaButton.toolbar(x + 218, y + 46, 20, 16, Component.literal("+"), b -> stepSpacing(ctx, 1)));

        int fontIdx = Math.max(0, iTrainsPresets.PANEL_TEXT_FONTS.indexOf(pt.font()));
        String fontKey = iTrainsPresets.PANEL_TEXT_FONTS.get(fontIdx).split(":")[1];
        ctx.addWidget(AquaButton.silver(x, y + 80, w, 18,
                Component.translatable("gui.hexie.panel_text.font." + fontKey), b -> {
                    ctx.flushActive();
                    PanelTextData cur = draft.panelText;
                    int nextIdx = (Math.max(0, iTrainsPresets.PANEL_TEXT_FONTS.indexOf(cur.font())) + 1)
                            % iTrainsPresets.PANEL_TEXT_FONTS.size();
                    draft.panelText = new PanelTextData(cur.text(), cur.fontSize(),
                            iTrainsPresets.PANEL_TEXT_FONTS.get(nextIdx), cur.spacing());
                    ctx.requestRebuild();
                }));
    }

    private void stepSize(iTrainsPaneContext ctx, float delta) {
        ctx.flushActive();
        iTrainsDraftState draft = ctx.draft();
        PanelTextData cur = draft.panelText;
        float next = Math.max(0.25f, Math.min(64.0f, cur.fontSize() + delta));
        draft.panelText = new PanelTextData(cur.text(), next, cur.font(), cur.spacing());
        if (ptSize != null) ptSize.setValue(Float.toString(next));
    }

    private void stepSpacing(iTrainsPaneContext ctx, int delta) {
        ctx.flushActive();
        iTrainsDraftState draft = ctx.draft();
        PanelTextData cur = draft.panelText;
        int next = Math.max(-50, Math.min(200, cur.spacing() + delta));
        draft.panelText = new PanelTextData(cur.text(), cur.fontSize(), cur.font(), next);
        if (ptSpacing != null) ptSpacing.setValue(Integer.toString(next));
    }

    @Override
    public void flush(iTrainsDraftState draft) {
        if (ptText == null) return;
        PanelTextData cur = draft.panelText;
        draft.panelText = new PanelTextData(
                ptText.getValue(),
                iTrainsPaneContext.parseFloatSafe(ptSize.getValue(), cur.fontSize()),
                cur.font(),
                iTrainsPaneContext.parseIntSafe(ptSpacing.getValue(), cur.spacing()));
    }

    @Override
    public void renderLabels(GuiGraphics gui, iTrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("item.hexie.panel_text"), cx, cy + 2, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.panel_text.size"), cx, cy + 36, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.panel_text.spacing"), cx + 128, cy + 36, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.panel_text.font"), cx, cy + 70, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.panel_text_hint"), cx, cy + 106, AquaTheme.TEXT_SECONDARY);
    }
}
