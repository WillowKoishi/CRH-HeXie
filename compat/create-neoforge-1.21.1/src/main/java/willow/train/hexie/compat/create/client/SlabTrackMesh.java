package willow.train.hexie.compat.create.client;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.compat.create.client.BallastMesh.Frame;
import willow.train.hexie.compat.create.client.BallastMesh.Point;
import willow.train.hexie.compat.create.client.BallastMesh.Quad;
import willow.train.hexie.compat.create.client.BallastMesh.Vertex;

/** Generates ballastless concrete slab segments with recessed expansion joints. */
final class SlabTrackMesh {
    static final double WIDTH = 3;
    static final double LENGTH = 7;
    static final double HEIGHT = (4.4184 + 1) / 16;
    private static final double BASE_DEPTH = 0.5;
    private static final double SIDE_UV_SPAN = (HEIGHT + BASE_DEPTH) / WIDTH;
    private static final double JOINT_EDGE = 1.0 / 32;
    private static final double JOINT_DEPTH = 1.0 / 64;
    private static final double CROSS_FALL = 1.0 / 512;
    private static final double FOOT_CENTER = 13.0 / 16;
    private static final double EPSILON = 1e-9;
    // A retained span is shorter than one slab. It can cross the two recess edges and
    // one texture seam, so the whole mesh has at most 6 * 4 * (retained - 1) + 4 quads.
    private static final int PARTS_PER_SPAN = 4;

    private SlabTrackMesh() {}

    private record Rim(Point leftBottom, Point centerBottom, Point rightBottom,
                       Point leftTop, Point centerTop, Point rightTop) {}

    private static Rim rim(Frame a, Frame b, double t, double phase, double height) {
        double edge = Math.min(phase, LENGTH - phase);
        double recess = JOINT_DEPTH * Math.max(0, 1 - edge / JOINT_EDGE);
        Point origin = a.center().lerp(b.center(), t);
        Point up = a.up().lerp(b.up(), t).unit();
        Point bottom = origin.sub(up.mul(BASE_DEPTH));
        Point centerTop = origin.add(up.mul(height + FOOT_CENTER * CROSS_FALL - recess));
        Point offset = a.side().lerp(b.side(), t).unit().mul(WIDTH / 2);
        Point edgeTop = centerTop.sub(up.mul(WIDTH / 2 * CROSS_FALL));
        return new Rim(bottom.sub(offset), bottom.add(up.mul(WIDTH / 2 * CROSS_FALL)), bottom.add(offset),
                edgeTop.sub(offset), centerTop, edgeTop.add(offset));
    }

    static double phase(double distance) {
        double value = distance - Math.floor(distance / LENGTH) * LENGTH;
        return value < EPSILON || value > LENGTH - EPSILON ? 0 : value;
    }

    static List<Quad> build(List<Frame> frames, TrackBedSampling.Sample sample, double startDistance,
                            double startHeight, double endHeight) {
        int[] retained = sample.indices();
        if (retained.length < 2 || !Double.isFinite(startDistance)) {
            return List.of();
        }
        List<Quad> mesh = new ArrayList<>(6 * (retained.length - 1) + 4);
        for (int i = 1; i < retained.length; i++) {
            int first = retained[i - 1];
            int last = retained[i];
            Frame a = frames.get(first);
            Frame b = frames.get(last);
            double distance = startDistance + sample.stations()[first];
            double length = sample.stations()[last] - sample.stations()[first];
            if (!(length >= 0 && length < LENGTH)) {
                return List.of();
            }
            if (length <= EPSILON) continue;
            double h0 = first == 0 ? startHeight : HEIGHT;
            double h1 = last == frames.size() - 1 ? endHeight : HEIGHT;
            double along = 0;
            double from = phase(distance);
            Rim r = rim(a, b, 0, from, h0);
            for (int part = 0; part < PARTS_PER_SPAN && along < length - EPSILON; part++) {
                double boundary = from < JOINT_EDGE - EPSILON ? JOINT_EDGE
                        : from < LENGTH - JOINT_EDGE - EPSILON ? LENGTH - JOINT_EDGE : LENGTH;
                double next = Math.min(length, along + (boundary - from));
                if (!(next > along)) {
                    return List.of();
                }
                double to = next == length ? from + (next - along) : boundary;
                double t1 = next / length;
                Rim s = rim(a, b, t1, to, h0 + (h1 - h0) * t1);
                double v0 = from / LENGTH;
                double v1 = to / LENGTH;
                face(mesh, vertex(r.leftTop, 0, v0), vertex(s.leftTop, 0, v1),
                        vertex(s.centerTop, 0.5, v1), vertex(r.centerTop, 0.5, v0));
                face(mesh, vertex(r.centerTop, 0.5, v0), vertex(s.centerTop, 0.5, v1),
                        vertex(s.rightTop, 1, v1), vertex(r.rightTop, 1, v0));
                face(mesh, vertex(r.rightBottom, 1, v0), vertex(r.rightBottom, 1, v1),
                        vertex(s.centerBottom, 0.5, v1), vertex(r.centerBottom, 0.5, v0));
                face(mesh, vertex(r.centerBottom, 0.5, v0), vertex(s.centerBottom, 0.5, v1),
                        vertex(s.leftBottom, 0, v1), vertex(r.leftBottom, 0, v0));
                face(mesh, vertex(r.leftBottom, SIDE_UV_SPAN, v0), vertex(s.leftBottom, SIDE_UV_SPAN, v1),
                        vertex(s.leftTop, 0, v1), vertex(r.leftTop, 0, v0));
                face(mesh, vertex(r.rightTop, 1, v0), vertex(s.rightTop, 1, v1),
                        vertex(s.rightBottom, 1 - SIDE_UV_SPAN, v1), vertex(r.rightBottom, 1 - SIDE_UV_SPAN, v0));
                if (i == 1 && along == 0) {
                    cap(mesh, r, true);
                }
                if (i == retained.length - 1 && next >= length - EPSILON) {
                    cap(mesh, s, false);
                }
                along = next;
                // Only the UV wraps at the seam. Adjacent pieces share the same cross-section.
                r = s;
                from = boundary == LENGTH ? 0 : boundary;
            }
            if (along < length - EPSILON) {
                return List.of();
            }
        }
        return mesh;
    }

    private static void cap(List<Quad> mesh, Rim rim, boolean start) {
        Vertex centerBottom = vertex(rim.centerBottom, 0.5, SIDE_UV_SPAN);
        Vertex centerTop = vertex(rim.centerTop, 0.5, 0);
        double first = start ? 0 : 1;
        double last = 1 - first;
        face(mesh, vertex(start ? rim.leftBottom : rim.rightBottom, first, SIDE_UV_SPAN),
                vertex(start ? rim.leftTop : rim.rightTop, first, 0), centerTop, centerBottom);
        face(mesh, centerBottom, centerTop, vertex(start ? rim.rightTop : rim.leftTop, last, 0),
                vertex(start ? rim.rightBottom : rim.leftBottom, last, SIDE_UV_SPAN));
    }

    private static Vertex vertex(Point point, double u, double v) {
        return new Vertex(point, u, v);
    }

    private static void face(List<Quad> mesh, Vertex a, Vertex b, Vertex c, Vertex d) {
        mesh.add(new Quad(a, b, c, d, b.p().sub(a.p()).cross(d.p().sub(a.p())).unit()));
    }
}
