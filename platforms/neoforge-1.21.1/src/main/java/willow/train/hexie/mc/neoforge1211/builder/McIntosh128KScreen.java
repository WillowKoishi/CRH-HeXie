package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.builder.carrier.MediaAppearanceResolver;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;
import willow.train.hexie.mc.neoforge1211.flow.EmbeddedCarriageFlowWidget;

/**
 * Unified Macintosh 128K / Mac OS System 7 screen for {@link McIntosh128KMenu}.
 *
 * <p>Opens on a two-card Mode Chooser ({@link Mode#CHOOSER}), switching seamlessly between:
 * <ul>
 *   <li>{@link Mode#BLUEPRINT}: scrollable {@code hexie_blueprints/*.crh} pack selector on the left,
 *       embedded 3D {@link EmbeddedCarriageFlowWidget} with individual block picking on the right,
 *       and full local/server {@code .crh} export/import/upload support;</li>
 *   <li>{@link Mode#MEDIA_APPEARANCE}: Mac OS 7 floppy &amp; magneto-optical disc appearance,
 *       custom name/suffix, work title, and author credits customizer.</li>
 * </ul>
 */
public final class McIntosh128KScreen extends TextInputScreen<McIntosh128KMenu> {
    private enum Mode {
        CHOOSER,
        BLUEPRINT,
        MEDIA_APPEARANCE
    }

    // Mode Chooser launcher card bounds (relative to leftPos, topPos)
    private static final int CARD_Y = 46;
    private static final int CARD_W = 176;
    private static final int CARD_H = 110;
    private static final int LEFT_CARD_X = 28;
    private static final int RIGHT_CARD_X = 216;

    // Blueprint Mode layout (relative to leftPos, topPos)
    private static final int LIST_X = 18;
    private static final int LIST_Y = 56;
    private static final int LIST_W = 118;
    private static final int LIST_H = 62;
    private static final int SCROLLBAR_W = 10;
    private static final int ROW_H = 12;

    private static final int FLOW_X = 140;
    private static final int FLOW_Y = 40;
    private static final int FLOW_W = 262;
    private static final int FLOW_H = 122;

    // Anchored Mac OS 9 variant picker popup constants (matches CarriageFlowPaletteScreen)
    private static final int POPUP_MAX_COLS = 5;
    private static final int POPUP_MAX_ROWS = 3;
    private static final int POPUP_PAGE_SIZE = POPUP_MAX_COLS * POPUP_MAX_ROWS;

    // Media Appearance Mode color palettes
    private static final int[][] COLORS = {
            {0x387dc5, 0x35bdd0, 0x83c650, 0x976acb, 0xdd76a3, 0xf29d47, 0xaacbd9, 0x778696},
            {0xfff0cb, 0xd1ebff, 0xffdf82, 0xffcbdf},
            {0xcbd9dc, 0x667487, 0xe2bc79, 0x394052}
    };
    private static final int[] DISC_FACES = {0x95d7dd, 0xdae3ef, 0xf1c978, 0xcba5eb};
    private static final int[][] DISC_GLINTS = {
            {0x7be8ff, 0xf3a6ff, 0xfff2a6}, {0x57efc3, 0xaeff93, 0x7bccff},
            {0xff967d, 0xffcf68, 0xff8cb6}, {0x6ab6ff, 0x9df5ff, 0xe4f8ff}
    };

    private Mode mode = Mode.CHOOSER;

    // Shared drive & media slot observation
    private final MacOs7Ui.DriveBayAnimator driveAnim = new MacOs7Ui.DriveBayAnimator();
    private StorageMediaRef mediaSummary;
    private String prefabTitle;

    // Shared network sink & status
    private BuilderNetworkHandlers.ClientSink sink;
    private Component blueprintStatus = Component.empty();
    private boolean blueprintStatusOk = true;
    private long blueprintStatusExpiresAtMs = 0L;

    // Mode Chooser widgets
    private MacOs7Ui.Mac7Button openBlueprintBtn;
    private MacOs7Ui.Mac7Button openMediaBtn;

    // Blueprint Mode state & widgets
    private final List<BlueprintEntry> localEntries = new ArrayList<>();
    private final List<BlueprintEntry> serverEntries = new ArrayList<>();
    private final Map<String, Path> serverPreviewCache = new HashMap<>();
    private boolean showLocalTab = true;
    private int selectedRowIndex = -1;
    private int scrollOffset = 0;
    private @Nullable String pendingServerPreviewFile;
    private String draftExportName = "";

    private MacOs7Ui.Mac7Button sourceToggleBtn;
    private MacOs7Ui.Mac7Button refreshBtn;
    private MacOs7Ui.Mac7Button openFolderBtn;
    private MacOs7Ui.Mac7EditBox exportNameBox;
    private MacOs7Ui.Mac7Button exportBtn;
    private MacOs7Ui.Mac7Button importBtn;
    private final EmbeddedCarriageFlowWidget flowWidget = new EmbeddedCarriageFlowWidget();

    // Anchored Mac OS 9 variant picker popup state (Blueprint mode)
    private List<ItemStack> popupVariants = List.of();
    private int popupPage = 0;
    private int popupX, popupY, popupW, popupH, popupCols, popupRows;

    // Media Appearance Mode state & widgets
    private final List<MediaSwatch> mediaSwatches = new ArrayList<>();
    private final int[] mediaSelection = {MediaAppearanceResolver.KEEP_SHELL, 0, 0};
    private boolean mediaIsDisc;
    private boolean mediaEditable;
    private byte savedStyle;
    private int mediaRevision = -1;
    private ItemStack mediaInput = ItemStack.EMPTY;
    private ItemStack mediaPreview = ItemStack.EMPTY;
    private StorageMediaRef mediaRef;
    private String mediaPreviewName = "";
    private Component mediaStatus = Component.empty();
    private boolean mediaStatusOk = true;

    private MacOs7Ui.Mac7EditBox mediaNameBox;
    private MacOs7Ui.Mac7EditBox mediaWorkBox;
    private MacOs7Ui.Mac7EditBox mediaTrainNameBox;
    private MacOs7Ui.Mac7EditBox mediaAuthorBox;
    private MacOs7Ui.Mac7Checkbox mediaSuffixBox;
    private MacOs7Ui.Mac7Button mediaResetBtn;
    private MacOs7Ui.Mac7Button mediaBackBtn;
    private MacOs7Ui.Mac7Button mediaApplyBtn;

    public McIntosh128KScreen(McIntosh128KMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = McIntosh128KMenu.GUI_WIDTH;
        this.imageHeight = McIntosh128KMenu.GUI_HEIGHT;
        this.inventoryLabelX = McIntosh128KMenu.INV_START_X;
        this.inventoryLabelY = MacOs7Ui.INV_WIN_Y + 1;

        menu.observeMedia(slot -> {
            ItemStack stack = slot.getItem(0);
            driveAnim.observe(stack);
            mediaSummary = stack.getItem() instanceof HarmonyMediaItem media ? media.readRef(stack) : null;
            prefabTitle = HarmonyMediaItem.hasPrefabSchematic(stack) ? HarmonyMediaItem.readPrefabTitle(stack) : null;
            refreshBlueprintButtons();
        });
    }

    private static Component mediaText(String key) {
        return Component.translatable("gui.hexie.media." + key);
    }

    private static Component macText(String key, Object... args) {
        return Component.translatable("gui.hexie.mcintosh128k." + key, args);
    }

    private BlueprintTableService localBlueprintService() {
        Minecraft mc = Minecraft.getInstance();
        Path dir = (mc != null && mc.gameDirectory != null) ? mc.gameDirectory.toPath() : Path.of(".");
        return new BlueprintTableService(dir);
    }

