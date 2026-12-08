package willow.train.hexie.mc.forge1201.itrains.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.forge1201.base.client.AquaColorPicker;
import willow.train.hexie.mc.forge1201.base.client.AquaTheme;
import willow.train.hexie.mc.forge1201.itrains.ITrainsSnapshot;
import willow.train.hexie.mc.forge1201.itrains.StaticITrainsService;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.PassengerCarriageNumber;
import willow.train.hexie.signage.SignageSurfaceEmitter;

/**
 * Authentic Mac OS X Aqua (2001–2010 iTunes/Finder style) multi-pane {@code iTrains} batch editor:
 * <ul>
 *   <li>Draggable Aqua window chrome with traffic-light close button, Finder sidebar, and inset footer.</li>
 *   <li>Overview + 7 Z8 Signage panes (车种车型, 水牌方向牌, 车厢号牌, 最高限速牌, 车体涂装标识, 面板文字, 电子车厢号)
 *       plus extensible `:core` {@code PanelFacet} summary tab.</li>
 *   <li>Per-category apply mask checkboxes, authentic railway color swatches + floating HSV {@link AquaColorPicker},
 *       authentic railway serial generator, and live 3D/vector sign preview rendered purely via API-6 Channel D+B.</li>
 *   <li>ZERO {@code dev.hexie.renderer.*}, ZERO {@code VertexConsumer}.</li>
 * </ul>
 */
public final class ITrainsScreen extends Screen {
    private enum Pane {
        OVERVIEW("概览", 0),
        CARRIAGE_TYPE("车种车型", ITrainsSnapshot.MASK_CARRIAGE_TYPE),
        LACQUERED_BOARD("水牌方向牌", ITrainsSnapshot.MASK_LACQUERED_BOARD),
        CARRIAGE_NO("车厢号牌", ITrainsSnapshot.MASK_CARRIAGE_NO),
        TRAIN_SPEED("最高限速牌", ITrainsSnapshot.MASK_TRAIN_SPEED),
        MODERN_MARKING("车体标识", ITrainsSnapshot.MASK_MODERN_MARKING),
        PANEL_TEXT("面板文字", ITrainsSnapshot.MASK_PANEL_TEXT),
        ELECTRONIC_NUMBER("电子车厢号", ITrainsSnapshot.MASK_ELECTRONIC_NUMBER),
        EXTRA_FACETS("扩展面板", 0);

        final String label;
        final int maskBit;
        Pane(String label, int maskBit) { this.label = label; this.maskBit = maskBit; }
    }

    private record SwatchSpot(int x, int y, int w, int h, int rgb, IntConsumer setter) {
        boolean contains(double mx, double my) { return mx >= x && mx <= x + w && my >= y && my <= y + h; }
    }

    private static final int WIN_W = 464;
    private static final int WIN_H = 294;
    private static final int SIDEBAR_W = 132;
    private static final int HEADER_H = 24;
    private static final int FOOTER_H = 26;
    private static final int SAFE_MARGIN = 6;

    private static final int[] RAILWAY_COLOR_PRESETS = {
            0xFFFF01, 0xFFFF00, 0xE83018, 0x0056CC, 0x60A0B0, 0x072566, 0x0C0C0C, 0xFFFFFF
    };

    private final ITrainsSnapshot initial;
    private final Random random = new Random();

    // Mutable draft state initialized from snapshot
    private final String[] ctFields = new String[5];
    private int ctColor;
    private final String[] lbFields = new String[6];
    private int lbBgColor, lbFgColor, lbBeltColor;
    private String cnText;
    private int cnColor;
    private String tsText;
    private int tsColor;
    private boolean markingSeries25;
    private final String[] mm25Fields = new String[5];
    private final String[] mmEmuFields = new String[3];
    private int markingColor;
    private boolean markingDescLeft;
    private String panelText;
    private float panelTextSize;
    private String electronicNo;

    private int applyMask;
    private Pane activePane = Pane.OVERVIEW;
    private long previewRev = 1L;
    private String statusText = "";
    private int statusColor = AquaTheme.AQUA_GREEN;

    // Window drag state
    private int winX, winY;
    private boolean hasCustomPos;
    private boolean draggingWindow;
    private double dragOffX, dragOffY;

    // Interactive color spots & floating HSV color picker
    private final List<SwatchSpot> swatchSpots = new ArrayList<>();
    private AquaColorPicker colorPicker;

