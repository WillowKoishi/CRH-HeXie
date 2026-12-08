package willow.train.hexie.mc.forge1201.running;

import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.bogey.BogeyPreviewViewport;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.running.bogey.BogeyType;

/**
 * Standalone MC 1.20.1 Forge 3D Bogey Selection Screen (mirror-symmetric with NeoForge 1.21.1).
 * Strictly obeys Negative Ban #8: renders live 3D preview via API-6 Channel D only.
 */
public final class BogeySelectionScreen extends AbstractContainerScreen<BogeySelectionMenu> {
    private static final int WIN_W = 320;
    private static final int WIN_H = 216;
    private static final int ROWS_PER_PAGE = 6;

    private final List<BogeyType> entries;
    private final List<String> categories;
    private List<Integer> visibleIndices = List.of();
    private int categoryIdx = 0;
    private int page = 0;
    private int selectedIdx;
    private double previewYaw = 35.0;
    private double previewPitch = 18.0;
    private boolean draggingPreview = false;

    public BogeySelectionScreen(BogeySelectionMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        this.imageWidth = WIN_W;
        this.imageHeight = WIN_H;
        this.entries = menu.catalog();
        this.categories = entries.stream().map(BogeyType::category).distinct().toList();
        this.selectedIdx = Math.max(0, Math.min(entries.size() - 1, menu.initialSelection()));
        if (!entries.isEmpty() && !categories.isEmpty()) {
            int ci = categories.indexOf(entries.get(selectedIdx).category());
            if (ci >= 0) this.categoryIdx = ci;
        }
        refilter();
    }

    private void refilter() {
        if (categories.isEmpty()) {
            visibleIndices = List.of();
            return;
        }
        String cat = categories.get(categoryIdx);
        visibleIndices = IntStream.range(0, entries.size())
                .filter(i -> entries.get(i).category().equals(cat))
                .boxed().toList();
        int maxPage = Math.max(0, (visibleIndices.size() - 1) / ROWS_PER_PAGE);
        page = Math.max(0, Math.min(page, maxPage));
    }

    @Override
    protected void init() {
        super.init();
        int x = leftPos;
        int y = topPos;

        String catLabel = categories.isEmpty() ? "-" : categories.get(categoryIdx);
        addRenderableWidget(Button.builder(Component.literal("Category: " + catLabel), b -> {
            if (!categories.isEmpty()) {
                categoryIdx = (categoryIdx + 1) % categories.size();
                page = 0;
                refilter();
                rebuildWidgets();
            }
        }).bounds(x + 8, y + 18, 124, 18).build());

        for (int row = 0; row < ROWS_PER_PAGE; row++) {
            int listIdx = page * ROWS_PER_PAGE + row;
            if (listIdx >= visibleIndices.size()) break;
            int entryIdx = visibleIndices.get(listIdx);
            BogeyType bt = entries.get(entryIdx);
            boolean isSel = entryIdx == selectedIdx;
            Component label = Component.literal((isSel ? "> " : "  ") + bt.id().path());
            addRenderableWidget(Button.builder(label, b -> {
                selectedIdx = entryIdx;
                rebuildWidgets();
            }).bounds(x + 8, y + 40 + row * 20, 124, 18).build());
        }

        int totalPages = Math.max(1, (visibleIndices.size() + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE);
        addRenderableWidget(Button.builder(Component.literal("<"), b -> {
            page = (page + totalPages - 1) % totalPages;
            rebuildWidgets();
        }).bounds(x + 8, y + 166, 24, 18).build());
        addRenderableWidget(Button.builder(Component.literal(">"), b -> {
            page = (page + 1) % totalPages;
            rebuildWidgets();
        }).bounds(x + 108, y + 166, 24, 18).build());

        addRenderableWidget(Button.builder(Component.literal("H-"), b -> sendAction(BogeySelectionMenu.ACTION_HEIGHT_DEC))
                .bounds(x + 142, y + 166, 26, 18).build());
        addRenderableWidget(Button.builder(Component.literal("H+"), b -> sendAction(BogeySelectionMenu.ACTION_HEIGHT_INC))
                .bounds(x + 170, y + 166, 26, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Z-"), b -> sendAction(BogeySelectionMenu.ACTION_OFFSET_DEC))
                .bounds(x + 200, y + 166, 24, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Z+"), b -> sendAction(BogeySelectionMenu.ACTION_OFFSET_INC))
                .bounds(x + 226, y + 166, 24, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Rev"), b -> sendAction(BogeySelectionMenu.ACTION_TOGGLE_REV))
                .bounds(x + 254, y + 166, 30, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> {
            if (selectedIdx >= 0 && selectedIdx < entries.size()) {
                sendAction(selectedIdx);
            }
            onClose();
        }).bounds(x + 250, y + 190, 62, 18).build());
    }

    private void sendAction(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = leftPos, y = topPos;
        g.fill(x, y, x + WIN_W, y + WIN_H, 0xEE181C24);
        g.renderOutline(x, y, WIN_W, WIN_H, 0xFF3E4C63);

        int vx = x + 142, vy = y + 40, vw = 170, vh = 118;
        g.fill(vx, vy, vx + vw, vy + vh, 0xFF0E1117);
        g.renderOutline(vx, vy, vw, vh, 0xFF4F6482);
        if (!entries.isEmpty() && selectedIdx >= 0 && selectedIdx < entries.size()) {
            BogeyType sel = entries.get(selectedIdx);
            Viewport3DRequest req = BogeyPreviewViewport.buildPreview(sel, previewYaw, previewPitch, vw, vh);
            HexieCore.renderer().renderGuiViewport(req, vx, vy, vw, vh);

            g.drawString(font, sel.id().toString(), x + 142, y + 20, 0xFFE6EDF3, false);
            g.drawString(font, String.format("Axle: %.2fm | Wheel R: %.2fm",
                    sel.model().geometry().axleSpan(), sel.model().geometry().wheelRadius()),
                    x + 142, y + 30, 0xFF9FB1C8, false);
        }
        int totalPages = Math.max(1, (visibleIndices.size() + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE);
        g.drawCenteredString(font, (page + 1) + " / " + totalPages, x + 70, y + 171, 0xFFCCCCCC);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, 8, 6, 0xFFFFFFFF, false);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int vx = leftPos + 142, vy = topPos + 40;
        if (button == 0 && mouseX >= vx && mouseX <= vx + 170 && mouseY >= vy && mouseY <= vy + 118) {
            draggingPreview = true;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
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
}
