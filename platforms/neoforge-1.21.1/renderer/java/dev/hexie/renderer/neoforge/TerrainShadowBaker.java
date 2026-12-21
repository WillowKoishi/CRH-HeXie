package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.LightState;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.ForwardLight;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.MultiPartBakedModel;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.client.resources.model.WeightedBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.AzaleaBlock;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.PinkPetalsBlock;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.WaterlilyBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.common.Tags;

/** Converts one Minecraft section into shadow geometry and clustered lamps. */
final class TerrainShadowBaker {
    private final Map<BlockState, CachedBlockModel> modelCache = new IdentityHashMap<>(512);
    private static final Direction[] DIRECTIONS = Direction.values();

    private static final int STRIP_CLUSTER_SPAN = 2;

    private record StripEmitter(BlockState state, int lx, int ly, int lz, int wx, int wy, int wz,
                                int emission, boolean isCeilingRoof, double ceilingY) {}

    private static final class StripCluster {
        final BlockState state;
        final Block block;
        final int ly, wy;
        final boolean isCeilingRoof;
        final long idPos;
        int minLx, maxLx, minLz, maxLz;
        int repLx, repLz;
        int maxEmission;
        double sumX, sumY, sumZ;
        int count;
        final List<StripEmitter> members = new ArrayList<>(4);

        StripCluster(StripEmitter first) {
            this.state = first.state;
            this.block = first.state.getBlock();
            this.ly = first.ly;
            this.wy = first.wy;
            this.isCeilingRoof = first.isCeilingRoof;
            this.idPos = BlockPos.asLong(first.wx, first.wy, first.wz);
            this.minLx = this.maxLx = this.repLx = first.lx;
            this.minLz = this.maxLz = this.repLz = first.lz;
            this.maxEmission = first.emission;
            add(first);
        }

        void add(StripEmitter e) {
            if (e.lx < minLx) minLx = e.lx;
            if (e.lx > maxLx) maxLx = e.lx;
            if (e.lz < minLz) minLz = e.lz;
            if (e.lz > maxLz) maxLz = e.lz;
            if (e.emission > maxEmission) maxEmission = e.emission;
            sumX += e.wx + 0.5;
            sumY += e.wy + (e.isCeilingRoof ? e.ceilingY : 0.5);
            sumZ += e.wz + 0.5;
            count++;
            members.add(e);
        }
    }

    /** Cached local-space shadow triangles per BlockState for static JSON/multipart/weighted models (0..5 = Direction, 6 = uncullable). */
    private static final class CachedBlockModel {
        static final CachedBlockModel EMPTY = new CachedBlockModel(new float[7][], new float[7][], true, false);
        static final CachedBlockModel TRANSLUCENT = new CachedBlockModel(new float[7][], new float[7][], true, true);
        final float[][] opaque;
        final float[][] cutout;
        final boolean empty;
        final boolean skipFallback;

        CachedBlockModel(float[][] opaque, float[][] cutout, boolean empty, boolean skipFallback) {
            this.opaque = opaque;
            this.cutout = cutout;
            this.empty = empty;
            this.skipFallback = skipFallback;
        }
    }

    record CachedSection(int secX, int secY, int secZ,
                         float[] boxes, List<ForwardLight.Lamp> emitters,
                         float[] opaqueVerts, float[] cutoutVerts) {
        static CachedSection empty(int sx, int sy, int sz) {
            return new CachedSection(sx, sy, sz, ShadowVertexBuffer.EMPTY, List.of(), ShadowVertexBuffer.EMPTY, ShadowVertexBuffer.EMPTY);
        }

        boolean hasShadowGeometry() {
            return boxes.length != 0 || !emitters.isEmpty() || opaqueVerts.length != 0 || cutoutVerts.length != 0;
        }

        // A light-only edit must not invalidate geometry. Compare all UVs and positions
        // (the previous sampled hash could miss a change to Y, Z or a cutout UV).
        CachedSection reuseUnchanged(CachedSection old) {
            float[] b = Arrays.equals(boxes, old.boxes) ? old.boxes : boxes;
            float[] op = Arrays.equals(opaqueVerts, old.opaqueVerts) ? old.opaqueVerts : opaqueVerts;
            float[] cut = Arrays.equals(cutoutVerts, old.cutoutVerts) ? old.cutoutVerts : cutoutVerts;
            if (b == old.boxes && op == old.opaqueVerts && cut == old.cutoutVerts && emitters.equals(old.emitters)) {
                return old;
            }
            return new CachedSection(secX, secY, secZ, b, emitters, op, cut);
        }
    }

