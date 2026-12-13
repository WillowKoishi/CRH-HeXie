package willow.train.hexie.compat.createmigrate;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.custom.CustomArchiveParticipant;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintServerStore;

/** Resolve only the content hashes of managed carriages. Never import the world's entire asset library. */
final class LegacyAssetMigrator {
    private final MinecraftServer server;
    private final Path data;
    private Map<String, Path> files;
    private final Set<String> unavailable = new HashSet<>();
    private int imported;

    LegacyAssetMigrator(MinecraftServer server) {
        this.server = server;
        this.data = server.getWorldPath(LevelResource.ROOT).resolve("data");
    }

    int imported() { return imported; }

    Set<String> prepare(CarriageBlockSpace space) {
        Set<String> hashes = new HashSet<>();
        for (var state : space.cells().values()) {
            for (AssetHash hash : state.referencedAssets()) hashes.add(hash.hex());
        }
        for (var att : space.allAttachments()) {
            for (AssetHash hash : att.referencedAssets()) hashes.add(hash.hex());
        }
        for (String hash : hashes) importReferenced(hash);
        // Model blobs must be available before their embedded texture references can be resolved.
        for (var state : space.cells().values()) {
            var model = state.payloadAs(ModelWorkbenchCellData.class).orElse(null);
            if (model == null) continue;
            for (var hash : CustomArchiveParticipant.collectTransitiveWorkbenchTextures(
                    model, key -> FreePaintServerStore.getAsset(key.hex()))) {
                if (hashes.add(hash.hex())) importReferenced(hash.hex());
            }
        }
        return Set.copyOf(hashes);
    }

    // Assets are external to the train. Keep the original references even when a file is unavailable.
    private void importReferenced(String hash) {
        if (unavailable.contains(hash)) return;
        try {
            importIfNeeded(hash);
        } catch (IOException | java.io.UncheckedIOException | IllegalArgumentException ex) {
            unavailable.add(hash);
            LogUtils.getLogger().warn("[HeXie Create Migrate] Retaining reference to unavailable asset {}: {}",
                    hash, ex.getMessage());
        }
    }

    private void importIfNeeded(String hash) throws IOException {
        if (FreePaintServerStore.hasAsset(hash)) return;
        if (files == null) files = index(data);
        Path file = files.get(hash);
        if (file == null) throw new IOException("Missing managed carriage asset " + hash);
        byte[] bytes = Files.readAllBytes(file);
        boolean ok = switch (data.relativize(file).getName(0).toString()) {
            case "hexie_paints" -> FreePaintServerStore.savePaintBlob(server, hash, bytes).isPresent();
            case "hexie_stickers" -> FreePaintServerStore.saveStickerPng(hash, bytes).isPresent();
            default -> FreePaintServerStore.saveWorkbenchAsset(hash, bytes).isPresent();
        };
        if (!ok) throw new IOException("Cannot import managed carriage asset " + hash);
        imported++;
    }

    private static Map<String, Path> index(Path data) throws IOException {
        Map<String, Path> index = new HashMap<>();
        for (String name : new String[]{"hexie_paints", "hexie_stickers", "hexie_workbench_assets"}) {
            Path dir = data.resolve(name);
            if (!Files.isDirectory(dir)) continue;
            try (var files = Files.walk(dir, 3)) {
                files.filter(Files::isRegularFile).forEach(path -> {
                    String filename = path.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (filename.endsWith(".tmp") || filename.endsWith(".bak")) return;
                    if (!name.equals("hexie_workbench_assets") && !filename.endsWith(".png")) return;
                    int dot = filename.indexOf('.');
                    String stem = dot < 0 ? filename : filename.substring(0, dot);
                    if (AssetHash.isValidHex(stem)) index.putIfAbsent(stem, path);
                });
            }
        }
        return index;
    }
}
