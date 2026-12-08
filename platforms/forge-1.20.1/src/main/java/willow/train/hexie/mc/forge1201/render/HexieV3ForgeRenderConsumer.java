package willow.train.hexie.mc.forge1201.render;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderConsumer;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Pure thin API-6 ({@link RenderConsumer}) adapter for Minecraft 1.20.1 Forge supporting all six
 * contract channels (A–F), enforcing motion-only interpolation ({@code CARRIAGE_BODY} and {@code BOGEY} only),
 * with ZERO {@code BlockEntityRenderer}, ZERO {@code VertexConsumer}, and ZERO {@code MultiBufferSource}.
 */
public final class HexieV3ForgeRenderConsumer implements RenderConsumer {
    private volatile RenderSubmission latestSubmission;
    private final Map<String, ProceduralMeshSpec> proceduralMeshes = new ConcurrentHashMap<>();
    private final Map<String, DynamicTextureSpec> dynamicTextures = new ConcurrentHashMap<>();
    private final Map<String, VectorTextSurface> vectorTextSurfaces = new ConcurrentHashMap<>();
    private final Map<String, Viewport3DRequest> viewport3DRequests = new ConcurrentHashMap<>();
    private final Map<String, GizmoOverlaySubmission> gizmoOverlays = new ConcurrentHashMap<>();
    private final Map<Long, OpeningCutoutSubmission> openings = new ConcurrentHashMap<>();

    @Override
    public void accept(RenderSubmission submission) {
        if (submission == null) return;
        this.latestSubmission = submission;
        for (ProceduralMeshSpec mesh : submission.proceduralMeshes()) {
            proceduralMeshes.put(mesh.geometryId(), mesh);
        }
        for (DynamicTextureSpec tex : submission.dynamicTextures()) {
            dynamicTextures.put(tex.textureId(), tex);
        }
        for (VectorTextSurface surface : submission.vectorTextSurfaces()) {
            vectorTextSurfaces.put(surface.surfaceId(), surface);
        }
        for (Viewport3DRequest req : submission.viewport3DRequests()) {
            viewport3DRequests.put(req.requestId(), req);
        }
        for (GizmoOverlaySubmission gizmo : submission.gizmoOverlays()) {
            if (gizmo.primitives().isEmpty()) {
                gizmoOverlays.remove(gizmo.channelId());
            } else {
                gizmoOverlays.put(gizmo.channelId(), gizmo);
            }
        }
        for (OpeningCutoutSubmission opening : submission.openings()) {
            openings.put(opening.openingId(), opening);
        }
        for (Long removed : submission.removedGroupIds()) {
            onGroupRemoved(removed);
        }
    }

    @Override
    public void replaceWorldOpenings(List<OpeningCutoutSubmission> worldOpenings) {
        openings.values().removeIf(op -> op.ownerGroupId() == 0L);
        if (worldOpenings != null) {
            for (OpeningCutoutSubmission op : worldOpenings) {
                openings.put(op.openingId(), op);
            }
        }
    }

    @Override
    public void onGroupRemoved(long groupId) {
        openings.values().removeIf(op -> op.ownerGroupId() == groupId);
    }

    @Override
    public void clear() {
        latestSubmission = null;
        proceduralMeshes.clear();
        dynamicTextures.clear();
        vectorTextSurfaces.clear();
        viewport3DRequests.clear();
        gizmoOverlays.clear();
        openings.clear();
    }

    /** Resolves world poses at {@code partialTick}, interpolating ONLY train-motion groups. */
    public Map<Long, RenderPose> resolveWorldPoses(float partialTick) {
        RenderSubmission sub = latestSubmission;
        if (sub == null || sub.groups().isEmpty()) return Map.of();

        Map<Long, ActionGroupFrame> byId = new HashMap<>(sub.groups().size() * 2);
        Map<Long, RenderPose> localPoses = new HashMap<>(sub.groups().size() * 2);
        for (ActionGroupFrame g : sub.groups()) {
            byId.put(g.groupId(), g);
            localPoses.put(g.groupId(), interpolateMotionOnly(g, partialTick));
        }

        Map<Long, RenderPose> world = new HashMap<>(sub.groups().size() * 2);
        for (ActionGroupFrame g : sub.groups()) {
            resolveRecursive(g.groupId(), byId, localPoses, world, 0);
        }
        return world;
    }

    private RenderPose resolveRecursive(long groupId, Map<Long, ActionGroupFrame> byId,
                                        Map<Long, RenderPose> localPoses, Map<Long, RenderPose> world, int depth) {
        RenderPose cached = world.get(groupId);
        if (cached != null) return cached;
        if (depth > 32) return RenderPose.IDENTITY;
        ActionGroupFrame g = byId.get(groupId);
        if (g == null) return RenderPose.IDENTITY;
        RenderPose local = localPoses.getOrDefault(groupId, g.currentPose());
        RenderPose resolved = g.isRoot()
                ? local
                : resolveRecursive(g.parentGroupId(), byId, localPoses, world, depth + 1).compose(local);
        world.put(groupId, resolved);
        return resolved;
    }

    private static RenderPose interpolateMotionOnly(ActionGroupFrame g, float partialTick) {
        Optional<RenderPose> prevOpt = g.previousMotionPose();
        if (prevOpt.isEmpty() || !g.kind().allowsMotionInterpolation()) return g.currentPose();
        RenderPose a = prevOpt.get();
        RenderPose b = g.currentPose();
        Vec t = new Vec(
                a.translation().x() + (b.translation().x() - a.translation().x()) * partialTick,
                a.translation().y() + (b.translation().y() - a.translation().y()) * partialTick,
                a.translation().z() + (b.translation().z() - a.translation().z()) * partialTick
        );
        Quat q = a.rotation().slerp(b.rotation(), partialTick);
        return new RenderPose(t, q, b.scale(), b.mirrorX(), b.mirrorY(), b.mirrorZ());
    }

    public String registerBlockStateGeometry(BlockState state) {
        if (state == null) return "block:minecraft:air";
        return "block:" + BuiltInRegistries.BLOCK.getKey(state.getBlock()) + "#" + state.hashCode();
    }

    public RenderSubmission latestSubmission() { return latestSubmission; }
    public Map<String, ProceduralMeshSpec> proceduralMeshes() { return Map.copyOf(proceduralMeshes); }
    public Map<String, DynamicTextureSpec> dynamicTextures() { return Map.copyOf(dynamicTextures); }
    public Map<String, VectorTextSurface> vectorTextSurfaces() { return Map.copyOf(vectorTextSurfaces); }
    public Map<String, Viewport3DRequest> viewport3DRequests() { return Map.copyOf(viewport3DRequests); }
    public Map<String, GizmoOverlaySubmission> gizmoOverlays() { return Map.copyOf(gizmoOverlays); }
}
