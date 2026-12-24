package willow.train.hexie.mc.neoforge1211.running;

import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.bogey.BogeyPreviewViewport;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BogeyType;

/**
 * Original-HeXie-style 303x203 3D Bogey Selection Screen using {@code hexie:textures/gui/bogey_selection.png}
 * (512x256) with native slot strips, marquee-clipped shadowed labels, scroll/click category &amp; page
 * selectors, interactive 3D preview viewport (Channel D), and a live longitudinal offset (-8..+8)
 * adjustment box right beneath the preview.
 */
public final class BogeySelectionScreen extends AbstractContainerScreen<BogeySelectionMenu> {
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath("hexie", "textures/gui/bogey_selection.png");
    private static final int WIN_W = 303;
    private static final int WIN_H = 203;
    private static final int ROWS_PER_PAGE = 5;
    private static final int TITLE_COLOR = 0x592424;
    private static final int TOOLTIP_ACCENT = 0x5391E1;

    private static final int PREVIEW_X = 139;
    private static final int PREVIEW_Y = 67;
    private static final int PREVIEW_W = 148;
    private static final int PREVIEW_H = 72;

    private static final int OFFSET_BAR_X = 139;
    private static final int OFFSET_BAR_Y = 148;
    private static final int OFFSET_BAR_W = 148;
    private static final int OFFSET_BAR_H = 18;

    private final List<BogeyType> entries;
    private final List<String> categories;
    private final List<Boolean> roots;
    private final int initialFloorHeight;
    private final String initialBogeyTypeId;
    private final String hostFloorBlockKey;

    private List<String> visibleCategories = List.of();
    private List<Integer> visibleIndices = List.of();
    private int rootIdx = 0;
    private int categoryIdx = 0;
    private int page = 0;
    private int selectedIdx;
    private int longitudinal;
    private boolean reversed;
    private double previewYaw = -135.0;
    private double previewPitch = 20.0;
    private boolean draggingPreview = false;

    private EditBox offsetBox;
    private Button reverseButton;
    private boolean updatingOffsetBox = false;

    public BogeySelectionScreen(BogeySelectionMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        this.imageWidth = WIN_W;
        this.imageHeight = WIN_H;
        this.entries = menu.catalog();
        this.categories = entries.stream().map(BogeyType::category).distinct().toList();
        this.roots = categories.stream().map(c -> BogeyRegistry.CATEGORY_ADDON.equalsIgnoreCase(c)).distinct().toList();
        this.selectedIdx = Math.max(0, Math.min(entries.size() - 1, menu.initialSelection()));
        this.reversed = menu.initialReversed();
        this.initialFloorHeight = menu.initialFloorHeight();
        this.initialBogeyTypeId = (!entries.isEmpty() && selectedIdx >= 0 && selectedIdx < entries.size())
                ? entries.get(selectedIdx).id().toString()
                : "hexie:cw2";
        this.longitudinal = BogeyTuning.clampLongitudinal(menu.initialLongitudinal());
        this.hostFloorBlockKey = menu.hostFloorBlockKey();

        if (!entries.isEmpty() && !roots.isEmpty()) {
            boolean selAddon = BogeyRegistry.CATEGORY_ADDON.equalsIgnoreCase(entries.get(selectedIdx).category());
            int ri = roots.indexOf(selAddon);
            if (ri >= 0) this.rootIdx = ri;
        }
        refilterCategories();
        if (!entries.isEmpty() && !visibleCategories.isEmpty()) {
            int ci = visibleCategories.indexOf(entries.get(selectedIdx).category());
            if (ci >= 0) this.categoryIdx = ci;
        }
        refilterEntries();
        int selPos = visibleIndices.indexOf(selectedIdx);
        if (selPos >= 0) this.page = selPos / rowsPerPage();
    }

    private boolean hasSubcategory() {
        return !roots.isEmpty() && !roots.get(rootIdx);
    }

    private int rowsPerPage() {
        return hasSubcategory() ? ROWS_PER_PAGE : 6;
    }

