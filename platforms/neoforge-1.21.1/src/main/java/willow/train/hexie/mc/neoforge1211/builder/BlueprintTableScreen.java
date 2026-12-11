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
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;

/**
 * Macintosh 128K / Mac OS System 7.6 styled container screen for {@link BlueprintTableMenu}:
 * player inventory and blueprint file controls live inside the upper CRT screen while the 3.5&quot;
 * floppy/hard-drive bay sits in the lower front bezel with suction/ejection animations and
 * Sad Mac feedback on unsupported items.
 */
public final class BlueprintTableScreen extends TextInputScreen<BlueprintTableMenu> {
    private static final int LIST_X = 140;
    private static final int LIST_Y = 59;
    private static final int LIST_W = 183;
    private static final int LIST_H = 41;
    private static final int SCROLLBAR_W = 10;
    private static final int ROW_H = 13;

    private final List<BlueprintEntry> serverEntries = new ArrayList<>();
    private final List<BlueprintEntry> localEntries = new ArrayList<>();
    private final MacClassicUi.FloppyDriveAnimator driveAnim = new MacClassicUi.FloppyDriveAnimator();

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
        this.inventoryLabelY = MacClassicUi.INV_WIN_Y + 1;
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

        driveAnim.observe(menu.mediaStack());

        exportNameBox = new EditBox(font, x + 25, y + 56, 108, 15,
                Component.translatable("gui.hexie.blueprint_table.file_name"));
        exportNameBox.setMaxLength(64);
        exportNameBox.setValue(draftExportName);
        exportNameBox.setResponder(val -> draftExportName = val);
        exportNameBox.setHint(Component.translatable("gui.hexie.blueprint_table.export_hint"));
        addRenderableWidget(exportNameBox);

        exportBtn = addRenderableWidget(new MacClassicUi.MacButton(
                x + 25, y + 76, 60, 16,
                Component.translatable("gui.hexie.blueprint_table.export"),
                b -> BuilderNetworkHandlers.sendBlueprintExport(menu.containerId, exportNameBox.getValue()),
                false));

        addRenderableWidget(new MacClassicUi.MacButton(
                x + 89, y + 76, 44, 16,
                Component.translatable("gui.hexie.blueprint_table.refresh"),
                b -> {
                    refreshLocalList();
                    BuilderNetworkHandlers.requestBlueprintList();
                },
                false));

        sourceToggleBtn = addRenderableWidget(new MacClassicUi.MacButton(
                x + 266, y + 43, 57, 14,
                sourceToggleLabel(),
                b -> {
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
                },
                false));

