package willow.train.hexie.ui.screens.itrains.pane;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.data.CarriageTypeData;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;
import willow.train.hexie.ui.screens.itrains.aqua.AquaButton;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/** Editing pane for legacy CarriageTypeSignEntity (车型/车号) with live graphic preview. */
public final class CarriageTypePane implements iTrainsCategoryPane {
    private EditBox ctChs, ctPinyin, ctAbbr, ctSub, ctNum, ctColor, ctRandMin, ctRandMax;

    private static int previewHeight(iTrainsPaneContext ctx) {
        return ctx.isCompact() ? 24 : 30;
    }

    @Override
    public void clearRefs() {
        ctChs = ctPinyin = ctAbbr = ctSub = ctNum = ctColor = ctRandMin = ctRandMax = null;
    }

    @Override
    public void build(iTrainsPaneContext ctx, int x, int y, int w) {
        iTrainsDraftState draft = ctx.draft();
        int half = (w - 6) / 2;
        boolean compact = ctx.isCompact();
        int y0 = y + previewHeight(ctx) + 4;
        int boxH = compact ? 14 : 15;
        int row1 = y0 + 9;
        int row2 = y0 + (compact ? 34 : 36);
        int row3 = y0 + (compact ? 51 : 55);
        int row4 = y0 + (compact ? 77 : 82);
        int row5 = y0 + (compact ? 94 : 101);

        ctChs = ctx.addBox(x, row1, half, boxH, draft.carriageType.typeChs(), 64);
        ctPinyin = ctx.addBox(x + half + 6, row1, half, boxH, draft.carriageType.typePinyin(), 64);
        ctAbbr = ctx.addBox(x, row2, half / 2, boxH, draft.carriageType.typeAbbr(), 32);
        ctSub = ctx.addBox(x + half / 2 + 4, row2, half / 2 - 4, boxH, draft.carriageType.subType(), 32);
        ctNum = ctx.addBox(x + half + 6, row2, half - 46, boxH, draft.carriageType.number(), 32);

        ctx.addWidget(AquaButton.silver(x + w - 40, row2, 40, boxH, Component.translatable("gui.hexie.itrains.random_btn"), b -> {
            ctx.flushActive();
            String code = ctAbbr.getValue().isBlank() ? iTrainsPresets.RANDOM_TYPE_CODES[draft.randomCodeIndex] : ctAbbr.getValue();
            int min = iTrainsPaneContext.parseIntSafe(draft.randomMinStr, 300000);
            int max = iTrainsPaneContext.parseIntSafe(draft.randomMaxStr, 399999);
            String gen = iTrainsPresets.generateRandomNumber(code, min, max, ctx.random());
            ctNum.setValue(gen);
            CarriageTypeData cur = draft.carriageType;
            draft.carriageType = new CarriageTypeData(cur.typeChs(), cur.typePinyin(),
                    cur.typeAbbr(), cur.subType(), gen, cur.color(), cur.applyMirror(), cur.mirror());
        }));

        ctx.addWidget(AquaButton.toolbar(x, row3, 34, boxH, Component.literal(iTrainsPresets.RANDOM_TYPE_CODES[draft.randomCodeIndex]), b -> {
            ctx.flushActive();
            draft.randomCodeIndex = (draft.randomCodeIndex + 1) % iTrainsPresets.RANDOM_TYPE_CODES.length;
            ctx.requestRebuild();
        }));
        ctx.addWidget(AquaButton.silver(x + 36, row3, 44, boxH, Component.translatable("gui.hexie.itrains.random_by_code"), b -> {
            ctx.flushActive();
            String code = iTrainsPresets.RANDOM_TYPE_CODES[draft.randomCodeIndex];
            String gen = iTrainsPresets.generateRandomNumber(code, 300000, 399999, ctx.random());
            ctNum.setValue(gen);
            CarriageTypeData cur = draft.carriageType;
            draft.carriageType = new CarriageTypeData(cur.typeChs(), cur.typePinyin(),
                    cur.typeAbbr(), cur.subType(), gen, cur.color(), cur.applyMirror(), cur.mirror());
        }));
        ctRandMin = ctx.addBox(x + 84, row3, 56, boxH, draft.randomMinStr, 12);
        ctRandMax = ctx.addBox(x + 144, row3, 56, boxH, draft.randomMaxStr, 12);
        ctx.addWidget(AquaButton.silver(x + 204, row3, Math.max(44, w - 204), boxH, Component.translatable("gui.hexie.itrains.random_range"), b -> {
            ctx.flushActive();
            int min = iTrainsPaneContext.parseIntSafe(ctRandMin.getValue(), 300000);
            int max = iTrainsPaneContext.parseIntSafe(ctRandMax.getValue(), 399999);
            String gen = iTrainsPresets.generateRandomNumber("", min, max, ctx.random());
            ctNum.setValue(gen);
        }));

        ctColor = ctx.addBox(x, row4, 96, boxH, iTrainsPresets.formatHexColor(draft.carriageType.color()), 16);
        int swH = Math.min(14, boxH);
        ctx.addColorSwatch(new ColorSwatchSpot(
                x + 100, row4 + Math.max(0, (boxH - swH) / 2), 14, swH, true,
                () -> ctColor != null ? iTrainsPresets.parseColor(ctColor.getValue(), draft.carriageType.color()) : draft.carriageType.color(),
                rgb -> {
                    if (ctColor != null) ctColor.setValue(iTrainsPresets.formatHexColor(rgb));
                    CarriageTypeData cur = draft.carriageType;
                    draft.carriageType = new CarriageTypeData(cur.typeChs(), cur.typePinyin(),
                            cur.typeAbbr(), cur.subType(), cur.number(), rgb, cur.applyMirror(), cur.mirror());
                }));

        ctx.addWidget(AquaButton.toggle(x + 118, row4, 86, boxH,
                Component.translatable(draft.carriageType.applyMirror()
                        ? "gui.hexie.itrains.sync_mirror_on" : "gui.hexie.itrains.sync_mirror_off"),
                draft.carriageType.applyMirror(),
                b -> {
                    ctx.flushActive();
                    CarriageTypeData cur = draft.carriageType;
                    draft.carriageType = new CarriageTypeData(cur.typeChs(), cur.typePinyin(),
                            cur.typeAbbr(), cur.subType(), cur.number(), cur.color(), !cur.applyMirror(), cur.mirror());
                    ctx.requestRebuild();
                }));

        AquaButton mirrorBtn = AquaButton.silver(x + 208, row4, Math.max(56, w - 208), boxH,
                Component.translatable(draft.carriageType.mirror()
                        ? "gui.hexie.itrains.mirror_right" : "gui.hexie.itrains.mirror_left"),
                b -> {
                    ctx.flushActive();
                    CarriageTypeData cur = draft.carriageType;
                    draft.carriageType = new CarriageTypeData(cur.typeChs(), cur.typePinyin(),
                            cur.typeAbbr(), cur.subType(), cur.number(), cur.color(), cur.applyMirror(), !cur.mirror());
                    ctx.requestRebuild();
                });
        mirrorBtn.active = draft.carriageType.applyMirror();
        ctx.addWidget(mirrorBtn);

        ctx.addColorPresetRow(x, row5, w, color -> {
            if (ctColor != null) ctColor.setValue(iTrainsPresets.formatHexColor(color));
            CarriageTypeData cur = draft.carriageType;
            draft.carriageType = new CarriageTypeData(cur.typeChs(), cur.typePinyin(),
                    cur.typeAbbr(), cur.subType(), cur.number(), color, cur.applyMirror(), cur.mirror());
        });
    }

