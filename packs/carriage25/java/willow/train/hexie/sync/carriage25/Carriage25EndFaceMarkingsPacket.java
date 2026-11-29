package willow.train.hexie.sync.carriage25;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceEditor;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceMarkings;

/** C2S save packet and S2C assembled-contraption sync packet for 25G DC600V end-face markings. */
@EventBusSubscriber(modid = HexieConstants.MOD_ID)
public final class Carriage25EndFaceMarkingsPacket {
    private Carriage25EndFaceMarkingsPacket() {}

    public record UpdateC2S(int containerId, Carriage25EndFaceMarkings markings) implements CustomPacketPayload {
        public static final Type<UpdateC2S> TYPE =
                new Type<>(HexieConstants.asResource("carriage25_endface_markings_c2s"));
        public static final StreamCodec<FriendlyByteBuf, UpdateC2S> STREAM_CODEC = StreamCodec.of(
                (buf, msg) -> {
                    buf.writeVarInt(msg.containerId);
                    msg.markings.writeBuf(buf);
                },
                buf -> new UpdateC2S(buf.readVarInt(), Carriage25EndFaceMarkings.readBuf(buf))
        );

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

        private static void handle(UpdateC2S msg, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (!(context.player() instanceof ServerPlayer player)) return;
                if (player.containerMenu.containerId != msg.containerId) return;
                if (!(player.containerMenu instanceof Carriage25EndFaceEditor.MarkingsMenuTarget target)) return;
                if (!target.stillValid(player)) return;
                target.applyMarkings(player, msg.markings);
            });
        }
    }

    public record SyncContraptionS2C(int entityId, BlockPos localPos, CompoundTag markingsTag) implements CustomPacketPayload {
        public static final Type<SyncContraptionS2C> TYPE =
                new Type<>(HexieConstants.asResource("carriage25_endface_markings_s2c"));
        public static final StreamCodec<FriendlyByteBuf, SyncContraptionS2C> STREAM_CODEC = StreamCodec.of(
                (buf, msg) -> {
                    buf.writeVarInt(msg.entityId);
                    buf.writeBlockPos(msg.localPos);
                    buf.writeNbt(msg.markingsTag);
                },
                buf -> {
                    int id = buf.readVarInt();
                    BlockPos pos = buf.readBlockPos();
                    CompoundTag tag = buf.readNbt();
                    return new SyncContraptionS2C(id, pos, tag == null ? new CompoundTag() : tag);
                }
        );

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

        private static void handle(SyncContraptionS2C msg, IPayloadContext context) {
            context.enqueueWork(() -> Carriage25EndFaceEditor.applyContraptionMarkingsClient(
                    msg.entityId, msg.localPos, msg.markingsTag));
        }
    }

    @SubscribeEvent
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(UpdateC2S.TYPE, UpdateC2S.STREAM_CODEC, UpdateC2S::handle);
        registrar.playToClient(SyncContraptionS2C.TYPE, SyncContraptionS2C.STREAM_CODEC, SyncContraptionS2C::handle);
    }

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            Carriage25EndFaceEditor.registerPacketSender(
                    (id, markings) -> PacketDistributor.sendToServer(new UpdateC2S(id, markings)));
            Carriage25EndFaceEditor.registerContraptionBroadcaster(
                    (carrier, localPos, tag) -> PacketDistributor.sendToPlayersTrackingEntity(
                            carrier, new SyncContraptionS2C(carrier.getId(), localPos, tag)));
        });
    }
}
