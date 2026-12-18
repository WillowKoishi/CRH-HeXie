package willow.train.hexie.mc.neoforge1211.custom.client;

import static willow.train.hexie.mc.neoforge1211.custom.client.PaintStudioScreen.PRESET_VISIBLE_ROWS;
import static willow.train.hexie.mc.neoforge1211.custom.client.PaintStudioScreen.tr;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.client.PaintStudioScreen.Rect;

/** Preset drawing and hit testing use the same rectangles, including the optional scrollbar. */
record PaintPresetList(Style style, Rect bounds, Rect nameBox, Rect save, Rect share) {
    enum Style {
        PANEL(25, "gui.hexie.free_paint.presets_title"),
        OMNI(28, "gui.hexie.free_paint_omni.presets_title"),
        ROOF(31, "gui.hexie.free_paint_roof.presets_title");

        final int rowHeight;
        final String title;

        Style(int rowHeight, String title) {
            this.rowHeight = rowHeight;
            this.title = title;
        }
    }

    enum Action { LOAD, EXPORT, DELETE, NONE }

    record Row(Rect background, Rect load, Rect export, Rect delete) {
        Action action(double x, double y) {
            // On a roof preset the small buttons are drawn over the full-width load target.
            if (delete.contains(x, y)) return Action.DELETE;
            if (export.contains(x, y)) return Action.EXPORT;
            return load.contains(x, y) ? Action.LOAD : Action.NONE;
        }
    }

    Row row(int index, boolean scrolling) {
        int x = bounds.x();
        int y = bounds.y() + 2 + index * style.rowHeight;
        if (style == Style.ROOF) {
            int width = bounds.w() - 8;
            Rect body = new Rect(x + 2, y, width - 4, 29);
            return new Row(body, body, new Rect(x + width - 38, y + 7, 16, 14),
                    new Rect(x + width - 20, y + 7, 16, 14));
        }
        int width = bounds.w() - (scrolling ? 10 : 2);
        int buttonY = y + (style == Style.OMNI ? 7 : 5);
        return new Row(new Rect(x + 1, y, width, style.rowHeight),
                new Rect(x + 1, y, width - 36, style.rowHeight),
                new Rect(x + width - 33, buttonY, 14, 14),
                new Rect(x + width - 16, buttonY, 14, 14));
    }

    boolean click(PaintStudioScreen<?, ?, ?> studio, double x, double y) {
        if (save.contains(x, y)) {
            studio.commitSavePreset();
            return true;
        }
        if (share.contains(x, y)) {
            studio.openSharePopup();
            return true;
        }
        if (!bounds.contains(x, y)) return false;
        var presets = studio.savedPresets();
        for (int i = 0; i < PRESET_VISIBLE_ROWS && studio.presetScroll + i < presets.size(); i++) {
            Row row = row(i, presets.size() > PRESET_VISIBLE_ROWS);
            PaintPresetEntry entry = presets.get(studio.presetScroll + i);
            switch (row.action(x, y)) {
                case DELETE -> studio.deletePreset(entry);
                case EXPORT -> studio.exportPresetToFile(entry);
                case LOAD -> studio.loadPreset(entry);
                case NONE -> { continue; }
            }
            return true;
        }
        return false;
    }