    @Override
    protected void init() {
        super.init();
        closeVariantPopup();
        int x = leftPos;
        int y = topPos;

        // ---- Mode Chooser widgets ----
        openBlueprintBtn = addRenderableWidget(new MacOs7Ui.Mac7Button(
                x + LEFT_CARD_X + 34, y + CARD_Y + 84, 108, 16,
                macText("mode_blueprint"),
                b -> setMode(Mode.BLUEPRINT),
                true));
        openMediaBtn = addRenderableWidget(new MacOs7Ui.Mac7Button(
                x + RIGHT_CARD_X + 34, y + CARD_Y + 84, 108, 16,
                macText("mode_media"),
                b -> setMode(Mode.MEDIA_APPEARANCE),
                false));

        // ---- Blueprint Mode widgets (top row: 44 + 2 + 32 + 2 + 38 = 118px exact fit) ----
        sourceToggleBtn = addRenderableWidget(new MacOs7Ui.Mac7Button(
                x + LIST_X, y + 40, 44, 14,
                sourceToggleLabel(),
                b -> {
                    closeVariantPopup();
                    showLocalTab = !showLocalTab;
                    selectedRowIndex = -1;
                    scrollOffset = 0;
                    pendingServerPreviewFile = null;
                    flowWidget.clearModels();
                    flowWidget.setEmptyMessage(macText("no_pack_selected"));
                    if (showLocalTab) {
                        refreshLocalList();
                        autoSelectInitialPackIfEmpty();
                    } else {
                        BuilderNetworkHandlers.requestBlueprintList();
                        autoSelectInitialPackIfEmpty();
                    }
                    b.setMessage(sourceToggleLabel());
                    b.setTooltip(Tooltip.create(sourceToggleLabel()));
                    refreshBlueprintButtons();
                },
                false));
        sourceToggleBtn.setTooltip(Tooltip.create(sourceToggleLabel()));

        refreshBtn = addRenderableWidget(new MacOs7Ui.Mac7Button(
                x + LIST_X + 46, y + 40, 32, 14,
                Component.translatable("gui.hexie.blueprint_table.refresh"),
                b -> {
                    closeVariantPopup();
                    serverPreviewCache.clear();
                    refreshLocalList();
                    BuilderNetworkHandlers.requestBlueprintList();
                    if (selectedRowIndex >= 0) {
                        loadPreviewForSelectedRow();
                    } else {
                        autoSelectInitialPackIfEmpty();
                    }
                },
                false));
        refreshBtn.setTooltip(Tooltip.create(Component.translatable("gui.hexie.blueprint_table.refresh")));

        openFolderBtn = addRenderableWidget(new MacOs7Ui.Mac7Button(
                x + LIST_X + 80, y + 40, 38, 14,
                macText("open_folder"),
                b -> openLocalBlueprintsFolder(),
                false));
        openFolderBtn.setTooltip(Tooltip.create(macText("open_folder_tooltip")));

        exportNameBox = new MacOs7Ui.Mac7EditBox(font, x + LIST_X, y + 121, LIST_W, 14,
                Component.translatable("gui.hexie.blueprint_table.file_name"));
        exportNameBox.setMaxLength(64);
        exportNameBox.setValue(draftExportName);
        exportNameBox.setResponder(val -> draftExportName = val);
        exportNameBox.setHint(Component.translatable("gui.hexie.blueprint_table.export_hint"));
        addRenderableWidget(exportNameBox);

        exportBtn = addRenderableWidget(new MacOs7Ui.Mac7Button(
                x + LIST_X, y + 138, 54, 15,
                Component.translatable("gui.hexie.blueprint_table.export"),
                b -> BuilderNetworkHandlers.sendBlueprintExport(menu.containerId, exportNameBox.getValue()),
                false));

        importBtn = addRenderableWidget(new MacOs7Ui.Mac7Button(
                x + LIST_X + 58, y + 138, 60, 15,
                Component.translatable("gui.hexie.blueprint_table.write_selected"),
                b -> triggerWriteSelectedBlueprint(),
                true));

        flowWidget.setBounds(x + FLOW_X, y + FLOW_Y, FLOW_W, FLOW_H);
        flowWidget.setOnBlockClicked((state, variants, clickX, clickY) -> openVariantPopup(variants, clickX, clickY));
        flowWidget.setOnBlockPicked(this::onCarriageFlowBlockPicked);

        // ---- Media Appearance Mode widgets ----
        mediaSwatches.clear();
        mediaNameBox = createMediaField("name", 162, 41, 146, 256);
        mediaWorkBox = createMediaField("title", 162, 59, 236, CrhArchiveCodec.MAX_TITLE_BYTES);
        mediaTrainNameBox = createMediaField("train_name", 168, 77, 91, TrainName.MAX_UTF8_BYTES);
        mediaTrainNameBox.setMaxLength(TrainName.MAX_LENGTH);
        mediaTrainNameBox.setHint(mediaText("unnamed_train"));
        mediaAuthorBox = createMediaField("author", 305, 77, 93, CrhArchiveCodec.MAX_AUTHOR_BYTES);
        mediaAuthorBox.setHint(mediaText("nickname"));
        mediaNameBox.setResponder(val -> updateMediaPreviewName());

        mediaSuffixBox = addRenderableWidget(new MacOs7Ui.Mac7Checkbox(
                x + 314, y + 41, 84, 14,
                mediaText("suffix"), true,
                selected -> updateMediaPreviewName()));

        for (int row = 0; row < COLORS.length; row++) {
            for (int col = 0; col < COLORS[row].length; col++) {
                int sx = x + 162 + col * 20;
                int sy = y + 95 + row * 17;
                mediaSwatches.add(addRenderableWidget(new MediaSwatch(sx, sy, row, col)));
            }
        }

        mediaResetBtn = addRenderableWidget(new MacOs7Ui.Mac7Button(
                x + 18, y + 144, 86, 15,
                mediaText("reset"),
                b -> {
                    if (mediaRef == null) return;
                    mediaSelection[1] = 0;
                    mediaSelection[2] = 0;
                    selectMediaSwatch(0, MediaAppearanceResolver.fixed(savedStyle)
                            ? MediaAppearanceResolver.defaultShell(mediaRef.mediaKind())
                            : MediaAppearanceResolver.KEEP_SHELL);
                },
                false));

        mediaBackBtn = addRenderableWidget(new MacOs7Ui.Mac7Button(
                x + 282, y + 145, 52, 15,
                macText("back_home"),
                b -> setMode(Mode.CHOOSER),
                false));

        mediaApplyBtn = addRenderableWidget(new MacOs7Ui.Mac7Button(
                x + 340, y + 145, 58, 15,
                mediaText("apply"),
                b -> saveMediaEdit(),
                true));

        // ---- Network ClientSink ----
        sink = new BuilderNetworkHandlers.ClientSink() {
            @Override
            public void onBlueprintList(List<BlueprintEntry> next) {
                serverEntries.clear();
                serverEntries.addAll(next);
                if (!showLocalTab) {
                    clampSelection();
                    refreshBlueprintButtons();
                    if (mode == Mode.BLUEPRINT) {
                        autoSelectInitialPackIfEmpty();
                    }
                }
            }

            @Override
            public void onStatusMessage(boolean success, Component message) {
                showStatus(success, message);
                if (mode == Mode.MEDIA_APPEARANCE) {
                    if (success && mediaRevision != menu.revision()) {
                        loadMediaDraft();
                    }
                    mediaStatus = message == null ? Component.empty() : message;
                    mediaStatusOk = success;
                }
            }

            @Override
            public void onBlueprintDownloadedFile(String fileName) {
                refreshLocalList();
                refreshBlueprintButtons();
            }

            @Override
            public void onBlueprintDownloaded(String fileName, byte[] rawCrhBytes) {
                try {
                    BlueprintTableService local = localBlueprintService();
                    Files.createDirectories(local.blueprintsDirectory());
                    Path out = local.resolveSafeFile(fileName);
                    Files.write(out, rawCrhBytes);
                    refreshLocalList();
                    refreshBlueprintButtons();
                } catch (Exception ex) {
                    showStatus(false, Component.translatable("message.hexie.builder.local_save_failed",
                            ex.getMessage() == null ? "" : ex.getMessage()));
                }
            }

            @Override
            public void onServerBlueprintPreviewReady(String fileName, Path file) {
                if (fileName == null || file == null) return;
                serverPreviewCache.put(fileName, file);
                if (!showLocalTab && fileName.equals(pendingServerPreviewFile)) {
                    pendingServerPreviewFile = null;
                    flowWidget.setEmptyMessage(macText("no_pack_selected"));
                    flowWidget.loadFile(file);
                }
            }
        };
        BuilderNetworkHandlers.setClientSink(sink);

        refreshLocalList();
        loadMediaDraft();
        applyModeVisibility();
        BuilderNetworkHandlers.requestBlueprintList();
    }

