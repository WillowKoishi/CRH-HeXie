package willow.train.hexie.mc.forge1201.custom.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.mc.forge1201.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/**
 * Authentic draggable live Free Sticker (万象车窗 / 图片贴花) editor screen emitting 3D plane outline &amp;
 * Up/Down/Left/Right directional arrow gizmos purely via API-6 Channel E ({@link GizmoOverlaySubmission}).
 * ZERO {@code dev.hexie.renderer.*}, ZERO {@code VertexConsumer}.
 */
public final class StickerEditorScreen extends Screen {
    private static final String GIZMO_CHANNEL = "sticker_editor_gizmo";
    private static final int PANEL_W = 248;
    private static final int PANEL_H = 264;
    private static final int TITLE_H = 20;

    private final BlockPos anchorPos;
    private final Direction facing;
    private StickerEntry entry;
    private int panelX = 16;
    private int panelY = 24;
    private boolean draggingPanel;
    private int dragOffX, dragOffY;

    private EditBox frameColorBox, glassColorBox, glassAlphaBox, thicknessBox, radiusBox, widthBox, heightBox, offUBox, offVBox;
    private EditBox decalRotBox;

    public StickerEditorScreen(BlockPos anchorPos, Direction facing, StickerMode preferredMode) {
        super(Component.translatable("gui.hexie.sticker.editor_title"));
        this.anchorPos = anchorPos.immutable();
        this.facing = facing;
        StickerEntry existing = StickerClientController.findExact(anchorPos, facing).orElse(null);
        if (existing != null) {
            this.entry = existing;
        } else {
            Cell cell = ForgeLevelBlockSpace.toCell(anchorPos);
            Face face = ForgeLevelBlockSpace.toFace(facing);
            this.entry = new StickerEntry(UUID.randomUUID(), cell, face, preferredMode,
                    StickerToolClientState.windowParams(), StickerToolClientState.decalParams(), 1L);
        }
        StickerToolClientState.setEditingEntry(this.entry);
    }

    @Override
    protected void init() {
        rebuildPanelWidgets();
        emitChannelEGizmos();
    }

    private void rebuildPanelWidgets() {
        clearWidgets();
        int y = panelY + TITLE_H + 6;
        if (entry.mode() == StickerMode.WINDOW) {
            WindowParams p = entry.window();
            frameColorBox = addColorField(Component.translatable("gui.hexie.sticker.frame_color"), String.format("#%06X", p.frameColorRgb()), y); y += 21;
            glassColorBox = addColorField(Component.translatable("gui.hexie.sticker.glass_color"), String.format("#%06X", p.glassColorRgb()), y); y += 21;
            glassAlphaBox = addParamRow(Component.translatable("gui.hexie.sticker.glass_opacity"), fmt(p.glassAlpha()), y, 0, 0.05f); y += 21;
            thicknessBox = addParamRow(Component.translatable("gui.hexie.sticker.frame_thickness"), fmt(p.frameThickness()), y, 1, 0.015625f); y += 21;
            radiusBox = addParamRow(Component.translatable("gui.hexie.sticker.corner_radius"), fmt(p.cornerRadius()), y, 2, 0.03125f); y += 21;
            widthBox = addParamRow(Component.translatable("gui.hexie.sticker.width"), fmt(p.width()), y, 3, 0.0625f); y += 21;
            heightBox = addParamRow(Component.translatable("gui.hexie.sticker.height"), fmt(p.height()), y, 4, 0.0625f); y += 21;
            offUBox = addParamRow(Component.translatable("gui.hexie.sticker.offset_horizontal"), fmt(p.offsetU()), y, 5, 0.0625f); y += 21;
            offVBox = addParamRow(Component.translatable("gui.hexie.sticker.offset_vertical"), fmt(p.offsetV()), y, 6, 0.0625f); y += 24;
        } else {
            DecalParams d = entry.decal();
            widthBox = addParamRow(Component.translatable("gui.hexie.sticker.width"), fmt(d.width()), y, 10, 0.0625f); y += 22;
            heightBox = addParamRow(Component.translatable("gui.hexie.sticker.height"), fmt(d.height()), y, 11, 0.0625f); y += 22;
            decalRotBox = addParamRow(Component.literal("旋转°"), fmt(d.rotationDegrees()), y, 12, 15.0f); y += 22;
            offUBox = addParamRow(Component.translatable("gui.hexie.sticker.offset_horizontal"), fmt(d.offsetU()), y, 13, 0.0625f); y += 22;
            offVBox = addParamRow(Component.translatable("gui.hexie.sticker.offset_vertical"), fmt(d.offsetV()), y, 14, 0.0625f); y += 26;
            addRenderableWidget(Button.builder(Component.literal("选择图片..."), b -> {
                if (minecraft != null) minecraft.setScreen(new StickerModeScreen(StickerMode.DECAL));
            }).bounds(panelX + 10, y, 228, 18).build());
            y += 24;
        }

        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.sticker.apply_values"), b -> applyAndCommit())
                .bounds(panelX + 10, panelY + PANEL_H - 44, 74, 18).build());
        addRenderableWidget(Button.builder(Component.literal("删除"), b -> {
            CustomNetworkHandlers.sendStickerRemove(anchorPos, facing);
            clearChannelEGizmos();
            super.onClose();
        }).bounds(panelX + 88, panelY + PANEL_H - 44, 54, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.sticker.done_esc"), b -> onClose())
                .bounds(panelX + 146, panelY + PANEL_H - 44, 92, 18).build());

        addRenderableWidget(Button.builder(Component.literal("工具参数设置..."), b -> {
            if (minecraft != null) minecraft.setScreen(new StickerModeScreen(entry.mode()));
        }).bounds(panelX + 10, panelY + PANEL_H - 22, 228, 16).build());
    }

