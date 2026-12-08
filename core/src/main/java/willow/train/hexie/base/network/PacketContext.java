package willow.train.hexie.base.network;

import java.util.Optional;
import java.util.UUID;

/** Pure-Java execution context for an incoming packet on either logical side. */
public interface PacketContext {
    PacketDirection direction();

    /** Present on {@link PacketDirection#C2S} when sent by a connected player. */
    Optional<UUID> senderPlayerId();

    /** Sends a response packet back along the opposite direction. */
    void reply(PacketId id, byte[] payload);
}