    private MacOs7Ui.Mac7EditBox createMediaField(String key, int relX, int relY, int w, int byteLimit) {
        MacOs7Ui.Mac7EditBox box = new MacOs7Ui.Mac7EditBox(font, leftPos + relX, topPos + relY, w, 14, mediaText(key));
        box.setMaxLength(byteLimit);
        box.setFilter(value -> value.getBytes(StandardCharsets.UTF_8).length <= byteLimit);
        return addRenderableWidget(box);
    }

    private void setMode(Mode next) {
        if (next == null) return;
        this.mode = next;
        closeVariantPopup();
        clearAllTextFocus();
        applyModeVisibility();
        if (next == Mode.BLUEPRINT) {
            refreshLocalList();
            BuilderNetworkHandlers.requestBlueprintList();
            autoSelectInitialPackIfEmpty();
            refreshBlueprintButtons();
        } else if (next == Mode.MEDIA_APPEARANCE) {
            loadMediaDraft();
        }
    }

    private void clearAllTextFocus() {
        setFocused(null);
        if (exportNameBox != null) exportNameBox.setFocused(false);
        if (mediaNameBox != null) mediaNameBox.setFocused(false);
        if (mediaWorkBox != null) mediaWorkBox.setFocused(false);
        if (mediaTrainNameBox != null) mediaTrainNameBox.setFocused(false);
        if (mediaAuthorBox != null) mediaAuthorBox.setFocused(false);
    }

    private void applyModeVisibility() {
        boolean isChooser = mode == Mode.CHOOSER;
        boolean isBlueprint = mode == Mode.BLUEPRINT;
        boolean isMedia = mode == Mode.MEDIA_APPEARANCE;

        if (openBlueprintBtn != null) {
            openBlueprintBtn.visible = isChooser;
            openBlueprintBtn.active = isChooser;
        }
        if (openMediaBtn != null) {
            openMediaBtn.visible = isChooser;
            openMediaBtn.active = isChooser;
        }

        if (sourceToggleBtn != null) {
            sourceToggleBtn.visible = isBlueprint;
            sourceToggleBtn.active = isBlueprint;
        }
        if (refreshBtn != null) {
            refreshBtn.visible = isBlueprint;
            refreshBtn.active = isBlueprint;
        }
        if (openFolderBtn != null) {
            openFolderBtn.visible = isBlueprint;
            openFolderBtn.active = isBlueprint;
        }
        if (exportNameBox != null) {
            exportNameBox.setVisible(isBlueprint);
            exportNameBox.active = isBlueprint;
        }
        if (exportBtn != null) {
            exportBtn.visible = isBlueprint;
        }
        if (importBtn != null) {
            importBtn.visible = isBlueprint;
        }
        refreshBlueprintButtons();

        if (mediaNameBox != null) mediaNameBox.setVisible(isMedia);
        if (mediaWorkBox != null) mediaWorkBox.setVisible(isMedia);
        if (mediaTrainNameBox != null) mediaTrainNameBox.setVisible(isMedia);
        if (mediaAuthorBox != null) mediaAuthorBox.setVisible(isMedia);
        if (mediaSuffixBox != null) mediaSuffixBox.visible = isMedia;
        if (mediaResetBtn != null) mediaResetBtn.visible = isMedia;
        if (mediaBackBtn != null) {
            mediaBackBtn.visible = isMedia;
            mediaBackBtn.active = isMedia;
        }
        if (mediaApplyBtn != null) mediaApplyBtn.visible = isMedia;
        for (MediaSwatch swatch : mediaSwatches) {
            swatch.visible = isMedia;
        }
        refreshMediaWidgetActiveState();
    }

    // =========================================================================
    // Blueprint Mode Helpers
    // =========================================================================

    private List<BlueprintEntry> activeEntries() {
        return showLocalTab ? localEntries : serverEntries;
    }

    private boolean hasAllBlueprintsRow() {
        return showLocalTab && localEntries.size() > 1;
    }

    private int totalListRows() {
        return activeEntries().size() + (hasAllBlueprintsRow() ? 1 : 0);
    }

    private boolean isAllBlueprintsSelected() {
        return hasAllBlueprintsRow() && selectedRowIndex == 0;
    }

    private @Nullable BlueprintEntry entryForRow(int row) {
        if (row < 0) return null;
        int offset = hasAllBlueprintsRow() ? 1 : 0;
        int idx = row - offset;
        List<BlueprintEntry> list = activeEntries();
        return (idx >= 0 && idx < list.size()) ? list.get(idx) : null;
    }

    private @Nullable BlueprintEntry selectedBlueprintEntry() {
        return entryForRow(selectedRowIndex);
    }

    private int visibleRows() {
        return Math.max(1, (LIST_H - 2) / ROW_H);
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
        int rows = totalListRows();
        if (selectedRowIndex >= rows) {
            selectedRowIndex = rows - 1;
        }
        int maxScroll = Math.max(0, rows - visibleRows());
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
    }

    private void autoSelectInitialPackIfEmpty() {
        if (selectedRowIndex >= 0 && selectedRowIndex < totalListRows()) {
            if (flowWidget.modelCount() == 0 && pendingServerPreviewFile == null) {
                loadPreviewForSelectedRow();
            }
            return;
        }
        if (totalListRows() > 0) {
            selectedRowIndex = 0;
            loadPreviewForSelectedRow();
            refreshBlueprintButtons();
        } else {
            selectedRowIndex = -1;
            flowWidget.clearModels();
            flowWidget.setEmptyMessage(macText("no_pack_selected"));
        }
    }

    private void loadPreviewForSelectedRow() {
        pendingServerPreviewFile = null;
        if (isAllBlueprintsSelected()) {
            flowWidget.setEmptyMessage(macText("no_pack_selected"));
            flowWidget.loadDirectory(localBlueprintService().blueprintsDirectory());
            McIntoshDriveSounds.playUiStepperSeek(activeMediaKind());
            return;
        }
        BlueprintEntry entry = selectedBlueprintEntry();
        if (entry == null) {
            flowWidget.clearModels();
            flowWidget.setEmptyMessage(macText("no_pack_selected"));
            return;
        }
        if (showLocalTab) {
            try {
                Path file = localBlueprintService().resolveSafeFile(entry.fileName());
                flowWidget.setEmptyMessage(macText("no_pack_selected"));
                flowWidget.loadFile(file);
                McIntoshDriveSounds.playUiStepperSeek(activeMediaKind());
            } catch (Exception ex) {
                flowWidget.clearModels();
                showStatus(false, Component.translatable("message.hexie.builder.local_read_failed",
                        ex.getMessage() == null ? "" : ex.getMessage()));
            }
        } else {
            Path cached = serverPreviewCache.get(entry.fileName());
            if (cached != null && Files.isRegularFile(cached)) {
                flowWidget.setEmptyMessage(macText("no_pack_selected"));
                flowWidget.loadFile(cached);
                McIntoshDriveSounds.playUiStepperSeek(activeMediaKind());
            } else {
                pendingServerPreviewFile = entry.fileName();
                flowWidget.clearModels();
                flowWidget.setEmptyMessage(macText("server_preview_loading"));
                BuilderNetworkHandlers.requestServerBlueprintPreview(menu.containerId, entry.fileName());
            }
        }
    }

    private void openLocalBlueprintsFolder() {
        try {
            Path dir = localBlueprintService().blueprintsDirectory();
            Files.createDirectories(dir);
            Util.getPlatform().openFile(dir.toFile());
        } catch (Exception ex) {
            showStatus(false, Component.translatable("message.hexie.builder.local_read_failed",
                    ex.getMessage() == null ? "" : ex.getMessage()));
        }
    }

    private void triggerWriteSelectedBlueprint() {
        BlueprintEntry entry = selectedBlueprintEntry();
        if (entry == null) return;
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
    }

    private void onCarriageFlowBlockPicked(BlockState blockState, Boolean shiftDown) {
        if (blockState == null || blockState.isAir()) return;
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(blockState.getBlock());
        if (blockId == null) return;
        BuilderNetworkHandlers.sendPickBlueprintBlock(menu.containerId, blockId.toString(), Boolean.TRUE.equals(shiftDown));
    }

    private boolean isVariantPopupOpen() {
        return mode == Mode.BLUEPRINT && !popupVariants.isEmpty();
    }

