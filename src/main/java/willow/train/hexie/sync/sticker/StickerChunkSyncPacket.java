package willow.train.hexie.sync.sticker;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.sticker.StickerEntry;

/** Dimension-scoped authoritative snapshot, including empty chunks; stale revisions are ignored. */
public record StickerChunkSyncPacket(ResourceLocation dimension, int chunkX, int chunkZ, long revision,
                                     List<StickerEntry> entries) implements CustomPacketPayload {
    public static final Type<StickerChunkSyncPacket> TYPE = new Type<>(HexieConstants.asResource("sticker_chunk_sync"));
    public static final StreamCodec<RegistryFriendlyByteBuf, StickerChunkSyncPacket> CODEC = StreamCodec.of(
            (buf, packet) -> {
                buf.writeResourceLocation(packet.dimension);
                buf.writeInt(packet.chunkX);
                buf.writeInt(packet.chunkZ);
                buf.writeVarLong(packet.revision);
                buf.writeVarInt(packet.entries.size());
                for (var entry : packet.entries) entry.writeBuf(buf);
            }, buf -> {
                var dimension = buf.readResourceLocation();
                int x = buf.readInt(), z = buf.readInt();
                long revision = buf.readVarLong();
                int count = buf.readVarInt();
                if (count < 0 || count > 65536) throw new IllegalArgumentException("Invalid sticker count");
                var entries = new ArrayList<StickerEntry>(count);
                for (int i = 0; i < count; i++) entries.add(StickerEntry.readBuf(buf));
                return new StickerChunkSyncPacket(dimension, x, z, revision, List.copyOf(entries));
            });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() == null || !context.player().level().dimension().location().equals(dimension)) return;
            HexieBridges.sticker().applyChunkSyncClient(context.player().level(), chunkX, chunkZ, revision, entries);
        });
    }
}
