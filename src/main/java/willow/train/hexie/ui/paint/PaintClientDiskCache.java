package willow.train.hexie.ui.paint;

import java.io.IOException;
import net.neoforged.fml.loading.FMLPaths;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.util.general.ContentAddressedBlobStore;

/** Persistent add-only cache. The PNG file is authoritative, never a stale index.json entry. */
final class PaintClientDiskCache {
    private ContentAddressedBlobStore store;
    synchronized void ensureLoaded() {
        if (store == null) store = new ContentAddressedBlobStore(
                FMLPaths.GAMEDIR.get().resolve("hexie_cache/paints/blobs"), PaintLimits.MAX_PNG_BYTES,
                bytes -> PaintImageCodec.decodeAndValidate(bytes) != null);
    }
    boolean hasHash(String hash) { ensureLoaded(); return store.getVerified(hash) != null; }
    byte[] get(String hash) { ensureLoaded(); return store.get(hash); }
    boolean put(String hash, byte[] bytes) {
        ensureLoaded();
        try { return store.put(hash, bytes) != null; }
        catch (IOException e) {
            HexieConstants.LOGGER.warn("Failed to persist client paint image {}", hash, e);
            return false;
        }
    }
}
