package willow.train.hexie.mc.forge1201.custom.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import willow.train.hexie.HexieCore;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.mc.forge1201.custom.ChunkStickerData;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;
import willow.train.hexie.render.OpeningCutoutSubmission;

/**
 * Pure client-side Free Sticker state &amp; API-6 Channel F dispatcher
 * (ZERO {@code dev.hexie.renderer.*}, ZERO {@code VertexConsumer}, ZERO BER):
 * <ul>
 *   <li>{@code WINDOW} entries are submitted via {@link HexieCore#renderer()}'s {@code replaceWorldOpenings};</li>
 *   <li>{@code DECAL} entries are consumed via {@code :core} {@code CustomSceneEmitter.buildWorldDecalsMesh}.</li>
 * </ul>
 */
public final class StickerClientController {
    private static final Map<ChunkPos, ChunkStickerData> CLIENT_CHUNKS = new ConcurrentHashMap<>();
    private static volatile long decalRevision = 1L;

    private StickerClientController() {}

    public static long decalRevision() {
        return decalRevision;
    }

    public static void onChunkSync(ChunkPos cpos, List<StickerEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            CLIENT_CHUNKS.remove(cpos);
        } else {
            ChunkStickerData data = CLIENT_CHUNKS.computeIfAbsent(cpos, k -> new ChunkStickerData());
            data.replaceAll(entries);
        }
        decalRevision++;
        rebuildChannelFOpenings();
    }

    public static void clearAll() {
        CLIENT_CHUNKS.clear();
        decalRevision++;
        HexieCore.renderer().replaceWorldOpenings(List.of());
    }

    public static List<StickerEntry> allDecals() {
        if (CLIENT_CHUNKS.isEmpty()) return List.of();
        List<StickerEntry> out = new ArrayList<>();
        for (ChunkStickerData data : CLIENT_CHUNKS.values()) {
            for (StickerEntry entry : data.allEntries()) {
                if (entry.mode() == StickerMode.DECAL && entry.decal().hasImage()) {
                    out.add(entry);
                }
            }
        }
        return out;
    }

    public static Optional<StickerEntry> findExact(BlockPos pos, Direction face) {
        ChunkStickerData data = CLIENT_CHUNKS.get(new ChunkPos(pos));
        return data == null ? Optional.empty() : data.findExact(pos, face);
    }

    public static boolean hasStickerTouching(BlockPos pos, Direction face) {
        ChunkPos center = new ChunkPos(pos);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                ChunkStickerData data = CLIENT_CHUNKS.get(new ChunkPos(center.x + dx, center.z + dz));
                if (data == null) continue;
                for (StickerEntry e : data.entriesAffecting(pos)) {
                    if (face == null || ForgeLevelBlockSpace.toDirection(e.facing()) == face) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static void rebuildChannelFOpenings() {
        List<OpeningCutoutSubmission> openings = new ArrayList<>();
        long seq = 1L;
        for (ChunkStickerData data : CLIENT_CHUNKS.values()) {
            for (StickerEntry entry : data.allEntries()) {
                if (entry.mode() == StickerMode.WINDOW) {
                    openings.add(entry.toChannelFSubmission(0L, seq++));
                }
            }
        }
        HexieCore.renderer().replaceWorldOpenings(openings);
    }
}
