package willow.train.hexie.ui.screens.itrains.pane;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.itrains.data.AppearanceData;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;
import willow.train.hexie.ui.screens.itrains.aqua.AquaButton;
import willow.train.hexie.ui.screens.itrains.aqua.AquaCheckbox;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/** Editing pane for brush-toggleable appearance variants (样式变体). */
public final class AppearancePane implements iTrainsCategoryPane {
    @Override
    public void build(iTrainsPaneContext ctx, int x, int y, int w) {
        iTrainsDraftState draft = ctx.draft();
        AppearanceData app = draft.appearance;
        int rowY = y;

        if (draft.summary.mid25zCount() > 0) {
            ctx.addWidget(new AquaCheckbox(x, rowY + 12, 18, 18, app.applyMid25z(), b -> {
                AppearanceData cur = draft.appearance;
                boolean nextApply = !cur.applyMid25z();
                draft.appearance = new AppearanceData(nextApply, cur.mid25zType(),
                        cur.applyWindow25z(), cur.window25zType(),
                        cur.applySs7dCarport(), cur.ss7dCarportAlternate());
                if (nextApply) ctx.markCategorySelected(iTrainsCategory.APPEARANCE);
                ctx.requestRebuild();
            }));
            ctx.addWidget(AquaButton.silver(x + 22, rowY + 12, w - 22, 18,
                    Component.translatable("gui.hexie.itrains.appearance_25z_mid_val",
                            app.mid25zType(), draft.summary.mid25zCount()),
                    b -> {
                        AppearanceData cur = draft.appearance;
                        draft.appearance = new AppearanceData(true, (cur.mid25zType() + 1) % 3,
                                cur.applyWindow25z(), cur.window25zType(),
                                cur.applySs7dCarport(), cur.ss7dCarportAlternate());
                        ctx.markCategorySelected(iTrainsCategory.APPEARANCE);
                        ctx.requestRebuild();
                    }));
            rowY += 36;
        }

        if (draft.summary.window25zCount() > 0) {
            ctx.addWidget(new AquaCheckbox(x, rowY + 12, 18, 18, app.applyWindow25z(), b -> {
                AppearanceData cur = draft.appearance;
                boolean nextApply = !cur.applyWindow25z();
                draft.appearance = new AppearanceData(cur.applyMid25z(), cur.mid25zType(),
                        nextApply, cur.window25zType(),
                        cur.applySs7dCarport(), cur.ss7dCarportAlternate());
                if (nextApply) ctx.markCategorySelected(iTrainsCategory.APPEARANCE);
                ctx.requestRebuild();
            }));
            ctx.addWidget(AquaButton.silver(x + 22, rowY + 12, w - 22, 18,
                    Component.translatable("gui.hexie.itrains.appearance_25z_win_val",
                            app.window25zType(), draft.summary.window25zCount()),
                    b -> {
                        AppearanceData cur = draft.appearance;
                        draft.appearance = new AppearanceData(cur.applyMid25z(), cur.mid25zType(),
                                true, (cur.window25zType() + 1) % 2,
                                cur.applySs7dCarport(), cur.ss7dCarportAlternate());
                        ctx.markCategorySelected(iTrainsCategory.APPEARANCE);
                        ctx.requestRebuild();
                    }));
            rowY += 36;
        }

        if (draft.summary.ss7dCarportCount() > 0) {
            ctx.addWidget(new AquaCheckbox(x, rowY + 12, 18, 18, app.applySs7dCarport(), b -> {
                AppearanceData cur = draft.appearance;
                boolean nextApply = !cur.applySs7dCarport();
                draft.appearance = new AppearanceData(cur.applyMid25z(), cur.mid25zType(),
                        cur.applyWindow25z(), cur.window25zType(),
                        nextApply, cur.ss7dCarportAlternate());
                if (nextApply) ctx.markCategorySelected(iTrainsCategory.APPEARANCE);
                ctx.requestRebuild();
            }));
            ctx.addWidget(AquaButton.silver(x + 22, rowY + 12, w - 22, 18,
                    Component.translatable(app.ss7dCarportAlternate()
                                    ? "gui.hexie.itrains.appearance_ss7d_alt"
                                    : "gui.hexie.itrains.appearance_ss7d_def",
                            draft.summary.ss7dCarportCount()),
                    b -> {
                        AppearanceData cur = draft.appearance;
                        draft.appearance = new AppearanceData(cur.applyMid25z(), cur.mid25zType(),
                                cur.applyWindow25z(), cur.window25zType(),
                                true, !cur.ss7dCarportAlternate());
                        ctx.markCategorySelected(iTrainsCategory.APPEARANCE);
                        ctx.requestRebuild();
                    }));
        }
    }

    @Override
    public void renderLabels(GuiGraphics gui, iTrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        iTrainsDraftState draft = ctx.draft();
        int rowY = cy;
        int col = AquaTheme.TEXT_PRIMARY;
        if (draft.summary.mid25zCount() > 0) {
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.appearance_25z_mid"), cx, rowY + 2, col);
            rowY += 36;
        }
        if (draft.summary.window25zCount() > 0) {
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.appearance_25z_win"), cx, rowY + 2, col);
            rowY += 36;
        }
        if (draft.summary.ss7dCarportCount() > 0) {
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.appearance_ss7d"), cx, rowY + 2, col);
        }
    }
}
