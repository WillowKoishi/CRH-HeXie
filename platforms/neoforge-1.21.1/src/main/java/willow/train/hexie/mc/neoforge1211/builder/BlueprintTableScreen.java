package willow.train.hexie.mc.neoforge1211.builder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;

/**
 * Full bidirectional MC 1.21.1 client container screen for {@link BlueprintTableMenu}:
 * browse BOTH local ({@code .minecraft/hexie_blueprints/*.crh}) AND server {@code hexie_blueprints/*.crh}
 * libraries, export loaded Floppy/Hard Drive media with chunked SHA-256 sync back to client disk,
 * and upload local {@code .crh} files in 24 KiB chunks via Z0 {@code AssetChunkTransfer}.
 */
public final class BlueprintTableScreen extends TextInputScreen<BlueprintTableMenu> {
    private static final int LIST_X = 128;
    private static final int LIST_Y = 24;
    private static final int LIST_W = 182;
    private static final int LIST_H = 92;
    private static final int ROW_H = 16;

    private final List<BlueprintEntry> serverEntries = new ArrayList<>();
    private final List<BlueprintEntry> localEntries = new ArrayList<>();
    private boolean showLocalTab = true;
    private int selectedIndex = -1;
    private int scrollOffset = 0;
    private EditBox exportNameBox;
    private String draftExportName = "";
    private Button exportBtn;
    private Button importBtn;
    private Button sourceToggleBtn;
    private Component statusComponent = Component.empty();
    private boolean statusOk = true;
    private long statusExpiresAtMs = 0L;
    private BuilderNetworkHandlers.ClientSink sink;

    public BlueprintTableScreen(BlueprintTableMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = BlueprintTableMenu.GUI_WIDTH;
        this.imageHeight = BlueprintTableMenu.GUI_HEIGHT;
        this.inventoryLabelX = BlueprintTableMenu.INV_START_X;
        this.inventoryLabelY = BlueprintTableMenu.INV_START_Y - 11;
    }

    private BlueprintTableService localBlueprintService() {
        Minecraft mc = Minecraft.getInstance();
        Path dir = (mc != null && mc.gameDirectory != null) ? mc.gameDirectory.toPath() : Path.of(".");
        return new BlueprintTableService(dir);
    }

    private List<BlueprintEntry> activeEntries() {
        return showLocalTab ? localEntries : serverEntries;
    }

    private void refreshLocalList() {
        localEntries.clear();
        try {
            localEntries.addAll(localBlueprintService().listBlueprints());
        } catch (Exception ex) {
            HexieNeoForgeMod.LOGGER.debug("Failed to refresh local blueprint list", ex);
        }
        clampSelection();
    }

    private void clampSelection() {
        List<BlueprintEntry> list = activeEntries();
        if (selectedIndex >= list.size()) selectedIndex = list.size() - 1;
        int maxScroll = Math.max(0, list.size() - visibleRows());
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
    }

    @Override
    protected void init() {
        super.init();
        int x = leftPos;
        int y = topPos;

        exportNameBox = new EditBox(font, x + 10, y + 74, 110, 16,
                Component.translatable("gui.hexie.blueprint_table.file_name"));
        exportNameBox.setMaxLength(64);
        exportNameBox.setValue(draftExportName);
        exportNameBox.setResponder(val -> draftExportName = val);
        exportNameBox.setHint(Component.translatable("gui.hexie.blueprint_table.export_hint"));
        addRenderableWidget(exportNameBox);

        exportBtn = addRenderableWidget(Button.builder(Component.translatable("gui.hexie.blueprint_table.export"), b ->
                BuilderNetworkHandlers.sendBlueprintExport(menu.containerId, exportNameBox.getValue()))
                .bounds(x + 10, y + 95, 54, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.blueprint_table.refresh"), b -> {
            refreshLocalList();
            BuilderNetworkHandlers.requestBlueprintList();
        }).bounds(x + 66, y + 95, 54, 18).build());

