package willow.train.hexie.animation.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.bogey.QjRunningGearKinematics;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;

/** Emit carriage blocks and running gear directly from the placement and wheel angles. */
public final class CarriageRenderEmitter {
    private CarriageRenderEmitter() {}

    /** Canonical property-preserving blockstate geometry key understood by platform mesh compilers. */
    public static String blockStateGeometryId(BlockStateData state) {
        return state == null || state.isAir() ? ""
                : blockStateGeometryId(state.blockId().toString(), state.properties());
    }

    /** Used by model preloading as well as live rendering. Property order must be stable. */
    public static String blockStateGeometryId(String id, Map<String, String> properties) {
        if (properties.isEmpty()) return "block:" + id;
        var sorted = properties instanceof SortedMap<String, String> map && map.comparator() == null
                ? map : new TreeMap<>(properties);
        var key = new StringBuilder("blockstate:").append(id).append('[');
        for (var entry : sorted.entrySet()) {
            key.append(entry.getKey()).append('=').append(entry.getValue()).append(',');
        }
        key.setCharAt(key.length() - 1, ']');
        return key.toString();
    }

    public static RenderSubmission emitConsist(
            long frameId,
            float partialTick,
            ConsistTopology topology,
            Solution currentPlacement,
            Solution previousPlacement,
            Map<UUID, CarriageBlockSpace> spacesByCarriage,
            Map<UUID, Double> wheelAnglesDegByBogey,
            List<Long> removedGroupIds) {
        var visuals = new Live(spacesByCarriage, wheelAnglesDegByBogey, topology);
        return ActionGroupGraph.build(RenderSubmission.SOURCE_CONSIST, frameId, partialTick, topology,
                currentPlacement, previousPlacement, removedGroupIds, visuals);
    }

    private record Live(Map<UUID, CarriageBlockSpace> spaces, Map<UUID, Double> angles,
                        ConsistTopology topology) implements ActionGroupGraph.Visuals {
        @Override
        public CarriageAnimationState carriage(UUID id) {
            CarriageBlockSpace space = spaces == null ? null : spaces.get(id);
            if (space == null) return CarriageAnimationState.EMPTY;
            var cells = space.cells();
            var parts = new ArrayList<ModelPartRef>(cells.size());
            for (var entry : cells.entrySet()) {
                if (entry.getValue().isAir()) continue;
                Cell c = entry.getKey();
                parts.add(new ModelPartRef(blockStateGeometryId(entry.getValue()), "solid",
                        RenderPose.translated(c.x(), c.y(), c.z()), InstanceParams.DEFAULT));
            }
            return CarriageAnimationState.body(Math.max(1L, space.revision()), parts);
        }

        @Override
        public ActionGroupFrame bogey(CarriageAnimationState state, ActionGroupGraph.Bogey motion) {
            var def = motion.definition();
            double angle = angles == null ? 0 : angles.getOrDefault(def.id(), 0.0);
            double speed = BogeyRenderEmitter.signedSpeedBpt(topology.speedMps(), motion.carReversed());
            var parts = BogeyRenderEmitter.emitParts(def.modelId(), angle, def.reversed(), motion.bodyInBogey(),
                    true, speed, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
            long revision = Double.doubleToLongBits(angle) ^ Long.rotateLeft(def.id().getLeastSignificantBits(), 13);
            return motion.group(Math.max(1L, revision), parts, InstanceParams.DEFAULT);
        }
    }
}
