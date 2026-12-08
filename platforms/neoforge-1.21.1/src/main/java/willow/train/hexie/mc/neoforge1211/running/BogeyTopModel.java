package willow.train.hexie.mc.neoforge1211.running;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.CompositeModel;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Thin MC 1.21.1 {@link BakedModelWrapper} porting original {@code BogeyTopModel} verbatim:
 * delegates exact bolster &amp; EMU floor placement math to {@code :core}'s
 * {@link BogeyRenderEmitter#computeTopPlacement}.
 */
public final class BogeyTopModel extends BakedModelWrapper<BakedModel> {
    private static final ModelProperty<Boolean> REVERSED = new ModelProperty<>();
    private static final ModelProperty<Vec3> OFFSET = new ModelProperty<>();
    private static final ModelProperty<Vec3> FLOOR_OFFSET = new ModelProperty<>();
    private static final ModelProperty<Boolean> SHOW_BOLSTER = new ModelProperty<>();
    private static final ModelProperty<Boolean> SHOW_FLOOR = new ModelProperty<>();

    private static final ModelData BOLSTER_ONLY_DATA = ModelData.builder()
            .with(OFFSET, Vec3.ZERO)
            .with(FLOOR_OFFSET, Vec3.ZERO)
            .with(REVERSED, false)
            .with(SHOW_BOLSTER, true)
            .with(SHOW_FLOOR, false)
            .build();

    private static final ModelData FLOOR_ONLY_DATA = ModelData.builder()
            .with(OFFSET, Vec3.ZERO)
            .with(FLOOR_OFFSET, Vec3.ZERO)
            .with(REVERSED, false)
            .with(SHOW_BOLSTER, false)
            .with(SHOW_FLOOR, true)
            .build();

    /** Unshifted, un-mirrored bolster-only {@link ModelData} for dynamic running-carriage rendering. */
    public static ModelData bolsterOnlyModelData() {
        return BOLSTER_ONLY_DATA;
    }

    /** Unshifted EMU separate-floor-only {@link ModelData} for dynamic running-carriage rendering. */
    public static ModelData floorOnlyModelData() {
        return FLOOR_ONLY_DATA;
    }

    public BogeyTopModel(BakedModel original) {
        super(original);
    }

    public static void register(ModelEvent.ModifyBakingResult event) {
        for (Block block : BuiltInRegistries.BLOCK) {
            if (!(block instanceof StandaloneBogeyBlock)) continue;
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                var key = BlockModelShaper.stateToModelLocation(state);
                event.getModels().computeIfPresent(key, (ignored, model) -> new BogeyTopModel(model));
            }
        }
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter world, BlockPos pos, BlockState state, ModelData data) {
        ModelData inherited = super.getModelData(world, pos, state, data);
        if (world.getBlockEntity(pos) instanceof StandaloneBogeyBlockEntity be) {
            return withBogeyData(inherited, state, be.bogeyData(), false);
        }
        String defaultId = state.getBlock() instanceof StandaloneBogeyBlock sb ? sb.defaultBogeyTypeId() : "hexie:cw2";
        return withBogeyParams(inherited, state, defaultId, BogeyTuning.DEFAULT_HEIGHT, 0, false, false);
    }

    public static ModelData withBogeyData(ModelData inherited, BlockState state, BogeyCellData data,
                                          boolean carriageView) {
        if (data == null) {
            String defaultId = state != null && state.getBlock() instanceof StandaloneBogeyBlock sb
                    ? sb.defaultBogeyTypeId() : "hexie:cw2";
            return withBogeyParams(inherited, state, defaultId, BogeyTuning.DEFAULT_HEIGHT, 0, false, carriageView);
        }
        String bogeyId = data.bogeyTypeId().isEmpty()
                && state != null && state.getBlock() instanceof StandaloneBogeyBlock sb
                ? sb.defaultBogeyTypeId() : data.bogeyTypeId();
        return withBogeyParams(inherited, state, bogeyId, data.floorHeight(), data.longitudinal(),
                data.reversed(), carriageView);
    }

    public static ModelData withBogeyParams(ModelData inherited, BlockState state, String bogeyId,
                                            int floorHeight, int longitudinal, boolean reversed,
                                            boolean carriageView) {
        boolean xAxis = state != null && state.hasProperty(StandaloneBogeyBlock.HORIZONTAL_AXIS)
                && state.getValue(StandaloneBogeyBlock.HORIZONTAL_AXIS) == Direction.Axis.X;
        boolean headMounted = state != null && state.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)
                && state.getValue(StandaloneBogeyBlock.HEAD_MOUNTED);
        BogeyRenderEmitter.BogeyTopPlacement tp = BogeyRenderEmitter.computeTopPlacement(
                bogeyId, floorHeight, longitudinal, headMounted, xAxis, carriageView, reversed);
        Vec3 offset = new Vec3(tp.bolsterOffset().x(), tp.bolsterOffset().y(), tp.bolsterOffset().z());
        Vec3 floorOffset = new Vec3(tp.floorOffset().x(), tp.floorOffset().y(), tp.floorOffset().z());
        return (inherited == null ? ModelData.EMPTY : inherited).derive()
                .with(OFFSET, offset)
                .with(FLOOR_OFFSET, floorOffset)
                .with(REVERSED, tp.mirrorAlongAxis())
                .with(SHOW_FLOOR, tp.showFloor())
                .build();
    }

    @Override
    public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random) {
        return getQuads(state, side, random, ModelData.EMPTY, null);
    }

    @Override
    public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random,
                                    ModelData data, RenderType layer) {
        Vec3 offset = data.get(OFFSET);
        if (offset == null) {
            String defId = state != null && state.getBlock() instanceof StandaloneBogeyBlock sb
                    ? sb.defaultBogeyTypeId() : "hexie:cw2";
            boolean xAxis = state != null && state.hasProperty(StandaloneBogeyBlock.HORIZONTAL_AXIS)
                    && state.getValue(StandaloneBogeyBlock.HORIZONTAL_AXIS) == Direction.Axis.X;
            boolean headMounted = state != null && state.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)
                    && state.getValue(StandaloneBogeyBlock.HEAD_MOUNTED);
            var tp = BogeyRenderEmitter.computeTopPlacement(
                    defId, BogeyTuning.DEFAULT_HEIGHT, 0, headMounted, xAxis, false, false);
            offset = new Vec3(tp.bolsterOffset().x(), tp.bolsterOffset().y(), tp.bolsterOffset().z());
        }
        boolean showBolster = !Boolean.FALSE.equals(data.get(SHOW_BOLSTER));
        if (originalModel instanceof CompositeModel.Baked assembly) {
            var bolster = assembly.getPart("bolster");
            var floor = assembly.getPart("floor");
            if (bolster != null || floor != null) {
                var result = new ArrayList<BakedQuad>();
                if (showBolster && bolster != null) {
                    result.addAll(bolsterQuads(bolster, state, side, random, data, layer, offset));
                }
                Boolean showFloor = data.get(SHOW_FLOOR);
                boolean hideFloor = state != null && state.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)
                        && state.getValue(StandaloneBogeyBlock.HEAD_MOUNTED);
                if (floor != null && !hideFloor && !Boolean.FALSE.equals(showFloor)) {
                    Vec3 fOff = data.get(FLOOR_OFFSET);
                    result.addAll(partQuads(floor, state, side, random, data, layer, fOff));
                }
                return result;
            }
        }
        if (!showBolster) {
            return List.of();
        }
        return bolsterQuads(originalModel, state, side, random, data, layer, offset);
    }

    private static List<BakedQuad> bolsterQuads(BakedModel model, BlockState state, Direction side, RandomSource random,
                                                ModelData data, RenderType layer, Vec3 shift) {
        if (model == null || (state != null && layer != null && !model.getRenderTypes(state, random, data).contains(layer))) {
            return List.of();
        }
        if (state == null || !Boolean.TRUE.equals(data.get(REVERSED))
                || !state.hasProperty(StandaloneBogeyBlock.HORIZONTAL_AXIS)) {
            return shifted(model, state, side, random, data, layer, shift);
        }
        Direction.Axis axis = state.getValue(StandaloneBogeyBlock.HORIZONTAL_AXIS);
        float twiceCenter = 1.0f + 2.0f * (float) axis.choose(shift.x, shift.y, shift.z);
        Direction mirroredSide = mirrorFace(side, axis);
        return shifted(model, state, mirroredSide, random, data, layer, shift).stream()
                .map(q -> reflectQuad(q, axis, twiceCenter))
                .toList();
    }

    private static List<BakedQuad> partQuads(BakedModel part, BlockState state, Direction side, RandomSource random,
                                             ModelData data, RenderType layer, Vec3 shift) {
        if (part == null || (state != null && layer != null && !part.getRenderTypes(state, random, data).contains(layer))) {
            return List.of();
        }
        return shifted(part, state, side, random, data, layer, shift);
    }

    private static List<BakedQuad> shifted(BakedModel model, BlockState state, Direction side, RandomSource random,
                                           ModelData data, RenderType layer, Vec3 offset) {
        if (state == null || offset == null || offset.equals(Vec3.ZERO)) {
            return model.getQuads(state, side, random, data, layer);
        }
        if (side != null) return List.of();
        var quads = new ArrayList<>(model.getQuads(state, null, random, data, layer));
        for (Direction face : Direction.values()) {
            quads.addAll(model.getQuads(state, face, random, data, layer));
        }
        return quads.stream().map(quad -> {
            int[] vertices = quad.getVertices().clone();
            int stride = vertices.length / 4;
            for (int i = 0; i < 4; i++) {
                int p = i * stride;
                vertices[p] = Float.floatToRawIntBits(Float.intBitsToFloat(vertices[p]) + (float) offset.x);
                vertices[p + 1] = Float.floatToRawIntBits(Float.intBitsToFloat(vertices[p + 1]) + (float) offset.y);
                vertices[p + 2] = Float.floatToRawIntBits(Float.intBitsToFloat(vertices[p + 2]) + (float) offset.z);
            }
            return new BakedQuad(vertices, quad.getTintIndex(), quad.getDirection(), quad.getSprite(),
                    quad.isShade(), quad.hasAmbientOcclusion());
        }).toList();
    }

    private static Direction mirrorFace(Direction side, Direction.Axis axis) {
        if (side == null) return null;
        return side.getAxis() == axis ? side.getOpposite() : side;
    }

    private static BakedQuad reflectQuad(BakedQuad quad, Direction.Axis axis, float twiceCenter) {
        int[] src = quad.getVertices();
        int stride = src.length / 4;
        int[] dst = new int[src.length];
        // Reverse vertex order 0,1,2,3 -> 3,2,1,0 to preserve outward CCW winding after mirror
        for (int i = 0; i < 4; i++) {
            int si = (3 - i) * stride;
            int di = i * stride;
            System.arraycopy(src, si, dst, di, stride);
            if (axis == Direction.Axis.X) {
                dst[di] = Float.floatToRawIntBits(twiceCenter - Float.intBitsToFloat(src[si]));
            } else {
                dst[di + 2] = Float.floatToRawIntBits(twiceCenter - Float.intBitsToFloat(src[si + 2]));
            }
            if (stride >= 8) {
                int np = src[si + 7];
                byte nx = (byte) (np & 0xFF);
                byte ny = (byte) ((np >> 8) & 0xFF);
                byte nz = (byte) ((np >> 16) & 0xFF);
                if (axis == Direction.Axis.X) nx = (byte) Math.max(-127, Math.min(127, -nx));
                else nz = (byte) Math.max(-127, Math.min(127, -nz));
                dst[di + 7] = (np & 0xFF000000) | (nx & 0xFF) | ((ny & 0xFF) << 8) | ((nz & 0xFF) << 16);
            }
        }
        return new BakedQuad(dst, quad.getTintIndex(), mirrorFace(quad.getDirection(), axis),
                quad.getSprite(), quad.isShade(), quad.hasAmbientOcclusion());
    }
}
