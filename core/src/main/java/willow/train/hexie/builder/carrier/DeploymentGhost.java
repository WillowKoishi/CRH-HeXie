package willow.train.hexie.builder.carrier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator;
import willow.train.hexie.animation.graph.ActionGroupGraph;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg.AttachmentEntry;
import willow.train.hexie.consist.sync.SyncClientCache;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackRoute;

/** A detached, stationary train with the same running gear and body attachments as a live consist. */
public final class DeploymentGhost {
    public static final String CHANNEL = "hexie:media_deploy_preview";
    private static final Point3 ZERO = new Point3(0, 0, 0);
    private record Bounds(double x0, double y0, double z0, double x1, double y1, double z1) {}
    private record Tint(long revision, List<ModelPartRef> original, List<ModelPartRef> parts) {}
    private final Map<Long, Tint> tints = new HashMap<>();
    private final ConsistVisualOrchestrator visuals;
    private final ConsistTopology top;
    private final List<Bounds> boxes;

    public DeploymentGhost(DeployAndPickupService.PreviewConsist train, SyncClientCache<Void> bodies,
                           ConsistVisualOrchestrator visuals) {
        this.visuals = visuals;
        top = train.topology();
        visuals.setComposition(new TrainComposition(top.trainId(), top.orderedCarriages(), top.reversed(),
                Collections.nCopies(top.carriageCount(), 1L)));
        boxes = new ArrayList<>();
        for (var space : train.spaces()) {
            UUID id = space.spaceId();
            bodies.seedPersistentBody(id, new CarriageBody<>(1, space.cells(), Optional.empty()));
            visuals.setAttachments(id, space.allAttachments().stream()
                    .map(a -> new AttachmentEntry(space.attachmentCells().get(a.attachmentId()), a)).toList());
            var def = top.definition(id);
            double x0 = Double.POSITIVE_INFINITY, y0 = x0, x1 = -x0, y1 = -y0;
            double z0 = -def.frontExtent(), z1 = def.rearExtent();
            for (var entry : space.cells().entrySet()) {
                if (entry.getValue().isAir()) continue;
                var cell = entry.getKey();
                x0 = Math.min(x0, cell.x()); x1 = Math.max(x1, cell.x() + 1.0);
                y0 = Math.min(y0, cell.y()); y1 = Math.max(y1, cell.y() + 1.0);
                z0 = Math.min(z0, cell.z()); z1 = Math.max(z1, cell.z() + 1.0);
            }
            boxes.add(Double.isFinite(x0) ? new Bounds(x0, y0, z0, x1, y1, z1)
                    : new Bounds(-1.6, 0, z0, 1.6, 3.8, z1));
        }
        visuals.prepareBodyParts();
    }

    public ConsistTopology topology() { return top; }

