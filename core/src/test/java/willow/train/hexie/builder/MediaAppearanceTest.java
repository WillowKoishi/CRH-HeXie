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
    private static StorageMediaRef vehicle(StorageMediaRef.MediaKind kind, AssetHash hash) {
        return new StorageMediaRef(kind, hash, "Test", "Alice", kind == FLOPPY ? 1 : 2, 12, 9, 20);
    }

    @Test void frozenVectors() {
        assertEquals(List.of("cobalt", "aqua", "lime", "grape", "berry", "tangerine", "glacier", "graphite"), SHELLS);
        assertEquals(0, defaultShell(FLOPPY));
        assertEquals(1, defaultShell(MAGNETO_OPTICAL_DISC));
        assertFalse(AssetHash.isValidHex("bad"));
        assertFalse(AssetHash.isValidHex("0".repeat(63) + "z"));
        for (var kind : StorageMediaRef.MediaKind.values()) {
            for (int i = 0; i < 256; i++) {
                var hash = new AssetHash(i == 255 ? "f".repeat(64) : "%02x".formatted(i) + "0".repeat(62));
                byte style = onWrite(vehicle(kind, hash), (byte) 0);
                assertTrue(fixed(style));
                assertEquals(i % 8, style & 7);
            }
        }
    }

    @Test void boundedTenThousand() {
        int[] counts = new int[8];
        for (int i = 0; i < 10000; i++) {
            var hash = new AssetHash("%02x%062x".formatted(i % 256, i));
            int index = variant(FLOPPY, onWrite(vehicle(FLOPPY, hash), (byte) 0));
            counts[index]++;
            assertEquals(128 + index, variant(MAGNETO_OPTICAL_DISC,
                    onWrite(vehicle(MAGNETO_OPTICAL_DISC, hash), (byte) 0)));
        }
        for (int count : counts) assertEquals(1250, count);
    }

    @Test void firstSuccessfulWriteFixesThePhysicalDiskEvenIfItMatchesTheDefault() {
        for (var kind : StorageMediaRef.MediaKind.values()) {
            var blank = StorageMediaRef.empty(kind);
            var next = vehicle(kind, new AssetHash("f".repeat(64)));
            byte pending = edit(kind, (byte) 0, KEEP_SHELL, 0, 0);
            assertFalse(fixed(pending));
            assertEquals(pending, onWrite(blank, pending));
            assertEquals(pending, onWrite(StorageMediaRef.draft(kind, "Label", "Alice"), pending));
            for (int i = 0; i < 8; i++) {
                var first = vehicle(kind, new AssetHash("0" + i + "0".repeat(62)));
                byte saved = onWrite(first, pending);
                assertTrue(fixed(saved));
                assertEquals(i, saved & 7);
                assertEquals(saved, onWrite(next, saved));
                assertEquals(saved, onWrite(next, onWrite(blank, saved)));
                assertEquals(saved, onWrite(next, onWrite(null, saved)));
                assertEquals(saved, edit(kind, saved, KEEP_SHELL, 0, 0));
                byte reset = edit(kind, saved, defaultShell(kind), 0, 0);
                assertTrue(fixed(reset));
                assertEquals(reset, onWrite(next, onWrite(blank, reset)));
            }
        }
    }

    @Test void pendingDecorationSurvivesFirstWriteAndOnlyManualEditsCanRecolor() {
        for (var kind : StorageMediaRef.MediaKind.values()) {
            var first = vehicle(kind, new AssetHash("3".repeat(64)));
            var second = vehicle(kind, new AssetHash("5".repeat(64)));
            byte pending = edit(kind, (byte) 0, KEEP_SHELL, 2, 3);
            assertFalse(fixed(pending));
            byte saved = onWrite(first, pending);
            assertEquals(3 + 8 * 2 + 32 * 3, saved & 127);
            byte changed = edit(kind, saved, 6, 1, 2);
            assertEquals(6 + 8 + 32 * 2, changed & 127);
            assertEquals(changed, onWrite(second, onWrite(StorageMediaRef.empty(kind), changed)));
            byte keep = edit(kind, changed, KEEP_SHELL, 2, 1);
            assertEquals(6 + 8 * 2 + 32, keep & 127);
            assertEquals(keep, onWrite(second, keep));
        }
    }

    @Test void independentManualPartsSurviveRepackingOnBothMedia() {
        var variants = new HashSet<Integer>();
        for (var kind : StorageMediaRef.MediaKind.values()) {
            var loaded = vehicle(kind, new AssetHash("f".repeat(64)));
            var blank = StorageMediaRef.empty(kind);
            for (int s = 0; s < 8; s++) for (int a = 0; a < 4; a++) for (int b = 0; b < 4; b++) {
                byte manual = edit(kind, (byte) 0, s, a, b);
                assertTrue(fixed(manual));
                assertEquals(manual, onWrite(loaded, manual));
                assertEquals(manual, onWrite(blank, manual));
                int expected = (kind == FLOPPY ? 0 : FLOPPIES) + s + 8 * a + 32 * b;
                assertEquals(expected, variant(kind, manual));
                variants.add(variant(kind, manual));
            }
            assertThrows(IllegalArgumentException.class, () -> edit(kind, (byte) 0, 8, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> edit(kind, (byte) 0, -2, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> edit(kind, (byte) 0, KEEP_SHELL, 4, 0));
            assertThrows(IllegalArgumentException.class, () -> edit(kind, (byte) 0, 0, 0, -1));
        }
        assertEquals(256, variants.size());
        assertEquals(256, VARIANTS);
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
