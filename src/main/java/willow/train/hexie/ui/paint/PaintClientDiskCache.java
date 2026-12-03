package willow.train.hexie.ui.paint;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.PaintLimits;

/**
 * Client-side persistent disk cache for Free Paint blobs under {@code <gameDir>/hexie_cache/paints/}.
 * - Loads a lightweight {@code index.json} hash list ONCE at startup into an in-memory Set.
 * - Zero per-tick disk scans or hash recomputations.
 * - Content-addressed immutable PNG files survive restarts and server switches.
 */
final class PaintClientDiskCache {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type STRING_SET_TYPE = new TypeToken<Set<String>>() {}.getType();

    private final Set<String> indexedHashes = ConcurrentHashMap.newKeySet();
    private final Map<String, byte[]> memCache = new ConcurrentHashMap<>();
    private volatile boolean initialized = false;

    void ensureLoaded() {
        if (initialized) return;
        synchronized (this) {
            if (initialized) return;
            loadIndexOnce();
            initialized = true;
        }
    }

    private Path rootDir() {
        Minecraft mc = Minecraft.getInstance();
        Path base = mc != null ? mc.gameDirectory.toPath() : Path.of(".");
        return base.resolve("hexie_cache").resolve("paints");
    }

    private Path blobsDir() {
        return rootDir().resolve("blobs");
    }

    private Path indexPath() {
        return rootDir().resolve("index.json");
    }

    private Path blobPath(String hash) {
        return blobsDir().resolve(hash + ".png");
    }

    private void loadIndexOnce() {
        Path idx = indexPath();
        if (Files.isRegularFile(idx)) {
            try {
                String json = Files.readString(idx);
                Set<String> loaded = GSON.fromJson(json, STRING_SET_TYPE);
                if (loaded != null) {
                    for (String h : loaded) {
                        if (PaintLimits.isValidHash(h)) {
                            indexedHashes.add(h);
                        }
                    }
                    return;
                }
            } catch (Throwable t) {
                HexieConstants.LOGGER.warn("Failed to read paint cache index, rebuilding once", t);
            }
        }
        // First run or missing index: scan blobs dir ONCE and build index.json
        Path dir = blobsDir();
        if (Files.isDirectory(dir)) {
            try (var stream = Files.list(dir)) {
                stream.forEach(p -> {
                    String name = p.getFileName().toString();
                    if (name.endsWith(".png")) {
                        String hash = name.substring(0, name.length() - 4);
                        if (PaintLimits.isValidHash(hash)) {
                            indexedHashes.add(hash);
                        }
                    }
                });
                persistIndexAsync();
            } catch (IOException ignored) {}
        }
    }

    private void persistIndexAsync() {
        Set<String> snapshot = new HashSet<>(indexedHashes);
        Path idx = indexPath();
        Thread t = new Thread(() -> {
            try {
                Files.createDirectories(idx.getParent());
                Files.writeString(idx, GSON.toJson(snapshot));
            } catch (IOException ignored) {}
        }, "HeXie-PaintCacheIndex");
        t.setDaemon(true);
        t.start();
    }

    boolean hasHash(String hash) {
        ensureLoaded();
        if (!PaintLimits.isValidHash(hash)) return false;
        return memCache.containsKey(hash) || indexedHashes.contains(hash);
    }

    Set<String> knownHashesSnapshot() {
        ensureLoaded();
        return Collections.unmodifiableSet(new HashSet<>(indexedHashes));
    }

    byte[] get(String hash) {
        ensureLoaded();
        if (!PaintLimits.isValidHash(hash)) return null;
        byte[] mem = memCache.get(hash);
        if (mem != null) return mem;
        if (!indexedHashes.contains(hash)) return null;
        Path path = blobPath(hash);
        if (!Files.isRegularFile(path)) {
            indexedHashes.remove(hash);
            return null;
        }
        try {
            byte[] bytes = Files.readAllBytes(path);
            if (bytes.length > 0 && bytes.length <= PaintLimits.MAX_PNG_BYTES) {
                memCache.put(hash, bytes);
                return bytes;
            }
        } catch (IOException ignored) {}
        return null;
    }

    boolean put(String expectedHash, byte[] pngBytes) {
        ensureLoaded();
        if (pngBytes == null || pngBytes.length == 0 || pngBytes.length > PaintLimits.MAX_PNG_BYTES) {
            return false;
        }
        PaintImageCodec.DecodedPaint decoded = PaintImageCodec.decodeAndValidate(pngBytes);
        if (decoded == null) return false;
        String hash = decoded.sha256();
        if (expectedHash != null && !expectedHash.isEmpty() && !expectedHash.equals(hash)) {
            return false;
        }
        byte[] copy = pngBytes.clone();
        memCache.put(hash, copy);
        boolean addedToIndex = indexedHashes.add(hash);
        Path path = blobPath(hash);
        if (!Files.isRegularFile(path)) {
            try {
                Files.createDirectories(path.getParent());
                Files.write(path, copy);
            } catch (IOException e) {
                HexieConstants.LOGGER.warn("Failed to write client paint cache blob {}", hash, e);
            }
        }
        if (addedToIndex) {
            persistIndexAsync();
        }
        return true;
    }

    void evict(String hash) {
        ensureLoaded();
        if (!PaintLimits.isValidHash(hash)) return;
        memCache.remove(hash);
        boolean removed = indexedHashes.remove(hash);
        try {
            Files.deleteIfExists(blobPath(hash));
        } catch (IOException ignored) {}
        if (removed) {
            persistIndexAsync();
        }
    }
}
