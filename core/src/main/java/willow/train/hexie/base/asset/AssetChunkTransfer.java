package willow.train.hexie.base.asset;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import willow.train.hexie.base.network.NetworkChannel;

/**
 * Pure-Java chunked binary splitter and reassembler for transmitting SHA-256 assets over {@link NetworkChannel}.
 * Enforces per-kind size caps, exact chunk indexing, duplicate/out-of-order chunk handling,
 * bounded concurrent transfers, timeout eviction, and final SHA-256 digest verification.
 */
public final class AssetChunkTransfer {
    public static final int DEFAULT_CHUNK_BYTES = 24 * 1024; // 24 KiB safely below NetworkChannel 1 MiB cap
    public static final int MAX_PENDING_TRANSFERS = 64;
    public static final long TRANSFER_TIMEOUT_MS = 60_000L;

    public record Chunk(AssetKind kind, AssetHash expectedHash, int totalSize,
                        int chunkIndex, int totalChunks, byte[] data) {
        public Chunk {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(expectedHash, "expectedHash");
            Objects.requireNonNull(data, "data");
            data = data.clone();
            if (totalSize <= 0 || totalSize > kind.maxBytes()) {
                throw new IllegalArgumentException("Invalid totalSize: " + totalSize);
            }
            if (totalChunks < 1 || chunkIndex < 0 || chunkIndex >= totalChunks) {
                throw new IllegalArgumentException("Invalid chunkIndex " + chunkIndex + "/" + totalChunks);
            }
            if (data.length == 0 || data.length > NetworkChannel.MAX_PAYLOAD_BYTES) {
                throw new IllegalArgumentException("Invalid chunk data length: " + data.length);
            }
        }

        @Override
        public byte[] data() {
            return data.clone();
        }
    }

    public record CompletedAsset(AssetKind kind, AssetHash hash, byte[] bytes) {
        public CompletedAsset {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(hash, "hash");
            Objects.requireNonNull(bytes, "bytes");
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    private static final class Assembly {
        final AssetKind kind;
        final AssetHash expectedHash;
        final int totalSize;
        final int totalChunks;
        final int nominalChunkSize;
        final byte[] buffer;
        final BitSet received;
        int receivedCount;
        long lastActivityMs;

        Assembly(Chunk first, int nominalChunkSize, long nowMs) {
            this.kind = first.kind();
            this.expectedHash = first.expectedHash();
            this.totalSize = first.totalSize();
            this.totalChunks = first.totalChunks();
            this.nominalChunkSize = nominalChunkSize;
            this.buffer = new byte[totalSize];
            this.received = new BitSet(totalChunks);
            this.lastActivityMs = nowMs;
        }
    }

    private final int chunkSize;
    private final LongSupplier clockMs;
    private final Map<AssetHash, Assembly> pending = new HashMap<>();

    public AssetChunkTransfer() {
        this(DEFAULT_CHUNK_BYTES, System::currentTimeMillis);
    }

    public AssetChunkTransfer(int chunkSize, LongSupplier clockMs) {
        if (chunkSize < 1 || chunkSize > NetworkChannel.MAX_PAYLOAD_BYTES - 256) {
            throw new IllegalArgumentException("Invalid chunkSize: " + chunkSize);
        }
        this.chunkSize = chunkSize;
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
    }

    public List<Chunk> split(AssetKind kind, byte[] bytes) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length == 0 || bytes.length > kind.maxBytes()) {
            throw new IllegalArgumentException("Asset size " + bytes.length + " outside (0, " + kind.maxBytes() + "]");
        }
        AssetHash hash = AssetHash.ofBytes(bytes);
        int totalChunks = (int) (((long) bytes.length + (long) chunkSize - 1L) / (long) chunkSize);
        List<Chunk> chunks = new ArrayList<>(totalChunks);
        for (int i = 0; i < totalChunks; i++) {
            int offset = i * chunkSize;
            int len = Math.min(chunkSize, bytes.length - offset);
            byte[] slice = new byte[len];
            System.arraycopy(bytes, offset, slice, 0, len);
            chunks.add(new Chunk(kind, hash, bytes.length, i, totalChunks, slice));
        }
        return List.copyOf(chunks);
    }

    /**
     * Ingest one chunk. Returns the verified {@link CompletedAsset} once all chunks arrive and pass SHA-256 verification.
     * Throws {@link IllegalArgumentException} on inconsistent metadata, out-of-bounds payload, or hash mismatch.
     */
    public synchronized Optional<CompletedAsset> accept(Chunk chunk) {
        Objects.requireNonNull(chunk, "chunk");
        long now = clockMs.getAsLong();
        evictExpiredLocked(now);

        Assembly assembly = pending.get(chunk.expectedHash());
        if (assembly == null) {
            if (pending.size() >= MAX_PENDING_TRANSFERS) {
                throw new IllegalStateException("Too many concurrent asset transfers");
            }
            int expectedTotalChunks = (int) (((long) chunk.totalSize() + (long) chunkSize - 1L) / (long) chunkSize);
            if (chunk.totalChunks() != expectedTotalChunks) {
                throw new IllegalArgumentException("Chunk count mismatch: expected " + expectedTotalChunks + ", got " + chunk.totalChunks());
            }
            assembly = new Assembly(chunk, chunkSize, now);
            pending.put(chunk.expectedHash(), assembly);
        } else {
            if (assembly.kind != chunk.kind() || assembly.totalSize != chunk.totalSize()
                    || assembly.totalChunks != chunk.totalChunks()) {
                pending.remove(chunk.expectedHash());
                throw new IllegalArgumentException("Conflicting chunk header for " + chunk.expectedHash());
            }
        }

        int offset = chunk.chunkIndex() * assembly.nominalChunkSize;
        int expectedLen = Math.min(assembly.nominalChunkSize, assembly.totalSize - offset);
        byte[] data = chunk.data();
        if (data.length != expectedLen) {
            pending.remove(chunk.expectedHash());
            throw new IllegalArgumentException("Unexpected chunk length " + data.length + " != " + expectedLen);
        }

        assembly.lastActivityMs = now;
        if (!assembly.received.get(chunk.chunkIndex())) {
            System.arraycopy(data, 0, assembly.buffer, offset, expectedLen);
            assembly.received.set(chunk.chunkIndex());
            assembly.receivedCount++;
        }

        if (assembly.receivedCount < assembly.totalChunks) {
            return Optional.empty();
        }

        pending.remove(chunk.expectedHash());
        AssetHash actual = AssetHash.ofBytes(assembly.buffer);
        if (!actual.equals(assembly.expectedHash)) {
            throw new IllegalArgumentException("Reassembled asset failed SHA-256 verification: expected "
                    + assembly.expectedHash + ", got " + actual);
        }
        return Optional.of(new CompletedAsset(assembly.kind, actual, assembly.buffer));
    }

    public synchronized int pendingCount() {
        evictExpiredLocked(clockMs.getAsLong());
        return pending.size();
    }

    public synchronized void clear() {
        pending.clear();
    }

    private void evictExpiredLocked(long nowMs) {
        pending.entrySet().removeIf(e -> nowMs - e.getValue().lastActivityMs >= TRANSFER_TIMEOUT_MS);
    }
}
