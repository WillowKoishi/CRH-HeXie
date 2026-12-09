package willow.train.hexie.compat.create.client;

import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlock;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.compat.create.client.BallastMesh.Frame;
import willow.train.hexie.compat.create.client.BallastMesh.Quad;

import static willow.train.hexie.compat.create.client.BallastModels.point;

/** Samples curved track frames and sweeps ballast meshes meeting Create straight and ascending blocks. */
final class BallastCurveGeometry {
    private BallastCurveGeometry() {}

    enum End {
        NORMAL,
        ASCENDING
    }

    record CurveEnds(End first, End second) {
        End get(boolean firstEnd) {
            return firstEnd ? first : second;
        }
    }

    static List<Quad> curve(BezierConnection curve, CurveEnds ends) {
        return BallastMesh.sweepCurve(TrackBedSampling.simplify(curveFrames(curve, ends)));
    }

    static CurveEnds curveEnds(BezierConnection curve, BlockGetter level, CurveEnds previous) {
        return new CurveEnds(placedEnd(curve, level, true, previous), placedEnd(curve, level, false, previous));
    }

    static End placedEnd(BezierConnection curve, BlockGetter level, boolean first, CurveEnds previous) {
        var state = level.getBlockState(curve.bePositions.get(first));
        if (state.getBlock() instanceof TrackBlock) {
            return state.getValue(TrackBlock.SHAPE).getAxes().stream().anyMatch(axis -> axis.y != 0)
                    ? End.ASCENDING : End.NORMAL;
        }
        return previous == null ? inferredEnd(curve, first) : previous.get(first);
    }

    static CurveEnds inferredEnds(BezierConnection curve) {
        return new CurveEnds(inferredEnd(curve, true), inferredEnd(curve, false));
    }

    static End inferredEnd(BezierConnection curve, boolean first) {
        return meetsAscendingBlock(curve, first) ? End.ASCENDING : End.NORMAL;
    }

    static List<Frame> curveFrames(BezierConnection curve) {
        return curveFrames(curve, inferredEnds(curve));
    }

    static List<Frame> curveFrames(BezierConnection curve, CurveEnds ends) {
        int count = curve.getSegmentCount();
        List<Frame> frames = new ArrayList<>(count + 1);
        for (BezierConnection.Segment segment : curve) {
            Vec3 side = segment.normal;
            Vec3 up = segment.derivative.cross(side).normalize();
            Vec3 base = segment.position.subtract(up.scale(3.0 / 16));
            if ((segment.index == 0 || segment.index == count)
                    && ends.get(segment.index == 0) == End.ASCENDING) {
                base = segment.position.subtract(0, 3.0 / 16, 0);
                up = new Vec3(0, 1, 0);
            }
            frames.add(new Frame(point(base), point(side), point(up)));
        }
        return frames;
    }

    static boolean meetsAscendingBlock(BezierConnection curve, boolean first) {
        Vec3 axis = curve.axes.get(first).normalize();
        if (Math.abs(Math.abs(axis.y) - Math.sqrt(0.5)) > 1e-6) {
            return false;
        }
        Vec3 edge = Vec3.atCenterOf(curve.bePositions.get(first)).add(axis.scale(Math.sqrt(0.5)));
        return edge.closerThan(curve.starts.get(first), 1e-5);
    }
}
