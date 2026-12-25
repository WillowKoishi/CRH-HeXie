package willow.train.hexie.builder.blueprint;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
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
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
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

    /** Write beside the destination so a failed or cancelled transfer leaves the old file intact. */
    public static final class PendingFile implements AutoCloseable {
        private final Path temporary;
        private final Path target;

        private PendingFile(Path directory, Path target) throws IOException {
            this.target = target;
            Files.createDirectories(directory);
            temporary = Files.createTempFile(directory, ".hexie-bp-", ".part");
        }

        public Path path() {
            return temporary;
        }

        /** The writer must be closed before publishing, including on Windows. */
        public Path publish(AssetHash expected) throws IOException {
            CrhArchiveCodec.readVerifiedHeader(temporary, expected);
            try {
                return Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                return Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }

        @Override
        public void close() throws IOException {
            Files.deleteIfExists(temporary);
        }
    }

    public PendingFile beginWrite(String requestedName) throws IOException {
        return new PendingFile(blueprintsDir, resolveSafeFile(requestedName));
    }

    /** Copy the original archive without re-encoding custom carriage data. */
    public Path exportToFile(StorageMediaRef media, String requestedFileName,
                             ContentAssetStore assetStore) throws IOException {
        Objects.requireNonNull(media, "media");
        Objects.requireNonNull(assetStore, "assetStore");
        if (media.isEmpty()) {
            throw new IllegalStateException("Cannot export empty storage media");
        }
        try (PendingFile file = beginWrite(requestedFileName)) {
            var source = assetStore.blobFilePath(media.archiveHash());
            if (source.isPresent()) {
                Files.copy(source.get(), file.path(), StandardCopyOption.REPLACE_EXISTING);
            } else {
                byte[] bytes = assetStore.get(media.archiveHash())
                        .orElseThrow(() -> new IOException("Missing .crh archive: " + media.archiveHash()));
                CrhArchiveCodec.decode(bytes);
                Files.write(file.path(), bytes);
            }
            return file.publish(media.archiveHash());
        }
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
        requireCompatible(archive, targetMedia);
        var hash = assetStore.putFromFile(AssetKind.CRH_ARCHIVE, expectedHash, source);
        return retainArchive(archive, hash, targetMedia, assetStore);
    }

    /** A cache hit and a fresh upload must validate the same media and retain the same assets. */
    public static StorageMediaRef importStored(AssetHash hash, StorageMediaRef.MediaKind targetMedia,
                                                ContentAssetStore store) throws IOException {
        Path file = store.blobFilePath(hash).orElse(null);
        CrhArchive archive;
        if (file != null) {
            archive = CrhArchiveCodec.decodeVerified(file, hash);
        } else {
            byte[] bytes = store.get(hash).orElseThrow(() -> new IOException("Missing .crh archive: " + hash));
            archive = CrhArchiveCodec.decode(bytes);
        }
        requireCompatible(archive, targetMedia);
        return retainArchive(archive, hash, targetMedia, store);
    }

    public static final class IncompatibleMediaException extends IOException {
        private static final long serialVersionUID = 1L;

        private IncompatibleMediaException() {
            super("Cannot import a multi-carriage CONSIST pack onto a Harmony Floppy. Use a Harmony Magneto-Optical Disc.");
        }
    }

    private static void requireCompatible(CrhArchive archive, StorageMediaRef.MediaKind media) throws IOException {
        if (media == StorageMediaRef.MediaKind.FLOPPY && archive.kind() != CrhArchive.Kind.CARRIAGE) {
            throw new IncompatibleMediaException();
        }
    }

    private static StorageMediaRef retainArchive(CrhArchive archive, AssetHash hash,
                                                 StorageMediaRef.MediaKind media, ContentAssetStore store) throws IOException {
        StorageMediaRef ref = StorageMediaRef.fromArchive(media, hash, archive);
        // Validate and store every blob first. retainAll validates the entire set before changing counts.
        for (var entry : archive.embeddedAssets().entrySet()) {
            store.putVerified(entry.getValue().kind(), entry.getKey(), entry.getValue().bytes());
        }
        var hashes = new ArrayList<>(archive.embeddedAssets().keySet());
        hashes.add(hash);
        store.retainAll(hashes);
        return ref;
    }

    /** Copy-on-write only for an explicit metadata edit. The old archive can belong to other stacks. */
    public static StorageMediaRef editCredits(StorageMediaRef ref, String title, String author,
                                              ContentAssetStore store) throws IOException {
        return editMetadata(ref, title, author, ref.trainName(), store);
    }

    public static StorageMediaRef editMetadata(StorageMediaRef ref, String title, String author,
                                               String trainName, ContentAssetStore store) throws IOException {
        if (ref.title().equals(title) && ref.author().equals(author) && ref.trainName().equals(trainName)) return ref;
        if (ref.isEmpty()) return StorageMediaRef.draft(ref.mediaKind(), title, author, trainName);
        Optional<Path> file = store.blobFilePath(ref.archiveHash());
        if (file.isPresent()) {
            Path sourceFile = file.get();
            Path temporary = Files.createTempFile("hexie-credits-", CrhArchiveCodec.FILE_EXTENSION);
            try {
                CrhArchive updated = CrhArchiveCodec.copyWithMetadata(sourceFile, temporary, title, author, trainName,
                        ref.archiveHash());
                requireCompatible(updated, ref.mediaKind());
                AssetHash hash = store.putFromFile(AssetKind.CRH_ARCHIVE, null, temporary);
                return StorageMediaRef.fromArchive(ref.mediaKind(), hash, updated);
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
        CrhArchive source = readInMemory(ref, store);
        if (source.title().equals(title) && source.author().equals(author) && source.trainName().equals(trainName)) {
            return StorageMediaRef.fromArchive(ref.mediaKind(), ref.archiveHash(), source);
        }
        CrhArchive updated = new CrhArchive(source.kind(), title, author, trainName, source.createdAtMs(),
                source.modVersion(), source.floorHeight(), source.carriages(), source.couplings(),
                source.embeddedAssets(), source.trainState());
        byte[] bytes = CrhArchiveCodec.encode(updated);
        CrhArchiveCodec.decode(bytes);
        AssetHash hash = store.put(AssetKind.CRH_ARCHIVE, bytes);
        return StorageMediaRef.fromArchive(ref.mediaKind(), hash, updated);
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
        if (trimmed.contains("..") || trimmed.contains(":") || trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains("\0")) {
            throw new IOException("Invalid path characters in blueprint file name: " + requestedName);
        }
        String withExt = trimmed.endsWith(CrhArchiveCodec.FILE_EXTENSION)
                ? trimmed : trimmed + CrhArchiveCodec.FILE_EXTENSION;
        try {
            Path resolved = blueprintsDir.resolve(withExt).normalize();
            if (!resolved.startsWith(blueprintsDir) || Files.isSymbolicLink(resolved)) {
                throw new IOException("Invalid blueprint file: " + requestedName);
            }
            return resolved;
        } catch (InvalidPathException ex) {
            throw new IOException("Invalid blueprint file name", ex);
        }
    }
}
