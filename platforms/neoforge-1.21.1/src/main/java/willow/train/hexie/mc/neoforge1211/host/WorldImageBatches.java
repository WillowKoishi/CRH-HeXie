package willow.train.hexie.mc.neoforge1211.host;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.emitter.DecalBatch;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.asset.CustomClientAssetManager.AssetChanges;
import willow.train.hexie.custom.sticker.DecalWindows;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerClientController;
import willow.train.hexie.mc.neoforge1211.render.WindowModelParts;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/** Immutable meshes are rebuilt only when attachments/windows change or missing assets arrive. */
final class WorldImageBatches {
    private final Map<Long, Chunk> chunks = new HashMap<>();
    private final DecalWindows.Cache imageCuts = new DecalWindows.Cache();
    private final Set<Long> dirty = new LinkedHashSet<>();
    private final Set<Long> waiting = new LinkedHashSet<>();
    private final Set<Long> inMotion = new LinkedHashSet<>();
    private List<StickerEntry> decals = List.of();
    private List<StickerEntry> windows = List.of();

    private record Chunk(String source, DecalBatch batch, List<StickerEntry> windows) {
        void hide(long tick) {
            HexieCore.renderer().submit(RenderSubmission.builder(source, tick, 1f).build());
        }
    }

    void clear(long tick, boolean submit) {
        if (submit) for (var chunk : chunks.values()) chunk.hide(tick);
        chunks.clear();
        imageCuts.clear();
        dirty.clear();
        waiting.clear();
        inMotion.clear();
        decals = windows = List.of();
    }

    void loaded(long key) {
        if (chunks.containsKey(key)) dirty.add(key);
    }

    void unloaded(long key, long tick) {
        var chunk = chunks.get(key);
        if (chunk != null) chunk.hide(tick);
        dirty.remove(key);
        waiting.remove(key);
        inMotion.remove(key);
    }

    void tick(ClientLevel level, long tick, List<StickerEntry> entries, AssetChanges changes) {
        var visible = StickerClientController.visibleWindows();
        if (decals != entries || windows != visible) {
            decals = entries;
            windows = visible;
            reconcile(tick);
        }
        if (changes != null || tick % 10 == 0) {
            for (long key : waiting) {
                var batch = chunks.get(key).batch;
                if (changes != null && changes.affects(batch.hashes())
                    || tick % 10 == 0 && batch.needsBuild(ActionGroupFrame.ROOT_PARENT,
                            CustomClientAssetCache.generation(), NeoForgeWorldRenderBridge::visitMovingParts)) {
                    dirty.add(key);
                }
            }
        }
        dirty.addAll(inMotion);
        inMotion.clear();
        if (dirty.isEmpty()) return;
        for (long key : dirty) {
            if (!level.getChunkSource().hasChunk(ChunkPos.getX(key), ChunkPos.getZ(key))) continue;
            var chunk = chunks.get(key);
            var builder = RenderSubmission.builder(chunk.source, tick, 1f);
            var batch = chunk.batch;
            batch.updateStateParts(c -> BlockStateCodec.toData(level.getBlockState(new BlockPos(c.x(), c.y(), c.z())),
                    java.util.Optional.empty()), WindowModelParts::pose);
            var moving = pistonMotion(level, batch);
            if (!moving.isEmpty()) inMotion.add(key);
            var origin = new Cell(ChunkPos.getX(key) << 4, 0, ChunkPos.getZ(key) << 4);
            batch.build(chunk.source, ActionGroupFrame.ROOT_PARENT, origin, NeoForgeWorldRenderBridge::visitMovingParts,
                    CustomClientAssetCache.generation(), hash -> {
                        var image = CustomClientAssetCache.textureForHash("decal:" + hash, hash);
                        if (image == null) {
                            CustomClientAssetCache.requestMissingStickerHash(hash);
                            return false;
                        }
                        builder.addDynamicTexture(image);
                        return true;
                    }, new DecalWindows(chunk.windows, imageCuts), moving);
            if (batch.pending()) waiting.add(key);
            else waiting.remove(key);
            var frame = NeoForgeWorldRenderBridge.blockFrame(key);
            for (var draw : batch.draws()) {
                builder.addProceduralMesh(draw.mesh());
                builder.addGroup(frame.attach(draw.frame()));
            }
            HexieCore.renderer().submit(builder.build());
        }
        dirty.clear();
    }

    private static Map<Cell, DecalBatch.Motion> pistonMotion(ClientLevel level, DecalBatch batch) {
        Map<Cell, DecalBatch.Motion> moving = null;
        for (var entry : batch.entries()) {
            var c = entry.anchorCell();
            var pos = new BlockPos(c.x(), c.y(), c.z());
            if (!level.getBlockState(pos).is(Blocks.MOVING_PISTON)
                    || !(level.getBlockEntity(pos) instanceof PistonMovingBlockEntity piston)
                    || piston.isSourcePiston()) continue;
            if (moving == null) moving = new HashMap<>();
            moving.put(c, new DecalBatch.Motion(pistonPose(c, piston, 0), pistonPose(c, piston, 1)));
        }
        return moving == null ? Map.of() : moving;
    }

    private static RenderPose pistonPose(Cell c, PistonMovingBlockEntity piston, float partial) {
        return RenderPose.translated(c.x() + (double) piston.getXOff(partial),
                c.y() + (double) piston.getYOff(partial), c.z() + (double) piston.getZOff(partial));
    }

    private void reconcile(long tick) {
        Map<Long, List<StickerEntry>> byChunk = new LinkedHashMap<>();
        for (var e : decals) if (e.fragment() != null) {
            var c = e.anchorCell();
            byChunk.computeIfAbsent(ChunkPos.asLong(c.x() >> 4, c.z() >> 4), k -> new ArrayList<>()).add(e);
        }
        chunks.keySet().removeIf(key -> {
            if (byChunk.containsKey(key)) return false;
            unloaded(key, tick);
            return true;
        });
        if (byChunk.isEmpty()) return;
        Map<Long, List<StickerEntry>> masks = new HashMap<>();
        for (var w : windows) {
            var p = StickerPlaneMath.unproject(w.anchorCell(), w.facing(), w.window().offsetU(), w.window().offsetV(), 0);
            // Multi-cell shells can project well beyond the cell that owns their model.
            int cx = (int) Math.floor(p.x()) >> 4, cz = (int) Math.floor(p.z()) >> 4;
            for (int x = cx - 2; x <= cx + 2; x++) for (int z = cz - 2; z <= cz + 2; z++) {
                long key = ChunkPos.asLong(x, z);
                if (byChunk.containsKey(key)) masks.computeIfAbsent(key, k -> new ArrayList<>()).add(w);
            }
        }
        byChunk.forEach((key, entries) -> {
            var old = chunks.get(key);
            var mask = masks.getOrDefault(key, List.of());
            if (old != null && old.batch.entries().equals(entries) && old.windows.equals(mask)) return;
            chunks.put(key, new Chunk("world_image:" + key, new DecalBatch(entries), mask));
            dirty.add(key);
        });
    }
}
