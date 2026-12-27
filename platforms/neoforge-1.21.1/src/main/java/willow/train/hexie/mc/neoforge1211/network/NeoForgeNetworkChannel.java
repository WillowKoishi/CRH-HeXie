package willow.train.hexie.mc.neoforge1211.network;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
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
import willow.train.hexie.base.network.PacketFrames;
import willow.train.hexie.base.network.PacketHandler;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.custom.protocol.CustomNetOps;
import willow.train.hexie.mc.neoforge1211.customconsole.CustomConsoleNetwork;
import willow.train.hexie.mc.neoforge1211.itrains.NeoForgeITrainsBridge;
import willow.train.hexie.signage.SignageProtocol;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol;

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
        // Both peers must understand the fragment flag and the expanded collection codecs.
        PayloadRegistrar registrar = event.registrar(HexieCore.PROTOCOL_VERSION + ".4");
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
        send(id, payload, PacketDirection.C2S, PacketDistributor::sendToServer);
    }

    @Override
    public void sendToPlayer(UUID playerId, PacketId id, byte[] payload) {
        Objects.requireNonNull(playerId, "playerId");
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player != null) {
            sendToConnectedPlayer(player, id, payload);
        }
    }

    /** Datapack sync can run before the player is in the server's UUID lookup. */
    public static void sendToConnectedPlayer(ServerPlayer player, PacketId id, byte[] payload) {
        send(id, payload, PacketDirection.S2C, frame -> PacketDistributor.sendToPlayer(player, frame));
    }

    @Override
    public void sendToAll(PacketId id, byte[] payload) {
        if (ServerLifecycleHooks.getCurrentServer() == null) {
            return;
        }
        send(id, payload, PacketDirection.S2C, PacketDistributor::sendToAllPlayers);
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

        if (msg.fragment() && direction == PacketDirection.C2S && !acceptsUpload(packetId)) return;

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
                    PacketDirection reverse = direction == PacketDirection.C2S ? PacketDirection.S2C : PacketDirection.C2S;
                    send(replyId, replyPayload, reverse, neoCtx::reply);
                }
            };

            try {
                boolean found = msg.fragment()
                        ? registry.dispatchFragment(neoCtx.listener(), context, packetId, payload)
                        : registry.dispatch(context, packetId, payload);
                if (!found) {
                    LOGGER.debug("No handler registered for {} {}", direction, packetId);
                }
            } catch (RuntimeException ex) {
                LOGGER.error("Error handling packet {} {}", direction, packetId, ex);
            }
        });
    }

    // Keep single-frame request handlers isolated from arbitrarily large client uploads.
    private static boolean acceptsUpload(PacketId id) {
        return id.equals(CustomNetOps.WORKBENCH_APPLY_C2S)
                || id.equals(CustomNetOps.DECAL_PROJECTION_C2S)
                || id.equals(CustomNetOps.CARRIAGE_WORKBENCH_APPLY_C2S)
                || id.equals(CustomConsoleNetwork.SAVE_CONFIG_C2S)
                || id.equals(NeoForgeITrainsBridge.APPLY_C2S)
                || id.equals(CabInteractionProtocol.CAPTURE_ACTION_C2S)
                || id.equals(SignageProtocol.CARRIAGE_MARKING_UPDATE);
    }

    private static final Object FRAGMENT_SEND_LOCK = new Object();

    static void send(PacketId id, byte[] payload, PacketDirection direction, Consumer<RawEnvelope> sink) {
        String name = id.toString();
        if (payload.length <= MAX_PAYLOAD_BYTES) {
            sink.accept(new RawEnvelope(name, payload.clone(), false));
        } else {
            if (direction == PacketDirection.C2S && !acceptsUpload(id)) {
                throw new IllegalArgumentException("Unframed upload exceeds frame size for " + id);
            }
            // A broadcast and a direct send can target the same connection from different threads.
            synchronized (FRAGMENT_SEND_LOCK) {
                PacketFrames.split(payload, part -> sink.accept(new RawEnvelope(name, part, true)));
            }
        }
    }

    public record RawEnvelope(String packetId, byte[] payload, boolean fragment) implements CustomPacketPayload {
        public static final Type<RawEnvelope> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "channel"));

        public static final StreamCodec<FriendlyByteBuf, RawEnvelope> STREAM_CODEC = StreamCodec.of(
                (buf, msg) -> {
                    buf.writeUtf(msg.packetId, MAX_ID_LENGTH);
                    buf.writeByteArray(msg.payload);
                    buf.writeBoolean(msg.fragment);
                },
                buf -> new RawEnvelope(buf.readUtf(MAX_ID_LENGTH), buf.readByteArray(MAX_PAYLOAD_BYTES), buf.readBoolean())
        );

        public RawEnvelope(String packetId, byte[] payload) {
            this(packetId, payload, false);
        }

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
