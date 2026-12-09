package willow.train.hexie.compat.createmigrate;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintServerStore;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/**
 * Idempotently imports legacy {@code <= 1.1.3} world asset directories into HeXie's
 * content-addressed {@code <world>/hexie_assets/} store without deleting the original files.
 *
 * <ul>
 *   <li>{@code data/hexie_paints/blobs/*.png} &rarr; {@link FreePaintServerStore#savePaintBlob}</li>
 *   <li>{@code data/hexie_stickers/*.png} &rarr; {@link FreePaintServerStore#saveStickerPng}</li>
 *   <li>{@code data/hexie_workbench_assets/*} &rarr; {@link FreePaintServerStore#saveWorkbenchAsset}</li>
 *   <li>{@code data/hexie_crh_archives/*} &rarr; {@link ContentAssetStore#put} ({@link AssetKind#CRH_ARCHIVE})</li>
 * </ul>
 */
public final class LegacyAssetMigrator {
    private static final Logger LOGGER = LogUtils.getLogger();

    public record Report(int paints, int stickers, int workbench, int archives) {
        public int total() {
            return paints + stickers + workbench + archives;
        }
    }

    private LegacyAssetMigrator() {}

    public static Report migrateAll(MinecraftServer server) {
        if (server == null) {
            return new Report(0, 0, 0, 0);
        }
        Path dataDir = server.getWorldPath(LevelResource.ROOT).resolve("data");
        if (!Files.isDirectory(dataDir)) {
            return new Report(0, 0, 0, 0);
        }

        int paints = migratePaintBlobs(server, dataDir.resolve("hexie_paints").resolve("blobs"));
        paints += migratePaintBlobs(server, dataDir.resolve("hexie_paints"));
        int stickers = migrateStickers(dataDir.resolve("hexie_stickers"));
        int workbench = migrateWorkbenchAssets(dataDir.resolve("hexie_workbench_assets"));
        int archives = migrateArchives(dataDir.resolve("hexie_crh_archives"));

        Report report = new Report(paints, stickers, workbench, archives);
        if (report.total() > 0) {
            LOGGER.info("[HeXie Create Migrate] Imported legacy assets: {} paint(s), {} sticker(s), {} workbench blob(s), {} archive(s).",
                    paints, stickers, workbench, archives);
        }
        return report;
    }

    private static int migratePaintBlobs(MinecraftServer server, Path dir) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        int imported = 0;
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : files.toList()) {
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!name.endsWith(".png")) {
                    continue;
                }
                String expected = extractValidHashStem(name);
                if (expected != null && FreePaintServerStore.hasVerifiedPaintBlob(expected)) {
                    continue;
                }
                byte[] bytes = readSafe(file);
                if (bytes == null || bytes.length == 0) {
                    continue;
                }
                if (FreePaintServerStore.savePaintBlob(server, expected, bytes).isPresent()) {
                    imported++;
                } else if (expected != null && FreePaintServerStore.savePaintBlob(server, null, bytes).isPresent()) {
                    imported++;
                }
            }
        } catch (IOException ex) {
            LOGGER.warn("[HeXie Create Migrate] Failed scanning legacy paint directory {}", dir, ex);
        }
        return imported;
    }

    private static int migrateStickers(Path dir) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        int imported = 0;
        try (Stream<Path> files = Files.walk(dir, 2)) {
            for (Path file : files.toList()) {
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!name.endsWith(".png")) {
                    continue;
                }
                String expected = extractValidHashStem(name);
                if (expected != null && FreePaintServerStore.hasVerifiedStickerPng(expected)) {
                    continue;
                }
                byte[] bytes = readSafe(file);
                if (bytes == null || bytes.length == 0) {
                    continue;
                }
                if (FreePaintServerStore.saveStickerPng(expected, bytes).isPresent()) {
                    imported++;
                } else if (expected != null && FreePaintServerStore.saveStickerPng(null, bytes).isPresent()) {
                    imported++;
                }
            }
        } catch (IOException ex) {
            LOGGER.warn("[HeXie Create Migrate] Failed scanning legacy sticker directory {}", dir, ex);
        }
        return imported;
    }

    private static int migrateWorkbenchAssets(Path dir) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        int imported = 0;
        try (Stream<Path> files = Files.walk(dir, 3)) {
            for (Path file : files.toList()) {
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                String name = file.getFileName().toString();
                if (name.endsWith(".tmp") || name.endsWith(".bak")) {
                    continue;
                }
                String expected = extractValidHashStem(name);
                if (expected != null && FreePaintServerStore.hasAsset(expected)) {
                    continue;
                }
                byte[] bytes = readSafe(file);
                if (bytes == null || bytes.length == 0) {
                    continue;
                }
                if (FreePaintServerStore.saveWorkbenchAsset(expected, bytes).isPresent()) {
                    imported++;
                } else if (expected != null && FreePaintServerStore.saveWorkbenchAsset(null, bytes).isPresent()) {
                    imported++;
                }
            }
        } catch (IOException ex) {
            LOGGER.warn("[HeXie Create Migrate] Failed scanning legacy workbench asset directory {}", dir, ex);
        }
        return imported;
    }

    private static int migrateArchives(Path dir) {
        Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
        if (storeOpt.isEmpty() || !Files.isDirectory(dir)) {
            return 0;
        }
        ContentAssetStore store = storeOpt.get();
        int imported = 0;
        try (Stream<Path> files = Files.walk(dir, 2)) {
            for (Path file : files.toList()) {
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                String name = file.getFileName().toString();
                if (name.endsWith(".tmp") || name.endsWith(".bak")) {
                    continue;
                }
                String expected = extractValidHashStem(name);
                if (expected != null && store.has(new AssetHash(expected))) {
                    continue;
                }
                byte[] bytes = readSafe(file);
                if (bytes == null || bytes.length == 0) {
                    continue;
                }
                try {
                    store.put(AssetKind.CRH_ARCHIVE, bytes);
                    imported++;
                } catch (Exception ex) {
                    LOGGER.debug("[HeXie Create Migrate] Skipped legacy archive {}", file, ex);
                }
            }
        } catch (IOException ex) {
            LOGGER.warn("[HeXie Create Migrate] Failed scanning legacy archive directory {}", dir, ex);
        }
        return imported;
    }

    private static String extractValidHashStem(String fileName) {
        int dot = fileName.indexOf('.');
        String stem = (dot > 0 ? fileName.substring(0, dot) : fileName).toLowerCase(Locale.ROOT);
        return AssetHash.isValidHex(stem) ? stem : null;
    }

    private static byte[] readSafe(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException ex) {
            LOGGER.warn("[HeXie Create Migrate] Could not read legacy asset file {}", file, ex);
            return null;
        }
    }
}