    public RenderSubmission render(TrackRoute route, double distance, Solution solution, boolean flipped, long tick) {
        var out = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tick, 1);
        var guides = new ArrayList<GizmoPrimitive>();
        var anchor = route.sample(distance).position();
        Vec marker = new Vec(anchor.x(), anchor.y() + .08, anchor.z());
        int color = solution == null ? 0xFFFF5555 : 0xFFFFFFFF;
        line(guides, marker, new Vec(.55, 0, 0), color);
        line(guides, marker, new Vec(0, 0, .55), color);
        if (solution != null) {
            for (int i = 0; i < top.carriageCount(); i++) {
                RenderPose pose = installPose(solution, i, tick);
                var box = boxes.get(i);
                int outline = flipped ? 0xE6FFD166 : 0xE666F2A8;
                addOrientedWireBox(guides, pose, box.x0(), box.y0(), box.z0(), box.x1(), box.y1(), box.z1(), outline);
                if (i == 0) arrow(guides, pose, box, top.isReversedAt(i), flipped);
            }
            var snapshot = visuals.emitTickSnapshot(tick, marker, false);
            for (var group : snapshot.groups()) out.addGroup(ghost(group));
            out.proceduralMeshes().addAll(snapshot.proceduralMeshes());
            out.dynamicTextures().addAll(snapshot.dynamicTextures());
            out.deformedMeshes().addAll(snapshot.deformedMeshes());
            out.openings().addAll(snapshot.openings());
            out.vectorTextSurfaces().addAll(snapshot.vectorTextSurfaces());
        }
        out.addGizmoOverlay(new GizmoOverlaySubmission(CHANNEL, ActionGroupFrame.ROOT_PARENT,
                RenderPose.IDENTITY, guides));
        return out.build();
    }

    private RenderPose installPose(Solution solution, int index, long tick) {
        UUID id = top.orderedCarriages().get(index);
        boolean reverse = top.isReversedAt(index);
        BodyPose body = solution.bodyPoses().get(id);
        if (reverse) body = new BodyPose(body.position(), body.yaw() + Math.PI, -body.pitch(), -body.roll());
        var pose = ActionGroupGraph.toRenderPose(body);
        var bogeys = new LinkedHashMap<UUID, ConsistVisualOrchestrator.BogeySample>();
        for (var def : top.definition(id).bogeys()) {
            var b = solution.bogeyPositions().get(def.id());
            var sample = new ClientCarriagePose.BogeySample(def.id(), def.modelId(), point(b.position()),
                    point(b.track().tangent()).scale(reverse ? -1 : 1), point(b.track().normal()), 0,
                    def.reversed(), def.mount().bodyPoint());
            bogeys.put(def.id(), ConsistVisualOrchestrator.visualBogeySample(sample,
                    pose.translation(), pose.rotation(), 0));
        }
        visuals.acceptPose(top.trainId(), id, tick, point(body.position()), ZERO, pose.rotation(),
                new ConsistVisualOrchestrator.Motion(0, bogeys), true);
        return pose;
    }

    private static Point3 point(TrackGeometry.Vector v) { return new Point3(v.x(), v.y(), v.z()); }

    private ActionGroupFrame ghost(ActionGroupFrame group) {
        var cached = tints.get(group.groupId());
        if (cached == null || cached.revision() != group.structureRevision()
                || !cached.original().equals(group.parts())) {
            // ActionGroupFrame takes List.copyOf. Freeze once so pose-only updates reuse this list.
            var tinted = group.parts().stream().map(p -> new ModelPartRef(p.geometryId(), p.materialId(),
                    p.localPose(), p.params().withTint(ghostColor(p.params().argbTint()))))
                    .collect(java.util.stream.Collectors.toUnmodifiableList());
            cached = new Tint(group.structureRevision(), group.parts(), tinted);
            tints.put(group.groupId(), cached);
        }
        return new ActionGroupFrame(group.groupId(), group.parentGroupId(), group.kind(), group.structureRevision(),
                group.currentPose(), Optional.empty(), cached.parts(), group.groupParams());
    }

    private static int ghostColor(int argb) {
        int alpha = ((argb >>> 24) + 1) / 2;
        int red = ((argb >>> 16) & 255) * 180 / 255;
        int green = ((argb >>> 8) & 255) * 236 / 255;
        return (alpha << 24) | (red << 16) | (green << 8) | (argb & 255);
    }

    private static void line(List<GizmoPrimitive> lines, Vec center, Vec delta, int color) {
        lines.add(GizmoPrimitive.line(center.subtract(delta), center.add(delta), color, 2.5f, false));
    }

    private void arrow(List<GizmoPrimitive> lines, RenderPose pose, Bounds box, boolean reverse, boolean flipped) {
        double x = (box.x0() + box.x1()) / 2, y = (box.y0() + box.y1()) / 2;
        double dir = reverse ? 1 : -1;
        double z = (reverse ? box.z1() : box.z0()) + dir * .35;
        double end = z + dir * Math.max(1.8, Math.min(3.5, Math.abs(z) * .4));
        Vec tip = pose.transformPoint(new Vec(x, y, end));
        int color = flipped ? 0xFFFFB703 : 0xFF34D399;
        lines.add(GizmoPrimitive.line(pose.transformPoint(new Vec(x, y, z)), tip, color, 3.5f, false));
        for (double wing : new double[]{-.95, .95}) {
            lines.add(GizmoPrimitive.line(tip, pose.transformPoint(new Vec(x + wing, y, end - dir * .95)), color, 3.5f, false));
        }
    }

    private static void addOrientedWireBox(
            List<GizmoOverlaySubmission.GizmoPrimitive> out,
            RenderPose pose,
            double x0, double y0, double z0,
            double x1, double y1, double z1,
            int argb) {
        Vec c000 = pose.transformPoint(new Vec(x0, y0, z0));
        Vec c100 = pose.transformPoint(new Vec(x1, y0, z0));
        Vec c101 = pose.transformPoint(new Vec(x1, y0, z1));
        Vec c001 = pose.transformPoint(new Vec(x0, y0, z1));
        Vec c010 = pose.transformPoint(new Vec(x0, y1, z0));
        Vec c110 = pose.transformPoint(new Vec(x1, y1, z0));
        Vec c111 = pose.transformPoint(new Vec(x1, y1, z1));
        Vec c011 = pose.transformPoint(new Vec(x0, y1, z1));
        // Bottom loop
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c000, c100, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c100, c101, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c101, c001, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c001, c000, argb, 2.0f, true));
        // Top loop
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c010, c110, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c110, c111, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c111, c011, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c011, c010, argb, 2.0f, true));
        // 4 vertical edges
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c000, c010, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c100, c110, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c101, c111, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c001, c011, argb, 2.0f, true));
    }
}
