package willow.train.hexie.mc.forge1201.network;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.network.NetworkRegistry;
import willow.train.hexie.base.network.PacketContext;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketHandler;
import willow.train.hexie.base.network.PacketId;

/**
 * Minecraft 1.20.1 Forge implementation of {@link NetworkChannel} backed by {@link SimpleChannel}.
 */
public final class ForgeNetworkChannel implements NetworkChannel {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Net-Forge1201");
    private static final int MAX_ID_LENGTH = 256;

    private final NetworkRegistry registry = new NetworkRegistry();
    private SimpleChannel channel;

    public void registerChannel() {
        if (channel != null) {
            return;
        }
        channel = net.minecraftforge.network.NetworkRegistry.newSimpleChannel(
                Objects.requireNonNull(ResourceLocation.tryBuild(HexieCore.MOD_ID, "channel")),
                () -> HexieCore.PROTOCOL_VERSION,
                HexieCore.PROTOCOL_VERSION::equals,
                HexieCore.PROTOCOL_VERSION::equals);

        channel.messageBuilder(RawEnvelope.class, 0)
                .encoder(RawEnvelope::encode)
                .decoder(RawEnvelope::decode)
                .consumerMainThread(this::handleEnvelope)
                .add();
    }

    @Override
    public void register(PacketDirection direction, PacketId id, PacketHandler handler) {
        registry.register(direction, id, handler);
    }

    @Override
    public void sendToServer(PacketId id, byte[] payload) {
        validateOutgoing(id, payload);
        channel.sendToServer(new RawEnvelope(id.toString(), payload.clone()));
    }

    @Override
    public void sendToPlayer(UUID playerId, PacketId id, byte[] payload) {
        Objects.requireNonNull(playerId, "playerId");
        validateOutgoing(id, payload);
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), new RawEnvelope(id.toString(), payload.clone()));
        }
    }

    @Override
    public void sendToAll(PacketId id, byte[] payload) {
        validateOutgoing(id, payload);
        if (ServerLifecycleHooks.getCurrentServer() == null) {
            return;
        }
        channel.send(PacketDistributor.ALL.noArg(), new RawEnvelope(id.toString(), payload.clone()));
    }

    private void handleEnvelope(RawEnvelope msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context forgeCtx = ctxSupplier.get();
        NetworkDirection forgeDir = forgeCtx.getDirection();
        PacketDirection direction = forgeDir == NetworkDirection.PLAY_TO_SERVER
                ? PacketDirection.C2S
                : PacketDirection.S2C;

        ServerPlayer sender = forgeCtx.getSender();
        Optional<UUID> senderId = sender != null ? Optional.of(sender.getUUID()) : Optional.empty();

        PacketId packetId;
        try {
            packetId = PacketId.parse(msg.packetId());
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Dropped packet with invalid id '{}': {}", msg.packetId(), ex.getMessage());
            forgeCtx.setPacketHandled(true);
            return;
        }

        PacketContext context = new PacketContext() {
            @Override
            public PacketDirection direction() {
                return direction;
            }

            @Override
            public Optional<UUID> senderPlayerId() {
                return senderId;
            }

            @Override
            public void reply(PacketId replyId, byte[] replyPayload) {
                if (direction == PacketDirection.C2S) {
                    if (sender != null) {
                        validateOutgoing(replyId, replyPayload);
                        channel.send(PacketDistributor.PLAYER.with(() -> sender),
                                new RawEnvelope(replyId.toString(), replyPayload.clone()));
                    }
                } else {
                    sendToServer(replyId, replyPayload);
                }
            }
        };

        try {
            if (!registry.dispatch(context, packetId, msg.payload())) {
                LOGGER.debug("No handler registered for {} {}", direction, packetId);
            }
        } catch (RuntimeException ex) {
            LOGGER.error("Error handling packet {} {}", direction, packetId, ex);
        }
        forgeCtx.setPacketHandled(true);
    }

    private static void validateOutgoing(PacketId id, byte[] payload) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(payload, "payload");
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Payload exceeds max frame size: " + payload.length);
        }
    }

    private record RawEnvelope(String packetId, byte[] payload) {
        static void encode(RawEnvelope msg, FriendlyByteBuf buf) {
            buf.writeUtf(msg.packetId, MAX_ID_LENGTH);
            buf.writeByteArray(msg.payload);
        }

        static RawEnvelope decode(FriendlyByteBuf buf) {
            String id = buf.readUtf(MAX_ID_LENGTH);
            byte[] data = buf.readByteArray(MAX_PAYLOAD_BYTES);
            return new RawEnvelope(id, data);
        }
    }
}
