package willow.train.hexie.animation.emitter;

import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.contactPointForCoupler;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.outwardVector;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.rotatedBlockPoint;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import willow.train.hexie.animation.coupler.BellowsDeformation;
import willow.train.hexie.animation.coupler.CouplerRenderEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.CarriageEmitContext;
import willow.train.hexie.animation.emitter.DynamicCellIndex.DynamicCellEntry;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.render.RenderPose;

/** Resolves adjacent car ends in the same interpolated frame, including workbench and catalog hooks. */
final class CarriagePartners {
    private static final double MAX_CARRIAGE_DISTANCE = 42.0;
    private static final double MAX_HOOK_DISTANCE_SQ = 10.0 * 10.0;

    record CoupledPartner(UUID partnerCarId, String partnerPath, String partnerVariant,
                          BellowsDeformation.PartnerMount partnerBlockLocalMount, Vec partnerContactInMyBody) {}

    private record Match(TrainComposition composition, DynamicCellEntry local, int position,
                         RenderPose own, RenderPose previous, RenderPose next,
                         Map<Cell, BlockStateData> partnerCells, CoupledPartner result) {}

    private final Map<Long, Match> cache = new HashMap<>();
    private final BiFunction<UUID, Map<Cell, BlockStateData>, DynamicCellIndex> index;

    CarriagePartners(BiFunction<UUID, Map<Cell, BlockStateData>, DynamicCellIndex> index) {
        this.index = index;
    }

    void clear() { cache.clear(); }

    void remove(long group) { cache.remove(group); }

    private CoupledPartner miss(long group) {
        remove(group);
        return null;
    }

    CoupledPartner resolve(long group, DynamicCellEntry local, CarriageEmitContext context) {
        var composition = context.composition();
        var poses = context.interpolatedAllPoses();
        UUID carId = context.carriageId();
        var own = poses.get(carId);
        if (composition == null || composition.size() < 2 || own == null) return miss(group);

        List<UUID> cars = composition.orderedCarriages();
        Match cached = cache.get(group);
        boolean same = cached != null && cached.composition == composition && cached.local == local;
        int position = same ? cached.position : cars.indexOf(carId);
        if (position < 0) return miss(group);
        RenderPose previous = position == 0 ? null : poses.get(cars.get(position - 1));
        RenderPose next = position + 1 == cars.size() ? null : poses.get(cars.get(position + 1));

        // The other neighbour may have moved or just entered view, changing the preferred end.
        boolean stable = same && own.equals(cached.own)
                && Objects.equals(previous, cached.previous) && Objects.equals(next, cached.next);
        UUID partner = stable ? cached.result.partnerCarId() : neighbour(cars, position, local, own, previous, next);
        if (partner == null) return miss(group);
        var cells = context.partnerCellsLookup().apply(partner);
        if (cells == null || cells.isEmpty()) return miss(group);
        if (stable && cached.partnerCells == cells) return cached.result;

        var other = poses.get(partner);
        var candidates = index.apply(partner, cells).couplerAndEndFaceCells();
        var end = closestEnd(local, own, other, candidates);
        if (end == null) return miss(group);
        var result = connect(partner, local, own, end, other);
        cache.put(group, new Match(composition, local, position, own, previous, next, cells, result));
        return result;
    }

    private static UUID neighbour(List<UUID> cars, int position, DynamicCellEntry local, RenderPose own,
                                  RenderPose previous, RenderPose next) {
        Vec outward = own.rotation().normalize().rotate(outwardVector(local.facing()));
        Vec anchor = own.transformPoint(local.anchor());
        double before = alignment(anchor, outward, previous);
        double after = alignment(anchor, outward, next);
        if (after > 0.25 && after > before) return cars.get(position + 1);
        return before > 0.25 ? cars.get(position - 1) : null;
    }

    private static double alignment(Vec anchor, Vec outward, RenderPose neighbour) {
        if (neighbour == null) return -1;
        Vec delta = neighbour.translation().subtract(anchor);
        double length = delta.length();
        if (length < 1e-4 || length > MAX_CARRIAGE_DISTANCE) return -1;
        return delta.scale(1.0 / length).dot(outward);
    }

    private static DynamicCellEntry closestEnd(DynamicCellEntry local, RenderPose own, RenderPose other,
                                               List<DynamicCellEntry> candidates) {
        if (candidates.isEmpty()) return null;
        Vec outward = own.rotation().normalize().rotate(outwardVector(local.facing()));
        Vec anchor = own.transformPoint(local.anchor());
        var rotation = other.rotation().normalize();
        double best = MAX_HOOK_DISTANCE_SQ;
        DynamicCellEntry result = null;
        for (int i = 0; i < candidates.size(); i++) {
            var candidate = candidates.get(i);
            if (rotation.rotate(outwardVector(candidate.facing())).dot(outward) > -0.25) continue;
            double distance = other.transformPoint(candidate.anchor()).subtract(anchor).lengthSquared();
            if (distance < best) {
                best = distance;
                result = candidate;
            }
        }
        return result;
    }

    private static CoupledPartner connect(UUID partner, DynamicCellEntry local, RenderPose own,
                                          DynamicCellEntry end, RenderPose other) {
        var mount = BellowsDeformation.PartnerMount.between(
                own, local.cell(), local.facing(), other, end.cell(), end.facing());
        Vec start = own.transformPoint(pivot(local));
        Vec chord = other.transformPoint(pivot(end)).subtract(start);
        var rotation = own.rotation().normalize();
        Vec world;
        if (chord.dot(rotation.rotate(outwardVector(local.facing()))) > 1e-4) {
            double from = length(local), total = from + length(end);
            world = start.add(chord.scale(total > 1e-6 ? from / total : 0.5));
        } else {
            world = other.transformPoint(contact(end));
        }
        Vec point = rotation.conjugate().rotate(world.subtract(own.translation()));
        String variant = end.state().properties().getOrDefault("variant", "original");
        return new CoupledPartner(partner, end.path(), variant, mount, point);
    }

    private static Vec pivot(DynamicCellEntry end) {
        if (end.wbCoupler() != null) return end.wbCoupler().pivotInCarBody();
        Vec point = end.arm() != null ? end.arm().pivot() : CouplerRenderEmitter.armPivotForBlock(end.path());
        return rotatedBlockPoint(end.cell(), end.facing(), point);
    }

    private static Vec contact(DynamicCellEntry end) {
        if (end.wbCoupler() != null) return end.wbCoupler().contactInCarBody();
        Vec point = end.arm() != null ? end.arm().contact() : contactPointForCoupler(end.path());
        return rotatedBlockPoint(end.cell(), end.facing(), point);
    }

    private static double length(DynamicCellEntry end) {
        if (end.wbCoupler() != null) return end.wbCoupler().length();
        if (end.arm() != null) return end.arm().length();
        return CouplerRenderEmitter.armPivotForBlock(end.path()).subtract(contactPointForCoupler(end.path())).length();
    }
}
