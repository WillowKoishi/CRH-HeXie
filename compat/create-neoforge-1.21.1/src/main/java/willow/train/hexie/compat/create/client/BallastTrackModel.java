package willow.train.hexie.compat.create.client;

import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.content.trains.track.TrackModel;
import com.tterrag.registrate.util.nullness.NonNullFunction;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import willow.train.hexie.compat.create.blocks.BallastData;
import willow.train.hexie.compat.create.blocks.TrackBallast;

/** Wraps HeXie's straight track models to append dynamic painted ballast or ballastless slab quads. */
public final class BallastTrackModel extends BakedModelWrapper<BakedModel> {
    public static final ModelProperty<BlockState> TEXTURE = new ModelProperty<>();
    public static final ModelProperty<List<BakedQuad>> FLEXI_BALLAST = new ModelProperty<>();

    public static BakedModel create(BakedModel original) {
        return new TrackModel(new BallastTrackModel(original));
    }

    public static NonNullFunction<BakedModel, ? extends BakedModel> factory() {
        return BallastTrackModel::create;
    }

    public BallastTrackModel(BakedModel original) {
        super(original);
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter world, BlockPos pos, BlockState state, ModelData data) {
        ModelData inherited = super.getModelData(world, pos, state, data);
        if (SlabTrackModels.applies(state)) {
            return inherited.derive().with(SlabTrackModels.POSITION, pos.immutable()).build();
        }
        if (inherited.has(TEXTURE)) {
            return inherited;
        }
        BlockState ballast = world.getBlockEntity(pos) instanceof BallastData holder
                ? holder.hexie$getBallast(null)
                : Blocks.COBBLESTONE.defaultBlockState();
        return inherited.derive().with(TEXTURE, ballast).build();
    }

    /** Refresh model data and curved buffers after new ballast state arrives from the server. */
    public static void ballastDataRead(TrackBlockEntity track, boolean packet) {
        if (packet && track.getLevel() != null && track.getLevel().isClientSide) {
            track.requestModelDataUpdate();
            BlockState state = track.getBlockState();
            track.getLevel().sendBlockUpdated(track.getBlockPos(), state, state, 8);
        }
        BallastCurveBuffers.changed(track);
    }

    @Override
    public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random,
                                    ModelData data, RenderType layer) {
        var original = super.getQuads(state, side, random, data, layer);
        if (state == null || side != null || (layer != null && layer != RenderType.cutoutMipped())) {
            return original;
        }
        if (SlabTrackModels.applies(state)) {
            List<BakedQuad> result = new ArrayList<>(original);
            BlockPos pos = data.get(SlabTrackModels.POSITION);
            SlabTrackModels.addStraight(result, state.getValue(TrackBlock.SHAPE),
                    pos == null ? BlockPos.ZERO : pos, data.get(SlabTrackModels.FLEXI_PHASE));
            return result;
        }
        if (!TrackBallast.enabled(state)) {
            return original;
        }
        List<BakedQuad> result = new ArrayList<>(original);
        BlockState texture = data.get(TEXTURE);
        List<BakedQuad> projected = data.get(FLEXI_BALLAST);
        result.addAll(projected != null ? projected : BallastModels.straight(state.getValue(TrackBlock.SHAPE),
                texture == null ? Blocks.COBBLESTONE.defaultBlockState() : texture));
        return result;
    }
}
