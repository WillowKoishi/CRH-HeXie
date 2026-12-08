package willow.train.hexie.consist.sync;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.AttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java API-1 binary v2 codecs for unified Z0 in-carriage ray-pick interactions ({@code C1} / {@code C3} / {@code C8})
 * and carriage-attached typed {@link AttachmentData} ({@link AttachmentPayload}) synchronization.
 *
 * <p>Enforces strict {@link Face} enum ordinal bounds checks, finite hit-coordinate validation,
 * typed {@link CellPayloadBinaryCodec} attachment serialization (zero opaque {@code byte[]} fields),
 * and crash-safe pre-allocation bounds on decode.
 */
public final class CarriageInteractionProtocol {
    public static final int FORMAT_V2 = 2;
    public static final int MAX_ATTACHMENTS = 65_536;
    public static final int MAX_ID_BYTES = 256;

    private CarriageInteractionProtocol() {}

    public static final PacketId INTERACT_C2S = PacketId.hexie("consist_interact");
    public static final PacketId ATTACHMENTS_S2C = PacketId.hexie("consist_attachments");

    public record InteractMsg(
            UUID trainId,
            UUID carriageId,
            Cell localCell,
            Face hitFace,
            Vec localHitPoint,
            boolean offhand,
            boolean sneaking,
            PickSubPart subPart
    ) {
        public InteractMsg {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            Objects.requireNonNull(hitFace, "hitFace");
            Objects.requireNonNull(localHitPoint, "localHitPoint");
            Objects.requireNonNull(subPart, "subPart");
            if (!isFiniteVec(localHitPoint)) {
                throw new IllegalArgumentException("Non-finite localHitPoint: " + localHitPoint);
            }
        }

        public InteractMsg(
                UUID trainId,
                UUID carriageId,
                Cell localCell,
                Face hitFace,
                Vec localHitPoint,
                boolean offhand,
                boolean sneaking) {
            this(trainId, carriageId, localCell, hitFace, localHitPoint, offhand, sneaking, PickSubPart.DEFAULT);
        }
    }

    public record CarriageAttachmentsMsg(
            UUID carriageId,
            long revision,
            List<AttachmentEntry> attachments
    ) {
        public CarriageAttachmentsMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
        }

