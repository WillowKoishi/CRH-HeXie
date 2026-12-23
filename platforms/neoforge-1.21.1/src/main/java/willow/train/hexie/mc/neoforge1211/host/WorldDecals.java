package willow.train.hexie.mc.neoforge1211.host;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.asset.CustomClientAssetManager.AssetChanges;
import willow.train.hexie.custom.paint.PaintModelCache;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerClientController;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/** Tracks surface projections for placed stickers, including those waiting for a block or texture. */
final class WorldDecals {
    private static final String SOURCE = "world_decal:";
    private long nextGroupId = 0x48584400_00000001L;
    private final PaintModelCache paintModels;
    private final Map<Long, Projection> projections = new HashMap<>();
    private final Map<Long, Set<Projection>> sampling = new HashMap<>();
    private final Set<Projection> dirty = new LinkedHashSet<>();
    private List<StickerEntry> snapshot = List.of();

    WorldDecals(PaintModelCache paintModels) {
        this.paintModels = paintModels;
    }

    void blockChanged(BlockPos pos) {
        if (sampling.isEmpty()) return;
        var watchers = sampling.get(chunkKey(pos));
        if (watchers == null) return;
        for (Projection p : watchers) {
            if (p.samples.contains(pos)) dirty.add(p);
        }
    }

    void chunkLoaded(long key) {
        Projection local = projections.get(key);
        if (local != null) dirty.add(local);
        markNeighbors(key);
    }

    void chunkUnloaded(long key, long tick) {
        Projection local = projections.get(key);
        if (local != null) local.detach(tick);
        markNeighbors(key);
    }

    private void markNeighbors(long key) {
        var watchers = sampling.get(key);
        if (watchers != null) dirty.addAll(watchers);
    }

    void clear(long tick, boolean emitEmpty) {
        if (emitEmpty) projections.values().forEach(p -> p.hide(tick));
        projections.clear();
        sampling.clear();
        dirty.clear();
        snapshot = List.of();
    }

    void tick(ClientLevel level, HexieV3NeoForgeRenderConsumer renderer, long tick, AssetChanges changes) {
        if (renderer == null) return;
        List<StickerEntry> entries = StickerClientController.allDecals();
        if (entries != snapshot) reconcile(entries, tick);
        if (changes != null) {
            for (Projection p : projections.values()) {
                if (!p.missing.isEmpty() && changes.affects(p.missing)) dirty.add(p);
            }
        }
        if (dirty.isEmpty()) return;
        var work = List.copyOf(dirty);
        dirty.clear();
        for (Projection p : work) {
            if (level.hasChunk(ChunkPos.getX(p.key), ChunkPos.getZ(p.key))) p.refresh(level, renderer, tick);
            else p.detach(tick);
        }
    }

    private void reconcile(List<StickerEntry> entries, long tick) {
        snapshot = entries;
        Map<Long, List<StickerEntry>> next = new LinkedHashMap<>();
        for (StickerEntry entry : entries) {
            Cell pos = entry.anchorCell();
            long key = ChunkPos.asLong(pos.x() >> 4, pos.z() >> 4);
            next.computeIfAbsent(key, ignored -> new ArrayList<>()).add(entry);
        }
        projections.values().removeIf(p -> {
            if (next.containsKey(p.key)) return false;
            p.detach(tick);
            return true;
        });
        next.forEach((key, list) -> {
            Projection p = projections.computeIfAbsent(key, Projection::new);
            if (!list.equals(p.entries)) {
                p.entries = List.copyOf(list);
                dirty.add(p);
            }
        });
    }

