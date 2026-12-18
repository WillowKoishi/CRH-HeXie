package willow.train.hexie.animation.graph;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BogeyPosition;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;

/**
 * Pure-Java Z4 live consist emitter turning Z2 {@link ConsistTopology} + {@link CarriageBlockSpace} +
 * Z3 {@link Solution} (current &amp; previous) into a full API-6 {@link RenderSubmission} via
 * {@link ActionGroupGraph#buildConsistFrame}.
 *
 * <p>Uses property-exact {@code blockstate:<ns>:<path>[k=v,...]} geometry keys for every carriage block
 * and authentic multi-part bogey/suspension/valve-gear geometry via {@link BogeyRenderEmitter} (ZERO placeholders).
 */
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
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(currentPlacement, "currentPlacement");

        Map<UUID, CarriageAnimationState> states = new LinkedHashMap<>();

        for (UUID carId : topology.orderedCarriages()) {
            CarriageDefinition def = topology.definitions().get(carId);
            if (def == null) continue;
            CarriageBlockSpace space = spacesByCarriage == null ? null : spacesByCarriage.get(carId);
            BodyPose bodyPose = currentPlacement.bodyPoses().get(carId);
            RenderPose bodyRenderPose = bodyPose != null ? ActionGroupGraph.toRenderPose(bodyPose) : RenderPose.IDENTITY;

            List<ModelPartRef> bodyParts = new ArrayList<>();
            long structRev = space != null ? Math.max(1L, space.revision()) : 1L;
            if (space != null) {
                for (Map.Entry<Cell, BlockStateData> cellEntry : space.cells().entrySet()) {
                    BlockStateData b = cellEntry.getValue();
                    if (b.isAir()) continue;
                    Cell c = cellEntry.getKey();
                    bodyParts.add(new ModelPartRef(
                            blockStateGeometryId(b),
                            "solid",
                            RenderPose.translated(c.x(), c.y(), c.z()),
                            InstanceParams.DEFAULT));
                }
            }

            Map<UUID, CarriageAnimationState.BogeyVisualState> bogeyVisuals = new LinkedHashMap<>();
            for (BogeyDefinition bd : def.bogeys()) {
                double wheelAngle = wheelAnglesDegByBogey == null
                        ? 0.0 : wheelAnglesDegByBogey.getOrDefault(bd.id(), 0.0);
                BogeyPosition bPos = currentPlacement.bogeyPositions().get(bd.id());
                Mat4 bodyInBogey = Mat4.IDENTITY;
                if (bPos != null && bodyPose != null) {
                    RenderPose bogeyRenderPose = ActionGroupGraph.toRenderPose(bPos);
                    RenderPose evalBogeyPose = bogeyRenderPose;
                    RenderPose evalBodyPose = bodyRenderPose;
                    if (previousPlacement != null) {
                        BodyPose prevBodyPose = previousPlacement.bodyPoses().get(carId);
                        BogeyPosition prevBogeyPos = previousPlacement.bogeyPositions().get(bd.id());
                        if (prevBodyPose != null && prevBogeyPos != null) {
                            evalBogeyPose = ActionGroupGraph.interpolateRigid(
                                    ActionGroupGraph.toRenderPose(prevBogeyPos), bogeyRenderPose, partialTick);
                            evalBodyPose = ActionGroupGraph.interpolateRigid(
                                    ActionGroupGraph.toRenderPose(prevBodyPose), bodyRenderPose, partialTick);
                        }
                    }
                    bodyInBogey = willow.train.hexie.animation.bogey.BogeyLinkMath.relativeBodyInBogey(
                            evalBogeyPose.translation(), evalBogeyPose.rotation(),
                            evalBodyPose.translation(), evalBodyPose.rotation());
                }
                List<ModelPartRef> bParts = BogeyRenderEmitter.emitParts(
                        bd.modelId(),
                        wheelAngle,
                        bd.reversed(),
                        bodyInBogey,
                        true,
                        topology.speedMps(),
                        28.0,
                        null,
                        false);
                long bRev = Math.max(1L, Double.doubleToLongBits(wheelAngle) ^ Long.rotateLeft(bd.id().getLeastSignificantBits(), 13));
                // Suspension parts are already evaluated by BogeyRenderEmitter above -> pass "" to avoid duplication
                bogeyVisuals.put(bd.id(), new CarriageAnimationState.BogeyVisualState(
                        bRev, wheelAngle, bd.reversed(), 0.0, "", bParts, InstanceParams.DEFAULT));
            }

            states.put(carId, new CarriageAnimationState(
                    structRev,
                    bodyParts,
                    InstanceParams.DEFAULT,
                    bogeyVisuals,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of()));
        }

        RenderSubmission base = ActionGroupGraph.buildConsistFrame(
                frameId, partialTick, topology, currentPlacement, previousPlacement, states, removedGroupIds);
        return new RenderSubmission(
                RenderSubmission.SOURCE_CONSIST,
                base.frameId(),
                base.partialTick(),
                base.groups(),
                base.deformedMeshes(),
                base.lights(),
                base.dynamicTextures(),
                base.vectorTextSurfaces(),
                base.viewport3DRequests(),
                base.gizmoOverlays(),
                base.openings(),
                base.removedGroupIds(),
                base.proceduralMeshes());
    }
}
