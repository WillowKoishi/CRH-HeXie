package willow.train.hexie.sync.sticker;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;

/** Requests a verified peer copy when the server image was lost by a previous version or manual deletion. */
public record StickerImageMissingS2CPacket(String hash) implements CustomPacketPayload {
    public static final Type<StickerImageMissingS2CPacket> TYPE = new Type<>(HexieConstants.asResource("sticker_image_missing"));
    public static final StreamCodec<RegistryFriendlyByteBuf, StickerImageMissingS2CPacket> CODEC = StreamCodec.of(
            (buf, packet) -> buf.writeUtf(packet.hash, 64), buf -> new StickerImageMissingS2CPacket(buf.readUtf(64)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> HexieBridges.sticker().clientImage(hash).ifPresent(
                bytes -> PacketDistributor.sendToServer(new StickerImageRestoreC2SPacket(hash, bytes))));
    }
}
