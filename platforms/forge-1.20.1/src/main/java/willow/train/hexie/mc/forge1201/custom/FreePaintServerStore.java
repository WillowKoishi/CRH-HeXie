package willow.train.hexie.mc.forge1201.custom;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.custom.paint.PaintImageCodec;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.mc.forge1201.world.ForgeHexieServerState;

/**
 * World-scoped server store helper for FreePaint PNGs, FreeSticker decals, and ModelWorkbench blobs,
 * backed directly by Z0 {@link ContentAssetStore} with ref-counting and SHA-256 verification.
 */
public final class FreePaintServerStore {
    private FreePaintServerStore() {}

    public static void retainHashes(Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) return;
        ContentAssetStore store = ForgeHexieServerState.assetStore();
        for (String hex : hashes) {
            if (!PaintLimits.isValidHash(hex)) continue;
            AssetHash h = new AssetHash(hex);
            if (store.exists(h)) store.retain(h);
        }
    }

    public static void releaseHashes(Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) return;
        ContentAssetStore store = ForgeHexieServerState.assetStore();
        for (String hex : hashes) {
            if (!PaintLimits.isValidHash(hex)) continue;
            store.release(new AssetHash(hex));
        }
    }

    public static void onHashesApplied(Set<String> prev, Set<String> next) {
        if (prev != null) {
            for (String h : prev) {
                if (next == null || !next.contains(h)) releaseHashes(Set.of(h));
            }
        }
        if (next != null) {
            for (String h : next) {
                if (prev == null || !prev.contains(h)) retainHashes(Set.of(h));
            }
        }
    }

    public static Optional<String> putAsset(AssetKind kind, byte[] bytes) {
        if (kind == null || bytes == null || bytes.length == 0 || bytes.length > kind.maxBytes()) {
            return Optional.empty();
        }
        if (kind == AssetKind.PAINT_PNG && PaintImageCodec.decodeAndValidate(bytes) == null) {
            return Optional.empty();
        }
        try {
            AssetHash hash = ForgeHexieServerState.assetStore().put(kind, bytes);
            return Optional.of(hash.hex());
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public static Optional<byte[]> getAsset(String hex) {
        if (!PaintLimits.isValidHash(hex)) return Optional.empty();
        try {
            return ForgeHexieServerState.assetStore().get(new AssetHash(hex));
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
