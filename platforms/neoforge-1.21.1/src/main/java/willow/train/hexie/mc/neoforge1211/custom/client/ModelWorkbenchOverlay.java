package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState;
import willow.train.hexie.custom.workbench.ModelWorkbenchGizmoEngine;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderSubmission;

/**
 * Ultra-thin NeoForge 1.21.1 adapter bridging Minecraft's live world camera matrices and API-6
 * Channel E submission to {@code :core} {@link ModelWorkbenchGizmoEngine}.
 *
 * <p>ZERO {@code dev.hexie.renderer.*}, ZERO {@code Tesselator}/{@code BufferBuilder}/{@code VertexConsumer},
 * and ZERO duplicated grid/box/gizmo/projection math — all overlay primitives and projective picking
 * live exclusively in {@link ModelWorkbenchGizmoEngine}.</p>
 */
final class ModelWorkbenchOverlay {
    static final String SOURCE_ID = "hexie:wb_world_overlay";

    private static final AtomicLong SUBMISSION_REV = new AtomicLong(1L);
    private static final float[] MV_SCRATCH = new float[16];
    private static final float[] PROJ_SCRATCH = new float[16];

    private ModelWorkbenchOverlay() {}

    /**
     * Captures exact camera-relative modelView &amp; projection matrices and camera world position
     * from {@link RenderLevelStageEvent} into {@code :core} {@link ModelWorkbenchGizmoEngine}.
     */
    static void captureWorldCamera(RenderLevelStageEvent event, ModelWorkbenchGizmoEngine engine, BlockPos anchor) {
        if (event == null || engine == null) return;
        Vec3 cam = BlockEditorCamera.capture(event.getCamera(), anchor, event.getCamera().getPosition(),
                event.getModelViewMatrix(), MV_SCRATCH, null);
        event.getProjectionMatrix().get(PROJ_SCRATCH);
        engine.updateCameraRelativeMatrices(MV_SCRATCH, PROJ_SCRATCH, new Vec(cam.x, cam.y, cam.z));
    }

    /**
     * Emits the complete world-space Model Workbench overlay (13x13 reference grid, golden anchor
     * footprint, cross-block collision boxes, selection bounds, and X-ray RGB 3D Gizmo) via
     * {@link ModelWorkbenchGizmoEngine#buildWorldOverlay} onto API-6 Channel E.
     */
    static void submitWorldOverlay(ModelWorkbenchEditorState state, ModelWorkbenchGizmoEngine engine, BlockPos anchor) {
        if (state == null || engine == null) return;
        Vec camPos;
        if (engine.hasValidMatrices()) {
            camPos = engine.cameraPos();
        } else {
            ModelWorkbenchEditorState.CameraState cs = state.computeCameraState();
            camPos = new Vec(cs.x(), cs.y(), cs.z());
        }
        GizmoOverlaySubmission overlay = ModelWorkbenchGizmoEngine.buildWorldOverlay(
                state, camPos, CustomClientAssetCache::meshForHash);
        RenderSubmission sub = RenderSubmission.builder(SOURCE_ID, SUBMISSION_REV.incrementAndGet(), 0.0f)
                .addGizmoOverlay(NeoForgeWorldRenderBridge.blockFrame(anchor).attach(overlay))
                .build();
        HexieCore.renderer().submit(sub);
    }

    /** Registers freshly imported PNG textures on the dedicated workbench source without perturbing other sources. */
    static void submitDynamicTextures(List<DynamicTextureSpec> textures) {
        if (textures == null || textures.isEmpty()) return;
        RenderSubmission.Builder builder = RenderSubmission.builder(SOURCE_ID, SUBMISSION_REV.incrementAndGet(), 0.0f);
        for (DynamicTextureSpec tex : textures) {
            if (tex != null) {
                builder.addDynamicTexture(tex);
            }
        }
        HexieCore.renderer().submit(builder.build());
    }

    /** Clears active Model Workbench Channel E gizmos when the editor closes or player disconnects. */
    static void clearWorldOverlay() {
        RenderSubmission sub = RenderSubmission.builder(SOURCE_ID, SUBMISSION_REV.incrementAndGet(), 0.0f)
                .addGizmoOverlay(ModelWorkbenchGizmoEngine.buildEmptyOverlay())
                .build();
        HexieCore.renderer().submit(sub);
    }
}
