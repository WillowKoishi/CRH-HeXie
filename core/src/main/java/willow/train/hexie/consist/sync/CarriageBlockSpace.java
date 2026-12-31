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
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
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
    /** Kept for callers using the old plane test. Footprints enumerate only coplanar cells. */
    public static final double OUTSIDE_STICKER_NORMAL_TOLERANCE = 0.12;

    private static final Pose IDENTITY = new Pose(Vec.ZERO, Quat.IDENTITY);

    private final UUID carriageId;
    private final Map<Cell, BlockStateData> cells = new LinkedHashMap<>();
    private final Map<UUID, AttachmentData> attachmentsById = new LinkedHashMap<>();
    private final Map<UUID, Cell> attachmentCells = new HashMap<>();
    private final Map<Cell, List<UUID>> attachmentsByCell = new LinkedHashMap<>();
    private final Map<Cell, Optional<BlockStateData>> pendingChanges = new LinkedHashMap<>();
    private final Set<UUID> detachedDecals = new LinkedHashSet<>();
    private long revision;
    private long highestDecalLayer;
    private long pendingBaseRevision;
    private int bulkEditDepth;
    private boolean bulkChanged;
    private Pose worldPose = IDENTITY;
    private AABB cellBounds;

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

    /** Local bounds of non-air cells. Attachments and bogey mounts have independent picking geometry. */
    public Optional<AABB> occupiedCellBounds() {
        if (cells.isEmpty()) return Optional.empty();
        if (cellBounds == null) {
            int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
            int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
            for (Cell cell : cells.keySet()) {
                x0 = Math.min(x0, cell.x());
                y0 = Math.min(y0, cell.y());
                z0 = Math.min(z0, cell.z());
                x1 = Math.max(x1, cell.x());
                y1 = Math.max(y1, cell.y());
                z1 = Math.max(z1, cell.z());
            }
            cellBounds = new AABB(x0, y0, z0, x1 + 1.0, y1 + 1.0, z1 + 1.0);
        }
        return Optional.of(cellBounds);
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

    /** Updating only the travel of existing sashes leaves cell, attachment and collision topology intact. */
    public boolean setWindowOpening(UUID id, float inner, float outer) {
        var old = attachmentsById.get(id);
        if (old == null || !(old.payload() instanceof StickerAttachmentPayload sticker)
                || sticker.kind() != StickerAttachmentPayload.Kind.WINDOW) return false;
        var window = sticker.window();
        var motion = window.motion().withOpening(false, inner).withOpening(true, outer);
        if (motion.equals(window.motion())) return false;
        var updated = new StickerAttachmentPayload(id, sticker.kind(), sticker.faceDir(), sticker.anchorCell(),
                window.withMotion(motion), sticker.decal(), sticker.revision(), null, sticker.member());
        attachmentsById.put(id, old.withPayload(updated));
        return true;
    }

    /** Imported vehicle images may be newer than this world's placement sequence. */
    public long highestDecalLayer() {
        return highestDecalLayer;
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
        if (attachment.payload() instanceof StickerAttachmentPayload sticker && sticker.fragment() != null) {
            highestDecalLayer = Math.max(highestDecalLayer, sticker.fragment().layer());
        }
        detachedDecals.remove(id);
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
            Cell hostCell = effective.footprint().findHost(capturedSet, cell -> !getBlock(cell).isAir());
            if (hostCell == null) {
                continue;
            }
            AttachmentData aligned = effective == sticker ? att : att.withPayload(effective);
            AttachmentData reanchored = BlockSpaceOps.reanchorAttachment(aligned, hostCell);
            result.add(new TouchingAttachment(hostCell, originalAnchor, reanchored));
        }
        return result.isEmpty() ? List.of() : List.copyOf(result);
    }

    /** A remove followed by a move of the same attachment in one edit keeps its image lease. */
    public List<UUID> drainDetachedDecals() {
        if (detachedDecals.isEmpty()) return List.of();
        var ids = List.copyOf(detachedDecals);
        detachedDecals.clear();
        return ids;
    }

    private static boolean vacantForDecals(BlockStateData state) {
        var id = state.id();
        return id.isAir() || id.isWater() || ("minecraft".equals(id.namespace()) && "lava".equals(id.path()));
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
        // State variants can have different block IDs. Keep the confirmed binding until
        // the host leaves this cell, just as in the unassembled world.
        if (!previous.isAir() && !attachmentsByCell.isEmpty() && vacantForDecals(normalized)
                && attachmentsByCell.containsKey(cell)) {
            for (var att : attachmentsAt(cell)) {
                if (att.payload() instanceof StickerAttachmentPayload sticker && sticker.fragment() != null
                        && !sticker.fragment().onCarriageBody()) {
                    UUID id = att.attachmentId();
                    detachedDecals.add(id);
                    attachmentsById.remove(id);
                    attachmentCells.remove(id);
                    detachFromCellIndex(cell, id);
                }
            }
        }
        // Bulk edits defer revision changes, but a pick during the edit must see the new footprint.
        if (previous.isAir() != normalized.isAir()) cellBounds = null;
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
}