    void clear() {
        modelCache.clear();
    }

    CachedSection bake(ClientLevel level, LevelChunkSection[] sections, int secX, int secY, int secZ,
                       boolean exactBlockShapes) {
        int index = level.getSectionIndexFromSectionY(secY);
        LevelChunkSection section = index >= 0 && index < sections.length ? sections[index] : null;
        if (section == null || section.hasOnlyAir()) return CachedSection.empty(secX, secY, secZ);
        int x0 = secX << 4, y0 = secY << 4, z0 = secZ << 4;
        boolean[] occ = new boolean[4096];
        var partial = new ArrayList<ForwardLight.Box>();
        var emittersOut = new ArrayList<ForwardLight.Lamp>();
        var stripEmitters = new ArrayList<StripEmitter>();
        var opBuf = new ShadowVertexBuffer(0);
        var cutBuf = new ShadowVertexBuffer(0);
        var extraScratch = new ArrayList<ForwardLight.CasterTri>(16);
        var cell = new BlockPos.MutableBlockPos();
        var neighborCell = new BlockPos.MutableBlockPos();
        var rand = RandomSource.create(42L);
        var mc = Minecraft.getInstance();
        BlockRenderDispatcher brd = mc != null ? mc.getBlockRenderer() : null;
        boolean anyFull = false;

        for (int ly = 0; ly < 16; ly++) {
            int wy = y0 + ly;
            for (int lz = 0; lz < 16; lz++) {
                int wz = z0 + lz;
                int row = (ly * 16 + lz) * 16;
                for (int lx = 0; lx < 16; lx++) {
                    BlockState state = section.getBlockState(lx, ly, lz);
                    if (state.isAir()) continue;
                    int wx = x0 + lx;
                    int emission = state.getLightEmission(level, cell.set(wx, wy, wz));
                    if (emission > 0) {
                        double ceilingY = ClientRenderState.ceilingEmitterOffsetY(state);
                        boolean isCeilingRoof = !Double.isNaN(ceilingY);
                        Block b = state.getBlock();
                        if (b instanceof TorchBlock || b instanceof LanternBlock) {
                            emittersOut.add(makeEmitter(state, cell, emission, isCeilingRoof, ceilingY));
                        } else {
                            stripEmitters.add(new StripEmitter(state, lx, ly, lz, wx, wy, wz, emission, isCeilingRoof, ceilingY));
                        }
                        if (!isCeilingRoof) continue;
                    }
                    if (collectCaster(level, section, exactBlockShapes ? brd : null, modelCache, rand, state, cell, neighborCell,
                            lx, ly, lz, wx, wy, wz, partial, opBuf, cutBuf, extraScratch)) {
                        occ[row + lx] = true;
                        anyFull = true;
                    }
                }
            }
        }
        if (!stripEmitters.isEmpty()) clusterLamps(section, x0, z0, stripEmitters, emittersOut);
        var boxes = new ArrayList<ForwardLight.Box>();
        if (anyFull) mergeFullCubes(occ, x0, y0, z0, boxes);
        if (!partial.isEmpty()) {
            boxes.addAll(partial.size() <= 48 ? mergeExactBoxes(partial) : partial);
        }
        return new CachedSection(secX, secY, secZ,
                boxes.isEmpty() ? ShadowVertexBuffer.EMPTY : GpuShadowMap.packBoxes(boxes),
                List.copyOf(emittersOut), opBuf.toArray(), cutBuf.toArray());
    }