        sourceToggleBtn = addRenderableWidget(Button.builder(sourceToggleLabel(), b -> {
            showLocalTab = !showLocalTab;
            selectedIndex = -1;
            scrollOffset = 0;
            if (showLocalTab) {
                refreshLocalList();
            } else {
                BuilderNetworkHandlers.requestBlueprintList();
            }
            b.setMessage(sourceToggleLabel());
            refreshActionButtons();
        }).bounds(x + LIST_X + LIST_W - 56, y + 3, 56, 15).build());

        importBtn = addRenderableWidget(Button.builder(Component.translatable("gui.hexie.blueprint_table.write_selected"), b -> {
            List<BlueprintEntry> list = activeEntries();
            if (selectedIndex < 0 || selectedIndex >= list.size()) return;
            BlueprintEntry entry = list.get(selectedIndex);
            if (showLocalTab) {
                try {
                    Path file = localBlueprintService().resolveSafeFile(entry.fileName());
                    long size = Files.size(file);
                    if (size <= 0L) {
                        showStatus(false, Component.translatable("message.hexie.builder.local_read_failed", "Empty file"));
                        return;
                    }
                    BuilderNetworkHandlers.uploadLocalBlueprintFile(menu.containerId, entry.fileName(), file);
                } catch (Exception ex) {
                    showStatus(false, Component.translatable("message.hexie.builder.local_read_failed",
                            ex.getMessage() == null ? "" : ex.getMessage()));
                }
            } else {
                BuilderNetworkHandlers.sendBlueprintImport(menu.containerId, entry.fileName());
            }
        }).bounds(x + LIST_X, y + LIST_Y + LIST_H + 4, LIST_W, 18).build());

