package willow.train.hexie.consist.sync;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.SyncMessage.CellChange;

/**
 * Authoritative live carriage local block-and-attachment space (API-3).
 *
 * <p>Implements the complete {@link BlockSpace} contract ({@link WriteMode}, re-entrant
 * {@link #runBulkStructureEdit(Runnable)}, outside {@link #touchingAttachmentsOutside(Collection)}
 * with normal-plane validation, strong-typed {@link BlockStateData} payloads, and strong-typed
 * {@link AttachmentData} payloads) alongside {@link VehicleSyncTypes.CarriageContent} for
 * {@link SyncServerTracker} incremental replication.
 */
public final class CarriageBlockSpace implements BlockSpace, VehicleSyncTypes.CarriageContent {
    /** Maximum normal-plane distance for outside-anchored stickers to be considered touching a captured face. */
    public static final double OUTSIDE_STICKER_NORMAL_TOLERANCE = 0.12;

    private static final Pose IDENTITY = new Pose(Vec.ZERO, Quat.IDENTITY);

    private final UUID carriageId;
    private final Map<Cell, BlockStateData> cells = new LinkedHashMap<>();
    private final Map<UUID, AttachmentData> attachmentsById = new LinkedHashMap<>();
    private final Map<UUID, Cell> attachmentCells = new HashMap<>();
    private final Map<Cell, List<UUID>> attachmentsByCell = new LinkedHashMap<>();
    private final Map<Cell, Optional<BlockStateData>> pendingChanges = new LinkedHashMap<>();
    private long revision;
    private long pendingBaseRevision;
    private int bulkEditDepth;
    private boolean bulkChanged;
    private Pose worldPose = IDENTITY;

    public CarriageBlockSpace(UUID carriageId, long initialRevision, Map<Cell, BlockStateData> initialCells) {
        this.carriageId = Objects.requireNonNull(carriageId, "carriageId");
        if (initialRevision < 0L) {
            throw new IllegalArgumentException("initialRevision must be non-negative: " + initialRevision);
        }
        this.revision = initialRevision;
        if (initialCells != null) {
            for (Map.Entry<Cell, BlockStateData> entry : initialCells.entrySet()) {
                Cell cell = Objects.requireNonNull(entry.getKey(), "cell");
                BlockStateData state = Objects.requireNonNull(entry.getValue(), "state");
                if (!state.isAir()) {
                    cells.put(cell, state);
                }
            }
        }
    }

    public CarriageBlockSpace(UUID carriageId) {
        this(carriageId, 1L, Map.of());
    }

    @Override
    public UUID spaceId() {
        return carriageId;
    }

    @Override
    public boolean isCarriageSpace() {
        return true;
    }

    @Override
    public long revision() {
        return revision;
    }

    @Override
    public long contentRevision() {
        return revision;
    }

    @Override
    public Pose worldPose() {
        return worldPose;
    }

    public void updateWorldPose(Pose pose) {
        this.worldPose = Objects.requireNonNull(pose, "pose");
    }

    @Override
    public Map<Cell, BlockStateData> cells() {
        return Collections.unmodifiableMap(cells);
    }

    @Override
    public Collection<Cell> enumeratedCells() {
        if (attachmentsByCell.isEmpty()) {
            return List.copyOf(cells.keySet());
        }
        Set<Cell> union = new LinkedHashSet<>(cells.size() + attachmentsByCell.size());
        union.addAll(cells.keySet());
        union.addAll(attachmentsByCell.keySet());
        return List.copyOf(union);
    }

    @Override
    public boolean inBounds(Cell cell) {
        return cell != null;
    }

    @Override
    public BlockStateData getBlock(Cell cell) {
        Objects.requireNonNull(cell, "cell");
        return cells.getOrDefault(cell, BlockStateData.AIR);
    }

    @Override
    public boolean setBlock(Cell cell, BlockStateData state) {
        return applySetBlock(cell, state);
    }

    @Override
    public boolean setBlock(Cell cell, BlockStateData state, WriteMode mode) {
        Objects.requireNonNull(mode, "mode");
        return applySetBlock(cell, state);
    }

    @Override
    public boolean removeBlock(Cell cell) {
        return setBlock(cell, BlockStateData.AIR);
    }

