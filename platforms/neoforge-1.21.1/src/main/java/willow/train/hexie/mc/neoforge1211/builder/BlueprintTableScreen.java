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

/** Aqua file manager with a shared tray for floppies and magneto-optical discs. */
public final class BlueprintTableScreen extends TextInputScreen<BlueprintTableMenu> {
    private static final int LIST_X = 140;
    private static final int LIST_Y = 59;
    private static final int LIST_W = 183;
    private static final int LIST_H = 41;
    private static final int SCROLLBAR_W = 10;
    private static final int ROW_H = 13;

    private final List<BlueprintEntry> serverEntries = new ArrayList<>();
    private final List<BlueprintEntry> localEntries = new ArrayList<>();
    private StorageMediaRef mediaSummary;
    private String prefabTitle;
    private final IMacG3AquaUi.OpticalTrayAnimator trayAnim = new IMacG3AquaUi.OpticalTrayAnimator();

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
        menu.observeMedia(slot -> {
            ItemStack stack = slot.getItem(0);
            trayAnim.observe(stack);
            mediaSummary = stack.getItem() instanceof HarmonyMediaItem media ? media.readRef(stack) : null;
            prefabTitle = HarmonyMediaItem.hasPrefabSchematic(stack) ? HarmonyMediaItem.readPrefabTitle(stack) : null;
            refreshActionButtons();
        });
        this.imageWidth = BlueprintTableMenu.GUI_WIDTH;
        this.imageHeight = BlueprintTableMenu.GUI_HEIGHT;
        this.inventoryLabelX = BlueprintTableMenu.INV_START_X;
        this.inventoryLabelY = IMacG3AquaUi.INV_WIN_Y + 1;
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


        exportNameBox = new EditBox(font, x + 25, y + 56, 108, 15,
                Component.translatable("gui.hexie.blueprint_table.file_name"));
        exportNameBox.setMaxLength(64);
        exportNameBox.setValue(draftExportName);
        exportNameBox.setResponder(val -> draftExportName = val);
        exportNameBox.setHint(Component.translatable("gui.hexie.blueprint_table.export_hint"));
        addRenderableWidget(exportNameBox);

        exportBtn = addRenderableWidget(new IMacG3AquaUi.AquaButton(
                x + 25, y + 76, 60, 16,
                Component.translatable("gui.hexie.blueprint_table.export"),
                b -> BuilderNetworkHandlers.sendBlueprintExport(menu.containerId, exportNameBox.getValue()),
                false));

        addRenderableWidget(new IMacG3AquaUi.AquaButton(
                x + 89, y + 76, 44, 16,
                Component.translatable("gui.hexie.blueprint_table.refresh"),
                b -> {
                    refreshLocalList();
                    BuilderNetworkHandlers.requestBlueprintList();
                },
                false));

