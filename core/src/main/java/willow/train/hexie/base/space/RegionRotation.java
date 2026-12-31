package willow.train.hexie.base.space;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.space.BlockSpaceOps.RegionSnapshot;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Cell;

/** One placement frame for blocks, their attachments and stickers anchored just outside a selection. */
public record RegionRotation(Cell source, Cell target, int turns) {
    private static final Cell ZERO = new Cell(0, 0, 0);

    /** A bench also transforms the signed bogey offsets and invokes platform-specific rotations. */
    @FunctionalInterface
    public interface StateRotation {
        BlockStateData rotate(BlockStateData state, int turns);
    }

    public RegionRotation {
        Objects.requireNonNull(source, "sourceOrigin");
        Objects.requireNonNull(target, "targetOrigin");
        turns = CellPayload.normalizeQuarterTurns(turns);
    }

    public RegionRotation(int turns) {
        this(ZERO, ZERO, turns);
    }

    public Cell map(Cell cell) {
        Objects.requireNonNull(cell, "sourceCell");
        if (source == ZERO && target == ZERO) return BlockSpaceOps.rotateCellCW(cell, turns);
        Cell relative = new Cell(cell.x() - source.x(), cell.y() - source.y(), cell.z() - source.z());
        return BlockSpaceOps.toWorldCell(target, relative, turns);
    }

    public Map<Cell, BlockStateData> blocks(Map<Cell, BlockStateData> blocks, StateRotation rotation) {
        if (blocks.isEmpty()) return Map.of();
        Map<Cell, BlockStateData> result = new LinkedHashMap<>(blocks.size());
        blocks.forEach((cell, state) -> result.put(map(cell), rotation.rotate(state, turns)));
        return Collections.unmodifiableMap(result);
    }

    public Map<Cell, List<AttachmentData>> attachments(Map<Cell, List<AttachmentData>> attachments,
                                                        boolean mintNewIds) {
        if (attachments.isEmpty()) return Map.of();
        var result = moveAttachments(attachments, mintNewIds ? new LinkedHashMap<>() : null);
        result.replaceAll((cell, items) -> List.copyOf(items));
        return Collections.unmodifiableMap(result);
    }

    public RegionSnapshot apply(RegionSnapshot region, StateRotation rotation, boolean mintNewIds) {
        if (region.isEmpty()) return RegionSnapshot.EMPTY;
        Map<UUID, UUID> copies = mintNewIds ? new LinkedHashMap<>() : null;
        var blocks = blocks(region.blocks(), (state, steps) -> {
            var rotated = rotation.rotate(state, steps);
            if (copies != null && rotated.payload().orElse(null) instanceof FreePlaceCellData f && f.member() != null) {
                return rotated.withPayload(f.withMember(f.member().copy(copies)));
            }
            return rotated;
        });
        var attachments = moveAttachments(region.attachments(), copies);
        // Outside stickers have already been re-anchored during capture. Their old anchors are
        // only used for rollback. Append to the new host without replacing its own attachments.
        for (var outside : region.outsideAttachments()) {
            Cell host = map(outside.hostCell());
            attachments.computeIfAbsent(host, k -> new ArrayList<>())
                    .add(move(outside.attachment(), host, copies));
        }
        return new RegionSnapshot(blocks, attachments);
    }

    private Map<Cell, List<AttachmentData>> moveAttachments(
            Map<Cell, List<AttachmentData>> attachments, Map<UUID, UUID> copies) {
        Map<Cell, List<AttachmentData>> result = new LinkedHashMap<>(attachments.size());
        attachments.forEach((cell, list) -> {
            if (list == null || list.isEmpty()) return;
            Cell host = map(cell);
            List<AttachmentData> moved = new ArrayList<>(list.size());
            for (var attachment : list) moved.add(move(attachment, host, copies));
            result.put(host, moved);
        });
        return result;
    }

    private AttachmentData move(AttachmentData attachment, Cell host, Map<UUID, UUID> copies) {
        var moved = attachment.rotateCW(turns, host);
        return copies == null ? moved : moved.copy(copies);
    }
}
