package willow.train.hexie.world.paint;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.PaintLimits;

/**
 * Server-side content-addressed PNG blob store under {@code <world>/data/hexie_paints/blobs/<sha256>.png}.
 * Keeps an in-memory byte cache for zero-disk-hit serving during sync events.
 */
public final class PaintImageServerStore {
    private static final LevelResource ROOT_RESOURCE = new LevelResource("data/hexie_paints/blobs");
    private static final Map<String, byte[]> MEM_CACHE = new ConcurrentHashMap<>();

    private PaintImageServerStore() {}

    public static Path blobsDir(MinecraftServer server) {
        return server.getWorldPath(ROOT_RESOURCE);
    }

    public static Path blobPath(MinecraftServer server, String hash) {
        return blobsDir(server).resolve(hash + ".png");
    }

    /**
     * Validates and writes a PNG blob to disk if not already stored.
     * Returns the verified SHA-256 hash, or null if the image fails validation.
     */
    public static String saveValidated(MinecraftServer server, byte[] pngBytes) {
        if (server == null) return null;
        PaintImageCodec.DecodedPaint decoded = PaintImageCodec.decodeAndValidate(pngBytes);
        if (decoded == null) return null;
        String hash = decoded.sha256();
        if (MEM_CACHE.containsKey(hash)) {
            return hash;
        }
        Path path = blobPath(server, hash);
        try {
            if (!Files.isRegularFile(path)) {
                Files.createDirectories(path.getParent());
                Files.write(path, pngBytes);
            }
            MEM_CACHE.put(hash, pngBytes.clone());
            return hash;
        } catch (IOException e) {
            HexieConstants.LOGGER.error("Failed to persist free paint blob {}", hash, e);
            return null;
        }
    }

    public static byte[] load(MinecraftServer server, String hash) {
        if (server == null || !PaintLimits.isValidHash(hash)) return null;
        byte[] cached = MEM_CACHE.get(hash);
        if (cached != null) return cached;
        Path path = blobPath(server, hash);
        if (!Files.isRegularFile(path)) return null;
        try {
            byte[] bytes = Files.readAllBytes(path);
            if (bytes.length > PaintLimits.MAX_PNG_BYTES) return null;
            MEM_CACHE.put(hash, bytes);
            return bytes;
        } catch (IOException e) {
            HexieConstants.LOGGER.error("Failed to read free paint blob {}", hash, e);
            return null;
        }
    }

    public static boolean exists(MinecraftServer server, String hash) {
        if (server == null || !PaintLimits.isValidHash(hash)) return false;
        if (MEM_CACHE.containsKey(hash)) return true;
        return Files.isRegularFile(blobPath(server, hash));
    }

    public static void delete(MinecraftServer server, String hash) {
        if (server == null || !PaintLimits.isValidHash(hash)) return;
        MEM_CACHE.remove(hash);
        try {
            Files.deleteIfExists(blobPath(server, hash));
        } catch (IOException e) {
            HexieConstants.LOGGER.warn("Failed to delete evicted free paint blob {}", hash, e);
        }
    }

    public static void clearCache() {
        MEM_CACHE.clear();
    }
}
