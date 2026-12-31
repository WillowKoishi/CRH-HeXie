package willow.train.hexie.mc.neoforge1211.itrains.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Edit;
import static willow.train.hexie.mc.neoforge1211.itrains.client.ProLayout.*;

/** Local per-player templates. Files contain a neutral brush + pattern only, never live slots. */
final class ProPresets {
    private ProPresets() {}
    record Saved(Path file, String title, Edit brush, Array array, boolean alongX) {
        Edit forAxis(boolean targetX) {
            if (!seat(brush) || alongX == targetX || rack(brush)) return brush;
            return Edit.seat(brush.cell(), null, brush.afterSeat().rotateCW(targetX ? 1 : 3));
        }
    }

    private static Path folder() throws IOException {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) throw new IOException("No active profile");
        return mc.gameDirectory.toPath().resolve("config/hexie/itrains/layouts").resolve(mc.player.getUUID().toString());
    }

    static void save(String title, Edit item, Array array, boolean alongX) throws IOException {
        Path dir = Files.createDirectories(folder());
        String pattern = new ProPattern(array, false).encode();
        byte[] brush;
        if (window(item)) {
            var w = item.afterSticker().window().withOffset(0, 0);
            brush = CustomBinaryCodec.encodeSticker(new StickerEntry(new UUID(0,0), new Cell(0,0,0), Face.NORTH,
                    StickerMode.WINDOW, w, DecalParams.DEFAULT, 1));
        } else if (furniture(item)) {
            brush = CustomBinaryCodec.encodeFreePlace(item.afterSeat().withOffset(0, 0, 0));
        } else throw new IOException("Unsupported item");
        Files.write(dir.resolve(UUID.randomUUID() + ".layout"), List.of(
                title.strip().replaceAll("\\p{Cntrl}", ""), pattern, window(item) ? "window" : "furniture",
                alongX ? "X" : "Z", Base64.getEncoder().encodeToString(brush)), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW);
    }

    static List<Saved> list() throws IOException {
        Path dir = folder();
        var entries = new ArrayList<Saved>();
        if (!Files.isDirectory(dir)) return entries;
        try (var files = Files.newDirectoryStream(dir, "*.layout")) {
            for (var file : files) {
                try {
                    if (!Files.isRegularFile(file) || Files.size(file) > 8192) continue;
                    var lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                    if (lines.size() != 5 || lines.getFirst().length() > 48) continue;
                    var p = ProPattern.decode(lines.get(1));
                    if (p == null || p.fixed()) continue;
                    byte[] data = Base64.getDecoder().decode(lines.getLast());
                    Edit template;
                    if (lines.get(2).equals("window")) {
                        var entry = CustomBinaryCodec.decodeSticker(data);
                        if (entry.mode() != StickerMode.WINDOW || entry.fragment() != null || p.array().columns != 1
                                || p.array().oppositeColumns != 1) continue;
                        template = Edit.sticker(null, entry.withNewId(UUID.randomUUID()));
                    } else {
                        template = Edit.seat(new Cell(0,0,0), null, CustomBinaryCodec.decodeFreePlace(data));
                        if (!furniture(template) || p.array().joint()) continue;
                    }
                    entries.add(new Saved(file, lines.getFirst(), template, p.array(), "X".equals(lines.get(3))));
                } catch (IOException | RuntimeException badFile) {
                    // A future or damaged preset must not prevent opening other layouts.
                }
            }
        }
        entries.sort(Comparator.comparing(Saved::title));
        return entries;
    }
}
