package willow.train.hexie.ui.screens.itrains.pane;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.data.HeadNumberData;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;
import willow.train.hexie.ui.screens.itrains.aqua.AquaButton;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/** Editing pane for CRH2A and SS7D head / locomotive number plates (头车车号). */
public final class HeadNumberPane implements iTrainsCategoryPane {
    private EditBox hdCrh2, hdSs7dDigits, hdSs7dBureau, hdSs7dDepot;

    @Override
    public void clearRefs() {
        hdCrh2 = hdSs7dDigits = hdSs7dBureau = hdSs7dDepot = null;
    }

    @Override
    public void build(iTrainsPaneContext ctx, int x, int y, int w) {
        iTrainsDraftState draft = ctx.draft();
        HeadNumberData hn = draft.headNumber;
        int half = (w - 6) / 2;
        int curY = y;

        if (draft.summary.crh2HeadCount() > 0) {
            ctx.addWidget(AquaButton.toggle(x, curY, 108, 16,
                    Component.literal((hn.applyCrh2() ? "✓ " : "") + "CRH2A (" + draft.summary.crh2HeadCount() + ")"),
                    hn.applyCrh2(),
                    b -> {
                        ctx.flushActive();
                        HeadNumberData cur = draft.headNumber;
                        draft.headNumber = new HeadNumberData(!cur.applyCrh2(), cur.crh2Number(),
                                cur.applySs7d(), cur.ss7dDigits(), cur.ss7dBureau(),
                                cur.ss7dDepot(), cur.ss7dDepotVisible(), cur.ss7dSecondEnd());
                        ctx.requestRebuild();
                    }));
            hdCrh2 = ctx.addBox(x + 114, curY, w - 114, 16, hn.crh2Number(), iTrainsPresets.MAX_HEAD_NUMBER);
            hdCrh2.setEditable(hn.applyCrh2());
            hdCrh2.active = hn.applyCrh2();
            curY += 30;
        }

        if (draft.summary.ss7dHeadCount() > 0) {
            ctx.addWidget(AquaButton.toggle(x, curY, 108, 16,
                    Component.literal((hn.applySs7d() ? "✓ " : "") + "SS7D (" + draft.summary.ss7dHeadCount() + ")"),
                    hn.applySs7d(),
                    b -> {
                        ctx.flushActive();
                        HeadNumberData cur = draft.headNumber;
                        draft.headNumber = new HeadNumberData(cur.applyCrh2(), cur.crh2Number(),
                                !cur.applySs7d(), cur.ss7dDigits(), cur.ss7dBureau(),
                                cur.ss7dDepot(), cur.ss7dDepotVisible(), cur.ss7dSecondEnd());
                        ctx.requestRebuild();
                    }));
            hdSs7dDigits = ctx.addBox(x + 114, curY, w - 114, 16, hn.ss7dDigits(), 4);
            hdSs7dDigits.setFilter(s -> s.length() <= 4 && s.chars().allMatch(c -> c >= '0' && c <= '9'));
            hdSs7dDigits.setEditable(hn.applySs7d());
            hdSs7dDigits.active = hn.applySs7d();

            hdSs7dBureau = ctx.addBox(x, curY + 32, half, 16, hn.ss7dBureau(), iTrainsPresets.MAX_SS7D_UNIT);
            hdSs7dBureau.setEditable(hn.applySs7d());
            hdSs7dBureau.active = hn.applySs7d();
            hdSs7dDepot = ctx.addBox(x + half + 6, curY + 32, half, 16, hn.ss7dDepot(), iTrainsPresets.MAX_SS7D_UNIT);
            hdSs7dDepot.setEditable(hn.applySs7d());
            hdSs7dDepot.active = hn.applySs7d();

            AquaButton depotVis = AquaButton.silver(x, curY + 58, half, 18,
                    Component.translatable(hn.ss7dDepotVisible()
                            ? "gui.hexie.itrains.ss7d_depot_show" : "gui.hexie.itrains.ss7d_depot_hide"),
                    b -> {
                        ctx.flushActive();
                        HeadNumberData cur = draft.headNumber;
                        draft.headNumber = new HeadNumberData(cur.applyCrh2(), cur.crh2Number(),
                                cur.applySs7d(), cur.ss7dDigits(), cur.ss7dBureau(),
                                cur.ss7dDepot(), !cur.ss7dDepotVisible(), cur.ss7dSecondEnd());
                        ctx.requestRebuild();
                    });
            depotVis.active = hn.applySs7d();
            ctx.addWidget(depotVis);

            AquaButton endBtn = AquaButton.silver(x + half + 6, curY + 58, half, 18,
                    Component.translatable(hn.ss7dSecondEnd()
                            ? "gui.hexie.itrains.ss7d_end_2" : "gui.hexie.itrains.ss7d_end_1"),
                    b -> {
                        ctx.flushActive();
                        HeadNumberData cur = draft.headNumber;
                        draft.headNumber = new HeadNumberData(cur.applyCrh2(), cur.crh2Number(),
                                cur.applySs7d(), cur.ss7dDigits(), cur.ss7dBureau(),
                                cur.ss7dDepot(), cur.ss7dDepotVisible(), !cur.ss7dSecondEnd());
                        ctx.requestRebuild();
                    });
            endBtn.active = hn.applySs7d();
            ctx.addWidget(endBtn);
        }
    }

    @Override
    public void flush(iTrainsDraftState draft) {
        HeadNumberData cur = draft.headNumber;
        String crh2Num = hdCrh2 != null ? hdCrh2.getValue() : cur.crh2Number();
        String ss7dDig = hdSs7dDigits != null ? hdSs7dDigits.getValue() : cur.ss7dDigits();
        String ss7dBur = hdSs7dBureau != null ? hdSs7dBureau.getValue() : cur.ss7dBureau();
        String ss7dDep = hdSs7dDepot != null ? hdSs7dDepot.getValue() : cur.ss7dDepot();
        draft.headNumber = new HeadNumberData(
                cur.applyCrh2(), crh2Num,
                cur.applySs7d(), ss7dDig, ss7dBur, ss7dDep,
                cur.ss7dDepotVisible(), cur.ss7dSecondEnd());
    }

    @Override
    public void renderLabels(GuiGraphics gui, iTrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        iTrainsDraftState draft = ctx.draft();
        if (draft.summary.ss7dHeadCount() > 0) {
            int half = (cw - 6) / 2;
            int ss7dY = draft.summary.crh2HeadCount() > 0 ? cy + 30 : cy;
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.ss7d_bureau"), cx, ss7dY + 22, AquaTheme.TEXT_PRIMARY);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.ss7d_depot"), cx + half + 6, ss7dY + 22, AquaTheme.TEXT_PRIMARY);
        }
    }
}