    private void closeVariantPopup() {
        popupVariants = List.of();
        popupPage = 0;
    }

    private void openVariantPopup(List<ItemStack> variants, int screenClickX, int screenClickY) {
        if (variants == null || variants.isEmpty()) {
            closeVariantPopup();
            return;
        }
        List<ItemStack> copies = new ArrayList<>(variants.size());
        for (ItemStack stack : variants) {
            if (stack != null && !stack.isEmpty()) {
                copies.add(stack.copy());
            }
        }
        if (copies.isEmpty()) {
            closeVariantPopup();
            return;
        }
        popupVariants = List.copyOf(copies);
        popupPage = 0;
        int initialCount = Math.min(POPUP_PAGE_SIZE, popupVariants.size());
        popupCols = Math.min(POPUP_MAX_COLS, Math.max(1, initialCount));
        popupRows = Math.max(1, (initialCount + popupCols - 1) / popupCols);
        boolean multiPage = popupVariants.size() > POPUP_PAGE_SIZE;
        popupW = popupCols * 18 + 8;
        popupH = popupRows * 18 + 8 + (multiPage ? 10 : 0);

        int minX = leftPos + FLOW_X;
        int maxX = leftPos + FLOW_X + FLOW_W - popupW;
        int minY = topPos + FLOW_Y;
        int maxY = topPos + FLOW_Y + FLOW_H - popupH;
        popupX = Math.max(minX, Math.min(maxX, screenClickX + 6));
        popupY = Math.max(minY, Math.min(maxY, screenClickY + 6));
        playUiClick();
    }

    private boolean isInsideVariantPopup(double mouseX, double mouseY) {
        return isVariantPopupOpen()
                && mouseX >= popupX && mouseX < popupX + popupW
                && mouseY >= popupY && mouseY < popupY + popupH;
    }

    private boolean isOverInventoryArea(double relX, double relY) {
        return relX >= MacOs7Ui.INV_WIN_X && relX < MacOs7Ui.INV_WIN_X + MacOs7Ui.INV_WIN_W
                && relY >= MacOs7Ui.INV_WIN_Y && relY < MacOs7Ui.INV_WIN_Y + MacOs7Ui.INV_WIN_H;
    }

    private int variantPopupSlotAt(double mouseX, double mouseY) {
        if (!isVariantPopupOpen()) return -1;
        int gx = (int) Math.floor(mouseX - (popupX + 4));
        int gy = (int) Math.floor(mouseY - (popupY + 4));
        if (gx < 0 || gy < 0) return -1;
        int col = gx / 18;
        int row = gy / 18;
        if (col < 0 || col >= popupCols || row < 0 || row >= popupRows) return -1;
        int localIdx = row * popupCols + col;
        int globalIdx = popupPage * POPUP_PAGE_SIZE + localIdx;
        return (globalIdx >= 0 && globalIdx < popupVariants.size()) ? globalIdx : -1;
    }

    private ItemStack hoveredVariantPopupItem(double mouseX, double mouseY) {
        int idx = variantPopupSlotAt(mouseX, mouseY);
        return idx >= 0 ? popupVariants.get(idx) : ItemStack.EMPTY;
    }

    private void pickVariantStack(ItemStack variant, boolean fullStack) {
        if (variant == null || variant.isEmpty()) return;
        BuilderNetworkHandlers.sendPickBlueprintBlock(menu.containerId, variant, fullStack);
        playUiClick();
    }

    private boolean isCreativeDestroyReady() {
        return mode == Mode.BLUEPRINT
                && minecraft != null && minecraft.player != null
                && minecraft.player.isCreative()
                && !menu.getCarried().isEmpty();
    }

    private void destroyCarriedInCreative() {
        menu.setCarried(ItemStack.EMPTY);
        BuilderNetworkHandlers.sendDiscardCarried(menu.containerId);
        closeVariantPopup();
        playUiClick();
    }

    private Component sourceToggleLabel() {
        return Component.translatable(showLocalTab
                ? "gui.hexie.blueprint_table.source_local"
                : "gui.hexie.blueprint_table.source_server");
    }

    private void refreshBlueprintButtons() {
        boolean isBlueprint = mode == Mode.BLUEPRINT;
        boolean loaded = mediaSummary != null && (mediaSummary.isLoaded() || prefabTitle != null);
        if (exportBtn != null) {
            exportBtn.active = isBlueprint && loaded;
            exportBtn.setTooltip(Tooltip.create(Component.translatable("gui.hexie.blueprint_table.export")));
        }
        if (importBtn != null) {
            BlueprintEntry entry = selectedBlueprintEntry();
            boolean compatible = false;
            if (mediaSummary != null && entry != null) {
                StorageMediaRef.MediaKind mk = mediaSummary.mediaKind();
                CrhArchive.Kind ak = entry.kind();
                compatible = mk == StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC
                        || ak == CrhArchive.Kind.CARRIAGE;
            }
            importBtn.active = isBlueprint && compatible;
            importBtn.setMessage(Component.translatable("gui.hexie.blueprint_table.write_selected"));
            importBtn.setTooltip(Tooltip.create(Component.translatable(showLocalTab
                    ? "gui.hexie.blueprint_table.upload_local"
                    : "gui.hexie.blueprint_table.import_server")));
        }
    }

    // =========================================================================
    // Media Appearance Mode Helpers
    // =========================================================================

    private void loadMediaDraft() {
        loadMediaDraft(false);
    }

    private void loadMediaDraft(boolean preserveStatus) {
        mediaRevision = menu.revision();
        mediaInput = menu.mediaStack();
        boolean prefab = HarmonyMediaItem.hasPrefabSchematic(mediaInput);
        mediaEditable = !mediaInput.isEmpty() && !prefab;
        StorageMediaRef.MediaKind kind = mediaInput.getItem() instanceof HarmonyMediaItem m
                ? m.mediaKind() : StorageMediaRef.MediaKind.FLOPPY;
        mediaIsDisc = kind == StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC;
        mediaRef = NeoForgeMediaItemCodec.read(mediaInput, kind);

        if (mediaNameBox != null) mediaNameBox.setValue(McIntosh128KMenu.baseName(mediaInput, kind));
        if (mediaAuthorBox != null) mediaAuthorBox.setValue(mediaRef.author());
        if (mediaWorkBox != null) mediaWorkBox.setValue(mediaRef.title());
        if (mediaTrainNameBox != null) mediaTrainNameBox.setValue(mediaRef.trainName());
        if (mediaSuffixBox != null) mediaSuffixBox.setSelected(McIntosh128KMenu.hasSuffix(mediaInput, kind));

        savedStyle = mediaEditable ? NeoForgeMediaItemCodec.style(mediaInput) : 0;
        mediaSelection[0] = MediaAppearanceResolver.fixed(savedStyle)
                ? (savedStyle & 7) : MediaAppearanceResolver.KEEP_SHELL;
        mediaSelection[1] = (savedStyle >> 3) & 3;
        mediaSelection[2] = (savedStyle >> 5) & 3;
        mediaPreview = mediaInput.copy();
        updateMediaPreviewName();
        if (!preserveStatus || !mediaEditable) {
            mediaStatus = mediaEditable ? Component.empty() : mediaText(prefab ? "prefab" : "insert");
            mediaStatusOk = true;
        }

        for (MediaSwatch swatch : mediaSwatches) {
            swatch.updateLabel();
        }
        refreshMediaWidgetActiveState();
    }

    private void refreshMediaWidgetActiveState() {
        boolean active = mode == Mode.MEDIA_APPEARANCE && mediaEditable;
        if (mediaNameBox != null) mediaNameBox.active = active;
        if (mediaWorkBox != null) mediaWorkBox.active = active;
        if (mediaTrainNameBox != null) mediaTrainNameBox.active = active;
        if (mediaAuthorBox != null) mediaAuthorBox.active = active;
        if (mediaSuffixBox != null) mediaSuffixBox.active = active;
        if (mediaApplyBtn != null) mediaApplyBtn.active = active;
        if (mediaResetBtn != null) mediaResetBtn.active = active;
        for (MediaSwatch swatch : mediaSwatches) {
            swatch.active = active;
        }
    }