        sink = new BuilderNetworkHandlers.ClientSink() {
            @Override
            public void onBlueprintList(List<BlueprintEntry> next) {
                serverEntries.clear();
                serverEntries.addAll(next);
                if (!showLocalTab) {
                    clampSelection();
                    refreshActionButtons();
                }
            }

            @Override
            public void onStatusMessage(boolean success, Component message) {
                showStatus(success, message);
            }

            @Override
            public void onBlueprintDownloadedFile(String fileName) {
                refreshLocalList();
                refreshActionButtons();
            }

            @Override
            public void onBlueprintDownloaded(String fileName, byte[] rawCrhBytes) {
                try {
                    BlueprintTableService local = localBlueprintService();
                    Files.createDirectories(local.blueprintsDirectory());
                    Path out = local.resolveSafeFile(fileName);
                    Files.write(out, rawCrhBytes);
                    refreshLocalList();
                    refreshActionButtons();
                } catch (Exception ex) {
                    showStatus(false, Component.translatable("message.hexie.builder.local_save_failed",
                            ex.getMessage() == null ? "" : ex.getMessage()));
                }
            }
        };
        BuilderNetworkHandlers.setClientSink(sink);
        refreshLocalList();
        refreshActionButtons();
        BuilderNetworkHandlers.requestBlueprintList();
    }

    private Component sourceToggleLabel() {
        return Component.translatable(showLocalTab
                ? "gui.hexie.blueprint_table.source_local"
                : "gui.hexie.blueprint_table.source_server");
    }

    private void showStatus(boolean ok, Component msg) {
        statusOk = ok;
        statusComponent = msg == null ? Component.empty() : msg;
        statusExpiresAtMs = System.currentTimeMillis() + 6000L;
    }

    @Override
    public void removed() {
        super.removed();
        BuilderNetworkHandlers.clearClientSink(sink);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshActionButtons();
    }

    private void refreshActionButtons() {
        ItemStack stack = menu.mediaStack();
        boolean hasMedia = stack.getItem() instanceof HarmonyMediaItem;
        boolean loaded = hasMedia && ((HarmonyMediaItem) stack.getItem()).isLoadedOrPrefab(stack);
        if (exportBtn != null) exportBtn.active = loaded;
        if (importBtn != null) {
            List<BlueprintEntry> list = activeEntries();
            boolean selValid = selectedIndex >= 0 && selectedIndex < list.size();
            boolean compatible = false;
            if (hasMedia && selValid) {
                StorageMediaRef.MediaKind mk = ((HarmonyMediaItem) stack.getItem()).mediaKind();
                CrhArchive.Kind ak = list.get(selectedIndex).kind();
                compatible = mk == StorageMediaRef.MediaKind.HARD_DRIVE || ak == CrhArchive.Kind.CARRIAGE;
            }
            importBtn.active = compatible;
            importBtn.setMessage(Component.translatable(showLocalTab
                    ? "gui.hexie.blueprint_table.upload_local"
                    : "gui.hexie.blueprint_table.import_server"));
        }
    }

    private int visibleRows() {
        return Math.max(1, (LIST_H - 4) / ROW_H);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int lx = leftPos + LIST_X;
        int ly = topPos + LIST_Y;
        List<BlueprintEntry> list = activeEntries();
        if (button == 0 && mouseX >= lx && mouseX < lx + LIST_W && mouseY >= ly && mouseY < ly + LIST_H) {
            int row = (int) ((mouseY - ly - 2) / ROW_H) + scrollOffset;
            if (row >= 0 && row < list.size()) {
                selectedIndex = row;
                refreshActionButtons();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int lx = leftPos + LIST_X;
        int ly = topPos + LIST_Y;
        List<BlueprintEntry> list = activeEntries();
        if (mouseX >= lx && mouseX < lx + LIST_W && mouseY >= ly && mouseY < ly + LIST_H) {
            int maxScroll = Math.max(0, list.size() - visibleRows());
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset + (scrollY > 0 ? -1 : 1)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    protected void renderBg(GuiGraphics gui, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        gui.fill(x, y, x + imageWidth, y + imageHeight, 0xF01C222B);
        gui.renderOutline(x, y, imageWidth, imageHeight, 0xFF4F627A);
        gui.fill(x + 1, y + 1, x + imageWidth - 1, y + 20, 0xFF253040);

        gui.fill(x + 8, y + 24, x + 122, y + 118, 0xFF151A22);
        gui.renderOutline(x + 8, y + 24, 114, 94, 0xFF39495E);

        int sx = x + BlueprintTableMenu.MEDIA_SLOT_X - 1;
        int sy = y + BlueprintTableMenu.MEDIA_SLOT_Y - 1;
        gui.fill(sx, sy, sx + 18, sy + 18, 0xFF0E1218);
        gui.renderOutline(sx, sy, 18, 18, 0xFF7FA8D6);

        int lx = x + LIST_X;
        int ly = y + LIST_Y;
        gui.fill(lx, ly, lx + LIST_W, ly + LIST_H, 0xFF11161D);
        gui.renderOutline(lx, ly, LIST_W, LIST_H, 0xFF3B4D63);

        List<BlueprintEntry> list = activeEntries();
        int maxRows = visibleRows();
        for (int i = 0; i < maxRows && scrollOffset + i < list.size(); i++) {
            int idx = scrollOffset + i;
            BlueprintEntry e = list.get(idx);
            int ry = ly + 2 + i * ROW_H;
            boolean sel = idx == selectedIndex;
            boolean hover = mouseX >= lx + 2 && mouseX < lx + LIST_W - 2 && mouseY >= ry && mouseY < ry + ROW_H;
            int bg = sel ? 0xFF2A4B72 : (hover ? 0xFF1E2B3A : ((i & 1) == 0 ? 0xFF151C25 : 0xFF121820));
            gui.fill(lx + 2, ry, lx + LIST_W - 2, ry + ROW_H - 1, bg);

            boolean isConsist = e.kind() == CrhArchive.Kind.CONSIST;
            int badgeCol = isConsist ? 0xFF3A6B4A : 0xFF365985;
            String badge = Component.translatable(isConsist
                    ? "gui.hexie.blueprint_table.badge_consist"
                    : "gui.hexie.blueprint_table.badge_carriage").getString();
            int badgeW = Math.min(34, Math.max(24, font.width(badge) + 4));
            gui.fill(lx + 4, ry + 2, lx + 4 + badgeW, ry + ROW_H - 3, badgeCol);
            gui.drawString(font, badge, lx + 6, ry + 4, 0xFFF0F6FC, false);

            String label = e.title().isBlank() ? e.fileName() : e.title();
            String trimmed = font.plainSubstrByWidth(label, LIST_W - badgeW - 50);
            gui.drawString(font, trimmed, lx + 8 + badgeW, ry + 4, sel ? 0xFFFFFFFF : 0xFFD4DEE8, false);

            String sizeKb = Math.max(1L, e.fileSizeBytes() / 1024L) + "K";
            gui.drawString(font, sizeKb, lx + LIST_W - font.width(sizeKb) - 5, ry + 4, 0xFF8AA0B8, false);
        }

        if (list.isEmpty()) {
            Component emptyComp = Component.translatable(showLocalTab
                    ? "gui.hexie.blueprint_table.empty_local"
                    : "gui.hexie.blueprint_table.empty_server");
            gui.drawCenteredString(font, emptyComp, lx + LIST_W / 2, ly + LIST_H / 2 - 4, 0xFF7D8FA3);
        }

        int ix = x + BlueprintTableMenu.INV_START_X - 1;
        int iy = y + BlueprintTableMenu.INV_START_Y - 1;
        gui.fill(ix, iy, ix + 162, iy + 54, 0xFF151A22);
        gui.fill(ix, iy + 58, ix + 162, iy + 76, 0xFF151A22);
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        gui.drawString(font, title, 10, 6, 0xFFE8F1FA, false);
        Component listHeader = Component.translatable(showLocalTab
                ? "gui.hexie.blueprint_table.header_local"
                : "gui.hexie.blueprint_table.header_server", activeEntries().size());
        gui.drawString(font, listHeader, LIST_X, 6, 0xFF9AC0E8, false);
        gui.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0xFFAEBBD0, false);

        ItemStack stack = menu.mediaStack();
        if (stack.getItem() instanceof HarmonyMediaItem media) {
            StorageMediaRef ref = media.readRef(stack);
            Component kindComp = Component.translatable(media.mediaKind() == StorageMediaRef.MediaKind.HARD_DRIVE
                    ? "item.hexie.harmony_hard_drive"
                    : "item.hexie.harmony_floppy");
            gui.drawString(font, kindComp, 38, 30, 0xFF8CE6FF, false);
            if (ref.isLoaded()) {
                String lbl = ref.title().isBlank() ? ref.archiveHash().hex().substring(0, 10) : ref.title();
                gui.drawString(font, font.plainSubstrByWidth(lbl, 78), 38, 41, 0xFFE6F0FA, false);
                gui.drawString(font, Component.translatable("gui.hexie.blueprint_table.media_summary",
                        ref.carriageCount(), ref.blockCount()), 12, 56, 0xFF90B89E, false);
            } else if (HarmonyMediaItem.hasPrefabSchematic(stack)) {
                String prefabTitle = HarmonyMediaItem.readPrefabTitle(stack);
                String lbl = prefabTitle.isBlank()
                        ? Component.translatable("tooltip.hexie.media.prefab_carriage").getString()
                        : prefabTitle;
                gui.drawString(font, font.plainSubstrByWidth(lbl, 78), 38, 41, 0xFFE6F0FA, false);
                gui.drawString(font, font.plainSubstrByWidth(
                        Component.translatable("tooltip.hexie.media.prefab_carriage").getString(), 108),
                        12, 56, 0xFF90B89E, false);
            } else {
                gui.drawString(font, Component.translatable("gui.hexie.blueprint_table.media_empty"), 38, 41, 0xFFA2B2C2, false);
                gui.drawString(font, Component.translatable("gui.hexie.blueprint_table.media_select_hint"), 12, 56, 0xFF7D8FA3, false);
            }
        } else {
            gui.drawString(font, Component.translatable("gui.hexie.blueprint_table.slot_prompt"), 38, 32, 0xFFB0BECB, false);
            gui.drawString(font, Component.translatable("gui.hexie.blueprint_table.slot_kinds"), 38, 43, 0xFF7C8B9B, false);
        }

        String stStr = statusComponent.getString();
        if (!stStr.isEmpty() && System.currentTimeMillis() < statusExpiresAtMs) {
            int col = statusOk ? 0xFF7EE787 : 0xFFFF7B72;
            gui.drawString(font, font.plainSubstrByWidth(stStr, imageWidth - 20), 10, 124, col, false);
        }
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        renderTooltip(gui, mouseX, mouseY);
    }
}
