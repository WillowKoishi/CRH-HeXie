package willow.train.hexie.base.picking;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import willow.train.hexie.base.spatial.SpatialPicker;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Z0 single unified ray-picking entry point across all static and dynamic interactive targets.
 * Resolves occlusion fairly across BVH-indexed {@link SpatialPicker} hosts and registered {@link PickableTarget}s:
 * an occluding hit at the exact same distance wins over a non-occluding control behind it (matching SpatialPicker).
 */
public final class RayPickService {
    private final SpatialPicker spatialPicker = new SpatialPicker();
    private final List<PickableTarget> targets = new CopyOnWriteArrayList<>();

    public SpatialPicker spatialPicker() {
        return spatialPicker;
    }

    public void registerTarget(PickableTarget target) {
        targets.add(Objects.requireNonNull(target, "target"));
    }

    public void unregisterTarget(PickableTarget target) {
        targets.remove(target);
    }

    public Optional<PickableTarget.Hit> pick(Vec eye, Vec direction, double reach) {
        return pick(eye, direction, reach, PickableTarget.Query.allCategoriesMask());
    }

    public Optional<PickableTarget.Hit> pick(Vec eye, Vec direction, double reach, int categoryMask) {
        return pick(eye, direction, reach, categoryMask, "");
    }

    public Optional<PickableTarget.Hit> pick(Vec eye, Vec direction, double reach, int categoryMask, String dimensionId) {
        Objects.requireNonNull(eye, "eye");
        Objects.requireNonNull(direction, "direction");
        double len = direction.length();
        if (!(len > 0) || !Double.isFinite(len) || !(reach >= 0) || !Double.isFinite(reach)) {
            throw new IllegalArgumentException("Invalid ray");
        }
        Vec unit = direction.scale(1.0 / len);
        PickableTarget.Query query = new PickableTarget.Query(eye, unit, reach, categoryMask, dimensionId);

        double limit = reach;
        boolean occluded = false;
        PickableTarget.Hit best = null;

        // 1. Check BVH-indexed spatial hosts (controls + occluders) when CONTROL_SURFACE is requested.
        if (query.includes(PickableTarget.Category.CONTROL_SURFACE)) {
            SpatialPicker.Result bvh = spatialPicker.pick(eye, unit, limit);
            if (bvh.hit().isPresent()) {
                SpatialPicker.Hit h = bvh.hit().get();
                limit = h.worldT();
                Vec point = eye.add(unit.scale(limit));
                best = new PickableTarget.Hit(
                        PickableTarget.Category.CONTROL_SURFACE,
                        h.targetId(),
                        h.controlId().toString(),
                        limit,
                        point,
                        false,
                        bvh);
            }
        }

        // 2. Test all registered domain PickableTargets, tightening maxDistance on closer hits.
        for (PickableTarget target : targets) {
            if (!query.includes(target.category())) continue;
            Optional<PickableTarget.Hit> candidateOpt = target.raycast(query, limit);
            if (candidateOpt.isEmpty()) continue;
            PickableTarget.Hit candidate = candidateOpt.get();
            double d = candidate.distance();
            if (!Double.isFinite(d) || d < 0 || d > limit) continue;
            if (d == limit && occluded && !candidate.occludes()) continue;
            if (d < limit || (d == limit && candidate.occludes())) {
                limit = d;
                occluded = candidate.occludes();
                best = candidate.occludes() ? null : candidate;
            }
        }
        return Optional.ofNullable(best);
    }
}