    private void updateMediaPreviewName() {
        if (mediaInput.isEmpty() || mediaNameBox == null || mediaSuffixBox == null || mediaRef == null) {
            mediaPreviewName = "";
            return;
        }
        String raw = mediaNameBox.getValue().strip();
        Component display = raw.isEmpty()
                ? mediaInput.getItem().getDescription()
                : McIntosh128KMenu.displayName(mediaRef.mediaKind(), raw, mediaSuffixBox.selected());
        mediaPreviewName = font.plainSubstrByWidth(display.getString(), 80);
    }

    private void selectMediaSwatch(int row, int value) {
        if (mediaRef == null || mediaPreview.isEmpty()) return;
        mediaSelection[row] = value;
        byte style = MediaAppearanceResolver.edit(mediaRef.mediaKind(), savedStyle,
                mediaSelection[0], mediaSelection[1], mediaSelection[2]);
        NeoForgeMediaItemCodec.setStyle(mediaPreview, mediaRef, style);
    }

    private void saveMediaEdit() {
        if (mediaInput != menu.mediaStack() || mediaRevision != menu.revision() || mediaInput.isEmpty()) return;
        BuilderNetworkHandlers.sendMediaEdit(menu, new McIntosh128KMenu.MediaEdit(
                mediaRevision,
                mediaNameBox.getValue(),
                mediaSuffixBox.selected(),
                mediaWorkBox.getValue(),
                mediaAuthorBox.getValue(),
                mediaSelection[0],
                mediaSelection[1],
                mediaSelection[2],
                mediaTrainNameBox.getValue()));
    }

    // =========================================================================
    // Status, Rejection, Lifecycle
    // =========================================================================

    private void showStatus(boolean ok, Component msg) {
        blueprintStatusOk = ok;
        blueprintStatus = msg == null ? Component.empty() : msg;
        blueprintStatusExpiresAtMs = System.currentTimeMillis() + 6000L;
        if (!ok) {
            driveAnim.triggerErrorSadMac(blueprintStatus, "0F0002");
        }
    }

    private static boolean isSupportedMedia(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.getItem() instanceof HarmonyMediaItem;
    }

    private StorageMediaRef.MediaKind activeMediaKind() {
        return mediaSummary != null ? mediaSummary.mediaKind() : McIntoshDriveSounds.resolveMediaKind(menu.mediaStack());
    }

    private void rejectUnsupportedItem() {
        Component msg = Component.translatable("gui.hexie.mac.unsupported_media");
        driveAnim.triggerUnsupportedReject(msg, "0F0003");
        blueprintStatusOk = false;
        blueprintStatus = msg;
        blueprintStatusExpiresAtMs = System.currentTimeMillis() + 5000L;
        mediaStatusOk = false;
        mediaStatus = msg;
    }

    private boolean isAnyTextBoxFocused() {
        return (exportNameBox != null && exportNameBox.isVisible() && exportNameBox.isFocused())
                || (mediaNameBox != null && mediaNameBox.isVisible() && mediaNameBox.isFocused())
                || (mediaWorkBox != null && mediaWorkBox.isVisible() && mediaWorkBox.isFocused())
                || (mediaTrainNameBox != null && mediaTrainNameBox.isVisible() && mediaTrainNameBox.isFocused())
                || (mediaAuthorBox != null && mediaAuthorBox.isVisible() && mediaAuthorBox.isFocused());
    }

    private MacOs7Ui.MenuTabRect[] buildMenuTabs() {
        Component[] labels = {
                macText("back_home"),
                macText("mode_blueprint"),
                macText("mode_media")
        };
        return MacOs7Ui.computeMenuTabs(font, leftPos, topPos, labels);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        ItemStack nextStack = menu.mediaStack();
        if (mediaInput != nextStack
                || mediaRevision != menu.revision()
                || mediaInput.isEmpty() != mediaPreview.isEmpty()) {
            boolean sameEditableItem = !mediaInput.isEmpty() && !nextStack.isEmpty()
                    && !HarmonyMediaItem.hasPrefabSchematic(nextStack)
                    && mediaInput.getItem() == nextStack.getItem();
            loadMediaDraft(sameEditableItem && !mediaStatus.getString().isEmpty());
        }
    }

    @Override
    public void removed() {
        flowWidget.close();
        BuilderNetworkHandlers.clearClientSink(sink);
        super.removed();
    }

    // =========================================================================
    // Input Handling
    // =========================================================================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        double relX = mouseX - leftPos;
        double relY = mouseY - topPos;

        // 1. System 7 Menu Bar mode tabs (jump between Home / Blueprint / Media anytime)
        if (button == 0) {
            MacOs7Ui.MenuTabRect[] tabs = buildMenuTabs();
            for (int i = 0; i < tabs.length; i++) {
                if (tabs[i].contains(mouseX, mouseY)) {
                    playUiClick();
                    setMode(Mode.values()[i]);
                    return true;
                }
            }

            // 2. Classic Mac OS 7 window close box -> return to Mode Chooser
            if (mode != Mode.CHOOSER && MacOs7Ui.isInCloseBox(relX, relY)) {
                playUiClick();
                setMode(Mode.CHOOSER);
                return true;
            }
        }

        // 3. Mode-specific interactive areas inside the upper App Window
        if (mode == Mode.CHOOSER && button == 0) {
            if (isOverCard(relX, relY, LEFT_CARD_X)) {
                playUiClick();
                setMode(Mode.BLUEPRINT);
                return true;
            }
            if (isOverCard(relX, relY, RIGHT_CARD_X)) {
                playUiClick();
                setMode(Mode.MEDIA_APPEARANCE);
                return true;
            }
        } else if (mode == Mode.BLUEPRINT) {
            // 3a. Anchored Mac OS 9 variant picker popup (takes priority when open)
            if (isVariantPopupOpen()) {
                if (isInsideVariantPopup(mouseX, mouseY)) {
                    if (button == 0) {
                        int idx = variantPopupSlotAt(mouseX, mouseY);
                        if (idx >= 0) {
                            pickVariantStack(popupVariants.get(idx), hasShiftDown());
                        }
                    }
                    return true;
                }
                // Clicking inside player inventory/hotbar keeps the popup open so picked items can be placed
                if (!isOverInventoryArea(relX, relY)) {
                    if (button == 0 && isCreativeDestroyReady() && flowWidget.isOverCarriageFlowArea(mouseX, mouseY)) {
                        destroyCarriedInCreative();
                        return true;
                    }
                    closeVariantPopup();
                    return true;
                }
            }

            // 3b. Creative mode: clicking CarriageFlow viewport with a carried item destroys it
            if (button == 0 && isCreativeDestroyReady() && flowWidget.isOverCarriageFlowArea(mouseX, mouseY)) {
                destroyCarriedInCreative();
                return true;
            }

            // 3c. Left scrollable blueprint pack list
            int lx = leftPos + LIST_X;
            int ly = topPos + LIST_Y;
            int rows = totalListRows();
            if (button == 0 && mouseX >= lx && mouseX < lx + LIST_W && mouseY >= ly && mouseY < ly + LIST_H) {
                clearAllTextFocus();
                closeVariantPopup();
                if (mouseX >= lx + LIST_W - SCROLLBAR_W) {
                    int maxScroll = Math.max(0, rows - visibleRows());
                    if (mouseY < ly + 10) {
                        scrollOffset = Math.max(0, scrollOffset - 1);
                    } else if (mouseY >= ly + LIST_H - 10) {
                        scrollOffset = Math.min(maxScroll, scrollOffset + 1);
                    }
                    playUiClick();
                    return true;
                }
                int row = (int) ((mouseY - ly - 1) / ROW_H) + scrollOffset;
                if (row >= 0 && row < rows) {
                    selectedRowIndex = row;
                    playUiClick();
                    loadPreviewForSelectedRow();
                    refreshBlueprintButtons();
                    return true;
                }
            }

            // 3d. Right embedded 3D CarriageFlow widget
            if (flowWidget.contains(mouseX, mouseY)) {
                clearAllTextFocus();
                if (flowWidget.mouseClicked(mouseX, mouseY, button)) {
                    return true;
                }
            }
        }

        // 4. Lower-right 3.5"/MO drive bay eject pinhole
        if (button == 0 && MacOs7Ui.isInEjectPinhole(relX, relY)) {
            if (!menu.mediaStack().isEmpty() && !menu.slots.isEmpty()) {
                slotClicked(menu.slots.get(0), 0, 0, ClickType.QUICK_MOVE);
            }
            return true;
        }

