package willow.train.hexie.builder.blueprint;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * Z6 Blueprint Table (蓝图台) service managing {@code hexie_blueprints/*.crh} file import and export
 * for BOTH Harmony Floppy ({@code CARRIAGE}) and Harmony Hard Drive ({@code CONSIST}).
 */
public final class BlueprintTableService {
    private static final Logger LOG = Logger.getLogger(BlueprintTableService.class.getName());
    public static final String BLUEPRINTS_DIR_NAME = "hexie_blueprints";

    public record BlueprintEntry(String fileName, CrhArchive.Kind kind, String title,
                                 int carriageCount, long fileSizeBytes) {}

    private final Path blueprintsDir;

    public BlueprintTableService(Path gameOrWorldRoot) {
        Objects.requireNonNull(gameOrWorldRoot, "gameOrWorldRoot");
        this.blueprintsDir = gameOrWorldRoot.resolve(BLUEPRINTS_DIR_NAME).normalize();
    }

    public Path blueprintsDirectory() {
        return blueprintsDir;
    }

    /** Lists valid {@code .crh} blueprints inside {@code hexie_blueprints/}. */
    public List<BlueprintEntry> listBlueprints() throws IOException {
        if (!Files.isDirectory(blueprintsDir)) return List.of();
        List<BlueprintEntry> entries = new ArrayList<>();
        try (var stream = Files.list(blueprintsDir)) {
            for (Path path : stream.toList()) {
                if (!Files.isRegularFile(path)) continue;
                String name = path.getFileName().toString();
                if (!name.endsWith(CrhArchiveCodec.FILE_EXTENSION)) continue;
                try {
                    byte[] raw = Files.readAllBytes(path);
                    CrhArchive archive = CrhArchiveCodec.decode(raw);
                    entries.add(new BlueprintEntry(name, archive.kind(), archive.title(),
                            archive.carriages().size(), raw.length));
                } catch (IOException ex) {
                    LOG.log(Level.FINE, "Skipping unreadable blueprint archive: " + name, ex);
                }
            }
        }
        entries.sort(Comparator.comparing(BlueprintEntry::fileName));
        return List.copyOf(entries);
    }

    /**
     * Exports a loaded Harmony Floppy (single carriage) or Harmony Hard Drive (whole consist)
     * to {@code hexie_blueprints/<sanitizedName>.crh}.
     */
    public Path exportToFile(StorageMediaRef media, String requestedFileName,
                             ContentAssetStore assetStore) throws IOException {
        Objects.requireNonNull(media, "media");
        Objects.requireNonNull(assetStore, "assetStore");
        if (media.isEmpty()) {
            throw new IllegalStateException("Cannot export empty storage media");
        }
        byte[] raw = assetStore.get(media.archiveHash())
                .orElseThrow(() -> new IOException("Missing .crh archive bytes in store: " + media.archiveHash()));
        // Verify integrity before writing out to disk
        CrhArchiveCodec.decode(raw);

        Path target = resolveSafeFile(requestedFileName);
        Files.createDirectories(blueprintsDir);
        Files.write(target, raw);
        return target;
    }

    /**
     * Imports a {@code .crh} file from {@code hexie_blueprints/} into {@code ContentAssetStore}
     * and writes its lightweight {@link StorageMediaRef} onto the given target media kind.
     * Validates Floppy ({@code CARRIAGE} only) vs Hard Drive (accepts both {@code CONSIST} and {@code CARRIAGE}).
     */
    public StorageMediaRef importFromFile(String fileName, StorageMediaRef.MediaKind targetMedia,
                                          ContentAssetStore assetStore) throws IOException {
        Objects.requireNonNull(targetMedia, "targetMedia");
        Objects.requireNonNull(assetStore, "assetStore");
        Path source = resolveSafeFile(fileName);
        if (!Files.isRegularFile(source)) {
            throw new IOException("Blueprint file does not exist: " + source.getFileName());
        }
        byte[] raw = Files.readAllBytes(source);
        CrhArchive archive = CrhArchiveCodec.decode(raw);

        if (targetMedia == StorageMediaRef.MediaKind.FLOPPY && archive.kind() != CrhArchive.Kind.CARRIAGE) {
            throw new IOException("Cannot import a multi-carriage CONSIST pack onto a Harmony Floppy; use Harmony Hard Drive");
        }

        // Import and retain all embedded assets so GC never evicts live references after the 5-minute grace period
        for (var e : archive.embeddedAssets().entrySet()) {
            assetStore.putVerified(e.getValue().kind(), e.getKey(), e.getValue().bytes());
            assetStore.retain(e.getKey());
        }
        AssetHash archiveHash = assetStore.put(AssetKind.CRH_ARCHIVE, raw);
        assetStore.retain(archiveHash);
        return StorageMediaRef.fromArchive(targetMedia, archiveHash, archive);
    }

    /** Sanitizes and guards against any path traversal outside {@code hexie_blueprints/}. */
    public Path resolveSafeFile(String requestedName) throws IOException {
        if (requestedName == null || requestedName.isBlank()) {
            throw new IOException("Blueprint file name cannot be empty");
        }
        String trimmed = requestedName.trim();
        if (trimmed.contains("..") || trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains("\0")) {
            throw new IOException("Invalid path characters in blueprint file name: " + requestedName);
        }
        String withExt = trimmed.endsWith(CrhArchiveCodec.FILE_EXTENSION)
                ? trimmed : trimmed + CrhArchiveCodec.FILE_EXTENSION;
        Path resolved = blueprintsDir.resolve(withExt).normalize();
        if (!resolved.startsWith(blueprintsDir)) {
            throw new IOException("Path traversal blocked: " + requestedName);
        }
        return resolved;
    }
}
