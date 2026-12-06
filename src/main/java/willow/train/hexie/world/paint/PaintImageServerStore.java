package willow.train.hexie.world.paint;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.util.general.ContentAddressedBlobStore;

/** Verified, world-scoped, add-only PNG storage. Files are managed by the server owner. */
public final class PaintImageServerStore {
    private static final LevelResource ROOT_RESOURCE = new LevelResource("data/hexie_paints/blobs");
    private static final Map<Path, ContentAddressedBlobStore> STORES = new ConcurrentHashMap<>();
    private PaintImageServerStore() {}

    public static Path blobsDir(MinecraftServer server) { return server.getWorldPath(ROOT_RESOURCE); }
    public static Path blobPath(MinecraftServer server, String hash) { return blobsDir(server).resolve(hash + ".png"); }
    private static ContentAddressedBlobStore store(MinecraftServer server) {
        return STORES.computeIfAbsent(blobsDir(server).toAbsolutePath().normalize(),
                path -> new ContentAddressedBlobStore(path, PaintLimits.MAX_PNG_BYTES,
                        bytes -> PaintImageCodec.decodeAndValidate(bytes) != null));
    }
    public static String saveValidated(MinecraftServer server, byte[] pngBytes) {
        if (server == null) return null;
        try { return store(server).put(null, pngBytes); }
        catch (IOException e) {
            HexieConstants.LOGGER.error("Failed to persist free paint image", e);
            return null;
        }
    }
    public static byte[] load(MinecraftServer server, String hash) {
        return server == null ? null : store(server).getVerified(hash);
    }
    public static boolean exists(MinecraftServer server, String hash) { return load(server, hash) != null; }
    public static void clearCache() { STORES.clear(); }
}
