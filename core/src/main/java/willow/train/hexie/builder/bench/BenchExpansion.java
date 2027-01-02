package willow.train.hexie.builder.bench;

import static willow.train.hexie.builder.bench.CarriageAssemblyBench.MAX_HEIGHT_Y;
import static willow.train.hexie.builder.bench.CarriageAssemblyBench.MAX_LENGTH_Z;
import static willow.train.hexie.builder.bench.CarriageAssemblyBench.MAX_WIDTH_X;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.archive.ArchiveParticipant.SectionData;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.archive.CrhArchive.CarriageEntry;
import willow.train.hexie.builder.carrier.RackCargo;

/** Determines the final footprint before converting any untrusted local coordinate to world space. */
final class BenchExpansion {
    private final CarriageEntry car;
    private final List<SectionData> activeSections;
    private long width;
    private long height;
    private long length;
    private int minY;

    BenchExpansion(CarriageEntry car, ArchiveParticipant.Registry participants) {
        this.car = car;
        this.activeSections = car.participantSections().entrySet().stream()
                .filter(entry -> participants.get(entry.getKey()) != null)
                .map(Map.Entry::getValue).toList();
        width = Math.max(1, car.sizeX());
        height = Math.max(1, car.sizeY());
        length = Math.max(1, car.sizeZ());
        car.blocks().keySet().forEach(this::include);
        for (SectionData section : activeSections) {
            section.blocks().keySet().forEach(this::include);
            section.attachments().keySet().forEach(this::include);
        }
    }

    private void include(Cell cell) {
        width = Math.max(width, centeredSpan(cell.x()));
        length = Math.max(length, centeredSpan(cell.z()));
        height = Math.max(height, 1L + cell.y());
        minY = Math.min(minY, cell.y());
    }

    private static long centeredSpan(int coordinate) {
        return coordinate < 0 ? -2L * coordinate : 2L * coordinate + 1;
    }

    boolean fits() {
        return minY >= 0 && width <= MAX_WIDTH_X && height <= MAX_HEIGHT_Y && length <= MAX_LENGTH_Z;
    }

    String rejection() {
        return "Expansion rejected: carriage bounds (" + width + "x" + height + "x" + length
                + ", minY=" + minY + ") exceed bench limits ("
                + MAX_WIDTH_X + "x" + MAX_HEIGHT_Y + "x" + MAX_LENGTH_Z + ")";
    }

    BenchVolume expanded(BenchVolume current) {
        if (!fits()) throw new IllegalArgumentException(rejection());
        return new BenchVolume(current.origin, current.facing,
                Math.max(current.width, (int) width), Math.max(current.height, (int) height),
                Math.max(current.length, (int) length));
    }

    Targets targets(BenchVolume volume) {
        Map<Cell, BlockStateData> primary = new LinkedHashMap<>(car.blocks().size());
        car.blocks().forEach((cell, state) -> primary.put(volume.world(cell), RunningGearScanner.withAssembled(
                BlockStateRotator.expandFromCanonicalNorth(state, volume.facing), false)));
        if (activeSections.isEmpty()) {
            return new Targets(volume, primary, primary, primary.keySet(), Map.of());
        }
        Map<Cell, BlockStateData> all = new LinkedHashMap<>(primary);
        for (SectionData section : activeSections) {
            section.blocks().forEach((cell, state) -> {
                Cell target = volume.world(cell);
                if (!primary.containsKey(target)) {
                    all.put(target, BlockStateRotator.expandFromCanonicalNorth(state, volume.facing));
                }
            });
        }
        Set<Cell> checks = new LinkedHashSet<>(all.keySet());
        for (SectionData section : activeSections) {
            for (Cell cell : section.attachments().keySet()) checks.add(volume.world(cell));
        }
        return new Targets(volume, primary, all, checks, car.participantSections());
    }

    record Targets(BenchVolume volume, Map<Cell, BlockStateData> primary, Map<Cell, BlockStateData> all,
                   Set<Cell> checks, Map<String, SectionData> sections) {
        List<Cell> outOfBounds(BlockSpace space) {
            return checks.stream().filter(cell -> !space.inBounds(cell)).toList();
        }

        List<Cell> conflicts(BlockSpace space) {
            return volume.conflicts(space, all);
        }

        void install(BlockSpace space, ArchiveParticipant.Registry participants, boolean overwrite, RackCargo cargo) {
            BlockSpaceOps.runAtomic(space, BlockSpace.WriteMode.STRUCTURE_RAW, tx -> {
                BlockSpace tracked = tx.trackedSpace();
                if (overwrite) {
                    for (Cell cell : all.keySet()) {
                        if (RackCargo.occupied(tracked.getBlock(cell))
                                || !tracked.getBlock(cell).payloadAs(willow.train.hexie.base.space.payload.TableMealData.class)
                                        .orElse(willow.train.hexie.base.space.payload.TableMealData.EMPTY).cups().isEmpty()
                                || RackCargo.isFloorSuitcase(tracked.getBlock(cell))) {
                            throw new IllegalStateException("Empty the luggage before overwriting it at " + cell);
                        }
                        for (AttachmentData att : List.copyOf(tracked.attachmentsAt(cell))) {
                            tracked.removeAttachment(att.attachmentId());
                        }
                    }
                }
                tx.installTwoPhase(primary);
                if (!sections.isEmpty()) {
                    var context = new ArchiveParticipant.ExpandContext(
                            tracked, volume.origin, volume.steps, tx.mode(), true);
                    participants.expandAll(context, sections);
                }
                cargo.restore(0, 1, tracked, volume::world, volume.steps);
            });
        }
    }
}