        public record AttachmentEntry(Cell anchorCell, AttachmentData data) {
            public AttachmentEntry {
                Objects.requireNonNull(anchorCell, "anchorCell");
                Objects.requireNonNull(data, "data");
            }
        }
    }

    public static final PacketCodec<InteractMsg> INTERACT_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(InteractMsg msg) {
            Objects.requireNonNull(msg, "msg");
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(96);
                try (DataOutputStream out = new DataOutputStream(baos)) {
                    out.writeByte(FORMAT_V2);
                    out.writeLong(msg.trainId().getMostSignificantBits());
                    out.writeLong(msg.trainId().getLeastSignificantBits());
                    out.writeLong(msg.carriageId().getMostSignificantBits());
                    out.writeLong(msg.carriageId().getLeastSignificantBits());
                    out.writeInt(msg.localCell().x());
                    out.writeInt(msg.localCell().y());
                    out.writeInt(msg.localCell().z());
                    out.writeByte(msg.hitFace().ordinal());
                    out.writeDouble(msg.localHitPoint().x());
                    out.writeDouble(msg.localHitPoint().y());
                    out.writeDouble(msg.localHitPoint().z());
                    out.writeBoolean(msg.offhand());
                    out.writeBoolean(msg.sneaking());
                    out.writeByte(msg.subPart().ordinal());
                }
                return baos.toByteArray();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public InteractMsg decode(byte[] bytes) {
            if (bytes == null) {
                throw new IllegalArgumentException("Null InteractMsg payload");
            }
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
                int version = in.readUnsignedByte();
                if (version != FORMAT_V2) {
                    throw new IOException("Unsupported InteractMsg format version: " + version);
                }
                UUID trainId = new UUID(in.readLong(), in.readLong());
                UUID carriageId = new UUID(in.readLong(), in.readLong());
                Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
                int faceOrd = in.readUnsignedByte();
                Face[] faces = Face.values();
                if (faceOrd < 0 || faceOrd >= faces.length) {
                    throw new IOException("Invalid Face ordinal: " + faceOrd);
                }
                double hx = in.readDouble();
                double hy = in.readDouble();
                double hz = in.readDouble();
                if (!Double.isFinite(hx) || !Double.isFinite(hy) || !Double.isFinite(hz)) {
                    throw new IOException("Non-finite localHitPoint: (" + hx + ", " + hy + ", " + hz + ")");
                }
                Vec hit = new Vec(hx, hy, hz);
                boolean offhand = in.readBoolean();
                boolean sneaking = in.readBoolean();
                PickSubPart subPart = PickSubPart.DEFAULT;
                int subPartByte = in.read();
                if (subPartByte != -1) {
                    PickSubPart[] parts = PickSubPart.values();
                    if (subPartByte < 0 || subPartByte >= parts.length) {
                        throw new IOException("Invalid PickSubPart ordinal: " + subPartByte);
                    }
                    subPart = parts[subPartByte];
                    if (in.read() != -1) {
                        throw new IOException("Trailing bytes in InteractMsg payload");
                    }
                }
                return new InteractMsg(trainId, carriageId, cell, faces[faceOrd], hit, offhand, sneaking, subPart);
            } catch (IOException | IllegalArgumentException e) {
                throw new IllegalArgumentException("Invalid InteractMsg payload", e);
            }
        }
    };

    public static final PacketCodec<CarriageAttachmentsMsg> ATTACHMENTS_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(CarriageAttachmentsMsg msg) {
            Objects.requireNonNull(msg, "msg");
            if (msg.attachments().size() > MAX_ATTACHMENTS) {
                throw new IllegalArgumentException("Attachment count exceeds max " + MAX_ATTACHMENTS + ": " + msg.attachments().size());
            }
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(256);
                try (DataOutputStream out = new DataOutputStream(baos)) {
                    out.writeByte(FORMAT_V2);
                    out.writeLong(msg.carriageId().getMostSignificantBits());
                    out.writeLong(msg.carriageId().getLeastSignificantBits());
                    out.writeLong(msg.revision());
                    out.writeInt(msg.attachments().size());
                    for (var entry : msg.attachments()) {
                        out.writeInt(entry.anchorCell().x());
                        out.writeInt(entry.anchorCell().y());
                        out.writeInt(entry.anchorCell().z());
                        AttachmentData d = entry.data();
                        out.writeLong(d.attachmentId().getMostSignificantBits());
                        out.writeLong(d.attachmentId().getLeastSignificantBits());
                        writeUtf(out, d.kind().namespace(), MAX_ID_BYTES);
                        writeUtf(out, d.kind().path(), MAX_ID_BYTES);
                        CellPayloadBinaryCodec.writeAttachment(out, d.payload());
                    }
                }
                return baos.toByteArray();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public CarriageAttachmentsMsg decode(byte[] bytes) {
            if (bytes == null) {
                throw new IllegalArgumentException("Null CarriageAttachmentsMsg payload");
            }
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
                int version = in.readUnsignedByte();
                if (version != FORMAT_V2) {
                    throw new IOException("Unsupported CarriageAttachmentsMsg format version: " + version);
                }
                UUID carriageId = new UUID(in.readLong(), in.readLong());
                long rev = in.readLong();
                int count = in.readInt();
                if (count < 0 || count > MAX_ATTACHMENTS) {
                    throw new IOException("Attachment count out of bounds: " + count);
                }
                List<CarriageAttachmentsMsg.AttachmentEntry> list = new ArrayList<>(Math.min(count, 256));
                for (int i = 0; i < count; i++) {
                    Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
                    UUID attId = new UUID(in.readLong(), in.readLong());
                    BlockId kind = new BlockId(readUtf(in, MAX_ID_BYTES), readUtf(in, MAX_ID_BYTES));
                    AttachmentPayload payload = CellPayloadBinaryCodec.readAttachment(in);
                    list.add(new CarriageAttachmentsMsg.AttachmentEntry(
                            cell, new AttachmentData(attId, kind, payload)));
                }
                if (in.read() != -1) {
                    throw new IOException("Trailing bytes in CarriageAttachmentsMsg payload");
                }
                return new CarriageAttachmentsMsg(carriageId, rev, list);
            } catch (IOException | IllegalArgumentException e) {
                throw new IllegalArgumentException("Invalid CarriageAttachmentsMsg payload", e);
            }
        }
    };

    private static boolean isFiniteVec(Vec v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static void writeUtf(DataOutputStream out, String s, int maxBytes) throws IOException {
        byte[] b = Objects.requireNonNull(s, "string").getBytes(StandardCharsets.UTF_8);
        if (b.length > maxBytes) {
            throw new IOException("UTF string exceeds max length " + maxBytes + ": " + b.length);
        }
        out.writeInt(b.length);
        if (b.length > 0) {
            out.write(b);
        }
    }

    private static String readUtf(DataInputStream in, int maxBytes) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxBytes || len > in.available()) {
            throw new IOException("UTF string length out of bounds (max=" + maxBytes + "): " + len);
        }
        if (len == 0) return "";
        byte[] buf = new byte[len];
        in.readFully(buf);
        return new String(buf, StandardCharsets.UTF_8);
    }
}
