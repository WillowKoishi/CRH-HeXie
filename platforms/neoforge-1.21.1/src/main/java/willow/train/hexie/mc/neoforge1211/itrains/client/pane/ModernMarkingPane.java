package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsTemplateModel.ModernMarkingData;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** Editing pane for VehicleMarkings (车体标牌: 25系五段式 / 动车三段式). */
public final class ModernMarkingPane implements ITrainsCategoryPane {
    private EditBox mmChs, mmPinyin, mmAbbr, mmSub, mmNum, mmLegNum, mmLegChs, mmLegEng, mmColor;

    @Override
    public void clearRefs() {
        mmChs = mmPinyin = mmAbbr = mmSub = mmNum = mmLegNum = mmLegChs = mmLegEng = mmColor = null;
    }

    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {
        ITrainsDraftState draft = ctx.draft();
        ModernMarkingData mm = draft.modernMarking;
        int half = (w - 6) / 2;

        ctx.addWidget(AquaButton.silver(x, y, 148, 16,
                Component.translatable(mm.type25zMode() ? "gui.hexie.itrains.mode_25z" : "gui.hexie.itrains.mode_emu"),
                b -> {
                    ctx.flushActive();
                    ModernMarkingData cur = draft.modernMarking;
                    draft.modernMarking = new ModernMarkingData(
                            !cur.type25zMode(),
                            cur.typeChs(), cur.typePinyin(), cur.typeAbbr(), cur.subType(), cur.number(),
                            cur.legacyNumber(), cur.legacyChinese(), cur.legacyEnglish(),
                            cur.color(), cur.descriptionLeft());
                    ctx.requestRebuild();
                }));

        ctx.addWidget(AquaButton.silver(x + 154, y, Math.max(90, w - 154), 16,
                Component.translatable(mm.descriptionLeft() ? "gui.hexie.itrains.desc_left" : "gui.hexie.itrains.desc_right"),
                b -> {
                    ctx.flushActive();
                    ModernMarkingData cur = draft.modernMarking;
                    draft.modernMarking = new ModernMarkingData(
                            cur.type25zMode(),
                            cur.typeChs(), cur.typePinyin(), cur.typeAbbr(), cur.subType(), cur.number(),
                            cur.legacyNumber(), cur.legacyChinese(), cur.legacyEnglish(),
                            cur.color(), !cur.descriptionLeft());
                    ctx.requestRebuild();
                }));

        if (mm.type25zMode()) {
            mmChs = ctx.addTextBox(x, y + 30, half, 16, mm.typeChs(), 64);
            mmPinyin = ctx.addTextBox(x + half + 6, y + 30, half, 16, mm.typePinyin(), 64);
            mmAbbr = ctx.addTextBox(x, y + 58, half / 2, 16, mm.typeAbbr(), 32);
            mmSub = ctx.addTextBox(x + half / 2 + 4, y + 58, half / 2 - 4, 16, mm.subType(), 32);
            mmNum = ctx.addTextBox(x + half + 6, y + 58, half - 46, 16, mm.number(), 32);
            ctx.addWidget(AquaButton.silver(x + w - 40, y + 58, 40, 16, Component.translatable("gui.hexie.itrains.random_btn"), b -> {
                ctx.flushActive();
                String code = mmAbbr.getValue().isBlank() ? "YZ" : mmAbbr.getValue();
                String gen = ITrainsPresets.generateRandomNumber(code, 300000, 399999, ctx.random());
                mmNum.setValue(gen);
            }));
        } else {
            mmLegNum = ctx.addTextBox(x, y + 28, w, 16, mm.legacyNumber(), 64);
            mmLegChs = ctx.addTextBox(x, y + 56, half, 16, mm.legacyChinese(), 64);
            mmLegEng = ctx.addTextBox(x + half + 6, y + 56, half, 16, mm.legacyEnglish(), 64);
        }

        mmColor = ctx.addBox(x, y + 88, 108, 16, ITrainsPresets.formatHexColor(mm.color()), 16);
        ctx.addColorSwatch(new ITrainsPaneContext.ColorSwatchSpot(
                x + 112, y + 89, 14, 14, true,
                () -> mmColor != null ? ITrainsPresets.parseColor(mmColor.getValue(), draft.modernMarking.color()) : draft.modernMarking.color(),
                rgb -> {
                    if (mmColor != null) mmColor.setValue(ITrainsPresets.formatHexColor(rgb));
                    ModernMarkingData cur = draft.modernMarking;
                    draft.modernMarking = new ModernMarkingData(
                            cur.type25zMode(),
                            cur.typeChs(), cur.typePinyin(), cur.typeAbbr(), cur.subType(), cur.number(),
                            cur.legacyNumber(), cur.legacyChinese(), cur.legacyEnglish(),
                            rgb, cur.descriptionLeft());
                }));
        ctx.addColorPresetRow(x, y + 112, w, color -> {
            if (mmColor != null) mmColor.setValue(ITrainsPresets.formatHexColor(color));
            ModernMarkingData cur = draft.modernMarking;
            draft.modernMarking = new ModernMarkingData(
                    cur.type25zMode(),
                    cur.typeChs(), cur.typePinyin(), cur.typeAbbr(), cur.subType(), cur.number(),
                    cur.legacyNumber(), cur.legacyChinese(), cur.legacyEnglish(),
                    color, cur.descriptionLeft());
        });
    }

    @Override
    public void flush(ITrainsDraftState draft) {
        ModernMarkingData cur = draft.modernMarking;
        if (cur.type25zMode() && mmChs != null) {
            draft.modernMarking = new ModernMarkingData(
                    true, mmChs.getValue(), mmPinyin.getValue(), mmAbbr.getValue(),
                    mmSub.getValue(), mmNum.getValue(),
                    cur.legacyNumber(), cur.legacyChinese(), cur.legacyEnglish(),
                    ITrainsPresets.parseColor(mmColor.getValue(), cur.color()),
                    cur.descriptionLeft());
        } else if (!cur.type25zMode() && mmLegNum != null) {
            draft.modernMarking = new ModernMarkingData(
                    false, cur.typeChs(), cur.typePinyin(), cur.typeAbbr(), cur.subType(), cur.number(),
                    mmLegNum.getValue(), mmLegChs.getValue(), mmLegEng.getValue(),
                    ITrainsPresets.parseColor(mmColor.getValue(), cur.color()),
                    cur.descriptionLeft());
        }
    }

    @Override
    public void renderLabels(GuiGraphics gui, ITrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        int half = (cw - 6) / 2;
        int col = AquaTheme.TEXT_PRIMARY;
        if (ctx.draft().modernMarking.type25zMode()) {
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs"), cx, cy + 20, col);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs_py"), cx + half + 6, cy + 20, col);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_abbr"), cx, cy + 48, col);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.carriage_type_sign_edit_menu.sub_type"), cx + half / 2 + 4, cy + 48, col);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.carriage_type_sign_edit_menu.no"), cx + half + 6, cy + 48, col);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.color_label"), cx, cy + 78, col);
        } else {
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage_marking.number"), cx, cy + 18, col);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage_marking.chinese"), cx, cy + 46, col);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage_marking.english"), cx + half + 6, cy + 46, col);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.color_label"), cx, cy + 78, col);
        }
    }
}
