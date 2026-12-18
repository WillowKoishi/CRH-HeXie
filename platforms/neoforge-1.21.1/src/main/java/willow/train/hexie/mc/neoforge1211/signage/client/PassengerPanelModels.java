package willow.train.hexie.mc.neoforge1211.signage.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.render.BakedQuadPool;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayColumn;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayMount;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel;
import willow.train.hexie.signage.PanelDisplayGeometry;

import static willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelExterior.exterior;
import static willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelExterior.onExterior;
import static willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelQuads.cut;
import static willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelQuads.transform;

/**
 * Cuts exact recessed apertures into carriage panel block models and injects the authored
 * electronic destination signage and carriage-number display body/glass sub-models.
 */
public final class PassengerPanelModels {
    public record Layout(Vec3 signOrigin, Vec3 numberOrigin, Vec3 right, Vec3 up, Vec3 normal) {}

    record Face(BakedQuad quad, RenderType layer) {}

    record Opening(Vec3 center, double width, double height, String model) {}

    private static final String SIGN = "crh2a_electronic_signage";
    private static final String NUMBER = "crh2a_carriage_number_display";
    public static final double EPS = 1e-6;

    private static volatile Map<String, BakedModel> screenModels = Map.of();
    private static volatile Map<BlockState, Layout> layouts = new ConcurrentHashMap<>();
    private static volatile Map<BlockState, List<BakedQuad>> displayGlass = new ConcurrentHashMap<>();

