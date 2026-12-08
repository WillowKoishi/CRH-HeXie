package willow.train.hexie.custom.paint;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.CrhPanelType;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;

/**
 * Pure-Java {@code java.nio.file} library manager for {@code .crhpanel} files (both flat panels and
 * 9-slot roofs) over {@link CrhPanelBinaryCodec}.
 *
 * <p>Provides signature- and stat-cached directory scanning, collision-safe saving, single-file loading,
 * share-code export/import, path-traversal-safe deletion, filename sanitization, and display formatting.
 * Native OS file pickers and desktop folder openers remain strictly in the thin platform shell
 * ({@code CrhPanelStorage}).</p>
 */
public final class CrhPanelLibraryService {
    private static final Logger LOG = Logger.getLogger(CrhPanelLibraryService.class.getName());

    public static final String FOLDER_NAME = "CRHpanel";
    public static final String FILE_EXTENSION = CrhPanelBinaryCodec.FILE_EXTENSION;
    public static final int MAX_COLLISION_SUFFIX = 1000;

    public record StoredPanelEntry(
            Path file,
            String fileName,
            long byteSize,
            long lastModifiedMs,
            CrhPanelBinaryCodec.PanelData panel,
            List<PanelTexturePacker.Codec> codecs
    ) {
        public StoredPanelEntry {
            codecs = codecs == null ? List.of() : List.copyOf(codecs);
        }
    }

    public record StoredRoofEntry(
            Path file,
            String fileName,
            long byteSize,
            long lastModifiedMs,
            CrhPanelBinaryCodec.RoofData roof,
            List<PanelTexturePacker.Codec> codecs
    ) {
        public StoredRoofEntry {
            codecs = codecs == null ? List.of() : List.copyOf(codecs);
        }
    }

    public record StoredOmniEntry(
            Path file,
            String fileName,
            long byteSize,
            long lastModifiedMs,
            CrhPanelBinaryCodec.OmniData omni,
            List<PanelTexturePacker.Codec> codecs
    ) {
        public StoredOmniEntry {
            codecs = codecs == null ? List.of() : List.copyOf(codecs);
        }
    }

    public record SaveOutcome(
            Path file,
            int byteSize,
            List<PanelTexturePacker.Codec> chosenCodecs
    ) {
        public SaveOutcome {
            chosenCodecs = chosenCodecs == null ? List.of() : List.copyOf(chosenCodecs);
        }
    }

    public record LibraryScanSnapshot(
            String signature,
            List<StoredPanelEntry> panels,
            List<StoredRoofEntry> roofs,
            List<StoredOmniEntry> omnis
    ) {
        public static final LibraryScanSnapshot EMPTY = new LibraryScanSnapshot("", List.of(), List.of(), List.of());

        public LibraryScanSnapshot {
            signature = signature == null ? "" : signature;
            panels = panels == null ? List.of() : List.copyOf(panels);
            roofs = roofs == null ? List.of() : List.copyOf(roofs);
            omnis = omnis == null ? List.of() : List.copyOf(omnis);
        }

        public LibraryScanSnapshot(String signature, List<StoredPanelEntry> panels, List<StoredRoofEntry> roofs) {
            this(signature, panels, roofs, List.of());
        }
    }