        // 5. Slot 0 / Drive Bay unsupported item guard & convenient bay-click insert
        boolean overDriveSlot = hoveredSlot != null && hoveredSlot.index == 0;
        boolean overDriveBay = MacOs7Ui.isInDriveBay(relX, relY);
        if ((overDriveSlot || overDriveBay) && (button == 0 || button == 1)) {
            ItemStack carried = menu.getCarried();
            if (!carried.isEmpty() && !isSupportedMedia(carried)) {
                rejectUnsupportedItem();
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
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (mode == Mode.BLUEPRINT && !isVariantPopupOpen()
                && flowWidget.mouseDragged(mouseX, mouseY, button, dragX, dragY)) {
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (mode == Mode.BLUEPRINT && !isVariantPopupOpen()
                && flowWidget.mouseReleased(mouseX, mouseY, button)) {
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mode == Mode.BLUEPRINT) {
            if (isInsideVariantPopup(mouseX, mouseY)) {
                int maxPage = Math.max(0, (popupVariants.size() - 1) / POPUP_PAGE_SIZE);
                if (maxPage > 0) {
                    int step = scrollY > 0 ? -1 : (scrollY < 0 ? 1 : 0);
                    popupPage = Math.max(0, Math.min(maxPage, popupPage + step));
                }
                return true;
            }
            int lx = leftPos + LIST_X;
            int ly = topPos + LIST_Y;
            if (mouseX >= lx && mouseX < lx + LIST_W && mouseY >= ly && mouseY < ly + LIST_H) {
                int maxScroll = Math.max(0, totalListRows() - visibleRows());
                scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset + (scrollY > 0 ? -1 : 1)));
                return true;
            }
            if (flowWidget.mouseScrolled(mouseX, mouseY, scrollX, scrollY)) {
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && isVariantPopupOpen()) {
            closeVariantPopup();
            return true;
        }
        if (!isAnyTextBoxFocused()) {
            // Guard hotbar / offhand swap into Slot 0 with unsupported items
            if (hoveredSlot != null && hoveredSlot.index == 0 && minecraft != null && minecraft.player != null) {
                if (minecraft.options.keySwapOffhand.matches(keyCode, scanCode)) {
                    ItemStack offhand = minecraft.player.getOffhandItem();
                    if (!offhand.isEmpty() && !isSupportedMedia(offhand)) {
                        rejectUnsupportedItem();
                        return true;
                    }
                }
                for (int i = 0; i < 9; i++) {
                    if (minecraft.options.keyHotbarSlots[i].matches(keyCode, scanCode)) {
                        ItemStack hot = minecraft.player.getInventory().getItem(i);
                        if (!hot.isEmpty() && !isSupportedMedia(hot)) {
                            rejectUnsupportedItem();
                            return true;
                        }
                    }
                }
            }
            if (mode == Mode.BLUEPRINT && flowWidget.keyPressed(keyCode, scanCode, modifiers)) {
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean isOverCard(double relX, double relY, int cardX) {
        return relX >= cardX && relX < cardX + CARD_W && relY >= CARD_Y && relY < CARD_Y + CARD_H;
    }

    private static void playUiClick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
        }
    }

    // =========================================================================
    // Rendering
    // =========================================================================

    @Override
    protected void renderSlot(GuiGraphics gui, Slot slot) {
        if (slot.index == 0) {
            if (driveAnim.isInserting() || driveAnim.isEjecting()) return;
            if (slot.hasItem() && prefabTitle == null && driveAnim.medium.present()) {
                driveAnim.medium.draw(gui, slot.x, slot.y, 16);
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
        boolean sadActive = driveAnim.isSadActive();

        double relX = mouseX - x;
        double relY = mouseY - y;
        boolean closeHovered = mode != Mode.CHOOSER && MacOs7Ui.isInCloseBox(relX, relY);
        boolean driveHovered = MacOs7Ui.isInDriveBay(relX, relY);
        boolean ejectHovered = MacOs7Ui.isInEjectPinhole(relX, relY);

        String menuRight = sadActive ? ("ERR " + driveAnim.sadHexCode())
                : (driveAnim.isInserting() ? "LOADING..."
                : (driveAnim.isEjecting() ? "EJECTING..."
                : (hasMedia ? "DISK READY" : "NO DISK")));

        Component windowTitle = switch (mode) {
            case CHOOSER -> Component.literal("McIntosh 128K — ").append(macText("mode_chooser_title"));
            case BLUEPRINT -> macText("mode_blueprint").copy().append(" — ").append(macText("pack_list_title"));
            case MEDIA_APPEARANCE -> macText("mode_media");
        };

        MacOs7Ui.MenuTabRect[] menuTabs = buildMenuTabs();
        MacOs7Ui.renderChassisAndDesktop(
                gui, font, x, y,
                menuTabs, mode.ordinal(),
                mouseX, mouseY,
                menuRight,
                windowTitle, mode != Mode.CHOOSER, closeHovered,
                playerInventoryTitle,
                sadActive, driveAnim, hasMedia, driveHovered, ejectHovered);

        // Upper App Window mode-specific background
        switch (mode) {
            case CHOOSER -> renderChooserBg(gui, x, y, relX, relY);
            case BLUEPRINT -> renderBlueprintBg(gui, x, y, mouseX, mouseY);
            case MEDIA_APPEARANCE -> renderMediaAppearanceBg(gui, x, y);
        }

        // Lower-left Happy/Idle/Sad Mac status card
        MacClassicUi.FaceMood mood = sadActive ? MacClassicUi.FaceMood.SAD
                : (hasMedia ? MacClassicUi.FaceMood.HAPPY : MacClassicUi.FaceMood.IDLE);
        String faceCaption = sadActive
                ? Component.translatable("gui.hexie.mac.sad_label").getString()
                : (driveAnim.isInserting() ? Component.translatable("gui.hexie.mac.inserting").getString()
                : (driveAnim.isEjecting() ? Component.translatable("gui.hexie.mac.ejecting").getString()
                : (hasMedia ? Component.translatable("gui.hexie.mac.disk_ready").getString()
                : Component.translatable("gui.hexie.mac.insert_disk").getString())));
        MacOs7Ui.renderStatusCardContent(gui, font, x, y, mood, faceCaption,
                driveAnim.sadHexCode(), driveAnim.sadStartMs(), driveAnim);
    }

    private void renderChooserBg(GuiGraphics gui, int x, int y, double relX, double relY) {
        drawLauncherCard(gui, x + LEFT_CARD_X, y + CARD_Y, isOverCard(relX, relY, LEFT_CARD_X), true);
        drawLauncherCard(gui, x + RIGHT_CARD_X, y + CARD_Y, isOverCard(relX, relY, RIGHT_CARD_X), false);
    }

    private void drawLauncherCard(GuiGraphics gui, int cx, int cy, boolean hovered, boolean blueprintCard) {
        MacOs7Ui.drawLauncherCardFrame(gui, cx, cy, CARD_W, CARD_H, hovered);

        // Recessed pixel-art icon frame at top center (44x42 frame around 36x36 sprite)
        int iconBoxX = cx + (CARD_W - 44) / 2;
        int iconBoxY = cy + 6;
        MacOs7Ui.drawInsetPaperPanel(gui, iconBoxX, iconBoxY, 44, 42);
        if (blueprintCard) {
            MacOs7Ui.drawBlueprintCardIcon(gui, iconBoxX + 4, iconBoxY + 3);
        } else {
            MacOs7Ui.drawMediaCardIcon(gui, iconBoxX + 4, iconBoxY + 3);
        }

        Component cardTitle = macText(blueprintCard ? "mode_blueprint" : "mode_media");
        String titleStr = font.plainSubstrByWidth(cardTitle.getString(), CARD_W - 16);
        gui.drawString(font, titleStr, cx + (CARD_W - font.width(titleStr)) / 2, cy + 51, MacOs7Ui.COL_INK, false);

        // Wrapped subtitle (up to 2 crisp lines)
        Component desc = macText(blueprintCard ? "mode_blueprint_desc" : "mode_media_desc");
        List<FormattedCharSequence> lines = font.split(desc, CARD_W - 18);
        int lineY = cy + 62;
        for (int i = 0; i < Math.min(2, lines.size()); i++) {
            FormattedCharSequence line = lines.get(i);
            int lw = font.width(line);
            gui.drawString(font, line, cx + (CARD_W - lw) / 2, lineY + i * 9, MacOs7Ui.COL_MUTED_INK, false);
        }
    }

    private void renderBlueprintBg(GuiGraphics gui, int x, int y, int mouseX, int mouseY) {
        // Left scrollable .crh pack list box (texture-backed 9-slice white inset panel)
        int lx = x + LIST_X;
        int ly = y + LIST_Y;
        int contentW = LIST_W - SCROLLBAR_W;
        MacOs7Ui.drawInsetWhitePanel(gui, lx, ly, LIST_W, LIST_H);

        int rows = totalListRows();
        int maxRows = visibleRows();
        boolean hasAllRow = hasAllBlueprintsRow();

        for (int i = 0; i < maxRows && scrollOffset + i < rows; i++) {
            int row = scrollOffset + i;
            int ry = ly + 1 + i * ROW_H;
            boolean sel = row == selectedRowIndex;
            boolean hover = mouseX >= lx + 1 && mouseX < lx + contentW && mouseY >= ry && mouseY < ry + ROW_H;

            if (sel || hover) {
                gui.fill(lx + 1, ry, lx + contentW, ry + ROW_H,
                        sel ? MacOs7Ui.COL_PLATINUM_SELECT : MacOs7Ui.COL_PLATINUM_HOVER);
            }
            int fg = sel ? 0xFFFFFFFF : MacOs7Ui.COL_INK;

            if (hasAllRow && row == 0) {
                MacOs7Ui.drawListRowBadge(gui, lx + 3, ry + 1, MacOs7Ui.ListBadgeKind.ALL, sel);
                String allLabel = macText("all_blueprints").getString();
                String trimmed = font.plainSubstrByWidth(allLabel, contentW - 18);
                gui.drawString(font, trimmed, lx + 16, ry + 2, fg, false);
            } else {
                BlueprintEntry e = entryForRow(row);
                if (e == null) continue;
                boolean isConsist = e.kind() == CrhArchive.Kind.CONSIST;
                MacOs7Ui.drawListRowBadge(gui, lx + 3, ry + 1,
                        isConsist ? MacOs7Ui.ListBadgeKind.CONSIST : MacOs7Ui.ListBadgeKind.CARRIAGE, sel);

                String label = e.title().isBlank() ? e.fileName() : e.title();
                String trimmed = font.plainSubstrByWidth(label, contentW - 18);
                gui.drawString(font, trimmed, lx + 16, ry + 2, fg, false);
            }
        }

        if (rows == 0) {
            Component emptyComp = Component.translatable(showLocalTab
                    ? "gui.hexie.blueprint_table.empty_local"
                    : "gui.hexie.blueprint_table.empty_server");
            String emptyStr = font.plainSubstrByWidth(emptyComp.getString(), contentW - 6);
            gui.drawString(font, emptyStr, lx + (contentW - font.width(emptyStr)) / 2,
                    ly + LIST_H / 2 - 4, MacOs7Ui.COL_MUTED_INK, false);
        }

        MacOs7Ui.renderScrollbar(gui, lx + contentW, ly, LIST_H, SCROLLBAR_W, rows, maxRows, scrollOffset);

        // Right embedded 3D CarriageFlow viewer (suppress hover behind open variant popup)
        flowWidget.setBounds(x + FLOW_X, y + FLOW_Y, FLOW_W, FLOW_H);
        boolean suppressFlowHover = isInsideVariantPopup(mouseX, mouseY);
        flowWidget.render(gui, font, suppressFlowHover ? -1 : mouseX, suppressFlowHover ? -1 : mouseY);

        // Anchored Mac OS 9 Platinum variant picker popup (above 3D CarriageFlow, behind carried cursor item)
        if (isVariantPopupOpen()) {
            renderVariantPopup(gui, mouseX, mouseY);
        }
    }

    private void renderVariantPopup(GuiGraphics gui, int mouseX, int mouseY) {
        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);

        int pageStart = popupPage * POPUP_PAGE_SIZE;
        int pageCount = Math.min(POPUP_PAGE_SIZE, Math.max(0, popupVariants.size() - pageStart));
        int totalPages = (popupVariants.size() + POPUP_PAGE_SIZE - 1) / POPUP_PAGE_SIZE;

        gui.pose().pushPose();
        gui.pose().translate(0.0f, 0.0f, 50.0f);
        try {
            MacOs7Ui.drawPopupFrame(gui, popupX, popupY, popupW, popupH);
            for (int i = 0; i < pageCount; i++) {
                int sx = popupX + 4 + (i % popupCols) * 18;
                int sy = popupY + 4 + (i / popupCols) * 18;
                boolean hovered = mouseX >= sx && mouseX < sx + 18 && mouseY >= sy && mouseY < sy + 18;
                MacOs7Ui.drawPopupSlot(gui, sx, sy, hovered);
                gui.renderItem(popupVariants.get(pageStart + i), sx + 1, sy + 1);
            }
            if (totalPages > 1) {
                String pageLabel = (popupPage + 1) + "/" + totalPages;
                int tx = popupX + (popupW - font.width(pageLabel)) / 2;
                int ty = popupY + 4 + popupRows * 18 + 1;
                gui.drawString(font, pageLabel, tx, ty, MacOs7Ui.COL_MUTED_INK, false);
            }
        } finally {
            gui.pose().popPose();
        }
    }

    private void renderMediaAppearanceBg(GuiGraphics gui, int x, int y) {
        // Left preview frame (x=18..104, y=41..140)
        MacOs7Ui.drawInsetPaperPanel(gui, x + 18, y + 41, 86, 99);
        MacOs7Ui.drawInsetWhitePanel(gui, x + 22, y + 45, 78, 76);

        if (!mediaPreview.isEmpty()) {
            gui.pose().pushPose();
            gui.pose().translate(x + 29, y + 51, 0);
            gui.pose().scale(4.0f, 4.0f, 1.0f);
            gui.renderItem(mediaPreview, 0, 0);
            gui.pose().popPose();
        }

        // Textured vertical divider between left preview column and right editor
        MacOs7Ui.drawVerticalDivider(gui, x + 108, y + 41, 120);

        // Framed Mac OS 7 status badge box next to Rows 5-6 swatches when editable
        if (mediaEditable) {
            MacOs7Ui.drawInsetPaperPanel(gui, x + 250, y + 112, 148, 30);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        // Mode-specific labels inside upper CRT App Window
        if (mode == Mode.BLUEPRINT) {
            String stStr = blueprintStatus.getString();
            if (!stStr.isEmpty() && System.currentTimeMillis() < blueprintStatusExpiresAtMs) {
                int col = blueprintStatusOk ? MacOs7Ui.COL_OK_GREEN : MacOs7Ui.COL_ALERT_RED;
                gui.drawString(font, font.plainSubstrByWidth(stStr, LIST_W), LIST_X, 156, col, false);
            }
        } else if (mode == Mode.MEDIA_APPEARANCE) {
            gui.drawString(font, mediaText("name"), 112, 44, MacOs7Ui.COL_INK, false);
            gui.drawString(font, mediaText("title"), 112, 62, MacOs7Ui.COL_INK, false);
            gui.drawString(font, mediaText("train_name"), 112, 80, MacOs7Ui.COL_INK, false);
            gui.drawString(font, mediaText("author"), 265, 80, MacOs7Ui.COL_INK, false);
            gui.drawString(font, mediaText("shell"), 112, 98, MacOs7Ui.COL_INK, false);
            gui.drawString(font, mediaText(mediaIsDisc ? "face" : "label"), 112, 115, MacOs7Ui.COL_INK, false);
            gui.drawString(font, mediaText(mediaIsDisc ? "glint" : "shutter"), 112, 132, MacOs7Ui.COL_INK, false);

            if (!mediaPreview.isEmpty() && !mediaPreviewName.isEmpty()) {
                gui.drawString(font, mediaPreviewName, 61 - font.width(mediaPreviewName) / 2, 126, MacOs7Ui.COL_INK, false);
            }

            if (mediaEditable) {
                boolean pending = mediaSelection[0] == MediaAppearanceResolver.KEEP_SHELL;
                Component badge = mediaText(pending ? "first_write" : "fixed");
                List<FormattedCharSequence> badgeLines = font.split(badge, 140);
                for (int i = 0; i < Math.min(2, badgeLines.size()); i++) {
                    gui.drawString(font, badgeLines.get(i), 255, 117 + i * 10, MacOs7Ui.COL_MUTED_INK, false);
                }
            }

            String stStr = mediaStatus.getString();
            if (!stStr.isEmpty()) {
                gui.drawString(font, font.plainSubstrByWidth(stStr, 166), 112, 149,
                        mediaStatusOk ? MacOs7Ui.COL_OK_GREEN : MacOs7Ui.COL_ALERT_RED, false);
            }
        }

        // Lower-right drive bay loaded media summary readout (below Slot 0)
        renderDriveMediaInfoLabels(gui);
    }

    private void renderDriveMediaInfoLabels(GuiGraphics gui) {
        int infoX = MacOs7Ui.MEDIA_INFO_X + 3;
        int infoY = MacOs7Ui.MEDIA_INFO_Y + 3;
        int infoW = MacOs7Ui.MEDIA_INFO_W - 6;

        if (mediaSummary != null) {
            StorageMediaRef ref = mediaSummary;
            boolean isMoDisc = ref.mediaKind() == StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC;
            Component kindComp = Component.translatable(isMoDisc
                    ? "item.hexie.harmony_magneto_optical_disc"
                    : "item.hexie.harmony_floppy");
            String capTag = isMoDisc ? "MO" : "3.5\"";
            int capW = font.width(capTag);
            gui.drawString(font, font.plainSubstrByWidth(kindComp.getString(), infoW - capW - 4),
                    infoX, infoY, MacOs7Ui.COL_INK, false);
            gui.drawString(font, capTag, infoX + infoW - capW, infoY, MacOs7Ui.COL_MUTED_INK, false);

            MacOs7Ui.drawHorizontalDivider(gui, infoX, infoY + 9, infoW);

            if (ref.isLoaded()) {
                String lbl = ref.title().isBlank() ? ref.archiveHash().hex().substring(0, 8) : ref.title();
                gui.drawString(font, font.plainSubstrByWidth(lbl, infoW),
                        infoX, infoY + 12, MacOs7Ui.COL_INK, false);
                String counts = Component.translatable("gui.hexie.blueprint_table.media_summary",
                        ref.carriageCount(), ref.blockCount()).getString();
                String thirdLine = ref.author().isBlank() ? counts : (counts + " · " + ref.author());
                gui.drawString(font, font.plainSubstrByWidth(thirdLine, infoW),
                        infoX, infoY + 22, MacOs7Ui.COL_OK_GREEN, false);
            } else if (prefabTitle != null) {
                String lbl = prefabTitle.isBlank()
                        ? Component.translatable("tooltip.hexie.media.prefab_carriage").getString()
                        : prefabTitle;
                gui.drawString(font, font.plainSubstrByWidth(lbl, infoW),
                        infoX, infoY + 12, MacOs7Ui.COL_INK, false);
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("tooltip.hexie.media.prefab_carriage").getString(), infoW),
                        infoX, infoY + 22, MacOs7Ui.COL_OK_GREEN, false);
            } else {
                String emptyText = Component.translatable("gui.hexie.blueprint_table.media_empty").getString();
                gui.drawString(font, font.plainSubstrByWidth(emptyText, infoW),
                        infoX, infoY + 13, MacOs7Ui.COL_MUTED_INK, false);
                if (!ref.author().isBlank()) {
                    gui.drawString(font, font.plainSubstrByWidth(ref.author(), infoW),
                            infoX, infoY + 23, MacOs7Ui.COL_INK, false);
                }
            }
        } else {
            String prompt = Component.translatable("gui.hexie.blueprint_table.slot_prompt").getString();
            String kinds = Component.translatable("gui.hexie.blueprint_table.slot_kinds").getString();
            gui.drawString(font, font.plainSubstrByWidth(prompt, infoW), infoX, infoY + 5, MacOs7Ui.COL_INK, false);
            gui.drawString(font, font.plainSubstrByWidth(kinds, infoW), infoX, infoY + 17, MacOs7Ui.COL_MUTED_INK, false);
        }
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        if (driveAnim.hasPreview()) {
            driveAnim.medium.sample();
        }
        super.render(gui, mouseX, mouseY, partialTick);

        // Scissor-clipped insert/eject/reject drive animation
        MacOs7Ui.renderDriveAnimation(gui, leftPos, topPos, driveAnim);

        // Sad Mac banner overlay when unsupported item or error occurs
        if (driveAnim.isSadActive() && !driveAnim.sadMessage().getString().isEmpty()) {
            MacOs7Ui.renderSadMacBanner(gui, font, leftPos, topPos,
                    driveAnim.sadMessage(), driveAnim.sadHexCode());
        }

        // Blueprint mode tooltips: open variant popup item, Creative drag-in destroy hint, or pack list entry
        if (mode == Mode.BLUEPRINT) {
            if (isVariantPopupOpen()) {
                ItemStack popupItem = hoveredVariantPopupItem(mouseX, mouseY);
                if (!popupItem.isEmpty()) {
                    gui.renderTooltip(font, popupItem, mouseX, mouseY);
                    return;
                }
            }
            if (isCreativeDestroyReady()
                    && !isInsideVariantPopup(mouseX, mouseY)
                    && flowWidget.isOverCarriageFlowArea(mouseX, mouseY)) {
                gui.renderTooltip(font, macText("destroy_item_hint"), mouseX, mouseY);
                return;
            }
            int rowY = mouseY - topPos - LIST_Y - 1;
            int contentW = LIST_W - SCROLLBAR_W;
            if (rowY >= 0 && rowY < ROW_H * visibleRows()
                    && mouseX >= leftPos + LIST_X && mouseX < leftPos + LIST_X + contentW) {
                int row = scrollOffset + rowY / ROW_H;
                BlueprintEntry entry = entryForRow(row);
                if (entry != null) {
                    String sizeKb = Math.max(1L, entry.fileSizeBytes() / 1024L) + " KB";
                    gui.renderComponentTooltip(font, List.of(
                            Component.literal(entry.fileName() + " (" + sizeKb + ")"),
                            Component.translatable("tooltip.hexie.media.title", entry.title().isBlank()
                                    ? Component.translatable("gui.hexie.media.untitled") : entry.title()),
                            Component.translatable("tooltip.hexie.media.author", entry.author().isBlank()
                                    ? Component.translatable("gui.hexie.media.unknown") : entry.author())
                    ), mouseX, mouseY);
                    return;
                }
            }
        }

        renderTooltip(gui, mouseX, mouseY);
    }

    // =========================================================================
    // Mac OS 7 Framed Color Swatch Widget (Media Appearance Mode)
    // =========================================================================

    private final class MediaSwatch extends Button {
        private final int row;
        private final int index;

        MediaSwatch(int x, int y, int row, int index) {
            super(x, y, 18, 13, mediaText("color." + row + "." + index),
                    btn -> selectMediaSwatch(row, index), DEFAULT_NARRATION);
            this.row = row;
            this.index = index;
        }

        void updateLabel() {
            String group = mediaIsDisc && row != 0 ? "disc_color." : "color.";
            setMessage(mediaText(group + row + "." + index));
            setTooltip(Tooltip.create(getMessage()));
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mx, int my, float delta) {
            int sx = getX();
            int sy = getY();
            if (active && mediaIsDisc && row == 2) {
                int[] band = DISC_GLINTS[index];
                for (int i = 0; i < band.length; i++) {
                    gui.fill(sx + width * i / band.length, sy,
                            sx + width * (i + 1) / band.length, sy + height,
                            0xFF000000 | band[i]);
                }
            } else {
                int color = mediaIsDisc && row == 1 ? DISC_FACES[index] : COLORS[row][index];
                gui.fill(sx, sy, sx + width, sy + height, active ? (0xFF000000 | color) : 0xFFD6D6D0);
            }

            // Texture-backed Mac OS 7 swatch overlay frame (20x15 transparent center)
            MacOs7Ui.drawSwatchFrame(gui, sx, sy, active, mediaSelection[row] == index, isHoveredOrFocused());
        }
    }
}
