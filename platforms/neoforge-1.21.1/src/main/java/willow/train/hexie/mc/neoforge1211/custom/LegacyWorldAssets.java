package willow.train.hexie.mc.neoforge1211.custom;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import org.slf4j.Logger;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy;

/** Imports the old world's content-addressed files, including assets in unloaded chunks and presets. */
public final class LegacyWorldAssets {
    private static final Logger LOGGER = LogUtils.getLogger();

    public record Result(int imported, int failed, int missingPaints) {
        public boolean complete() { return failed == 0 && missingPaints == 0; }
    }

    private final CustomAssetLifecyclePolicy assets;
    private int imported;
    private int failed;

    private LegacyWorldAssets(CustomAssetLifecyclePolicy assets) {
        this.assets = assets;
    }

    static Result importAll(Path data, CustomAssetLifecyclePolicy assets) {
        var pass = new LegacyWorldAssets(assets);
        pass.scan(data.resolve("hexie_paints"), AssetKind.PAINT_PNG);
        pass.scan(data.resolve("hexie_stickers"), AssetKind.STICKER_PNG);
        // Old workbench .bin files contain either HXMB or PNG. The store detects the kind.
        pass.scan(data.resolve("hexie_workbench_assets"), AssetKind.WORKBENCH_MESH);
        int missing = assets.missingRegisteredPaints(assets.activePaintHashes()).size();
        if (pass.imported > 0 || pass.failed > 0 || missing > 0) {
            LOGGER.info("[HeXie] Imported {} legacy world assets, {} import errors, {} registered paint PNGs still missing",
                    pass.imported, pass.failed, missing);
        }
        return new Result(pass.imported, pass.failed, missing);
    }

    private void scan(Path directory, AssetKind kind) {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try (var paths = Files.walk(directory, 3)) {
            paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .forEach(path -> importFile(path, kind));
        } catch (IOException | UncheckedIOException ex) {
            failed++;
            LOGGER.warn("[HeXie] Could not scan legacy asset directory {}", directory, ex);
        }
    }

    private void importFile(Path path, AssetKind kind) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String hash = dot < 0 ? name : name.substring(0, dot);
        if (!AssetHash.isValidHex(hash)) return;
        if (kind == AssetKind.WORKBENCH_MESH) {
            if (dot >= 0 && !name.endsWith(".bin") && !name.endsWith(".hxmb") && !name.endsWith(".png")) return;
        } else if (!name.endsWith(".png")) return;

        try {
            // A shared hash may already exist in another store. Check the actual target kind.
            boolean present = switch (kind) {
                case PAINT_PNG -> assets.hasVerifiedPaintPng(hash);
                case STICKER_PNG -> assets.hasVerifiedStickerPng(hash);
                default -> assets.hasAsset(hash);
            };
            if (present) return;
            if (Files.size(path) > kind.maxBytes()) throw new IOException("Asset exceeds size limit");
            byte[] bytes = Files.readAllBytes(path);
            boolean saved = kind == AssetKind.WORKBENCH_MESH
                    ? assets.saveWorkbenchAsset(hash, bytes).isPresent()
                    : assets.putAsset(kind, hash, bytes).isPresent();
            if (!saved) throw new IOException("Content validation or storage failed");
            imported++;
        } catch (IOException | UncheckedIOException | IllegalArgumentException ex) {
            failed++;
            LOGGER.warn("[HeXie] Could not import legacy asset {}: {}", path, ex.getMessage());
        }
    }
}
