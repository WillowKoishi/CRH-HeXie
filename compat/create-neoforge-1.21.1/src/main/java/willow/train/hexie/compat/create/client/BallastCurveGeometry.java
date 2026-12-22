package willow.train.hexie.compat.create.client;

import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlock;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.compat.create.client.BallastMesh.Frame;
import willow.train.hexie.compat.create.railx.RailxCompat;

import static willow.train.hexie.compat.create.client.BallastModels.point;

/** Samples curved track frames and sweeps ballast meshes meeting Create straight and ascending blocks. */
final class BallastCurveGeometry {
    private static final double BLOCK_DIAGONAL_SQUARED = 3.0;

    private BallastCurveGeometry() {}

    enum End {
        NORMAL,
        ASCENDING,
        FLEXIBLE
    }

    record CurveEnds(End first, End second) {
        End get(boolean firstEnd) {
            return firstEnd ? first : second;
        }
    }

    static End placedEnd(BlockState state) {
        if (RailxCompat.isFlexible(state)) {
            return End.FLEXIBLE;
        }
        return state.hasProperty(TrackBlock.SHAPE)
                && state.getValue(TrackBlock.SHAPE).getAxes().stream().anyMatch(axis -> axis.y != 0)
                ? End.ASCENDING : End.NORMAL;
    }

    // A curve starts on the edge of its own track block, including tilted and flexible ends.
    // Check before getBounds(): Create resolves the curve and allocates its step table there.
    static boolean validAnchor(BezierConnection curve, boolean first) {
        Vec3 start = curve.starts.get(first);
        Vec3 center = Vec3.atCenterOf(curve.bePositions.get(first));
        double axis = curve.axes.get(first).lengthSqr();
        double normal = curve.normals.get(first).lengthSqr();
        return start.distanceToSqr(center) <= BLOCK_DIAGONAL_SQUARED && axis > 0 && Double.isFinite(axis)
                && normal > 0 && Double.isFinite(normal);
    }

    static End inferredEnd(BezierConnection curve, boolean first) {
        Vec3 anchor = Vec3.atBottomCenterOf(curve.bePositions.get(first));
        Vec3 side = curve.normals.get(first).cross(curve.axes.get(first)).normalize();
        if (Math.abs(side.y) > 1e-6
                || curve.starts.get(first).closerThan(anchor.add(curve.axes.get(first).scale(0.5)), 1e-5)) {
            return End.FLEXIBLE;
        }
        return meetsAscendingBlock(curve, first) ? End.ASCENDING : End.NORMAL;
    }

    static List<Frame> curveFrames(BezierConnection curve, CurveEnds ends) {
        int count = curve.getSegmentCount();
        List<Frame> frames = new ArrayList<>(count + 1);
        for (BezierConnection.Segment segment : curve) {
            // RailX stores cant in the connection's endpoint normals. Create's iterator transports
            // them along the tangent and returns the lateral axis used to place both rails.
            Vec3 side = segment.normal;
            Vec3 up = segment.derivative.cross(side).normalize();
            Vec3 base = segment.position.subtract(up.scale(3.0 / 16));
            if (segment.index == 0 || segment.index == count) {
                boolean first = segment.index == 0;
                // Flexible straights rotate about y=1/8, while Create's curve segments are
                // elevated by 3/16. Meet the straight at its actual rotated edge.
                if (ends.get(first) == End.FLEXIBLE) {
                    base = base.add(up.x / 16.0, (up.y - 1.0) / 16.0, up.z / 16.0);
                } else if (ends.get(first) == End.ASCENDING) {
                    base = segment.position.subtract(0, 3.0 / 16, 0);
                    up = new Vec3(0, 1, 0);
                }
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
