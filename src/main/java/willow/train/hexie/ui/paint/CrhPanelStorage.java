package willow.train.hexie.ui.paint;

import java.awt.FileDialog;
import java.awt.Frame;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.core.paint.CrhPanelBinaryCodec;
import willow.train.hexie.core.paint.PanelTexturePacker;

/**
 * Client-side filesystem storage manager for {@code .minecraft/CRHpanel/*.crhpanel}.
 * Handles folder creation, safe filename sanitization, scanning, reading, writing, deleting,
 * opening the folder in the OS file explorer, and picking external {@code .crhpanel} files.
 */
final class CrhPanelStorage {
    static final String FOLDER_NAME = "CRHpanel";

    record StoredPanelEntry(
            Path file,
            String fileName,
            long byteSize,
            long lastModifiedMs,
            CrhPanelBinaryCodec.PanelData panel,
            List<PanelTexturePacker.Codec> codecs
    ) {}

    record StoredRoofEntry(
            Path file,
            String fileName,
            long byteSize,
            long lastModifiedMs,
            CrhPanelBinaryCodec.RoofData roof,
            List<PanelTexturePacker.Codec> codecs
    ) {}

    record StoredOmniEntry(
            Path file,
            String fileName,
            long byteSize,
            long lastModifiedMs,
            CrhPanelBinaryCodec.OmniData omni,
            List<PanelTexturePacker.Codec> codecs
    ) {}

    record SaveOutcome(Path file, int byteSize, List<PanelTexturePacker.Codec> chosenCodecs) {}

    private CrhPanelStorage() {}

    static Path panelDirectory() {
        Minecraft mc = Minecraft.getInstance();
        Path gameDir = (mc != null && mc.gameDirectory != null)
                ? mc.gameDirectory.toPath()
                : Path.of(".");
        return gameDir.resolve(FOLDER_NAME);
    }

    static Path ensureDirectory() throws IOException {
        Path dir = panelDirectory();
        if (!Files.exists(dir)) {
            Files.createDirectories(dir);
        }
        return dir;
    }

    static void openPanelDirectory() {
        try {
            Path dir = ensureDirectory();
            Util.getPlatform().openPath(dir);
        } catch (Throwable ignored) {}
    }

