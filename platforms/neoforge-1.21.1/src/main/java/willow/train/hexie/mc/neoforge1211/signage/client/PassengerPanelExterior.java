package willow.train.hexie.mc.neoforge1211.signage.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayColumn;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelModels.Face;

import static willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelModels.EPS;
import static willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelQuads.normal;
import static willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelQuads.vertices;

/** Detects the painted exterior plane of a carriage panel model for recessed display apertures. */
final class PassengerPanelExterior {
    record Plane(Vec3 center, Vec3 right, Vec3 up, Vec3 normal, boolean layered) {
        Plane(Vec3 center, Vec3 right, Vec3 up, Vec3 normal) {
            this(center, right, up, normal, false);
        }
    }

    private PassengerPanelExterior() {}

    static Plane exterior(List<Face> faces, BlockState state) {
        if (faces.isEmpty() || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) return null;
        Vec3 outward = Vec3.atLowerCornerOf(state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite().getNormal());
        return exterior(faces, outward, PanelDisplayColumn.get(state).offset());
    }

    static Plane exterior(List<Face> faces, Vec3 outward) {
        return exterior(faces, outward, 0);
    }

    static Plane exterior(List<Face> faces, Vec3 outward, int column) {
        Vec3 right = new Vec3(outward.z, 0, -outward.x);
        double left = Double.POSITIVE_INFINITY, rightmost = Double.NEGATIVE_INFINITY, top = Double.NEGATIVE_INFINITY;
        for (Face face : faces) {
            for (var vertex : vertices(face.quad())) {
                top = Math.max(top, vertex.position().y);
                double h = vertex.position().dot(right);
                left = Math.min(left, h);
                rightmost = Math.max(rightmost, h);
            }
        }
        double y = top - 0.25d;
        double horizontal = new Vec3(0.5, 0, 0.5).dot(right) + column;
        Plane selected = null;
        double depth = Double.NEGATIVE_INFINITY;
        for (Face face : faces) {
            var verts = vertices(face.quad());
            Vec3 n = normal(verts);
            if (n.dot(outward) < 0.9) continue;
            double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
            for (var v : verts) {
                low = Math.min(low, v.position().y);
                high = Math.max(high, v.position().y);
            }
            if (y < low - EPS || y > high + EPS) continue;
            double constant = n.dot(verts.getFirst().position());
            if (!coversPair(faces, n, constant, right, horizontal, y)) continue;
            Vec3 center = right.scale(horizontal).add(0, y, 0);
            double candidate = (constant - n.dot(center)) / n.dot(outward);
            if (candidate <= depth) continue;
            depth = candidate;
            selected = new Plane(center.add(outward.scale(candidate)), right, n.cross(right).normalize(), n);
        }
        if (selected != null) return selected;
        for (Face face : faces) {
            var verts = vertices(face.quad());
            Vec3 n = normal(verts);
            if (n.dot(outward) < 0.9) continue;
            double constant = n.dot(verts.getFirst().position());
            Vec3 up = n.cross(right).normalize();
            boolean supported = true;
            for (double row : new double[]{y - up.y * 2.75 / 32d, y, y + up.y * 2.75 / 32d}) {
                var jambs = rowIntervals(faces, n, constant, right, row);
                var surface = rowIntervals(faces, n, Double.NaN, right, row);
                if (!coversRange(jambs, left + EPS, left + EPS, EPS)
                        || !coversRange(jambs, rightmost - EPS, rightmost - EPS, EPS)
                        || !coversRange(surface, horizontal - 6.95 / 16d, horizontal + 6.95 / 16d, 1d / 64d)) {
                    supported = false;
                    break;
                }
            }
            if (!supported) continue;
            Vec3 center = right.scale(horizontal).add(0, y, 0);
            double candidate = (constant - n.dot(center)) / n.dot(outward);
            if (candidate <= depth) continue;
            depth = candidate;
            selected = new Plane(center.add(outward.scale(candidate)), right, up, n, true);
        }
        return selected;
    }

    private static boolean coversPair(List<Face> faces, Vec3 normal, double constant,
                                      Vec3 right, double horizontal, double y) {
        double halfHeight = normal.cross(right).normalize().y * 2.75 / 32d;
        for (double row : new double[]{y - halfHeight, y, y + halfHeight}) {
            if (!coversRange(rowIntervals(faces, normal, constant, right, row),
                    horizontal - 6.95 / 16d, horizontal + 6.95 / 16d, EPS)) {
                return false;
            }
        }
        return true;
    }

    private static List<double[]> rowIntervals(List<Face> faces, Vec3 normal, double constant, Vec3 right, double y) {
        List<double[]> intervals = new ArrayList<>();
        for (Face face : faces) {
            var verts = vertices(face.quad());
            if (normal(verts).dot(normal) < 0.9999) continue;
            if (!Double.isNaN(constant)
                    && verts.stream().anyMatch(v -> Math.abs(normal.dot(v.position()) - constant) > EPS)) {
                continue;
            }
            double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
            Vec3 previous = verts.getLast().position();
            for (var v : verts) {
                Vec3 current = v.position();
                if (Math.abs(current.y - y) < EPS) {
                    double at = current.dot(right);
                    low = Math.min(low, at); high = Math.max(high, at);
                }
                if ((current.y < y && previous.y > y) || (current.y > y && previous.y < y)) {
                    double amount = (y - previous.y) / (current.y - previous.y);
                    double at = previous.lerp(current, amount).dot(right);
                    low = Math.min(low, at); high = Math.max(high, at);
                }
                previous = current;
            }
            if (high >= low) intervals.add(new double[]{low, high});
        }
        intervals.sort(Comparator.comparingDouble(i -> i[0]));
        return intervals;
    }

    private static boolean coversRange(List<double[]> intervals, double from, double target, double tolerance) {
        double covered = from;
        for (double[] interval : intervals) {
            if (interval[1] < from - tolerance) continue;
            if (interval[0] > covered + tolerance) break;
            covered = Math.max(covered, interval[1]);
            if (covered >= target - tolerance) return true;
        }
        return false;
    }

    static boolean onExterior(BakedQuad quad, Plane plane) {
        var verts = vertices(quad);
        if (normal(verts).dot(plane.normal) < 0.9999) return false;
        for (var v : verts) {
            if (Math.abs(v.position().subtract(plane.center).dot(plane.normal)) > EPS) return false;
        }
        return true;
    }
}
