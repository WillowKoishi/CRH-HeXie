package willow.train.hexie.running.runtime;

import static willow.train.hexie.base.network.PacketIO.readFiniteDouble;
import static willow.train.hexie.base.network.PacketIO.readString;
import static willow.train.hexie.base.network.PacketIO.readUuid;
import static willow.train.hexie.base.network.PacketIO.requireBounded;
import static willow.train.hexie.base.network.PacketIO.requireEncodeCount;
import static willow.train.hexie.base.network.PacketIO.writeString;
import static willow.train.hexie.base.network.PacketIO.writeUuid;
import static willow.train.hexie.running.runtime.TrainSimulationWorld.MAX_POSE_SYNC_BOGEYS_PER_CARRIAGE;
import static willow.train.hexie.running.runtime.TrainSimulationWorld.MAX_POSE_SYNC_CARRIAGES;
import static willow.train.hexie.running.runtime.TrainSimulationWorld.MAX_POSE_SYNC_MODEL_ID_BYTES;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose.BogeySample;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

/** Full-precision absolute poses used by the legacy running_consist_poses channel. */
final class LegacyPoseCodec {
    private LegacyPoseCodec() {}

    static byte[] encode(List<TrainPoses> trains) {
        int count = 0;
        for (TrainPoses poses : trains) {
            count += poses.train().carriageCount();
            requireEncodeCount(count, MAX_POSE_SYNC_CARRIAGES, "carriage count");
        }
        // Size for one typical bogey per carriage. Multi-bogey stock can grow the buffer.
        var bytes = new ByteArrayOutputStream(4 + 240 * count);
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(count);
            for (TrainPoses poses : trains) {
                for (int i = 0; i < poses.train().carriageCount(); i++) writeCarriage(out, poses, i);
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return bytes.toByteArray();
    }

    private static void writeCarriage(DataOutputStream out, TrainPoses poses, int i) throws IOException {
        var train = poses.train();
        UUID id = train.orderedCarriages().get(i);
        BodyPose body = poses.body(i);
        writeUuid(out, train.trainId());
        writeUuid(out, id);
        writeVector(out, body.position());
        out.writeDouble(body.yaw());
        out.writeDouble(body.pitch());
        out.writeDouble(body.roll());
        out.writeDouble(train.speedMps());
        out.writeByte(train.derailState().status().ordinal());
        var bogeys = train.definitions().get(id).bogeys();
        requireEncodeCount(bogeys.size(), MAX_POSE_SYNC_BOGEYS_PER_CARRIAGE, "bogey count");
        out.writeInt(bogeys.size());
        for (var def : bogeys) {
            var bogey = poses.bogey(i, body, def);
            writeUuid(out, def.id());
            writeString(out, def.modelId(), MAX_POSE_SYNC_MODEL_ID_BYTES);
            writeVector(out, bogey.position());
            writeVector(out, bogey.tangent());
            writeVector(out, bogey.up());
            out.writeDouble(bogey.rpm());
            out.writeBoolean(def.reversed());
            Point3 mount = def.mount().bodyPoint();
            out.writeDouble(mount.x());
            out.writeDouble(mount.y());
            out.writeDouble(mount.z());
        }
    }

    private static void writeVector(DataOutputStream out, Vector v) throws IOException {
        out.writeDouble(v.x());
        out.writeDouble(v.y());
        out.writeDouble(v.z());
    }

    static List<ClientCarriagePose> decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return List.of();
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int count = requireBounded(in.readInt(), MAX_POSE_SYNC_CARRIAGES, "carriage count");
            var statuses = DerailState.Status.values();
            var poses = new ArrayList<ClientCarriagePose>(Math.min(count, 64));
            var ids = new HashSet<UUID>();
            for (int i = 0; i < count; i++) {
                UUID trainId = readUuid(in);
                UUID carriageId = readUuid(in);
                if (!ids.add(carriageId)) throw new IOException("Duplicate carriage pose " + carriageId);
                var body = new BodyPose(new Vector(in.readDouble(), in.readDouble(), in.readDouble()),
                        in.readDouble(), in.readDouble(), in.readDouble());
                double speed = readFiniteDouble(in, "carriage speed");
                int status = requireBounded(in.readUnsignedByte(), statuses.length - 1, "derail status");
                int size = requireBounded(in.readInt(), MAX_POSE_SYNC_BOGEYS_PER_CARRIAGE, "bogey count");
                var bogeys = new LinkedHashMap<UUID, BogeySample>(Math.min(size, 16));
                for (int j = 0; j < size; j++) {
                    UUID id = readUuid(in);
                    String model = readString(in, MAX_POSE_SYNC_MODEL_ID_BYTES);
                    var sample = new BogeySample(id, model, readPoint(in), readPoint(in), readPoint(in),
                            readFiniteDouble(in, "wheel RPM"), in.readBoolean(), readPoint(in));
                    if (bogeys.put(id, sample) != null) throw new IOException("Duplicate bogey pose " + id);
                }
                poses.add(new ClientCarriagePose(trainId, carriageId, body, bogeys, speed, statuses[status]));
            }
            if (in.read() != -1) throw new IOException("Trailing bytes in consist pose sync payload");
            return poses;
        } catch (IOException error) {
            throw new IllegalArgumentException("Invalid consist pose sync payload", error);
        }
    }

    private static Point3 readPoint(DataInputStream in) throws IOException {
        return new Point3(in.readDouble(), in.readDouble(), in.readDouble());
    }
}