    void render(PaintStudioScreen<?, ?, ?> studio, GuiGraphics gui, Font font, int mx, int my, float partialTick) {
        var presets = studio.savedPresets();
        int count = presets.size();
        int maxScroll = Math.max(0, count - PRESET_VISIBLE_ROWS);
        studio.presetScroll = Math.clamp(studio.presetScroll, 0, maxScroll);
        boolean roof = style == Style.ROOF;
        int x = bounds.x(), y = bounds.y(), w = bounds.w() - (roof ? 8 : 0), h = bounds.h();
        drawHeader(gui, font, count);
        gui.fill(x, y, x + w, y + h, roof ? 0xFFF7F9FC : 0xFFFFFFFF);
        gui.renderOutline(x, y, w, h, AquaTheme.BORDER_INNER);
        if (!roof) gui.hLine(x, x + w - 1, y + h, 0xAAFFFFFF);
        if (count == 0) {
            int textY = roof ? h / 2 - 4 : style == Style.OMNI ? 80 : 72;
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.no_presets"),
                    x + w / 2, y + textY, roof ? AquaTheme.TEXT_SECONDARY : AquaTheme.TEXT_DISABLED);
        }
        String selected = studio.session.presetId();
        for (int i = 0; i < PRESET_VISIBLE_ROWS && studio.presetScroll + i < count; i++) {
            var entry = presets.get(studio.presetScroll + i);
            Row row = row(i, maxScroll > 0);
            boolean active = !selected.isEmpty() && selected.equals(entry.id());
            boolean hovered = row.background.contains(mx, my);
            if (roof) {
                drawRoofRow(gui, font, entry, row.background, i, active, hovered);
                drawCompact(gui, font, row.export, "^", mx, my, false);
                drawCompact(gui, font, row.delete, "×", mx, my, false);
            } else {
                drawFaceRow(gui, font, entry, row.background, i, active, hovered);
                drawAction(gui, font, row.export, mx, my, false);
                drawAction(gui, font, row.delete, mx, my, true);
            }
        }
        if (maxScroll > 0 || (roof && count > 0)) {
            AquaTheme.drawVerticalScrollbar(gui, roof ? x + w + 2 : x + w - 8, roof ? y : y + 2, roof ? h : h - 4,
                    studio.presetScroll, maxScroll, PRESET_VISIBLE_ROWS, count);
        }
        if (studio.hasModalPopup() && studio.presetNameBox != null) {
            AquaTheme.blitNineSlice(gui, nameBox.x(), nameBox.y(), nameBox.w(), nameBox.h(), 0, 120, 64, 18, 4, 4);
            String value = roof ? studio.currentPresetName() : studio.presetNameBox.getValue();
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, value, nameBox.w() - 8),
                    nameBox.x() + (roof ? 4 : 5), nameBox.y() + 5,
                    roof ? AquaTheme.TEXT_SECONDARY : AquaTheme.TEXT_PRIMARY);
        } else if (studio.presetNameBox != null) {
            studio.presetNameBox.render(gui, mx, my, partialTick);
        }
        String label = tr("gui.hexie.free_paint.save_preset");
        if (roof) drawCompact(gui, font, save, label, mx, my, true);
        else AquaTheme.drawAquaPill(gui, font, save.x(), save.y(), save.w(), save.h(), label,
                save.contains(mx, my), true, false);
        AquaTheme.drawAquaPill(gui, font, share.x(), share.y(), share.w(), share.h(),
                tr("gui.hexie.free_paint.share_btn"), share.contains(mx, my), false, false);
    }

    private void drawHeader(GuiGraphics gui, Font font, int count) {
        if (style == Style.ROOF) {
            AquaTheme.drawText(gui, font, tr(style.title), bounds.x() + 2, 30, AquaTheme.TEXT_HEADER_NAVY);
            return;
        }
        AquaTheme.drawText(gui, font, tr(style.title), bounds.x() + 1, 62, AquaTheme.TEXT_HEADER_NAVY);
        String text = Integer.toString(count);
        int w = Math.max(16, AquaTheme.textWidth(font, text) + 8);
        int x = bounds.x() + bounds.w() - w;
        gui.fill(x + 1, 61, x + w - 1, 72, 0xFF8EA1BC);
        gui.fill(x, 62, x + w, 71, 0xFF8EA1BC);
        AquaTheme.drawTextCentered(gui, font, text, x + w / 2, 62.5f, 0xFFFFFFFF);
    }

    private static void drawRoofRow(GuiGraphics gui, Font font, PaintPresetEntry entry, Rect row,
                                    int index, boolean active, boolean hovered) {
        int x = row.x(), y = row.y();
        gui.fill(x, y, x + row.w(), y + row.h(),
                active ? 0xFFD5E8FC : (hovered ? 0xFFE8F1FC : ((index & 1) == 0 ? 0xFFFFFFFF : 0xFFF2F5FA)));
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, entry.name(), row.w() - 40),
                x + 4, y + 4, AquaTheme.TEXT_PRIMARY);
        var roof = entry.roofConfig();
        if (roof != null) {
            String meta = roof.resolution().size() + "px · H" + PaintLimits.formatTenth(roof.wallHeight());
            AquaTheme.drawText(gui, font, meta, x + 4, y + 16, AquaTheme.TEXT_SECONDARY);
        }
    }

    private void drawFaceRow(GuiGraphics gui, Font font, PaintPresetEntry entry, Rect row,
                             int index, boolean active, boolean hovered) {
        int x = row.x(), y = row.y(), w = row.w();
        int edge;
        String meta;
        if (style == Style.OMNI) {
            OmniConfig block = entry.omniConfig();
            if (block == null) return;
            edge = block.edgeColorRgb();
            meta = block.resolution().size() + "px · " + PaintLimits.formatTenth(block.sizeX()) + "×"
                    + PaintLimits.formatTenth(block.sizeY()) + "×" + PaintLimits.formatTenth(block.sizeZ());
        } else {
            PanelConfig panel = entry.panelConfig();
            if (panel == null) return;
            edge = panel.edgeColorRgb();
            meta = panel.resolution().size() + "px · T:" + PaintLimits.formatTenth(panel.thickness());
        }
        if (active || hovered) {
            RenderSystem.enableBlend();
            gui.blit(AquaTheme.ATLAS, x, y, w, row.h(), active ? 0 : 132, 142,
                    active ? 128 : 64, 20, AquaTheme.TEX_W, AquaTheme.TEX_H);
            RenderSystem.disableBlend();
        } else if ((index & 1) == 1) {
            gui.fill(x, y, x + w, y + row.h(), 0xFFF3F6FB);
        }

        int size = style == Style.OMNI ? 15 : 14;
        int swX = x + 4, swY = y + (row.h() - size) / 2;
        gui.fill(swX, swY, swX + size, swY + size, 0xFF000000 | edge);
        gui.fill(swX + 1, swY + 1, swX + size - 1, swY + 5, 0x33FFFFFF);
        gui.renderOutline(swX, swY, size, size, active ? 0xDDFFFFFF : 0xFF7D8796);

        String label = AquaTheme.trimText(font, entry.name(), w - 30 - 2 * size);
        int labelX = swX + size + 4;
        float labelY = swY - 1.5f;
        if (active) AquaTheme.drawText(gui, font, label, labelX, labelY + 1, 0x550C2B5C);
        AquaTheme.drawText(gui, font, label, labelX, labelY, active ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(gui, font, meta, labelX, y + (style == Style.OMNI ? 16 : 14),
                active ? 0xFFE3F0FF : AquaTheme.TEXT_SECONDARY);
    }

    private static void drawAction(GuiGraphics gui, Font font, Rect box, int mx, int my, boolean delete) {
        int x = box.x(), y = box.y();
        boolean hovered = box.contains(mx, my);
        if (delete && hovered) {
            gui.fill(x + 1, y, x + 13, y + 14, 0xFFD94A4A);
            gui.renderOutline(x, y, 14, 14, 0xFFA62828);
        } else {
            AquaTheme.drawCompactPill(gui, x, y, 14, 14, hovered ? 2 : 0);
        }
        AquaTheme.drawTextCentered(gui, font, delete ? "×" : "↑", x + 7, y + 3,
                hovered ? 0xFFFFFFFF : delete ? AquaTheme.TEXT_SECONDARY : AquaTheme.TEXT_HEADER_NAVY);
    }

    static void drawCompact(GuiGraphics gui, Font font, Rect box, String label, int mx, int my, boolean active) {
        int state = active ? 2 : (box.contains(mx, my) ? 1 : 0);
        AquaTheme.drawCompactPill(gui, box.x(), box.y(), box.w(), box.h(), state);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, label, box.w() - 6),
                box.x() + box.w() / 2, box.y() + (box.h() - 8) / 2f, active ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }
}
