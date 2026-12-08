package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.function.Function;
import net.minecraft.client.gui.GuiGraphics;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.paint.FreePaintViewportController;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Ultra-thin NeoForge 1.21.1 client adapter for the Free Paint Panel (随心涂·面板) interactive 3D
 * direct-paint viewport.
 *
 * <p>Delegates 100% of camera state, 260ms cubic ease-out face/isometric snapping, shading,
 * orthographic transform/slab ray-picking, procedural mesh assembly, and gizmo overlay emission
 * to pure {@code :core} {@link FreePaintViewportController}, submitting exclusively through API-6
 * Channel B ({@link RenderSubmission}) and Channel D ({@link Viewport3DRequest}) with zero direct
 * GL, vertex buffer, or GPU texture allocation.</p>
 */
public final class FreePaint3DViewportV3 {
    public record PickHit(PaintFace face, int px, int py, double u, double v) {}

    private final FreePaintViewportController controller = new FreePaintViewportController();

    public FreePaintViewportController controller() {
        return controller;
    }

    public static String previewHash(PaintFace face) {
        return FreePaintViewportController.previewHash(face);
    }

    public static String previewMaterialId(PaintFace face) {
        return FreePaintViewportController.previewMaterialId(face);
    }

    public static float faceShade(PaintFace face) {
        return FreePaintViewportController.faceShade(face);
    }

    public static byte[] argbToPreviewRgba(int[] argb, int size) {
        return FreePaintViewportController.argbToPreviewRgba(argb, size);
    }

    static Vec computeOrthoLookAt(float px, float py, float pz, float yawDeg, float pitchDeg,
                                  float shiftUnitsX, float shiftUnitsY) {
        return FreePaintViewportController.computeOrthoLookAt(
                px, py, pz, yawDeg, pitchDeg, shiftUnitsX, shiftUnitsY);
    }

    public void markFaceDirty(PaintFace face) {
        controller.markFaceDirty(face);
    }

    public void markAllDirty() {
        controller.markAllDirty();
    }

    public boolean isShadingEnabled() { return controller.isShadingEnabled(); }
    public void toggleShading() { controller.toggleShading(); }
    public float yaw() { return controller.yaw(); }
    public float pitch() { return controller.pitch(); }
    public float zoom() { return controller.zoom(); }
    public boolean hasValidTarget() { return controller.hasValidTarget(); }
    public float lastTargetScreenX() { return controller.lastTargetScreenX(); }
    public float lastTargetScreenY() { return controller.lastTargetScreenY(); }
    public float lastTargetScreenScale() { return controller.lastTargetScreenScale(); }
    public float[] projectAxisScreenDir(float ax, float ay, float az) { return controller.projectAxisScreenDir(ax, ay, az); }

    public void orbit(double dx, double dy) { controller.orbit(dx, dy); }
    public void pan(double dx, double dy) { controller.pan(dx, dy); }
    public void zoom(double delta) { controller.zoom(delta); }
    public void snapToFace(PaintFace face) { controller.snapToFace(face); }
    public void snapIsoReset() { controller.snapIsoReset(); }
    public void tickSnap() { controller.tickSnap(); }

    public void ensureTexturesUploaded(long rev, int resSize, Function<PaintFace, int[]> pixelProvider) {
        RenderSubmission texSub = controller.buildTextureSubmissionIfDirty(rev, resSize, pixelProvider);
        if (texSub != null) {
            HexieCore.renderer().submit(texSub);
        }
    }

    public void prepareTargetForEntrance(int vx, int vy, int vw, int vh,
                                         long rev, int resSize, Function<PaintFace, int[]> pixelProvider) {
        prepareTargetForEntrance(0, 0, 1.0f, vx, vy, vw, vh, rev, resSize, pixelProvider);
    }

    public void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                         int vx, int vy, int vw, int vh,
                                         long rev, int resSize, Function<PaintFace, int[]> pixelProvider) {
        ensureTexturesUploaded(rev, resSize, pixelProvider);
        controller.prepareTargetForEntrance(screenWinX, screenWinY, uiScale, vx, vy, vw, vh);
    }

    public void updateTransformCache(int vx, int vy, int vw, int vh) {
        controller.updateTransformCache(vx, vy, vw, vh);
    }

    public void updateTransformCache(int screenWinX, int screenWinY, float uiScale,
                                     int vx, int vy, int vw, int vh) {
        controller.updateTransformCache(screenWinX, screenWinY, uiScale, vx, vy, vw, vh);
    }

    public void render(GuiGraphics gui, int vx, int vy, int vw, int vh,
                       long rev, int resSize, float thickness, float depthOffset,
                       boolean showGrid, PaintFace activeFace, @Nullable PickHit hovered,
                       boolean hidePanelBody, Function<PaintFace, int[]> pixelProvider) {
        render(gui, 0, 0, 1.0f, vx, vy, vw, vh, rev, resSize, thickness, depthOffset,
                showGrid, activeFace, hovered, hidePanelBody, pixelProvider);
    }

    public void render(GuiGraphics gui, int screenWinX, int screenWinY, float uiScale,
                       int vx, int vy, int vw, int vh,
                       long rev, int resSize, float thickness, float depthOffset,
                       boolean showGrid, PaintFace activeFace, @Nullable PickHit hovered,
                       boolean hidePanelBody, Function<PaintFace, int[]> pixelProvider) {
        ensureTexturesUploaded(rev, resSize, pixelProvider);

        gui.fillGradient(vx, vy, vx + vw, vy + vh,
                FreePaintViewportController.STUDIO_BG_TOP, FreePaintViewportController.STUDIO_BG_BOTTOM);
        gui.flush();

        Viewport3DRequest vp = controller.buildViewportRequest(
                screenWinX, screenWinY, uiScale, vx, vy, vw, vh,
                rev, resSize, thickness, depthOffset, showGrid, activeFace, toCore(hovered), hidePanelBody);
        float safeScale = Float.isFinite(uiScale) ? Math.max(0.01f, uiScale) : 1.0f;
        int screenX = Math.round(screenWinX + vx * safeScale);
        int screenY = Math.round(screenWinY + vy * safeScale);
        int screenW = Math.max(1, Math.round(vw * safeScale));
        int screenH = Math.max(1, Math.round(vh * safeScale));
        HexieCore.renderer().renderGuiViewport(vp, screenX, screenY, screenW, screenH);
        gui.renderOutline(vx, vy, vw, vh, FreePaintViewportController.STUDIO_OUTLINE_COLOR);
    }

    @Nullable
    public PickHit pick(double screenMouseX, double screenMouseY, int resSize, float thickness, float depthOffset) {
        return fromCore(controller.pick(screenMouseX, screenMouseY, resSize, thickness, depthOffset));
    }

    @Nullable
    public static PickHit pickWithInvMatrix(Mat4 invModelTransform,
                                            double screenMouseX, double screenMouseY,
                                            int resSize, float thickness, float depthOffset) {
        return fromCore(FreePaintViewportController.pickWithInvMatrix(
                invModelTransform, screenMouseX, screenMouseY, resSize, thickness, depthOffset));
    }

    @Nullable
    private static FreePaintViewportController.PickHit toCore(@Nullable PickHit hit) {
        return hit == null ? null : new FreePaintViewportController.PickHit(
                hit.face(), hit.px(), hit.py(), hit.u(), hit.v());
    }

    @Nullable
    private static PickHit fromCore(@Nullable FreePaintViewportController.PickHit hit) {
        return hit == null ? null : new PickHit(hit.face(), hit.px(), hit.py(), hit.u(), hit.v());
    }
}
