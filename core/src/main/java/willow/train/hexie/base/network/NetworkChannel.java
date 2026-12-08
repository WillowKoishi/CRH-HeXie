package willow.train.hexie.base.network;

import java.util.UUID;

/**
 * Pure-Java network channel SPI provided by each Minecraft compatibility layer
 * (e.g. Forge 1.20.1 SimpleChannel, NeoForge 1.21.1 CustomPacketPayload).
 */
public interface NetworkChannel {
    int MAX_PAYLOAD_BYTES = 1024 * 1024; // 1 MiB per single packet frame

    void register(PacketDirection direction, PacketId id, PacketHandler handler);

    void sendToServer(PacketId id, byte[] payload);

    void sendToPlayer(UUID playerId, PacketId id, byte[] payload);

    void sendToAll(PacketId id, byte[] payload);
}
