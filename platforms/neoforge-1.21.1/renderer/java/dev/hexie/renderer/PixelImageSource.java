package dev.hexie.renderer;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Publication is atomic. A new frame may replace the current one while readers still hold the old pixels. */
public final class PixelImageSource implements ImageSource {
    private record Snapshot(AcquireResult value, Storage storage) {
        long revision() {
            if (value instanceof PixelLease pixels) return pixels.revision();
            if (value instanceof Removed removed) return removed.revision();
            return -1;
        }
    }

    /** One pin belongs to the publisher until it swaps out this frame, plus one pin per reader. */
    private static final class Storage {
        final byte[] pixels;
        final AtomicReference<byte[]> spare;
        final AtomicInteger pins = new AtomicInteger(1);

        Storage(byte[] pixels, AtomicReference<byte[]> spare) {
            this.pixels = pixels;
            this.spare = spare;
        }

        boolean pin() {
            int count;
            do {
                count = pins.get();
                if (count == 0) return false;
            } while (!pins.compareAndSet(count, count + 1));
            return true;
        }

        void release() {
            if (pins.decrementAndGet() == 0) spare.compareAndSet(null, pixels);
        }

        PixelLease acquire(PixelLease frame) {
            var released = new AtomicBoolean();
            return new PixelLease(frame.revision(), frame.width(), frame.height(), frame.stride(),
                    frame.rows(), frame.format(), frame.pixels(), () -> {
                        if (released.compareAndSet(false, true)) release();
                    });
        }
    }

    private static final Snapshot PENDING = new Snapshot(Status.PENDING, null);
    private static final Runnable NO_RELEASE = () -> {};
    private final AtomicReference<Snapshot> current = new AtomicReference<>(PENDING);
    private final AtomicReference<byte[]> spare;

    public PixelImageSource() {
        this(false);
    }

    public PixelImageSource(boolean dynamicSurface) {
        spare = dynamicSurface ? new AtomicReference<>() : null;
    }

    @Override
    public boolean isDynamicSurface() {
        return spare != null;
    }

    public void publish(long revision, int width, int height, int stride, RowOrder rows, ByteBuffer rgba) {
        ByteBuffer copy = ByteBuffer.allocate(rgba.remaining());
        copy.put(rgba.duplicate()).flip();
        replace(lease(revision, width, height, stride, rows, copy), revision);
    }

    /**
     * Draw a complete top-down frame. The array belongs to the source and is writable only during the call.
     * A dynamic source keeps at most one idle array, and reuses it only after the last lease is released.
     */
    public long publishFrame(int width, int height, Consumer<byte[]> draw) {
        int size = rgbaBytes(width, height);
        byte[] pixels = spare == null ? null : spare.getAndSet(null);
        if (pixels == null || pixels.length != size) pixels = new byte[size];
        draw.accept(pixels);
        Storage storage = spare == null ? null : new Storage(pixels, spare);
        return publishNext(width, height, width * 4, RowOrder.TOP_DOWN, ByteBuffer.wrap(pixels), storage);
    }

    static int rgbaBytes(int width, int height) {
        if (width <= 0 || height <= 0 || (long) width * height > Integer.MAX_VALUE / 4) {
            throw new IllegalArgumentException("Invalid RGBA dimensions");
        }
        return width * height * 4;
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
        return publishNext(width, height, stride, rows, ByteBuffer.wrap(rgbaOwned), null);
    }

    private long publishNext(int width, int height, int stride, RowOrder rows, ByteBuffer pixels, Storage storage) {
        while (true) {
            var previous = current.get();
            long revision = Math.max(1L, previous.revision() + 1L);
            var frame = lease(revision, width, height, stride, rows, pixels);
            if (swap(previous, new Snapshot(frame, storage))) return revision;
        }
    }

    /**
     * Zero-copy publish taking ownership of {@code rgbaOwned} at an explicit monotonic revision.
     * Caller MUST NOT mutate {@code rgbaOwned} after publishing.
     */
    public void publishOwned(long revision, int width, int height, int stride, RowOrder rows, byte[] rgbaOwned) {
        replace(lease(revision, width, height, stride, rows, ByteBuffer.wrap(rgbaOwned)), revision);
    }

    private static PixelLease lease(long revision, int width, int height, int stride, RowOrder rows, ByteBuffer pixels) {
        return new PixelLease(revision, width, height, stride, Objects.requireNonNull(rows),
                Format.SRGB8_ALPHA8, pixels, NO_RELEASE);
    }

    public void remove(long revision) {
        replace(new Removed(revision), revision);
    }

    public long removeNext() {
        while (true) {
            var previous = current.get();
            long revision = Math.max(1L, previous.revision() + 1L);
            if (swap(previous, new Snapshot(new Removed(revision), null))) return revision;
        }
    }

    public long latestRevision() {
        return current.get().revision();
    }

    public boolean isRemoved() {
        return current.get().value instanceof Removed;
    }

    private void replace(AcquireResult value, long revision) {
        if (revision < 0) throw new IllegalArgumentException("negative image revision");
        var next = new Snapshot(value, null);
        Snapshot previous;
        do {
            previous = current.get();
            if (revision <= previous.revision()) return;
        } while (!swap(previous, next));
    }

    private boolean swap(Snapshot previous, Snapshot next) {
        if (!current.compareAndSet(previous, next)) return false;
        if (previous.storage != null) previous.storage.release();
        if (spare != null && next.value instanceof Removed) spare.set(null);
        return true;
    }

    @Override
    public AcquireResult tryAcquire(long knownRevision, ImageCapabilities capabilities) {
        while (true) {
            var snapshot = current.get();
            if (snapshot == PENDING) return Status.PENDING;
            if (snapshot.revision() == knownRevision) return Status.UNCHANGED;
            if (!(snapshot.value instanceof PixelLease pixels)) return snapshot.value;
            if (!capabilities.formats().contains(pixels.format())) return Status.PENDING;
            if (snapshot.storage == null) return pixels;
            if (snapshot.storage.pin()) return snapshot.storage.acquire(pixels);
            // Publication retired this snapshot between the load and the pin. Retry with the new one.
        }
    }
}
