package willow.train.hexie.base.network;

/** Pure-Java handler for a raw binary packet payload. */
@FunctionalInterface
public interface PacketHandler {
    void handle(PacketContext context, byte[] payload);
}
