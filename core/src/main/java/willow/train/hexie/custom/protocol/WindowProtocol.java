package willow.train.hexie.custom.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.StreamPacketCodec;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/** Bounded, ordered sash operations. A drag never accepts a replacement sticker or mesh. */
public final class WindowProtocol {
    private WindowProtocol() {}

    public record Target(String dimension, UUID carriage, UUID id, Cell cell, Face face, long revision) {
        public Target {
            if (dimension.isBlank() || dimension.length() > 256) throw new IllegalArgumentException("dimension");
        }
    }
    public record Drag(Target target, boolean outer, float value, Vec hit, long sequence, boolean release) {
        public Drag {
            check(value);
            if (!Double.isFinite(hit.lengthSquared()) || sequence <= 0) throw new IllegalArgumentException("drag");
        }
    }
    public record Opening(Target target, float inner, float outer, long sequence, boolean busy) {
        public Opening { check(inner); check(outer); }
    }

    private static void check(float value) {
        if (!(value >= 0 && value <= 1)) throw new IllegalArgumentException("opening");
    }

    private static void uuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID uuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void target(DataOutputStream out, Target t) throws IOException {
        out.writeUTF(t.dimension());
        out.writeBoolean(t.carriage() != null);
        if (t.carriage() != null) uuid(out, t.carriage());
        uuid(out, t.id());
        out.writeInt(t.cell().x());
        out.writeInt(t.cell().y());
        out.writeInt(t.cell().z());
        out.writeByte(t.face().ordinal());
        out.writeLong(t.revision());
    }

    private static Target target(DataInputStream in) throws IOException {
        if (in.available() > 1024) throw new IOException("oversized window packet");
        String dim = in.readUTF();
        UUID car = in.readBoolean() ? uuid(in) : null;
        UUID id = uuid(in);
        Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
        int face = in.readUnsignedByte();
        if (face >= Face.values().length) throw new IOException("window face");
        return new Target(dim, car, id, cell, Face.values()[face], in.readLong());
    }

    public static final PacketCodec<Drag> DRAG = new StreamPacketCodec<>("window drag") {
        @Override protected void write(DataOutputStream out, Drag d) throws IOException {
            target(out, d.target());
            out.writeBoolean(d.outer());
            out.writeFloat(d.value());
            out.writeDouble(d.hit().x());
            out.writeDouble(d.hit().y());
            out.writeDouble(d.hit().z());
            out.writeLong(d.sequence());
            out.writeBoolean(d.release());
        }
        @Override protected Drag read(DataInputStream in) throws IOException {
            return new Drag(target(in), in.readBoolean(), in.readFloat(),
                    new Vec(in.readDouble(), in.readDouble(), in.readDouble()), in.readLong(), in.readBoolean());
        }
    };

    public static final PacketCodec<Opening> OPENING = new StreamPacketCodec<>("window opening") {
        @Override protected void write(DataOutputStream out, Opening o) throws IOException {
            target(out, o.target());
            out.writeFloat(o.inner());
            out.writeFloat(o.outer());
            out.writeLong(o.sequence());
            out.writeBoolean(o.busy());
        }
        @Override protected Opening read(DataInputStream in) throws IOException {
            return new Opening(target(in), in.readFloat(), in.readFloat(), in.readLong(), in.readBoolean());
        }
    };
}
