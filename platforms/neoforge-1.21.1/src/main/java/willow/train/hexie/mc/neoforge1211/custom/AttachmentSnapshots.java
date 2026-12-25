package willow.train.hexie.mc.neoforge1211.custom;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketFrames;
import willow.train.hexie.base.network.PacketId;

/** Chunk and carriage updates are ordered snapshots, even when a detailed mesh spans several frames. */
public final class AttachmentSnapshots {
    private static final List<PacketFrames.Receiver> RECEIVERS = new ArrayList<>();

    private AttachmentSnapshots() {}

    private static PacketId splitId(PacketId id) {
        return new PacketId(id.namespace(), id.path() + "/frames");
    }

    public static void send(UUID player, PacketId id, byte[] bytes) {
        send(id, bytes, (packet, frame) -> HexieCore.network().sendToPlayer(player, packet, frame));
    }

    public static void send(PacketId id, byte[] bytes, BiConsumer<PacketId, byte[]> sink) {
        if (bytes.length <= NetworkChannel.MAX_PAYLOAD_BYTES - 1024) {
            sink.accept(id, bytes);
            return;
        }
        PacketId split = splitId(id);
        for (var frame : PacketFrames.split(bytes)) sink.accept(split, frame);
    }

    public static void listen(PacketId id, Consumer<byte[]> handler) {
        var receiver = new PacketFrames.Receiver();
        RECEIVERS.add(receiver);
        HexieCore.network().register(PacketDirection.S2C, id, (ctx, payload) -> handler.accept(payload));
        HexieCore.network().register(PacketDirection.S2C, splitId(id), (ctx, payload) -> {
            try (var stream = receiver.accept(payload)) {
                if (stream == null) return;
                byte[] bytes = new byte[stream.available()];
                stream.readFully(bytes);
                handler.accept(bytes);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    static void reset() {
        RECEIVERS.forEach(PacketFrames.Receiver::reset);
    }
}
