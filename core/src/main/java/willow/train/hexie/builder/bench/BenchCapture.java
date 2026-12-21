package willow.train.hexie.builder.bench;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.archive.ArchiveParticipant.SectionData;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpace.TouchingAttachment;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.running.bogey.BogeyArchiveParticipant;
import willow.train.hexie.running.coupler.CouplerRegistry;

/** Keeps the original world snapshot separate from the canonical, north-facing archive data. */
final class BenchCapture {
    private final BlockSpace space;
    private final BenchVolume volume;
    private final BlockSpaceOps.RegionSnapshot snapshot;
    private final Map<Cell, BlockStateData> blocks = new LinkedHashMap<>();
    private final Map<Cell, List<AttachmentData>> attachments = new LinkedHashMap<>();
    private final Set<Cell> occupied = new LinkedHashSet<>();

    BenchCapture(BlockSpace space, BenchVolume volume) {
        this.space = space;
        this.volume = volume;
        Map<Cell, BlockStateData> originals = new LinkedHashMap<>();
        Map<Cell, List<AttachmentData>> anchored = new LinkedHashMap<>();
        Set<UUID> seen = new HashSet<>();
        volume.visit((local, world) -> {
            BlockStateData state = space.getBlock(world);
            if (!state.isAir()) {
                originals.put(world, state);
                blocks.put(local, RunningGearScanner.withAssembled(
                        BlockStateRotator.packToCanonicalNorth(state, volume.facing), true));
                occupied.add(local);
            }
            Collection<AttachmentData> found = space.attachmentsAt(world);
            if (found != null && !found.isEmpty()) {
                anchored.put(world, List.copyOf(found));
                attachments.put(local, new ArrayList<>(found));
                for (AttachmentData att : found) seen.add(att.attachmentId());
                occupied.add(local);
            }
        });
        snapshot = new BlockSpaceOps.RegionSnapshot(originals, anchored, outside(originals.keySet(), seen));
    }

    private List<TouchingAttachment> outside(Set<Cell> hosts, Set<UUID> seen) {
        if (hosts.isEmpty()) return List.of();
        var touching = space.touchingAttachmentsOutside(hosts);
        if (touching == null || touching.isEmpty()) return List.of();
        List<TouchingAttachment> result = new ArrayList<>();
        for (TouchingAttachment item : touching) {
            if (item == null || !seen.add(item.attachment().attachmentId())) continue;
            result.add(item);
            Cell host = volume.local(item.capturedAnchor());
            attachments.computeIfAbsent(host, ignored -> new ArrayList<>()).add(item.attachment());
        }
        return result;
    }

    boolean hasBlocks() {
        return !blocks.isEmpty();
    }

    Map<String, SectionData> extract(ArchiveParticipant.Registry participants) {
        return participants.extractAll(new ArchiveParticipant.ExtractContext(
                space, volume.origin, volume.steps, occupied, blocks, snapshot.outsideAttachments()));
    }

    RunningGearScanner.Result runningGear(Map<String, SectionData> sections, CouplerRegistry couplers) {
        SectionData bogeys = sections.get(BogeyArchiveParticipant.SECTION_ID);
        if (bogeys != null && !bogeys.attachments().isEmpty()) {
            return RunningGearScanner.fromBench(blocks, bogeys.attachments(), 0, couplers);
        }
        return RunningGearScanner.fromBench(blocks, attachments, BlockStateRotator.inverseSteps(volume.steps), couplers);
    }

    CrhArchive.CarriageEntry carriage(Map<String, SectionData> sections, RunningGearScanner.Result scan,
                                      CrhArchive.RunningGear fallback, int floorHeight) {
        double half = volume.length * 0.5;
        return new CrhArchive.CarriageEntry(volume.width, volume.height, volume.length, half, half, false,
                floorHeight, blocks, scan.bogeys().isEmpty() ? fallback.bogeys() : scan.bogeys(),
                scan.couplers().isEmpty() ? fallback.couplers() : scan.couplers(), sections);
    }

    Set<AssetHash> assets(CrhArchive.CarriageEntry car, ArchiveParticipant.Registry participants) {
        Set<AssetHash> hashes = new LinkedHashSet<>(car.referencedAssets());
        hashes.addAll(participants.collectAllAssets(new ArchiveParticipant.AssetContext(blocks, attachments)));
        return hashes;
    }

    void clear() {
        if (snapshot.isEmpty()) return;
        BlockSpaceOps.runAtomic(space, BlockSpace.WriteMode.STRUCTURE_RAW, tx -> {
            tx.clear(snapshot);
        });
    }
}
