package willow.train.hexie.mc.neoforge1211.host;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks.ClientPlot;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.LightSubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.VectorTextSurface;

/** Maps storage-space roots into a single moving parent. Child poses, meshes and cuts stay local. */
public final class BlockRenderFrame {
    public static final BlockRenderFrame WORLD = new BlockRenderFrame(ActionGroupFrame.ROOT_PARENT, null);

    private final long parent;
    private final BlockPos origin;
    private final RenderPose offset;
    private final ClientPlot plot;
    private long poseFrame = Long.MIN_VALUE;
    private RenderPose worldPose = RenderPose.IDENTITY;

    BlockRenderFrame(long parent, ClientPlot plot) {
        this.parent = parent;
        this.plot = plot;
        this.origin = plot == null ? BlockPos.ZERO : plot.origin();
        this.offset = parent == ActionGroupFrame.ROOT_PARENT ? RenderPose.IDENTITY
                : RenderPose.translated(-origin.getX(), -origin.getY(), -origin.getZ());
    }

    public long parent() { return parent; }

    /** All host providers use the same interpolated transform during this frame. */
    public RenderPose worldPose(long frameId, float partialTick) {
        if (plot != null && poseFrame != frameId) {
            worldPose = plot.worldPose(partialTick);
            poseFrame = frameId;
        }
        return worldPose;
    }

    public BlockPos local(BlockPos pos) { return this == WORLD ? pos : pos.subtract(origin); }

    public RenderPose local(RenderPose pose) { return offset.compose(pose); }

    public Vec local(Vec point) { return this == WORLD ? point : point.add(offset.translation()); }

    public ActionGroupFrame attach(ActionGroupFrame group) {
        if (this == WORLD || !group.isRoot()) return group;
        return new ActionGroupFrame(group.groupId(), parent, group.kind(), group.structureRevision(),
                local(group.currentPose()), group.previousMotionPose().map(this::local),
                group.parts(), group.groupParams());
    }

    public GizmoOverlaySubmission attach(GizmoOverlaySubmission overlay) {
        if (this == WORLD || overlay.primitives().isEmpty()
                || (overlay.ownerGroupId() != 0 && overlay.ownerGroupId() != ActionGroupFrame.ROOT_PARENT)) {
            return overlay;
        }
        // Rebase before the renderer converts line vertices to floats at large storage coordinates.
        var pose = overlay.framePose() == RenderPose.IDENTITY ? offset : local(overlay.framePose());
        return new GizmoOverlaySubmission(overlay.channelId(), parent, pose, overlay.primitives());
    }

    public LightSubmission attach(LightSubmission light) {
        if (this == WORLD || light.attachmentId() != ActionGroupFrame.ROOT_PARENT) return light;
        long owner = light.ownerGroupId() == ActionGroupFrame.ROOT_PARENT ? parent : light.ownerGroupId();
        return new LightSubmission(light.lightId(), owner, parent, local(light.localPosition()), light.linearRgb(),
                light.intensity(), light.radius(), light.enabled(), light.kind(),
                light.innerConeRad(), light.outerConeRad(), light.ceilingDown());
    }

    private VectorTextSurface attach(VectorTextSurface s) {
        if (s.ownerGroupId() != ActionGroupFrame.ROOT_PARENT && s.ownerGroupId() != 0) return s;
        return new VectorTextSurface(s.surfaceId(), parent, s.revision(), local(s.localPose()),
                s.physicalWidthMeters(), s.physicalHeightMeters(), s.canvasWidthPx(), s.canvasHeightPx(),
                s.backgroundArgb(), s.emissive(), s.rects(), s.lines(), s.textRuns(), s.images(), s.quads(),
                s.doubleSided(), s.opaque(), s.verticalDepthProfile(), s.dynamicSurface());
    }

    public RenderSubmission attach(RenderSubmission source) {
        if (this == WORLD) return source;
        return new RenderSubmission(source.sourceId(), source.frameId(), source.partialTick(),
                map(source.groups(), this::attach), source.deformedMeshes(), map(source.lights(), this::attach),
                source.dynamicTextures(), map(source.vectorTextSurfaces(), this::attach), source.viewport3DRequests(),
                map(source.gizmoOverlays(), this::attach), source.openings(), source.removedGroupIds(),
                source.proceduralMeshes());
    }

    private static <T> List<T> map(List<T> list, UnaryOperator<T> transform) {
        if (list.isEmpty()) return list;
        var result = new ArrayList<T>(list.size());
        for (T element : list) result.add(transform.apply(element));
        return result;
    }
}