    private static long chunkKey(BlockPos pos) {
        return ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private record Drawn(List<StickerEntry> entries, List<ModelPartRef> parts, Map<String, Long> textures) {}

    private final class Projection {
        final long key;
        final long groupId = nextGroupId++;
        final Set<Long> sampleChunks = new HashSet<>();
        final Set<String> missing = new HashSet<>();
        Set<BlockPos> samples = Set.of();
        List<StickerEntry> entries = List.of();
        Drawn drawn;
        long revision;

        Projection(long key) {
            this.key = key;
        }

        void watch(Set<BlockPos> positions) {
            if (samples.equals(positions)) return;
            for (long chunk : sampleChunks) {
                var watchers = sampling.get(chunk);
                watchers.remove(this);
                if (watchers.isEmpty()) sampling.remove(chunk);
            }
            sampleChunks.clear();
            samples = positions;
            for (BlockPos pos : samples) sampleChunks.add(chunkKey(pos));
            for (long chunk : sampleChunks) {
                sampling.computeIfAbsent(chunk, ignored -> new HashSet<>()).add(this);
            }
        }

        void hide(long tick) {
            if (drawn == null) return;
            drawn = null;
            HexieCore.renderer().submit(RenderSubmission.builder(SOURCE + key, tick, 1.0f).build());
        }

        void detach(long tick) {
            dirty.remove(this);
            watch(Set.of());
            missing.clear();
            hide(tick);
        }

        void refresh(ClientLevel level, HexieV3NeoForgeRenderConsumer renderer, long tick) {
            // Host and neighbor changes must remain observable even when nothing can be drawn.
            Set<BlockPos> positions = collectDecalSampleBlocks(level, entries);
            watch(positions);
            missing.clear();
            Map<String, DynamicTextureSpec> images = loadImages();
            if (images.isEmpty()) {
                hide(tick);
                return;
            }

            var builder = RenderSubmission.builder(SOURCE + key, tick, 1.0f);
            Cell origin = entries.get(0).anchorCell();
            Map<String, Boolean> available = new HashMap<>();
            List<ModelPartRef> parts = buildHosts(level, renderer, positions, origin,
                    hash -> available.computeIfAbsent(hash, h -> {
                        if (CustomClientAssetCache.paintTexture(h) != null) return true;
                        missing.add(h);
                        return false;
                    }), builder);
            if (parts.isEmpty()) {
                hide(tick);
                return;
            }

            Map<String, Long> revisions = new HashMap<>();
            images.forEach((hash, spec) -> revisions.put(hash, spec.revision()));
            var next = new Drawn(entries, parts, revisions);
            if (next.equals(drawn)) return;
            images.values().forEach(builder::addDynamicTexture);
            long seq = 1L;
            for (StickerEntry entry : entries) {
                if (!images.containsKey(entry.decal().imageHash())) continue;
                builder.addOpening(localOpening(entry.toChannelFSubmission(groupId, seq++, true), origin));
            }
            builder.addGroup(NeoForgeWorldRenderBridge.blockFrame(key).attach(new ActionGroupFrame(groupId, ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.STATIC_WORLD, ++revision,
                    RenderPose.translated(origin.x(), origin.y(), origin.z()), Optional.empty(),
                    parts, InstanceParams.DEFAULT)));
            HexieCore.renderer().submit(builder.build());
            drawn = next;
        }

        private Map<String, DynamicTextureSpec> loadImages() {
            Map<String, DynamicTextureSpec> images = new LinkedHashMap<>();
            for (StickerEntry entry : entries) {
                String hash = entry.decal().imageHash();
                if (images.containsKey(hash) || missing.contains(hash)) continue;
                var image = CustomClientAssetCache.textureForHash("decal:" + hash, hash);
                if (image != null) {
                    images.put(hash, image);
                } else {
                    missing.add(hash);
                    CustomClientAssetCache.requestMissingStickerHash(hash);
                }
            }
            return images;
        }
    }

    List<ModelPartRef> previewHosts(ClientLevel level, HexieV3NeoForgeRenderConsumer renderer,
                                    StickerEntry entry, RenderSubmission.Builder builder) {
        if (renderer == null) return List.of();
        return buildHosts(level, renderer, collectDecalSampleBlocks(level, List.of(entry)), entry.anchorCell(),
                hash -> CustomClientAssetCache.paintTexture(hash) != null, builder);
    }

    private List<ModelPartRef> buildHosts(ClientLevel level, HexieV3NeoForgeRenderConsumer renderer,
                                          Set<BlockPos> positions, Cell origin, Predicate<String> hasTexture,
                                          RenderSubmission.Builder builder) {
        var compiler = renderer.compiler();
        var batch = paintModels.new Batch(hasTexture, id -> compiler.tryRestoreProceduralFromCache(id, 1L),
                builder::addProceduralMesh);
        List<ModelPartRef> parts = new ArrayList<>();
        for (BlockPos pos : positions) {
            if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) continue;
            BlockState state = level.getBlockState(pos);
            if (!StickerClientController.isWorldStickerSurface(state)) continue;
            double x = pos.getX() - origin.x(), y = pos.getY() - origin.y(), z = pos.getZ() - origin.z();
            var model = NeoForgeWorldRenderBridge.paintKey(state, level.getBlockEntity(pos));
            if (model != null) {
                parts.add(batch.resolve(model).place(x, y, z));
            } else {
                String id = renderer.registerBlockStateGeometry(state);
                if (!id.isEmpty()) parts.add(ModelPartRef.of(id, "atlas:blocks", RenderPose.translated(x, y, z)));
            }
        }
        return List.copyOf(parts);
    }

