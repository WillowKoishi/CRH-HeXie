package willow.train.hexie.mc.neoforge1211.render;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import willow.train.hexie.HexieCore;

/**
 * Verbatim bake-time crease-angle-aware (60-deg) smooth per-vertex normal baker for curved OBJ
 * carriage shells (CRH1A/CRH2A/CR200J/SS7D heads, streamlined roofs, nose covers, and doors).
 * Feeds both world chunk rendering and {@link NeoForgeModelMeshCompiler} compiled GPU meshes.
 */
public final class SmoothShellNormals {
    private static final float CREASE_COS = 0.50f;

    private record PosKey(int x, int y, int z) {
        static PosKey of(float x, float y, float z) {
            return new PosKey(Math.round(x * 2048f), Math.round(y * 2048f), Math.round(z * 2048f));
        }
    }

    private record BucketKey(RenderType layer, Direction side) {}

    private record FaceInfo(float nx, float ny, float nz, float area) {}

    private SmoothShellNormals() {}

    public static void register(ModelEvent.ModifyBakingResult event) {
        Map<ModelResourceLocation, BakedModel> models = event.getModels();
        var pool = new BakedQuadPool();
        for (Block block : BuiltInRegistries.BLOCK) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            if (id == null || !HexieCore.MOD_ID.equals(id.getNamespace())) continue;
            if (!shouldSmoothBlock(id.getPath())) continue;
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                var key = BlockModelShaper.stateToModelLocation(state);
                models.computeIfPresent(key, (k, m) -> smooth(m, state, pool));
            }
        }
        // Also smooth standalone CRH1A nose covers, CR200J fairings & CRH1/CRH2 door leaf models
        for (ModelResourceLocation loc : new ArrayList<>(models.keySet())) {
            if (!HexieCore.MOD_ID.equals(loc.id().getNamespace())) continue;
            String p = loc.id().getPath();
            if (p.contains("/head/cover_") || p.contains("/door/") || p.contains("/head/coupler_fairing")) {
                models.computeIfPresent(loc, (k, m) -> smooth(m, null, pool));
            }
        }
    }

    private static boolean shouldSmoothBlock(String path) {
        return path.equals("crh1a_head")
                || path.equals("crh2a_head")
                || path.equals("cr200j_front")
                || path.equals("ss7d_head")
                || path.equals("df11g_front2")
                || path.equals("hxd3d_front")
                || path.startsWith("crh1a_carport")
                || path.startsWith("crh2a_carport")
                || path.startsWith("crh1a_panel")
                || path.startsWith("crh2a_panel")
                || path.equals("crh1a_endface")
                || path.equals("crh2a_endface");
    }

    public static BakedModel smooth(BakedModel original, BlockState state) {
        return smooth(original, state, null);
    }

    private static BakedModel smooth(BakedModel original, BlockState state, BakedQuadPool pool) {
        if (original == null || original instanceof SmoothedModel) return original;
        var rand = RandomSource.create(42L);
        var rawBuckets = new HashMap<BucketKey, List<BakedQuad>>();
        var posFaces = new HashMap<PosKey, List<FaceInfo>>(2048);
        int totalQuads = 0;
        boolean layerAgnostic = false;

        if (state != null) {
            var layers = new ArrayList<RenderType>(4);
            for (RenderType rt : original.getRenderTypes(state, rand, ModelData.EMPTY)) {
                layers.add(rt);
            }
            if (layers.isEmpty()) layers.add(null);
            for (RenderType layer : layers) {
                totalQuads += collectLayerQuads(original, state, layer, rand, rawBuckets, posFaces);
            }
        } else {
            RenderType[] candidateLayers = {
                    RenderType.solid(), RenderType.cutoutMipped(), RenderType.cutout(), RenderType.translucent()
            };
            Set<BakedQuad> seenStandaloneQuads = Collections.newSetFromMap(new IdentityHashMap<>());
            boolean sharedAcrossLayers = false;
            var probed = new HashMap<BucketKey, List<BakedQuad>>();
            for (RenderType layer : candidateLayers) {
                for (int s = -1; s < 6; s++) {
                    Direction side = s < 0 ? null : Direction.values()[s];
                    rand.setSeed(42L);
                    List<BakedQuad> quads = original.getQuads(null, side, rand, ModelData.EMPTY, layer);
                    if (quads.isEmpty()) continue;
                    for (BakedQuad q : quads) {
                        if (!seenStandaloneQuads.add(q)) {
                            sharedAcrossLayers = true;
                            break;
                        }
                    }
                    if (sharedAcrossLayers) break;
                    probed.put(new BucketKey(layer, side), quads);
                }
                if (sharedAcrossLayers) break;
            }
            if (sharedAcrossLayers || probed.isEmpty()) {
                layerAgnostic = true;
                totalQuads = collectLayerQuads(original, null, null, rand, rawBuckets, posFaces);
            } else {
                for (var e : probed.entrySet()) {
                    rawBuckets.put(e.getKey(), e.getValue());
                    totalQuads += indexFaces(e.getValue(), posFaces);
                }
            }
        }
        if (totalQuads == 0) return original;

        if (pool != null) pool.beginModel();
        var smoothedBuckets = new HashMap<BucketKey, List<BakedQuad>>(rawBuckets.size());
        for (var e : rawBuckets.entrySet()) {
            var srcList = e.getValue();
            var dstList = new ArrayList<BakedQuad>(srcList.size());
            for (BakedQuad q : srcList) {
                int[] vd = q.getVertices();
                if (vd.length < 32) {
                    dstList.add(q);
                    continue;
                }
                FaceInfo fi = computeFace(vd);
                if (fi == null) {
                    dstList.add(q);
                    continue;
                }
                int[] copy = vd.clone();
                for (int i = 0; i < 4; i++) {
                    int o = i * 8;
                    PosKey pk = PosKey.of(
                            Float.intBitsToFloat(vd[o]),
                            Float.intBitsToFloat(vd[o + 1]),
                            Float.intBitsToFloat(vd[o + 2]));
                    List<FaceInfo> neighbors = posFaces.get(pk);
                    float sx = fi.nx * fi.area;
                    float sy = fi.ny * fi.area;
                    float sz = fi.nz * fi.area;
                    if (neighbors != null) {
                        for (FaceInfo nf : neighbors) {
                            if (nf == fi) continue;
                            float dot = fi.nx * nf.nx + fi.ny * nf.ny + fi.nz * nf.nz;
                            if (dot >= CREASE_COS) {
                                sx += nf.nx * nf.area;
                                sy += nf.ny * nf.area;
                                sz += nf.nz * nf.area;
                            }
                        }
                    }
                    float len = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
                    float nx = len > 1e-6f ? sx / len : fi.nx;
                    float ny = len > 1e-6f ? sy / len : fi.ny;
                    float nz = len > 1e-6f ? sz / len : fi.nz;
                    copy[o + 7] = packNormal(nx, ny, nz);
                }
                var smoothed = new BakedQuad(copy, q.getTintIndex(), q.getDirection(), q.getSprite(),
                        q.isShade(), q.hasAmbientOcclusion());
                dstList.add(pool == null ? smoothed : pool.share(smoothed));
            }
            smoothedBuckets.put(e.getKey(), List.copyOf(dstList));
        }

        return new SmoothedModel(original, smoothedBuckets, layerAgnostic);
    }

    private static int collectLayerQuads(BakedModel original, BlockState state, RenderType layer, RandomSource rand,
                                         Map<BucketKey, List<BakedQuad>> rawBuckets,
                                         Map<PosKey, List<FaceInfo>> posFaces) {
        int added = 0;
        for (int s = -1; s < 6; s++) {
            Direction side = s < 0 ? null : Direction.values()[s];
            rand.setSeed(42L);
            List<BakedQuad> quads = original.getQuads(state, side, rand, ModelData.EMPTY, layer);
            if (quads.isEmpty()) continue;
            rawBuckets.put(new BucketKey(layer, side), quads);
            added += indexFaces(quads, posFaces);
        }
        return added;
    }

    private static int indexFaces(List<BakedQuad> quads, Map<PosKey, List<FaceInfo>> posFaces) {
        for (BakedQuad q : quads) {
            int[] vd = q.getVertices();
            if (vd.length < 32) continue;
            FaceInfo fi = computeFace(vd);
            if (fi == null) continue;
            for (int i = 0; i < 4; i++) {
                int o = i * 8;
                PosKey pk = PosKey.of(
                        Float.intBitsToFloat(vd[o]),
                        Float.intBitsToFloat(vd[o + 1]),
                        Float.intBitsToFloat(vd[o + 2]));
                posFaces.computeIfAbsent(pk, k -> new ArrayList<>(4)).add(fi);
            }
        }
        return quads.size();
    }

    private static FaceInfo computeFace(int[] vd) {
        float x0 = Float.intBitsToFloat(vd[0]), y0 = Float.intBitsToFloat(vd[1]), z0 = Float.intBitsToFloat(vd[2]);
        float x1 = Float.intBitsToFloat(vd[8]), y1 = Float.intBitsToFloat(vd[9]), z1 = Float.intBitsToFloat(vd[10]);
        float x2 = Float.intBitsToFloat(vd[16]), y2 = Float.intBitsToFloat(vd[17]), z2 = Float.intBitsToFloat(vd[18]);
        float x3 = Float.intBitsToFloat(vd[24]), y3 = Float.intBitsToFloat(vd[25]), z3 = Float.intBitsToFloat(vd[26]);
        float ax = x2 - x0, ay = y2 - y0, az = z2 - z0;
        float bx = x3 - x1, by = y3 - y1, bz = z3 - z1;
        float cx = ay * bz - az * by;
        float cy = az * bx - ax * bz;
        float cz = ax * by - ay * bx;
        float len = (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
        if (len <= 1e-7f) return null;
        return new FaceInfo(cx / len, cy / len, cz / len, len * 0.5f);
    }

    private static int packNormal(float nx, float ny, float nz) {
        int bx = Math.max(-127, Math.min(127, Math.round(nx * 127f))) & 0xFF;
        int by = Math.max(-127, Math.min(127, Math.round(ny * 127f))) & 0xFF;
        int bz = Math.max(-127, Math.min(127, Math.round(nz * 127f))) & 0xFF;
        return bx | (by << 8) | (bz << 16);
    }

    /** Smoothing only replaces normals. Keep placement independence for plain models. */
    static boolean isSmoothedSimple(BakedModel model) {
        return model instanceof SmoothedModel smooth && smooth.isSimple();
    }

    private static final class SmoothedModel extends BakedModelWrapper<BakedModel> {
        private boolean isSimple() {
            return originalModel.getClass() == SimpleBakedModel.class;
        }

        private final Map<BucketKey, List<BakedQuad>> buckets;
        private final boolean layerAgnostic;

        SmoothedModel(BakedModel original, Map<BucketKey, List<BakedQuad>> buckets, boolean layerAgnostic) {
            super(original);
            this.buckets = buckets;
            this.layerAgnostic = layerAgnostic;
        }

        @Override
        public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random,
                                        ModelData data, RenderType layer) {
            List<BakedQuad> cached = buckets.get(new BucketKey(layerAgnostic ? null : layer, side));
            if (cached != null) return cached;
            if (layer == null) {
                var all = new ArrayList<BakedQuad>();
                for (var e : buckets.entrySet()) {
                    if (e.getKey().side == side) all.addAll(e.getValue());
                }
                if (!all.isEmpty()) return all;
            }
            return super.getQuads(state, side, random, data, layer);
        }
    }
}