    private int totalPages() {
        return Math.max(1, (visibleIndices.size() + rowsPerPage() - 1) / rowsPerPage());
    }

    private void refilterCategories() {
        if (roots.isEmpty()) {
            visibleCategories = List.of();
            return;
        }
        boolean wantAddon = roots.get(rootIdx);
        visibleCategories = categories.stream()
                .filter(c -> BogeyRegistry.CATEGORY_ADDON.equalsIgnoreCase(c) == wantAddon)
                .toList();
        categoryIdx = Math.max(0, Math.min(categoryIdx, Math.max(0, visibleCategories.size() - 1)));
    }

    private void refilterEntries() {
        if (visibleCategories.isEmpty()) {
            visibleIndices = List.of();
            return;
        }
        String cat = visibleCategories.get(categoryIdx);
        visibleIndices = IntStream.range(0, entries.size())
                .filter(i -> entries.get(i).category().equals(cat))
                .boxed().toList();
        int maxPage = Math.max(0, (visibleIndices.size() - 1) / rowsPerPage());
        page = Math.max(0, Math.min(page, maxPage));
    }

    @Override
    protected void init() {
        super.init();
        int x = leftPos;
        int y = topPos;

        // Longitudinal offset adjustment controls directly beneath the 3D preview box
        addRenderableWidget(Button.builder(Component.literal("-"), b -> setLongitudinal(longitudinal - 1))
                .bounds(x + 190, y + OFFSET_BAR_Y + 1, 16, 16)
                .build());

        offsetBox = new EditBox(font, x + 208, y + OFFSET_BAR_Y + 2, 30, 14,
                Component.translatable("gui.hexie.bogey_selection.longitudinal"));
        offsetBox.setMaxLength(3);
        offsetBox.setValue(Integer.toString(longitudinal));
        offsetBox.setFilter(s -> s.isEmpty() || s.equals("-") || s.equals("+") || s.matches("[+-]?\\d+"));
        offsetBox.setResponder(raw -> {
            if (updatingOffsetBox) return;
            if (raw == null || raw.isEmpty() || raw.equals("-") || raw.equals("+")) return;
            try {
                int parsed = Integer.parseInt(raw);
                longitudinal = BogeyTuning.clampLongitudinal(parsed);
            } catch (NumberFormatException ignored) {
                // Keep previous valid offset
            }
        });
        addRenderableWidget(offsetBox);

        addRenderableWidget(Button.builder(Component.literal("+"), b -> setLongitudinal(longitudinal + 1))
                .bounds(x + 240, y + OFFSET_BAR_Y + 1, 16, 16)
                .build());

        // Reverse bogey toggle aligned with bottom confirm bar beneath preview/offset controls
        reverseButton = Button.builder(reverseButtonLabel(), b -> toggleReversed())
                .bounds(x + PREVIEW_X, y + 179, 124, 18)
                .build();
        addRenderableWidget(reverseButton);

        // Original HeXie confirm icon button position: (x + 270, y + 179, 18x18)
        Button confirm = Button.builder(Component.literal("\u2714"), b -> confirmAndClose())
                .bounds(x + 270, y + 179, 18, 18)
                .build();
        confirm.active = selectedIdx >= 0 && selectedIdx < entries.size();
        addRenderableWidget(confirm);
    }

    private Component reverseButtonLabel() {
        return reversed
                ? Component.translatableWithFallback("gui.hexie.bogey_selection.reversed", "Reversed")
                        .withStyle(ChatFormatting.GOLD)
                : Component.translatableWithFallback("gui.hexie.bogey_selection.reverse", "Reverse Bogey");
    }

    private void toggleReversed() {
        this.reversed = !this.reversed;
        if (reverseButton != null) {
            reverseButton.setMessage(reverseButtonLabel());
        }
    }

    private void setLongitudinal(int next) {
        int clamped = BogeyTuning.clampLongitudinal(next);
        this.longitudinal = clamped;
        if (offsetBox != null) {
            updatingOffsetBox = true;
            offsetBox.setValue(Integer.toString(clamped));
            updatingOffsetBox = false;
        }
    }

