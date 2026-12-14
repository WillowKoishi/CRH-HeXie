package willow.train.hexie.mc.neoforge1211.network;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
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
 * Minecraft 1.21.1 NeoForge implementation of {@link NetworkChannel} backed by {@link CustomPacketPayload},
 * delegating packet handler lookup and dispatch strictly to {@code :core} {@link NetworkRegistry} and
 * preserving verbatim {@code ServerHeldItemSync} post-interaction held-item synchronization.
 */
public final class NeoForgeNetworkChannel implements NetworkChannel {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Net-NeoForge1211");
    private static final int MAX_ID_LENGTH = 256;

    private final NetworkRegistry registry = new NetworkRegistry();

    public void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        // Only the NeoForge transport uses shared-edge references and fragmented track pages.
        PayloadRegistrar registrar = event.registrar(HexieCore.PROTOCOL_VERSION + ".1");
        registrar.playBidirectional(RawEnvelope.TYPE, RawEnvelope.STREAM_CODEC, this::handleEnvelope);
    }

    @Override
    public void register(PacketDirection direction, PacketId id, PacketHandler handler) {
        registry.register(direction, id, handler);
    }

    public boolean hasHandler(PacketDirection direction, PacketId id) {
        return registry.hasHandler(direction, id);
    }

    @Override
    public void sendToServer(PacketId id, byte[] payload) {
        validateOutgoing(id, payload);
        PacketDistributor.sendToServer(new RawEnvelope(id.toString(), payload.clone()));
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
            PacketDistributor.sendToPlayer(player, new RawEnvelope(id.toString(), payload.clone()));
        }
    }

    @Override
    public void sendToAll(PacketId id, byte[] payload) {
        validateOutgoing(id, payload);
        if (ServerLifecycleHooks.getCurrentServer() == null) {
            return;
        }
        PacketDistributor.sendToAllPlayers(new RawEnvelope(id.toString(), payload.clone()));
    }

    /**
     * Verbatim port of original {@code ServerHeldItemSync.afterInteraction}:
     * queues a {@link TickTask} via {@link MinecraftServer#tell} (never inline {@code execute}) so committed
     * item components are synced to the client only after NeoForge finishes the placement transaction.
     */
    public static void syncHeldItemAfterInteraction(Player player, InteractionHand hand) {
        if (!(player instanceof ServerPlayer sender) || hand == null) {
            return;
        }
        int slot = hand == InteractionHand.MAIN_HAND ? sender.getInventory().selected : Inventory.SLOT_OFFHAND;
        MinecraftServer server = sender.getServer();
        if (server == null) {
            return;
        }
        // tell always queues the task; execute can run inline, before a protection mod cancels placement.
        server.tell(new TickTask(server.getTickCount(), () -> {
            if (sender.isRemoved()) {
                return;
            }
            sender.getInventory().setChanged();
            sender.inventoryMenu.broadcastChanges();
            sender.connection.send(new ClientboundContainerSetSlotPacket(
                    ClientboundContainerSetSlotPacket.PLAYER_INVENTORY, 0, slot,
                    sender.getInventory().getItem(slot)));
        }));
    }

    /** Sends committed item components after NeoForge finishes the placement transaction. */
    public static final class ServerHeldItemSync {
        private ServerHeldItemSync() {}

        public static void afterInteraction(Player player, InteractionHand hand) {
            syncHeldItemAfterInteraction(player, hand);
        }
    }

    private void handleEnvelope(RawEnvelope msg, IPayloadContext neoCtx) {
        PacketDirection direction = neoCtx.flow() == PacketFlow.SERVERBOUND
                ? PacketDirection.C2S
                : PacketDirection.S2C;

        byte[] payload = msg.payload();
        if (payload == null || payload.length > MAX_PAYLOAD_BYTES) {
            LOGGER.warn("Dropped packet '{}' with invalid payload length", msg.packetId());
            return;
        }

        PacketId packetId;
        try {
            packetId = PacketId.parse(msg.packetId());
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Dropped packet with invalid id '{}': {}", msg.packetId(), ex.getMessage());
            return;
        }

        neoCtx.enqueueWork(() -> {
            // Do not dispatch queued traffic from a connection that closed or left play.
            if (!neoCtx.connection().isConnected() || neoCtx.connection().getPacketListener() != neoCtx.listener()) return;
            Optional<UUID> senderId = direction == PacketDirection.C2S && neoCtx.player() != null
                    ? Optional.of(neoCtx.player().getUUID())
                    : Optional.empty();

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
                    validateOutgoing(replyId, replyPayload);
                    neoCtx.reply(new RawEnvelope(replyId.toString(), replyPayload.clone()));
                }
            };

            try {
                if (!registry.dispatch(context, packetId, payload)) {
                    LOGGER.debug("No handler registered for {} {}", direction, packetId);
                }
            } catch (RuntimeException ex) {
                LOGGER.error("Error handling packet {} {}", direction, packetId, ex);
            }
        });
    }

    private static void validateOutgoing(PacketId id, byte[] payload) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(payload, "payload");
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Payload exceeds max frame size: " + payload.length);
        }
    }

    public record RawEnvelope(String packetId, byte[] payload) implements CustomPacketPayload {
        public static final Type<RawEnvelope> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "channel"));

        public static final StreamCodec<FriendlyByteBuf, RawEnvelope> STREAM_CODEC = StreamCodec.of(
                (buf, msg) -> {
                    buf.writeUtf(msg.packetId, MAX_ID_LENGTH);
                    buf.writeByteArray(msg.payload);
                },
                buf -> new RawEnvelope(buf.readUtf(MAX_ID_LENGTH), buf.readByteArray(MAX_PAYLOAD_BYTES))
        );

        public RawEnvelope {
            Objects.requireNonNull(packetId, "packetId");
            Objects.requireNonNull(payload, "payload");
            if (payload.length > MAX_PAYLOAD_BYTES) {
                throw new IllegalArgumentException("Payload exceeds max frame size: " + payload.length);
            }
        }

        @Override
        public Type<RawEnvelope> type() {
            return TYPE;
        }
    }
}
