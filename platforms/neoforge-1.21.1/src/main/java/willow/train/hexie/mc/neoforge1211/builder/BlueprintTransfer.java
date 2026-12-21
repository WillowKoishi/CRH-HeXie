package willow.train.hexie.mc.neoforge1211.builder;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.blueprint.BlueprintTableService.PendingFile;

/** The upload and download directions share a header, an ordered byte stream and a bounded send window. */
abstract class BlueprintTransfer implements AutoCloseable {
    static final int WINDOW = 4;
    private static final int ACK_INTERVAL = 2;
    private static final int MAX_PER_TICK = 4;
    private static final int CHUNK = BuilderNetworkHandlers.STREAM_CHUNK_BYTES;
    private static final int FRAME_HEADER = Long.BYTES + Integer.BYTES * 2;
    private static final long IDLE_TIMEOUT = TimeUnit.SECONDS.toNanos(60);

    final Header header;
    private long lastActivity = System.nanoTime();

    private BlueprintTransfer(Header header) {
        this.header = header;
    }

    final boolean expired(long now) {
        return now - lastActivity > IDLE_TIMEOUT;
    }

    final void touch() {
        lastActivity = System.nanoTime();
    }

    @Override public abstract void close();

    enum Mode { FILE, PREVIEW, DEPLOYMENT }
    enum Progress { IGNORED, PENDING, ACKNOWLEDGE, COMPLETE }
    enum Response { IGNORED, SEND, CANCEL }

    record Header(long id, String fileName, AssetHash hash, long size, int chunkSize, int chunks, Mode mode) {
        Header {
            if (fileName == null || fileName.isBlank() || hash == null || mode == null) {
                throw new IllegalArgumentException("Missing blueprint metadata");
            }
            if (size < 1 || size > CrhArchiveCodec.MAX_ARCHIVE_BYTES || chunkSize < 1
                    || chunkSize > NetworkChannel.MAX_PAYLOAD_BYTES - 1024 || chunks != (size - 1) / chunkSize + 1) {
                throw new IllegalArgumentException("Invalid blueprint transfer dimensions");
            }
        }

        static Header read(long id, DataInputStream in, boolean download) throws IOException {
            String name = in.readUTF();
            AssetHash hash = new AssetHash(in.readUTF());
            long size = in.readLong();
            int chunkSize = in.readInt();
            int chunks = in.readInt();
            // Older downloads sent neither flag or only the preview flag.
            boolean preview = download && in.available() > 0 && in.readBoolean();
            boolean deploy = download && in.available() > 0 && in.readBoolean();
            if (in.available() != 0) throw new IOException("Trailing blueprint header data");
            Mode mode = !preview ? Mode.FILE : deploy ? Mode.DEPLOYMENT : Mode.PREVIEW;
            return new Header(id, name, hash, size, chunkSize, chunks, mode);
        }