    public ITrainsScreen(ITrainsSnapshot snapshot) {
        super(Component.literal("iTrains · 车厢统一管理"));
        this.initial = snapshot;
        for (int i = 0; i < 5; i++) ctFields[i] = safe(snapshot.carriageTypeFields(), i);
        this.ctColor = snapshot.carriageTypeColor() & 0xFFFFFF;
        for (int i = 0; i < 6; i++) lbFields[i] = safe(snapshot.lacqueredFields(), i);
        this.lbBgColor = snapshot.lacqueredBgColor() & 0xFFFFFF;
        this.lbFgColor = snapshot.lacqueredFgColor() & 0xFFFFFF;
        this.lbBeltColor = snapshot.lacqueredBeltFgColor() & 0xFFFFFF;
        this.cnText = snapshot.carriageNoText() == null ? "" : snapshot.carriageNoText();
        this.cnColor = snapshot.carriageNoColor() & 0xFFFFFF;
        this.tsText = snapshot.trainSpeedText() == null ? "" : snapshot.trainSpeedText();
        this.tsColor = snapshot.trainSpeedColor() & 0xFFFFFF;
        this.markingSeries25 = snapshot.markingSeries25();
        for (int i = 0; i < 5; i++) mm25Fields[i] = safe(snapshot.markingSeries25Fields(), i);
        for (int i = 0; i < 3; i++) mmEmuFields[i] = safe(snapshot.markingEmuFields(), i);
        this.markingColor = snapshot.markingColor() & 0xFFFFFF;
        this.markingDescLeft = snapshot.markingDescLeft();
        this.panelText = snapshot.panelText() == null ? "" : snapshot.panelText();
        this.panelTextSize = Math.max(1.0f, Math.min(16.0f, snapshot.panelTextSize() <= 0f ? 4.0f : snapshot.panelTextSize()));
        this.electronicNo = snapshot.electronicCarriageNumber() == null ? "" : snapshot.electronicCarriageNumber();
        this.applyMask = defaultMask(snapshot);
    }

    private static int defaultMask(ITrainsSnapshot s) {
        int m = 0;
        if (s.carriageTypeCount() > 0) m |= ITrainsSnapshot.MASK_CARRIAGE_TYPE;
        if (s.lacqueredBoardCount() > 0) m |= ITrainsSnapshot.MASK_LACQUERED_BOARD;
        if (s.carriageNoCount() > 0) m |= ITrainsSnapshot.MASK_CARRIAGE_NO;
        if (s.trainSpeedCount() > 0) m |= ITrainsSnapshot.MASK_TRAIN_SPEED;
        if (s.modernMarkingCount() > 0) m |= ITrainsSnapshot.MASK_MODERN_MARKING;
        if (s.panelTextCount() > 0) m |= ITrainsSnapshot.MASK_PANEL_TEXT;
        if (s.electronicNumberCount() > 0) m |= ITrainsSnapshot.MASK_ELECTRONIC_NUMBER;
        return m;
    }

    private int targetCount(Pane p) {
        return switch (p) {
            case CARRIAGE_TYPE -> initial.carriageTypeCount();
            case LACQUERED_BOARD -> initial.lacqueredBoardCount();
            case CARRIAGE_NO -> initial.carriageNoCount();
            case TRAIN_SPEED -> initial.trainSpeedCount();
            case MODERN_MARKING -> initial.modernMarkingCount();
            case PANEL_TEXT -> initial.panelTextCount();
            case ELECTRONIC_NUMBER -> initial.electronicNumberCount();
            case EXTRA_FACETS -> initial.extraFacetPayloads().size();
            default -> initial.scannedBlocks();
        };
    }

    @Override
    protected void init() {
        if (!hasCustomPos) {
            winX = Math.max(SAFE_MARGIN, (width - WIN_W) / 2);
            winY = Math.max(SAFE_MARGIN, (height - WIN_H) / 2);
        } else {
            winX = clampX(winX);
            winY = clampY(winY);
        }
        rebuildPaneWidgets();
    }