    @Override
    public boolean removeBlock(Cell cell, WriteMode mode) {
        Objects.requireNonNull(mode, "mode");
        return setBlock(cell, BlockStateData.AIR, mode);
    }

    @Override
    public void runBulkStructureEdit(Runnable edit) {
        Objects.requireNonNull(edit, "edit");
        bulkEditDepth++;
        try {
            edit.run();
        } finally {
            bulkEditDepth--;
            if (bulkEditDepth == 0 && bulkChanged) {
                revision++;
                bulkChanged = false;
            }
        }
    }

    /** Returns {@code true} if cell changes have accumulated since the previous {@link #drainPendingCellChanges()}. */
    public boolean hasPendingCellChanges() {
        return !pendingChanges.isEmpty();
    }

    /** Revision before the first queued edit, even if a slot or both door halves changed several times. */
    public long pendingCellBaseRevision() {
        return pendingChanges.isEmpty() ? revision : pendingBaseRevision;
    }

    /** Drains accumulated cell mutations since the last commit for incremental {@link SyncServerTracker} patches. */
    public List<CellChange> drainPendingCellChanges() {
        if (pendingChanges.isEmpty()) {
            return List.of();
        }
        if (bulkEditDepth > 0 && bulkChanged) {
            // Preserve SyncMessage.CellPatch invariant (newRevision > baseRevision) even if drained mid-bulk-edit.
            revision++;
            bulkChanged = false;
        }
        List<CellChange> snapshot = new ArrayList<>(pendingChanges.size());
        for (Map.Entry<Cell, Optional<BlockStateData>> entry : pendingChanges.entrySet()) {
            snapshot.add(new CellChange(entry.getKey(), entry.getValue()));
        }
        pendingChanges.clear();
        return List.copyOf(snapshot);
    }

