package willow.train.hexie.consist.sync;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;

/**
 * Pure-Java binary v2 codec for persistent client carriage block snapshots ({@code .hxcar}).
 *
 * <p>Stores strictly static carriage block cells (encoded via typed {@link BodyCells} v2 /
 * {@code CellPayloadBinaryCodec}, zero SNBT) and typed carriage attachments (encoded via
 * {@link CarriageInteractionProtocol#ATTACHMENTS_CODEC} v2 / {@code CellPayloadBinaryCodec})
 * keyed by {@code carriageId} + {@code contentRevision} — NEVER stores motion, world pose,
 * speed, or animation state.
 *
 * <p>Legacy v1 SNBT {@code .hxcar} files fail the {@link #FORMAT_VERSION} ({@code 2}) check and
 * return {@link Optional#empty()} cleanly so disk stores can quarantine/self-heal seamlessly.
 */
public final class PersistentCarriageBlockCodec {
    public static final int MAGIC = 0x48585043; // "HXPC"
    public static final int FORMAT_VERSION = 2;
    public static final int FORMAT_V2 = FORMAT_VERSION;
    public static final int MAX_CELL_BYTES = 16 * 1024 * 1024;
    public static final int MAX_ATTACHMENT_BYTES = 16 * 1024 * 1024;

    private static final int MIN_HEADER_BYTES = 37; // magic(4) + ver(4) + uuid(16) + rev(8) + cellLen(4) + hasAtt(1)

    public record Record(
            UUID carriageId,
            long contentRevision,
            Map<Cell, BlockStateData> cells,
            Optional<CarriageAttachmentsMsg> attachments
    ) {
        public Record {
            Objects.requireNonNull(carriageId, "carriageId");
            if (contentRevision < 0L) {
                throw new IllegalArgumentException("Negative contentRevision: " + contentRevision);
            }
            cells = cells == null ? Map.of() : Map.copyOf(cells);
            attachments = attachments == null ? Optional.empty() : attachments;
            if (attachments.isPresent() && !carriageId.equals(attachments.get().carriageId())) {
                throw new IllegalArgumentException(
                        "Attachment carriageId mismatch: expected " + carriageId + ", got " + attachments.get().carriageId());
            }
        }
    }

    private PersistentCarriageBlockCodec() {}

    /** Peeks the format version integer if {@code bytes} begins with a valid {@link #MAGIC} header. */
    public static OptionalInt peekFormatVersion(byte[] bytes) {
        if (bytes == null || bytes.length < 8) return OptionalInt.empty();
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes, 0, 8))) {
            if (in.readInt() != MAGIC) return OptionalInt.empty();
            return OptionalInt.of(in.readInt());
        } catch (IOException ignored) {
            return OptionalInt.empty();
        }
    }

    public static byte[] encode(Record record) {
        Objects.requireNonNull(record, "record");
        byte[] cellBytes = BodyCells.encode(record.cells());
        if (cellBytes.length > MAX_CELL_BYTES) {
            throw new IllegalArgumentException("Encoded carriage cells exceed max size: " + cellBytes.length);
        }
        byte[] attBytes = record.attachments()
                .map(CarriageInteractionProtocol.ATTACHMENTS_CODEC::encode)
                .orElse(null);
        if (attBytes != null && attBytes.length > MAX_ATTACHMENT_BYTES) {
            throw new IllegalArgumentException("Encoded carriage attachments exceed max size: " + attBytes.length);
        }

        var baos = new ByteArrayOutputStream(cellBytes.length + (attBytes != null ? attBytes.length : 0) + 64);
        try (var out = new DataOutputStream(baos)) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeLong(record.carriageId().getMostSignificantBits());
            out.writeLong(record.carriageId().getLeastSignificantBits());
            out.writeLong(record.contentRevision());
            out.writeInt(cellBytes.length);
            out.write(cellBytes);
            if (attBytes != null) {
                out.writeBoolean(true);
                out.writeInt(attBytes.length);
                out.write(attBytes);
            } else {
                out.writeBoolean(false);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return baos.toByteArray();
    }

    public static Optional<Record> decode(byte[] bytes) {
        if (bytes == null || bytes.length < MIN_HEADER_BYTES) return Optional.empty();
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != MAGIC) return Optional.empty();
            if (in.readInt() != FORMAT_VERSION) return Optional.empty();
            UUID carriageId = new UUID(in.readLong(), in.readLong());
            long contentRevision = in.readLong();
            if (contentRevision < 0L) return Optional.empty();
            int cellLen = in.readInt();
            if (cellLen < 0 || cellLen > MAX_CELL_BYTES || cellLen > in.available()) {
                throw new EOFException("Invalid cell byte length: " + cellLen);
            }
            byte[] cellBytes = new byte[cellLen];
            in.readFully(cellBytes);
            Map<Cell, BlockStateData> cells = BodyCells.decode(cellBytes);

            Optional<CarriageAttachmentsMsg> attachments = Optional.empty();
            if (in.readBoolean()) {
                int attLen = in.readInt();
                if (attLen < 0 || attLen > MAX_ATTACHMENT_BYTES || attLen > in.available()) {
                    throw new EOFException("Invalid attachment byte length: " + attLen);
                }
                byte[] attBytes = new byte[attLen];
                in.readFully(attBytes);
                CarriageAttachmentsMsg decodedAtt = CarriageInteractionProtocol.ATTACHMENTS_CODEC.decode(attBytes);
                if (!carriageId.equals(decodedAtt.carriageId())) {
                    return Optional.empty();
                }
                attachments = Optional.of(decodedAtt);
            }
            if (in.read() != -1) return Optional.empty();
            return Optional.of(new Record(carriageId, contentRevision, cells, attachments));
        } catch (IOException | IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }
}
