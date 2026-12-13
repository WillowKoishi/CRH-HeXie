package willow.train.hexie.builder;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.carrier.StorageMediaRef;

class CarriageAssemblyBenchOccupiedAreaTest {
    private static final BlockStateData STONE = new BlockStateData(new BlockId("minecraft", "stone"));
    private static final BlockStateData IRON = new BlockStateData(new BlockId("minecraft", "iron_block"));
    private static final Pose IDENTITY_POSE = new Pose(Vec.ZERO, Quat.IDENTITY);

    private static final class MapBlockSpace implements BlockSpace {
        private final UUID id = UUID.randomUUID();
        private final Map<Cell, BlockStateData> blocks = new HashMap<>();
        private long rev;

        @Override public UUID spaceId() { return id; }
        @Override public boolean isCarriageSpace() { return false; }
        @Override public long revision() { return rev; }
        @Override public Pose worldPose() { return IDENTITY_POSE; }
        @Override public boolean inBounds(Cell cell) { return true; }

        @Override
        public BlockStateData getBlock(Cell cell) {
            return blocks.getOrDefault(cell, BlockStateData.AIR);
        }

        @Override
        public boolean setBlock(Cell cell, BlockStateData state) {
            rev++;
            if (state == null || state.isAir()) {
                blocks.remove(cell);
            } else {
                blocks.put(cell, state);
            }
            return true;
        }

        @Override public Collection<AttachmentData> attachmentsAt(Cell cell) { return List.of(); }
        @Override public Optional<AttachmentData> attachment(UUID attachmentId) { return Optional.empty(); }
        @Override public void putAttachment(Cell cell, AttachmentData attachment) {}
        @Override public boolean removeAttachment(UUID attachmentId) { return false; }
    }

    @Test
    void emptyBenchRejectsBlankFloppyWhenCaptureBoxHasAnyBlock(@TempDir Path root) throws IOException {
        CarriageAssemblyBench bench = new CarriageAssemblyBench(new Cell(0, 64, 0), Face.NORTH);
        bench.setCaptureBounds(3, 3, 4);
        MapBlockSpace space = new MapBlockSpace();

        Cell blocker = bench.boxMin();
        space.setBlock(blocker, STONE);

        StorageMediaRef blank = StorageMediaRef.empty(StorageMediaRef.MediaKind.FLOPPY);
        try (ContentAssetStore store = new ContentAssetStore(root.resolve("store"))) {
            CarriageAssemblyBench.ExpandResult res = bench.insertAndExpand(
                    blank, space, store, new ArchiveParticipant.Registry());
            assertFalse(res.success());
            assertEquals(List.of(blocker), res.conflictingWorldCells());
            assertEquals(CarriageAssemblyBench.SlotState.CONFLICT_BLOCKED, bench.slotState());
            assertEquals(List.of(blocker), bench.lastConflicts());
            assertTrue(bench.insertedFloppy().isEmpty());
            assertEquals(STONE, space.getBlock(blocker));

            // Clearing the blocking cell allows inserting the blank floppy cleanly.
            space.removeBlock(blocker);
            CarriageAssemblyBench.ExpandResult ok = bench.insertAndExpand(
                    blank, space, store, new ArchiveParticipant.Registry());
            assertTrue(ok.success());
            assertEquals(CarriageAssemblyBench.SlotState.LOADED_EDITING, bench.slotState());
            assertTrue(bench.lastConflicts().isEmpty());
            assertTrue(bench.insertedFloppy().isPresent());
        }
    }

    @Test
    void emptyBenchRejectsLoadedFloppyWhenUnrelatedCellInCaptureBoxIsOccupied(@TempDir Path root) throws IOException {
        CarriageAssemblyBench bench = new CarriageAssemblyBench(new Cell(0, 64, 0), Face.NORTH);
        bench.setCaptureBounds(3, 3, 4);
        MapBlockSpace space = new MapBlockSpace();

        // Loaded carriage only places a single block at local (0, 0, 0).
        CrhArchive.CarriageEntry car = new CrhArchive.CarriageEntry(
                3, 3, 4, 2.0, 2.0, false,
                Map.of(new Cell(0, 0, 0), IRON), List.of(), List.of(), Map.of());
        CrhArchive archive = new CrhArchive(
                CrhArchive.Kind.CARRIAGE, "TestCar", "Alice", 100L, "3.0.0",
                List.of(car), List.of(), Map.of());
        byte[] encoded = CrhArchiveCodec.encode(archive);

        // Place a blocking stone in a corner of the capture box where the archive has AIR.
        Cell blocker = bench.boxMax();
        assertNotEquals(bench.captureOrigin(), blocker);
        space.setBlock(blocker, STONE);

        try (ContentAssetStore store = new ContentAssetStore(root.resolve("store"))) {
            AssetHash hash = store.put(AssetKind.CRH_ARCHIVE, encoded);
            StorageMediaRef loaded = StorageMediaRef.fromArchive(
                    StorageMediaRef.MediaKind.FLOPPY, hash, archive);

            CarriageAssemblyBench.ExpandResult blocked = bench.insertAndExpand(
                    loaded, space, store, new ArchiveParticipant.Registry());
            assertFalse(blocked.success());
            assertTrue(blocked.conflictingWorldCells().contains(blocker));
            assertEquals(CarriageAssemblyBench.SlotState.CONFLICT_BLOCKED, bench.slotState());
            assertTrue(bench.insertedFloppy().isEmpty());
            // World must be completely untouched on rejection.
            assertTrue(space.getBlock(bench.captureOrigin()).isAir());
            assertEquals(STONE, space.getBlock(blocker));

            // Removing the blocker allows normal expansion.
            space.removeBlock(blocker);
            CarriageAssemblyBench.ExpandResult expanded = bench.insertAndExpand(
                    loaded, space, store, new ArchiveParticipant.Registry());
            assertTrue(expanded.success());
            assertEquals(CarriageAssemblyBench.SlotState.LOADED_EDITING, bench.slotState());
            assertTrue(bench.lastConflicts().isEmpty());
            assertEquals(IRON, space.getBlock(bench.captureOrigin()));
        }
    }
}