    private EditBox addColorField(Component label, String val, int y) {
        EditBox box = new EditBox(font, panelX + 76, y, 110, 17, label);
        box.setValue(val);
        addRenderableWidget(box);
        return box;
    }

    private EditBox addParamRow(Component label, String val, int y, int idx, float step) {
        EditBox box = new EditBox(font, panelX + 76, y, 76, 17, label);
        box.setValue(val);
        addRenderableWidget(box);
        addRenderableWidget(Button.builder(Component.literal("-"), b -> stepParam(idx, -step))
                .bounds(panelX + 156, y, 20, 17).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> stepParam(idx, step))
                .bounds(panelX + 178, y, 20, 17).build());
        return box;
    }

    private void stepParam(int idx, float delta) {
        readFieldsIntoEntry();
        if (entry.mode() == StickerMode.WINDOW) {
            WindowParams p = entry.window();
            WindowParams next = switch (idx) {
                case 0 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha() + delta,
                        p.frameThickness(), p.cornerRadius(), p.width(), p.height(), p.offsetU(), p.offsetV());
                case 1 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha(),
                        p.frameThickness() + delta, p.cornerRadius(), p.width(), p.height(), p.offsetU(), p.offsetV());
                case 2 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha(),
                        p.frameThickness(), p.cornerRadius() + delta, p.width(), p.height(), p.offsetU(), p.offsetV());
                case 3 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha(),
                        p.frameThickness(), p.cornerRadius(), p.width() + delta, p.height(), p.offsetU(), p.offsetV());
                case 4 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha(),
                        p.frameThickness(), p.cornerRadius(), p.width(), p.height() + delta, p.offsetU(), p.offsetV());
                case 5 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha(),
                        p.frameThickness(), p.cornerRadius(), p.width(), p.height(), p.offsetU() + delta, p.offsetV());
                case 6 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha(),
                        p.frameThickness(), p.cornerRadius(), p.width(), p.height(), p.offsetU(), p.offsetV() + delta);
                default -> p;
            };
            entry = new StickerEntry(entry.id(), entry.anchorCell(), entry.facing(), entry.mode(),
                    next, entry.decal(), entry.revision() + 1L);
            StickerToolClientState.setWindowParams(next);
        } else {
            DecalParams d = entry.decal();
            DecalParams next = switch (idx) {
                case 10 -> new DecalParams(d.imageHash(), d.width() + delta, d.height(), d.rotationDegrees(), d.offsetU(), d.offsetV());
                case 11 -> new DecalParams(d.imageHash(), d.width(), d.height() + delta, d.rotationDegrees(), d.offsetU(), d.offsetV());
                case 12 -> new DecalParams(d.imageHash(), d.width(), d.height(), d.rotationDegrees() + delta, d.offsetU(), d.offsetV());
                case 13 -> new DecalParams(d.imageHash(), d.width(), d.height(), d.rotationDegrees(), d.offsetU() + delta, d.offsetV());
                case 14 -> new DecalParams(d.imageHash(), d.width(), d.height(), d.rotationDegrees(), d.offsetU(), d.offsetV() + delta);
                default -> d;
            };
            entry = new StickerEntry(entry.id(), entry.anchorCell(), entry.facing(), entry.mode(),
                    entry.window(), next, entry.revision() + 1L);
            StickerToolClientState.setDecalParams(next);
        }
        StickerToolClientState.setEditingEntry(entry);
        rebuildPanelWidgets();
        CustomNetworkHandlers.sendStickerUpsert(entry);
        emitChannelEGizmos();
    }

    private void readFieldsIntoEntry() {
        if (entry.mode() == StickerMode.WINDOW && frameColorBox != null) {
            WindowParams cur = entry.window();
            WindowParams next = new WindowParams(
                    parseColor(frameColorBox.getValue(), cur.frameColorRgb()),
                    parseColor(glassColorBox.getValue(), cur.glassColorRgb()),
                    parseFloat(glassAlphaBox.getValue(), cur.glassAlpha()),
                    parseFloat(thicknessBox.getValue(), cur.frameThickness()),
                    parseFloat(radiusBox.getValue(), cur.cornerRadius()),
                    parseFloat(widthBox.getValue(), cur.width()),
                    parseFloat(heightBox.getValue(), cur.height()),
                    parseFloat(offUBox.getValue(), cur.offsetU()),
                    parseFloat(offVBox.getValue(), cur.offsetV()));
            entry = new StickerEntry(entry.id(), entry.anchorCell(), entry.facing(), entry.mode(),
                    next, entry.decal(), entry.revision() + 1L);
            StickerToolClientState.setWindowParams(next);
        } else if (entry.mode() == StickerMode.DECAL && widthBox != null) {
            DecalParams d = entry.decal();
            String hash = d.hasImage() ? d.imageHash() : StickerToolClientState.decalParams().imageHash();
            DecalParams next = new DecalParams(hash,
                    parseFloat(widthBox.getValue(), d.width()),
                    parseFloat(heightBox.getValue(), d.height()),
                    parseFloat(decalRotBox.getValue(), d.rotationDegrees()),
                    parseFloat(offUBox.getValue(), d.offsetU()),
                    parseFloat(offVBox.getValue(), d.offsetV()));
            entry = new StickerEntry(entry.id(), entry.anchorCell(), entry.facing(), entry.mode(),
                    entry.window(), next, entry.revision() + 1L);
            StickerToolClientState.setDecalParams(next);
        }
        StickerToolClientState.setEditingEntry(entry);
    }

    private void applyAndCommit() {
        readFieldsIntoEntry();
        rebuildPanelWidgets();
        CustomNetworkHandlers.sendStickerUpsert(entry);
        emitChannelEGizmos();
    }

    /** Emits 3D plane border + 4 Up/Down/Left/Right directional arrow gizmos purely via API-6 Channel E. */
    private void emitChannelEGizmos() {
        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>();
        Cell cell = entry.anchorCell();
        Face face = entry.facing();
        double cx = entry.mode() == StickerMode.WINDOW ? entry.window().offsetU() : entry.decal().offsetU();
        double cy = entry.mode() == StickerMode.WINDOW ? entry.window().offsetV() : entry.decal().offsetV();
        double hw = (entry.mode() == StickerMode.WINDOW ? entry.window().width() : entry.decal().width()) * 0.5;
        double hh = (entry.mode() == StickerMode.WINDOW ? entry.window().height() : entry.decal().height()) * 0.5;
        double off = 0.025;

        Vec p0 = StickerPlaneMath.unproject(cell, face, cx - hw, cy - hh, off);
        Vec p1 = StickerPlaneMath.unproject(cell, face, cx + hw, cy - hh, off);
        Vec p2 = StickerPlaneMath.unproject(cell, face, cx + hw, cy + hh, off);
        Vec p3 = StickerPlaneMath.unproject(cell, face, cx - hw, cy + hh, off);
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(p0, p1, 0xFF33CCFF, 2.5f, false));
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(p1, p2, 0xFF33CCFF, 2.5f, false));
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(p2, p3, 0xFF33CCFF, 2.5f, false));
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(p3, p0, 0xFF33CCFF, 2.5f, false));

        // 4 directional plane arrows (Up/Down green, Left/Right red-orange)
        double arrowLen = 0.35;
        Vec normal = StickerPlaneMath.outward(face);
        prims.add(new GizmoOverlaySubmission.GizmoPrimitive(GizmoOverlaySubmission.Kind.ARROW,
                StickerPlaneMath.unproject(cell, face, cx, cy + hh + 0.04, off),
                StickerPlaneMath.unproject(cell, face, cx, cy + hh + arrowLen, off), normal, 0xFF47C45A, 3.0f, false));
        prims.add(new GizmoOverlaySubmission.GizmoPrimitive(GizmoOverlaySubmission.Kind.ARROW,
                StickerPlaneMath.unproject(cell, face, cx, cy - hh - 0.04, off),
                StickerPlaneMath.unproject(cell, face, cx, cy - hh - arrowLen, off), normal, 0xFF47C45A, 3.0f, false));
        prims.add(new GizmoOverlaySubmission.GizmoPrimitive(GizmoOverlaySubmission.Kind.ARROW,
                StickerPlaneMath.unproject(cell, face, cx - hw - 0.04, cy, off),
                StickerPlaneMath.unproject(cell, face, cx - hw - arrowLen, cy, off), normal, 0xFFE84545, 3.0f, false));
        prims.add(new GizmoOverlaySubmission.GizmoPrimitive(GizmoOverlaySubmission.Kind.ARROW,
                StickerPlaneMath.unproject(cell, face, cx + hw + 0.04, cy, off),
                StickerPlaneMath.unproject(cell, face, cx + hw + arrowLen, cy, off), normal, 0xFFE84545, 3.0f, false));

        HexieCore.renderer().submit(RenderSubmission.builder(System.nanoTime(), 0.0f)
                .addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_CHANNEL, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims))
                .build());
    }

    private void clearChannelEGizmos() {
        HexieCore.renderer().submit(RenderSubmission.builder(System.nanoTime(), 0.0f)
                .addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_CHANNEL, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()))
                .build());
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= panelX && mouseX <= panelX + PANEL_W
                && mouseY >= panelY && mouseY <= panelY + TITLE_H) {
            draggingPanel = true;
            dragOffX = (int) mouseX - panelX;
            dragOffY = (int) mouseY - panelY;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingPanel) {
            panelX = Math.max(0, Math.min(width - PANEL_W, (int) mouseX - dragOffX));
            panelY = Math.max(0, Math.min(height - PANEL_H, (int) mouseY - dragOffY));
            rebuildPanelWidgets();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        draggingPanel = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        gui.fill(panelX, panelY, panelX + PANEL_W, panelY + PANEL_H, 0xCC161A22);
        gui.fill(panelX, panelY, panelX + PANEL_W, panelY + TITLE_H, 0xEE263042);
        gui.renderOutline(panelX, panelY, PANEL_W, PANEL_H, 0xFF6B7B94);
        gui.drawString(font, Component.translatable("gui.hexie.sticker.editor_panel_title"), panelX + 8, panelY + 6, 0xFFFFFF);

        int y = panelY + TITLE_H + 10;
        if (entry.mode() == StickerMode.WINDOW) {
            Component[] labels = {
                    Component.translatable("gui.hexie.sticker.frame_color"),
                    Component.translatable("gui.hexie.sticker.glass_color"),
                    Component.translatable("gui.hexie.sticker.glass_opacity"),
                    Component.translatable("gui.hexie.sticker.frame_thickness"),
                    Component.translatable("gui.hexie.sticker.corner_radius"),
                    Component.translatable("gui.hexie.sticker.width"),
                    Component.translatable("gui.hexie.sticker.height"),
                    Component.translatable("gui.hexie.sticker.offset_horizontal"),
                    Component.translatable("gui.hexie.sticker.offset_vertical")
            };
            for (Component lbl : labels) {
                gui.drawString(font, lbl, panelX + 10, y, 0xDCE3EC);
                y += 21;
            }
        } else {
            String[] labels = {"宽度", "高度", "旋转°", "水平偏移", "垂直偏移"};
            for (String lbl : labels) {
                gui.drawString(font, lbl, panelX + 10, y, 0xDCE3EC);
                y += 22;
            }
        }
        super.render(gui, mouseX, mouseY, partialTick);
    }

    @Override public void renderBackground(GuiGraphics gui) {}
    @Override public boolean isPauseScreen() { return false; }

    @Override
    public void onClose() {
        readFieldsIntoEntry();
        CustomNetworkHandlers.sendStickerUpsert(entry);
        clearChannelEGizmos();
        StickerToolClientState.setEditingEntry(null);
        super.onClose();
    }

    private static String fmt(float v) { return String.format(Locale.ROOT, "%.3f", v); }

    private static int parseColor(String s, int fallback) {
        try {
            String t = s.trim();
            if (t.startsWith("#")) t = t.substring(1);
            return Integer.parseInt(t, 16) & 0x00FFFFFF;
        } catch (Exception e) { return fallback; }
    }

    private static float parseFloat(String s, float fallback) {
        try { return Float.parseFloat(s.trim()); } catch (Exception e) { return fallback; }
    }
}
