package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.function.Function;
import net.minecraft.client.gui.GuiGraphics;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.FreePaintRoofViewportController;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Ultra-thin NeoForge 1.21.1 client adapter for the Free Paint Roof (随心涂·车棚) interactive 3D
 * direct-paint viewport.
 *
 * <p>Delegates 100% of camera state, 7 smooth 260ms zone presets, studio key+fill shading,
 * Möller-Trumbore ray-triangle picking across all 9 slots, procedural roof mesh assembly, and
 * gizmo overlay emission to pure {@code :core} {@link FreePaintRoofViewportController}, submitting
 * exclusively through API-6 Channel B ({@link RenderSubmission}) and Channel D
 * ({@link Viewport3DRequest}) with zero direct GL, vertex buffer, or GPU texture allocation.</p>
 */
public final class FreePaintRoof3DViewportV3 {
    public record PickHit(RoofPaintSlot slot, int px, int py, double u, double v) {}

    public static final float PIVOT_X = FreePaintRoofViewportController.PIVOT_X;
    public static final float PIVOT_Z = FreePaintRoofViewportController.PIVOT_Z;

    private final FreePaintRoofViewportController controller = new FreePaintRoofViewportController();

    public FreePaintRoofViewportController controller() {
        return controller;
    }

    public static String roofPreviewHash(RoofPaintSlot slot) {
        return FreePaintRoofViewportController.roofPreviewHash(slot);
    }

    public static String roofPreviewMaterialId(RoofPaintSlot slot) {
        return FreePaintRoofViewportController.roofPreviewMaterialId(slot);
    }

    public static float pivotY(RoofConfig cfg) {
        return FreePaintRoofViewportController.pivotY(cfg);
    }

    public void markSlotDirty(RoofPaintSlot slot) {
        controller.markSlotDirty(slot);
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

    public float quadShade(float nx, float ny, float nz) {
        return controller.quadShade(nx, ny, nz);
    }

    public void orbit(double dx, double dy) { controller.orbit(dx, dy); }
    public void pan(double dx, double dy) { controller.pan(dx, dy); }
    public void zoom(double delta) { controller.zoom(delta); }
    public void snapIsoReset() { controller.snapIsoReset(); }
    public void snapToWallOuter() { controller.snapToWallOuter(); }
    public void snapToWallInner() { controller.snapToWallInner(); }
    public void snapToEaveOuter() { controller.snapToEaveOuter(); }
    public void snapToCeilingInner() { controller.snapToCeilingInner(); }
    public void snapToAcDeck() { controller.snapToAcDeck(); }
    public void snapToCrown() { controller.snapToCrown(); }
    public void tickSnap() { controller.tickSnap(); }

    public void ensureTexturesUploaded(long rev, int resSize, Function<RoofPaintSlot, int[]> pixelProvider) {
        RenderSubmission texSub = controller.buildTextureSubmissionIfDirty(rev, resSize, pixelProvider);
        if (texSub != null) {
            HexieCore.renderer().submit(texSub);
        }
    }

    public void prepareTargetForEntrance(int vx, int vy, int vw, int vh,
                                         long rev, RoofConfig cfg,
                                         Function<RoofPaintSlot, int[]> pixelProvider) {
        prepareTargetForEntrance(0, 0, 1.0f, vx, vy, vw, vh, rev, cfg, pixelProvider);
    }

    public void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                         int vx, int vy, int vw, int vh,
                                         long rev, RoofConfig cfg,
                                         Function<RoofPaintSlot, int[]> pixelProvider) {
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        ensureTexturesUploaded(rev, safeCfg.resolution().size(), pixelProvider);
        controller.prepareTargetForEntrance(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, safeCfg);
    }

    public void updateTransformCache(int vx, int vy, int vw, int vh, RoofConfig cfg) {
        controller.updateTransformCache(vx, vy, vw, vh, cfg);
    }

    public void updateTransformCache(int screenWinX, int screenWinY, float uiScale,
                                     int vx, int vy, int vw, int vh, RoofConfig cfg) {
        controller.updateTransformCache(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, cfg);
    }

    public void render(GuiGraphics gui, int vx, int vy, int vw, int vh,
                       long rev, RoofConfig cfg, boolean previewAcCutout,
                       boolean showGrid, @Nullable RoofPaintSlot.Zone highlightZone,
                       @Nullable PickHit hovered, boolean hideBody,
                       Function<RoofPaintSlot, int[]> pixelProvider) {
        render(gui, 0, 0, 1.0f, vx, vy, vw, vh, rev, cfg, previewAcCutout,
                showGrid, highlightZone, hovered, hideBody, pixelProvider);
    }

    public void render(GuiGraphics gui, int screenWinX, int screenWinY, float uiScale,
                       int vx, int vy, int vw, int vh,
                       long rev, RoofConfig cfg, boolean previewAcCutout,
                       boolean showGrid, @Nullable RoofPaintSlot.Zone highlightZone,
                       @Nullable PickHit hovered, boolean hideBody,
                       Function<RoofPaintSlot, int[]> pixelProvider) {
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        ensureTexturesUploaded(rev, safeCfg.resolution().size(), pixelProvider);

        gui.fillGradient(vx, vy, vx + vw, vy + vh,
                FreePaintRoofViewportController.STUDIO_BG_TOP, FreePaintRoofViewportController.STUDIO_BG_BOTTOM);
        gui.flush();

        Viewport3DRequest vp = controller.buildViewportRequest(
                screenWinX, screenWinY, uiScale, vx, vy, vw, vh,
                rev, safeCfg, previewAcCutout, showGrid, highlightZone, toCore(hovered), hideBody);
        float safeScale = Float.isFinite(uiScale) ? Math.max(0.01f, uiScale) : 1.0f;
        int screenX = Math.round(screenWinX + vx * safeScale);
        int screenY = Math.round(screenWinY + vy * safeScale);
        int screenW = Math.max(1, Math.round(vw * safeScale));
        int screenH = Math.max(1, Math.round(vh * safeScale));
        HexieCore.renderer().renderGuiViewport(vp, screenX, screenY, screenW, screenH);
        gui.renderOutline(vx, vy, vw, vh, FreePaintRoofViewportController.STUDIO_OUTLINE_COLOR);
    }

    @Nullable
    public PickHit pick(double screenX, double screenY, RoofConfig cfg, boolean previewAcCutout) {
        return fromCore(controller.pick(screenX, screenY, cfg, previewAcCutout));
    }

    @Nullable
    public static PickHit pickWithInvMatrix(Mat4 invModelTransform,
                                            double screenX, double screenY,
                                            RoofConfig cfg, boolean previewAcCutout) {
        return fromCore(FreePaintRoofViewportController.pickWithInvMatrix(
                invModelTransform, screenX, screenY, cfg, previewAcCutout));
    }

    @Nullable
    private static FreePaintRoofViewportController.PickHit toCore(@Nullable PickHit hit) {
        return hit == null ? null : new FreePaintRoofViewportController.PickHit(
                hit.slot(), hit.px(), hit.py(), hit.u(), hit.v());
    }

    @Nullable
    private static PickHit fromCore(@Nullable FreePaintRoofViewportController.PickHit hit) {
        return hit == null ? null : new PickHit(hit.slot(), hit.px(), hit.py(), hit.u(), hit.v());
    }
}
