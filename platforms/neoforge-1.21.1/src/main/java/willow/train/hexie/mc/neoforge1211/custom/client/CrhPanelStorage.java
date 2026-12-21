package willow.train.hexie.mc.neoforge1211.custom.client;

import java.awt.FileDialog;
import java.awt.Frame;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec;
import willow.train.hexie.custom.paint.CrhPanelLibraryService;
import willow.train.hexie.custom.paint.PanelTexturePacker;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;

/**
 * Thin NeoForge 1.21.1 client shell over {@link CrhPanelLibraryService} for {@code .minecraft/CRHpanel/*.crhpanel}.
 *
 * <p>Retains strictly OS-level desktop/file-dialog integration ({@link Util.OS#openPath}, LWJGL TinyFD with AWT
 * fallback), Minecraft client author/gameDir resolution, and Creative-tab {@link ItemStack} wrapping. All library
 * scanning, mtime/size caching, collision-safe saving, share-code encoding/decoding, path-traversal-safe deletion,
 * filename sanitization, and PNG asset encoding delegate directly to {@code :core}.</p>
 */
public final class CrhPanelStorage {
    public static final String FOLDER_NAME = CrhPanelLibraryService.FOLDER_NAME;

    interface StoredEntry<D extends CrhPanelBinaryCodec.Design> {
        Path file();
        String fileName();
        long byteSize();
        D data();
    }

    public record StoredPanelEntry(
            Path file,
            String fileName,
            long byteSize,
            long lastModifiedMs,
            CrhPanelBinaryCodec.PanelData panel,
            List<PanelTexturePacker.Codec> codecs
    ) implements StoredEntry<CrhPanelBinaryCodec.PanelData> {
        @Override public CrhPanelBinaryCodec.PanelData data() { return panel; }
    }

    public record StoredRoofEntry(
            Path file,
            String fileName,
            long byteSize,
            long lastModifiedMs,
            CrhPanelBinaryCodec.RoofData roof,
            List<PanelTexturePacker.Codec> codecs
    ) implements StoredEntry<CrhPanelBinaryCodec.RoofData> {
        @Override public CrhPanelBinaryCodec.RoofData data() { return roof; }
    }

    public record StoredOmniEntry(
            Path file,
            String fileName,
            long byteSize,
            long lastModifiedMs,
            CrhPanelBinaryCodec.OmniData omni,
            List<PanelTexturePacker.Codec> codecs
    ) implements StoredEntry<CrhPanelBinaryCodec.OmniData> {
        @Override public CrhPanelBinaryCodec.OmniData data() { return omni; }
    }

    public record SaveOutcome(Path file, int byteSize, List<PanelTexturePacker.Codec> chosenCodecs) {}

    private static final CrhPanelLibraryService LIBRARY = new CrhPanelLibraryService();
    private static final long LIBRARY_POLL_MS = 500;
    private static long nextLibraryCheck;
    private static CreativeStacks creativeCache = CreativeStacks.EMPTY;

    /** Stable identity until the local files change. Mutable stacks never escape the cache. */
    public static final class CreativeStacks {
        private static final CreativeStacks EMPTY = new CreativeStacks("", List.of());
        private final String signature;
        private final List<ItemStack> stacks;

        private CreativeStacks(String signature, List<ItemStack> stacks) {
            this.signature = signature;
            this.stacks = List.copyOf(stacks);
        }

        public List<ItemStack> copies() {
            List<ItemStack> out = new ArrayList<>(stacks.size());
            for (ItemStack stack : stacks) out.add(stack.copy());
            return out;
        }
    }

    private CrhPanelStorage() {}

    public static Path panelDirectory() {
        Minecraft mc = Minecraft.getInstance();
        Path gameDir = (mc != null && mc.gameDirectory != null)
                ? mc.gameDirectory.toPath()
                : Path.of(".");
        return gameDir.resolve(FOLDER_NAME);
    }

    public static Path ensureDirectory() throws IOException {
        return LIBRARY.ensureDirectory(panelDirectory());
    }

