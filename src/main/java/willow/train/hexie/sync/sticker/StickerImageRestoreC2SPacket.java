package willow.train.hexie.sync.sticker;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.util.general.ContentAddressedBlobStore;

/** A repair can only supply exactly the content the server requested; it never edits sticker parameters. */
public record StickerImageRestoreC2SPacket(String hash, byte[] png) implements CustomPacketPayload {
    public static final Type<StickerImageRestoreC2SPacket> TYPE = new Type<>(HexieConstants.asResource("sticker_image_restore"));
    public static final StreamCodec<RegistryFriendlyByteBuf, StickerImageRestoreC2SPacket> CODEC = StreamCodec.of(
            (buf, packet) -> { buf.writeUtf(packet.hash, 64); buf.writeByteArray(packet.png); },
            buf -> new StickerImageRestoreC2SPacket(buf.readUtf(64), buf.readByteArray(StickerImageUploadPacket.MAX_BYTES)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            var level = player.serverLevel();
            if (!StickerImageRecovery.expected(level, hash) || !hash.equals(ContentAddressedBlobStore.sha256(png))) return;
            var store = HexieBridges.sticker();
            if (!store.hasImageServer(level, hash) && hash.equals(store.saveImageServer(level, png))) {
                PacketDistributor.sendToPlayersInDimension(level, new StickerImageSyncPacket(hash, png));
                StickerImageRecovery.completed(level, hash);
            }
        });
    }
}
