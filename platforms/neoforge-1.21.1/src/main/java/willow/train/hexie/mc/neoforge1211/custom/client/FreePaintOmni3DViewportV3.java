package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.function.Function;
import net.minecraft.client.gui.GuiGraphics;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintOmniViewportController;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Ultra-thin NeoForge 1.21.1 client adapter for the Free Paint Omni Block (随心涂·万象方块)
 * interactive 3D direct-paint viewport.
 *
 * <p>Delegates 100% of camera state, auto-fit scaling, 3-axis gizmo, face shading, and Möller-Trumbore
 * ray-triangle picking to `:core` {@link FreePaintOmniViewportController} via API-6 Channels B/D/E.</p>
 */
public final class FreePaintOmni3DViewportV3 {
    public record PickHit(PaintFace face, int px, int py, double u, double v) {}

    private final FreePaintOmniViewportController controller = new FreePaintOmniViewportController();

    public FreePaintOmniViewportController controller() { return controller; }

    public void markFaceDirty(PaintFace face) { controller.markFaceDirty(face); }
    public void markAllDirty() { controller.markAllDirty(); }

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

    public void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                         int vx, int vy, int vw, int vh,
                                         long rev, OmniConfig cfg, Function<PaintFace, int[]> pixelProvider) {
        OmniConfig safeCfg = cfg != null ? cfg : OmniConfig.DEFAULT;
        ensureTexturesUploaded(rev, safeCfg.resolution().size(), pixelProvider);
        controller.prepareTargetForEntrance(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, safeCfg);
    }

    public void updateTransformCache(int screenWinX, int screenWinY, float uiScale,
                                     int vx, int vy, int vw, int vh, OmniConfig cfg) {
        controller.updateTransformCache(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, cfg);
    }

    public void render(GuiGraphics gui, int screenWinX, int screenWinY, float uiScale,
                       int vx, int vy, int vw, int vh,
                       long rev, OmniConfig cfg, boolean showGrid,
                       PaintFace activeFace, @Nullable PickHit hovered,
                       boolean hideBody, Function<PaintFace, int[]> pixelProvider) {
        OmniConfig safeCfg = cfg != null ? cfg : OmniConfig.DEFAULT;
        ensureTexturesUploaded(rev, safeCfg.resolution().size(), pixelProvider);

        gui.fillGradient(vx, vy, vx + vw, vy + vh,
                FreePaintOmniViewportController.STUDIO_BG_TOP, FreePaintOmniViewportController.STUDIO_BG_BOTTOM);
        gui.flush();

        Viewport3DRequest vp = controller.buildViewportRequest(
                screenWinX, screenWinY, uiScale, vx, vy, vw, vh,
                rev, safeCfg, showGrid, activeFace, toCore(hovered), hideBody);
        float safeScale = Float.isFinite(uiScale) ? Math.max(0.01f, uiScale) : 1.0f;
        int screenX = Math.round(screenWinX + vx * safeScale);
        int screenY = Math.round(screenWinY + vy * safeScale);
        int screenW = Math.max(1, Math.round(vw * safeScale));
        int screenH = Math.max(1, Math.round(vh * safeScale));
        HexieCore.renderer().renderGuiViewport(vp, screenX, screenY, screenW, screenH);
        gui.renderOutline(vx, vy, vw, vh, FreePaintOmniViewportController.STUDIO_OUTLINE_COLOR);
    }

    @Nullable
    public PickHit pick(double screenMouseX, double screenMouseY, OmniConfig cfg) {
        return fromCore(controller.pick(screenMouseX, screenMouseY, cfg));
    }

    @Nullable
    public static PickHit pickWithInvMatrix(Mat4 invModelTransform,
                                            double screenMouseX, double screenMouseY, OmniConfig cfg) {
        return fromCore(FreePaintOmniViewportController.pickWithInvMatrix(invModelTransform, screenMouseX, screenMouseY, cfg));
    }

    @Nullable
    private static FreePaintOmniViewportController.PickHit toCore(@Nullable PickHit hit) {
        return hit == null ? null : new FreePaintOmniViewportController.PickHit(
                hit.face(), hit.px(), hit.py(), hit.u(), hit.v());
    }

    @Nullable
    private static PickHit fromCore(@Nullable FreePaintOmniViewportController.PickHit hit) {
        return hit == null ? null : new PickHit(hit.face(), hit.px(), hit.py(), hit.u(), hit.v());
    }
}
