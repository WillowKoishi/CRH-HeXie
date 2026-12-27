package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsTemplateModel.EndFace25gData;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** Editing pane for 25G DC600V end-face markings (基本参数 / A1-A5厂修 + 路徽预览). */
public final class EndFace25gPane implements ITrainsCategoryPane {
    private static final ResourceLocation EMBLEM_25G_TEXTURE =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/block/carriage25/25g/endface/railway_emblem.png");
    private static final int[] COLOR_PRESETS = {
            EndFace25gData.DEFAULT_RED,
            0xE83008,
            0xFFFF01,
            0xF5F5F5,
            0x0056CC,
            0x181818
    };
    private static final String[] REPAIR_ROWS = { "A1", "A2", "A3", "A4", "A5" };

    private EditBox efDepot, efCapacity, efTare, efLoad, efTotalLen, efConvLen, efColor;
    private int firstVisibleEnd;
    private final List<EditBox> efEndNumbers = new ArrayList<>();
    private final EditBox[] efRepairDates = new EditBox[EndFace25gData.REPAIR_ROWS];
    private final EditBox[] efRepairUnits = new EditBox[EndFace25gData.REPAIR_ROWS];

    @Override
    public void clearRefs() {
        efDepot = efCapacity = efTare = efLoad = efTotalLen = efConvLen = efColor = null;
        efEndNumbers.clear();
        Arrays.fill(efRepairDates, null);
        Arrays.fill(efRepairUnits, null);
    }

    private static int endFaceCount(ITrainsDraftState draft) {
        return Math.max(1, Math.max(draft.counts.endFace25g(), draft.endFace25g.endNumbers().size()));
    }