    private void confirmAndClose() {
        if (selectedIdx >= 0 && selectedIdx < entries.size()) {
            BogeyType sel = entries.get(selectedIdx);
            BogeyAttachmentStore.sendSelectionApply(menu.bogeyPos(), sel.id().toString(), longitudinal, reversed);
        }
        onClose();
    }

    private int previewFloorHeightForSelected(BogeyType sel) {
        int oldDefault = BogeyTuning.defaultFloorHeightFor(initialBogeyTypeId);
        int newDefault = BogeyTuning.defaultFloorHeightFor(sel.id().toString());
        return initialFloorHeight == oldDefault ? newDefault : initialFloorHeight;
    }

    private static Component toComponent(TextSpec spec, String fallback) {
        if (spec instanceof TextSpec.Translatable t) {
            return Component.translatableWithFallback(t.key(), fallback, t.args().toArray());
        }
        if (spec instanceof TextSpec.Literal l && !l.text().isBlank()) {
            return Component.literal(l.text());
        }
        return Component.literal(fallback);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;

        // 1. Original 303x203 window background + blank-out patch over baked physics button
        g.blit(TEXTURE, x, y, 0, 0, WIN_W, WIN_H, 512, 256);
        g.blit(TEXTURE, x + 7, y + 179, 32, 179, 18, 18, 512, 256);

        // 2. Left column: Root category selector (x+7, y+20, 120x18)
        if (!roots.isEmpty()) {
            boolean hoverRoot = inRect(mouseX, mouseY, x + 7, y + 20, 120, 18);
            if (hoverRoot) g.fill(x + 8, y + 21, x + 126, y + 37, 0x28FFFFFF);
            boolean isAddon = roots.get(rootIdx);
            Component rootLabel = isAddon
                    ? Component.translatableWithFallback(BogeyRegistry.KEY_ADDON_CATEGORY, "Addon")
                    : Component.translatableWithFallback(BogeyRegistry.KEY_ROOT_HEXIE_CATEGORY, "HeXie");
            drawMarqueeLabel(g, rootLabel, x + 7, y + 20, 120, 18, 5, 0xFFFFFFFF);
        }

        // 3. Left column: Subcategory slot strip (u=303, v=0, 123x18) at (x+7, y+38)
        if (hasSubcategory() && !visibleCategories.isEmpty()) {
            g.blit(TEXTURE, x + 7, y + 38, 303, 0, 123, 18, 512, 256);
            boolean hoverCat = inRect(mouseX, mouseY, x + 7, y + 38, 120, 18);
            if (hoverCat) g.fill(x + 8, y + 39, x + 126, y + 55, 0x28FFFFFF);
            String cat = visibleCategories.get(categoryIdx);
            Component catText = Component.translatableWithFallback(
                    BogeyRegistry.CATEGORY_LANG_PREFIX + cat.toLowerCase(Locale.ROOT), cat);
            drawMarqueeLabel(g, catText, x + 7, y + 38, 120, 18, 5, 0xFFFFFFFF);
        }

        // 4. Left column: Entry rows using authentic texture row strip (u=303, v=18, 120x18)
        int rpp = rowsPerPage();
        for (int row = 0; row < rpp; row++) {
            int listIdx = page * rpp + row;
            if (listIdx >= visibleIndices.size()) break;
            int entryIdx = visibleIndices.get(listIdx);
            BogeyType bt = entries.get(entryIdx);
            int rowX = x + 7;
            int rowY = y + 40 + (row + (hasSubcategory() ? 1 : 0)) * 18;
            g.blit(TEXTURE, rowX, rowY, 303, 18, 120, 18, 512, 256);

            boolean isSel = entryIdx == selectedIdx;
            boolean isHover = inRect(mouseX, mouseY, rowX, rowY, 120, 18);
            if (isSel) {
                g.fill(rowX + 1, rowY + 1, rowX + 119, rowY + 17, 0x44F2C96B);
                g.renderOutline(rowX, rowY, 120, 18, 0xFFE8BE5A);
            } else if (isHover) {
                g.fill(rowX + 1, rowY + 1, rowX + 119, rowY + 17, 0x24FFFFFF);
            }
            Component nameComp = toComponent(bt.displayName(), bt.id().path());
            drawMarqueeLabel(g, nameComp, rowX, rowY, 120, 18, 4, isSel ? 0xFFFFF3C4 : 0xFFFFFFFF);
        }

        // 5. Left column: Page selector (x+25, y+150, 84x18) matching original layout
        boolean hoverPage = inRect(mouseX, mouseY, x + 25, y + 150, 84, 18);
        if (hoverPage) g.fill(x + 26, y + 151, x + 108, y + 167, 0x24FFFFFF);
        Component pageStr = Component.translatableWithFallback(
                "gui.hexie.bogey_selection.page_format", "Page " + (page + 1), page + 1);
        g.drawCenteredString(font, pageStr, x + 67, y + 155, 0xFFFFFFFF);
        g.drawString(font, "<", x + 13, y + 155, inRect(mouseX, mouseY, x + 7, y + 150, 18, 18) ? 0xFFFFE082 : 0xFFCBD5E1, true);
        g.drawString(font, ">", x + 115, y + 155, inRect(mouseX, mouseY, x + 109, y + 150, 18, 18) ? 0xFFFFE082 : 0xFFCBD5E1, true);

        // 6. Right column: 3D Preview Viewport (x+139, y+67, 148x72) + metadata headers
        int vx = x + PREVIEW_X;
        int vy = y + PREVIEW_Y;
        g.fill(vx, vy, vx + PREVIEW_W, vy + PREVIEW_H, 0xFF141820);
        if (!entries.isEmpty() && selectedIdx >= 0 && selectedIdx < entries.size()) {
            BogeyType sel = entries.get(selectedIdx);
            double distM = BogeyPreviewViewport.previewDistanceMeters(Util.getMillis());
            double wheelDeg = BogeyPreviewViewport.wheelAngleDeg(distM, sel.model().geometry().wheelRadius());
            String topKey = sel.blockId() == null ? null : BogeySelectionMenu.blockStateKeyForBogeyType(sel.id().toString());
            int effectiveHeight = previewFloorHeightForSelected(sel);
            Viewport3DRequest req = BogeyPreviewViewport.buildPreview(
                    sel, previewYaw, previewPitch, wheelDeg, reversed,
                    effectiveHeight, longitudinal, distM, topKey, hostFloorBlockKey, true,
                    PREVIEW_W, PREVIEW_H);
            g.flush();
            HexieCore.renderer().renderGuiViewport(req, vx, vy, PREVIEW_W, PREVIEW_H);

            Component selName = toComponent(sel.displayName(), sel.id().path());
            drawMarqueeLabel(g, selName, x + 138, y + 20, 150, 18, 3, 0xFFFFFFFF);
            Component axleLabel = !sel.model().geometry().hasWheels()
                    ? Component.translatable("gui.hexie.bogey_selection.no_wheels")
                    : Component.literal(Long.toString(Math.round(sel.model().geometry().axleSpan())));
            drawMarqueeLabel(g, axleLabel, x + 156, y + 38, 42, 18, 3, 0xFFFFFFFF);
            Component trackLabel = Component.translatableWithFallback(
                    BogeyRegistry.KEY_GAUGE_STANDARD, "Standard");
            drawMarqueeLabel(g, trackLabel, x + 216, y + 38, 72, 18, 3, 0xFFE2E8F0);
        }

        // 7. Right column: Longitudinal offset panel beneath preview
        int ox = x + OFFSET_BAR_X;
        int oy = y + OFFSET_BAR_Y;
        g.fill(ox, oy, ox + OFFSET_BAR_W, oy + OFFSET_BAR_H, 0x6610141C);
        g.renderOutline(ox, oy, OFFSET_BAR_W, OFFSET_BAR_H, 0xFF3E4552);
        Component offsetLbl = Component.translatableWithFallback("gui.hexie.bogey_selection.longitudinal", "Offset");
        g.drawString(font, offsetLbl, ox + 4, oy + 5, 0xFFE2E8F0, true);
        String frac = (longitudinal > 0 ? "+" : "") + longitudinal + "/16";
        g.drawString(font, frac, x + 258, oy + 5, 0xFFFFE082, true);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, (WIN_W - 8) / 2 - font.width(title) / 2, 4, TITLE_COLOR, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        renderTooltips(g, mouseX, mouseY);
    }

