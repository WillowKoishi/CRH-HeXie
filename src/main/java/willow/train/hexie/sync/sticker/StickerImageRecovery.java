package willow.train.hexie.sync.sticker;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.network.PacketDistributor;
import willow.train.hexie.core.util.general.ContentAddressedBlobStore;

/** Bounded recovery requests for missing server images; cache files are never removed. */
final class StickerImageRecovery {
    private static final Map<ServerLevel, Map<String, Long>> REQUESTS = new WeakHashMap<>();
    private StickerImageRecovery() {}
    static void request(ServerLevel level, String hash) {
        if (!ContentAddressedBlobStore.validHash(hash)) return;
        long now = System.currentTimeMillis();
        Map<String, Long> requests = REQUESTS.computeIfAbsent(level, ignored -> new LinkedHashMap<>());
        requests.entrySet().removeIf(entry -> now - entry.getValue() > 300000L);
        if (requests.size() >= 1024 || now - requests.getOrDefault(hash, 0L) < 30000L) return;
        requests.put(hash, now);
        PacketDistributor.sendToPlayersInDimension(level, new StickerImageMissingS2CPacket(hash));
    }
    static boolean expected(ServerLevel level, String hash) {
        var requests = REQUESTS.get(level);
        return requests != null && System.currentTimeMillis() - requests.getOrDefault(hash, 0L) < 300000L;
    }
    static void completed(ServerLevel level, String hash) {
        var requests = REQUESTS.get(level);
        if (requests != null) requests.remove(hash);
    }
    static void clear() { REQUESTS.clear(); }
}