    /** Ready-to-place omni config and its SHA-256 keyed canonical PNG blobs. */
    public record EncodedOmniAssets(OmniConfig config, Map<String, byte[]> pngBlobs) {
        public EncodedOmniAssets {
            config = config == null ? OmniConfig.DEFAULT : config;
            pngBlobs = pngBlobs == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(pngBlobs));
        }
    }

    /** Ready-to-place panel config and its SHA-256 keyed canonical PNG blobs. */
    public record EncodedPanelAssets(PanelConfig config, Map<String, byte[]> pngBlobs) {
        public EncodedPanelAssets {
            config = config == null ? PanelConfig.DEFAULT : config;
            pngBlobs = pngBlobs == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(pngBlobs));
        }
    }

    /** Ready-to-place roof config and its SHA-256 keyed canonical PNG blobs. */
    public record EncodedRoofAssets(RoofConfig config, Map<String, byte[]> pngBlobs) {
        public EncodedRoofAssets {
            config = config == null ? RoofConfig.DEFAULT : config;
            pngBlobs = pngBlobs == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(pngBlobs));
        }
    }

    private record FileStat(Path path, String fileName, long size, long mtimeMs) {}

    private record CachedFile(long size, long mtimeMs, StoredPanelEntry panel, StoredRoofEntry roof, StoredOmniEntry omni) {}

    private record CachedDirectory(
            String signature,
            Map<Path, CachedFile> files,
            List<StoredPanelEntry> panels,
            List<StoredRoofEntry> roofs,
            List<StoredOmniEntry> omnis
    ) {}

    private static final Comparator<StoredPanelEntry> PANEL_ORDER =
            Comparator.comparingLong(StoredPanelEntry::lastModifiedMs).reversed()
                    .thenComparing(StoredPanelEntry::fileName, String.CASE_INSENSITIVE_ORDER);

    private static final Comparator<StoredRoofEntry> ROOF_ORDER =
            Comparator.comparingLong(StoredRoofEntry::lastModifiedMs).reversed()
                    .thenComparing(StoredRoofEntry::fileName, String.CASE_INSENSITIVE_ORDER);

    private static final Comparator<StoredOmniEntry> OMNI_ORDER =
            Comparator.comparingLong(StoredOmniEntry::lastModifiedMs).reversed()
                    .thenComparing(StoredOmniEntry::fileName, String.CASE_INSENSITIVE_ORDER);

    private final Object cacheLock = new Object();
    private final Map<Path, CachedDirectory> dirCaches = new HashMap<>();

    public CrhPanelLibraryService() {}

    public Path ensureDirectory(Path dir) throws IOException {
        if (dir == null) {
            throw new IOException("Library directory is null");
        }
        if (!Files.exists(dir)) {
            Files.createDirectories(dir);
        }
        return dir;
    }

    /**
     * Computes a deterministic directory signature ({@code fileName:size:mtimeMs;...}) over all regular
     * {@code .crhpanel} files in {@code dir}, without creating the directory if it does not exist.
     */
    public String computeDirectorySignature(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(CrhPanelLibraryService::hasCrhPanelExtension)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .forEach(p -> {
                        try {
                            sb.append(p.getFileName()).append(':')
                                    .append(Files.size(p)).append(':')
                                    .append(Files.getLastModifiedTime(p).toMillis()).append(';');
                        } catch (IOException ex) {
                            LOG.log(Level.FINE, "Failed to stat .crhpanel file " + p.getFileName(), ex);
                            sb.append(p.getFileName()).append(":err;");
                        }
                    });
        } catch (IOException ex) {
            LOG.log(Level.FINE, "Failed to list CRHpanel directory " + dir, ex);
            return "";
        }
        return sb.toString();
    }

    /**
     * Scans {@code dir} once for both flat-panel and roof {@code .crhpanel} files using signature + per-file
     * mtime/size caching so unchanged files are never re-read or re-decoded.
     */
    public LibraryScanSnapshot scanLibrarySnapshot(Path dir) {
        if (dir == null) {
            return LibraryScanSnapshot.EMPTY;
        }
        Path ensured;
        try {
            ensured = ensureDirectory(dir).toAbsolutePath().normalize();
        } catch (IOException ex) {
            LOG.log(Level.FINE, "Failed to ensure CRHpanel directory " + dir, ex);
            return LibraryScanSnapshot.EMPTY;
        }

        List<FileStat> stats = new ArrayList<>();
        StringBuilder sigBuilder = new StringBuilder();
        try (Stream<Path> stream = Files.list(ensured)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(CrhPanelLibraryService::hasCrhPanelExtension)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
            for (Path p : files) {
                Path norm = p.toAbsolutePath().normalize();
                String fileName = norm.getFileName().toString();
                try {
                    long size = Files.size(norm);
                    long mtime = Files.getLastModifiedTime(norm).toMillis();
                    sigBuilder.append(fileName).append(':').append(size).append(':').append(mtime).append(';');
                    if (size > 0 && size <= CrhPanelBinaryCodec.MAX_FILE_BYTES) {
                        stats.add(new FileStat(norm, fileName, size, mtime));
                    }
                } catch (IOException ex) {
                    LOG.log(Level.FINE, "Failed to stat .crhpanel file " + fileName, ex);
                    sigBuilder.append(fileName).append(":err;");
                }
            }
        } catch (IOException ex) {
            LOG.log(Level.FINE, "Failed to list CRHpanel directory " + ensured, ex);
            return LibraryScanSnapshot.EMPTY;
        }

        String signature = sigBuilder.toString();
        Map<Path, CachedFile> previousFiles;
        synchronized (cacheLock) {
            CachedDirectory existing = dirCaches.get(ensured);
            if (existing != null && existing.signature().equals(signature)) {
                return new LibraryScanSnapshot(signature, existing.panels(), existing.roofs(), existing.omnis());
            }
            previousFiles = existing != null ? existing.files() : Map.of();
        }

        Map<Path, CachedFile> nextFiles = new HashMap<>(stats.size() * 2);
        List<StoredPanelEntry> panels = new ArrayList<>();
        List<StoredRoofEntry> roofs = new ArrayList<>();
        List<StoredOmniEntry> omnis = new ArrayList<>();

        for (FileStat st : stats) {
            CachedFile cached = previousFiles.get(st.path());
            if (cached != null && cached.size() == st.size() && cached.mtimeMs() == st.mtimeMs()) {
                nextFiles.put(st.path(), cached);
                if (cached.panel() != null) panels.add(cached.panel());
                if (cached.roof() != null) roofs.add(cached.roof());
                if (cached.omni() != null) omnis.add(cached.omni());
                continue;
            }
            CachedFile decoded = decodeEntryFile(st);
            nextFiles.put(st.path(), decoded);
            if (decoded.panel() != null) panels.add(decoded.panel());
            if (decoded.roof() != null) roofs.add(decoded.roof());
            if (decoded.omni() != null) omnis.add(decoded.omni());
        }

        panels.sort(PANEL_ORDER);
        roofs.sort(ROOF_ORDER);
        omnis.sort(OMNI_ORDER);
        List<StoredPanelEntry> frozenPanels = List.copyOf(panels);
        List<StoredRoofEntry> frozenRoofs = List.copyOf(roofs);
        List<StoredOmniEntry> frozenOmnis = List.copyOf(omnis);

        synchronized (cacheLock) {
            dirCaches.put(ensured, new CachedDirectory(signature, nextFiles, frozenPanels, frozenRoofs, frozenOmnis));
        }
        return new LibraryScanSnapshot(signature, frozenPanels, frozenRoofs, frozenOmnis);
    }

    public List<StoredPanelEntry> scanPanelLibrary(Path dir) {
        return scanLibrarySnapshot(dir).panels();
    }

    public List<StoredRoofEntry> scanRoofLibrary(Path dir) {
        return scanLibrarySnapshot(dir).roofs();
    }

    public List<StoredOmniEntry> scanOmniLibrary(Path dir) {
        return scanLibrarySnapshot(dir).omnis();
    }

    /**
     * Encodes {@code data} into {@code .crhpanel} format and writes it to {@code dir/<sanitized>.crhpanel},
     * auto-appending {@code _2, _3, ...} if the filename is already taken.
     */
    public SaveOutcome savePanelToLibrary(Path dir, CrhPanelBinaryCodec.PanelData data,
                                          String requestedName) throws IOException {
        Path ensured = ensureDirectory(dir).toAbsolutePath().normalize();
        CrhPanelBinaryCodec.EncodeResult encoded = CrhPanelBinaryCodec.encode(data);
        Path target = resolveUniqueTarget(ensured, requestedName);
        Files.write(target, encoded.bytes());
        invalidateCache(ensured);
        return new SaveOutcome(target, encoded.bytes().length, encoded.chosenCodecs());
    }

    /**
     * Encodes {@code data} into {@code .crhpanel} roof format and writes it to
     * {@code dir/<sanitized>.crhpanel}, auto-appending {@code _2, _3, ...} if already taken.
     */
    public SaveOutcome saveRoofToLibrary(Path dir, CrhPanelBinaryCodec.RoofData data,
                                         String requestedName) throws IOException {
        Path ensured = ensureDirectory(dir).toAbsolutePath().normalize();
        CrhPanelBinaryCodec.EncodeResult encoded = CrhPanelBinaryCodec.encodeRoof(data);
        Path target = resolveUniqueTarget(ensured, requestedName);
        Files.write(target, encoded.bytes());
        invalidateCache(ensured);
        return new SaveOutcome(target, encoded.bytes().length, encoded.chosenCodecs());
    }

    public SaveOutcome saveOmniToLibrary(Path dir, CrhPanelBinaryCodec.OmniData data,
                                         String requestedName) throws IOException {
        Path ensured = ensureDirectory(dir).toAbsolutePath().normalize();
        CrhPanelBinaryCodec.EncodeResult encoded = CrhPanelBinaryCodec.encodeOmni(data);
        Path target = resolveUniqueTarget(ensured, requestedName);
        Files.write(target, encoded.bytes());
        invalidateCache(ensured);
        return new SaveOutcome(target, encoded.bytes().length, encoded.chosenCodecs());
    }

    public CrhPanelBinaryCodec.DecodeResult loadPanelFromFile(Path file) throws IOException {
        return CrhPanelBinaryCodec.decode(readBoundedFileBytes(file));
    }

    public CrhPanelBinaryCodec.RoofDecodeResult loadRoofFromFile(Path file) throws IOException {
        return CrhPanelBinaryCodec.decodeRoof(readBoundedFileBytes(file));
    }

    public CrhPanelBinaryCodec.OmniDecodeResult loadOmniFromFile(Path file) throws IOException {
        return CrhPanelBinaryCodec.decodeOmni(readBoundedFileBytes(file));
    }

    public String exportPanelShareCode(CrhPanelBinaryCodec.PanelData data) throws IOException {
        return CrhPanelBinaryCodec.encodeShareCode(CrhPanelBinaryCodec.encode(data).bytes());
    }

    public String exportRoofShareCode(CrhPanelBinaryCodec.RoofData data) throws IOException {
        return CrhPanelBinaryCodec.encodeShareCode(CrhPanelBinaryCodec.encodeRoof(data).bytes());
    }

    public String exportOmniShareCode(CrhPanelBinaryCodec.OmniData data) throws IOException {
        return CrhPanelBinaryCodec.encodeShareCode(CrhPanelBinaryCodec.encodeOmni(data).bytes());
    }

    public String exportFileShareCode(Path file) throws IOException {
        return CrhPanelBinaryCodec.encodeShareCode(readBoundedFileBytes(file));
    }

    public CrhPanelBinaryCodec.DecodeResult importPanelShareCode(String rawShareCode) throws IOException {
        return CrhPanelBinaryCodec.decodeShareCode(rawShareCode);
    }

    public CrhPanelBinaryCodec.RoofDecodeResult importRoofShareCode(String rawShareCode) throws IOException {
        return CrhPanelBinaryCodec.decodeRoofShareCode(rawShareCode);
    }

    public CrhPanelBinaryCodec.OmniDecodeResult importOmniShareCode(String rawShareCode) throws IOException {
        return CrhPanelBinaryCodec.decodeOmniShareCode(rawShareCode);
    }

    /**
     * Path-traversal-safe deletion restricted strictly to regular files directly inside {@code rootDir}.
     */
    public boolean deleteFile(Path rootDir, Path file) {
        if (rootDir == null || file == null) return false;
        try {
            Path normRoot = rootDir.toAbsolutePath().normalize();
            Path normFile = file.toAbsolutePath().normalize();
            if (!normFile.startsWith(normRoot) || normFile.equals(normRoot)) return false;
            if (Files.isDirectory(normFile)) return false;
            boolean deleted = Files.deleteIfExists(normFile);
            if (deleted) {
                invalidateCache(normRoot);
            }
            return deleted;
        } catch (IOException ex) {
            LOG.log(Level.FINE, "Failed to delete .crhpanel file " + file, ex);
            return false;
        }
    }

    /**
     * Deletes a regular {@code .crhpanel} file and invalidates its parent directory cache entry.
     * Prefer {@link #deleteFile(Path, Path)} whenever a library root directory constraint is available.
     */
    public boolean deleteFile(Path file) {
        if (file == null || !hasCrhPanelExtension(file)) return false;
        try {
            Path norm = file.toAbsolutePath().normalize();
            if (!Files.isRegularFile(norm)) return false;
            boolean deleted = Files.deleteIfExists(norm);
            if (deleted && norm.getParent() != null) {
                invalidateCache(norm.getParent());
            }
            return deleted;
        } catch (IOException ex) {
            LOG.log(Level.FINE, "Failed to delete .crhpanel file " + file, ex);
            return false;
        }
    }

    public void invalidateCache() {
        synchronized (cacheLock) {
            dirCaches.clear();
        }
    }

    public void invalidateCache(Path dir) {
        if (dir == null) return;
        Path norm = dir.toAbsolutePath().normalize();
        synchronized (cacheLock) {
            dirCaches.remove(norm);
        }
    }

    /**
     * Converts a stored flat-panel entry into a content-addressed {@link PanelConfig} plus all
     * canonical RGBA PNG blobs keyed by lowercase SHA-256 hex.
     */
    public static EncodedPanelAssets encodePanelEntryAssets(StoredPanelEntry entry) {
        if (entry == null) return new EncodedPanelAssets(PanelConfig.DEFAULT, Map.of());
        String fallbackLabel = stripExtension(entry.fileName());
        return encodePanelAssets(entry.panel(), entry.fileName(), fallbackLabel);
    }

    public static EncodedPanelAssets encodePanelAssets(CrhPanelBinaryCodec.PanelData data,
                                                       String presetId, String fallbackLabel) {
        if (data == null) return new EncodedPanelAssets(PanelConfig.DEFAULT, Map.of());
        int size = data.resolution().size();
        int expectedLen = size * size;
        Map<PaintFace, String> hashes = new EnumMap<>(PaintFace.class);
        Map<String, byte[]> blobs = new LinkedHashMap<>();
        for (PaintFace face : PaintFace.values()) {
            int[] px = data.facePixels().get(face);
            if (px != null && px.length == expectedLen) {
                try {
                    byte[] png = PaintImageCodec.encodeArgbToPng(size, px);
                    String hash = PaintLimits.sha256Hex(png);
                    hashes.put(face, hash);
                    blobs.putIfAbsent(hash, png);
                } catch (IOException ex) {
                    LOG.log(Level.FINE, "Failed to encode panel face " + face + " for " + presetId, ex);
                }
            }
        }
        String label = data.name().isBlank() ? (fallbackLabel == null ? "" : fallbackLabel) : data.name();
        PanelConfig cfg = new PanelConfig(
                hashes.getOrDefault(PaintFace.FRONT, ""),
                hashes.getOrDefault(PaintFace.BACK, ""),
                data.resolution(), data.backMode(), data.sideMode(),
                hashes.getOrDefault(PaintFace.TOP, ""),
                hashes.getOrDefault(PaintFace.BOTTOM, ""),
                hashes.getOrDefault(PaintFace.LEFT, ""),
                hashes.getOrDefault(PaintFace.RIGHT, ""),
                data.thickness(), data.depthOffset(), data.edgeColorRgb(),
                presetId == null ? "" : presetId, label);
        return new EncodedPanelAssets(cfg, blobs);
    }

    /**
     * Converts a stored roof entry into a content-addressed {@link RoofConfig} plus all
     * canonical RGBA PNG blobs keyed by lowercase SHA-256 hex.
     */
    public static EncodedRoofAssets encodeRoofEntryAssets(StoredRoofEntry entry) {
        if (entry == null) return new EncodedRoofAssets(RoofConfig.DEFAULT, Map.of());
        String fallbackLabel = stripExtension(entry.fileName());
        return encodeRoofAssets(entry.roof(), entry.fileName(), fallbackLabel);
    }

    public static EncodedRoofAssets encodeRoofAssets(CrhPanelBinaryCodec.RoofData data,
                                                     String presetId, String fallbackLabel) {
        if (data == null) return new EncodedRoofAssets(RoofConfig.DEFAULT, Map.of());
        int size = data.resolution().size();
        int expectedLen = size * size;
        EnumMap<RoofPaintSlot, String> hashes = new EnumMap<>(RoofPaintSlot.class);
        Map<String, byte[]> blobs = new LinkedHashMap<>();
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            int[] px = data.slotPixels().get(slot);
            if (px != null && px.length == expectedLen) {
                try {
                    byte[] png = PaintImageCodec.encodeArgbToPng(size, px);
                    String hash = PaintLimits.sha256Hex(png);
                    hashes.put(slot, hash);
                    blobs.putIfAbsent(hash, png);
                } catch (IOException ex) {
                    LOG.log(Level.FINE, "Failed to encode roof slot " + slot + " for " + presetId, ex);
                }
            }
        }
        String label = data.name().isBlank() ? (fallbackLabel == null ? "" : fallbackLabel) : data.name();
        RoofConfig cfg = new RoofConfig(
                hashes, data.resolution(), data.wallHeight(), data.verticalOffset(),
                data.gutterEnabled(), data.gutterColorRgb(), data.edgeColorRgb(),
                presetId == null ? "" : presetId, label);
        return new EncodedRoofAssets(cfg, blobs);
    }

    public static EncodedOmniAssets encodeOmniEntryAssets(StoredOmniEntry entry) {
        if (entry == null) return new EncodedOmniAssets(OmniConfig.DEFAULT, Map.of());
        return encodeOmniAssets(entry.omni(), entry.fileName(), stripExtension(entry.fileName()));
    }

    public static EncodedOmniAssets encodeOmniAssets(CrhPanelBinaryCodec.OmniData data,
                                                     String presetId, String fallbackLabel) {
        if (data == null) return new EncodedOmniAssets(OmniConfig.DEFAULT, Map.of());
        int size = data.resolution().size();
        int expectedLen = size * size;
        Map<PaintFace, String> hashes = new EnumMap<>(PaintFace.class);
        Map<String, byte[]> blobs = new LinkedHashMap<>();
        for (PaintFace face : PaintFace.values()) {
            int[] px = data.facePixels().get(face);
            if (px != null && px.length == expectedLen) {
                try {
                    byte[] png = PaintImageCodec.encodeArgbToPng(size, px);
                    String hash = PaintLimits.sha256Hex(png);
                    hashes.put(face, hash);
                    blobs.putIfAbsent(hash, png);
                } catch (IOException ex) {
                    LOG.log(Level.FINE, "Failed to encode omni face " + face + " for " + presetId, ex);
                }
            }
        }
        String label = data.name().isBlank() ? (fallbackLabel == null ? "" : fallbackLabel) : data.name();
        OmniConfig cfg = new OmniConfig(
                hashes.getOrDefault(PaintFace.FRONT, ""),
                hashes.getOrDefault(PaintFace.BACK, ""),
                hashes.getOrDefault(PaintFace.TOP, ""),
                hashes.getOrDefault(PaintFace.BOTTOM, ""),
                hashes.getOrDefault(PaintFace.LEFT, ""),
                hashes.getOrDefault(PaintFace.RIGHT, ""),
                data.resolution(),
                data.sizeX(), data.sizeY(), data.sizeZ(),
                data.offsetX(), data.offsetY(), data.offsetZ(),
                data.uvMode(), data.faceMode(), data.noCollision(),
                data.edgeColorRgb(),
                presetId == null ? "" : presetId, label);
        return new EncodedOmniAssets(cfg, blobs);
    }

    /**
     * Strips path separators, Windows/POSIX reserved filename characters, control characters,
     * and leading/trailing dots, clamping to 48 chars with {@code "crh_panel"} fallback.
     */
    public static String sanitizeFileName(String raw) {
        String s = raw == null ? "" : raw.trim();
        s = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", "_").trim();
        while (s.startsWith(".")) s = s.substring(1).trim();
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1).trim();
        if (s.length() > 48) s = s.substring(0, 48).trim();
        return s.isEmpty() ? "crh_panel" : s;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
    }

    public static String formatCodecSummary(Collection<PanelTexturePacker.Codec> codecs) {
        if (codecs == null || codecs.isEmpty()) return "EMPTY";
        List<String> labels = new ArrayList<>();
        for (PanelTexturePacker.Codec c : codecs) {
            if (c == null) continue;
            String lbl = c.shortLabel();
            if (!labels.contains(lbl)) labels.add(lbl);
        }
        return labels.isEmpty() ? "EMPTY" : String.join("+", labels);
    }

    public static String formatCodecSummary(Map<?, PanelTexturePacker.Codec> codecs) {
        if (codecs == null || codecs.isEmpty()) return "EMPTY";
        return formatCodecSummary(codecs.values());
    }

    private static CachedFile decodeEntryFile(FileStat st) {
        try {
            byte[] raw = Files.readAllBytes(st.path());
            if (raw.length == 0 || raw.length > CrhPanelBinaryCodec.MAX_FILE_BYTES) {
                return new CachedFile(st.size(), st.mtimeMs(), null, null, null);
            }
            CrhPanelType type = CrhPanelBinaryCodec.peekPanelType(raw);
            if (type.isFlatPanel()) {
                CrhPanelBinaryCodec.DecodeResult dec = CrhPanelBinaryCodec.decode(raw);
                StoredPanelEntry entry = new StoredPanelEntry(
                        st.path(), st.fileName(), st.size(), st.mtimeMs(), dec.panel(), dec.codecs());
                return new CachedFile(st.size(), st.mtimeMs(), entry, null, null);
            }
            if (type.isRoofPanel()) {
                CrhPanelBinaryCodec.RoofDecodeResult dec = CrhPanelBinaryCodec.decodeRoof(raw);
                StoredRoofEntry entry = new StoredRoofEntry(
                        st.path(), st.fileName(), st.size(), st.mtimeMs(), dec.roof(), dec.codecs());
                return new CachedFile(st.size(), st.mtimeMs(), null, entry, null);
            }
            if (type.isOmniBlock()) {
                CrhPanelBinaryCodec.OmniDecodeResult dec = CrhPanelBinaryCodec.decodeOmni(raw);
                StoredOmniEntry entry = new StoredOmniEntry(
                        st.path(), st.fileName(), st.size(), st.mtimeMs(), dec.omni(), dec.codecs());
                return new CachedFile(st.size(), st.mtimeMs(), null, null, entry);
            }
        } catch (Throwable ex) {
            LOG.log(Level.FINE, "Skipping unreadable or incompatible .crhpanel file " + st.fileName(), ex);
        }
        return new CachedFile(st.size(), st.mtimeMs(), null, null, null);
    }

    private static byte[] readBoundedFileBytes(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IOException("File not found");
        }
        long size = Files.size(file);
        if (size <= 0 || size > CrhPanelBinaryCodec.MAX_FILE_BYTES) {
            throw new IOException("File size out of bounds (" + size + " B)");
        }
        return Files.readAllBytes(file);
    }

    private static Path resolveUniqueTarget(Path normDir, String requestedName) throws IOException {
        String base = sanitizeFileName(requestedName);
        Path target = normDir.resolve(base + FILE_EXTENSION).normalize();
        if (!target.startsWith(normDir)) {
            throw new IOException("Resolved target path escaped library directory");
        }
        int suffix = 2;
        while (Files.exists(target) && suffix < MAX_COLLISION_SUFFIX) {
            target = normDir.resolve(base + "_" + suffix + FILE_EXTENSION).normalize();
            if (!target.startsWith(normDir)) {
                throw new IOException("Resolved target path escaped library directory");
            }
            suffix++;
        }
        return target;
    }

    private static boolean hasCrhPanelExtension(Path path) {
        if (path == null || path.getFileName() == null) return false;
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(FILE_EXTENSION);
    }

    private static String stripExtension(String fileName) {
        if (fileName == null) return "";
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(FILE_EXTENSION)) {
            return fileName.substring(0, fileName.length() - FILE_EXTENSION.length());
        }
        return fileName;
    }
}
