package willow.train.hexie.mc.neoforge1211.consist;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.consist.sync.PersistentCarriageBlockCodec;
import willow.train.hexie.consist.sync.PersistentCarriageBlockCodec.Record;

/**
 * Strictly <strong>append-only</strong> persistent client carriage block store backed by
 * {@code .minecraft/hexie_cache/carriages/<uuid>.hxcar} (binary v2 via {@link PersistentCarriageBlockCodec}).
 *
 * <ul>
 *   <li>Stores strictly static carriage block cells &amp; initial attachments (NEVER motion/pose/speed);</li>
 *   <li><strong>NO overwriting</strong>: existing cached v2 vehicles are NEVER overwritten in memory or on disk
 *       (disk writes use {@link StandardOpenOption#CREATE_NEW} and non-overwriting atomic moves);</li>
 *   <li><strong>Self-healing</strong>: legacy v1 SNBT or truncated/corrupt {@code .hxcar} files fail v2 header
 *       validation and are deleted once so fresh v2 snapshots append cleanly;</li>
 *   <li><strong>NEVER proactively evicted or deleted</strong> on chunk unload, leaving area, or server logout.</li>
 * </ul>
 */
public final class PersistentCarriageBlockStore {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-PersistentCarriageStore");
    private static final Map<UUID, Record> PERSISTENT_RECORDS = new ConcurrentHashMap<>();
    private static final Set<UUID> KNOWN_DISK_MISSES = ConcurrentHashMap.newKeySet();
    private static final ExecutorService IO_WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HeXie-PersistentCarriageCache-IO");
        t.setDaemon(true);
        return t;
    });

    private static volatile Path overrideCacheDir;

    private PersistentCarriageBlockStore() {}

    public static void setCacheDirOverride(Path dir) {
        overrideCacheDir = dir;
    }

    private static Path resolveCarriagesDir() {
        if (overrideCacheDir != null) return overrideCacheDir.resolve("carriages");
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.gameDirectory != null) {
                return mc.gameDirectory.toPath().resolve("hexie_cache").resolve("carriages");
            }
        } catch (RuntimeException | LinkageError ex) {
            LOGGER.debug("Minecraft gameDirectory unavailable; skipping default persistent carriage cache dir", ex);
        }
        return null;
    }

    private static Path diskPathFor(UUID carriageId) {
        Path root = resolveCarriagesDir();
        if (root == null || carriageId == null) return null;
        return root.resolve(carriageId + ".hxcar");
    }

    /** Loads a persisted carriage block record from memory or local disk without ever evicting entries. */
    public static Optional<Record> load(UUID carriageId) {
        if (carriageId == null) return Optional.empty();
        Record cached = PERSISTENT_RECORDS.get(carriageId);
        if (cached != null) return Optional.of(cached);
        if (KNOWN_DISK_MISSES.contains(carriageId)) return Optional.empty();

        Path path = diskPathFor(carriageId);
        if (path == null || !Files.isRegularFile(path)) {
            KNOWN_DISK_MISSES.add(carriageId);
            return Optional.empty();
        }
        try {
            byte[] bytes = Files.readAllBytes(path);
            Optional<Record> decoded = PersistentCarriageBlockCodec.decode(bytes);
            if (decoded.isPresent() && carriageId.equals(decoded.get().carriageId())) {
                PERSISTENT_RECORDS.putIfAbsent(carriageId, decoded.get());
                return Optional.of(PERSISTENT_RECORDS.get(carriageId));
            }
            // Legacy v1 SNBT or corrupt/truncated .hxcar file -> delete once so it self-heals on next append
            OptionalInt version = PersistentCarriageBlockCodec.peekFormatVersion(bytes);
            LOGGER.info("Quarantining incompatible/corrupt carriage cache {} (detected v2 header={})",
                    path.getFileName(), version.isPresent() ? version.getAsInt() : "legacy/invalid");
            try {
                Files.deleteIfExists(path);
            } catch (IOException deleteEx) {
                LOGGER.warn("Failed to remove incompatible carriage cache {}", path, deleteEx);
            }
            KNOWN_DISK_MISSES.add(carriageId);
        } catch (IOException ex) {
            LOGGER.warn("Failed to read carriage cache {}", path, ex);
        }
        return Optional.empty();
    }

    /**
     * Appends a brand-new carriage's static block cells to the persistent store (memory + disk).
     * If {@code carriageId} is already cached, does NOTHING — strictly append-only, ZERO overwrite.
     */
    public static boolean appendNewCarriage(UUID carriageId, long contentRevision,
                                            Map<Cell, BlockStateData> cells,
                                            Optional<CarriageAttachmentsMsg> initialAttachments) {
        if (carriageId == null || cells == null) return false;
        Record record = new Record(carriageId, contentRevision, cells, initialAttachments);
        if (PERSISTENT_RECORDS.putIfAbsent(carriageId, record) != null) {
            return false; // Already cached -> NEVER overwrite!
        }
        KNOWN_DISK_MISSES.remove(carriageId);
        scheduleCreateNewDiskWrite(record);
        return true;
    }

    /**
     * Retained for binary compatibility with {@link NeoForgeConsistClientBridge}.
     * Strictly append-only: persisted v2 {@code .hxcar} records are NEVER mutated in memory or
     * overwritten on disk (live session attachments are tracked separately in memory).
     */
    public static boolean sealInitialAttachmentsIfMissing(UUID carriageId, CarriageAttachmentsMsg initialAttachments) {
        return false;
    }

    private static void scheduleCreateNewDiskWrite(Record record) {
        Path target = diskPathFor(record.carriageId());
        if (target == null) return;
        IO_WRITER.execute(() -> writeAppendOnly(target, record));
    }

    private static void writeAppendOnly(Path target, Record record) {
        if (Files.exists(target)) {
            if (!isLegacyOrCorruptFile(target)) {
                return;
            }
            try {
                Files.deleteIfExists(target);
            } catch (IOException deleteEx) {
                LOGGER.warn("Failed to delete legacy/corrupt carriage cache {} before append", target, deleteEx);
                return;
            }
        }
        Path tmp = null;
        try {
            Files.createDirectories(target.getParent());
            byte[] bytes = PersistentCarriageBlockCodec.encode(record);
            tmp = target.resolveSibling(target.getFileName().toString()
                    + "." + Long.toUnsignedString(Thread.currentThread().threadId(), 36)
                    + "." + Long.toUnsignedString(System.nanoTime(), 36) + ".tmp");
            Files.write(tmp, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            // Strictly append-only: move into place ONLY if target does not yet exist!
            if (Files.exists(target)) {
                return;
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target);
            }
            tmp = null;
        } catch (FileAlreadyExistsException ex) {
            LOGGER.debug("Carriage cache {} already exists; skipping append", target.getFileName());
        } catch (IOException ex) {
            LOGGER.warn("Failed to persist carriage cache {}", target, ex);
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException deleteEx) {
                    LOGGER.warn("Failed to clean up temporary carriage cache {}", tmp, deleteEx);
                }
            }
        }
    }

    private static boolean isLegacyOrCorruptFile(Path path) {
        try {
            byte[] header = new byte[8];
            try (var in = Files.newInputStream(path)) {
                int read = in.readNBytes(header, 0, header.length);
                if (read < header.length) {
                    return true;
                }
            }
            OptionalInt version = PersistentCarriageBlockCodec.peekFormatVersion(header);
            return version.isEmpty() || version.getAsInt() != PersistentCarriageBlockCodec.FORMAT_VERSION;
        } catch (IOException ex) {
            LOGGER.warn("Failed to inspect carriage cache header {}", path, ex);
            return false;
        }
    }
}