    private static Set<BlockPos> collectDecalSampleBlocks(ClientLevel level, List<StickerEntry> entries) {
        Set<BlockPos> sampleBlocks = new LinkedHashSet<>();
        for (StickerEntry entry : entries) {
            Direction facing = NeoForgeLevelBlockSpace.toDirection(entry.facing());
            Direction behind = facing.getOpposite();
            Vec uAxis = StickerData.axisU(entry.facing());
            BlockPos uStep = new BlockPos(
                    (int) Math.round(uAxis.x()), (int) Math.round(uAxis.y()), (int) Math.round(uAxis.z()));
            for (Cell c : entry.footprint()) {
                BlockPos bp = NeoForgeLevelBlockSpace.toBlockPos(c);
                BlockPos bpBehind = bp.relative(behind);
                sampleBlocks.add(bp);
                sampleBlocks.add(bpBehind);
                sampleBlocks.add(bpBehind.below());
                sampleBlocks.add(bp.above());
                sampleBlocks.add(bp.above(2));
                sampleBlocks.add(bp.below());
                sampleBlocks.add(bp.below(2));
                if (!uStep.equals(BlockPos.ZERO)) {
                    sampleBlocks.add(bp.offset(uStep));
                    sampleBlocks.add(bp.subtract(uStep));
                }
            }
        }
        if (!sampleBlocks.isEmpty()) {
            List<BlockPos> resolvedRoots = new ArrayList<>();
            for (BlockPos bp : sampleBlocks) {
                if (!level.hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) continue;
                BlockState st = level.getBlockState(bp);
                if (st.isAir()) continue;
                var owner = willow.train.hexie.mc.neoforge1211.carbody.PartStructures.resolve(level, bp, st);
                if (owner != null && owner.pos() != null && !sampleBlocks.contains(owner.pos())) {
                    resolvedRoots.add(owner.pos());
                }
            }
            sampleBlocks.addAll(resolvedRoots);
        }
        return sampleBlocks;
    }

    static OpeningCutoutSubmission localOpening(OpeningCutoutSubmission op, Cell origin) {
        RenderPose local = RenderPose.translated(-origin.x(), -origin.y(), -origin.z()).compose(op.placement());
        return new OpeningCutoutSubmission(op.ownerGroupId(), op.openingId(), op.kind(), local,
                op.inwardNormal(), op.maskOrImageId(), op.parameters(), op.externallyRenderedCuts());
    }
}