        importBtn = addRenderableWidget(new MacClassicUi.MacButton(
                x + LIST_X + 2, y + 104, LIST_W - 4, 14,
                Component.translatable("gui.hexie.blueprint_table.write_selected"),
                b -> {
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
                },
                true));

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
        if (!ok) {
            driveAnim.triggerErrorSadMac(statusComponent, "0F0002");
        }
    }

    private static boolean isSupportedMedia(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.getItem() instanceof HarmonyMediaItem;
    }

    private void rejectUnsupportedItem(ItemStack attempted) {
        Component msg = Component.translatable("gui.hexie.mac.unsupported_media");
        driveAnim.triggerUnsupportedReject(attempted, msg, "0F0003");
        statusOk = false;
        statusComponent = msg;
        statusExpiresAtMs = System.currentTimeMillis() + 5000L;
    }

    @Override
    public void removed() {
        super.removed();
        BuilderNetworkHandlers.clearClientSink(sink);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        driveAnim.observe(menu.mediaStack());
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
        return Math.max(1, (LIST_H - 2) / ROW_H);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        double relX = mouseX - leftPos;
        double relY = mouseY - topPos;

        // Scrollbar arrow clicks & file list row clicks inside CRT app window
        int lx = leftPos + LIST_X;
        int ly = topPos + LIST_Y;
        List<BlueprintEntry> list = activeEntries();
        if (button == 0 && mouseX >= lx && mouseX < lx + LIST_W && mouseY >= ly && mouseY < ly + LIST_H) {
            if (mouseX >= lx + LIST_W - SCROLLBAR_W) {
                int maxScroll = Math.max(0, list.size() - visibleRows());
                if (mouseY < ly + 11) {
                    scrollOffset = Math.max(0, scrollOffset - 1);
                } else if (mouseY >= ly + LIST_H - 11) {
                    scrollOffset = Math.min(maxScroll, scrollOffset + 1);
                }
                return true;
            }
            int row = (int) ((mouseY - ly - 1) / ROW_H) + scrollOffset;
            if (row >= 0 && row < list.size()) {
                selectedIndex = row;
                refreshActionButtons();
                return true;
            }
        }

        // Manual eject pinhole on the lower drive bay
        if (button == 0 && MacClassicUi.isInEjectPinhole(relX, relY)) {
            if (!menu.mediaStack().isEmpty() && !menu.slots.isEmpty()) {
                slotClicked(menu.slots.get(0), 0, 0, ClickType.QUICK_MOVE);
                return true;
            }
        }

        // Unsupported item detection on Slot 0 or anywhere on the 3.5" drive bay
        boolean overDriveSlot = hoveredSlot != null && hoveredSlot.index == 0;
        boolean overDriveBay = MacClassicUi.isInDriveBay(relX, relY);
        if ((overDriveSlot || overDriveBay) && (button == 0 || button == 1)) {
            ItemStack carried = menu.getCarried();
            if (!carried.isEmpty() && !isSupportedMedia(carried)) {
                rejectUnsupportedItem(carried);
                return true;
            }
            if (!overDriveSlot && overDriveBay && !menu.slots.isEmpty()) {
                slotClicked(menu.slots.get(0), 0, button, hasShiftDown() ? ClickType.QUICK_MOVE : ClickType.PICKUP);
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((exportNameBox == null || !exportNameBox.isFocused())
                && hoveredSlot != null && hoveredSlot.index == 0 && minecraft != null && minecraft.player != null) {
            if (minecraft.options.keySwapOffhand.matches(keyCode, scanCode)) {
                ItemStack offhand = minecraft.player.getOffhandItem();
                if (!offhand.isEmpty() && !isSupportedMedia(offhand)) {
                    rejectUnsupportedItem(offhand);
                    return true;
                }
            }
            for (int i = 0; i < 9; i++) {
                if (minecraft.options.keyHotbarSlots[i].matches(keyCode, scanCode)) {
                    ItemStack hot = minecraft.player.getInventory().getItem(i);
                    if (!hot.isEmpty() && !isSupportedMedia(hot)) {
                        rejectUnsupportedItem(hot);
                        return true;
                    }
                }
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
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
    protected void renderSlot(GuiGraphics gui, Slot slot) {
        if (slot.index == 0 && driveAnim.isInserting() && driveAnim.progress() < 0.78f) {
            return;
        }
        super.renderSlot(gui, slot);
    }

    @Override
    protected void renderBg(GuiGraphics gui, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        ItemStack stack = menu.mediaStack();
        driveAnim.observe(stack);

        boolean hasMedia = !stack.isEmpty();
        boolean sadActive = driveAnim.isSadActive();
        double relX = mouseX - x;
        double relY = mouseY - y;
        boolean driveHovered = MacClassicUi.isInDriveBay(relX, relY);
        boolean ejectHovered = MacClassicUi.isInEjectPinhole(relX, relY);

        String menuRight = sadActive ? ("ERR " + driveAnim.sadHexCode())
                : (driveAnim.isInserting() ? "LOADING..."
                : (driveAnim.isEjecting() ? "EJECTING..."
                : (hasMedia ? "DISK READY" : "NO DISK")));

        MacClassicUi.renderChassisAndDesktop(
                gui, font, x, y,
                title, menuRight,
                Component.translatable("gui.hexie.blueprint_table.window_title"),
                playerInventoryTitle,
                sadActive, driveAnim, hasMedia, driveHovered, ejectHovered);

        // Classic System 7.6 File List box inside upper CRT window
        int lx = x + LIST_X;
        int ly = y + LIST_Y;
        int contentW = LIST_W - SCROLLBAR_W;
        gui.fill(lx, ly, lx + LIST_W, ly + LIST_H, 0xFFFFFFFF);
        gui.renderOutline(lx, ly, LIST_W, LIST_H, MacClassicUi.COL_INK);

        List<BlueprintEntry> list = activeEntries();
        int maxRows = visibleRows();
        for (int i = 0; i < maxRows && scrollOffset + i < list.size(); i++) {
            int idx = scrollOffset + i;
            BlueprintEntry e = list.get(idx);
            int ry = ly + 1 + i * ROW_H;
            boolean sel = idx == selectedIndex;
            boolean hover = mouseX >= lx + 1 && mouseX < lx + contentW && mouseY >= ry && mouseY < ry + ROW_H;
            int bg = sel ? MacClassicUi.COL_INK : (hover ? 0xFFE6E6E2 : 0xFFFFFFFF);
            gui.fill(lx + 1, ry, lx + contentW, ry + ROW_H, bg);

            boolean isConsist = e.kind() == CrhArchive.Kind.CONSIST;
            String badge = Component.translatable(isConsist
                    ? "gui.hexie.blueprint_table.badge_consist"
                    : "gui.hexie.blueprint_table.badge_carriage").getString();
            int badgeW = Math.min(30, Math.max(20, font.width(badge) + 4));
            int badgeBg = sel ? 0xFFFFFFFF : (isConsist ? 0xFF2E5E3E : 0xFF2C4D7A);
            int badgeFg = sel ? MacClassicUi.COL_INK : 0xFFFFFFFF;
            gui.fill(lx + 3, ry + 1, lx + 3 + badgeW, ry + ROW_H - 1, badgeBg);
            gui.drawString(font, badge, lx + 5, ry + 3, badgeFg, false);

            String sizeKb = Math.max(1L, e.fileSizeBytes() / 1024L) + "K";
            int sizeW = font.width(sizeKb);
            String label = e.title().isBlank() ? e.fileName() : e.title();
            String trimmed = font.plainSubstrByWidth(label, contentW - badgeW - sizeW - 12);
            gui.drawString(font, trimmed, lx + 6 + badgeW, ry + 3, sel ? 0xFFFFFFFF : MacClassicUi.COL_INK, false);
            gui.drawString(font, sizeKb, lx + contentW - sizeW - 3, ry + 3, sel ? 0xFFD8D8D4 : MacClassicUi.COL_MUTED_INK, false);
        }

        if (list.isEmpty()) {
            Component emptyComp = Component.translatable(showLocalTab
                    ? "gui.hexie.blueprint_table.empty_local"
                    : "gui.hexie.blueprint_table.empty_server");
            String emptyStr = font.plainSubstrByWidth(emptyComp.getString(), contentW - 8);
            gui.drawString(font, emptyStr, lx + (contentW - font.width(emptyStr)) / 2,
                    ly + LIST_H / 2 - 4, MacClassicUi.COL_MUTED_INK, false);
        }

        // Authentic System 7.6 vertical scrollbar on right of file list
        int sbx = lx + contentW;
        gui.fill(sbx, ly + 1, lx + LIST_W - 1, ly + LIST_H - 1, 0xFFE2E2DE);
        gui.fill(sbx, ly, sbx + 1, ly + LIST_H, MacClassicUi.COL_INK);
        // Up/Down scrollbar arrows
        gui.fill(sbx + 1, ly + 1, lx + LIST_W - 1, ly + 10, 0xFFFFFFFF);
        gui.fill(sbx, ly + 10, lx + LIST_W, ly + 11, MacClassicUi.COL_INK);
        gui.fill(sbx + 4, ly + 4, sbx + 6, ly + 5, MacClassicUi.COL_INK);
        gui.fill(sbx + 3, ly + 5, sbx + 7, ly + 6, MacClassicUi.COL_INK);
        gui.fill(sbx + 2, ly + 6, sbx + 8, ly + 7, MacClassicUi.COL_INK);

        gui.fill(sbx + 1, ly + LIST_H - 10, lx + LIST_W - 1, ly + LIST_H - 1, 0xFFFFFFFF);
        gui.fill(sbx, ly + LIST_H - 11, lx + LIST_W, ly + LIST_H - 10, MacClassicUi.COL_INK);
        gui.fill(sbx + 2, ly + LIST_H - 7, sbx + 8, ly + LIST_H - 6, MacClassicUi.COL_INK);
        gui.fill(sbx + 3, ly + LIST_H - 6, sbx + 7, ly + LIST_H - 5, MacClassicUi.COL_INK);
        gui.fill(sbx + 4, ly + LIST_H - 5, sbx + 6, ly + LIST_H - 4, MacClassicUi.COL_INK);

        // Scroll thumb
        int trackTop = ly + 12;
        int trackH = LIST_H - 24;
        if (trackH > 6 && list.size() > maxRows) {
            int maxScroll = Math.max(1, list.size() - maxRows);
            int thumbH = Math.max(6, trackH * maxRows / list.size());
            int thumbY = trackTop + (trackH - thumbH) * scrollOffset / maxScroll;
            gui.fill(sbx + 2, thumbY, lx + LIST_W - 2, thumbY + thumbH, 0xFFFFFFFF);
            gui.renderOutline(sbx + 1, thumbY, SCROLLBAR_W - 2, thumbH, MacClassicUi.COL_INK);
        }

        // Left CRT companion: Happy / Idle / Sad Mac pixel face
        MacClassicUi.FaceMood mood = sadActive ? MacClassicUi.FaceMood.SAD
                : (hasMedia ? MacClassicUi.FaceMood.HAPPY : MacClassicUi.FaceMood.IDLE);
        String faceCaption = sadActive
                ? Component.translatable("gui.hexie.mac.sad_label").getString()
                : (driveAnim.isInserting() ? Component.translatable("gui.hexie.mac.inserting").getString()
                : (driveAnim.isEjecting() ? Component.translatable("gui.hexie.mac.ejecting").getString()
                : (hasMedia ? Component.translatable("gui.hexie.mac.disk_ready").getString()
                : Component.translatable("gui.hexie.mac.insert_disk").getString())));
        MacClassicUi.renderMacStatusFace(gui, font, x, y, mood, faceCaption,
                driveAnim.sadHexCode(), driveAnim.sadStartMs());
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        // Left pane inside upper CRT window
        gui.drawString(font, Component.translatable("gui.hexie.blueprint_table.file_name"),
                25, 45, MacClassicUi.COL_INK, false);

        String stStr = statusComponent.getString();
        if (!stStr.isEmpty() && System.currentTimeMillis() < statusExpiresAtMs) {
            int col = statusOk ? MacClassicUi.COL_OK_GREEN : MacClassicUi.COL_ALERT_RED;
            gui.drawString(font, font.plainSubstrByWidth(stStr, 108), 25, 98, col, false);
        } else {
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.blueprint_table.media_select_hint").getString(), 108),
                    25, 98, MacClassicUi.COL_MUTED_INK, false);
        }

        // Right pane header inside upper CRT window
        Component listHeader = Component.translatable(showLocalTab
                ? "gui.hexie.blueprint_table.header_local"
                : "gui.hexie.blueprint_table.header_server", activeEntries().size());
        gui.drawString(font, font.plainSubstrByWidth(listHeader.getString(), 120),
                LIST_X + 1, 46, MacClassicUi.COL_INK, false);

        // Right CRT companion box: loaded media details
        int infoX = MacClassicUi.INFO_BOX_X + 4;
        int infoW = MacClassicUi.INFO_BOX_W - 8;
        ItemStack stack = menu.mediaStack();
        if (stack.getItem() instanceof HarmonyMediaItem media) {
            StorageMediaRef ref = media.readRef(stack);
            boolean isHdd = media.mediaKind() == StorageMediaRef.MediaKind.HARD_DRIVE;
            Component kindComp = Component.translatable(isHdd
                    ? "item.hexie.harmony_hard_drive"
                    : "item.hexie.harmony_floppy");
            gui.drawString(font, font.plainSubstrByWidth(kindComp.getString(), infoW),
                    infoX, MacClassicUi.INFO_BOX_Y + 6, MacClassicUi.COL_INK, false);
            gui.fill(infoX, MacClassicUi.INFO_BOX_Y + 17, infoX + infoW, MacClassicUi.INFO_BOX_Y + 18, 0xFFC0C0BC);
            if (ref.isLoaded()) {
                String lbl = ref.title().isBlank() ? ref.archiveHash().hex().substring(0, 8) : ref.title();
                gui.drawString(font, font.plainSubstrByWidth(lbl, infoW),
                        infoX, MacClassicUi.INFO_BOX_Y + 23, MacClassicUi.COL_INK, false);
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("gui.hexie.blueprint_table.media_summary",
                                        ref.carriageCount(), ref.blockCount()).getString(), infoW),
                        infoX, MacClassicUi.INFO_BOX_Y + 37, MacClassicUi.COL_OK_GREEN, false);
            } else if (HarmonyMediaItem.hasPrefabSchematic(stack)) {
                String prefabTitle = HarmonyMediaItem.readPrefabTitle(stack);
                String lbl = prefabTitle.isBlank()
                        ? Component.translatable("tooltip.hexie.media.prefab_carriage").getString()
                        : prefabTitle;
                gui.drawString(font, font.plainSubstrByWidth(lbl, infoW),
                        infoX, MacClassicUi.INFO_BOX_Y + 23, MacClassicUi.COL_INK, false);
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("tooltip.hexie.media.prefab_carriage").getString(), infoW),
                        infoX, MacClassicUi.INFO_BOX_Y + 37, MacClassicUi.COL_OK_GREEN, false);
            } else {
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("gui.hexie.blueprint_table.media_empty").getString(), infoW),
                        infoX, MacClassicUi.INFO_BOX_Y + 25, MacClassicUi.COL_MUTED_INK, false);
            }
            String capTag = isHdd ? "HDD 64MB" : "3.5\" 1.44M";
            gui.drawString(font, capTag, infoX, MacClassicUi.INFO_BOX_Y + 56, MacClassicUi.COL_MUTED_INK, false);
        } else {
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.blueprint_table.slot_prompt").getString(), infoW),
                    infoX, MacClassicUi.INFO_BOX_Y + 12, MacClassicUi.COL_INK, false);
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.blueprint_table.slot_kinds").getString(), infoW),
                    infoX, MacClassicUi.INFO_BOX_Y + 26, MacClassicUi.COL_MUTED_INK, false);
            gui.drawString(font, "↓ 3.5\" Bay", infoX, MacClassicUi.INFO_BOX_Y + 52, MacClassicUi.COL_MUTED_INK, false);
        }
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        // Scissor-clipped floppy suction/ejection animation at the lower 3.5" drive slit
        MacClassicUi.renderFloppyAnimation(gui, leftPos, topPos, driveAnim);
        // Classic System 7.6 Sad Mac alert banner when unsupported item is rejected
        if (driveAnim.isSadActive() && !driveAnim.sadMessage().getString().isEmpty()) {
            MacClassicUi.renderSadMacBanner(gui, font, leftPos, topPos,
                    driveAnim.sadMessage(), driveAnim.sadHexCode());
        }
        renderTooltip(gui, mouseX, mouseY);
    }
}
