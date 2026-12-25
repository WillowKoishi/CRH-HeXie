package willow.train.hexie.mc.neoforge1211.customconsole.client;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.custom.client.BlockEditorCamera;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleMeshRaycaster.MeshHit;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleVisualEmitter;

/**
 * Ultra-thin API-6 Channel E overlay &amp; live world-camera unprojection bridge for
 * {@link CustomConsoleEditorScreen} (ZERO {@code VertexConsumer} / {@code Tesselator}).
 */
public final class CustomConsoleEditorOverlay {
    static final String SOURCE_ID = "hexie:cc_editor_overlay";

    private static final AtomicLong SUBMISSION_REV = new AtomicLong(1L);
    private static final float[] MV_SCRATCH = new float[16];
    private static final float[] PROJ_SCRATCH = new float[16];

    private final Matrix4f invViewProj = new Matrix4f();
    private Vec cameraPos = Vec.ZERO;
    private boolean hasMatrices = false;

    public void captureWorldCamera(RenderLevelStageEvent event, BlockPos anchor) {
        if (event == null || anchor == null) return;
        Vec3 cam = BlockEditorCamera.capture(
                event.getCamera(), anchor, event.getCamera().getPosition(),
                event.getModelViewMatrix(), MV_SCRATCH, null);
        event.getProjectionMatrix().get(PROJ_SCRATCH);
        Matrix4f mv = new Matrix4f().set(MV_SCRATCH);
        Matrix4f proj = new Matrix4f().set(PROJ_SCRATCH);
        Matrix4f vp = new Matrix4f(proj).mul(mv);
        if (Math.abs(vp.determinant()) > 1e-10f) {
            vp.invert(invViewProj);
            cameraPos = new Vec(cam.x, cam.y, cam.z);
            hasMatrices = true;
        }
    }

    public boolean hasValidMatrices() {
        return hasMatrices;
    }

    /**
     * Unprojects normalized viewport coordinates {@code (normX, normY)} in {@code [0..1]^2} (top-left origin)
     * into an exact world-space {@link SurfaceRay} from the active editor camera.
     */
    public SurfaceRay unprojectRay(double normX, double normY) {
        if (!hasMatrices) return null;
        float ndcX = (float) (normX * 2.0 - 1.0);
        float ndcY = (float) (1.0 - normY * 2.0);
        Vector4f near = new Vector4f(ndcX, ndcY, -1.0f, 1.0f).mul(invViewProj);
        Vector4f far = new Vector4f(ndcX, ndcY, 1.0f, 1.0f).mul(invViewProj);
        if (Math.abs(near.w) < 1e-6f || Math.abs(far.w) < 1e-6f) return null;
        near.div(near.w);
        far.div(far.w);
        Vec dir = new Vec(far.x - near.x, far.y - near.y, far.z - near.z);
        double len = dir.length();
        if (!Double.isFinite(len) || len < 1e-8) return null;
        return new SurfaceRay(
                new Vec(cameraPos.x() + near.x, cameraPos.y() + near.y, cameraPos.z() + near.z),
                new Vec(dir.x() / len, dir.y() / len, dir.z() / len));
    }

    public static void submitOverlay(BlockPos anchor, Face facing, CustomConsoleConfig draft,
                                     String selectedUid, MeshHit dragSurfaceHit) {
        if (anchor == null) return;
        GizmoOverlaySubmission overlay = CustomConsoleVisualEmitter.buildEditorOverlay(
                new Cell(anchor.getX(), anchor.getY(), anchor.getZ()),
                facing, draft, selectedUid, dragSurfaceHit);
        RenderSubmission sub = RenderSubmission.builder(SOURCE_ID, SUBMISSION_REV.incrementAndGet(), 0.0f)
                .addGizmoOverlay(NeoForgeWorldRenderBridge.blockFrame(anchor).attach(overlay))
                .build();
        HexieCore.renderer().submit(sub);
    }

    public static void submitDynamicTextures(List<DynamicTextureSpec> textures) {
        if (textures == null || textures.isEmpty()) return;
        RenderSubmission.Builder builder = RenderSubmission.builder(SOURCE_ID, SUBMISSION_REV.incrementAndGet(), 0.0f);
        for (DynamicTextureSpec tex : textures) {
            if (tex != null) builder.addDynamicTexture(tex);
        }
        HexieCore.renderer().submit(builder.build());
    }

    public static void clearOverlay() {
        RenderSubmission sub = RenderSubmission.builder(SOURCE_ID, SUBMISSION_REV.incrementAndGet(), 0.0f)
                .addGizmoOverlay(CustomConsoleVisualEmitter.buildEmptyOverlay())
                .build();
        HexieCore.renderer().submit(sub);
    }
}