    private void rebuildPaneWidgets() {
        clearWidgets();
        swatchSpots.clear();

        // Sidebar navigation + checkboxes
        int sy = winY + HEADER_H + 18;
        for (Pane p : visiblePanes()) {
            final Pane pane = p;
            boolean sel = pane == activePane;
            if (pane.maskBit != 0) {
                boolean checked = (applyMask & pane.maskBit) != 0;
                addRenderableWidget(Button.builder(Component.literal(checked ? "✓" : " "), b -> {
                    applyMask ^= pane.maskBit;
                    rebuildPaneWidgets();
                }).bounds(winX + 5, sy, 15, 16).build());
            }
            int cnt = targetCount(pane);
            String titleStr = (sel ? "▶ " : "") + pane.label + (pane == Pane.OVERVIEW ? "" : " (" + cnt + ")");
            addRenderableWidget(Button.builder(Component.literal(titleStr), b -> {
                activePane = pane;
                colorPicker = null;
                previewRev++;
                rebuildPaneWidgets();
            }).bounds(winX + (pane.maskBit != 0 ? 22 : 5), sy, pane.maskBit != 0 ? SIDEBAR_W - 26 : SIDEBAR_W - 9, 16).build());
            sy += 19;
        }

        // Content area widgets
        int cx = winX + SIDEBAR_W + 10;
        int cy = winY + HEADER_H + 8;
        int cw = WIN_W - SIDEBAR_W - 18;

        switch (activePane) {
            case OVERVIEW -> initOverviewPane(cx, cy, cw);
            case CARRIAGE_TYPE -> initCarriageTypePane(cx, cy, cw);
            case LACQUERED_BOARD -> initLacqueredBoardPane(cx, cy, cw);
            case CARRIAGE_NO -> initCarriageNoPane(cx, cy, cw);
            case TRAIN_SPEED -> initTrainSpeedPane(cx, cy, cw);
            case MODERN_MARKING -> initModernMarkingPane(cx, cy, cw);
            case PANEL_TEXT -> initPanelTextPane(cx, cy, cw);
            case ELECTRONIC_NUMBER -> initElectronicNumberPane(cx, cy, cw);
            case EXTRA_FACETS -> {}
        }

        // Footer actions
        int fy = winY + WIN_H - FOOTER_H + 4;
        if (activePane.maskBit != 0) {
            addRenderableWidget(Button.builder(Component.literal("仅应用本页"), b -> sendBatch(activePane.maskBit))
                    .bounds(winX + WIN_W - 178, fy, 74, 18).build());
        }
        addRenderableWidget(Button.builder(Component.literal("应用已选分类"), b -> sendBatch(applyMask))
                .bounds(winX + WIN_W - 98, fy, 90, 18).build());
    }

    private List<Pane> visiblePanes() {
        List<Pane> list = new ArrayList<>();
        list.add(Pane.OVERVIEW);
        list.add(Pane.CARRIAGE_TYPE);
        list.add(Pane.LACQUERED_BOARD);
        list.add(Pane.CARRIAGE_NO);
        list.add(Pane.TRAIN_SPEED);
        list.add(Pane.MODERN_MARKING);
        list.add(Pane.PANEL_TEXT);
        list.add(Pane.ELECTRONIC_NUMBER);
        if (!initial.extraFacetPayloads().isEmpty()) list.add(Pane.EXTRA_FACETS);
        return list;
    }

    private void initOverviewPane(int cx, int cy, int cw) {
        addRenderableWidget(Button.builder(Component.literal("勾选全部有效项"), b -> {
            applyMask = defaultMask(initial);
            rebuildPaneWidgets();
        }).bounds(cx, cy + 126, 98, 18).build());
        addRenderableWidget(Button.builder(Component.literal("取消全部勾选"), b -> {
            applyMask = 0;
            rebuildPaneWidgets();
        }).bounds(cx + 104, cy + 126, 86, 18).build());
        addRenderableWidget(Button.builder(Component.literal("随机客车车号"), b -> {
            String typeCode = ctFields[2].isBlank() ? "YZ" : ctFields[2];
            ctFields[4] = generateRandomSerial(typeCode);
            mm25Fields[4] = ctFields[4];
            previewRev++;
            setStatus("已生成随机车号 " + ctFields[4], AquaTheme.AQUA_BLUE);
        }).bounds(cx + 196, cy + 126, 88, 18).build());
    }

