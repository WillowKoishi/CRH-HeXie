package willow.train.hexie.base.space;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Pose;

/**
 * API-3: Unified read/write block-and-attachment space covering both static Minecraft worlds
 * and running {@code consist} carriage local spaces. Carbody, signage, builder, and custom tools
 * operate exclusively through this interface so static and moving vehicles share one implementation.
 */
public interface BlockSpace {

    /**
     * Block write semantics for {@link #setBlock(Cell, BlockStateData, WriteMode)} and
     * {@link #removeBlock(Cell, WriteMode)}.
     */
    enum WriteMode {
        /** Standard gameplay mutation triggering normal neighbor/shape/block-entity updates. */
        NORMAL,
        /**
         * Raw bulk structure move/clear/expand matching {@code CarriageWorldBlocks}:
         * suppresses item drops, multi-block cascade teardowns, and intermediate neighbor updates
         * (MC flag 18 {@code UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE} + prior BE removal + waterlogged
         * handling), paired with {@link #runBulkStructureEdit(Runnable)} for delayed notifications.
         */
        STRUCTURE_RAW
    }

    /**
     * Attachment anchored outside a captured region whose geometry/footprint touches a cell inside
     * the region (e.g. an offset Free Sticker extending across a capture boundary).
     *
     * @param hostCell           re-anchored cell inside the captured region
     * @param originalAnchorCell original anchor cell outside the captured region (for removal/rollback)
     * @param attachment         re-anchored attachment data
     */
    record TouchingAttachment(Cell hostCell, Cell originalAnchorCell, AttachmentData attachment) {
        public TouchingAttachment {
            Objects.requireNonNull(hostCell, "hostCell");
            Objects.requireNonNull(originalAnchorCell, "originalAnchorCell");
            Objects.requireNonNull(attachment, "attachment");
        }

        public TouchingAttachment(Cell hostCell, AttachmentData attachment) {
            this(hostCell, hostCell, attachment);
        }

        /** Alias for {@link #hostCell()} (re-anchored cell inside the captured region). */
        public Cell capturedAnchor() {
            return hostCell;
        }

        /** Alias for {@link #originalAnchorCell()} (original world anchor outside the captured region). */
        public Cell originalWorldAnchor() {
            return originalAnchorCell;
        }
    }

    int MAX_TOUCHING_REGION_CELLS = 65_536;

    UUID spaceId();

    boolean isCarriageSpace();

    default boolean isStaticWorld() {
        return !isCarriageSpace();
    }

    long revision();

    /** World transform of this space; identity for static world spaces, live body pose for moving carriages. */
    Pose worldPose();

    boolean inBounds(Cell cell);

    BlockStateData getBlock(Cell cell);

    boolean setBlock(Cell cell, BlockStateData state);

    /**
     * Writes {@code state} at {@code cell} using the requested {@link WriteMode}.
     * Defaults to {@link #setBlock(Cell, BlockStateData)} for in-memory carriage spaces.
     */
    default boolean setBlock(Cell cell, BlockStateData state, WriteMode mode) {
        Objects.requireNonNull(mode, "mode");
        return setBlock(cell, state);
    }

    default boolean removeBlock(Cell cell) {
        return setBlock(cell, BlockStateData.AIR);
    }

    default boolean removeBlock(Cell cell, WriteMode mode) {
        Objects.requireNonNull(mode, "mode");
        return setBlock(cell, BlockStateData.AIR, mode);
    }

    /**
     * Wraps a multi-cell structure install/clear/rollback batch so static world adapters can
     * suppress multi-block teardown cascades during two-phase writes and flush delayed neighbor
     * notifications once after the batch finishes.
     */
    default void runBulkStructureEdit(Runnable edit) {
        Objects.requireNonNull(edit, "edit").run();
    }

    Collection<AttachmentData> attachmentsAt(Cell cell);

    Optional<AttachmentData> attachment(UUID attachmentId);

    void putAttachment(Cell cell, AttachmentData attachment);

    boolean removeAttachment(UUID attachmentId);

    /** Finite set of cells owned or scoped by this space (carriage cells or bounded world discovery). */
    default Collection<Cell> enumeratedCells() {
        return List.of();
    }

    /**
     * Returns attachments anchored outside {@code capturedCells} whose cells or planes touch
     * {@code capturedCells}, each preserving both its re-anchored {@link TouchingAttachment#hostCell()}
     * inside {@code capturedCells} and its {@link TouchingAttachment#originalAnchorCell()} outside.
     */
    default List<TouchingAttachment> touchingAttachmentsOutside(Collection<Cell> capturedCells) {
        return List.of();
    }

    /**
     * Returns attachments anchored outside {@code region} whose cells or planes touch {@code region}.
     * Defaults to expanding bounded integer cells inside {@code region} (up to {@link #MAX_TOUCHING_REGION_CELLS})
     * and delegating to {@link #touchingAttachmentsOutside(Collection)}.
     */
    default List<TouchingAttachment> touchingAttachmentsOutside(AABB region) {
        if (region == null) {
            return List.of();
        }
        double minX = region.minX();
        double minY = region.minY();
        double minZ = region.minZ();
        double maxX = region.maxX();
        double maxY = region.maxY();
        double maxZ = region.maxZ();
        if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)) {
            return List.of();
        }
        int ix0 = (int) Math.floor(minX);
        int iy0 = (int) Math.floor(minY);
        int iz0 = (int) Math.floor(minZ);
        int ix1 = (int) Math.ceil(maxX) - 1;
        int iy1 = (int) Math.ceil(maxY) - 1;
        int iz1 = (int) Math.ceil(maxZ) - 1;
        if (ix1 < ix0 || iy1 < iy0 || iz1 < iz0) {
            return List.of();
        }
        long dx = (long) ix1 - ix0 + 1L;
        long dy = (long) iy1 - iy0 + 1L;
        long dz = (long) iz1 - iz0 + 1L;
        if (dx <= 0L || dy <= 0L || dz <= 0L
                || dx > MAX_TOUCHING_REGION_CELLS
                || dy > MAX_TOUCHING_REGION_CELLS
                || dz > MAX_TOUCHING_REGION_CELLS
                || dx * dy > MAX_TOUCHING_REGION_CELLS
                || dx * dy * dz > MAX_TOUCHING_REGION_CELLS) {
            return List.of();
        }
        Set<Cell> cells = new LinkedHashSet<>((int) (dx * dy * dz));
        for (int x = ix0; x <= ix1; x++) {
            for (int y = iy0; y <= iy1; y++) {
                for (int z = iz0; z <= iz1; z++) {
                    cells.add(new Cell(x, y, z));
                }
            }
        }
        return touchingAttachmentsOutside(cells);
    }
}
