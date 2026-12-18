package dev.hexie.renderer.parse;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32C;

/**
 * One append-only payload file and a compact directory shared by indexed and compiled meshes.
 * Only the directory is scanned on open. Payloads are fetched by position on demand.
 */
final class MeshPack implements AutoCloseable {
    static final String DATA = "meshes-v1.hxdata";
    static final String INDEX = "meshes-v1.hxindex";
    // kind, hash (128 bits), offset, length, payload CRC32C, directory record CRC32C
    static final int RECORD_BYTES = 40;

    private record Key(int kind, long h1, long h2) {}
    record Entry(long offset, int length, int crc) {}
    // The checksum only selects candidates. Never alias different bytes, even on a CRC collision.
    private record Payload(int length, int crc) {}
    private final Map<Payload, Entry> payloads = new HashMap<>();
    private final java.util.Set<Integer> kinds = ConcurrentHashMap.newKeySet();

    private final Path root;
    private final ConcurrentHashMap<Key, Entry> entries = new ConcurrentHashMap<>();
    private volatile boolean opened;
    private FileChannel data;
    private FileChannel index;
    private long scanned;
    private boolean writable;
    private boolean closed;

    MeshPack(Path root) {
        this.root = root;
    }

    synchronized void open() {
        if (opened || closed) return;
        try {
            try {
                Files.createDirectories(root);
                data = openFile(DATA);
                index = openFile(INDEX);
                writable = true;
            } catch (IOException | SecurityException denied) {
                closeChannels();
                data = FileChannel.open(root.resolve(DATA), StandardOpenOption.READ);
                index = FileChannel.open(root.resolve(INDEX), StandardOpenOption.READ);
            }
            scanDirectory();
        } catch (IOException | SecurityException unavailable) {
            closeChannels();
        }
        opened = true;
    }

    private FileChannel openFile(String name) throws IOException {
        return FileChannel.open(root.resolve(name), StandardOpenOption.CREATE,
                StandardOpenOption.READ, StandardOpenOption.WRITE);
    }

    private void scanDirectory() throws IOException {
        long end = index.size();
        end -= end % RECORD_BYTES;
        if (scanned >= end) return;
        long dataSize = data.size();
        ByteBuffer block = ByteBuffer.allocate((int) Math.min(1024L * RECORD_BYTES, end - scanned))
                .order(ByteOrder.LITTLE_ENDIAN);
        while (scanned < end) {
            block.clear().limit((int) Math.min(block.capacity(), end - scanned));
            readFully(index, block, scanned);
            while (block.hasRemaining()) {
                int start = block.position();
                int kind = block.getInt();
                long h1 = block.getLong(), h2 = block.getLong(), offset = block.getLong();
                int length = block.getInt(), crc = block.getInt(), recordCrc = block.getInt();
                scanned += RECORD_BYTES;
                if (length <= 0 || offset < 0 || offset > dataSize - length
                        || checksum(block.array(), start, RECORD_BYTES - 4) != recordCrc) continue;
                remember(new Key(kind, h1, h2), new Entry(offset, length, crc));
            }
        }
    }

    private void remember(Key key, Entry entry) {
        payloads.put(new Payload(entry.length, entry.crc), entry);
        entries.put(key, entry);
        kinds.add(key.kind);
    }

    boolean hasKind(int kind) {
        if (!opened) open();
        return kinds.contains(kind);
    }
    // A validated directory record identifies one immutable payload for the lifetime of this pack.
    // Different model IDs may point at it. The caller can skip both the read and the decode on a hit.
    Entry payloadId(int kind, long h1, long h2) {
        if (!opened) open();
        return entries.get(new Key(kind, h1, h2));
    }

    private boolean sameBytes(Entry candidate, byte[] raw) throws IOException {
        ByteBuffer block = ByteBuffer.allocate(Math.min(raw.length, 64 * 1024));
        for (int pos = 0; pos < raw.length; pos += block.limit()) {
            block.clear().limit(Math.min(block.capacity(), raw.length - pos));
            readFully(data, block, candidate.offset + pos);
            if (!java.util.Arrays.equals(block.array(), 0, block.limit(), raw, pos, pos + block.limit())) {
                return false;
            }
        }
        return true;
    }

