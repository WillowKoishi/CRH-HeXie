package willow.train.hexie.builder;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.carrier.StorageMediaRef;

import static org.junit.jupiter.api.Assertions.*;
import static willow.train.hexie.builder.carrier.MediaAppearanceResolver.*;
import static willow.train.hexie.builder.carrier.StorageMediaRef.MediaKind.*;

class MediaAppearanceTest {
    @Test void frozenVectors() {
        assertEquals(List.of("cobalt", "aqua", "lime", "grape", "berry", "tangerine", "glacier", "graphite"), SHELLS);
        assertEquals(0, automatic(FLOPPY, null));
        assertEquals(1, automatic(MAGNETO_OPTICAL_DISC, null));
        assertFalse(AssetHash.isValidHex("bad"));
        assertFalse(AssetHash.isValidHex("0".repeat(63) + "z"));
        assertEquals(7, automatic(FLOPPY, new AssetHash("f".repeat(64))));
        for (int i = 0; i < 256; i++) {
            var hash = new AssetHash("%02x".formatted(i) + "0".repeat(62));
            assertEquals(i % 8, automatic(FLOPPY, hash));
            assertEquals(i % 8, automatic(MAGNETO_OPTICAL_DISC, hash));
        }
    }

    @Test void boundedTenThousand() {
        int[] counts = new int[8];
        for (int i = 0; i < 10000; i++) {
            var hash = new AssetHash("%02x%062x".formatted(i % 256, i));
            int index = variant(FLOPPY, choose(FLOPPY, hash, AUTO, 0, 0));
            counts[index]++;
            assertEquals(128 + index, variant(MAGNETO_OPTICAL_DISC, choose(MAGNETO_OPTICAL_DISC, hash, AUTO, 0, 0)));
        }
        for (int count : counts) assertEquals(1250, count);
    }

    @Test void independentPartsSurviveRepacking() {
        var hash = new AssetHash("f".repeat(64));
        var loaded = new StorageMediaRef(FLOPPY, hash, "Test", "Alice", 1, 12, 9, 20);
        var variants = new HashSet<Integer>();
        for (int s = 0; s < 8; s++) for (int l = 0; l < 4; l++) for (int m = 0; m < 4; m++) {
            byte locked = choose(FLOPPY, null, s, l, m);
            assertEquals(locked, update(loaded, locked));
            assertEquals(locked, update(StorageMediaRef.empty(FLOPPY), locked));
            variants.add(variant(FLOPPY, locked));
            assertEquals(7 + 8*l + 32*m, variant(FLOPPY, update(loaded, choose(FLOPPY, null, AUTO, l, m))));
        }
        assertEquals(128, variants.size());
        assertThrows(IllegalArgumentException.class, () -> choose(FLOPPY, hash, 8, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> choose(FLOPPY, hash, AUTO, 4, -1));
        assertThrows(IllegalArgumentException.class, () -> choose(MAGNETO_OPTICAL_DISC, hash, 1, 0, 0));
    }

    @Test void blankDraftNeedsNoArchive() throws IOException {
        var draft = BlueprintTableService.editCredits(StorageMediaRef.empty(FLOPPY), "新车", "Alice", null);
        assertTrue(draft.isEmpty());
        assertEquals("Alice", draft.author());
        assertEquals("新车", draft.title());
    }

    @Test void legacyCreditsPreserveV30AndRejectCorruption(@TempDir Path root) throws IOException {
        // An uncompressed v3.0 carriage has only a header floor height, and no per-carriage height.
        ByteBuffer old = ByteBuffer.allocate(128);
        old.putInt(0x43524833).put((byte) 3).put((byte) 0).putInt(0);
        old.put((byte) CrhArchive.Kind.CARRIAGE.wireId()).putInt(0).putInt(0);
        old.putLong(42L).putInt(0).putInt(17).putInt(1);
        old.putInt(2).putInt(3).putInt(4).putDouble(2).putDouble(2).put((byte) 0);
        // No palette, blocks, bogeys, couplers, sections, couplings or embedded assets.
        for (int i = 0; i < 7; i++) old.putInt(0);
        old.putInt(6, old.position() - 10);
        byte[] bytes = java.util.Arrays.copyOf(old.array(), old.position());
        Path source = Files.write(root.resolve("old.crh"), bytes);
        Path revised = Files.createFile(root.resolve("new.crh"));
        var edited = CrhArchiveCodec.copyWithCredits(source, revised, "旧作", "柳");
        assertEquals(17, edited.floorHeight());
        assertEquals("柳", edited.author());
        assertEquals("旧作", edited.title());
        assertEquals(CrhArchiveCodec.decode(source).carriages(), edited.carriages());
        byte[] output = Files.readAllBytes(revised);
        assertEquals(0, output[5] & CrhArchiveCodec.FLAG_TYPED_V31);
        assertArrayEquals(bytes, Files.readAllBytes(source));
        assertThrows(IOException.class, () -> CrhArchiveCodec.copyWithCredits(source, source, "", ""));
        output[output.length - 1] ^= 1;
        Files.write(revised, output);
        assertThrows(IOException.class, () -> CrhArchiveCodec.copyWithCredits(revised,
                Files.createFile(root.resolve("rejected.crh")), "", "test"));
        assertArrayEquals(bytes, Files.readAllBytes(source));
    }

    @Test void editedArchivesPreserveOriginalsAndRoundTrip(@TempDir Path root) throws IOException {
        try (var store = new ContentAssetStore(root.resolve("store"))) {
            var service = new BlueprintTableService(root);
            for (var kind : StorageMediaRef.MediaKind.values()) {
                var car = new CrhArchive.CarriageEntry(2, 3, 4, 2, 2, false, Map.of(), List.of(), List.of(), Map.of());
                var original = new CrhArchive(kind.archiveKind(), "旧标题", "原作者", 42L, "test",
                        kind == FLOPPY ? List.of(car) : List.of(car, car), List.of(), Map.of());
                byte[] bytes = CrhArchiveCodec.encode(original);
                var hash = store.put(AssetKind.CRH_ARCHIVE, bytes);
                var ref = StorageMediaRef.fromArchive(kind, hash, original);
                var old = new StorageMediaRef(kind, hash, ref.title(), ref.carriageCount(), 0, ref.totalLengthMeters(), ref.floorHeight());
                assertEquals(ref, BlueprintTableService.refreshCredits(old, store));
                assertSame(ref, BlueprintTableService.editCredits(ref, ref.title(), ref.author(), null));
                var changed = BlueprintTableService.editCredits(ref, "新作品", "柳", store);
                assertNotEquals(hash, changed.archiveHash());
                Path path = service.exportToFile(changed, kind.name(), store);
                assertEquals("柳", CrhArchiveCodec.readHeader(path).author());
                assertEquals("新作品", CrhArchiveCodec.readHeader(path).title());
                assertEquals(original.carriages(), CrhArchiveCodec.decode(path).carriages());
                assertEquals(42L, CrhArchiveCodec.decode(path).createdAtMs());
                assertEquals(changed, service.importFromFile(kind.name(), kind, store));
                assertEquals(changed.archiveHash(), AssetHash.ofFile(path));
                assertThrows(IOException.class, () -> BlueprintTableService.editCredits(ref, "车".repeat(100), "柳", store));
                assertArrayEquals(bytes, store.get(hash).orElseThrow());
                assertTrue(Files.isRegularFile(path));
            }
            assertEquals(2, service.listBlueprints().stream().filter(e -> e.author().equals("柳")).count());
        }
    }
}
