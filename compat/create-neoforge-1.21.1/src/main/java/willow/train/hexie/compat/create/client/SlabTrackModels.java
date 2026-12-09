package willow.train.hexie.compat.create.client;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries.TrackBed;
import willow.train.hexie.compat.create.client.BallastMesh.Frame;
import willow.train.hexie.compat.create.client.BallastMesh.Point;
import willow.train.hexie.compat.create.client.BallastMesh.Quad;

/** Caches straight and curved smooth-stone slab track bed geometry. */
public final class SlabTrackModels {
    private static final double ASCENDING_HEIGHT = 0.12938972564 + Math.sqrt(2) / 16;
    static final ModelProperty<BlockPos> POSITION = new ModelProperty<>();
    public static final ModelProperty<Double> FLEXI_PHASE = new ModelProperty<>();

    private record Key(Vec3 axis, double phase) {}

    private static final Cache<Key, List<BakedQuad>> STRAIGHTS = CacheBuilder.newBuilder().maximumSize(256).build();

    private SlabTrackModels() {}

    public static boolean applies(BlockState state) {
        return state.getBlock() instanceof TrackBlock track
                && CreateTrackRegistries.bed(track.getMaterial()) == TrackBed.SLAB;
    }

    static void clear() {
        STRAIGHTS.invalidateAll();
    }

    static void addStraight(List<BakedQuad> result, TrackShape shape, BlockPos pos, Double flexiPhase) {
        if (shape == TrackShape.NONE) {
            return;
        }
        Vec3 origin = Vec3.atLowerCornerOf(pos);
        for (Vec3 axis : shape.getAxes()) {
            Vec3 center = new Vec3(0.5, axis.y == 0 ? 0 : 0.5, 0.5);
            Vec3 start = center.subtract(axis.scale(0.5));
            double phase = flexiPhase != null ? flexiPhase : SlabTrackMesh.phase(origin.add(start).dot(axis.normalize()));
            Key key = new Key(axis, phase);
            result.addAll(STRAIGHTS.asMap().computeIfAbsent(key, ignored -> bakeStraight(key, start)));
        }
    }

    private static List<BakedQuad> bakeStraight(Key key, Vec3 start) {
        Vec3 axis = key.axis;
        Point side = point(new Vec3(axis.z, 0, -axis.x).normalize());
        double top = axis.y == 0 ? SlabTrackMesh.HEIGHT : ASCENDING_HEIGHT;
        var frames = List.of(new Frame(point(start), side), new Frame(point(start.add(axis)), side));
        List<Quad> mesh = SlabTrackMesh.build(frames, TrackBedSampling.sample(frames), key.phase, top, top);
        var stone = BallastModels.material(Blocks.SMOOTH_STONE.defaultBlockState());
        return mesh.stream().map(quad -> BallastModels.bake(quad, stone)).toList();
    }

    static List<Quad> curve(BezierConnection curve, BallastCurveGeometry.CurveEnds ends) {
        List<Frame> frames = ends == null
                ? BallastCurveGeometry.curveFrames(curve)
                : BallastCurveGeometry.curveFrames(curve, ends);
        if (frames.size() < 2) {
            return List.of();
        }
        Frame first = frames.getFirst();
        Point world = first.center().add(point(Vec3.atLowerCornerOf(curve.bePositions.getFirst())));
        Point tangent = point(curve.axes.getFirst().normalize());
        double start = world.x() * tangent.x() + world.y() * tangent.y() + world.z() * tangent.z();
        boolean fromAscending = ends == null
                ? BallastCurveGeometry.meetsAscendingBlock(curve, true)
                : ends.first() == BallastCurveGeometry.End.ASCENDING;
        boolean toAscending = ends == null
                ? BallastCurveGeometry.meetsAscendingBlock(curve, false)
                : ends.second() == BallastCurveGeometry.End.ASCENDING;
        double fromHeight = fromAscending ? ASCENDING_HEIGHT : SlabTrackMesh.HEIGHT;
        double toHeight = toAscending ? ASCENDING_HEIGHT : SlabTrackMesh.HEIGHT;
        return SlabTrackMesh.build(frames, TrackBedSampling.sample(frames), SlabTrackMesh.phase(start),
                fromHeight, toHeight);
    }

    private static Point point(Vec3 v) {
        return new Point(v.x, v.y, v.z);
    }
}