    @Override
    public void flush(iTrainsDraftState draft) {
        if (ctChs == null) return;
        draft.randomMinStr = ctRandMin != null ? ctRandMin.getValue() : draft.randomMinStr;
        draft.randomMaxStr = ctRandMax != null ? ctRandMax.getValue() : draft.randomMaxStr;
        draft.carriageType = new CarriageTypeData(
                ctChs.getValue(), ctPinyin.getValue(), ctAbbr.getValue(), ctSub.getValue(),
                ctNum.getValue(), iTrainsPresets.parseColor(ctColor.getValue(), draft.carriageType.color()),
                draft.carriageType.applyMirror(), draft.carriageType.mirror());
    }

    @Override
    public void renderBg(GuiGraphics gui, iTrainsPaneContext ctx, int mouseX, int mouseY) {
        CarriageTypeData ct = ctx.draft().carriageType;
        String chs = ctChs != null ? ctChs.getValue() : ct.typeChs();
        String py = ctPinyin != null ? ctPinyin.getValue() : ct.typePinyin();
        String abbr = ctAbbr != null ? ctAbbr.getValue() : ct.typeAbbr();
        String sub = ctSub != null ? ctSub.getValue() : ct.subType();
        String num = ctNum != null ? ctNum.getValue() : ct.number();
        int rgb = ctColor != null ? iTrainsPresets.parseColor(ctColor.getValue(), ct.color()) : ct.color();
        boolean mirrored = ct.applyMirror() && ct.mirror();

        CarriageSignPreviews.renderCarriageTypePreview(
                gui, ctx.font(), ctx.contentX(), ctx.contentY(), ctx.contentW(), previewHeight(ctx),
                chs, py, abbr, sub, num, rgb, mirrored);
    }

    @Override
    public void renderLabels(GuiGraphics gui, iTrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        int half = (cw - 6) / 2;
        boolean compact = ctx.isCompact();
        int y0 = cy + previewHeight(ctx) + 4;
        int row2Lbl = y0 + (compact ? 25 : 27);
        int row4Lbl = y0 + (compact ? 68 : 73);
        int col = AquaTheme.TEXT_PRIMARY;
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs"), cx, y0, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs_py"), cx + half + 6, y0, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_abbr"), cx, row2Lbl, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.carriage_type_sign_edit_menu.sub_type"), cx + half / 2 + 4, row2Lbl, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("container.hexie.carriage_type_sign_edit_menu.no"), cx + half + 6, row2Lbl, col);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.color_label"), cx, row4Lbl, col);
    }
}
