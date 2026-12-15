package willow.train.hexie.base.spatial;

import java.util.function.ToDoubleFunction;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.model.AABB;

/** Near-first ray query over the existing bounds tree. Each exact hit shortens the remaining ray. */
public final class RayIndex<T> {
    private final AabbTree<T> tree = new AabbTree<>();

    public final class Entry {
        private AabbTree.Node<T> node;
        private Entry(AABB box, T value) { node = tree.insert(box, value); }
        public void move(AABB box, double margin) { node = tree.move(node, box, margin); }
        public void remove() { tree.remove(node); }
    }

    public Entry add(AABB box, T value) { return new Entry(box, value); }
    public AABB bounds() { return tree.bounds(); }

    public void query(SurfaceRay ray, double reach, java.util.function.Consumer<T> visitor) {
        tree.query(new PickGeometry.Ray(ray.origin(), ray.direction()), new SpatialPicker.Query(reach), visitor);
    }

    @FunctionalInterface
    public interface Intersection<T, H> {
        H hit(T part, double limit);
    }

    public <H> H nearest(SurfaceRay ray, double reach, Intersection<T, H> test, ToDoubleFunction<H> distance) {
        var query = new SpatialPicker.Query(reach);
        class Result { H best; }
        Result result = new Result();
        tree.query(new PickGeometry.Ray(ray.origin(), ray.direction()), query, value -> {
            H hit = test.hit(value, query.limit);
            if (hit == null) return;
            double t = distance.applyAsDouble(hit);
            if (t >= 0 && t <= query.limit && (result.best == null || t < query.limit)) {
                result.best = hit;
                query.limit = t;
            }
        });
        return result.best;
    }
}
