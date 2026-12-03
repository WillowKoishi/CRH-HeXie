package willow.train.hexie.sync.paint;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.PaintPresetEntry;

/**
 * S2C event-driven delta broadcast whenever textures or saved presets are added/updated/evicted on the server.
 */
public record PaintManifestDeltaS2CPacket(
        long manifestVersion,
        List<String> addedHashes,
        List<String> removedHashes,
        List<PaintPresetEntry> upsertedPresets,
        List<String> removedPresetIds
) implements CustomPacketPayload {
    public static final Type<PaintManifestDeltaS2CPacket> TYPE =
            new Type<>(HexieConstants.asResource("paint_manifest_delta"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PaintManifestDeltaS2CPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeVarLong(pkt.manifestVersion);
                writeStringList(buf, pkt.addedHashes);
                writeStringList(buf, pkt.removedHashes);
                buf.writeVarInt(pkt.upsertedPresets.size());
                for (PaintPresetEntry p : pkt.upsertedPresets) p.encode(buf);
                writeStringList(buf, pkt.removedPresetIds);
            },
            buf -> {
                long ver = buf.readVarLong();
                List<String> added = readStringList(buf, 4096);
                List<String> removed = readStringList(buf, 4096);
                int pc = Math.min(buf.readVarInt(), 256);
                List<PaintPresetEntry> upserted = new ArrayList<>(pc);
                for (int i = 0; i < pc; i++) upserted.add(PaintPresetEntry.decode(buf));
                List<String> remPresets = readStringList(buf, 256);
                return new PaintManifestDeltaS2CPacket(ver, added, removed, List.copyOf(upserted), remPresets);
            }
    );

    private static void writeStringList(RegistryFriendlyByteBuf buf, List<String> list) {
        buf.writeVarInt(list.size());
        for (String s : list) buf.writeUtf(s, 64);
    }

    private static List<String> readStringList(RegistryFriendlyByteBuf buf, int max) {
        int n = Math.min(buf.readVarInt(), max);
        List<String> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(buf.readUtf(64));
        return List.copyOf(out);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            var client = HexieBridges.Client.freePaintClient();
            if (client != null) {
                client.onManifestDelta(manifestVersion, addedHashes, removedHashes, upsertedPresets, removedPresetIds);
            }
        });
    }
}
