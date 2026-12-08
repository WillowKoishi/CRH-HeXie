package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import willow.train.hexie.itrains.ITrainsCategory;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsTemplateModel.AppearanceData;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaCheckbox;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** Editing pane for brush-toggleable appearance variants (样式变体). */
public final class AppearancePane implements ITrainsCategoryPane {
    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {
        ITrainsDraftState draft = ctx.draft();
        AppearanceData app = draft.appearance;
        int rowY = y;

        if (draft.counts.mid25z() > 0) {
            ctx.addWidget(new AquaCheckbox(x, rowY + 12, 18, 18, app.applyMid25z(), b -> {
                AppearanceData cur = draft.appearance;
                boolean nextApply = !cur.applyMid25z();
                draft.appearance = new AppearanceData(nextApply, cur.mid25zType(),
                        cur.applyWindow25z(), cur.window25zType(),
                        cur.applySs7dCarport(), cur.ss7dCarportAlternate());
                if (nextApply) ctx.markCategorySelected(ITrainsCategory.APPEARANCE);
                ctx.requestRebuild();
            }));
            ctx.addWidget(AquaButton.silver(x + 22, rowY + 12, w - 22, 18,
                    Component.translatable("gui.hexie.itrains.appearance_25z_mid_val",
                            app.mid25zType(), draft.counts.mid25z()),
                    b -> {
                        AppearanceData cur = draft.appearance;
                        draft.appearance = new AppearanceData(true, (cur.mid25zType() + 1) % 3,
                                cur.applyWindow25z(), cur.window25zType(),
                                cur.applySs7dCarport(), cur.ss7dCarportAlternate());
                        ctx.markCategorySelected(ITrainsCategory.APPEARANCE);
                        ctx.requestRebuild();
                    }));
            rowY += 36;
        }

        if (draft.counts.window25z() > 0) {
            ctx.addWidget(new AquaCheckbox(x, rowY + 12, 18, 18, app.applyWindow25z(), b -> {
                AppearanceData cur = draft.appearance;
                boolean nextApply = !cur.applyWindow25z();
                draft.appearance = new AppearanceData(cur.applyMid25z(), cur.mid25zType(),
                        nextApply, cur.window25zType(),
                        cur.applySs7dCarport(), cur.ss7dCarportAlternate());
                if (nextApply) ctx.markCategorySelected(ITrainsCategory.APPEARANCE);
                ctx.requestRebuild();
            }));
            ctx.addWidget(AquaButton.silver(x + 22, rowY + 12, w - 22, 18,
                    Component.translatable("gui.hexie.itrains.appearance_25z_win_val",
                            app.window25zType(), draft.counts.window25z()),
                    b -> {
                        AppearanceData cur = draft.appearance;
                        draft.appearance = new AppearanceData(cur.applyMid25z(), cur.mid25zType(),
                                true, (cur.window25zType() + 1) % 2,
                                cur.applySs7dCarport(), cur.ss7dCarportAlternate());
                        ctx.markCategorySelected(ITrainsCategory.APPEARANCE);
                        ctx.requestRebuild();
                    }));
            rowY += 36;
        }

        if (draft.counts.ss7dCarport() > 0) {
            ctx.addWidget(new AquaCheckbox(x, rowY + 12, 18, 18, app.applySs7dCarport(), b -> {
                AppearanceData cur = draft.appearance;
                boolean nextApply = !cur.applySs7dCarport();
                draft.appearance = new AppearanceData(cur.applyMid25z(), cur.mid25zType(),
                        cur.applyWindow25z(), cur.window25zType(),
                        nextApply, cur.ss7dCarportAlternate());
                if (nextApply) ctx.markCategorySelected(ITrainsCategory.APPEARANCE);
                ctx.requestRebuild();
            }));
            ctx.addWidget(AquaButton.silver(x + 22, rowY + 12, w - 22, 18,
                    Component.translatable(app.ss7dCarportAlternate()
                                    ? "gui.hexie.itrains.appearance_ss7d_alt"
                                    : "gui.hexie.itrains.appearance_ss7d_def",
                            draft.counts.ss7dCarport()),
                    b -> {
                        AppearanceData cur = draft.appearance;
                        draft.appearance = new AppearanceData(cur.applyMid25z(), cur.mid25zType(),
                                cur.applyWindow25z(), cur.window25zType(),
                                true, !cur.ss7dCarportAlternate());
                        ctx.markCategorySelected(ITrainsCategory.APPEARANCE);
                        ctx.requestRebuild();
                    }));
        }
    }

    @Override
    public void renderLabels(GuiGraphics gui, ITrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        ITrainsDraftState draft = ctx.draft();
        int rowY = cy;
        int col = AquaTheme.TEXT_PRIMARY;
        if (draft.counts.mid25z() > 0) {
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.appearance_25z_mid"), cx, rowY + 2, col);
            rowY += 36;
        }
        if (draft.counts.window25z() > 0) {
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.appearance_25z_win"), cx, rowY + 2, col);
            rowY += 36;
        }
        if (draft.counts.ss7dCarport() > 0) {
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.appearance_ss7d"), cx, rowY + 2, col);
        }
    }
}
