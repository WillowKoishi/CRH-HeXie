package willow.train.hexie.base.network;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Thread-safe pure-Java packet handler table shared by all Minecraft compatibility layers.
 */
public final class NetworkRegistry {
    private final ConcurrentMap<PacketId, PacketHandler> c2s = new ConcurrentHashMap<>();
    private final ConcurrentMap<PacketId, PacketHandler> s2c = new ConcurrentHashMap<>();
    private final PacketFrames.Inbox fragments = new PacketFrames.Inbox();

    public void register(PacketDirection direction, PacketId id, PacketHandler handler) {
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(handler, "handler");
        ConcurrentMap<PacketId, PacketHandler> table = tableFor(direction);
        if (table.putIfAbsent(id, handler) != null) {
            throw new IllegalStateException("Duplicate packet handler for " + direction + " " + id);
        }
    }

    /**
     * Dispatches an incoming frame to the registered handler.
     *
     * @return {@code true} if a handler existed and was invoked, {@code false} if unregistered.
     */
    public boolean dispatch(PacketContext context, PacketId id, byte[] payload) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(payload, "payload");
        if (payload.length > NetworkChannel.MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Payload exceeds max frame size: " + payload.length);
        }
        PacketHandler handler = tableFor(context.direction()).get(id);
        if (handler == null) {
            return false;
        }
        handler.handle(context, payload);
        return true;
    }

    /** Only deliver complete messages to handlers. Unknown ids never allocate a receive buffer. */
    public boolean dispatchFragment(Object connection, PacketContext context, PacketId id, byte[] frame) {
        Objects.requireNonNull(connection, "connection");
        PacketHandler handler = tableFor(context.direction()).get(id);
        if (handler == null) return false;
        byte[] payload = fragments.accept(connection, id, frame);
        if (payload != null) handler.handle(context, payload);
        return true;
    }

    public boolean hasHandler(PacketDirection direction, PacketId id) {
        ConcurrentMap<PacketId, PacketHandler> table = tableFor(direction);
        Objects.requireNonNull(id, "id");
        return table.containsKey(id);
    }

    private ConcurrentMap<PacketId, PacketHandler> tableFor(PacketDirection direction) {
        return switch (Objects.requireNonNull(direction, "direction")) {
            case C2S -> c2s;
            case S2C -> s2c;
        };
    }
}