    @Override
    public Collection<AttachmentData> attachmentsAt(Cell cell) {
        if (cell == null) {
            return List.of();
        }
        List<UUID> ids = attachmentsByCell.get(cell);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<AttachmentData> result = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            AttachmentData data = attachmentsById.get(id);
            if (data != null) {
                result.add(data);
            }
        }
        return List.copyOf(result);
    }

    @Override
    public Optional<AttachmentData> attachment(UUID attachmentId) {
        if (attachmentId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(attachmentsById.get(attachmentId));
    }

    public Collection<AttachmentData> allAttachments() {
        return Collections.unmodifiableCollection(attachmentsById.values());
    }

    public Map<UUID, Cell> attachmentCells() {
        return Collections.unmodifiableMap(attachmentCells);
    }

    /** Returns every stored attachment paired with its canonical carriage-local anchor cell. */
    public List<BodyCells.AnchoredAttachment> anchoredAttachments() {
        if (attachmentsById.isEmpty()) {
            return List.of();
        }
        List<BodyCells.AnchoredAttachment> out = new ArrayList<>(attachmentsById.size());
        for (Map.Entry<UUID, AttachmentData> entry : attachmentsById.entrySet()) {
            Cell anchor = attachmentCells.get(entry.getKey());
            if (anchor != null) {
                out.add(new BodyCells.AnchoredAttachment(anchor, entry.getValue()));
            }
        }
        return List.copyOf(out);
    }

    /**
     * Collects every distinct content-addressed SHA-256 {@link AssetHash} referenced by either
     * cell {@link BlockStateData} payloads or attachments (including attachments on air cells).
     */
    public Set<AssetHash> referencedAssets() {
        Set<AssetHash> out = new LinkedHashSet<>();
        for (BlockStateData state : cells.values()) {
            out.addAll(state.referencedAssets());
        }
        for (AttachmentData att : attachmentsById.values()) {
            out.addAll(att.referencedAssets());
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    @Override
    public void putAttachment(Cell cell, AttachmentData attachment) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(attachment, "attachment");
        UUID id = attachment.attachmentId();
        AttachmentData existingAtt = attachmentsById.get(id);
        Cell existingCell = attachmentCells.get(id);
        if (Objects.equals(existingAtt, attachment) && Objects.equals(existingCell, cell)) {
            return;
        }
        if (existingCell != null) {
            detachFromCellIndex(existingCell, id);
        }
        attachmentsById.put(id, attachment);
        attachmentCells.put(id, cell);
        attachmentsByCell.computeIfAbsent(cell, k -> new ArrayList<>()).add(id);
        markMutated();
    }

    @Override
    public boolean removeAttachment(UUID attachmentId) {
        if (attachmentId == null) {
            return false;
        }
        AttachmentData old = attachmentsById.remove(attachmentId);
        if (old == null) {
            return false;
        }
        Cell cell = attachmentCells.remove(attachmentId);
        if (cell != null) {
            detachFromCellIndex(cell, attachmentId);
        }
        markMutated();
        return true;
    }

    @Override
    public List<TouchingAttachment> touchingAttachmentsOutside(Collection<Cell> capturedCells) {
        if (capturedCells == null || capturedCells.isEmpty() || attachmentsById.isEmpty()) {
            return List.of();
        }
        Set<?> capturedSet = capturedCells instanceof Set<?> set
                ? set
                : new HashSet<>(capturedCells);
        List<TouchingAttachment> result = new ArrayList<>();
        for (Map.Entry<UUID, AttachmentData> entry : attachmentsById.entrySet()) {
            UUID attId = entry.getKey();
            Cell originalAnchor = attachmentCells.get(attId);
            if (originalAnchor == null || capturedSet.contains(originalAnchor)) {
                continue;
            }
            AttachmentData att = entry.getValue();
            if (!(att.payload() instanceof StickerAttachmentPayload sticker)) {
                continue;
            }
            StickerAttachmentPayload effective = originalAnchor.equals(sticker.anchorCell())
                    ? sticker
                    : sticker.withAnchorCell(originalAnchor);
            Face face = effective.faceDir();
            Vec normal = new Vec(face.dx(), face.dy(), face.dz());
            Vec stickerPlanePos = facePlaneCenter(originalAnchor, face);

            Cell solidHost = null;
            Cell fallbackHost = null;
            for (Cell affected : effective.affectedCells()) {
                if (!capturedSet.contains(affected)) {
                    continue;
                }
                Vec facePlanePos = facePlaneCenter(affected, face);
                double normalDist = Math.abs(stickerPlanePos.subtract(facePlanePos).dot(normal));
                if (normalDist > OUTSIDE_STICKER_NORMAL_TOLERANCE) {
                    continue;
                }
                if (fallbackHost == null) {
                    fallbackHost = affected;
                }
                if (!getBlock(affected).isAir()) {
                    solidHost = affected;
                    break;
                }
            }
            Cell hostCell = solidHost != null ? solidHost : fallbackHost;
            if (hostCell == null) {
                continue;
            }
            AttachmentData aligned = effective == sticker ? att : att.withPayload(effective);
            AttachmentData reanchored = BlockSpaceOps.reanchorAttachment(aligned, hostCell);
            result.add(new TouchingAttachment(hostCell, originalAnchor, reanchored));
        }
        return result.isEmpty() ? List.of() : List.copyOf(result);
    }

    private boolean applySetBlock(Cell cell, BlockStateData state) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(state, "state");
        BlockStateData normalized = state.isAir() ? BlockStateData.AIR : state;
        BlockStateData previous = cells.getOrDefault(cell, BlockStateData.AIR);
        if (Objects.equals(previous, normalized)) {
            return false;
        }
        if (pendingChanges.isEmpty()) pendingBaseRevision = revision;
        if (normalized.isAir()) {
            cells.remove(cell);
            pendingChanges.put(cell, Optional.empty());
        } else {
            cells.put(cell, normalized);
            pendingChanges.put(cell, Optional.of(normalized));
        }
        markMutated();
        return true;
    }

    private void markMutated() {
        if (bulkEditDepth > 0) {
            bulkChanged = true;
        } else {
            revision++;
        }
    }

    private void detachFromCellIndex(Cell cell, UUID attachmentId) {
        List<UUID> ids = attachmentsByCell.get(cell);
        if (ids != null) {
            ids.remove(attachmentId);
            if (ids.isEmpty()) {
                attachmentsByCell.remove(cell);
            }
        }
    }

    private static Vec facePlaneCenter(Cell cell, Face face) {
        return new Vec(
                cell.x() + 0.5 + 0.5 * face.dx(),
                cell.y() + 0.5 + 0.5 * face.dy(),
                cell.z() + 0.5 + 0.5 * face.dz());
    }
}