    private void renderTooltips(GuiGraphics g, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        if (selectedIdx >= 0 && selectedIdx < entries.size()
                && !entries.get(selectedIdx).model().geometry().hasWheels()
                && (inRect(mouseX, mouseY, x + 156, y + 38, 42, 18)
                    || inRect(mouseX, mouseY, x + 138, y + 20, 150, 18))) {
            g.renderComponentTooltip(font, List.of(
                    Component.translatable("tooltip.hexie.articulated_plate.support").withStyle(ChatFormatting.GRAY),
                    Component.translatable("tooltip.hexie.articulated_plate.mount").withStyle(ChatFormatting.GRAY)),
                    mouseX, mouseY);
        } else if (inRect(mouseX, mouseY, x + 156, y + 38, 42, 18)) {
            g.renderTooltip(font,
                    Component.translatableWithFallback("gui.hexie.bogey_selection.axle_spacing", "Axle Spacing")
                            .withStyle(s -> s.withColor(TOOLTIP_ACCENT)),
                    mouseX, mouseY);
        } else if (inRect(mouseX, mouseY, x + 216, y + 38, 72, 18)) {
            List<Component> lines = List.of(
                    Component.translatableWithFallback("gui.hexie.bogey_selection.track_type", "Track Type")
                            .withStyle(s -> s.withColor(TOOLTIP_ACCENT)),
                    Component.translatableWithFallback(BogeyRegistry.KEY_GAUGE_STANDARD, "Standard")
                            .withStyle(ChatFormatting.GRAY));
            g.renderComponentTooltip(font, lines, mouseX, mouseY);
        } else if (inRect(mouseX, mouseY, x + OFFSET_BAR_X, y + OFFSET_BAR_Y, OFFSET_BAR_W, OFFSET_BAR_H)) {
            g.renderTooltip(font,
                    Component.translatableWithFallback("gui.hexie.bogey_selection.longitudinal_hint",
                                    "Longitudinal offset (-8..8 / 16)")
                            .withStyle(s -> s.withColor(TOOLTIP_ACCENT)),
                    mouseX, mouseY);
        }
    }

