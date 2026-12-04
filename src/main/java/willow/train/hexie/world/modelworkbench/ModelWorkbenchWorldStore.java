package willow.train.hexie.world.modelworkbench;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import willow.train.hexie.bridge.modelworkbench.ModelWorkbenchBridge;
import willow.train.hexie.core.modelworkbench.WorkbenchMeshData;

/**
 * Server-side content-addressed binary store for imported Model Workbench meshes (.hxmb) and textures (.png).
 * Persists blobs under {@code <world>/data/hexie_workbench_assets/<sha256>.bin} with an in-memory LRU cache.
 */
public final class ModelWorkbenchWorldStore implements ModelWorkbenchBridge {
    private static final Pattern HEX64 = Pattern.compile("^[0-9a-f]{64}$");
    private static final int MAX_CACHE_ENTRIES = 256;

    private final Map<String, byte[]> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });

    private static Path assetDir(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("hexie_workbench_assets");
    }

    private static boolean validHash(String hash) {
        return hash != null && HEX64.matcher(hash).matches();
    }

    @Override
    public byte[] getAsset(MinecraftServer server, String hash) {
        if (server == null || !validHash(hash)) return null;
        byte[] hit = cache.get(hash);
        if (hit != null) return hit;
        Path file = assetDir(server).resolve(hash + ".bin");
        if (!Files.isRegularFile(file)) return null;
        try {
            byte[] data = Files.readAllBytes(file);
            if (data.length > 0 && data.length <= WorkbenchMeshData.MAX_BLOB_BYTES) {
                cache.put(hash, data);
                return data;
            }
        } catch (Exception ignored) {}
        return null;
    }

    @Override
    public boolean hasAsset(MinecraftServer server, String hash) {
        if (server == null || !validHash(hash)) return false;
        if (cache.containsKey(hash)) return true;
        return Files.isRegularFile(assetDir(server).resolve(hash + ".bin"));
    }

    @Override
    public String putAsset(MinecraftServer server, byte[] bytes) {
        if (server == null || bytes == null || bytes.length == 0 || bytes.length > WorkbenchMeshData.MAX_BLOB_BYTES) {
            return "";
        }
        String hash = WorkbenchMeshData.sha256Hex(bytes);
        putAsset(server, hash, bytes);
        return hash;
    }

    @Override
    public void putAsset(MinecraftServer server, String expectedHash, byte[] bytes) {
        if (server == null || bytes == null || bytes.length == 0 || bytes.length > WorkbenchMeshData.MAX_BLOB_BYTES) {
            return;
        }
        String actual = WorkbenchMeshData.sha256Hex(bytes);
        if (expectedHash != null && !expectedHash.isEmpty() && !actual.equals(expectedHash)) {
            return;
        }
        cache.put(actual, bytes);
        try {
            Path dir = assetDir(server);
            Files.createDirectories(dir);
            Path target = dir.resolve(actual + ".bin");
            if (!Files.exists(target)) {
                Files.write(target, bytes);
            }
        } catch (Exception ignored) {}
    }
}
