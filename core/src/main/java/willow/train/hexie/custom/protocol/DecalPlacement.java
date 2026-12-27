package willow.train.hexie.custom.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import willow.train.hexie.base.text.DisplayText;
import willow.train.hexie.base.network.PacketIO;
import willow.train.hexie.base.network.StreamPacketCodec;
import willow.train.hexie.base.space.payload.DecalFragment;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.sticker.StickerData.*;

/** One click, even if fragments will end up in different chunks or different trains. */
public record DecalPlacement(UUID id, DecalParams image, List<Piece> pieces) {
    // Old packets start with a positive count and use writeUTF for the part name.
    private static final int LONG_PART_NAMES = Integer.MIN_VALUE;

    public record Piece(UUID carriage, Cell owner, Face face, String part, DecalFragment.Mesh mesh) {}

    public DecalPlacement {
        pieces = List.copyOf(pieces);
    }

    public StickerEntry entry(Piece p) {
        return entry(p, 0);
    }

    /** The server supplies one layer for the complete placement, independent of packet order. */
    public StickerEntry entry(Piece p, long layer) {
        return new StickerEntry(UUID.randomUUID(), p.owner, p.face, StickerMode.DECAL, WindowParams.DEFAULT,
                image, 1, new DecalFragment(id, p.part, p.mesh, layer));
    }

    public static final StreamPacketCodec<DecalPlacement> CODEC = new StreamPacketCodec<>("projected image") {
        @Override protected void write(DataOutputStream out, DecalPlacement message) throws IOException {
            out.writeLong(message.id.getMostSignificantBits());
            out.writeLong(message.id.getLeastSignificantBits());
            out.write(HexFormat.of().parseHex(message.image.imageHash()));
            out.writeFloat(message.image.width());
            out.writeFloat(message.image.height());
            out.writeFloat(message.image.rotationDegrees());
            if (message.pieces.isEmpty()) throw new IOException("Empty decal projection");
            boolean longNames = message.pieces.stream().anyMatch(p -> !DisplayText.fitsModifiedUtf(p.part()));
            if (longNames) out.writeInt(LONG_PART_NAMES);
            out.writeInt(message.pieces.size());
            for (Piece piece : message.pieces) {
                out.writeBoolean(piece.carriage != null);
                if (piece.carriage != null) {
                    out.writeLong(piece.carriage.getMostSignificantBits());
                    out.writeLong(piece.carriage.getLeastSignificantBits());
                }
                out.writeInt(piece.owner.x());
                out.writeInt(piece.owner.y());
                out.writeInt(piece.owner.z());
                out.writeByte(piece.face.ordinal());
                if (longNames) PacketIO.writeString(out, piece.part);
                else out.writeUTF(piece.part);
                piece.mesh.write(out);
            }
        }

        @Override protected DecalPlacement read(DataInputStream in) throws IOException {
            UUID id = new UUID(in.readLong(), in.readLong());
            byte[] digest = new byte[32];
            in.readFully(digest);
            var params = new DecalParams(HexFormat.of().formatHex(digest),
                    in.readFloat(), in.readFloat(), in.readFloat(), 0, 0);
            int count = in.readInt();
            boolean longNames = count == LONG_PART_NAMES;
            if (longNames) count = in.readInt();
            // At least one triangle with three vertices plus the owner and mesh headers.
            int minimum = 1 + 12 + 1 + (longNames ? 4 : 2) + 8 + 3 * 16 + 3 * 2;
            if (count < 1 || count > in.available() / minimum) throw new IOException("Invalid decal piece count");
            var pieces = new ArrayList<Piece>(Math.min(count, 256));
            Face[] faces = Face.values();
            for (int i = 0; i < count; i++) {
                UUID carriage = in.readBoolean() ? new UUID(in.readLong(), in.readLong()) : null;
                Cell owner = new Cell(in.readInt(), in.readInt(), in.readInt());
                int face = in.readUnsignedByte();
                String part = longNames ? PacketIO.readString(in) : in.readUTF();
                if (face >= faces.length) throw new IOException("Invalid decal owner");
                pieces.add(new Piece(carriage, owner, faces[face], part, DecalFragment.Mesh.read(in)));
            }
            return new DecalPlacement(id, params, pieces);
        }
    };
}
