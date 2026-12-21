package willow.train.hexie.base.space;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Pose;

/** Shares reads and bulk-edit boundaries while keeping all writes explicit in each view. */
public abstract class BlockSpaceView implements BlockSpace {
    final BlockSpace delegate;

    BlockSpaceView(BlockSpace delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override public UUID spaceId() { return delegate.spaceId(); }
    @Override public boolean isCarriageSpace() { return delegate.isCarriageSpace(); }
    @Override public boolean isStaticWorld() { return delegate.isStaticWorld(); }
    @Override public long revision() { return delegate.revision(); }
    @Override public Pose worldPose() { return delegate.worldPose(); }
    @Override public boolean inBounds(Cell cell) { return delegate.inBounds(cell); }
    @Override public BlockStateData getBlock(Cell cell) { return delegate.getBlock(cell); }
    @Override public Collection<AttachmentData> attachmentsAt(Cell cell) { return delegate.attachmentsAt(cell); }
    @Override public Optional<AttachmentData> attachment(UUID attachmentId) { return delegate.attachment(attachmentId); }
    @Override public Collection<Cell> enumeratedCells() { return delegate.enumeratedCells(); }

    @Override
    public void runBulkStructureEdit(Runnable edit) {
        delegate.runBulkStructureEdit(edit);
    }

    @Override
    public List<TouchingAttachment> touchingAttachmentsOutside(Collection<Cell> capturedCells) {
        return delegate.touchingAttachmentsOutside(capturedCells);
    }

    @Override
    public List<TouchingAttachment> touchingAttachmentsOutside(AABB region) {
        return delegate.touchingAttachmentsOutside(region);
    }
}