    private PassengerPanelModels() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(PassengerPanelModels::registerAdditional);
        modBus.addListener(EventPriority.HIGH, PassengerPanelModels::onModifyBakingResult);
    }

    private static ModelResourceLocation modelLocation(String name) {
        return ModelResourceLocation.standalone(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "block/crh2a/displays/" + name));
    }

    private static void registerAdditional(ModelEvent.RegisterAdditional event) {
        for (String name : List.of(SIGN, NUMBER)) {
            for (String layer : List.of("body", "glass")) {
                event.register(modelLocation(name + "_" + layer));
            }
        }
    }

    private static void onModifyBakingResult(ModelEvent.ModifyBakingResult event) {
        Map<String, BakedModel> parts = new HashMap<>();
        for (String name : List.of(SIGN, NUMBER)) {
            for (String layer : List.of("body", "glass")) {
                String key = name + "_" + layer;
                BakedModel baked = event.getModels().get(modelLocation(key));
                if (baked != null) parts.put(key, baked);
            }
        }
        screenModels = Map.copyOf(parts);
        layouts = new ConcurrentHashMap<>();
        displayGlass = new ConcurrentHashMap<>();
        if (screenModels.size() < 4) return;
        var pool = new BakedQuadPool();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (!PassengerDisplayPanel.supports(block)) continue;
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                var key = BlockModelShaper.stateToModelLocation(state);
                event.getModels().computeIfPresent(key, (ignored, original) -> wrap(original, state, pool));
            }
        }
    }

    public static Layout layout(BlockState state) {
        return layouts.get(state);
    }

    /** Resource-baked display glass faces in block-local coordinates; excludes the carriage's window glass. */
    public static List<BakedQuad> glass(BlockState state) {
        return displayGlass.getOrDefault(state, List.of());
    }

    public static BakedModel wrap(BakedModel original, BlockState state) {
        return wrap(original, state, null);
    }

    private static BakedModel wrap(BakedModel original, BlockState state, BakedQuadPool pool) {
        if (original instanceof MountedModel || !PassengerDisplayPanel.supports(state.getBlock())
                || !state.hasProperty(PanelDisplayMount.PROPERTY) || !PanelDisplayColumn.isValid(state)) {
            return original;
        }
        PanelDisplayMount mount = PanelDisplayMount.get(state);
        if (!mount.hasSign() && !mount.hasNumber()) return original;
        if (screenModels.size() < 4) return original;
        List<Face> source = faces(original, state);
        var plane = exterior(source, state);
        if (plane == null) return original;

        List<Opening> openings = new ArrayList<>();
        double handed = mount.numberLeft() ? 1d : -1d;
        Vec3 sign = null, number = null;
        if (mount.hasSign()) {
            Vec3 center = plane.center().add(plane.right().scale(handed * PanelDisplayGeometry.SIGN_OFFSET_X));
            openings.add(new Opening(center, PanelDisplayGeometry.SIGN_WIDTH, PanelDisplayGeometry.SIGN_HEIGHT, SIGN));
            sign = center.add(plane.normal().scale(PanelDisplayGeometry.DISPLAY_DEPTH));
        }
        if (mount.hasNumber()) {
            Vec3 center = plane.center().add(plane.right().scale(-handed * PanelDisplayGeometry.NUMBER_OFFSET_X));
            openings.add(new Opening(center, PanelDisplayGeometry.NUMBER_WIDTH, PanelDisplayGeometry.NUMBER_HEIGHT, NUMBER));
            number = center.add(plane.normal().scale(PanelDisplayGeometry.DISPLAY_DEPTH));
        }
        layouts.put(state, new Layout(sign, number, plane.right(), plane.up(), plane.normal()));

        if (pool != null) pool.beginModel();
        List<Face> result = new ArrayList<>();
        for (Face face : source) {
            if (plane.layered() || onExterior(face.quad, plane)) {
                for (BakedQuad clipped : cut(face.quad, plane, openings, plane.layered())) {
                    if (pool != null && clipped != face.quad) clipped = pool.share(clipped);
                    result.add(new Face(clipped, face.layer));
                }
            } else {
                result.add(face);
            }
        }
        List<BakedQuad> deferredGlass = new ArrayList<>();
        for (Opening opening : openings) {
            for (String layer : List.of("body", "glass")) {
                BakedModel partial = screenModels.get(opening.model + "_" + layer);
                if (partial == null) continue;
                for (Face face : faces(partial, state)) {
                    BakedQuad quad = transform(face.quad, opening.center, plane);
                    if (pool != null) quad = pool.share(quad);
                    if ("glass".equals(layer)) {
                        // PassengerPanelGlassOverlay draws this cover separately from the body
                        // so the recessed LED surface is drawn before its glass.
                        deferredGlass.add(quad);
                    } else {
                        result.add(new Face(quad, face.layer));
                    }
                }
            }
        }
        if (!deferredGlass.isEmpty()) displayGlass.put(state, List.copyOf(deferredGlass));
        return new MountedModel(original, result, deferredGlass);
    }

    public static List<Face> faces(BakedModel model, BlockState state) {
        List<Face> result = new ArrayList<>();
        RandomSource random = RandomSource.create(42);
        for (RenderType layer : model.getRenderTypes(state, random, ModelData.EMPTY)) {
            for (int side = -1; side < 6; side++) {
                random.setSeed(42);
                for (BakedQuad quad : model.getQuads(state, side < 0 ? null : Direction.values()[side],
                        random, ModelData.EMPTY, layer)) {
                    result.add(new Face(quad, layer));
                }
            }
        }
        return result;
    }

    private static final class MountedModel extends BakedModelWrapper<BakedModel> {
        private final Map<RenderType, List<BakedQuad>> layers;
        private final List<BakedQuad> all;
        private final ChunkRenderTypeSet renderTypes;

        MountedModel(BakedModel original, List<Face> faces, List<BakedQuad> deferredGlass) {
            super(original);
            Map<RenderType, List<BakedQuad>> grouped = new LinkedHashMap<>();
            for (Face face : faces) {
                grouped.computeIfAbsent(face.layer, ignored -> new ArrayList<>()).add(face.quad);
            }
            Map<RenderType, List<BakedQuad>> frozen = new LinkedHashMap<>();
            grouped.forEach((key, value) -> frozen.put(key, List.copyOf(value)));
            this.layers = Map.copyOf(frozen);
            List<BakedQuad> complete = new ArrayList<>();
            for (Face face : faces) complete.add(face.quad);
            complete.addAll(deferredGlass);
            this.all = List.copyOf(complete);
            this.renderTypes = ChunkRenderTypeSet.of(grouped.keySet());
        }

        @Override
        public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random) {
            return side == null ? all : List.of();
        }

        @Override
        public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random,
                                        ModelData data, RenderType layer) {
            return side != null ? List.of() : layer == null ? all : layers.getOrDefault(layer, List.of());
        }

        @Override
        public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
            return renderTypes;
        }
    }
}