        sourceToggleBtn = addRenderableWidget(new IMacG3AquaUi.AquaButton(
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

        importBtn = addRenderableWidget(new IMacG3AquaUi.AquaButton(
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
            trayAnim.triggerErrorSadMac(statusComponent, "0F0002");
        }
    }

    private static boolean isSupportedMedia(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.getItem() instanceof HarmonyMediaItem;
    }

    private void rejectUnsupportedItem(ItemStack attempted) {
        Component msg = Component.translatable("gui.hexie.mac.unsupported_media");
        trayAnim.triggerUnsupportedReject(msg, "0F0003");
        statusOk = false;
        statusComponent = msg;
        statusExpiresAtMs = System.currentTimeMillis() + 5000L;
    }

    @Override
    public void removed() {
        super.removed();
        BuilderNetworkHandlers.clearClientSink(sink);
    }

    private boolean isOverOpticalTrayOrSled(double relX, double relY) {
        if (IMacG3AquaUi.isInTrayBay(relX, relY)) return true;
        if (trayAnim.isOpenOrOpening()) {
            return relX >= IMacG3AquaUi.TRAY_BAY_X + 12 && relX < IMacG3AquaUi.TRAY_BAY_X + 148
                    && relY >= IMacG3AquaUi.TRAY_BAY_Y + 2 && relY < IMacG3AquaUi.TRAY_BAY_Y + 46;
        }
        return false;
    }

    private void refreshActionButtons() {
        boolean loaded = mediaSummary != null && (mediaSummary.isLoaded() || prefabTitle != null);
        if (exportBtn != null) exportBtn.active = loaded;
        if (importBtn != null) {
            List<BlueprintEntry> list = activeEntries();
            boolean selValid = selectedIndex >= 0 && selectedIndex < list.size();
            boolean compatible = false;
            if (mediaSummary != null && selValid) {
                StorageMediaRef.MediaKind mk = mediaSummary.mediaKind();
                CrhArchive.Kind ak = list.get(selectedIndex).kind();
                compatible = mk == StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC || ak == CrhArchive.Kind.CARRIAGE;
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

        // Eject to inventory only when the move succeeds. Empty trays open manually.
        if (button == 0 && IMacG3AquaUi.isInTrayOpenButton(relX, relY)) {
            if (!menu.mediaStack().isEmpty() && !menu.slots.isEmpty()) {
                slotClicked(menu.slots.get(0), 0, 0, ClickType.QUICK_MOVE);
            } else {
                trayAnim.toggleManualTray(false);
            }
            return true;
        }

        // Unsupported item detection on Slot 0 or anywhere on the tray
        boolean overDriveSlot = hoveredSlot != null && hoveredSlot.index == 0;
        boolean overDriveBay = isOverOpticalTrayOrSled(relX, relY);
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
        if (slot.index == 0) {
            if (trayAnim.isMoving()) return;
            if (slot.hasItem() && prefabTitle == null && trayAnim.hasPreview()) {
                trayAnim.drawMedium(gui, slot.x, slot.y, 16, 16);
                return;
            }
        }
        super.renderSlot(gui, slot);
    }

    @Override
    protected void renderBg(GuiGraphics gui, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        ItemStack stack = menu.mediaStack();

        boolean hasMedia = !stack.isEmpty();
        boolean sadActive = trayAnim.isSadActive();
        double relX = mouseX - x;
        double relY = mouseY - y;
        boolean driveHovered = isOverOpticalTrayOrSled(relX, relY);
        boolean ejectHovered = IMacG3AquaUi.isInTrayOpenButton(relX, relY);

        String menuRight = sadActive ? ("ERR " + trayAnim.sadHexCode())
                : (trayAnim.isClosing() ? "LOADING..."
                : (trayAnim.isOpening() ? "EJECTING..."
                : (hasMedia ? "DISK READY" : "NO DISK")));

        IMacG3AquaUi.renderChassisAndDesktop(
                gui, font, x, y,
                title, menuRight,
                Component.translatable("gui.hexie.blueprint_table.window_title"),
                playerInventoryTitle,
                sadActive, trayAnim, hasMedia, driveHovered, ejectHovered);

        // Aqua File List box inside upper CRT window
        int lx = x + LIST_X;
        int ly = y + LIST_Y;
        int contentW = LIST_W - SCROLLBAR_W;
        gui.fill(lx, ly, lx + LIST_W, ly + LIST_H, 0xFFFFFFFF);
        gui.renderOutline(lx, ly, LIST_W, LIST_H, IMacG3AquaUi.COL_AQUA_INK);

        List<BlueprintEntry> list = activeEntries();
        int maxRows = visibleRows();
        for (int i = 0; i < maxRows && scrollOffset + i < list.size(); i++) {
            int idx = scrollOffset + i;
            BlueprintEntry e = list.get(idx);
            int ry = ly + 1 + i * ROW_H;
            boolean sel = idx == selectedIndex;
            boolean hover = mouseX >= lx + 1 && mouseX < lx + contentW && mouseY >= ry && mouseY < ry + ROW_H;
            int bg = sel ? 0xFF126CAE : (hover ? 0xFFD1EDFF : 0xFFFFFFFF);
            gui.fill(lx + 1, ry, lx + contentW, ry + ROW_H, bg);

            boolean isConsist = e.kind() == CrhArchive.Kind.CONSIST;
            String badge = Component.translatable(isConsist
                    ? "gui.hexie.blueprint_table.badge_consist"
                    : "gui.hexie.blueprint_table.badge_carriage").getString();
            int badgeW = Math.min(30, Math.max(20, font.width(badge) + 4));
            int badgeBg = sel ? 0xFFFFFFFF : (isConsist ? 0xFF2E5E3E : 0xFF2C4D7A);
            int badgeFg = sel ? IMacG3AquaUi.COL_AQUA_INK : 0xFFFFFFFF;
            gui.fill(lx + 3, ry + 1, lx + 3 + badgeW, ry + ROW_H - 1, badgeBg);
            gui.drawString(font, badge, lx + 5, ry + 3, badgeFg, false);

            String sizeKb = Math.max(1L, e.fileSizeBytes() / 1024L) + "K";
            int sizeW = font.width(sizeKb);
            String label = e.title().isBlank() ? e.fileName() : e.title();
            String trimmed = font.plainSubstrByWidth(label, contentW - badgeW - sizeW - 12);
            gui.drawString(font, trimmed, lx + 6 + badgeW, ry + 3, sel ? 0xFFFFFFFF : IMacG3AquaUi.COL_AQUA_INK, false);
            gui.drawString(font, sizeKb, lx + contentW - sizeW - 3, ry + 3, sel ? 0xFFDEF6FF : IMacG3AquaUi.COL_AQUA_MUTED, false);
        }

        if (list.isEmpty()) {
            Component emptyComp = Component.translatable(showLocalTab
                    ? "gui.hexie.blueprint_table.empty_local"
                    : "gui.hexie.blueprint_table.empty_server");
            String emptyStr = font.plainSubstrByWidth(emptyComp.getString(), contentW - 8);
            gui.drawString(font, emptyStr, lx + (contentW - font.width(emptyStr)) / 2,
                    ly + LIST_H / 2 - 4, IMacG3AquaUi.COL_AQUA_MUTED, false);
        }

        // Aqua vertical scrollbar on right of file list
        IMacG3AquaUi.renderScrollbar(gui, lx + contentW, ly, LIST_H, SCROLLBAR_W,
                list.size(), maxRows, scrollOffset);

        // Left CRT companion: Happy / Idle / Sad Mac pixel face
        IMacG3AquaUi.FaceMood mood = sadActive ? IMacG3AquaUi.FaceMood.SAD
                : (hasMedia ? IMacG3AquaUi.FaceMood.HAPPY : IMacG3AquaUi.FaceMood.IDLE);
        String faceCaption = sadActive
                ? Component.translatable("gui.hexie.mac.sad_label").getString()
                : (trayAnim.isClosing() ? Component.translatable("gui.hexie.imac.tray_closing").getString()
                : (trayAnim.isOpening() ? Component.translatable("gui.hexie.imac.tray_opening").getString()
                : (hasMedia ? Component.translatable("gui.hexie.mac.disk_ready").getString()
                : Component.translatable("gui.hexie.mac.insert_disk").getString())));
        IMacG3AquaUi.renderIMacStatusFace(gui, font, x, y, mood, faceCaption,
                trayAnim.sadHexCode(), trayAnim.sadStartMs(), trayAnim);
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        // Left pane inside upper CRT window
        gui.drawString(font, Component.translatable("gui.hexie.blueprint_table.file_name"),
                25, 45, IMacG3AquaUi.COL_AQUA_INK, false);

        String stStr = statusComponent.getString();
        if (!stStr.isEmpty() && System.currentTimeMillis() < statusExpiresAtMs) {
            int col = statusOk ? IMacG3AquaUi.COL_AQUA_OK : IMacG3AquaUi.COL_AQUA_ALERT;
            gui.drawString(font, font.plainSubstrByWidth(stStr, 108), 25, 98, col, false);
        } else {
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.blueprint_table.media_select_hint").getString(), 108),
                    25, 98, IMacG3AquaUi.COL_AQUA_MUTED, false);
        }

        // Right pane header inside upper CRT window
        Component listHeader = Component.translatable(showLocalTab
                ? "gui.hexie.blueprint_table.header_local"
                : "gui.hexie.blueprint_table.header_server", activeEntries().size());
        gui.drawString(font, font.plainSubstrByWidth(listHeader.getString(), 120),
                LIST_X + 1, 46, IMacG3AquaUi.COL_AQUA_INK, false);

        // Right CRT companion box: loaded media details
        int infoX = IMacG3AquaUi.INFO_BOX_X + 4;
        int infoW = IMacG3AquaUi.INFO_BOX_W - 8;
        if (mediaSummary != null) {
            StorageMediaRef ref = mediaSummary;
            boolean isMoDisc = ref.mediaKind() == StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC;
            Component kindComp = Component.translatable(isMoDisc
                    ? "item.hexie.harmony_magneto_optical_disc"
                    : "item.hexie.harmony_floppy");
            gui.drawString(font, font.plainSubstrByWidth(kindComp.getString(), infoW),
                    infoX, IMacG3AquaUi.INFO_BOX_Y + 6, IMacG3AquaUi.COL_AQUA_INK, false);
            gui.fill(infoX, IMacG3AquaUi.INFO_BOX_Y + 17, infoX + infoW, IMacG3AquaUi.INFO_BOX_Y + 18, 0xFFC0C0BC);
            if (!ref.author().isBlank()) {
                gui.drawString(font, font.plainSubstrByWidth(ref.author(), infoW),
                        infoX, IMacG3AquaUi.INFO_BOX_Y + 47, IMacG3AquaUi.COL_AQUA_INK, false);
            }
            if (ref.isLoaded()) {
                String lbl = ref.title().isBlank() ? ref.archiveHash().hex().substring(0, 8) : ref.title();
                gui.drawString(font, font.plainSubstrByWidth(lbl, infoW),
                        infoX, IMacG3AquaUi.INFO_BOX_Y + 23, IMacG3AquaUi.COL_AQUA_INK, false);
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("gui.hexie.blueprint_table.media_summary",
                                        ref.carriageCount(), ref.blockCount()).getString(), infoW),
                        infoX, IMacG3AquaUi.INFO_BOX_Y + 37, IMacG3AquaUi.COL_AQUA_OK, false);
            } else if (prefabTitle != null) {
                String lbl = prefabTitle.isBlank()
                        ? Component.translatable("tooltip.hexie.media.prefab_carriage").getString()
                        : prefabTitle;
                gui.drawString(font, font.plainSubstrByWidth(lbl, infoW),
                        infoX, IMacG3AquaUi.INFO_BOX_Y + 23, IMacG3AquaUi.COL_AQUA_INK, false);
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("tooltip.hexie.media.prefab_carriage").getString(), infoW),
                        infoX, IMacG3AquaUi.INFO_BOX_Y + 37, IMacG3AquaUi.COL_AQUA_OK, false);
            } else {
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("gui.hexie.blueprint_table.media_empty").getString(), infoW),
                        infoX, IMacG3AquaUi.INFO_BOX_Y + 25, IMacG3AquaUi.COL_AQUA_MUTED, false);
            }
            String capTag = isMoDisc ? "MO 640MB" : "3.5\" 1.44M";
            gui.drawString(font, capTag, infoX, IMacG3AquaUi.INFO_BOX_Y + 56, IMacG3AquaUi.COL_AQUA_MUTED, false);
        } else {
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.blueprint_table.slot_prompt").getString(), infoW),
                    infoX, IMacG3AquaUi.INFO_BOX_Y + 12, IMacG3AquaUi.COL_AQUA_INK, false);
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.blueprint_table.slot_kinds").getString(), infoW),
                    infoX, IMacG3AquaUi.INFO_BOX_Y + 26, IMacG3AquaUi.COL_AQUA_MUTED, false);
            gui.drawString(font, "↓ Tray", infoX, IMacG3AquaUi.INFO_BOX_Y + 52, IMacG3AquaUi.COL_AQUA_MUTED, false);
        }
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        trayAnim.sample();
        super.render(gui, mouseX, mouseY, partialTick);
        IMacG3AquaUi.renderOpticalTrayOverlay(gui, leftPos, topPos, trayAnim, !menu.mediaStack().isEmpty());
        // Aqua Sad Mac alert banner when unsupported item is rejected
        if (trayAnim.isSadActive() && !trayAnim.sadMessage().getString().isEmpty()) {
            IMacG3AquaUi.renderSadMacBanner(gui, font, leftPos, topPos,
                    trayAnim.sadMessage(), trayAnim.sadHexCode());
        }
        int row = mouseY - topPos - LIST_Y - 1;
        int index = scrollOffset + row / ROW_H;
        if (row >= 0 && row < ROW_H * visibleRows() && mouseX >= leftPos + LIST_X
                && mouseX < leftPos + LIST_X + LIST_W - SCROLLBAR_W && index < activeEntries().size()) {
            BlueprintEntry entry = activeEntries().get(index);
            gui.renderComponentTooltip(font, List.of(Component.literal(entry.fileName()),
                    Component.translatable("tooltip.hexie.media.title", entry.title().isBlank()
                            ? Component.translatable("gui.hexie.media.untitled") : entry.title()),
                    Component.translatable("tooltip.hexie.media.author", entry.author().isBlank()
                            ? Component.translatable("gui.hexie.media.unknown") : entry.author())), mouseX, mouseY);
        } else {
            renderTooltip(gui, mouseX, mouseY);
        }
    }
}
