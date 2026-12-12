package willow.train.hexie.builder.blueprint;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
 * for BOTH Harmony Floppy ({@code CARRIAGE}) and Harmony Magneto-Optical Disc ({@code CONSIST}).
 */
public final class BlueprintTableService {
    private static final Logger LOG = Logger.getLogger(BlueprintTableService.class.getName());
    public static final String BLUEPRINTS_DIR_NAME = "hexie_blueprints";

    public record BlueprintEntry(String fileName, CrhArchive.Kind kind, String title, String author,
                                 int carriageCount, long fileSizeBytes) {}

    private final Path blueprintsDir;

    public BlueprintTableService(Path gameOrWorldRoot) {
        Objects.requireNonNull(gameOrWorldRoot, "gameOrWorldRoot");
        this.blueprintsDir = gameOrWorldRoot.resolve(BLUEPRINTS_DIR_NAME).normalize();
    }

    public Path blueprintsDirectory() {
        return blueprintsDir;
    }

    /** Lists valid {@code .crh} blueprints inside {@code hexie_blueprints/} via header-only reads. */
    public List<BlueprintEntry> listBlueprints() throws IOException {
        if (!Files.isDirectory(blueprintsDir)) return List.of();
        List<BlueprintEntry> entries = new ArrayList<>();
        try (var stream = Files.list(blueprintsDir)) {
            for (Path path : stream.toList()) {
                if (!Files.isRegularFile(path)) continue;
                String name = path.getFileName().toString();
                if (!name.endsWith(CrhArchiveCodec.FILE_EXTENSION)) continue;
                try {
                    long fileSize = Files.size(path);
                    CrhArchiveCodec.HeaderSummary hdr = CrhArchiveCodec.readHeader(path);
                    entries.add(new BlueprintEntry(name, hdr.kind(), hdr.title(), hdr.author(),
                            hdr.carriageCount(), fileSize));
                } catch (IOException ex) {
                    LOG.log(Level.FINE, "Skipping unreadable blueprint archive: " + name, ex);
                }
            }
        }
        entries.sort(Comparator.comparing(BlueprintEntry::fileName));
        return List.copyOf(entries);
    }

    /**
     * Exports a loaded Harmony Floppy (single carriage) or Harmony Magneto-Optical Disc (whole consist)
     * to {@code hexie_blueprints/<sanitizedName>.crh} using zero-copy disk streaming when available.
     */
    public Path exportToFile(StorageMediaRef media, String requestedFileName,
                             ContentAssetStore assetStore) throws IOException {
        Objects.requireNonNull(media, "media");
        Objects.requireNonNull(assetStore, "assetStore");
        if (media.isEmpty()) {
            throw new IllegalStateException("Cannot export empty storage media");
        }
        Path target = resolveSafeFile(requestedFileName);
        Files.createDirectories(blueprintsDir);
        Optional<Path> blobFile = assetStore.blobFilePath(media.archiveHash());
        if (blobFile.isPresent()) {
            CrhArchiveCodec.readHeader(blobFile.get());
            Files.copy(blobFile.get(), target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        }
        byte[] raw = assetStore.get(media.archiveHash())
                .orElseThrow(() -> new IOException("Missing .crh archive bytes in store: " + media.archiveHash()));
        // Verify integrity before writing out to disk
        CrhArchiveCodec.decode(raw);
        Files.write(target, raw);
        return target;
    }

    /**
     * Imports a {@code .crh} file from {@code hexie_blueprints/} into {@code ContentAssetStore}
     * and writes its lightweight {@link StorageMediaRef} onto the given target media kind.
     * Validates Floppy ({@code CARRIAGE} only) vs Magneto-Optical Disc (accepts both {@code CONSIST} and {@code CARRIAGE}).
     */
    public StorageMediaRef importFromFile(String fileName, StorageMediaRef.MediaKind targetMedia,
                                          ContentAssetStore assetStore) throws IOException {
        Objects.requireNonNull(targetMedia, "targetMedia");
        Objects.requireNonNull(assetStore, "assetStore");
        Path source = resolveSafeFile(fileName);
        if (!Files.isRegularFile(source)) {
            throw new IOException("Blueprint file does not exist: " + source.getFileName());
        }
        return importFromPath(source, null, targetMedia, assetStore);
    }

    /**
     * Streams a {@code .crh} file from disk into {@code ContentAssetStore} and produces a
     * lightweight {@link StorageMediaRef} without loading the full archive bytes into RAM.
     */
    public static StorageMediaRef importFromPath(Path source, AssetHash expectedHash,
                                                 StorageMediaRef.MediaKind targetMedia,
                                                 ContentAssetStore assetStore) throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(targetMedia, "targetMedia");
        Objects.requireNonNull(assetStore, "assetStore");
        CrhArchive archive = CrhArchiveCodec.decode(source);

        if (targetMedia == StorageMediaRef.MediaKind.FLOPPY && archive.kind() != CrhArchive.Kind.CARRIAGE) {
            throw new IOException("Cannot import a multi-carriage CONSIST pack onto a Harmony Floppy; use Harmony Magneto-Optical Disc");
        }

        // Import and retain all embedded assets so GC never evicts live references after the 5-minute grace period
        for (var e : archive.embeddedAssets().entrySet()) {
            assetStore.putVerified(e.getValue().kind(), e.getKey(), e.getValue().bytes());
            assetStore.retain(e.getKey());
        }
        AssetHash archiveHash = assetStore.putFromFile(AssetKind.CRH_ARCHIVE, expectedHash, source);
        assetStore.retain(archiveHash);
        return StorageMediaRef.fromArchive(targetMedia, archiveHash, archive);
    }