    static String currentAuthorName() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            return mc.player.getGameProfile().getName();
        }
        if (mc != null && mc.getUser() != null) {
            return mc.getUser().getName();
        }
        return "";
    }

    /**
     * Encodes {@code panel} into ultra-compact binary {@code .crhpanel} format and writes it to
     * {@code .minecraft/CRHpanel/<sanitizedName>.crhpanel} (auto-appending {@code _2, _3, ...} if taken).
     */
    static SaveOutcome saveToLibrary(CrhPanelBinaryCodec.PanelData panel, String preferredName) throws IOException {
        Path dir = ensureDirectory();
        CrhPanelBinaryCodec.EncodeResult encoded = CrhPanelBinaryCodec.encode(panel);
        String base = sanitizeFileName(preferredName);
        Path target = dir.resolve(base + CrhPanelBinaryCodec.FILE_EXTENSION);
        int suffix = 2;
        while (Files.exists(target) && suffix < 1000) {
            target = dir.resolve(base + "_" + suffix + CrhPanelBinaryCodec.FILE_EXTENSION);
            suffix++;
        }
        Files.write(target, encoded.bytes());
        return new SaveOutcome(target, encoded.bytes().length, encoded.chosenCodecs());
    }

    static List<StoredPanelEntry> scanLibrary() {
        List<StoredPanelEntry> out = new ArrayList<>();
        Path dir;
        try {
            dir = ensureDirectory();
        } catch (IOException e) {
            return out;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)
                            .endsWith(CrhPanelBinaryCodec.FILE_EXTENSION))
                    .toList();
            for (Path p : files) {
                try {
                    long size = Files.size(p);
                    if (size <= 0 || size > CrhPanelBinaryCodec.MAX_FILE_BYTES) continue;
                    byte[] raw = Files.readAllBytes(p);
                    CrhPanelBinaryCodec.DecodeResult dec = CrhPanelBinaryCodec.decode(raw);
                    long mtime = Files.getLastModifiedTime(p).toMillis();
                    out.add(new StoredPanelEntry(p, p.getFileName().toString(), size, mtime, dec.panel(), dec.codecs()));
                } catch (Throwable ignored) {
                    // Skip unreadable/incompatible files during listing without breaking valid entries
                }
            }
        } catch (IOException ignored) {}
        out.sort(Comparator.comparingLong(StoredPanelEntry::lastModifiedMs).reversed()
                .thenComparing(StoredPanelEntry::fileName, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    static CrhPanelBinaryCodec.DecodeResult loadFromFile(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IOException("File not found");
        }
        long size = Files.size(file);
        if (size <= 0 || size > CrhPanelBinaryCodec.MAX_FILE_BYTES) {
            throw new IOException("File size out of bounds (" + size + " B)");
        }
        return CrhPanelBinaryCodec.decode(Files.readAllBytes(file));
    }

    static SaveOutcome saveRoofToLibrary(CrhPanelBinaryCodec.RoofData roof, String preferredName) throws IOException {
        Path dir = ensureDirectory();
        CrhPanelBinaryCodec.EncodeResult encoded = CrhPanelBinaryCodec.encodeRoof(roof);
        String base = sanitizeFileName(preferredName);
        Path target = dir.resolve(base + CrhPanelBinaryCodec.FILE_EXTENSION);
        int suffix = 2;
        while (Files.exists(target) && suffix < 1000) {
            target = dir.resolve(base + "_" + suffix + CrhPanelBinaryCodec.FILE_EXTENSION);
            suffix++;
        }
        Files.write(target, encoded.bytes());
        return new SaveOutcome(target, encoded.bytes().length, encoded.chosenCodecs());
    }

    static List<StoredRoofEntry> scanRoofLibrary() {
        List<StoredRoofEntry> out = new ArrayList<>();
        Path dir;
        try {
            dir = ensureDirectory();
        } catch (IOException e) {
            return out;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)
                            .endsWith(CrhPanelBinaryCodec.FILE_EXTENSION))
                    .toList();
            for (Path p : files) {
                try {
                    long size = Files.size(p);
                    if (size <= 0 || size > CrhPanelBinaryCodec.MAX_FILE_BYTES) continue;
                    byte[] raw = Files.readAllBytes(p);
                    CrhPanelBinaryCodec.RoofDecodeResult dec = CrhPanelBinaryCodec.decodeRoof(raw);
                    long mtime = Files.getLastModifiedTime(p).toMillis();
                    out.add(new StoredRoofEntry(p, p.getFileName().toString(), size, mtime, dec.roof(), dec.codecs()));
                } catch (Throwable ignored) {}
            }
        } catch (IOException ignored) {}
        out.sort(Comparator.comparingLong(StoredRoofEntry::lastModifiedMs).reversed()
                .thenComparing(StoredRoofEntry::fileName, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    static CrhPanelBinaryCodec.RoofDecodeResult loadRoofFromFile(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IOException("File not found");
        }
        long size = Files.size(file);
        if (size <= 0 || size > CrhPanelBinaryCodec.MAX_FILE_BYTES) {
            throw new IOException("File size out of bounds (" + size + " B)");
        }
        return CrhPanelBinaryCodec.decodeRoof(Files.readAllBytes(file));
    }

    static SaveOutcome saveOmniToLibrary(CrhPanelBinaryCodec.OmniData omni, String preferredName) throws IOException {
        Path dir = ensureDirectory();
        CrhPanelBinaryCodec.EncodeResult encoded = CrhPanelBinaryCodec.encodeOmni(omni);
        String base = sanitizeFileName(preferredName);
        Path target = dir.resolve(base + CrhPanelBinaryCodec.FILE_EXTENSION);
        int suffix = 2;
        while (Files.exists(target) && suffix < 1000) {
            target = dir.resolve(base + "_" + suffix + CrhPanelBinaryCodec.FILE_EXTENSION);
            suffix++;
        }
        Files.write(target, encoded.bytes());
        return new SaveOutcome(target, encoded.bytes().length, encoded.chosenCodecs());
    }

    static List<StoredOmniEntry> scanOmniLibrary() {
        List<StoredOmniEntry> out = new ArrayList<>();
        Path dir;
        try {
            dir = ensureDirectory();
        } catch (IOException e) {
            return out;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)
                            .endsWith(CrhPanelBinaryCodec.FILE_EXTENSION))
                    .toList();
            for (Path p : files) {
                try {
                    long size = Files.size(p);
                    if (size <= 0 || size > CrhPanelBinaryCodec.MAX_FILE_BYTES) continue;
                    byte[] raw = Files.readAllBytes(p);
                    CrhPanelBinaryCodec.OmniDecodeResult dec = CrhPanelBinaryCodec.decodeOmni(raw);
                    long mtime = Files.getLastModifiedTime(p).toMillis();
                    out.add(new StoredOmniEntry(p, p.getFileName().toString(), size, mtime, dec.omni(), dec.observedCodecs()));
                } catch (Throwable ignored) {}
            }
        } catch (IOException ignored) {}
        out.sort(Comparator.comparingLong(StoredOmniEntry::lastModifiedMs).reversed()
                .thenComparing(StoredOmniEntry::fileName, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    static CrhPanelBinaryCodec.OmniDecodeResult loadOmniFromFile(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IOException("File not found");
        }
        long size = Files.size(file);
        if (size <= 0 || size > CrhPanelBinaryCodec.MAX_FILE_BYTES) {
            throw new IOException("File size out of bounds (" + size + " B)");
        }
        return CrhPanelBinaryCodec.decodeOmni(Files.readAllBytes(file));
    }

    static boolean deleteFile(Path file) {
        if (file == null) return false;
        try {
            Path dir = panelDirectory().toAbsolutePath().normalize();
            Path norm = file.toAbsolutePath().normalize();
            if (!norm.startsWith(dir)) return false;
            return Files.deleteIfExists(norm);
        } catch (IOException e) {
            return false;
        }
    }

    static void openExternalPanelPickerAsync(Consumer<Path> onPicked, Consumer<String> onError) {
        Thread t = new Thread(() -> {
            String picked;
            try {
                picked = pickWithTinyFd();
            } catch (Throwable err) {
                picked = pickWithAwtFallback();
            }
            if (picked == null || picked.isBlank()) return;
            Path p = Path.of(picked.trim());
            if (!Files.isRegularFile(p)) {
                Minecraft.getInstance().execute(() -> onError.accept("File not found"));
                return;
            }
            Minecraft.getInstance().execute(() -> onPicked.accept(p));
        }, "HeXie-CrhPanel-Picker");
        t.setDaemon(true);
        t.start();
    }

    private static String pickWithTinyFd() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(1);
            filters.put(stack.UTF8("*" + CrhPanelBinaryCodec.FILE_EXTENSION));
            filters.flip();
            String defaultDir = panelDirectory().toAbsolutePath().toString() + "/";
            return TinyFileDialogs.tinyfd_openFileDialog(
                    Component.translatable("gui.hexie.free_paint.share_pick_title").getString(),
                    defaultDir, filters, "HeXie Panel (*" + CrhPanelBinaryCodec.FILE_EXTENSION + ")", false);
        }
    }

    private static String pickWithAwtFallback() {
        try {
            FileDialog dialog = new FileDialog((Frame) null,
                    Component.translatable("gui.hexie.free_paint.share_pick_title").getString(), FileDialog.LOAD);
            dialog.setDirectory(panelDirectory().toAbsolutePath().toString());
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

    static String formatCodecSummary(List<PanelTexturePacker.Codec> codecs) {
        if (codecs == null || codecs.isEmpty()) return "EMPTY";
        List<String> labels = new ArrayList<>();
        for (PanelTexturePacker.Codec c : codecs) {
            String lbl = c.shortLabel();
            if (!labels.contains(lbl)) labels.add(lbl);
        }
        return String.join("+", labels);
    }

    static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
    }

    static String sanitizeFileName(String raw) {
        String s = raw == null ? "" : raw.trim();
        // Strip path separators & Windows/POSIX reserved filename characters
        s = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", "_").trim();
        while (s.startsWith(".")) s = s.substring(1).trim();
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1).trim();
        if (s.length() > 48) s = s.substring(0, 48).trim();
        return s.isEmpty() ? "crh_panel" : s;
    }
}
