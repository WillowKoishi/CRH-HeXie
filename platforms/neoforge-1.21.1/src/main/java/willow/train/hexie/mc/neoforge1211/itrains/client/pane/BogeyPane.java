package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.itrains.ITrainsCategory;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsTemplateModel.BogeyEntryData;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaIntSlider;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.running.bogey.BogeyTuning;

/** Editing pane for carriage floor height and per-bogey longitudinal offset / reversal (转向架). */
public final class BogeyPane implements ITrainsCategoryPane {
    private static final int BOGEY_LIST_OFFSET_Y = 52;
    private static final int BOGEY_CARD_H = 54;
    private static final int BOGEY_CARD_GAP = 4;

    private static int visibleCards(ITrainsPaneContext ctx) {
        int available = Math.max(BOGEY_CARD_H, ctx.contentH() - BOGEY_LIST_OFFSET_Y - 4);
        return Math.max(1, (available + BOGEY_CARD_GAP) / (BOGEY_CARD_H + BOGEY_CARD_GAP));
    }

    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {
        ITrainsDraftState draft = ctx.draft();
        int stepW = 18;
        int defBtnW = 32;
        int origBtnW = 38;
        int sliderW = Math.max(54, w - stepW * 2 - defBtnW - origBtnW - 12);
        int heightRowY = y + 12;

        AquaIntSlider heightSlider = new AquaIntSlider(
                x + stepW + 2, heightRowY, sliderW, 18,
                BogeyTuning.MIN_HEIGHT, BogeyTuning.MAX_HEIGHT, draft.bogey.floorHeight(),
                BogeyPane::formatFloorHeight,
                val -> {
                    draft.bogey = draft.bogey.withFloorHeight(val);
                    ctx.markCategorySelected(ITrainsCategory.BOGEY);
                });

        ctx.addWidget(AquaButton.toolbar(x, heightRowY, stepW, 18, Component.literal("-"), b -> {
            int next = BogeyTuning.clampHeight(draft.bogey.floorHeight() - 1);
            draft.bogey = draft.bogey.withFloorHeight(next);
            heightSlider.setIntValue(next);
            ctx.markCategorySelected(ITrainsCategory.BOGEY);
        }));

        ctx.addWidget(heightSlider);

        int plusX = x + stepW + 2 + sliderW + 2;
        ctx.addWidget(AquaButton.toolbar(plusX, heightRowY, stepW, 18, Component.literal("+"), b -> {
            int next = BogeyTuning.clampHeight(draft.bogey.floorHeight() + 1);
            draft.bogey = draft.bogey.withFloorHeight(next);
            heightSlider.setIntValue(next);
            ctx.markCategorySelected(ITrainsCategory.BOGEY);
        }));

        int defX = plusX + stepW + 4;
        ctx.addWidget(AquaButton.silver(defX, heightRowY, defBtnW, 18,
                Component.translatable("gui.hexie.itrains.bogey_height_default_btn"), b -> {
                    draft.bogey = draft.bogey.withFloorHeight(BogeyTuning.DEFAULT_HEIGHT);
                    heightSlider.setIntValue(BogeyTuning.DEFAULT_HEIGHT);
                    ctx.markCategorySelected(ITrainsCategory.BOGEY);
                }));

        int origX = defX + defBtnW + 2;
        ctx.addWidget(AquaButton.silver(origX, heightRowY, Math.max(origBtnW, x + w - origX), 18,
                Component.translatable("gui.hexie.itrains.bogey_height_orig_btn"), b -> {
                    draft.bogey = draft.bogey.withFloorHeight(BogeyTuning.ORIGINAL_HEIGHT);
                    heightSlider.setIntValue(BogeyTuning.ORIGINAL_HEIGHT);
                    ctx.markCategorySelected(ITrainsCategory.BOGEY);
                }));

        List<BogeyEntryData> entries = draft.bogey.entries();
        int maxCards = visibleCards(ctx);
        int maxScroll = Math.max(0, entries.size() - maxCards);
        draft.bogeyScroll = Mth.clamp(draft.bogeyScroll, 0, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int cardW = w - (hasScrollbar ? 8 : 0);
        int visibleEnd = Math.min(entries.size(), draft.bogeyScroll + maxCards);

        for (int idx = draft.bogeyScroll; idx < visibleEnd; idx++) {
            final int bogeyIdx = idx;
            BogeyEntryData entry = entries.get(bogeyIdx);
            int cardY = y + BOGEY_LIST_OFFSET_Y + (bogeyIdx - draft.bogeyScroll) * (BOGEY_CARD_H + BOGEY_CARD_GAP);

            int revW = 74;
            ctx.addWidget(AquaButton.toggle(x + cardW - revW - 4, cardY + 3, revW, 16,
                    Component.translatable(entry.reversed()
                            ? "gui.hexie.itrains.bogey_dir_reversed"
                            : "gui.hexie.itrains.bogey_dir_normal"),
                    entry.reversed(),
                    b -> {
                        BogeyEntryData current = draft.bogey.entries().get(bogeyIdx);
                        draft.bogey = draft.bogey.withEntry(bogeyIdx, current.withReversed(!current.reversed()));
                        ctx.markCategorySelected(ITrainsCategory.BOGEY);
                        ctx.requestRebuild();
                    }));

            int ctrlX = x + 6;
            int ctrlY = cardY + 32;
            int innerW = cardW - 12;
            int resetW = 34;
            int offSliderW = Math.max(48, innerW - stepW * 2 - resetW - 8);

            AquaIntSlider offsetSlider = new AquaIntSlider(
                    ctrlX + stepW + 2, ctrlY, offSliderW, 18,
                    BogeyTuning.MIN_LONGITUDINAL, BogeyTuning.MAX_LONGITUDINAL, entry.longitudinal(),
                    BogeyPane::formatLongitudinal,
                    val -> {
                        BogeyEntryData current = draft.bogey.entries().get(bogeyIdx);
                        draft.bogey = draft.bogey.withEntry(bogeyIdx, current.withLongitudinal(val));
                        ctx.markCategorySelected(ITrainsCategory.BOGEY);
                    });

            ctx.addWidget(AquaButton.toolbar(ctrlX, ctrlY, stepW, 18, Component.literal("-"), b -> {
                BogeyEntryData current = draft.bogey.entries().get(bogeyIdx);
                int next = BogeyTuning.clampLongitudinal(current.longitudinal() - 1);
                draft.bogey = draft.bogey.withEntry(bogeyIdx, current.withLongitudinal(next));
                offsetSlider.setIntValue(next);
                ctx.markCategorySelected(ITrainsCategory.BOGEY);
            }));

            ctx.addWidget(offsetSlider);

            int offPlusX = ctrlX + stepW + 2 + offSliderW + 2;
            ctx.addWidget(AquaButton.toolbar(offPlusX, ctrlY, stepW, 18, Component.literal("+"), b -> {
                BogeyEntryData current = draft.bogey.entries().get(bogeyIdx);
                int next = BogeyTuning.clampLongitudinal(current.longitudinal() + 1);
                draft.bogey = draft.bogey.withEntry(bogeyIdx, current.withLongitudinal(next));
                offsetSlider.setIntValue(next);
                ctx.markCategorySelected(ITrainsCategory.BOGEY);
            }));

            int resetX = offPlusX + stepW + 4;
            ctx.addWidget(AquaButton.silver(resetX, ctrlY, Math.max(resetW, ctrlX + innerW - resetX), 18,
                    Component.translatable("gui.hexie.itrains.bogey_reset"), b -> {
                        BogeyEntryData current = draft.bogey.entries().get(bogeyIdx);
                        draft.bogey = draft.bogey.withEntry(bogeyIdx, current.withLongitudinal(0));
                        offsetSlider.setIntValue(0);
                        ctx.markCategorySelected(ITrainsCategory.BOGEY);
                    }));
        }
    }

    @Override
    public void renderBg(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {
        ITrainsDraftState draft = ctx.draft();
        int cx = ctx.contentX();
        int cy = ctx.contentY();
        int cw = ctx.contentW();

        gui.hLine(cx, cx + cw - 1, cy + 35, 0xFFC5CDD8);
        gui.hLine(cx, cx + cw - 1, cy + 36, 0xCCFFFFFF);

        List<BogeyEntryData> entries = draft.bogey.entries();
        int maxCards = visibleCards(ctx);
        int maxScroll = Math.max(0, entries.size() - maxCards);
        int scroll = Mth.clamp(draft.bogeyScroll, 0, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int cardW = cw - (hasScrollbar ? 8 : 0);
        int visibleEnd = Math.min(entries.size(), scroll + maxCards);

        for (int idx = scroll; idx < visibleEnd; idx++) {
            BogeyEntryData entry = entries.get(idx);
            int cardY = cy + BOGEY_LIST_OFFSET_Y + (idx - scroll) * (BOGEY_CARD_H + BOGEY_CARD_GAP);
            gui.fill(cx + 1, cardY + 1, cx + cardW + 1, cardY + BOGEY_CARD_H + 1, 0x22000000);
            gui.fill(cx, cardY, cx + cardW, cardY + BOGEY_CARD_H, 0xFFF9FBFE);
            gui.renderOutline(cx, cardY, cardW, BOGEY_CARD_H, 0xFFBAC3D0);
            int accent = entry.nearest() ? AquaTheme.AQUA_BLUE : 0xFF93A3B8;
            gui.fill(cx + 1, cardY + 1, cx + 3, cardY + BOGEY_CARD_H - 1, accent);
        }

        if (hasScrollbar) {
            int trackX = cx + cw - 6;
            int trackTop = cy + BOGEY_LIST_OFFSET_Y;
            int trackHeight = Math.max(24, maxCards * (BOGEY_CARD_H + BOGEY_CARD_GAP) - BOGEY_CARD_GAP);
            AquaTheme.drawVerticalScrollbar(
                    gui, trackX, trackTop, trackHeight,
                    scroll, maxScroll, maxCards, entries.size());
        }
    }

    @Override
    public void renderLabels(GuiGraphics gui, ITrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        ITrainsDraftState draft = ctx.draft();
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.bogey_height_label"), cx, cy + 1, AquaTheme.TEXT_PRIMARY);

        List<BogeyEntryData> entries = draft.bogey.entries();
        int count = entries.size();
        int maxCards = visibleCards(ctx);
        int maxScroll = Math.max(0, count - maxCards);
        int scroll = Mth.clamp(draft.bogeyScroll, 0, maxScroll);
        Component listHeader = count <= 1
                ? Component.translatable("gui.hexie.itrains.bogey_list_single")
                : Component.translatable(maxScroll > 0
                        ? "gui.hexie.itrains.bogey_list_multi_scroll"
                        : "gui.hexie.itrains.bogey_list_multi", count);
        AquaTheme.drawText(gui, ctx.font(), listHeader, cx, cy + 40, AquaTheme.TEXT_HEADER_NAVY);

        int visibleEnd = Math.min(count, scroll + maxCards);
        for (int idx = scroll; idx < visibleEnd; idx++) {
            BogeyEntryData entry = entries.get(idx);
            int cardY = cy + BOGEY_LIST_OFFSET_Y + (idx - scroll) * (BOGEY_CARD_H + BOGEY_CARD_GAP);
            AquaTheme.drawText(gui, ctx.font(), bogeyCardTitle(idx, count, entry), cx + 6, cardY + 6,
                    entry.nearest() ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
            AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.bogey_offset_label"),
                    cx + 6, cardY + 21, AquaTheme.TEXT_SECONDARY);
        }
    }

    @Override
    public boolean mouseScrolled(ITrainsPaneContext ctx, double mouseX, double mouseY, double scrollY) {
        if (scrollY == 0.0) return false;
        ITrainsDraftState draft = ctx.draft();
        int maxScroll = Math.max(0, draft.bogey.entries().size() - visibleCards(ctx));
        if (maxScroll <= 0) return false;
        int next = Mth.clamp(draft.bogeyScroll + (scrollY > 0.0 ? -1 : 1), 0, maxScroll);
        if (next != draft.bogeyScroll) {
            draft.bogeyScroll = next;
            ctx.requestRebuild();
        }
        return true;
    }

    public static Component formatFloorHeight(int height) {
        if (ITrainsPresets.isOriginalFloorHeight(height)) {
            return Component.translatable(ITrainsPresets.FLOOR_HEIGHT_ORIGINAL_LANG_KEY);
        }
        return Component.literal(ITrainsPresets.formatFloorHeightMeters(height));
    }

    private static Component formatLongitudinal(int offset) {
        return Component.literal(ITrainsPresets.formatLongitudinal(offset));
    }

    private static Component bogeyCardTitle(int index, int total, BogeyEntryData entry) {
        if (total <= 1) {
            return Component.translatable("gui.hexie.itrains.bogey_single");
        }
        var label = Component.translatable("gui.hexie.itrains.bogey_item", index + 1);
        if (!entry.sideKey().isEmpty()) {
            label = label.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.itrains.bogey_side." + entry.sideKey()));
        }
        if (entry.nearest()) {
            label = label.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.itrains.bogey_nearest"));
        }
        return label;
    }
}