    private static void turnPage(ITrainsPaneContext ctx, int offset) {
        ctx.flushActive();
        ctx.draft().endFaceOffset = offset;
        ctx.requestRebuild();
    }

    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {
        ITrainsDraftState draft = ctx.draft();
        EndFace25gData ef = draft.endFace25g;
        int half = (w - 6) / 2;
        boolean compact = ctx.isCompact();
        int tabH = compact ? 15 : 16;

        ctx.addWidget(AquaButton.toggle(x, y, half, tabH,
                Component.translatable("gui.hexie.carriage25g_endface.section.params"),
                draft.endFaceSubTab == 0,
                b -> {
                    if (draft.endFaceSubTab != 0) {
                        ctx.flushActive();
                        draft.endFaceSubTab = 0;
                        ctx.requestRebuild();
                    }
                }));

        ctx.addWidget(AquaButton.toggle(x + half + 6, y, half, tabH,
                Component.translatable("gui.hexie.carriage25g_endface.section.repairs"),
                draft.endFaceSubTab == 1,
                b -> {
                    if (draft.endFaceSubTab != 1) {
                        ctx.flushActive();
                        draft.endFaceSubTab = 1;
                        ctx.requestRebuild();
                    }
                }));

        if (draft.endFaceSubTab == 0) {
            int row1 = y + (compact ? 26 : 30);
            int stride = compact ? 24 : 27;
            int boxH = compact ? 14 : 15;
            int colRowY = row1 + stride * 4 + (compact ? 1 : 2);
            int swatchH = compact ? 15 : 16;

            efDepot = ctx.addHintBox(x, row1, half, boxH, ef.depot(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efCapacity = ctx.addHintBox(x + half + 6, row1, half, boxH, ef.capacity(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efTare = ctx.addHintBox(x, row1 + stride, half, boxH, ef.tareWeight(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efLoad = ctx.addHintBox(x + half + 6, row1 + stride, half, boxH, ef.loadWeight(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efTotalLen = ctx.addHintBox(x, row1 + stride * 2, half, boxH, ef.totalLength(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efConvLen = ctx.addHintBox(x + half + 6, row1 + stride * 2, half, boxH, ef.conversionLength(), EndFace25gData.MAX_FIELD_LEN, "xxx");

            int endCount = endFaceCount(draft);
            boolean paged = endCount > 4;
            int inset = paged ? 22 : 0;
            int columns = paged ? Math.max(1, (w - inset * 2) / 68) : endCount;
            int start = Math.clamp(draft.endFaceOffset, 0, endCount - 1) / columns * columns;
            draft.endFaceOffset = start;
            firstVisibleEnd = start;
            int gap = 6;
            int endBoxW = endCount == 1 ? half : (w - inset * 2 - gap * (columns - 1)) / columns;
            int endY = row1 + stride * 3;
            if (start > 0) {
                ctx.addWidget(AquaButton.toolbar(x, endY, 18, boxH, Component.literal("<"),
                        b -> turnPage(ctx, start - columns)));
            }
            if (endCount - start > columns) {
                ctx.addWidget(AquaButton.toolbar(x + w - 18, endY, 18, boxH, Component.literal(">"),
                        b -> turnPage(ctx, start + columns)));
            }
            for (int i = 0; i < Math.min(columns, endCount - start); i++) {
                efEndNumbers.add(ctx.addHintBox(x + inset + i * (endBoxW + gap), endY, endBoxW, boxH,
                        ef.endNumberFor(start + i), EndFace25gData.MAX_FIELD_LEN, "xxx"));
            }

            efColor = ctx.addBox(x, colRowY, 54, swatchH, ITrainsPresets.formatHexColor(ef.emblemColor()), 12);
            IntSupplier efColorGetter = () -> efColor != null
                    ? ITrainsPresets.parseColor(efColor.getValue(), draft.endFace25g.emblemColor())
                    : draft.endFace25g.emblemColor();
            IntConsumer efColorSetter = rgb -> {
                if (efColor != null) efColor.setValue(ITrainsPresets.formatHexColor(rgb));
                EndFace25gData cur = draft.endFace25g;
                draft.endFace25g = new EndFace25gData(
                        cur.depot(), cur.capacity(), cur.tareWeight(),
                        cur.loadWeight(), cur.totalLength(), cur.conversionLength(),
                        cur.repairDates(), cur.repairUnits(), rgb, cur.endNumbers());
            };
            ctx.addColorSwatch(new ITrainsPaneContext.ColorSwatchSpot(
                    x + 57, colRowY + Math.max(0, (swatchH - 14) / 2), 14, Math.min(14, swatchH), true,
                    efColorGetter, efColorSetter));
            int ex = x + w - 24;
            int ey = compact ? colRowY - 9 : colRowY - 6;
            ctx.addColorSwatch(new ITrainsPaneContext.ColorSwatchSpot(ex - 2, ey - 2, 24, 27, false, efColorGetter, efColorSetter));

            int presetStart = x + 75;
            for (int i = 0; i < COLOR_PRESETS.length; i++) {
                final int preset = COLOR_PRESETS[i];
                ctx.addWidget(AquaButton.toolbar(presetStart + i * 18, colRowY, 16, swatchH, Component.empty(), b -> {
                    if (efColor != null) efColor.setValue(ITrainsPresets.formatHexColor(preset));
                    ctx.flushActive();
                    EndFace25gData cur = draft.endFace25g;
                    draft.endFace25g = new EndFace25gData(
                            cur.depot(), cur.capacity(), cur.tareWeight(),
                            cur.loadWeight(), cur.totalLength(), cur.conversionLength(),
                            cur.repairDates(), cur.repairUnits(), preset, cur.endNumbers());
                }));
            }
        } else {
            int dateW = Math.max(70, (w - 28) * 3 / 5);
            int unitW = Math.max(50, w - 28 - dateW);
            int startY = y + (compact ? 27 : 34);
            int stride = compact ? 19 : 21;
            int boxH = compact ? 15 : 16;
            for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
                int rowY = startY + i * stride;
                efRepairDates[i] = ctx.addBox(x + 22, rowY, dateW, boxH,
                        ef.repairDates().get(i), EndFace25gData.MAX_FIELD_LEN);
                efRepairUnits[i] = ctx.addBox(x + 28 + dateW, rowY, unitW, boxH,
                        ef.repairUnits().get(i), EndFace25gData.MAX_FIELD_LEN);
            }
        }
    }

    @Override
    public void flush(ITrainsDraftState draft) {
        EndFace25gData cur = draft.endFace25g;
        if (draft.endFaceSubTab == 0 && efDepot != null) {
            List<String> updatedEnds = new ArrayList<>(cur.endNumbers());
            while (updatedEnds.size() < firstVisibleEnd + efEndNumbers.size()) updatedEnds.add("");
            for (int i = 0; i < efEndNumbers.size(); i++) {
                updatedEnds.set(firstVisibleEnd + i, efEndNumbers.get(i).getValue());
            }
            int col = efColor != null
                    ? ITrainsPresets.parseColor(efColor.getValue(), cur.emblemColor())
                    : cur.emblemColor();
            draft.endFace25g = new EndFace25gData(
                    efDepot.getValue(), efCapacity.getValue(), efTare.getValue(),
                    efLoad.getValue(), efTotalLen.getValue(), efConvLen.getValue(),
                    cur.repairDates(), cur.repairUnits(), col, updatedEnds);
        } else if (draft.endFaceSubTab == 1 && efRepairDates[0] != null) {
            List<String> dates = new ArrayList<>(EndFace25gData.REPAIR_ROWS);
            List<String> units = new ArrayList<>(EndFace25gData.REPAIR_ROWS);
            for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
                dates.add(efRepairDates[i] != null ? efRepairDates[i].getValue() : cur.repairDates().get(i));
                units.add(efRepairUnits[i] != null ? efRepairUnits[i].getValue() : cur.repairUnits().get(i));
            }
            draft.endFace25g = new EndFace25gData(
                    cur.depot(), cur.capacity(), cur.tareWeight(),
                    cur.loadWeight(), cur.totalLength(), cur.conversionLength(),
                    dates, units, cur.emblemColor(), cur.endNumbers());
        }
    }

    @Override
    public void renderOverlay(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {
        ITrainsDraftState draft = ctx.draft();
        if (draft.endFaceSubTab != 0) return;

        int cx = ctx.contentX();
        int cy = ctx.contentY();
        int cw = ctx.contentW();
        boolean compact = ctx.isCompact();
        int row1 = cy + (compact ? 26 : 30);
        int stride = compact ? 24 : 27;
        int colRowY = row1 + stride * 4 + (compact ? 1 : 2);
        int swatchH = compact ? 15 : 16;

        int currentCol = efColor != null
                ? ITrainsPresets.parseColor(efColor.getValue(), draft.endFace25g.emblemColor())
                : draft.endFace25g.emblemColor();
        int presetStart = cx + 75;
        for (int i = 0; i < COLOR_PRESETS.length; i++) {
            int sx = presetStart + i * 18;
            int sy = colRowY;
            gui.fill(sx + 2, sy + 2, sx + 14, sy + swatchH - 2, 0xFF000000 | COLOR_PRESETS[i]);
            gui.renderOutline(sx + 2, sy + 2, 12, swatchH - 4, 0x44000000);
            if (currentCol == COLOR_PRESETS[i]) {
                gui.renderOutline(sx - 1, sy - 1, 18, swatchH + 2, AquaTheme.AQUA_BLUE);
                gui.renderOutline(sx, sy, 16, swatchH, 0xFFFFFFFF);
            }
        }

        int ex = cx + cw - 24;
        int ey = compact ? colRowY - 9 : colRowY - 6;
        boolean hoverEmblem = !ctx.isColorPickerOpen()
                && mouseX >= ex - 2 && mouseX < ex + 22 && mouseY >= ey - 2 && mouseY < ey + 25;
        gui.fill(ex - 2, ey - 2, ex + 22, ey + 25, 0xFF28313E);
        gui.renderOutline(ex - 2, ey - 2, 24, 27, hoverEmblem ? AquaTheme.AQUA_BLUE : 0xFF8B95A3);
        gui.hLine(ex - 1, ex + 20, ey + 25, 0xCCFFFFFF);
        float r = ((currentCol >> 16) & 0xFF) / 255f;
        float g = ((currentCol >> 8) & 0xFF) / 255f;
        float b = (currentCol & 0xFF) / 255f;
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(r, g, b, 1f);
        gui.blit(EMBLEM_25G_TEXTURE, ex, ey, 0f, 0f, 20, 23, 20, 23);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
    }

    @Override
    public void renderLabels(GuiGraphics gui, ITrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        ITrainsDraftState draft = ctx.draft();
        int half = (cw - 6) / 2;
        boolean compact = ctx.isCompact();
        int labelCol = AquaTheme.TEXT_PRIMARY;
        int hintCol = AquaTheme.TEXT_SECONDARY;

        if (draft.endFaceSubTab == 0) {
            int lbl1 = cy + (compact ? 17 : 20);
            int stride = compact ? 24 : 27;
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage25g_endface.depot"), cx, lbl1, labelCol);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage25g_endface.capacity"), cx + half + 6, lbl1, labelCol);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage25g_endface.tare"), cx, lbl1 + stride, labelCol);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage25g_endface.load"), cx + half + 6, lbl1 + stride, labelCol);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage25g_endface.total_length"), cx, lbl1 + stride * 2, labelCol);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage25g_endface.conv_length"), cx + half + 6, lbl1 + stride * 2, labelCol);

            int endCount = endFaceCount(draft);
            for (int i = 0; i < efEndNumbers.size(); i++) {
                Component endLabel = endCount == 1
                        ? Component.translatable("gui.hexie.carriage25g_endface.end_number")
                        : Component.translatable("gui.hexie.itrains.endface_25g_end_n", firstVisibleEnd + i + 1);
                AquaTheme.drawText(gui, ctx.font(), endLabel, efEndNumbers.get(i).getX(), lbl1 + stride * 3, labelCol);
            }
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage25g_endface.emblem_color"),
                    cx, lbl1 + stride * 4 + (compact ? 1 : 2), labelCol);
        } else {
            int dateW = Math.max(70, (cw - 28) * 3 / 5);
            int hdrY = cy + (compact ? 18 : 23);
            int startY = cy + (compact ? 30 : 38);
            int stride = compact ? 19 : 21;
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage25g_endface.repair_date"), cx + 22, hdrY, hintCol);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage25g_endface.repair_unit"), cx + 28 + dateW, hdrY, hintCol);
            for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
                AquaTheme.drawText(gui, ctx.font(), REPAIR_ROWS[i], cx + 2, startY + i * stride, 0xFFB82925);
            }
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage25g_endface.empty_hint"),
                    cx, cy + (compact ? 124 : 144), hintCol);
        }
    }
}