    private static void clusterLamps(LevelChunkSection section, int x0, int z0,
                                     List<StripEmitter> stripEmitters, List<ForwardLight.Lamp> emittersOut) {
        // Use a real lamp position when the cluster centroid lands inside a wall.
        var clusters = new ArrayList<StripCluster>();
        for (var e : stripEmitters) {
            StripCluster target = null;
            Block eb = e.state.getBlock();
            for (var cl : clusters) {
                if (cl.ly != e.ly || !cl.state.equals(e.state) || cl.isCeilingRoof != e.isCeilingRoof) continue;
                if (Math.max(cl.maxLx, e.lx) - Math.min(cl.minLx, e.lx) >= STRIP_CLUSTER_SPAN) continue;
                if (Math.max(cl.maxLz, e.lz) - Math.min(cl.minLz, e.lz) >= STRIP_CLUSTER_SPAN) continue;
                if (isSectionLineBlocked(section, eb, e.ly, cl.repLx, cl.repLz, e.lx, e.lz)) continue;
                target = cl;
                break;
            }
            if (target != null) target.add(e);
            else clusters.add(new StripCluster(e));
        }
        for (var cl : clusters) {
            double inv = 1.0 / cl.count;
            double cx = cl.sumX * inv, cy = cl.sumY * inv, cz = cl.sumZ * inv;
            int clx = (int) Math.floor(cx) - x0;
            int clz = (int) Math.floor(cz) - z0;
            if (clx < 0 || clx >= 16 || clz < 0 || clz >= 16
                    || isSectionCellSolidBlocker(section.getBlockState(clx, cl.ly, clz), cl.block)) {
                StripEmitter best = cl.members.getFirst();
                double bestD2 = Double.POSITIVE_INFINITY;
                for (var m : cl.members) {
                    double dx = (m.wx + 0.5) - cx, dz = (m.wz + 0.5) - cz;
                    double d2 = dx * dx + dz * dz;
                    if (d2 < bestD2) { bestD2 = d2; best = m; }
                }
                cx = best.wx + 0.5;
                cy = best.wy + (best.isCeilingRoof ? best.ceilingY : 0.5);
                cz = best.wz + 0.5;
            }
            double boost = Math.min(1.28, 1.0 + 0.09 * (cl.count - 1));
            emittersOut.add(makeClusteredEmitter(cl.state, cl.idPos,
                    new Vec(cx, cy, cz), cl.maxEmission, cl.isCeilingRoof, boost));
        }
    }