    private void drawMarqueeLabel(GuiGraphics g, Component text, int boxX, int boxY, int boxW, int boxH,
                                  int margin, int color) {
        int innerX = boxX + margin;
        int innerW = Math.max(4, boxW - margin * 2);
        int textW = font.width(text);
        int drawX = innerX;
        if (textW > innerW) {
            int overflow = textW - innerW;
            double periodSec = Math.max(overflow * 0.5, 3.0);
            double t = (Util.getMillis() * 0.001) % (periodSec * 2.0);
            double frac = 0.5 - 0.5 * Math.cos(Math.PI * t / periodSec);
            drawX = innerX - (int) Math.round(overflow * frac);
        }
        int drawY = boxY + (boxH - font.lineHeight) / 2 + 1;
        g.enableScissor(innerX, boxY, innerX + innerW, boxY + boxH);
        g.drawString(font, text, drawX, drawY, color, true);
        g.disableScissor();
    }

    private static boolean inRect(double mx, double my, int rx, int ry, int rw, int rh) {
        return mx >= rx && mx < rx + rw && my >= ry && my < ry + rh;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // Dispatch to child widgets (- / EditBox / + / Confirm) FIRST; do NOT call AbstractContainerScreen.super
        // unconditionally because AbstractContainerScreen.mouseClicked always returns true and would swallow
        // all clicks on the bogey rows, category strips, page arrows, and 3D preview!
        for (var child : this.children()) {
            if (child.mouseClicked(mouseX, mouseY, button)) {
                this.setFocused(child);
                if (button == 0) {
                    this.setDragging(true);
                }
                return true;
            }
        }
        if (offsetBox != null && offsetBox.isFocused()) {
            offsetBox.setFocused(false);
        }
        int x = leftPos;
        int y = topPos;

        if (button == 0 && inRect(mouseX, mouseY, x + PREVIEW_X, y + PREVIEW_Y, PREVIEW_W, PREVIEW_H)) {
            draggingPreview = true;
            return true;
        }
        if (button != 0) return false;

        // Root category click
        if (!roots.isEmpty() && inRect(mouseX, mouseY, x + 7, y + 20, 120, 18)) {
            if (roots.size() > 1) {
                rootIdx = (rootIdx + 1) % roots.size();
                categoryIdx = 0;
                page = 0;
                refilterCategories();
                refilterEntries();
            }
            return true;
        }

        // Subcategory click
        if (hasSubcategory() && !visibleCategories.isEmpty() && inRect(mouseX, mouseY, x + 7, y + 38, 120, 18)) {
            categoryIdx = (categoryIdx + 1) % visibleCategories.size();
            page = 0;
            refilterEntries();
            return true;
        }

        // Entry list row clicks
        int rpp = rowsPerPage();
        for (int row = 0; row < rpp; row++) {
            int listIdx = page * rpp + row;
            if (listIdx >= visibleIndices.size()) break;
            int rowY = y + 40 + (row + (hasSubcategory() ? 1 : 0)) * 18;
            if (inRect(mouseX, mouseY, x + 7, rowY, 120, 18)) {
                selectedIdx = visibleIndices.get(listIdx);
                return true;
            }
        }

        // Page prev / next / middle click
        if (inRect(mouseX, mouseY, x + 7, y + 150, 18, 18)) {
            page = (page + totalPages() - 1) % totalPages();
            return true;
        }
        if (inRect(mouseX, mouseY, x + 109, y + 150, 18, 18) || inRect(mouseX, mouseY, x + 25, y + 150, 84, 18)) {
            page = (page + 1) % totalPages();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int delta = scrollY > 0 ? -1 : (scrollY < 0 ? 1 : 0);
        if (delta == 0) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        int x = leftPos;
        int y = topPos;

        if (inRect(mouseX, mouseY, x + OFFSET_BAR_X, y + OFFSET_BAR_Y, OFFSET_BAR_W, OFFSET_BAR_H)) {
            setLongitudinal(longitudinal + (scrollY > 0 ? 1 : -1));
            return true;
        }
        if (!roots.isEmpty() && inRect(mouseX, mouseY, x + 7, y + 20, 120, 18)) {
            if (roots.size() > 1) {
                rootIdx = Math.floorMod(rootIdx + delta, roots.size());
                categoryIdx = 0;
                page = 0;
                refilterCategories();
                refilterEntries();
            }
            return true;
        }
        if (hasSubcategory() && !visibleCategories.isEmpty() && inRect(mouseX, mouseY, x + 7, y + 38, 120, 18)) {
            categoryIdx = Math.floorMod(categoryIdx + delta, visibleCategories.size());
            page = 0;
            refilterEntries();
            return true;
        }
        if (inRect(mouseX, mouseY, x + 7, y + 58, 120, 110)) {
            page = Math.floorMod(page + delta, totalPages());
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingPreview) {
            previewYaw = (previewYaw + dragX * 0.9) % 360.0;
            previewPitch = Math.max(-75.0, Math.min(75.0, previewPitch + dragY * 0.6));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        draggingPreview = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (offsetBox != null && offsetBox.isFocused()) {
            if (keyCode == 257 || keyCode == 335) { // Enter / KP_Enter
                offsetBox.setFocused(false);
                setLongitudinal(longitudinal);
                return true;
            }
            if (keyCode == 256) { // Escape
                onClose();
                return true;
            }
            if (offsetBox.keyPressed(keyCode, scanCode, modifiers)) {
                return true;
            }
            return true; // Prevent inventory key ('E') from closing screen while typing
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