        byte[] encode(Integer containerId) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(160);
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeLong(id);
                if (containerId != null) out.writeInt(containerId);
                out.writeUTF(fileName);
                out.writeUTF(hash.hex());
                out.writeLong(size);
                out.writeInt(chunkSize);
                out.writeInt(chunks);
                if (containerId == null) {
                    out.writeBoolean(mode != Mode.FILE);
                    out.writeBoolean(mode == Mode.DEPLOYMENT);
                }
            }
            return bytes.toByteArray();
        }
    }

    static byte[] acknowledgement(long id, int next) {
        return ByteBuffer.allocate(FRAME_HEADER).putLong(id).putInt(next).putInt(next < 0 ? 0 : WINDOW).array();
    }

    static final class Outgoing extends BlueprintTransfer {
        private final FileChannel channel;
        private final byte[] data;
        private int next;
        private int acknowledged;
        private int window;
        private int remaining = MAX_PER_TICK;
        private boolean closed;

        private Outgoing(Header header, FileChannel channel, byte[] data) {
            super(header);
            this.channel = channel;
            this.data = data;
        }

        static Outgoing file(long id, String name, Path source, Mode mode, AssetHash knownHash) throws IOException {
            long length = Files.size(source);
            if (length < 1 || length > CrhArchiveCodec.MAX_ARCHIVE_BYTES) {
                throw new IOException("Invalid blueprint size: " + length);
            }
            AssetHash hash = knownHash == null ? AssetHash.ofFile(source) : knownHash;
            var header = new Header(id, name, hash, length, CHUNK, (int) ((length - 1) / CHUNK + 1), mode);
            return new Outgoing(header, FileChannel.open(source, StandardOpenOption.READ), null);
        }

        static Outgoing memory(long id, String name, byte[] bytes) {
            // The sender may reuse its array before the peer acknowledges the first chunk.
            byte[] data = bytes.clone();
            var header = new Header(id, name, AssetHash.ofBytes(data), data.length, CHUNK,
                    (data.length - 1) / CHUNK + 1, Mode.FILE);
            return new Outgoing(header, null, data);
        }

        Response acknowledge(byte[] packet) {
            if (closed || packet.length != FRAME_HEADER) return Response.IGNORED;
            ByteBuffer ack = ByteBuffer.wrap(packet);
            if (ack.getLong() != header.id) return Response.IGNORED;
            int index = ack.getInt();
            int offered = Math.min(WINDOW, ack.getInt());
            if (index < 0 || offered <= 0) return Response.CANCEL;
            if (index > next || index < acknowledged || (index == acknowledged && offered == window)) {
                return Response.IGNORED;
            }
            acknowledged = index;
            window = offered;
            touch();
            return Response.SEND;
        }

        void beginTick() {
            remaining = MAX_PER_TICK;
        }

        /** ACKs can resume the sender during the same tick, but cannot reset the per-tick budget. */
        boolean pump(Consumer<byte[]> send) throws IOException {
            while (!closed && remaining > 0 && next < header.chunks && next - acknowledged < window) {
                byte[] packet = readChunk(next);
                next++;
                remaining--;
                touch();
                send.accept(packet);
            }
            return closed || next == header.chunks;
        }

        private byte[] readChunk(int index) throws IOException {
            long offset = (long) index * header.chunkSize;
            int length = (int) Math.min(header.chunkSize, header.size - offset);
            // Fill the final packet buffer directly, including the last partial chunk.
            ByteBuffer packet = ByteBuffer.allocate(FRAME_HEADER + length);
            packet.putLong(header.id).putInt(index).putInt(length);
            if (channel == null) {
                packet.put(data, (int) offset, length);
            } else {
                while (packet.hasRemaining()) {
                    int n = channel.read(packet, offset);
                    if (n <= 0) throw new IOException("Cannot read blueprint chunk " + index);
                    offset += n;
                }
            }
            return packet.array();
        }

        @Override public void close() {
            closed = true;
            if (channel != null) {
                try { channel.close(); } catch (IOException ignored) {}
            }
        }
    }

    static final class Incoming extends BlueprintTransfer {
        private final Path temporary;
        private final PendingFile download;
        private final OutputStream stream;
        private final MessageDigest digest;
        private int next;
        private long written;
        private boolean complete;
        private boolean keepPreview;
        private boolean closed;

        /** Only a normal client download has a final destination. Uploads and previews use temporary storage. */
        Incoming(Header header, PendingFile download) throws IOException {
            super(header);
            this.download = download;
            boolean preview = header.mode != Mode.FILE;
            temporary = download != null ? download.path() : Files.createTempFile(
                    preview ? "hexie-bp-preview-" : "hexie-bp-up-", preview ? ".crh" : ".part");
            try {
                // Downloads and previews are verified from disk when published.
                digest = download == null && !preview ? AssetHash.newSha256() : null;
                stream = new BufferedOutputStream(Files.newOutputStream(temporary, StandardOpenOption.WRITE), 64 * 1024);
            } catch (IOException | RuntimeException e) {
                deleteTemporary();
                throw e;
            }
        }

        byte[] ack() {
            return acknowledgement(header.id, next);
        }

        Progress accept(byte[] packet) throws IOException {
            if (closed || complete || packet.length < Long.BYTES) return Progress.IGNORED;
            ByteBuffer in = ByteBuffer.wrap(packet);
            if (in.getLong() != header.id) return Progress.IGNORED;
            if (packet.length < FRAME_HEADER) throw new IOException("Truncated blueprint chunk header");
            int index = in.getInt();
            int length = in.getInt();
            if (index != next) throw new IOException("Unexpected blueprint chunk " + index + ", expected " + next);
            if (length != Math.min(header.chunkSize, header.size - written) || length != in.remaining()) {
                throw new IOException("Invalid blueprint chunk length " + length);
            }
            stream.write(packet, FRAME_HEADER, length);
            if (digest != null) digest.update(packet, FRAME_HEADER, length);
            written += length;
            next++;
            touch();
            if (next < header.chunks) {
                return next % ACK_INTERVAL == 0 || header.chunks - next <= WINDOW
                        ? Progress.ACKNOWLEDGE : Progress.PENDING;
            }
            stream.close();
            if (written != header.size) throw new IOException("Blueprint length mismatch");
            if (digest != null && !AssetHash.ofDigest(digest).equals(header.hash)) {
                throw new IOException("Blueprint checksum mismatch");
            }
            complete = true;
            return Progress.COMPLETE;
        }

        Path verifiedFile() throws IOException {
            if (!complete || closed) throw new IOException("Incomplete blueprint");
            if (download != null) return download.publish(header.hash);
            return temporary;
        }

        Path takePreview() throws IOException {
            if (header.mode == Mode.FILE) throw new IOException("Expected a blueprint preview");
            Path file = verifiedFile();
            CrhArchiveCodec.readVerifiedHeader(file, header.hash);
            file.toFile().deleteOnExit();
            keepPreview = true;
            return file;
        }

        private void deleteTemporary() {
            try {
                if (download != null) download.close();
                else Files.deleteIfExists(temporary);
            } catch (IOException ignored) {}
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            try { stream.close(); } catch (IOException ignored) {}
            if (!keepPreview) deleteTemporary();
        }
    }
}
