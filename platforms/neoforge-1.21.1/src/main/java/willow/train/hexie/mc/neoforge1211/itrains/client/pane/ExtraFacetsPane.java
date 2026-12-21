package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.itrains.ITrainsCategory;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsSnapshot;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/**
 * Thin NeoForge 1.21.1 UI editing pane for Z0 {@code PanelFramework} / {@code PanelFacet} addon
 * facets ({@link ITrainsCategory#EXTRA_FACETS}).
 *
 * <p>Delegates all facet discovery, sanitization, dirty tracking, and mutation planning strictly to
 * {@code :core} ({@link ITrainsDraftState}, {@link ITrainsSnapshot.ExtraFacetSnapshot},
 * {@link ITrainsPresets}). Remains hidden when no addon facets are registered or matched on the
 * carriage, and gracefully degrades to an empty notice if shown with zero facets.
 */
public final class ExtraFacetsPane implements ITrainsCategoryPane {
    private static final int LIST_TOP_OFFSET = 2;
    private static final int ROW_H_NORMAL = 22;
    private static final int ROW_H_COMPACT = 19;
    private static final int BOX_H_NORMAL = 16;
    private static final int BOX_H_COMPACT = 15;
    private static final int SCROLLBAR_PAD = 8;

    private final List<BoundField> boundFields = new ArrayList<>();
    private final IdentityHashMap<ITrainsDraftState, Integer> scrollByDraft = new IdentityHashMap<>();
    private ITrainsDraftState boundDraft;

    private sealed interface Row permits HeaderRow, FieldRow, EmptyRow {}

    private record HeaderRow(ITrainsSnapshot.ExtraFacetSnapshot facet, boolean firstInList) implements Row {}

    private record FieldRow(String facetId, String key, boolean lastField) implements Row {}

    private record EmptyRow() implements Row {
        private static final EmptyRow INSTANCE = new EmptyRow();
    }

    private record BoundField(String facetId, String key, EditBox box) {}

    @Override
    public void clearRefs() {
        boundFields.clear();
        boundDraft = null;
    }