    public static void openPanelDirectory() {
        try {
            Util.getPlatform().openPath(ensureDirectory());
        } catch (Throwable ex) {
            HexieNeoForgeMod.LOGGER.debug("Failed to open CRHpanel directory", ex);
        }
    }

    public static String currentAuthorName() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            return mc.player.getGameProfile().getName();
        }
        if (mc != null && mc.getUser() != null) {
            return mc.getUser().getName();
        }
        return "";
    }

    public static SaveOutcome saveToLibrary(CrhPanelBinaryCodec.PanelData panel, String preferredName)
            throws IOException {
        return toSaveOutcome(LIBRARY.savePanelToLibrary(panelDirectory(), panel, preferredName));
    }

    public static List<StoredPanelEntry> scanLibrary() {
        List<CrhPanelLibraryService.StoredPanelEntry> entries = LIBRARY.scanPanelLibrary(panelDirectory());
        List<StoredPanelEntry> out = new ArrayList<>(entries.size());
        for (CrhPanelLibraryService.StoredPanelEntry e : entries) {
            out.add(toStoredPanelEntry(e));
        }
        return out;
    }

    public static CrhPanelBinaryCodec.DecodeResult loadFromFile(Path file) throws IOException {
        return LIBRARY.loadPanelFromFile(file);
    }

    public static SaveOutcome saveRoofToLibrary(CrhPanelBinaryCodec.RoofData roof, String preferredName)
            throws IOException {
        return toSaveOutcome(LIBRARY.saveRoofToLibrary(panelDirectory(), roof, preferredName));
    }

    public static List<StoredRoofEntry> scanRoofLibrary() {
        List<CrhPanelLibraryService.StoredRoofEntry> entries = LIBRARY.scanRoofLibrary(panelDirectory());
        List<StoredRoofEntry> out = new ArrayList<>(entries.size());
        for (CrhPanelLibraryService.StoredRoofEntry e : entries) {
            out.add(toStoredRoofEntry(e));
        }
        return out;
    }

    public static CrhPanelBinaryCodec.RoofDecodeResult loadRoofFromFile(Path file) throws IOException {
        return LIBRARY.loadRoofFromFile(file);
    }

    public static SaveOutcome saveOmniToLibrary(CrhPanelBinaryCodec.OmniData omni, String preferredName)
            throws IOException {
        return toSaveOutcome(LIBRARY.saveOmniToLibrary(panelDirectory(), omni, preferredName));
    }

    public static List<StoredOmniEntry> scanOmniLibrary() {
        List<CrhPanelLibraryService.StoredOmniEntry> entries = LIBRARY.scanOmniLibrary(panelDirectory());
        List<StoredOmniEntry> out = new ArrayList<>(entries.size());
        for (CrhPanelLibraryService.StoredOmniEntry e : entries) {
            out.add(toStoredOmniEntry(e));
        }
        return out;
    }

    public static CrhPanelBinaryCodec.OmniDecodeResult loadOmniFromFile(Path file) throws IOException {
        return LIBRARY.loadOmniFromFile(file);
    }

    public static String exportPanelShareCode(CrhPanelBinaryCodec.PanelData panel) throws IOException {
        return LIBRARY.exportPanelShareCode(panel);
    }

    public static String exportRoofShareCode(CrhPanelBinaryCodec.RoofData roof) throws IOException {
        return LIBRARY.exportRoofShareCode(roof);
    }

    public static String exportOmniShareCode(CrhPanelBinaryCodec.OmniData omni) throws IOException {
        return LIBRARY.exportOmniShareCode(omni);
    }

    public static String exportFileShareCode(Path file) throws IOException {
        return LIBRARY.exportFileShareCode(file);
    }

    public static CrhPanelBinaryCodec.DecodeResult importPanelShareCode(String rawShareCode) throws IOException {
        return LIBRARY.importPanelShareCode(rawShareCode);
    }

    public static CrhPanelBinaryCodec.RoofDecodeResult importRoofShareCode(String rawShareCode) throws IOException {
        return LIBRARY.importRoofShareCode(rawShareCode);
    }

    public static CrhPanelBinaryCodec.OmniDecodeResult importOmniShareCode(String rawShareCode) throws IOException {
        return LIBRARY.importOmniShareCode(rawShareCode);
    }

    public static int shareCodeBinarySize(String shareCode) {
        if (shareCode == null) return 0;
        int b64Len = Math.max(0, shareCode.length() - CrhPanelBinaryCodec.SHARE_CODE_PREFIX.length());
        return (b64Len * 3) / 4;
    }

    public static boolean deleteFile(Path file) {
        if (!LIBRARY.deleteFile(panelDirectory(), file)) return false;
        invalidateCreativeStacks();
        return true;
    }

    public static void openExternalPanelPickerAsync(Consumer<Path> onPicked, Consumer<String> onError) {
        final String dialogTitle = Component.translatable("gui.hexie.free_paint.share_pick_title").getString();
        final String defaultDir = panelDirectory().toAbsolutePath().toString();
        Thread t = new Thread(() -> {
            String picked;
            try {
                picked = pickWithTinyFd(dialogTitle, defaultDir);
            } catch (Throwable err) {
                picked = pickWithAwtFallback(dialogTitle, defaultDir);
            }
            if (picked == null || picked.isBlank()) return;
            Path p;
            try {
                p = Path.of(picked.trim());
            } catch (InvalidPathException ex) {
                dispatchClient(() -> {
                    if (onError != null) onError.accept("File not found");
                });
                return;
            }
            if (!Files.isRegularFile(p)) {
                dispatchClient(() -> {
                    if (onError != null) onError.accept("File not found");
                });
                return;
            }
            final Path resolved = p;
            dispatchClient(() -> {
                if (onPicked != null) onPicked.accept(resolved);
            });
        }, "HeXie-CrhPanel-Picker");
        t.setDaemon(true);
        t.start();
    }

    private static void dispatchClient(Runnable task) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.execute(task);
        }
    }

    private static String pickWithTinyFd(String dialogTitle, String defaultDir) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(1);
            filters.put(stack.UTF8("*" + CrhPanelBinaryCodec.FILE_EXTENSION));
            filters.flip();
            return TinyFileDialogs.tinyfd_openFileDialog(
                    dialogTitle,
                    defaultDir + "/",
                    filters,
                    "HeXie Panel (*" + CrhPanelBinaryCodec.FILE_EXTENSION + ")",
                    false);
        }
    }

    private static String pickWithAwtFallback(String dialogTitle, String defaultDir) {
        try {
            FileDialog dialog = new FileDialog((Frame) null, dialogTitle, FileDialog.LOAD);
            dialog.setDirectory(defaultDir);
            dialog.setFile("*" + CrhPanelBinaryCodec.FILE_EXTENSION);
            dialog.setVisible(true);
            String dir = dialog.getDirectory();
            String file = dialog.getFile();
            dialog.dispose();
            return (dir != null && file != null) ? Path.of(dir, file).toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public static String formatCodecSummary(List<PanelTexturePacker.Codec> codecs) {
        return CrhPanelLibraryService.formatCodecSummary(codecs);
    }

    public static String formatBytes(long bytes) {
        return CrhPanelLibraryService.formatBytes(bytes);
    }

    public static String sanitizeFileName(String raw) {
        return CrhPanelLibraryService.sanitizeFileName(raw);
    }

    /**
     * Clears per-session upload dedupe and cached creative stacks on server logout so the next server
     * receives any referenced blobs cleanly.
     */
    public static void clearSessionUploads() {
        invalidateCreativeStacks();
    }

    private static synchronized void invalidateCreativeStacks() {
        creativeCache = CreativeStacks.EMPTY;
        nextLibraryCheck = 0;
    }

    private static void uploadOncePerSession(String hash, byte[] png) {
        CustomClientAssetCache.putLocalBlob(hash, png);
        if (!CustomClientAssetCache.serverKnowsHash(hash)) {
            CustomNetworkHandlers.sendAssetUpload(AssetKind.PAINT_PNG, hash, png);
        }
    }

    /**
     * Scans {@code .minecraft/CRHpanel/*.crhpanel} via {@link CrhPanelLibraryService} (cached by directory
     * mtime/size signature) and builds ready-to-place painted panel, roof and omni stacks for the Creative tab.
     */
    public static List<ItemStack> buildSavedCreativeStacks() {
        return creativeStacks(true).copies();
    }

    /** Saves and deletes invalidate immediately. Check for external edits on tab entry and at most twice per second. */
    public static synchronized CreativeStacks creativeStacks(boolean enteringTab) {
        long now = Util.getMillis();
        if (!enteringTab && now < nextLibraryCheck) return creativeCache;
        nextLibraryCheck = now + LIBRARY_POLL_MS;
        Path dir = panelDirectory();
        if (!Files.isDirectory(dir)) {
            creativeCache = CreativeStacks.EMPTY;
            return creativeCache;
        }
        var snapshot = LIBRARY.scanLibrarySnapshot(dir);
        if (snapshot.signature().equals(creativeCache.signature)) return creativeCache;

        List<ItemStack> out = new ArrayList<>(
                snapshot.panels().size() + snapshot.roofs().size() + snapshot.omnis().size());
        for (CrhPanelLibraryService.StoredPanelEntry entry : snapshot.panels()) {
            CrhPanelLibraryService.EncodedPanelAssets encoded = CrhPanelLibraryService.encodePanelEntryAssets(entry);
            ItemStack stack = FreePaintPanelBlockItem.withConfig(
                    NeoForgeCustomRegistries.FREE_PAINT_PANEL_ITEM.get(), encoded.config());
            addStack(out, stack, encoded.config().presetName(), encoded.pngBlobs());
        }
        for (CrhPanelLibraryService.StoredRoofEntry entry : snapshot.roofs()) {
            CrhPanelLibraryService.EncodedRoofAssets encoded = CrhPanelLibraryService.encodeRoofEntryAssets(entry);
            ItemStack stack = FreePaintRoofBlockItem.withConfig(
                    NeoForgeCustomRegistries.FREE_PAINT_ROOF_ITEM.get(), encoded.config());
            addStack(out, stack, encoded.config().presetName(), encoded.pngBlobs());
        }
        for (CrhPanelLibraryService.StoredOmniEntry entry : snapshot.omnis()) {
            CrhPanelLibraryService.EncodedOmniAssets encoded = CrhPanelLibraryService.encodeOmniEntryAssets(entry);
            ItemStack stack = FreePaintOmniBlockItem.withConfig(
                    NeoForgeCustomRegistries.FREE_PAINT_OMNI_ITEM.get(), encoded.config());
            addStack(out, stack, encoded.config().presetName(), encoded.pngBlobs());
        }
        creativeCache = new CreativeStacks(snapshot.signature(), out);
        return creativeCache;
    }

    private static void addStack(List<ItemStack> out, ItemStack stack, String name, Map<String, byte[]> pngBlobs) {
        pngBlobs.forEach(CrhPanelStorage::uploadOncePerSession);
        if (!name.isBlank()) stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        out.add(stack);
    }

    private static StoredPanelEntry toStoredPanelEntry(CrhPanelLibraryService.StoredPanelEntry e) {
        return new StoredPanelEntry(e.file(), e.fileName(), e.byteSize(), e.lastModifiedMs(), e.panel(), e.codecs());
    }

    private static StoredRoofEntry toStoredRoofEntry(CrhPanelLibraryService.StoredRoofEntry e) {
        return new StoredRoofEntry(e.file(), e.fileName(), e.byteSize(), e.lastModifiedMs(), e.roof(), e.codecs());
    }

    private static StoredOmniEntry toStoredOmniEntry(CrhPanelLibraryService.StoredOmniEntry e) {
        return new StoredOmniEntry(e.file(), e.fileName(), e.byteSize(), e.lastModifiedMs(), e.omni(), e.codecs());
    }

    private static SaveOutcome toSaveOutcome(CrhPanelLibraryService.SaveOutcome o) {
        invalidateCreativeStacks();
        return new SaveOutcome(o.file(), o.byteSize(), o.chosenCodecs());
    }
}
