package willow.train.hexie.mc.neoforge1211.signage.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelExterior.Plane;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelModels.Opening;

/** Polygon clipping & local-frame transform for electronic passenger display shell cutouts. */
final class PassengerPanelQuads {
    private static final double EPS = PassengerPanelModels.EPS;

    private PassengerPanelQuads() {}

    static Vec3 normal(List<Vertex> vertices) {
        for (int i = 1; i + 1 < vertices.size(); i++) {
            Vec3 n = vertices.get(i).position().subtract(vertices.getFirst().position())
                    .cross(vertices.get(i + 1).position().subtract(vertices.getFirst().position()));
            if (n.lengthSqr() > 1e-18) return n.normalize();
        }
        return Vec3.ZERO;
    }

    static List<Vertex> vertices(BakedQuad quad) {
        List<Vertex> result = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) result.add(Vertex.read(quad.getVertices(), i));
        return result;
    }

    static List<BakedQuad> cut(BakedQuad quad, Plane plane, List<Opening> openings) {
        return cut(quad, plane, openings, false);
    }

    static List<BakedQuad> cut(BakedQuad quad, Plane plane, List<Opening> openings, boolean layered) {
        List<Vertex> vertices = vertices(quad);
        if (layered && vertices.stream().allMatch(v ->
                v.position().subtract(plane.center()).dot(plane.normal()) <= -0.65 / 16d + EPS)) {
            return List.of(quad);
        }
        if (openings.stream().noneMatch(opening -> overlaps(vertices, plane, opening))) {
            return List.of(quad);
        }
        List<List<Vertex>> polygons = new ArrayList<>();
        polygons.add(List.of(vertices.get(0), vertices.get(1), vertices.get(2)));
        polygons.add(List.of(vertices.get(0), vertices.get(2), vertices.get(3)));
        for (Opening opening : openings) {
            List<List<Vertex>> remaining = new ArrayList<>();
            for (List<Vertex> polygon : polygons) {
                if (!overlaps(polygon, plane, opening)) {
                    remaining.add(polygon);
                    continue;
                }
                List<Vertex> inside = polygon;
                Vec3[] axes = {plane.right(), plane.right(), plane.up(), plane.up(), plane.normal()};
                double[] limits = {-opening.width() / 2d, opening.width() / 2d,
                        -opening.height() / 2d, opening.height() / 2d, -0.65 / 16d};
                for (int i = 0; i < (layered ? 5 : 4) && !inside.isEmpty(); i++) {
                    boolean above = i % 2 == 0;
                    List<Vertex> outside = clip(inside, opening.center(), axes[i], limits[i], !above);
                    if (outside.size() >= 3) remaining.add(outside);
                    inside = clip(inside, opening.center(), axes[i], limits[i], above);
                }
            }
            polygons = remaining;
        }
        List<BakedQuad> result = new ArrayList<>();
        for (List<Vertex> polygon : polygons) {
            for (int i = 1; i + 1 < polygon.size(); i++) {
                Vertex a = polygon.get(0), b = polygon.get(i), c = polygon.get(i + 1);
                if (b.position().subtract(a.position()).cross(c.position().subtract(a.position())).lengthSqr() < 1e-18) {
                    continue;
                }
                int[] packed = new int[32];
                a.write(packed, 0);
                b.write(packed, 1);
                c.write(packed, 2);
                c.write(packed, 3);
                result.add(new BakedQuad(packed, quad.getTintIndex(), quad.getDirection(), quad.getSprite(),
                        quad.isShade(), quad.hasAmbientOcclusion()));
            }
        }
        return result;
    }

    private static boolean overlaps(List<Vertex> polygon, Plane plane, Opening opening) {
        double minX = Double.POSITIVE_INFINITY, minY = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX;
        for (Vertex vertex : polygon) {
            Vec3 delta = vertex.position().subtract(opening.center());
            double x = delta.dot(plane.right()), y = delta.dot(plane.up());
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
        }
        return minX < opening.width() / 2d - EPS && maxX > -opening.width() / 2d + EPS
                && minY < opening.height() / 2d - EPS && maxY > -opening.height() / 2d + EPS;
    }

    private static List<Vertex> clip(List<Vertex> input, Vec3 origin, Vec3 axis, double limit, boolean above) {
        if (input.isEmpty()) return input;
        List<Vertex> output = new ArrayList<>();
        Vertex previous = input.getLast();
        double previousValue = previous.position().subtract(origin).dot(axis) - limit;
        boolean previousInside = above ? previousValue >= 0 : previousValue <= 0;
        for (Vertex current : input) {
            double value = current.position().subtract(origin).dot(axis) - limit;
            boolean inside = above ? value >= 0 : value <= 0;
            if (inside != previousInside) {
                output.add(previous.lerp(current, previousValue / (previousValue - value)));
            }
            if (inside) output.add(current);
            previous = current;
            previousValue = value;
            previousInside = inside;
        }
        return output;
    }

    static BakedQuad transform(BakedQuad quad, Vec3 center, Plane plane) {
        int[] packed = quad.getVertices().clone();
        int stride = packed.length / 4;
        for (int i = 0; i < 4; i++) {
            int p = i * stride;
            Vec3 local = new Vec3(Float.intBitsToFloat(packed[p]),
                    Float.intBitsToFloat(packed[p + 1]), Float.intBitsToFloat(packed[p + 2]));
            Vec3 vertex = center.add(vector(local, plane));
            packed[p] = Float.floatToRawIntBits((float) vertex.x);
            packed[p + 1] = Float.floatToRawIntBits((float) vertex.y);
            packed[p + 2] = Float.floatToRawIntBits((float) vertex.z);
            int normal = packed[p + 7];
            Vec3 transformed = vector(new Vec3((byte) normal, (byte) (normal >>> 8), (byte) (normal >>> 16)), plane);
            packed[p + 7] = (normal & 0xFF000000)
                    | ((int) Math.round(transformed.x) & 255)
                    | (((int) Math.round(transformed.y) & 255) << 8)
                    | (((int) Math.round(transformed.z) & 255) << 16);
        }
        Vec3 direction = vector(Vec3.atLowerCornerOf(quad.getDirection().getNormal()), plane);
        return new BakedQuad(packed, quad.getTintIndex(), Direction.getNearest(direction.x, direction.y, direction.z),
                quad.getSprite(), quad.isShade(), quad.hasAmbientOcclusion());
    }

    private static Vec3 vector(Vec3 local, Plane plane) {
        return plane.right().scale(local.x).add(plane.up().scale(local.y)).add(plane.normal().scale(local.z));
    }

    static final class Vertex {
        final double[] a = new double[14];

        static Vertex read(int[] data, int vertex) {
            Vertex v = new Vertex();
            int p = vertex * (data.length / 4);
            for (int i = 0; i < 3; i++) v.a[i] = Float.intBitsToFloat(data[p + i]);
            v.a[3] = Float.intBitsToFloat(data[p + 4]);
            v.a[4] = Float.intBitsToFloat(data[p + 5]);
            for (int i = 0; i < 4; i++) v.a[5 + i] = (data[p + 3] >>> (8 * i)) & 255;
            for (int i = 0; i < 3; i++) v.a[9 + i] = (byte) (data[p + 7] >>> (8 * i));
            v.a[12] = data[p + 6] & 65535;
            v.a[13] = data[p + 6] >>> 16;
            return v;
        }

        Vec3 position() { return new Vec3(a[0], a[1], a[2]); }

        Vertex lerp(Vertex other, double amount) {
            Vertex v = new Vertex();
            for (int i = 0; i < a.length; i++) v.a[i] = a[i] + (other.a[i] - a[i]) * amount;
            return v;
        }

        void write(int[] data, int vertex) {
            int p = vertex * 8;
            for (int i = 0; i < 3; i++) data[p + i] = Float.floatToRawIntBits((float) a[i]);
            for (int i = 0; i < 4; i++) data[p + 3] |= ((int) Math.round(a[5 + i]) & 255) << (8 * i);
            data[p + 4] = Float.floatToRawIntBits((float) a[3]);
            data[p + 5] = Float.floatToRawIntBits((float) a[4]);
            data[p + 6] = ((int) Math.round(a[12]) & 65535) | (((int) Math.round(a[13]) & 65535) << 16);
            for (int i = 0; i < 3; i++) data[p + 7] |= ((int) Math.round(a[9 + i]) & 255) << (8 * i);
        }
    }
}
