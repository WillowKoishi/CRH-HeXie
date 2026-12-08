package dev.hexie.renderer;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * CPU pixel source. The current immutable lease also pins its backing storage for past
 * readers. Producers can stage a new version while {@link #tryAcquire} performs one atomic load.
 */
public final class PixelImageSource implements ImageSource {
    private final AtomicReference<AcquireResult> current = new AtomicReference<>(Status.PENDING);
    private final boolean dynamicSurface;

    public PixelImageSource() {
        this(false);
    }

    public PixelImageSource(boolean dynamicSurface) {
        this.dynamicSurface = dynamicSurface;
    }

    public boolean isDynamicSurface() {
        return dynamicSurface;
    }

    public void publish(long revision, int width, int height, int stride, RowOrder rows, ByteBuffer rgba) {
        ByteBuffer copy = ByteBuffer.allocate(rgba.remaining());
        copy.put(rgba.duplicate()).flip();
        replace(new PixelLease(revision, width, height, stride, rows, Format.SRGB8_ALPHA8, copy, () -> {}), revision);
    }

    /**
     * Zero-copy publish taking ownership of a producer-allocated tight RGBA array
     * ({@code stride = width * 4}, {@link RowOrder#TOP_DOWN}) and advancing revision atomically.
     * Caller MUST NOT mutate {@code rgbaOwned} after publishing.
     */
    public long publishOwned(int width, int height, byte[] rgbaOwned) {
        return publishOwned(width, height, width * 4, RowOrder.TOP_DOWN, rgbaOwned);
    }

    /**
     * Zero-copy publish taking ownership of {@code rgbaOwned} with explicit stride and row order,
     * advancing revision atomically and returning the published revision.
     */
    public long publishOwned(int width, int height, int stride, RowOrder rows, byte[] rgbaOwned) {
        Objects.requireNonNull(rows, "rows");
        Objects.requireNonNull(rgbaOwned, "rgbaOwned");
        ByteBuffer wrapped = ByteBuffer.wrap(rgbaOwned);
        // Validate pixel layout up front before CAS loop.
        if (width <= 0 || height <= 0 || stride < 4L * width
                || wrapped.remaining() < (height - 1L) * stride + 4L * width) {
            throw new IllegalArgumentException("pixel layout");
        }
        AcquireResult updated = current.updateAndGet(old -> {
            long nextRev = Math.max(1L, revision(old) + 1L);
            return new PixelLease(nextRev, width, height, stride, rows,
                    Format.SRGB8_ALPHA8, wrapped.duplicate(), () -> {});
        });
        return revision(updated);
    }

    /**
     * Zero-copy publish taking ownership of {@code rgbaOwned} at an explicit monotonic revision.
     * Caller MUST NOT mutate {@code rgbaOwned} after publishing.
     */
    public void publishOwned(long revision, int width, int height, int stride, RowOrder rows, byte[] rgbaOwned) {
        Objects.requireNonNull(rows, "rows");
        Objects.requireNonNull(rgbaOwned, "rgbaOwned");
        replace(new PixelLease(revision, width, height, stride, rows,
                Format.SRGB8_ALPHA8, ByteBuffer.wrap(rgbaOwned), () -> {}), revision);
    }

    public void remove(long revision) {
        replace(new Removed(revision), revision);
    }

    /** Atomically publishes an {@link ImageSource.Removed} tombstone at the next monotonic revision. */
    public long removeNext() {
        AcquireResult updated = current.updateAndGet(old -> new Removed(Math.max(1L, revision(old) + 1L)));
        return revision(updated);
    }

    /** Latest published or removed revision, or {@code -1L} while {@link Status#PENDING}. */
    public long latestRevision() {
        return revision(current.get());
    }

    /** True iff this image source has been tombstoned with {@link ImageSource.Removed}. */
    public boolean isRemoved() {
        return current.get() instanceof Removed;
    }

    private static long revision(AcquireResult state) {
        if (state instanceof PixelLease pixels) return pixels.revision();
        if (state instanceof Removed removed) return removed.revision();
        return -1L;
    }

    private void replace(AcquireResult next, long version) {
        if (version < 0) throw new IllegalArgumentException("negative image revision");
        current.getAndUpdate(old -> version > revision(old) ? next : old);
    }

    @Override
    public AcquireResult tryAcquire(long knownRevision, ImageCapabilities capabilities) {
        AcquireResult snapshot = current.get();
        if (snapshot == Status.PENDING) return snapshot;
        if (revision(snapshot) == knownRevision) return Status.UNCHANGED;
        if (snapshot instanceof PixelLease lease && !capabilities.formats().contains(lease.format())) {
            return Status.PENDING;
        }
        return snapshot;
    }
}