    private void initCarriageTypePane(int cx, int cy, int cw) {
        String[] labels = {"中文车种", "拼音/英文", "车型代号", "子型号", "车辆编号"};
        int y = cy + 62;
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            EditBox eb = addLabeledBox(cx, y, 180, labels[i], ctFields[i], 32, s -> { ctFields[idx] = s; previewRev++; });
            if (i == 4) {
                addRenderableWidget(Button.builder(Component.literal("随机号"), b -> {
                    String num = generateRandomSerial(ctFields[2]);
                    ctFields[4] = num;
                    eb.setValue(num);
                    previewRev++;
                }).bounds(cx + 244, y, 52, 16).build());
            }
            y += 20;
        }
        addColorRow(cx, y + 4, ctColor, rgb -> { ctColor = rgb; previewRev++; rebuildPaneWidgets(); });
    }

    private void initLacqueredBoardPane(int cx, int cy, int cw) {
        String[] labels = {"始发站", "终到站", "始发拼音", "终到拼音", "车次字母", "车次号"};
        int y = cy + 62;
        for (int i = 0; i < 6; i++) {
            final int idx = i;
            int col = i % 2;
            int row = i / 2;
            int bx = cx + col * 158;
            int by = y + row * 21;
            EditBox eb = new EditBox(font, bx + 54, by, 98, 16, Component.literal(labels[i]));
            eb.setMaxLength(32);
            eb.setValue(lbFields[i]);
            eb.setResponder(s -> { lbFields[idx] = s; previewRev++; });
            addRenderableWidget(eb);
        }
        int sy = y + 70;
        swatchSpots.add(new SwatchSpot(cx + 50, sy, 26, 16, lbBgColor, rgb -> { lbBgColor = rgb; previewRev++; }));
        swatchSpots.add(new SwatchSpot(cx + 144, sy, 26, 16, lbFgColor, rgb -> { lbFgColor = rgb; previewRev++; }));
        swatchSpots.add(new SwatchSpot(cx + 244, sy, 26, 16, lbBeltColor, rgb -> { lbBeltColor = rgb; previewRev++; }));
        addColorRow(cx, sy + 24, lbBgColor, rgb -> { lbBgColor = rgb; previewRev++; rebuildPaneWidgets(); });
    }

    private void initCarriageNoPane(int cx, int cy, int cw) {
        int y = cy + 72;
        addLabeledBox(cx, y, 160, "车厢号文本", cnText, 16, s -> { cnText = s; previewRev++; });
        addColorRow(cx, y + 28, cnColor, rgb -> { cnColor = rgb; previewRev++; rebuildPaneWidgets(); });
    }

    private void initTrainSpeedPane(int cx, int cy, int cw) {
        int y = cy + 72;
        EditBox eb = addLabeledBox(cx, y, 140, "限速文本", tsText, 24, s -> { tsText = s; previewRev++; });
        int qx = cx;
        for (String spd : new String[]{"120km/h", "140km/h", "160km/h", "250km/h", "350km/h"}) {
            addRenderableWidget(Button.builder(Component.literal(spd), b -> {
                tsText = spd;
                eb.setValue(spd);
                previewRev++;
            }).bounds(qx, y + 24, 56, 16).build());
            qx += 59;
        }
        addColorRow(cx, y + 48, tsColor, rgb -> { tsColor = rgb; previewRev++; rebuildPaneWidgets(); });
    }

    private void initModernMarkingPane(int cx, int cy, int cw) {
        int y = cy + 62;
        addRenderableWidget(Button.builder(
                Component.literal("版式: " + (markingSeries25 ? "25型 5段式" : "动车组 3段式")),
                b -> { markingSeries25 = !markingSeries25; previewRev++; rebuildPaneWidgets(); })
                .bounds(cx, y, 132, 16).build());
        addRenderableWidget(Button.builder(
                Component.literal("排布: " + (markingDescLeft ? "说明居左" : "说明居右")),
                b -> { markingDescLeft = !markingDescLeft; previewRev++; rebuildPaneWidgets(); })
                .bounds(cx + 138, y, 108, 16).build());
        y += 21;
        if (markingSeries25) {
            String[] lbls = {"中文车种", "拼音", "车型", "子型", "编号"};
            for (int i = 0; i < 5; i++) {
                final int idx = i;
                addLabeledBox(cx, y, 175, lbls[i], mm25Fields[i], 32, s -> { mm25Fields[idx] = s; previewRev++; });
                y += 19;
            }
        } else {
            String[] lbls = {"车号(大字)", "中文说明", "英文/拼音"};
            for (int i = 0; i < 3; i++) {
                final int idx = i;
                addLabeledBox(cx, y, 175, lbls[i], mmEmuFields[i], 32, s -> { mmEmuFields[idx] = s; previewRev++; });
                y += 20;
            }
        }
        addColorRow(cx, Math.min(y + 4, winY + WIN_H - FOOTER_H - 22), markingColor,
                rgb -> { markingColor = rgb; previewRev++; rebuildPaneWidgets(); });
    }

    private void initPanelTextPane(int cx, int cy, int cw) {
        int y = cy + 72;
        addLabeledBox(cx, y, 180, "面板文字", panelText, 64, s -> { panelText = s; previewRev++; });
        y += 26;
        addRenderableWidget(Button.builder(Component.literal("-0.5"), b -> {
            panelTextSize = Math.max(1.0f, panelTextSize - 0.5f);
            previewRev++;
        }).bounds(cx + 62, y, 36, 16).build());
        addRenderableWidget(Button.builder(Component.literal("+0.5"), b -> {
            panelTextSize = Math.min(16.0f, panelTextSize + 0.5f);
            previewRev++;
        }).bounds(cx + 152, y, 36, 16).build());
    }

    private void initElectronicNumberPane(int cx, int cy, int cw) {
        int y = cy + 72;
        EditBox eb = addLabeledBox(cx, y, 90, "电子车厢号", electronicNo, 4, s -> { electronicNo = s.trim(); previewRev++; });
        int qx = cx;
        for (String num : new String[]{"01", "02", "03", "04", "05", "08", "16"}) {
            addRenderableWidget(Button.builder(Component.literal(num), b -> {
                electronicNo = num;
                eb.setValue(num);
                previewRev++;
            }).bounds(qx, y + 26, 30, 16).build());
            qx += 34;
        }
    }

    private EditBox addLabeledBox(int x, int y, int boxW, String label, String value, int maxLen,
                                  java.util.function.Consumer<String> onChange) {
        EditBox eb = new EditBox(font, x + 62, y, boxW, 16, Component.literal(label));
        eb.setMaxLength(maxLen);
        eb.setValue(value == null ? "" : value);
        eb.setResponder(onChange);
        addRenderableWidget(eb);
        return eb;
    }

    private void addColorRow(int x, int y, int activeRgb, IntConsumer onPick) {
        swatchSpots.add(new SwatchSpot(x + 62, y, 24, 15, activeRgb, onPick));
        int px = x + 94;
        for (int preset : RAILWAY_COLOR_PRESETS) {
            final int col = preset;
            swatchSpots.add(new SwatchSpot(px, y, 16, 15, col, rgb -> onPick.accept(col)));
            px += 19;
        }
    }

    private void sendBatch(int mask) {
        if (mask == 0 && initial.extraFacetPayloads().isEmpty()) {
            setStatus("请先在左侧勾选至少一个分类", AquaTheme.AQUA_RED);
            return;
        }
        ITrainsSnapshot draft = new ITrainsSnapshot(
                initial.originPos(),
                initial.scannedBlocks(), initial.lengthBlocks(), initial.widthBlocks(), initial.heightBlocks(),
                initial.carriageTypeCount(), initial.lacqueredBoardCount(), initial.carriageNoCount(),
                initial.trainSpeedCount(), initial.modernMarkingCount(), initial.panelTextCount(),
                initial.electronicNumberCount(),
                Arrays.copyOf(ctFields, 5), ctColor,
                Arrays.copyOf(lbFields, 6), lbBgColor, lbFgColor, lbBeltColor,
                cnText, cnColor, tsText, tsColor,
                markingSeries25, Arrays.copyOf(mm25Fields, 5), Arrays.copyOf(mmEmuFields, 3),
                markingColor, markingDescLeft,
                panelText, panelTextSize, electronicNo,
                initial.extraFacetPayloads());
        StaticITrainsService.sendApply(draft, mask);
        setStatus("已提交批量更新 (掩码 0x" + Integer.toHexString(mask).toUpperCase(Locale.ROOT) + ")", AquaTheme.AQUA_GREEN);
    }

    private void setStatus(String msg, int color) {
        this.statusText = msg;
        this.statusColor = color;
    }

    private String generateRandomSerial(String typeCode) {
        String code = typeCode == null ? "" : typeCode.trim().toLowerCase(Locale.ROOT);
        int min, max;
        switch (code) {
            case "yz" -> { min = 300000; max = 309999; }
            case "rz" -> { min = 110000; max = 119999; }
            case "yw" -> { min = 600000; max = 699999; }
            case "rw" -> { min = 500000; max = 599999; }
            case "xl" -> { min = 200000; max = 299999; }
            case "ca" -> { min = 800000; max = 899999; }
            case "kd" -> { min = 900000; max = 999999; }
            case "uz" -> { min = 8000; max = 8999; }
            default -> { min = 100000; max = 999999; }
        }
        return Integer.toString(min + random.nextInt(max - min + 1));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        AquaTheme.drawWindowFrame(g, winX, winY, WIN_W, WIN_H, HEADER_H, SIDEBAR_W, FOOTER_H);
        AquaTheme.drawTextCentered(g, font, title.getString(), winX + WIN_W / 2, winY + 8, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(g, font, "CARRIAGE FACETS", winX + 8, winY + HEADER_H + 5, AquaTheme.TEXT_HEADER_NAVY);

        int cx = winX + SIDEBAR_W + 10;
        int cy = winY + HEADER_H + 8;
        int cw = WIN_W - SIDEBAR_W - 18;

        // Live API-6 Channel D+B Sign Preview bar at top of content pane (for signage panes)
        if (activePane != Pane.OVERVIEW && activePane != Pane.EXTRA_FACETS) {
            g.fill(cx, cy, cx + cw, cy + 54, 0xFF151922);
            g.renderOutline(cx, cy, cw, 54, AquaTheme.BORDER_INNER);
            renderSignPreviewViaApi6(cx + 2, cy + 2, cw - 4, 50);
        }

        renderPaneLabels(g, cx, cy, cw);

        // Draw clickable color swatches
        for (int i = 0; i < swatchSpots.size(); i++) {
            SwatchSpot spot = swatchSpots.get(i);
            AquaTheme.drawClickableSwatch(g, spot.x, spot.y, spot.w, spot.h, spot.rgb, spot.contains(mouseX, mouseY));
        }

        // Footer summary + status
        int selectedBits = Integer.bitCount(applyMask);
        String foot = statusText.isEmpty()
                ? String.format("已勾选 %d 类 · 车厢扫描 %d 方块 (换长 %.1f)", selectedBits, initial.scannedBlocks(), initial.conversionLength())
                : statusText;
        AquaTheme.drawText(g, font, foot, winX + 8, winY + WIN_H - FOOTER_H + 9,
                statusText.isEmpty() ? AquaTheme.TEXT_SECONDARY : statusColor);

        super.render(g, mouseX, mouseY, partialTick);
        if (colorPicker != null) {
            colorPicker.render(g, font);
        }
    }

    private void renderPaneLabels(GuiGraphics g, int cx, int cy, int cw) {
        switch (activePane) {
            case OVERVIEW -> {
                AquaTheme.drawText(g, font, "静态车厢扫描报告", cx, cy + 2, AquaTheme.TEXT_HEADER_NAVY);
                AquaTheme.drawText(g, font, String.format("包围盒尺寸: 长 %d × 宽 %d × 高 %d 格",
                        initial.lengthBlocks(), initial.widthBlocks(), initial.heightBlocks()), cx, cy + 18, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawText(g, font, String.format("换长: %.2f   总方块数: %d",
                        initial.conversionLength(), initial.scannedBlocks()), cx, cy + 32, AquaTheme.TEXT_SECONDARY);
                AquaTheme.drawText(g, font, String.format("车种车型: %d   水牌: %d   车厢号牌: %d",
                        initial.carriageTypeCount(), initial.lacqueredBoardCount(), initial.carriageNoCount()), cx, cy + 52, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawText(g, font, String.format("限速牌: %d   涂装标识: %d   面板文字槽: %d",
                        initial.trainSpeedCount(), initial.modernMarkingCount(), initial.panelTextCount()), cx, cy + 68, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawText(g, font, String.format("电子车厢号: %d   扩展 PanelFacet: %d",
                        initial.electronicNumberCount(), initial.extraFacetPayloads().size()), cx, cy + 84, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawText(g, font, "提示: 勾选左侧分类后点击右下角“应用已选分类”即可一次性批量写入整节车厢。",
                        cx, cy + 106, AquaTheme.TEXT_SECONDARY);
            }
            case CARRIAGE_TYPE -> {
                String[] labels = {"中文车种", "拼音/英文", "车型代号", "子型号", "车辆编号"};
                for (int i = 0; i < 5; i++) {
                    AquaTheme.drawText(g, font, labels[i], cx, cy + 66 + i * 20, AquaTheme.TEXT_PRIMARY);
                }
                AquaTheme.drawText(g, font, "文字颜色", cx, cy + 169, AquaTheme.TEXT_PRIMARY);
            }
            case LACQUERED_BOARD -> {
                String[] labels = {"始发站", "终到站", "始发拼音", "终到拼音", "车次字母", "车次号"};
                for (int i = 0; i < 6; i++) {
                    int bx = cx + (i % 2) * 158;
                    int by = cy + 66 + (i / 2) * 21;
                    AquaTheme.drawText(g, font, labels[i], bx, by, AquaTheme.TEXT_PRIMARY);
                }
                int sy = cy + 136;
                AquaTheme.drawText(g, font, "腰带色", cx, sy, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawText(g, font, "主字色", cx + 96, sy, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawText(g, font, "拼音色", cx + 194, sy, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawText(g, font, "腰带预设", cx, sy + 24, AquaTheme.TEXT_SECONDARY);
            }
            case CARRIAGE_NO -> {
                AquaTheme.drawText(g, font, "车厢号文本", cx, cy + 76, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawText(g, font, "字符颜色", cx, cy + 104, AquaTheme.TEXT_PRIMARY);
            }
            case TRAIN_SPEED -> {
                AquaTheme.drawText(g, font, "限速文本", cx, cy + 76, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawText(g, font, "字符颜色", cx, cy + 124, AquaTheme.TEXT_PRIMARY);
            }
            case MODERN_MARKING -> {
                if (markingSeries25) {
                    String[] lbls = {"中文车种", "拼音", "车型", "子型", "编号"};
                    for (int i = 0; i < 5; i++) {
                        AquaTheme.drawText(g, font, lbls[i], cx, cy + 87 + i * 19, AquaTheme.TEXT_PRIMARY);
                    }
                } else {
                    String[] lbls = {"车号(大字)", "中文说明", "英文/拼音"};
                    for (int i = 0; i < 3; i++) {
                        AquaTheme.drawText(g, font, lbls[i], cx, cy + 87 + i * 20, AquaTheme.TEXT_PRIMARY);
                    }
                }
                AquaTheme.drawText(g, font, "涂装字色", cx, Math.min(cy + (markingSeries25 ? 182 : 148), winY + WIN_H - FOOTER_H - 18), AquaTheme.TEXT_PRIMARY);
            }
            case PANEL_TEXT -> {
                AquaTheme.drawText(g, font, "面板文字", cx, cy + 76, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawText(g, font, "字号 (px)", cx, cy + 102, AquaTheme.TEXT_PRIMARY);
                AquaTheme.drawTextCentered(g, font, String.format(Locale.ROOT, "%.1f", panelTextSize), cx + 125, cy + 102, AquaTheme.TEXT_PRIMARY);
            }
            case ELECTRONIC_NUMBER -> {
                AquaTheme.drawText(g, font, "车厢号", cx, cy + 76, AquaTheme.TEXT_PRIMARY);
                boolean ok = PassengerCarriageNumber.valid(electronicNo);
                AquaTheme.drawText(g, font, ok ? "格式有效 (01..99)" : "需填写有效车厢号 (如 01)",
                        cx + 160, cy + 76, ok ? AquaTheme.AQUA_GREEN : AquaTheme.AQUA_RED);
            }
            case EXTRA_FACETS -> {
                AquaTheme.drawText(g, font, "已注册的 :core PanelFacet 扩展数据", cx, cy + 2, AquaTheme.TEXT_HEADER_NAVY);
                int y = cy + 20;
                for (var e : initial.extraFacetPayloads().entrySet()) {
                    AquaTheme.drawText(g, font, "• " + e.getKey() + "  (" + e.getValue().length + " bytes)", cx + 4, y, AquaTheme.TEXT_PRIMARY);
                    y += 14;
                }
            }
        }
    }

    private void renderSignPreviewViaApi6(int vx, int vy, int vw, int vh) {
        VectorTextSurface surface = switch (activePane) {
            case CARRIAGE_TYPE -> SignageSurfaceEmitter.buildCarriageTypeSignSurface(
                    "itrains_prev_ct", 1L, previewRev, new Cell(0, 0, 0), Face.NORTH, false, ctColor, ctFields);
            case LACQUERED_BOARD -> SignageSurfaceEmitter.buildLacqueredBoardSurface(
                    "itrains_prev_lb", 1L, previewRev, new Cell(0, 0, 0), Face.NORTH, 0.0, 0,
                    lbBgColor, lbFgColor, lbBeltColor, lbFields);
            case CARRIAGE_NO -> SignageSurfaceEmitter.buildCarriageNoSignSurface(
                    "itrains_prev_cn", 1L, previewRev, new Cell(0, 0, 0), Face.NORTH, false, cnColor, cnText);
            case TRAIN_SPEED -> SignageSurfaceEmitter.buildTrainSpeedSignSurface(
                    "itrains_prev_ts", 1L, previewRev, new Cell(0, 0, 0), Face.NORTH, true,
                    0f, 0f, false, false, tsColor, tsText);
            case MODERN_MARKING -> SignageSurfaceEmitter.buildVehicleMarkingSurface(
                    "itrains_prev_mm", 1L, previewRev, RenderPose.IDENTITY,
                    new AABB(0, 0, 0, 1, 1, 0.1), 1, 0.0, 0.0, null, null, true, 0,
                    markingSeries25 ? PanelMarkingStyle.SERIES_25 : PanelMarkingStyle.EMU_3,
                    markingColor, markingDescLeft, mmEmuFields, mm25Fields);
            case PANEL_TEXT -> SignageSurfaceEmitter.buildVehicleMarkingSurface(
                    "itrains_prev_pt", 1L, previewRev, RenderPose.IDENTITY,
                    new AABB(0, 0, 0, 1, 1, 0.1), 1, 0.0, 0.0,
                    new SignageSurfaceEmitter.PanelLabelData[]{
                            new SignageSurfaceEmitter.PanelLabelData(panelText, panelTextSize, 0, 0,
                                    SignageSurfaceEmitter.FONT_MARKING_CHINESE, 0)
                    }, null, false, 0, PanelMarkingStyle.EMU_3, 0xFFFFFF, false, null, null);
            case ELECTRONIC_NUMBER -> SignageSurfaceEmitter.buildCarriageNoSignSurface(
                    "itrains_prev_en", 1L, previewRev, new Cell(0, 0, 0), Face.NORTH, false, 0xFF9922, electronicNo);
            default -> null;
        };
        if (surface == null) return;
        // Center surface cleanly in front of an orthographic-style studio preview camera
        VectorTextSurface centered = new VectorTextSurface(
                surface.surfaceId(), surface.ownerGroupId(), surface.revision(),
                RenderPose.IDENTITY, surface.physicalWidthMeters(), surface.physicalHeightMeters(),
                surface.canvasWidthPx(), surface.canvasHeightPx(),
                surface.backgroundArgb(), surface.emissive(),
                surface.rects(), surface.lines(), surface.textRuns(), surface.images(), surface.quads());
        double camDist = Math.max(1.2, Math.max(centered.physicalWidthMeters(), centered.physicalHeightMeters()) * 1.45);
        Viewport3DRequest vp = new Viewport3DRequest(
                "itrains_sign_vp", Viewport3DRequest.Target.GUI_VIEWPORT, vw, vh,
                camDist, 0.0, 0.0, 32.0, new Vec(0, 0, 0),
                Viewport3DRequest.LightingPreset.FLAT_UI, List.of(), List.of(), List.of(), List.of(centered));
        HexieCore.renderer().renderGuiViewport(vp, vx, vy, vw, vh);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (colorPicker != null) {
            if (colorPicker.mouseClicked(mouseX, mouseY, button)) return true;
            if (!colorPicker.contains(mouseX, mouseY)) {
                colorPicker = null;
                return true;
            }
        }
        // Red traffic light closes window
        if (button == 0 && mouseX >= winX + 7 && mouseX <= winX + 17 && mouseY >= winY + 7 && mouseY <= winY + 17) {
            onClose();
            return true;
        }
        // Draggable Aqua titlebar
        if (button == 0 && mouseX >= winX && mouseX <= winX + WIN_W && mouseY >= winY && mouseY <= winY + HEADER_H) {
            draggingWindow = true;
            dragOffX = mouseX - winX;
            dragOffY = mouseY - winY;
            return true;
        }
        // Clickable color swatches
        if (button == 0) {
            for (int i = 0; i < swatchSpots.size(); i++) {
                SwatchSpot spot = swatchSpots.get(i);
                if (spot.contains(mouseX, mouseY)) {
                    if (spot.w >= 24) {
                        // Primary swatch opens floating HSV color picker
                        int px = Math.min(width - AquaColorPicker.WIDTH - 4, spot.x);
                        int py = Math.min(height - AquaColorPicker.HEIGHT - 4, spot.y + spot.h + 4);
                        colorPicker = new AquaColorPicker(px, py, spot.rgb, rgb -> {
                            spot.setter.accept(rgb);
                            previewRev++;
                        });
                    } else {
                        // Preset swatch applies immediately
                        spot.setter.accept(spot.rgb);
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (colorPicker != null && colorPicker.mouseDragged(mouseX, mouseY)) return true;
        if (draggingWindow) {
            winX = clampX((int) Math.round(mouseX - dragOffX));
            winY = clampY((int) Math.round(mouseY - dragOffY));
            hasCustomPos = true;
            rebuildPaneWidgets();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (colorPicker != null) colorPicker.mouseReleased();
        draggingWindow = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private int clampX(int x) { return Math.max(SAFE_MARGIN, Math.min(Math.max(SAFE_MARGIN, width - WIN_W - SAFE_MARGIN), x)); }
    private int clampY(int y) { return Math.max(SAFE_MARGIN, Math.min(Math.max(SAFE_MARGIN, height - WIN_H - SAFE_MARGIN), y)); }

    private static String safe(String[] arr, int idx) {
        return arr != null && idx < arr.length && arr[idx] != null ? arr[idx] : "";
    }

    @Override public void renderBackground(GuiGraphics gui) {}
    @Override public boolean isPauseScreen() { return false; }
}