    /** Copy-on-write only for an explicit metadata edit. The old archive can belong to other stacks. */
    public static StorageMediaRef editCredits(StorageMediaRef ref, String title, String author,
                                              ContentAssetStore store) throws IOException {
        if (ref.title().equals(title) && ref.author().equals(author)) return ref;
        if (ref.isEmpty()) return StorageMediaRef.draft(ref.mediaKind(), title, author);
        Optional<Path> file = store.blobFilePath(ref.archiveHash());
        if (file.isPresent()) {
            Path sourceFile = file.get();
            if (!AssetHash.ofFile(sourceFile).equals(ref.archiveHash())) throw new IOException("Archive hash mismatch");
            Path temporary = Files.createTempFile("hexie-credits-", CrhArchiveCodec.FILE_EXTENSION);
            try {
                CrhArchive updated = CrhArchiveCodec.copyWithCredits(sourceFile, temporary, title, author);
                if (ref.mediaKind() == StorageMediaRef.MediaKind.FLOPPY && updated.kind() != CrhArchive.Kind.CARRIAGE) {
                    throw new IOException("A floppy cannot contain a consist");
                }
                AssetHash hash = store.putFromFile(AssetKind.CRH_ARCHIVE, null, temporary);
                return StorageMediaRef.fromArchive(ref.mediaKind(), hash, updated);
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
        CrhArchive source = readInMemory(ref, store);
        if (source.title().equals(title) && source.author().equals(author)) {
            return StorageMediaRef.fromArchive(ref.mediaKind(), ref.archiveHash(), source);
        }
        CrhArchive updated = new CrhArchive(source.kind(), title, author, source.createdAtMs(),
                source.modVersion(), source.carriages(), source.couplings(), source.embeddedAssets());
        byte[] bytes = CrhArchiveCodec.encode(updated);
        CrhArchiveCodec.decode(bytes);
        AssetHash hash = store.put(AssetKind.CRH_ARCHIVE, bytes);
        return StorageMediaRef.fromArchive(ref.mediaKind(), hash, updated);
    }

    /** Read the existing credit before editing legacy items whose summaries didn't include it. */
    public static StorageMediaRef refreshCredits(StorageMediaRef ref, ContentAssetStore store) throws IOException {
        if (ref.isEmpty() || !ref.author().isEmpty()) return ref;
        Optional<Path> file = store.blobFilePath(ref.archiveHash());
        if (file.isPresent()) {
            var header = CrhArchiveCodec.readHeader(file.get());
            return new StorageMediaRef(ref.mediaKind(), ref.archiveHash(), header.title(), header.author(),
                    ref.carriageCount(), ref.blockCount(), ref.totalLengthMeters(), ref.floorHeight());
        }
        return StorageMediaRef.fromArchive(ref.mediaKind(), ref.archiveHash(), readInMemory(ref, store));
    }

    private static CrhArchive readInMemory(StorageMediaRef ref, ContentAssetStore store) throws IOException {
        return CrhArchiveCodec.decode(store.get(ref.archiveHash()).orElseThrow(
                () -> new IOException("Missing .crh archive: " + ref.archiveHash())));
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