    @Override
    public void onClose() {
        clearRefs();
        scrollByDraft.clear();
    }

    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {
        boundFields.clear();
        ITrainsDraftState draft = ctx.draft();
        boundDraft = draft;

        List<Row> rows = collectRows(draft);
        if (rows.isEmpty()) {
            scrollByDraft.put(draft, 0);
            return;
        }

        int rh = rowHeight(ctx);
        int boxH = boxHeight(ctx);
        int boxOffY = Math.max(1, (rh - boxH) / 2);
        int visible = visibleRows(ctx);
        int maxScroll = Math.max(0, rows.size() - visible);
        int scroll = clampScroll(draft, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int rowW = w - (hasScrollbar ? SCROLLBAR_PAD : 0);
        int labelW = labelWidth(rowW);
        int boxX = x + 7 + labelW + 6;
        int boxW = Math.max(32, (x + rowW - 4) - boxX);

        int visibleEnd = Math.min(rows.size(), scroll + visible);
        for (int idx = scroll; idx < visibleEnd; idx++) {
            Row row = rows.get(idx);
            if (!(row instanceof FieldRow field)) {
                continue;
            }
            int rowY = y + LIST_TOP_OFFSET + (idx - scroll) * rh;
            String current = draft.extraFacetValue(field.facetId(), field.key());
            EditBox box = ctx.addTextBox(boxX, rowY + boxOffY, boxW, boxH, current, ITrainsPresets.MAX_SIGN_TEXT);
            final String fid = field.facetId();
            final String fkey = field.key();
            box.setResponder(nextValue -> {
                String sanitized = ITrainsPresets.clean(nextValue, ITrainsPresets.MAX_SIGN_TEXT);
                if (!Objects.equals(sanitized, draft.extraFacetValue(fid, fkey))) {
                    draft.setExtraFacetValue(fid, fkey, sanitized);
                    ctx.markCategorySelected(ITrainsCategory.EXTRA_FACETS);
                }
            });
            boundFields.add(new BoundField(fid, fkey, box));
        }
    }

    @Override
    public void flush(ITrainsDraftState draft) {
        if (draft == null || draft != boundDraft || boundFields.isEmpty()) {
            return;
        }
        for (BoundField bf : boundFields) {
            draft.setExtraFacetValue(bf.facetId(), bf.key(), bf.box().getValue());
        }
    }

    @Override
    public void renderBg(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {
        ITrainsDraftState draft = ctx.draft();
        List<Row> rows = collectRows(draft);
        if (rows.isEmpty()) {
            return;
        }

        int cx = ctx.contentX();
        int cy = ctx.contentY();
        int cw = ctx.contentW();
        int rh = rowHeight(ctx);
        int visible = visibleRows(ctx);
        int maxScroll = Math.max(0, rows.size() - visible);
        int scroll = clampScroll(draft, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int rowW = cw - (hasScrollbar ? SCROLLBAR_PAD : 0);
        int visibleEnd = Math.min(rows.size(), scroll + visible);

        for (int idx = scroll; idx < visibleEnd; idx++) {
            Row row = rows.get(idx);
            int rowY = cy + LIST_TOP_OFFSET + (idx - scroll) * rh;
            int rowBottom = rowY + rh;
            boolean firstVisible = idx == scroll;
            boolean lastVisible = idx == visibleEnd - 1;

            if (row instanceof HeaderRow header) {
                int top = (firstVisible || header.firstInList()) ? rowY : rowY + 2;
                gui.fill(cx + rowW, top + 1, cx + rowW + 1, rowBottom, 0x1E000000);
                gui.fillGradient(cx, top, cx + rowW, rowBottom, 0xFFE8F1FC, 0xFFD9E6F6);
                gui.hLine(cx + 1, cx + rowW - 2, top + 1, 0xAAFFFFFF);
                gui.hLine(cx, cx + rowW - 1, top, 0xFFAEBBD0);
                gui.vLine(cx, top, rowBottom - 1, 0xFFAEBBD0);
                gui.vLine(cx + rowW - 1, top, rowBottom - 1, 0xFFAEBBD0);
                gui.hLine(cx, cx + rowW - 1, rowBottom - 1, 0xFFB8C4D6);
                gui.fill(cx + 1, top + 1, cx + 3, rowBottom - 1, AquaTheme.AQUA_BLUE);
            } else if (row instanceof FieldRow field) {
                boolean closeBottom = field.lastField() || lastVisible;
                gui.fill(cx + rowW, rowY, cx + rowW + 1, rowBottom, 0x1E000000);
                gui.fill(cx, rowY, cx + rowW, rowBottom, 0xFFF9FBFE);
                gui.vLine(cx, rowY, rowBottom - 1, 0xFFBAC3D0);
                gui.vLine(cx + rowW - 1, rowY, rowBottom - 1, 0xFFBAC3D0);
                if (firstVisible) {
                    gui.hLine(cx, cx + rowW - 1, rowY, 0xFFBAC3D0);
                }
                if (closeBottom) {
                    gui.hLine(cx, cx + rowW - 1, rowBottom - 1, 0xFFBAC3D0);
                    if (field.lastField()) {
                        gui.fill(cx + 1, rowBottom, cx + rowW + 1, rowBottom + 1, 0x18000000);
                    }
                } else {
                    gui.hLine(cx + 3, cx + rowW - 2, rowBottom - 1, 0xFFE1E7F0);
                }
                gui.fill(cx + 1, rowY, cx + 3, closeBottom ? rowBottom - 1 : rowBottom, 0xFF93A3B8);
            } else if (row instanceof EmptyRow) {
                gui.fill(cx + rowW, rowY, cx + rowW + 1, rowBottom, 0x1E000000);
                gui.fill(cx, rowY, cx + rowW, rowBottom, 0xFFF9FBFE);
                gui.vLine(cx, rowY, rowBottom - 1, 0xFFBAC3D0);
                gui.vLine(cx + rowW - 1, rowY, rowBottom - 1, 0xFFBAC3D0);
                if (firstVisible) {
                    gui.hLine(cx, cx + rowW - 1, rowY, 0xFFBAC3D0);
                }
                gui.hLine(cx, cx + rowW - 1, rowBottom - 1, 0xFFBAC3D0);
                gui.fill(cx + 1, rowBottom, cx + rowW + 1, rowBottom + 1, 0x18000000);
                gui.fill(cx + 1, rowY, cx + 3, rowBottom - 1, 0xFFB8C2D0);
            }
        }

        if (hasScrollbar) {
            int trackX = cx + cw - 6;
            int trackTop = cy + LIST_TOP_OFFSET;
            int trackHeight = Math.max(24, visible * rh);
            AquaTheme.drawVerticalScrollbar(
                    gui, trackX, trackTop, trackHeight,
                    scroll, maxScroll, visible, rows.size());
        }
    }

    @Override
    public void renderLabels(GuiGraphics gui, ITrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        ITrainsDraftState draft = ctx.draft();
        Font font = ctx.font();
        List<Row> rows = collectRows(draft);
        if (rows.isEmpty()) {
            AquaTheme.drawText(gui, font, Component.translatable("gui.hexie.itrains.no_targets"),
                    cx, cy + 4, AquaTheme.TEXT_SECONDARY);
            return;
        }

        int rh = rowHeight(ctx);
        int visible = visibleRows(ctx);
        int maxScroll = Math.max(0, rows.size() - visible);
        int scroll = clampScroll(draft, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int rowW = cw - (hasScrollbar ? SCROLLBAR_PAD : 0);
        int labelW = labelWidth(rowW);
        int visibleEnd = Math.min(rows.size(), scroll + visible);

        for (int idx = scroll; idx < visibleEnd; idx++) {
            Row row = rows.get(idx);
            int rowY = cy + LIST_TOP_OFFSET + (idx - scroll) * rh;
            int rowBottom = rowY + rh;

            if (row instanceof HeaderRow header) {
                int top = (idx == scroll || header.firstInList()) ? rowY : rowY + 2;
                int textY = top + Math.max(2, (rowBottom - top - 9) / 2);
                Component hitComp = Component.translatable("gui.hexie.itrains.hits", header.facet().hitCount());
                int hitW = AquaTheme.textWidth(font, hitComp);
                int titleMaxW = Math.max(24, rowW - hitW - 18);
                String titleStr = AquaTheme.trimText(font, resolveLabel(header.facet().displayKey()).getString(), titleMaxW);
                AquaTheme.drawText(gui, font, titleStr, cx + 7, textY, AquaTheme.TEXT_HEADER_NAVY);
                AquaTheme.drawText(gui, font, hitComp, cx + rowW - 6 - hitW, textY, AquaTheme.TEXT_SECONDARY);
            } else if (row instanceof FieldRow field) {
                int textY = rowY + (rh - 9) / 2;
                String keyStr = AquaTheme.trimText(font, resolveLabel(field.key()).getString(), labelW);
                AquaTheme.drawText(gui, font, keyStr, cx + 7, textY, AquaTheme.TEXT_PRIMARY);
            } else if (row instanceof EmptyRow) {
                int textY = rowY + (rh - 9) / 2;
                AquaTheme.drawText(gui, font, Component.translatable("gui.hexie.itrains.overview.none"),
                        cx + 7, textY, AquaTheme.TEXT_SECONDARY);
            }
        }
    }

    @Override
    public void renderOverlay(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {
        if (ctx.isColorPickerOpen()) {
            return;
        }
        ITrainsDraftState draft = ctx.draft();
        List<Row> rows = collectRows(draft);
        if (rows.isEmpty()) {
            return;
        }

        int cx = ctx.contentX();
        int cy = ctx.contentY();
        int cw = ctx.contentW();
        int rh = rowHeight(ctx);
        int visible = visibleRows(ctx);
        int maxScroll = Math.max(0, rows.size() - visible);
        int scroll = clampScroll(draft, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int rowW = cw - (hasScrollbar ? SCROLLBAR_PAD : 0);
        int visibleCount = Math.min(visible, rows.size() - scroll);
        int listTop = cy + LIST_TOP_OFFSET;

        if (mouseX < cx || mouseX >= cx + rowW || mouseY < listTop || mouseY >= listTop + visibleCount * rh) {
            return;
        }

        int idx = scroll + (mouseY - listTop) / rh;
        if (idx < 0 || idx >= rows.size()) {
            return;
        }

        Font font = ctx.font();
        Row row = rows.get(idx);
        if (row instanceof HeaderRow header) {
            Component titleComp = resolveLabel(header.facet().displayKey());
            Component hitComp = Component.translatable("gui.hexie.itrains.hits", header.facet().hitCount());
            int titleMaxW = Math.max(24, rowW - AquaTheme.textWidth(font, hitComp) - 18);
            boolean clipped = AquaTheme.textWidth(font, titleComp) > titleMaxW;
            boolean distinctId = !header.facet().displayKey().equals(header.facet().facetId());
            if (clipped || distinctId) {
                Component tip = distinctId
                        ? titleComp.copy().append(Component.literal(" (" + header.facet().facetId() + ")"))
                        : titleComp;
                gui.renderTooltip(font, tip, mouseX, mouseY);
            }
        } else if (row instanceof FieldRow field) {
            int labelW = labelWidth(rowW);
            if (mouseX < cx + 7 + labelW) {
                Component keyComp = resolveLabel(field.key());
                if (AquaTheme.textWidth(font, keyComp) > labelW) {
                    gui.renderTooltip(font, keyComp, mouseX, mouseY);
                }
            }
        }
    }

    @Override
    public boolean mouseScrolled(ITrainsPaneContext ctx, double mouseX, double mouseY, double scrollY) {
        if (scrollY == 0.0) {
            return false;
        }
        ITrainsDraftState draft = ctx.draft();
        List<Row> rows = collectRows(draft);
        int maxScroll = Math.max(0, rows.size() - visibleRows(ctx));
        if (maxScroll <= 0) {
            return false;
        }
        int current = clampScroll(draft, maxScroll);
        int next = Mth.clamp(current + (scrollY > 0.0 ? -1 : 1), 0, maxScroll);
        if (next != current) {
            ctx.flushActive();
            scrollByDraft.put(draft, next);
            ctx.requestRebuild();
        }
        return true;
    }

    private int clampScroll(ITrainsDraftState draft, int maxScroll) {
        int clamped = Mth.clamp(scrollByDraft.getOrDefault(draft, 0), 0, maxScroll);
        scrollByDraft.put(draft, clamped);
        return clamped;
    }

    private static List<Row> collectRows(ITrainsDraftState draft) {
        List<ITrainsSnapshot.ExtraFacetSnapshot> facets = draft.initial.extraFacets();
        if (facets.isEmpty()) {
            return List.of();
        }
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < facets.size(); i++) {
            ITrainsSnapshot.ExtraFacetSnapshot facet = facets.get(i);
            rows.add(new HeaderRow(facet, i == 0));

            Set<String> keys = new LinkedHashSet<>(facet.values().keySet());
            Map<String, String> draftMap = draft.extraFacets.get(facet.facetId());
            if (draftMap != null && !draftMap.isEmpty()) {
                keys.addAll(draftMap.keySet());
            }

            if (keys.isEmpty()) {
                rows.add(EmptyRow.INSTANCE);
            } else {
                List<String> orderedKeys = List.copyOf(keys);
                for (int k = 0; k < orderedKeys.size(); k++) {
                    rows.add(new FieldRow(facet.facetId(), orderedKeys.get(k), k == orderedKeys.size() - 1));
                }
            }
        }
        return rows;
    }

    private static Component resolveLabel(String keyOrLiteral) {
        if (keyOrLiteral == null || keyOrLiteral.isEmpty()) {
            return Component.empty();
        }
        if (Language.getInstance().has(keyOrLiteral)) {
            return Component.translatable(keyOrLiteral);
        }
        return Component.literal(keyOrLiteral);
    }

    private static int rowHeight(ITrainsPaneContext ctx) {
        return ctx.isCompact() ? ROW_H_COMPACT : ROW_H_NORMAL;
    }

    private static int boxHeight(ITrainsPaneContext ctx) {
        return ctx.isCompact() ? BOX_H_COMPACT : BOX_H_NORMAL;
    }

    private static int visibleRows(ITrainsPaneContext ctx) {
        int rh = rowHeight(ctx);
        int available = Math.max(rh, ctx.contentH() - LIST_TOP_OFFSET - 4);
        return Math.max(1, available / rh);
    }

    private static int labelWidth(int rowW) {
        int ideal = Mth.clamp((rowW * 36) / 100, 56, 112);
        return Math.max(36, Math.min(ideal, rowW - 64));
    }
}
