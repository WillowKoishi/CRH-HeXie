package willow.train.hexie.world.sticker;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.loading.FMLPaths;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.sticker.StickerImageValidation;
import willow.train.hexie.core.util.general.ContentAddressedBlobStore;

/** Add-only verified PNG stores, scoped to the world on servers and the game directory on clients. */
public final class StickerImageStore {
    public static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;
    private static final Map<Path, ContentAddressedBlobStore> SERVER_STORES = new ConcurrentHashMap<>();
    private static ContentAddressedBlobStore clientStore;
    private StickerImageStore() {}
    public static String sha256Hex(byte[] bytes) { return ContentAddressedBlobStore.sha256(bytes); }
    public static boolean validHash(String hash) { return ContentAddressedBlobStore.validHash(hash); }
    private static ContentAddressedBlobStore serverStore(ServerLevel level) {
        Path path = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data/hexie_stickers")
                .toAbsolutePath().normalize();
        return SERVER_STORES.computeIfAbsent(path,
                dir -> new ContentAddressedBlobStore(dir, MAX_IMAGE_BYTES, StickerImageValidation::isValid));
    }
    private static synchronized ContentAddressedBlobStore clientStore() {
        if (clientStore == null) clientStore = new ContentAddressedBlobStore(
                FMLPaths.GAMEDIR.get().resolve("hexie_cache/stickers/blobs"), MAX_IMAGE_BYTES, StickerImageValidation::isValid);
        return clientStore;
    }
    public static boolean hasServer(ServerLevel level, String hash) { return serverStore(level).getVerified(hash) != null; }
    public static Optional<byte[]> loadServer(ServerLevel level, String hash) { return Optional.ofNullable(serverStore(level).getVerified(hash)); }
    public static String saveServer(ServerLevel level, byte[] bytes) {
        try { return serverStore(level).put(null, bytes); }
        catch (IOException e) { HexieConstants.LOGGER.error("Failed to persist sticker image", e); return null; }
    }
    public static Optional<byte[]> getClient(String hash) { return Optional.ofNullable(clientStore().get(hash)); }
    public static void putClient(String hash, byte[] bytes) {
        if (!validHash(hash)) return;
        try { clientStore().put(hash, bytes); }
        catch (IOException e) { HexieConstants.LOGGER.warn("Failed to persist client sticker image {}", hash, e); }
    }
    public static void clearClientCache() { if (clientStore != null) clientStore.clearMemory(); }
    public static void clearServerCache() { SERVER_STORES.clear(); }
}
