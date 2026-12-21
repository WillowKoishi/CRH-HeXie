package willow.train.hexie.base.space;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Bounded {@link BlockSpace} view restricting enumeration and block writes to an explicit cell set
 * (e.g. a statically discovered carriage in a Minecraft world or a single running carriage).
 */
public final class ScopedBlockSpace extends BlockSpaceView {
    private final Set<Cell> scopedCells;
    private final List<Cell> enumerated;

    public ScopedBlockSpace(BlockSpace delegate, Collection<Cell> scopedCells) {
        super(delegate);
        this.scopedCells = scopedCells == null ? Set.of() : Set.copyOf(scopedCells);
        this.enumerated = List.copyOf(this.scopedCells);
    }

    public BlockSpace delegate() {
        return delegate;
    }

    public Set<Cell> scopedCells() {
        return scopedCells;
    }

    @Override public boolean inBounds(Cell cell) { return cell != null && scopedCells.contains(cell) && delegate.inBounds(cell); }

    @Override
    public boolean setBlock(Cell cell, BlockStateData state) {
        if (cell == null || !scopedCells.contains(cell)) return false;
        return delegate.setBlock(cell, state);
    }

    @Override
    public boolean setBlock(Cell cell, BlockStateData state, WriteMode mode) {
        Objects.requireNonNull(mode, "mode");
        if (cell == null || !scopedCells.contains(cell)) return false;
        return delegate.setBlock(cell, state, mode);
    }

    @Override
    public boolean removeBlock(Cell cell) {
        if (cell == null || !scopedCells.contains(cell)) return false;
        return delegate.removeBlock(cell);
    }

    @Override
    public boolean removeBlock(Cell cell, WriteMode mode) {
        Objects.requireNonNull(mode, "mode");
        if (cell == null || !scopedCells.contains(cell)) return false;
        return delegate.removeBlock(cell, mode);
    }

    @Override public void putAttachment(Cell cell, AttachmentData attachment) { delegate.putAttachment(cell, attachment); }
    @Override public boolean removeAttachment(UUID attachmentId) { return delegate.removeAttachment(attachmentId); }

    @Override
    public Collection<Cell> enumeratedCells() {
        return enumerated;
    }
}
