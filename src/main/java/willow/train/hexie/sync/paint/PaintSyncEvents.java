package willow.train.hexie.sync.paint;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.paint.FreePaintBridge;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintPresetEntry;

/**
 * Event-driven server coordinator for Free Paint synchronization:
 * - On player login: sends active hash manifest + saved presets ONCE (no bulk image flood).
 * - On client ack / lazy batch request: serves only requested missing hashes.
 * - On texture/preset add/update: broadcasts lightweight delta to all online players, and pushes
 *   the newly added PNG bytes only to players who do not already hold that hash.
 * - Periodic low-frequency GC sweep (every 60s): evicts blobs unreferenced past grace period and
 *   broadcasts eviction delta to clients.
 */
public final class PaintSyncEvents {
    private static final int GC_INTERVAL_TICKS = 20 * 60; // Every 60 seconds
    private static final Map<UUID, Set<String>> PLAYER_KNOWN_HASHES = new ConcurrentHashMap<>();
    private static int gcTickCounter = 0;

    private PaintSyncEvents() {}

    public static void install() {
        NeoForge.EVENT_BUS.register(PaintSyncEvents.class);
    }

    @SubscribeEvent
    public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) return;
        MinecraftServer server = sp.getServer();
        if (server == null) return;
        PLAYER_KNOWN_HASHES.put(sp.getUUID(), ConcurrentHashMap.newKeySet());
        FreePaintBridge.ManifestSnapshot snap = HexieBridges.freePaint().manifestSnapshot(server);
        PacketDistributor.sendToPlayer(sp, new PaintManifestS2CPacket(snap.version(), snap.activeHashes(), snap.presets()));
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            PLAYER_KNOWN_HASHES.remove(sp.getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (++gcTickCounter < GC_INTERVAL_TICKS) return;
        gcTickCounter = 0;
        MinecraftServer server = event.getServer();
        if (server == null) return;
        FreePaintBridge.EvictResult res = HexieBridges.freePaint().collectGarbage(server);
        if (res != null && !res.evictedHashes().isEmpty()) {
            for (Set<String> known : PLAYER_KNOWN_HASHES.values()) {
                known.removeAll(res.evictedHashes());
            }
            broadcastDelta(server, res.manifestVersion(), List.of(), res.evictedHashes(),
                    List.of(), List.of(), Map.of());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        PLAYER_KNOWN_HASHES.clear();
        gcTickCounter = 0;
    }

    public static void onClientAck(ServerPlayer player, long manifestVersion, List<String> missingHashes) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        FreePaintBridge.ManifestSnapshot snap = HexieBridges.freePaint().manifestSnapshot(server);
        Set<String> known = PLAYER_KNOWN_HASHES.computeIfAbsent(player.getUUID(), k -> ConcurrentHashMap.newKeySet());
        // Everything in the server manifest NOT reported as missing is already cached on this client's disk!
        for (String h : snap.activeHashes()) {
            if (!missingHashes.contains(h)) {
                known.add(h);
            }
        }
        if (!missingHashes.isEmpty()) {
            handleBatchRequest(player, missingHashes);
        }
    }

    public static void handleBatchRequest(ServerPlayer player, List<String> requestedHashes) {
        if (requestedHashes == null || requestedHashes.isEmpty()) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        Map<String, byte[]> batch = new LinkedHashMap<>();
        int count = 0;
        for (String hash : requestedHashes) {
            if (count >= PaintLimits.MAX_BATCH_REQUEST) break;
            if (!PaintLimits.isValidHash(hash) || batch.containsKey(hash)) continue;
            byte[] bytes = HexieBridges.freePaint().loadBlob(server, hash);
            if (bytes != null && bytes.length > 0) {
                batch.put(hash, bytes);
                count++;
            }
        }
        if (!batch.isEmpty()) {
            PacketDistributor.sendToPlayer(player, new PaintBatchDataS2CPacket(batch));
            Set<String> known = PLAYER_KNOWN_HASHES.computeIfAbsent(player.getUUID(), k -> ConcurrentHashMap.newKeySet());
            known.addAll(batch.keySet());
        }
    }

    public static void markPlayerHasHashes(ServerPlayer player, String... hashes) {
        if (player == null || hashes == null) return;
        Set<String> known = PLAYER_KNOWN_HASHES.computeIfAbsent(player.getUUID(), k -> ConcurrentHashMap.newKeySet());
        for (String h : hashes) {
            if (PaintLimits.isValidHash(h)) known.add(h);
        }
    }

    public static void broadcastDelta(MinecraftServer server, long manifestVersion,
                                      List<String> addedHashes, List<String> removedHashes,
                                      List<PaintPresetEntry> upsertedPresets, List<String> removedPresetIds,
                                      Map<String, byte[]> pushedBlobs) {
        if (server == null) return;
        PaintManifestDeltaS2CPacket delta = new PaintManifestDeltaS2CPacket(
                manifestVersion,
                addedHashes == null ? List.of() : List.copyOf(addedHashes),
                removedHashes == null ? List.of() : List.copyOf(removedHashes),
                upsertedPresets == null ? List.of() : List.copyOf(upsertedPresets),
                removedPresetIds == null ? List.of() : List.copyOf(removedPresetIds));
        PacketDistributor.sendToAllPlayers(delta);

        if (pushedBlobs == null || pushedBlobs.isEmpty()) return;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            Set<String> known = PLAYER_KNOWN_HASHES.computeIfAbsent(sp.getUUID(), k -> ConcurrentHashMap.newKeySet());
            Map<String, byte[]> toSend = null;
            for (var e : pushedBlobs.entrySet()) {
                if (!known.contains(e.getKey())) {
                    if (toSend == null) toSend = new LinkedHashMap<>();
                    toSend.put(e.getKey(), e.getValue());
                }
            }
            if (toSend != null && !toSend.isEmpty()) {
                PacketDistributor.sendToPlayer(sp, new PaintBatchDataS2CPacket(toSend));
                known.addAll(toSend.keySet());
            }
        }
    }
}