    private static void mergeFullCubes(boolean[] occ, int x0, int y0, int z0, List<ForwardLight.Box> boxes) {
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    if (!occ[(y * 16 + z) * 16 + x]) continue;
                    int wx = 1;
                    while (x + wx < 16 && wx < 4 && occ[(y * 16 + z) * 16 + x + wx]) wx++;
                    int wz = 1;
                    outerZ:
                    while (z + wz < 16 && wz < 4) {
                        int r = (y * 16 + z + wz) * 16 + x;
                        for (int dx = 0; dx < wx; dx++) if (!occ[r + dx]) break outerZ;
                        wz++;
                    }
                    int wy = 1;
                    outerY:
                    while (y + wy < 16 && wy < 4) {
                        for (int dz = 0; dz < wz; dz++) {
                            int r = ((y + wy) * 16 + z + dz) * 16 + x;
                            for (int dx = 0; dx < wx; dx++) if (!occ[r + dx]) break outerY;
                        }
                        wy++;
                    }
                    for (int dy = 0; dy < wy; dy++) {
                        for (int dz = 0; dz < wz; dz++) {
                            int r = ((y + dy) * 16 + z + dz) * 16 + x;
                            for (int dx = 0; dx < wx; dx++) occ[r + dx] = false;
                        }
                    }
                    boxes.add(new ForwardLight.Box(
                            new Vec(x0 + x, y0 + y, z0 + z),
                            new Vec(x0 + x + wx, y0 + y + wy, z0 + z + wz)));
                }
            }
        }
    }

    private static boolean isSectionCellSolidBlocker(BlockState st, Block emitterBlock) {
        if (st == null || st.isAir() || st.getBlock() == emitterBlock) return false;
        return st.canOcclude() || st.blocksMotion();
    }

    private static boolean isSectionLineBlocked(LevelChunkSection section, Block emitterBlock, int ly,
                                                int x0, int z0, int x1, int z1) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(z1 - z0));
        if (steps <= 1) return false;
        for (int i = 1; i < steps; i++) {
            int ix = (int) Math.round(x0 + (x1 - x0) * (i / (double) steps));
            int iz = (int) Math.round(z0 + (z1 - z0) * (i / (double) steps));
            if (isSectionCellSolidBlocker(section.getBlockState(ix, ly, iz), emitterBlock)) return true;
        }
        return false;
    }

    private static ForwardLight.Lamp makeEmitter(BlockState state, BlockPos pos, int emission, boolean isCeilingRoof, double ceilingY) {
        double x = pos.getX() + .5, y = pos.getY() + .5, z = pos.getZ() + .5;
        if (state.getBlock() instanceof TorchBlock) {
            if (state.hasProperty(WallTorchBlock.FACING)) {
                var face = state.getValue(WallTorchBlock.FACING);
                x -= .27 * face.getStepX();
                z -= .27 * face.getStepZ();
                y = pos.getY() + .92;
            } else y = pos.getY() + .7;
        } else if (state.getBlock() instanceof LanternBlock) {
            y = pos.getY() + (state.getValue(LanternBlock.HANGING) ? .4375 : .3125);
        } else if (isCeilingRoof) {
            y = pos.getY() + ceilingY;
        }
        return makeClusteredEmitter(state, pos.asLong(), new Vec(x, y, z), emission, isCeilingRoof, 1.0);
    }

    private static ForwardLight.Lamp makeClusteredEmitter(BlockState state, long lightId, Vec pos, int emission,
                                                          boolean isCeilingRoof, double intensityBoost) {
        Vec color;
        if (state.is(Blocks.SOUL_TORCH) || state.is(Blocks.SOUL_WALL_TORCH) || state.is(Blocks.SOUL_LANTERN)
                || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.SOUL_FIRE)) color = new Vec(.22, .72, 1);
        else if (state.is(Blocks.SEA_LANTERN) || state.is(Blocks.END_ROD) || state.is(Blocks.BEACON)) color = new Vec(.78, .91, 1);
        else if (state.is(Blocks.REDSTONE_TORCH) || state.is(Blocks.REDSTONE_WALL_TORCH)) color = new Vec(1, .16, .07);
        else if (isCeilingRoof) color = new Vec(1.0, 0.94, 0.84);
        else color = new Vec(1.0, 0.62, 0.25);
        var source = new LightState(lightId, 0, 0, Vec.ZERO, color, 2.8 * intensityBoost * emission / 15.0, emission,
                true, LightState.LightKind.POINT, 0, 0);
        return new ForwardLight.Lamp(pos, source, ForwardLight.TARGET_ALL | (isCeilingRoof ? ForwardLight.TARGET_CEILING_DOWN : 0));
    }

    /** Full cubes are merged by the caller. Other blocks contribute custom triangles,
     * model quads or, for models without quads, their collision shape. */
    private static boolean collectCaster(ClientLevel level, LevelChunkSection section, BlockRenderDispatcher brd,
                                         Map<BlockState, CachedBlockModel> modelCache, RandomSource rand,
                                         BlockState state, BlockPos.MutableBlockPos cell, BlockPos.MutableBlockPos neighborCell,
                                         int lx, int ly, int lz, int x, int y, int z,
                                         List<ForwardLight.Box> partial, ShadowVertexBuffer opBuf, ShadowVertexBuffer cutBuf,
                                         List<ForwardLight.CasterTri> extraScratch) {
        RenderShape renderShape = state.getRenderShape();
        if (renderShape == RenderShape.INVISIBLE) return false;
        if (ClientRenderState.skipVoxelBox(level, x, y, z, state)) {
            extraScratch.clear();
            ClientRenderState.appendExtraCasterTriangles(level, x, y, z, state, extraScratch);
            for (int i = 0, n = extraScratch.size(); i < n; i++) {
                var ct = extraScratch.get(i);
                var t = ct.triangle();
                boolean isCut = ct.cutoutMode() > 0;
                ShadowVertexBuffer dst = isCut ? cutBuf : opBuf;
                dst.pushTri(
                        (float) t.a().x(), (float) t.a().y(), (float) t.a().z(), ct.ua(), ct.va(),
                        (float) t.b().x(), (float) t.b().y(), (float) t.b().z(), ct.ub(), ct.vb(),
                        (float) t.c().x(), (float) t.c().y(), (float) t.c().z(), ct.uc(), ct.vc(),
                        isCut ? 1f : 0f);
            }
            return false;
        }
        if (!state.getFluidState().isEmpty()) return false;
        Block block = state.getBlock();
        if (block instanceof StainedGlassPaneBlock || state.is(Blocks.GLASS_PANE) || state.is(Tags.Blocks.GLASS_PANES)) {
            return false;
        }
        cell.set(x, y, z);
        if (block instanceof HalfTransparentBlock || state.is(Tags.Blocks.GLASS_BLOCKS)) {
            if (state.getLightBlock(level, cell) < 15) return false;
        }
        if (isIgnoredGroundClutter(state, block)) return false;

        // Fast path: true solid full opaque cubes go to the 4x4x4 greedy box merger!
        if (state.canOcclude() && state.isSolidRender(level, cell)
                && !(block instanceof LeavesBlock) && !(block instanceof HalfTransparentBlock)) {
            VoxelShape occShape = state.getOcclusionShape(level, cell);
            if (Block.isShapeFullBlock(occShape)) {
                return true;
            }
        }

        // Exact BakedModel geometry extraction for ALL non-full / cutout vanilla & modded blocks!
        if (brd != null && renderShape == RenderShape.MODEL) {
            BakedModel model = brd.getBlockModel(state);
            if (model != null) {
                boolean isLeaves = block instanceof LeavesBlock;
                int cullMask = computeNeighborCullMask(level, section, neighborCell, lx, ly, lz, x, y, z, isLeaves);
                Vec3 offset = state.getOffset(level, cell);
                float ox = x + (float) offset.x;
                float oy = y + (float) offset.y;
                float oz = z + (float) offset.z;

                ModelData baseData = state.hasBlockEntity() ? level.getModelData(cell) : ModelData.EMPTY;
                ModelData modelData = model.getModelData(level, cell, state, baseData == null ? ModelData.EMPTY : baseData);
                // Cache static models even for BlockEntity blocks (Create tracks, catenary, signs, panels) whenever ModelData is EMPTY!
                boolean cacheable = (modelData == null || modelData == ModelData.EMPTY)
                        && isCacheableStaticModel(model);

                boolean emitted;
                if (cacheable) {
                    CachedBlockModel cached = modelCache.computeIfAbsent(state, st -> bakeStaticModel(st, model, rand));
                    emitted = emitCachedModel(cached, cullMask, ox, oy, oz, opBuf, cutBuf);
                } else {
                    emitted = emitDynamicModel(state, model, modelData == null ? ModelData.EMPTY : modelData,
                            rand, cullMask, ox, oy, oz, opBuf, cutBuf);
                }
                if (emitted) return false;
            }
        }

        // Fallback for ENTITYBLOCK_ANIMATED (chests, beds, shulkers, banners, BER-only modded blocks) or empty models
        if (!state.canOcclude() && !state.blocksMotion()
                && state.getVisualShape(level, cell, CollisionContext.empty()).isEmpty()) {
            return false;
        }
        VoxelShape shape = state.getShape(level, cell);
        if (Block.isShapeFullBlock(shape) && state.canOcclude()) return true;
        appendShape(state, shape, x, y, z, partial);
        return false;
    }

    private static boolean isIgnoredGroundClutter(BlockState state, Block block) {
        if (block instanceof CarpetBlock || block instanceof PinkPetalsBlock
                || block instanceof WaterlilyBlock || block instanceof BaseRailBlock
                || block instanceof BasePressurePlateBlock || block instanceof RedStoneWireBlock
                || block instanceof DiodeBlock || block instanceof ButtonBlock || block instanceof LeverBlock
                || block instanceof FireBlock) {
            return true;
        }
        if (block instanceof SnowLayerBlock && state.hasProperty(SnowLayerBlock.LAYERS)
                && state.getValue(SnowLayerBlock.LAYERS) <= 2) {
            return true;
        }
        // Skip tiny 1-block grass/flowers/crops to keep shadow maps clean and fast, while keeping bushes, azaleas, bamboo & tall plants!
        return block instanceof BushBlock
                && !(block instanceof AzaleaBlock)
                && !(block instanceof SweetBerryBushBlock)
                && !(block instanceof DoublePlantBlock)
                && !(block instanceof BambooStalkBlock);
    }

    private static boolean isCacheableStaticModel(BakedModel model) {
        return model instanceof SimpleBakedModel || model instanceof MultiPartBakedModel || model instanceof WeightedBakedModel;
    }

    /** Bit i = 1 means cardinal face DIRECTIONS[i] is completely occluded by an adjacent opaque cube (or leaf for leaves). */
    private static int computeNeighborCullMask(ClientLevel level, LevelChunkSection section,
                                               BlockPos.MutableBlockPos npos,
                                               int lx, int ly, int lz, int wx, int wy, int wz, boolean isLeaves) {
        int mask = 0;
        for (int i = 0; i < DIRECTIONS.length; i++) {
            Direction dir = DIRECTIONS[i];
            int nlx = lx + dir.getStepX();
            int nly = ly + dir.getStepY();
            int nlz = lz + dir.getStepZ();
            BlockState ns;
            if ((nlx | nly | nlz) >= 0 && nlx < 16 && nly < 16 && nlz < 16) {
                ns = section.getBlockState(nlx, nly, nlz);
            } else {
                npos.set(wx + dir.getStepX(), wy + dir.getStepY(), wz + dir.getStepZ());
                ns = level.getBlockState(npos);
            }
            if (ns.isAir()) continue;
            if (isLeaves && ns.getBlock() instanceof LeavesBlock) {
                mask |= (1 << i);
                continue;
            }
            if (ns.canOcclude() && ns.isSolidRender(level, npos.set(wx + dir.getStepX(), wy + dir.getStepY(), wz + dir.getStepZ()))) {
                mask |= (1 << i);
            }
        }
        return mask;
    }

    private static CachedBlockModel bakeStaticModel(BlockState state, BakedModel model, RandomSource rand) {
        rand.setSeed(42L);
        ChunkRenderTypeSet layers = model.getRenderTypes(state, rand, ModelData.EMPTY);
        boolean hasTranslucentOnly = !layers.isEmpty()
                && !layers.contains(RenderType.solid())
                && !layers.contains(RenderType.cutout())
                && !layers.contains(RenderType.cutoutMipped());
        if (hasTranslucentOnly) return CachedBlockModel.TRANSLUCENT;

        float[][] opBuckets = new float[7][];
        float[][] cutBuckets = new float[7][];
        boolean any = false;
        var opTmp = new ShadowVertexBuffer(0);
        var cutTmp = new ShadowVertexBuffer(0);

        for (int faceIdx = 0; faceIdx < 7; faceIdx++) {
            Direction dir = faceIdx < 6 ? DIRECTIONS[faceIdx] : null;
            opTmp.size = 0;
            cutTmp.size = 0;
            boolean gotLayerQuad = false;
            for (RenderType rt : layers) {
                if (rt == RenderType.translucent() || rt == RenderType.tripwire()) continue;
                boolean isCut = (rt == RenderType.cutout() || rt == RenderType.cutoutMipped());
                rand.setSeed(42L);
                List<BakedQuad> quads = model.getQuads(state, dir, rand, ModelData.EMPTY, rt);
                if (quads != null && !quads.isEmpty()) {
                    gotLayerQuad = true;
                    appendQuads(quads, isCut ? cutTmp : opTmp, 0f, 0f, 0f, isCut ? 1f : 0f);
                }
            }
            if (!gotLayerQuad) {
                rand.setSeed(42L);
                List<BakedQuad> fallback = model.getQuads(state, dir, rand, ModelData.EMPTY, null);
                if (fallback != null && !fallback.isEmpty()) {
                    boolean isCut = !state.canOcclude();
                    appendQuads(fallback, isCut ? cutTmp : opTmp, 0f, 0f, 0f, isCut ? 1f : 0f);
                }
            }
            if (opTmp.size > 0) {
                opBuckets[faceIdx] = opTmp.toArray();
                any = true;
            }
            if (cutTmp.size > 0) {
                cutBuckets[faceIdx] = cutTmp.toArray();
                any = true;
            }
        }
        return any ? new CachedBlockModel(opBuckets, cutBuckets, false, false) : CachedBlockModel.EMPTY;
    }

    private static boolean emitCachedModel(CachedBlockModel cached, int cullMask, float ox, float oy, float oz,
                                           ShadowVertexBuffer opBuf, ShadowVertexBuffer cutBuf) {
        if (cached.empty) return cached.skipFallback;
        for (int i = 0; i < 6; i++) {
            if ((cullMask & (1 << i)) != 0) continue;
            if (cached.opaque[i] != null) opBuf.appendTranslated(cached.opaque[i], ox, oy, oz);
            if (cached.cutout[i] != null) cutBuf.appendTranslated(cached.cutout[i], ox, oy, oz);
        }
        if (cached.opaque[6] != null) opBuf.appendTranslated(cached.opaque[6], ox, oy, oz);
        if (cached.cutout[6] != null) cutBuf.appendTranslated(cached.cutout[6], ox, oy, oz);
        return true;
    }

    private static boolean emitDynamicModel(BlockState state, BakedModel model, ModelData modelData, RandomSource rand,
                                            int cullMask, float ox, float oy, float oz, ShadowVertexBuffer opBuf, ShadowVertexBuffer cutBuf) {
        rand.setSeed(42L);
        ChunkRenderTypeSet layers = model.getRenderTypes(state, rand, modelData);
        boolean hasTranslucentOnly = !layers.isEmpty()
                && !layers.contains(RenderType.solid())
                && !layers.contains(RenderType.cutout())
                && !layers.contains(RenderType.cutoutMipped());
        if (hasTranslucentOnly) return true; // intentionally transparent modded glass -> no solid shadow, no AABB fallback!

        int beforeOp = opBuf.size;
        int beforeCut = cutBuf.size;
        for (int faceIdx = 0; faceIdx < 7; faceIdx++) {
            if (faceIdx < 6 && (cullMask & (1 << faceIdx)) != 0) continue;
            Direction dir = faceIdx < 6 ? DIRECTIONS[faceIdx] : null;
            boolean gotLayerQuad = false;
            for (RenderType rt : layers) {
                if (rt == RenderType.translucent() || rt == RenderType.tripwire()) continue;
                boolean isCut = (rt == RenderType.cutout() || rt == RenderType.cutoutMipped());
                rand.setSeed(42L);
                List<BakedQuad> quads = model.getQuads(state, dir, rand, modelData, rt);
                if (quads != null && !quads.isEmpty()) {
                    gotLayerQuad = true;
                    appendQuads(quads, isCut ? cutBuf : opBuf, ox, oy, oz, isCut ? 1f : 0f);
                }
            }
            if (!gotLayerQuad) {
                rand.setSeed(42L);
                List<BakedQuad> fallback = model.getQuads(state, dir, rand, modelData, null);
                if (fallback != null && !fallback.isEmpty()) {
                    boolean isCut = !state.canOcclude();
                    appendQuads(fallback, isCut ? cutBuf : opBuf, ox, oy, oz, isCut ? 1f : 0f);
                }
            }
        }
        return opBuf.size > beforeOp || cutBuf.size > beforeCut;
    }

    private static void appendQuads(List<BakedQuad> quads, ShadowVertexBuffer dst, float ox, float oy, float oz, float cutFlag) {
        for (int q = 0, qn = quads.size(); q < qn; q++) {
            BakedQuad quad = quads.get(q);
            if (quad == null) continue;
            int[] v = quad.getVertices();
            if (v == null || v.length < 32) continue;
            int step = v.length >> 2;
            float x0 = Float.intBitsToFloat(v[0]) + ox;
            float y0 = Float.intBitsToFloat(v[1]) + oy;
            float z0 = Float.intBitsToFloat(v[2]) + oz;
            float u0 = cutFlag > 0.5f ? Float.intBitsToFloat(v[4]) : 0f;
            float v0 = cutFlag > 0.5f ? Float.intBitsToFloat(v[5]) : 0f;

            int i1 = step;
            float x1 = Float.intBitsToFloat(v[i1]) + ox;
            float y1 = Float.intBitsToFloat(v[i1 + 1]) + oy;
            float z1 = Float.intBitsToFloat(v[i1 + 2]) + oz;
            float u1 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i1 + 4]) : 0f;
            float v1 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i1 + 5]) : 0f;

            int i2 = step * 2;
            float x2 = Float.intBitsToFloat(v[i2]) + ox;
            float y2 = Float.intBitsToFloat(v[i2 + 1]) + oy;
            float z2 = Float.intBitsToFloat(v[i2 + 2]) + oz;
            float u2 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i2 + 4]) : 0f;
            float v2 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i2 + 5]) : 0f;

            int i3 = step * 3;
            float x3 = Float.intBitsToFloat(v[i3]) + ox;
            float y3 = Float.intBitsToFloat(v[i3 + 1]) + oy;
            float z3 = Float.intBitsToFloat(v[i3 + 2]) + oz;
            float u3 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i3 + 4]) : 0f;
            float v3 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i3 + 5]) : 0f;

            if (triAreaSq(x0, y0, z0, x1, y1, z1, x2, y2, z2) > 1e-9f) {
                dst.pushTri(x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, cutFlag);
            }
            if (triAreaSq(x0, y0, z0, x2, y2, z2, x3, y3, z3) > 1e-9f) {
                dst.pushTri(x0, y0, z0, u0, v0, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3, cutFlag);
            }
        }
    }

    private static float triAreaSq(float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz) {
        float abx = bx - ax, aby = by - ay, abz = bz - az;
        float acx = cx - ax, acy = cy - ay, acz = cz - az;
        float nx = aby * acz - abz * acy;
        float ny = abz * acx - abx * acz;
        float nz = abx * acy - aby * acx;
        return nx * nx + ny * ny + nz * nz;
    }

    private static boolean isFlatGroundCover(Block block) {
        return block instanceof CarpetBlock || block instanceof BaseRailBlock || block instanceof SnowLayerBlock
                || block instanceof BasePressurePlateBlock || block instanceof RedStoneWireBlock
                || block instanceof DiodeBlock;
    }

    private static void appendShape(BlockState state, VoxelShape shape, int wx, int wy, int wz, List<ForwardLight.Box> out) {
        if (shape.isEmpty()) return;
        boolean skipThinFloor = isFlatGroundCover(state.getBlock());
        for (AABB aabb : shape.toAabbs()) {
            // Skip paper-thin flat ground decorations (rails, carpets, snow layers <= 2px) while preserving thin carriage roof plates!
            if (aabb.getXsize() <= 1e-6 || aabb.getYsize() <= 1e-6 || aabb.getZsize() <= 1e-6) continue;
            if (skipThinFloor && aabb.minY <= 1e-4 && aabb.maxY <= 0.13) continue;
            out.add(new ForwardLight.Box(
                    new Vec(wx + aabb.minX, wy + aabb.minY, wz + aabb.minZ),
                    new Vec(wx + aabb.maxX, wy + aabb.maxY, wz + aabb.maxZ)));
        }
    }

    /** Exact merge of AABBs sharing two axes identically and touching/overlapping on the third. */
    private static List<ForwardLight.Box> mergeExactBoxes(List<ForwardLight.Box> input) {
        var list = new ArrayList<ForwardLight.Box>(new LinkedHashSet<>(input));
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < list.size(); i++) {
                var a = list.get(i);
                for (int j = i + 1; j < list.size(); j++) {
                    var b = list.get(j);
                    ForwardLight.Box merged = tryMerge(a, b);
                    if (merged != null) {
                        list.set(i, merged);
                        list.remove(j);
                        a = merged;
                        j--;
                        changed = true;
                    }
                }
            }
        }
        return list;
    }

    private static boolean eq(double a, double b) { return Math.abs(a - b) <= 1e-9; }

    private static ForwardLight.Box tryMerge(ForwardLight.Box a, ForwardLight.Box b) {
        boolean sameX = eq(a.low().x(), b.low().x()) && eq(a.high().x(), b.high().x());
        boolean sameY = eq(a.low().y(), b.low().y()) && eq(a.high().y(), b.high().y());
        boolean sameZ = eq(a.low().z(), b.low().z()) && eq(a.high().z(), b.high().z());
        if (sameX && sameY && a.low().z() <= b.high().z() + 1e-9 && b.low().z() <= a.high().z() + 1e-9)
            return new ForwardLight.Box(Vec.min(a.low(), b.low()), Vec.max(a.high(), b.high()));
        if (sameX && sameZ && a.low().y() <= b.high().y() + 1e-9 && b.low().y() <= a.high().y() + 1e-9)
            return new ForwardLight.Box(Vec.min(a.low(), b.low()), Vec.max(a.high(), b.high()));
        if (sameY && sameZ && a.low().x() <= b.high().x() + 1e-9 && b.low().x() <= a.high().x() + 1e-9)
            return new ForwardLight.Box(Vec.min(a.low(), b.low()), Vec.max(a.high(), b.high()));
        return null;
    }
}
