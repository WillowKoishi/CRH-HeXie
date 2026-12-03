package willow.train.hexie.sync.paint;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.PaintPresetEntry;

/**
 * S2C packet sent ONCE on player login: sends the server's active paint hash manifest and saved presets.
 * Zero raw image bytes are pushed here — client compares hashes against local disk index once and replies with ack.
 */
public record PaintManifestS2CPacket(
        long manifestVersion,
        Set<String> activeHashes,
        List<PaintPresetEntry> presets
) implements CustomPacketPayload {
    public static final Type<PaintManifestS2CPacket> TYPE =
            new Type<>(HexieConstants.asResource("paint_manifest"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PaintManifestS2CPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeVarLong(pkt.manifestVersion);
                buf.writeVarInt(pkt.activeHashes.size());
                for (String hash : pkt.activeHashes) {
                    buf.writeUtf(hash, 64);
                }
                buf.writeVarInt(pkt.presets.size());
                for (PaintPresetEntry p : pkt.presets) {
                    p.encode(buf);
                }
            },
            buf -> {
                long ver = buf.readVarLong();
                int hc = Math.min(buf.readVarInt(), 65536);
                Set<String> hashes = new LinkedHashSet<>(hc);
                for (int i = 0; i < hc; i++) {
                    hashes.add(buf.readUtf(64));
                }
                int pc = Math.min(buf.readVarInt(), 1024);
                List<PaintPresetEntry> presets = new ArrayList<>(pc);
                for (int i = 0; i < pc; i++) {
                    presets.add(PaintPresetEntry.decode(buf));
                }
                return new PaintManifestS2CPacket(ver, Set.copyOf(hashes), List.copyOf(presets));
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            var client = HexieBridges.Client.freePaintClient();
            if (client != null) {
                client.onManifestSync(manifestVersion, activeHashes, presets);
            }
        });
    }
}
