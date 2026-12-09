package willow.train.hexie.track.graph;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.track.engine.ArcLengthTable;
import willow.train.hexie.track.engine.Direction;

/** Exposes a native edge's measured centreline and zero-cant frame to the track route solver. */
public record GraphTrackGeometry(ArcLengthTable table) implements TrackGeometry.ArcTable {
    private static final Point3 FORWARD = new Point3(0, 0, 1);
    private static final Point3 UP = new Point3(0, 1, 0);

    @Override public double length() { return table.lengthM(); }
    @Override public int sampleCount() { return table.sampleCount(); }
    @Override public int linearSpanCount() { return sampleCount() - 1; }
    @Override public double linearSpanEnd(int index) {
        return table.stationDistance(Objects.checkIndex(index, linearSpanCount()) + 1) / length();
    }

    public static List<Point3> centreline(TrackGeometry geometry) {
        return TrackArcLength.ArcMap.knots(geometry).stream()
                .map(TrackArcLength.ArcMap.Knot::position)
                .map(p -> new Point3(p.x(), p.y(), p.z()))
                .toList();
    }

    @Override
    public Sample sample(double parameter) {
        if (!(parameter >= 0 && parameter <= 1)) throw new IllegalArgumentException("Parameter outside [0, 1]");
        return sampleMetres(parameter * length(), false);
    }

    @Override
    public Sample sampleMetres(double metres, boolean reversed) {
        ArcLengthTable.SampleFrame frame = table.sampleFrame(metres, reversed ? Direction.BACKWARD : Direction.FORWARD);
        return new Sample(
                vector(frame.position()),
                vector(frame.tangent()),
                vector(frame.normal()),
                0);
    }

    private static Vector vector(Point3 point) {
        return new Vector(point.x(), point.y(), point.z());
    }
}
