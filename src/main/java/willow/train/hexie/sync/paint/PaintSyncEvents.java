package willow.train.hexie.sync.paint;

import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintPresetEntry;

/** Manifest entries describe server resources, never proof that another client received an image. */
public final class PaintSyncEvents {
    private static final Map<String, Long> LAST_RECOVERY_REQUEST = new HashMap<>();
    private PaintSyncEvents() {}
    public static void install() { NeoForge.EVENT_BUS.register(PaintSyncEvents.class); }
    @SubscribeEvent
    public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer sp) || sp.getServer() == null) return;
        var snap = HexieBridges.freePaint().manifestSnapshot(sp.getServer());
        PacketDistributor.sendToPlayer(sp, new PaintManifestS2CPacket(snap.version(), snap.activeHashes(), snap.presets()));
    }
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) { LAST_RECOVERY_REQUEST.clear(); }

    public static void onClientAck(ServerPlayer player, long manifestVersion, List<String> missingHashes) {
        // This is a bounded request, not a complete inventory of the client's cache.
        handleBatchRequest(player, missingHashes);
    }
    public static void handleBatchRequest(ServerPlayer player, List<String> requestedHashes) {
        MinecraftServer server = player.getServer();
        if (server == null || requestedHashes == null) return;
        Map<String, byte[]> batch = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        int examined = 0;
        for (String hash : new LinkedHashSet<>(requestedHashes)) {
            if (++examined > PaintLimits.MAX_BATCH_REQUEST) break;
            if (!PaintLimits.isValidHash(hash)) continue;
            byte[] bytes = HexieBridges.freePaint().loadBlob(server, hash);
            if (bytes != null) batch.put(hash, bytes);
            else missing.add(hash);
        }
        if (!batch.isEmpty()) PacketDistributor.sendToPlayer(player, new PaintBatchDataS2CPacket(batch));
        if (!missing.isEmpty()) {
            PacketDistributor.sendToPlayer(player, new PaintMissingS2CPacket(List.copyOf(missing), false));
            long now = System.currentTimeMillis();
            LAST_RECOVERY_REQUEST.entrySet().removeIf(entry -> now - entry.getValue() > 300000L);
            Set<String> registered = HexieBridges.freePaint().manifestSnapshot(server).activeHashes();
            missing.removeIf(hash -> LAST_RECOVERY_REQUEST.size() >= 4096 || !registered.contains(hash)
                    || now - LAST_RECOVERY_REQUEST.getOrDefault(hash, 0L) < 30000L);
            if (!missing.isEmpty()) {
                missing.forEach(hash -> LAST_RECOVERY_REQUEST.put(hash, now));
                PacketDistributor.sendToAllPlayers(new PaintMissingS2CPacket(List.copyOf(missing), true));
            }
        }
    }
    public static void markPlayerHasHashes(ServerPlayer player, String... hashes) {
        // Kept for existing apply callers. Sending/using a config does not acknowledge remote cache readiness.
    }
    public static void broadcastDelta(MinecraftServer server, long version, List<String> added, List<String> removed,
                                      List<PaintPresetEntry> presets, List<String> removedPresets, Map<String, byte[]> blobs) {
        if (server == null) return;
        PacketDistributor.sendToAllPlayers(new PaintManifestDeltaS2CPacket(version,
                added == null ? List.of() : List.copyOf(added), removed == null ? List.of() : List.copyOf(removed),
                presets == null ? List.of() : List.copyOf(presets),
                removedPresets == null ? List.of() : List.copyOf(removedPresets)));
        if (blobs != null && !blobs.isEmpty()) PacketDistributor.sendToAllPlayers(new PaintBatchDataS2CPacket(blobs));
    }
}