    byte[] read(int kind, long h1, long h2, long maxBytes) {
        if (!opened) open();
        Key key = new Key(kind, h1, h2);
        Entry entry = entries.get(key);
        FileChannel source = data;
        if (entry == null || source == null || entry.length > maxBytes) return null;
        try {
            byte[] raw = new byte[entry.length];
            readFully(source, ByteBuffer.wrap(raw), entry.offset);
            if (checksum(raw, 0, raw.length) == entry.crc) return raw;
            // A later successful rebuild can append a replacement without touching other meshes.
            entries.remove(key, entry);
        } catch (IOException ignored) {
            // The caller can still use a legacy file or build the mesh in memory.
        }
        return null;
    }

    Entry append(int kind, long h1, long h2, byte[] raw) throws IOException {
        return append(new Key(kind, h1, h2), raw, null);
    }

    Entry link(int kind, long h1, long h2, Entry verified) throws IOException {
        return append(new Key(kind, h1, h2), null, verified);
    }

    synchronized Entry matchingPayload(byte[] raw) throws IOException {
        if (!opened) open();
        if (closed || !writable) return null;
        return matchingPayload(raw, checksum(raw, 0, raw.length));
    }

    private Entry matchingPayload(byte[] raw, int crc) throws IOException {
        Entry candidate = payloads.get(new Payload(raw.length, crc));
        return candidate != null && sameBytes(candidate, raw) ? candidate : null;
    }

    private synchronized Entry append(Key key, byte[] raw, Entry verified) throws IOException {
        if (!opened) open();
        if (!writable || closed || entries.containsKey(key)) return null;
        // Serialize writers across game processes without locking the readable directory bytes.
        try (var lock = index.lock(Long.MAX_VALUE - 1, 1, false)) {
            scanDirectory();
            if (entries.containsKey(key)) return null;
            Entry entry = verified != null ? verified : storePayload(raw);
            ByteBuffer record = ByteBuffer.allocate(RECORD_BYTES).order(ByteOrder.LITTLE_ENDIAN);
            record.putInt(key.kind).putLong(key.h1).putLong(key.h2);
            record.putLong(entry.offset).putInt(entry.length).putInt(entry.crc);
            record.putInt(checksum(record.array(), 0, RECORD_BYTES - 4)).flip();
            // Publish last. An interrupted write leaves unreferenced bytes or a partial directory tail.
            writeFully(index, record, scanned);
            scanned += RECORD_BYTES;
            remember(key, entry);
            return entry;
        }
    }

    private Entry storePayload(byte[] raw) throws IOException {
        int crc = checksum(raw, 0, raw.length);
        Entry candidate = matchingPayload(raw, crc);
        if (candidate != null) return candidate;
        long offset = data.size();
        writeFully(data, ByteBuffer.wrap(raw), offset);
        return new Entry(offset, raw.length, crc);
    }

    private static int checksum(byte[] bytes, int offset, int length) {
        CRC32C crc = new CRC32C();
        crc.update(bytes, offset, length);
        return (int) crc.getValue();
    }

    private static void readFully(FileChannel file, ByteBuffer buffer, long offset) throws IOException {
        while (buffer.hasRemaining()) {
            if (file.read(buffer, offset + buffer.position()) <= 0) throw new IOException("Incomplete mesh record");
        }
        buffer.flip();
    }

    private static void writeFully(FileChannel file, ByteBuffer buffer, long offset) throws IOException {
        while (buffer.hasRemaining()) {
            if (file.write(buffer, offset + buffer.position()) <= 0) throw new IOException("Incomplete mesh write");
        }
    }

    private void closeChannels() {
        writable = false;
        try { if (data != null) data.close(); } catch (IOException ignored) {}
        try { if (index != null) index.close(); } catch (IOException ignored) {}
        data = null;
        index = null;
    }

    @Override public synchronized void close() {
        closed = true;
        closeChannels();
        entries.clear();
        payloads.clear();
        kinds.clear();
    }
}
