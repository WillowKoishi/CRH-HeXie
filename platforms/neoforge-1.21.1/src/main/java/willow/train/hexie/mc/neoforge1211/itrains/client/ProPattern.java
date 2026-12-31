package willow.train.hexie.mc.neoforge1211.itrains.client;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Base64;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.mc.neoforge1211.itrains.client.ProLayout.Array;
import willow.train.hexie.mc.neoforge1211.itrains.client.ProLayout.RackOptions;

/** A pattern is independent of the live members, inventory, sash travel and world coordinates.
 * Fixed layouts use the actual selected windows as stations instead of equal pitch. */
record ProPattern(Array array, boolean fixed) {
    private static final int VERSION = 3;

    private static void writeRack(DataOutputStream out, RackOptions r) throws IOException {
        out.writeBoolean(r.autoHeight);
        out.writeBoolean(r.snapRacks);
        out.writeByte(r.rackRange);
        out.writeByte(r.rackAlign);
        out.writeDouble(r.rackHeight);
        out.writeDouble(r.rackGap);
        out.writeDouble(r.rackWall);
        out.writeDouble(r.rackStart);
        out.writeDouble(r.rackEnd);
        out.writeFloat(r.profile.depth());
        out.writeFloat(r.profile.angle());
        out.writeFloat(r.profile.bend());
    }

    private static RackOptions readRack(DataInputStream in, int version) throws IOException {
        var r = new RackOptions();
        r.autoHeight = in.readBoolean();
        r.snapRacks = in.readBoolean();
        r.rackRange = in.readUnsignedByte();
        r.rackAlign = in.readUnsignedByte();
        r.rackHeight = in.readDouble();
        r.rackGap = in.readDouble();
        r.rackWall = in.readDouble();
        r.rackStart = in.readDouble();
        r.rackEnd = in.readDouble();
        if (version >= 3) {
            float depth = in.readFloat(), angle = in.readFloat(), bend = in.readFloat();
            if (!(depth >= .2f && depth <= .8f && angle >= 0 && angle <= 18 && bend >= 0 && bend <= 1))
                throw new IOException("Invalid rack profile");
            r.profile = new RackProfile(depth, angle, bend);
        }
        return r;
    }

    String encode() {
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            var a = array;
            out.writeByte(VERSION);
            out.writeBoolean(fixed);
            out.writeInt(a.count);
            out.writeByte(a.columns);
            out.writeByte(a.oppositeColumns);
            out.writeDouble(a.pitch);
            out.writeDouble(a.spacing);
            out.writeDouble(a.length);
            out.writeBoolean(a.mirror);
            out.writeBoolean(a.skip);
            out.writeBoolean(a.alignWindows);
            out.writeBoolean(a.alternate);
            out.writeBoolean(a.reverse);
            out.writeBoolean(a.fill);
            out.writeBoolean(a.syncSeats);
            out.writeBoolean(a.soft);
            out.writeBoolean(a.twoRows);
            out.writeBoolean(a.syncRacks);
            out.writeBoolean(a.pillar);
            out.writeBoolean(a.ends);
            out.writeByte(a.facing);
            out.writeDouble(a.seatGap);
            out.writeDouble(a.seatWall);
            out.writeDouble(a.seatShift);
            out.writeDouble(a.seatHeight);
            out.writeBoolean(a.linked);
            writeRack(out, a.primary);
            out.writeBoolean(a.opposite != null);
            if (a.opposite != null) writeRack(out, a.opposite);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer.toByteArray());
    }

    static ProPattern decode(String encoded) {
        if (encoded == null || encoded.length() > 2048) return null;
        try (var in = new DataInputStream(new ByteArrayInputStream(Base64.getUrlDecoder().decode(encoded)))) {
            int version = in.readUnsignedByte();
            if (version < 1 || version > VERSION) return null;
            boolean fixed = in.readBoolean();
            var a = new Array();
            a.count = in.readInt();
            a.columns = in.readUnsignedByte();
            a.oppositeColumns = in.readUnsignedByte();
            a.pitch = in.readDouble();
            a.spacing = in.readDouble();
            a.length = in.readDouble();
            a.mirror = in.readBoolean();
            a.skip = in.readBoolean();
            a.alignWindows = in.readBoolean();
            a.alternate = in.readBoolean();
            a.reverse = in.readBoolean();
            a.fill = in.readBoolean();
            a.syncSeats = in.readBoolean();
            a.soft = in.readBoolean();
            a.twoRows = in.readBoolean();
            a.syncRacks = in.readBoolean();
            a.pillar = in.readBoolean();
            a.ends = in.readBoolean();
            if (version == 1) {
                a.primary.autoHeight = in.readBoolean();
                a.primary.snapRacks = in.readBoolean();
            }
            a.facing = in.readUnsignedByte();
            if (version == 1) {
                a.primary.rackRange = in.readUnsignedByte();
                a.primary.rackAlign = in.readUnsignedByte();
            }
            a.seatGap = in.readDouble();
            a.seatWall = in.readDouble();
            a.seatShift = in.readDouble();
            a.seatHeight = in.readDouble();
            if (version == 1) {
                a.primary.rackHeight = in.readDouble();
                a.primary.rackGap = in.readDouble();
                a.primary.rackWall = in.readDouble();
                a.primary.rackStart = in.readDouble();
                a.primary.rackEnd = in.readDouble();
            } else {
                a.linked = in.readBoolean();
                a.primary = readRack(in, version);
                if (in.readBoolean()) a.opposite = readRack(in, version);
            }
            if (in.available() != 0 || !a.valid() || a.total() > 256) return null;
            return new ProPattern(a, fixed);
        } catch (IllegalArgumentException | IOException malformed) {
            return null;
        }
    }
}
