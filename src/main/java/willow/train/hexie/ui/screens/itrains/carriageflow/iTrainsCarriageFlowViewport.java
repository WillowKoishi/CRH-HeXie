package willow.train.hexie.ui.screens.itrains.carriageflow;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.itrains.LiveCarriageFlowSnapshot;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.sticker.DecalStickerParams;
import willow.train.hexie.core.sticker.StickerMode;
import willow.train.hexie.core.sticker.StickerPlaneMath;
import willow.train.hexie.ui.flow.CarriageFlowLayout;
import willow.train.hexie.ui.flow.CarriageFlowPreview;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;
import willow.train.hexie.ui.screens.itrains.pane.iTrainsPaneContext;

/**
 * Interactive 3D CarriageFlow viewport embedded in the iTrains Overview pane for
 * assembled dynamic carriages. Supports:
 * - Right-drag free orbit rotation
 * - Middle-drag panning along the carriage's track axis
 * - Scroll wheel zoom
 * - CarriageFlow-style lifting/fading wall+roof toggle
 * - Directional along-track enter/exit transition on carriage switch
 * - Left-click editable part popup menu
 * - Left-drag planar moving of contraption Stickers (随心贴) and FreePlace blocks (随心放)
 *   snapped to 0.5m by default or 1 pixel (62.5mm) while holding Ctrl.
 */
public final class iTrainsCarriageFlowViewport implements AutoCloseable {
    private static final double SHELL_ANIM_SECONDS = 0.65;
    private static final double RESET_ANIM_SECONDS = 0.45;
    private static final double SWITCH_ANIM_SECONDS = 0.52;
    private static final float DEFAULT_PITCH = 28.0f;
    private static final float MIN_PITCH = -20.0f;
    private static final float MAX_PITCH = 80.0f;
    private static final float MIN_ZOOM = 0.55f;
    private static final float MAX_ZOOM = 2.8f;
    private static final float STEP_COARSE_M = 0.5f;
    private static final float STEP_FINE_PX_M = 1.0f / 16.0f; // 62.5mm
    private static final double DRAG_START_SLOP_PX = 2.5;
    private static final long FINGERPRINT_POLL_MS = 450L;
    private static final int CTRL_SIZE = 16;
    private static final int CTRL_GAP = 3;
    private static final int COLOR_EDIT_OUTLINE = 0xFFFFD86B;
    private static final int COLOR_DRAG_OUTLINE = 0xFF55E0FF;
    private static final int COLOR_DRAG_ACTIVE = 0xFF62FF9E;
    private static final int COLOR_PLANE_AXIS = 0xAA62FF9E;

    private static final String[] ICON_SHELL_HIDE = {
            "...#...", "..###..", ".#####.", "#######", ".......", ".......", ".#####."};
    private static final String[] ICON_SHELL_SHOW = {
            ".......", "#######", ".#####.", "..###..", "...#...", ".......", ".#####."};
    private static final String[] ICON_RESET = {
            "..###..", ".#...#.", "#....#.", "#...###", "#....#.", ".#.....", "..###.."};

    private static final class PlanarDrag {
        final iTrainsCarriageFlowPreview.PickKind kind;
        final @Nullable LiveCarriageFlowSnapshot.StickerItem sticker;
        final @Nullable LiveCarriageFlowSnapshot.FreePlaceItem freePlace;
        final double pressMouseX, pressMouseY;
        final Vec3 planeOrigin, planeNormal, axisU, axisV;
        final double startHitU, startHitV;
        final float origU, origV;
        final float origOx, origOy, origOz;
        final double stickerSurfaceOut;
        boolean moved;
        float curU, curV;
        float curOx, curOy, curOz;
        float lastDeltaU, lastDeltaV;
        boolean lastFineMode;

        PlanarDrag(
                LiveCarriageFlowSnapshot.StickerItem sticker,
                double stickerSurfaceOut,
                double pressMouseX, double pressMouseY,
                Vec3 planeOrigin, Vec3 planeNormal, Vec3 axisU, Vec3 axisV,
                double startHitU, double startHitV,
                float origU, float origV) {
            this.kind = iTrainsCarriageFlowPreview.PickKind.STICKER;
            this.sticker = sticker;
            this.freePlace = null;
            this.stickerSurfaceOut = stickerSurfaceOut;
            this.pressMouseX = pressMouseX;
            this.pressMouseY = pressMouseY;
            this.planeOrigin = planeOrigin;
            this.planeNormal = planeNormal;
            this.axisU = axisU;
            this.axisV = axisV;
            this.startHitU = startHitU;
            this.startHitV = startHitV;
            this.origU = this.curU = origU;
            this.origV = this.curV = origV;
            this.origOx = this.origOy = this.origOz = 0f;
            this.curOx = this.curOy = this.curOz = 0f;
        }

        PlanarDrag(
                LiveCarriageFlowSnapshot.FreePlaceItem freePlace,
                double pressMouseX, double pressMouseY,
                Vec3 planeOrigin, Vec3 planeNormal, Vec3 axisU, Vec3 axisV,
                double startHitU, double startHitV,
                float origOx, float origOy, float origOz) {
            this.kind = iTrainsCarriageFlowPreview.PickKind.FREE_PLACE;
            this.sticker = null;
            this.freePlace = freePlace;
            this.stickerSurfaceOut = 0.0;
            this.pressMouseX = pressMouseX;
            this.pressMouseY = pressMouseY;
            this.planeOrigin = planeOrigin;
            this.planeNormal = planeNormal;
            this.axisU = axisU;
            this.axisV = axisV;
            this.startHitU = startHitU;
            this.startHitV = startHitV;
            this.origU = this.origV = this.curU = this.curV = 0f;
            this.origOx = this.curOx = origOx;
            this.origOy = this.curOy = origOy;
            this.origOz = this.curOz = origOz;
        }

        boolean changed() {
            if (kind == iTrainsCarriageFlowPreview.PickKind.STICKER) {
                return Math.abs(curU - origU) > 1e-4f || Math.abs(curV - origV) > 1e-4f;
            }
            return Math.abs(curOx - origOx) > 1e-4f
                    || Math.abs(curOy - origOy) > 1e-4f
                    || Math.abs(curOz - origOz) > 1e-4f;
        }
    }

    private @Nullable iTrainsCarriageFlowPreview preview;
    private @Nullable iTrainsCarriageFlowPreview exitingPreview;
    private int loadedEntityId = -1;
    private int loadedCarriageIndex = -1;
    private int loadedFingerprint = 0;
    private long lastPollMs = 0L;
    private boolean forceReload = false;

    private double switchStartedAt = Double.NEGATIVE_INFINITY;
    private double switchProgress = 1.0;
    private int switchStepDir = 0;
    private double switchSlideDist = 16.0;
    private float exitingShellVisibility = 1.0f;
    private float switchFromBaseScale = 0.0f;
    private float lastComputedBaseScale = 0.0f;

    private double yaw = 142.0;
    private double pitch = DEFAULT_PITCH;
    private double zoom = 1.0;
    private double panTrack = 0.0;
    private boolean cameraInitialized = false;

    private boolean resettingView = false;
    private double resetFromYaw, resetFromPitch, resetFromZoom, resetFromPan;
    private double resetTargetYaw, resetTargetPitch, resetTargetZoom;
    private double resetStartedAt = 0.0;

    private float shellVisibility = 1.0f;
    private float fromShell = 1.0f;
    private float targetShell = 1.0f;
    private double shellStartedAt = Double.NEGATIVE_INFINITY;

    private boolean draggingRotate = false;
    private boolean draggingPanTrack = false;
    private @Nullable PlanarDrag activeDrag;
    private int viewX, viewY, viewW, viewH;
    private boolean visibleThisFrame = false;
    private @Nullable Matrix4f lastModelTransform;
    private @Nullable Matrix4f lastRotationScaleMatrix;
    private @Nullable iTrainsCarriageFlowPreview.PickResult hoveredHit;
    private @Nullable iTrainsCarriageFlowEditPopup activePopup;

    private static double nowSeconds() {
        return System.nanoTime() / 1_000_000_000.0;
    }

    private static boolean isCtrlHeld() {
        if (Screen.hasControlDown()) return true;
        long window = Minecraft.getInstance().getWindow().getWindow();
        return InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_CONTROL)
                || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_CONTROL);
    }

    /** Returns true if the current carriage is an assembled dynamic carriage with a live CarriageFlow preview. */
    public boolean ensureLoaded(iTrainsPaneContext ctx) {
        if (!ctx.isAssembledTrain() || !ModList.get().isLoaded("create") || CarriageFlowPreview.shader == null) {
            unload();
            return false;
        }
        int entityId = ctx.draft().carrierEntityId;
        if (entityId < 0) {
            unload();
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            unload();
            return false;
        }

        if (preview != null && activeDrag == null) {
            preview.checkAsyncDecalDownloads();
        }

        boolean entityChanged = entityId != loadedEntityId;
        boolean shouldRebuild = entityChanged || preview == null || (forceReload && activeDrag == null);

        long nowMs = System.currentTimeMillis();
        if (!shouldRebuild && activeDrag == null && nowMs - lastPollMs >= FINGERPRINT_POLL_MS) {
            lastPollMs = nowMs;
            int fp = HexieBridges.createPanel().liveCarriageFlowFingerprint(mc.level, entityId);
            if (fp == 0) {
                unload();
                return false;
            }
            if (fp != loadedFingerprint) {
                shouldRebuild = true;
            }
        }

        if (shouldRebuild) {
            forceReload = false;
            lastPollMs = nowMs;
            int carriageIdx = ctx.activeCarriageIndex();
            LiveCarriageFlowSnapshot snapshot = HexieBridges.createPanel().captureLiveCarriageFlow(mc.level, entityId);
            if (snapshot == null || snapshot.isEmpty()) {
                unload();
                return false;
            }
            iTrainsCarriageFlowPreview nextPreview;
            try {
                nextPreview = new iTrainsCarriageFlowPreview(snapshot);
            } catch (RuntimeException ignored) {
                unload();
                return false;
            }

            boolean isCarriageSwitch = entityChanged && preview != null
                    && loadedCarriageIndex >= 0 && carriageIdx != loadedCarriageIndex;

            if (isCarriageSwitch) {
                clearExitingPreview();
                this.exitingPreview = this.preview;
                this.exitingShellVisibility = this.shellVisibility;
                this.switchStepDir = Integer.compare(carriageIdx, loadedCarriageIndex);
                if (this.switchStepDir == 0) this.switchStepDir = 1;
                this.switchSlideDist = Math.max(8.0, (exitingPreview.longSpan() + nextPreview.longSpan()) * 0.5 + 3.0);
                this.switchFromBaseScale = lastComputedBaseScale > 0.0f ? lastComputedBaseScale : 0.0f;
                this.switchStartedAt = nowSeconds();
                this.switchProgress = 0.0;
                this.panTrack = 0.0;
                this.resettingView = false;
                if (exitingPreview.alongX() != nextPreview.alongX()) {
                    this.yaw += 90.0;
                }
            } else {
                clearExitingPreview();
                if (preview != null) {
                    preview.close();
                }
                this.switchStartedAt = Double.NEGATIVE_INFINITY;
                this.switchProgress = 1.0;
            }

            this.preview = nextPreview;
            this.loadedEntityId = entityId;
            this.loadedCarriageIndex = carriageIdx;
            this.loadedFingerprint = snapshot.contentHash();
            this.activePopup = null;
            this.activeDrag = null;
            this.hoveredHit = null;
            if (!isCarriageSwitch && (entityChanged || !cameraInitialized)) {
                resetCameraImmediate();
            }
        }
        return preview != null;
    }

    private void clearExitingPreview() {
        if (exitingPreview != null) {
            exitingPreview.close();
            exitingPreview = null;
        }
    }

    private boolean isSwitching() {
        return exitingPreview != null && switchProgress < 1.0;
    }

    public void markDirty() {
        this.forceReload = true;
        this.lastPollMs = 0L;
    }

    public boolean hasOpenPopup() {
        return activePopup != null;
    }

    public void dismissPopup() {
        this.activePopup = null;
    }

    public void onWindowMoved(int dx, int dy) {
        if (activePopup != null) {
            activePopup.translate(dx, dy);
        }
    }

    public void clearFrameState() {
        this.visibleThisFrame = false;
        this.hoveredHit = null;
        this.lastModelTransform = null;
        this.lastRotationScaleMatrix = null;
    }

    private double defaultYaw() {
        return preview != null && preview.alongX() ? 232.0 : 142.0;
    }

    private double maxTrackPan() {
        if (preview == null) return 6.0;
        double longSpan = preview.alongX() ? preview.width() : preview.length();
        return Math.max(3.0, longSpan * 0.6);
    }

    private void resetCameraImmediate() {
        this.yaw = defaultYaw();
        this.pitch = DEFAULT_PITCH;
        this.zoom = 1.0;
        this.panTrack = 0.0;
        this.resettingView = false;
        this.cameraInitialized = true;
    }

    private void startSmoothReset() {
        this.resetFromYaw = this.yaw;
        this.resetFromPitch = this.pitch;
        this.resetFromZoom = this.zoom;
        this.resetFromPan = this.panTrack;
        double targetY = defaultYaw();
        double diff = Mth.wrapDegrees(targetY - this.yaw);
        this.resetTargetYaw = this.yaw + diff;
        this.resetTargetPitch = DEFAULT_PITCH;
        this.resetTargetZoom = 1.0;
        this.resetStartedAt = nowSeconds();
        this.resettingView = true;
    }

    private void toggleShell() {
        animate();
        this.fromShell = this.shellVisibility;
        this.targetShell = this.targetShell > 0.5f ? 0.0f : 1.0f;
        this.shellStartedAt = nowSeconds();
        this.activePopup = null;
        this.activeDrag = null;
        this.hoveredHit = null;
        playClickSound();
    }

    private void animate() {
        double now = nowSeconds();
        if (Double.isFinite(shellStartedAt)) {
            double t = CarriageFlowLayout.ease((now - shellStartedAt) / SHELL_ANIM_SECONDS);
            shellVisibility = (float) (fromShell + (targetShell - fromShell) * t);
            if (t >= 1.0) {
                shellVisibility = targetShell;
                shellStartedAt = Double.NEGATIVE_INFINITY;
            }
        }
        if (resettingView) {
            double t = CarriageFlowLayout.ease((now - resetStartedAt) / RESET_ANIM_SECONDS);
            yaw = resetFromYaw + (resetTargetYaw - resetFromYaw) * t;
            pitch = resetFromPitch + (resetTargetPitch - resetFromPitch) * t;
            zoom = resetFromZoom + (resetTargetZoom - resetFromZoom) * t;
            panTrack = resetFromPan * (1.0 - t);
            if (t >= 1.0) {
                yaw = defaultYaw();
                pitch = DEFAULT_PITCH;
                zoom = 1.0;
                panTrack = 0.0;
                resettingView = false;
            }
        }
        if (Double.isFinite(switchStartedAt)) {
            double rawT = (now - switchStartedAt) / SWITCH_ANIM_SECONDS;
            switchProgress = CarriageFlowLayout.ease(rawT);
            if (rawT >= 1.0) {
                switchProgress = 1.0;
                switchStartedAt = Double.NEGATIVE_INFINITY;
                clearExitingPreview();
            }
        }
    }

    public void render(GuiGraphics gui, iTrainsPaneContext ctx, int x, int y, int w, int h, int mouseX, int mouseY) {
        this.viewX = x;
        this.viewY = y;
        this.viewW = w;
        this.viewH = h;
        this.visibleThisFrame = preview != null && w > 24 && h > 24;
        this.hoveredHit = null;
        this.lastModelTransform = null;
        this.lastRotationScaleMatrix = null;
        if (!visibleThisFrame) return;

        animate();

        gui.fill(x + 1, y + 1, x + w + 1, y + h + 1, 0x22000000);
        gui.fillGradient(x, y, x + w, y + h, 0xFF1C2736, 0xFF2B3D54);
        gui.fillGradient(x + 1, y + (h * 2) / 3, x + w - 1, y + h - 1, 0x00121C29, 0x44101925);
        gui.renderOutline(x, y, w, h, 0xFF6B819E);
        gui.hLine(x + 1, x + w - 2, y + 1, 0x33FFFFFF);

        float targetBaseScale = computeBaseScale(preview, w, h);
        boolean switching = isSwitching();
        float effectiveBaseScale = (switching && switchFromBaseScale > 0.0f)
                ? Mth.lerp((float) switchProgress, switchFromBaseScale, targetBaseScale)
                : targetBaseScale;
        this.lastComputedBaseScale = effectiveBaseScale;
        float scale = (float) (effectiveBaseScale * zoom);
        float centerX = x + w / 2.0f;
        float centerY = y + h * 0.50f;

        Matrix4f rotScale = new Matrix4f()
                .scale(scale, -scale, scale)
                .rotateX((float) Math.toRadians(pitch))
                .rotateY((float) Math.toRadians(yaw));
        this.lastRotationScaleMatrix = rotScale;

        float panX = preview.alongX() ? (float) panTrack : 0.0f;
        float panZ = preview.alongX() ? 0.0f : (float) panTrack;
        float centerOffsetY = preview.hasRails()
                ? -(preview.height() - 0.5f) / 2.0f
                : -preview.height() / 2.0f;

        Matrix4f railTransform = new Matrix4f(gui.pose().last().pose())
                .translate(centerX, centerY, 220.0f)
                .mul(rotScale)
                .translate(-preview.width() / 2.0f + panX, centerOffsetY, -preview.length() / 2.0f + panZ);
        this.lastModelTransform = railTransform;

        gui.flush();
        gui.enableScissor(x + 1, y + 1, x + w - 1, y + h - 1);
        setupStudioLighting();
        try {
            if (preview.hasRails()) {
                preview.renderRails(railTransform, 0.92f);
            } else if (switching && exitingPreview != null && exitingPreview.hasRails()) {
                exitingPreview.renderRails(buildAlignedTransform(gui.pose().last().pose(), rotScale,
                        centerX, centerY, exitingPreview, preview, 0.0, centerOffsetY), 0.92f);
            }

            if (switching && exitingPreview != null) {
                Vector3f trackVec = preview.alongX() ? new Vector3f(1, 0, 0) : new Vector3f(0, 0, 1);
                rotScale.transformDirection(trackVec);
                double rightTrackDir = trackVec.x >= 0.0f ? 1.0 : -1.0;
                double enterStart = switchStepDir * rightTrackDir * switchSlideDist;
                double newOffset = enterStart * (1.0 - switchProgress);
                double oldOffset = -enterStart * switchProgress;
                float newOpacity = Mth.clamp((float) (switchProgress * 1.5), 0.0f, 1.0f);
                float oldOpacity = Mth.clamp((float) ((1.0 - switchProgress) * 1.4), 0.0f, 1.0f);

                Matrix4f exitTransform = buildAlignedTransform(gui.pose().last().pose(), rotScale,
                        centerX, centerY, exitingPreview, preview, panTrack + oldOffset, centerOffsetY);
                exitingPreview.renderBody(exitTransform, oldOpacity, exitingShellVisibility);

                Matrix4f enterTransform = new Matrix4f(railTransform).translate(
                        preview.alongX() ? (float) newOffset : 0.0f,
                        0.0f,
                        preview.alongX() ? 0.0f : (float) newOffset);
                preview.renderBody(enterTransform, newOpacity, shellVisibility);
            } else {
                preview.renderBody(railTransform, 1.0f, shellVisibility);
            }
        } finally {
            Lighting.setupFor3DItems();
        }

        boolean pointerInView = mouseX >= x + 1 && mouseX < x + w - 1 && mouseY >= y + 1 && mouseY < y + h - 1;
        boolean shellSettled = shellVisibility > 0.99f || shellVisibility < 0.01f;
        if (activeDrag != null) {
            renderActiveDragGuides(railTransform, activeDrag);
        } else if (!switching && pointerInView && !draggingRotate && !draggingPanTrack && !ctx.isColorPickerOpen()
                && activePopup == null && controlAt(mouseX, mouseY) < 0 && shellSettled) {
            hoveredHit = preview.pick(railTransform, mouseX, mouseY, shellVisibility > 0.5f,
                    ctx.draft().visibleCategoryMask);
            if (hoveredHit != null) {
                renderHoverHighlight(railTransform, hoveredHit);
            }
        }

        gui.flush();
        gui.disableScissor();

        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        renderOverlayControls(gui, ctx.font(), mouseX, mouseY);
    }

    private void renderHoverHighlight(Matrix4f matrix, iTrainsCarriageFlowPreview.PickResult hit) {
        if (hit.kind() == iTrainsCarriageFlowPreview.PickKind.STICKER && hit.stickerLoop() != null) {
            drawLoop(matrix, hit.stickerLoop(), COLOR_DRAG_OUTLINE);
        } else if (hit.kind() == iTrainsCarriageFlowPreview.PickKind.FREE_PLACE && hit.outline() != null) {
            drawOutline(matrix, hit.outline(), COLOR_DRAG_OUTLINE);
        } else if (hit.outline() != null) {
            drawOutline(matrix, hit.outline(), COLOR_EDIT_OUTLINE);
        }
    }

    private void renderActiveDragGuides(Matrix4f matrix, PlanarDrag drag) {
        if (preview == null) return;
        Vec3 center;
        if (drag.kind == iTrainsCarriageFlowPreview.PickKind.STICKER && drag.sticker != null) {
            List<Vec3> loop = preview.buildStickerOutlineLoop(drag.sticker, drag.curU, drag.curV, drag.stickerSurfaceOut);
            drawLoop(matrix, loop, COLOR_DRAG_ACTIVE);
            center = StickerPlaneMath.unproject(
                    drag.sticker.normAnchorPos(), drag.sticker.entry().facing(),
                    drag.curU, drag.curV, drag.stickerSurfaceOut + 0.008);
        } else if (drag.freePlace != null) {
            VoxelShape box = Shapes.create(preview.freePlaceWorldBox(drag.freePlace));
            drawOutline(matrix, box, COLOR_DRAG_ACTIVE);
            center = Vec3.atCenterOf(drag.freePlace.normPos()).add(drag.curOx, drag.curOy, drag.curOz);
        } else {
            return;
        }
        double arm = 1.6;
        try (ByteBufferBuilder memory = new ByteBufferBuilder(512)) {
            BufferBuilder lines = new BufferBuilder(memory, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            Vec3 u0 = center.subtract(drag.axisU.scale(arm));
            Vec3 u1 = center.add(drag.axisU.scale(arm));
            Vec3 v0 = center.subtract(drag.axisV.scale(arm));
            Vec3 v1 = center.add(drag.axisV.scale(arm));
            addLine(lines, matrix, u0, u1, COLOR_PLANE_AXIS);
            addLine(lines, matrix, v0, v1, COLOR_PLANE_AXIS);
            var mesh = lines.build();
            if (mesh != null) {
                RenderSystem.disableDepthTest();
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                BufferUploader.drawWithShader(mesh);
            }
        }
    }

    private void renderOverlayControls(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        int hoveredCtrl = (activePopup == null && activeDrag == null) ? controlAt(mouseX, mouseY) : -1;

        int shellBtnX = shellButtonX();
        int btnY = controlButtonY();
        boolean shellHidden = targetShell < 0.5f;
        drawMiniControl(gui, shellBtnX, btnY, hoveredCtrl == 0, shellHidden,
                preview != null && preview.hasShellBlocks(),
                shellHidden ? ICON_SHELL_SHOW : ICON_SHELL_HIDE);

        int resetBtnX = resetButtonX();
        drawMiniControl(gui, resetBtnX, btnY, hoveredCtrl == 1, false, true, ICON_RESET);

        String hudStr;
        int hudBg;
        int hudTextColor;
        if (activeDrag != null) {
            boolean fine = isCtrlHeld();
            String unitStr = fine
                    ? Component.translatable("gui.hexie.itrains.overview.carriage_flow.step_fine").getString()
                    : Component.translatable("gui.hexie.itrains.overview.carriage_flow.step_coarse").getString();
            String deltaStr = fine
                    ? String.format(Locale.ROOT, "Δ %.1fmm, %.1fmm",
                            activeDrag.lastDeltaU * 1000.0f, activeDrag.lastDeltaV * 1000.0f)
                    : String.format(Locale.ROOT, "Δ %.2fm, %.2fm",
                            activeDrag.lastDeltaU, activeDrag.lastDeltaV);
            hudStr = unitStr + " · " + deltaStr;
            hudBg = 0xCC102A24;
            hudTextColor = 0xFF8CFFB8;
        } else {
            String key = (preview != null && preview.hasDraggableItems())
                    ? "gui.hexie.itrains.overview.carriage_flow.hint_drag"
                    : "gui.hexie.itrains.overview.carriage_flow.hint";
            hudStr = Component.translatable(key).getString();
            hudBg = 0x80101A28;
            hudTextColor = 0xD8DCEBFF;
        }
        int maxHintW = Math.max(30, viewW - 10);
        String clipped = AquaTheme.trimText(font, hudStr, maxHintW);
        int hintW = AquaTheme.textWidth(font, clipped) + 8;
        int hx = viewX + 4;
        int hy = viewY + viewH - 13;
        gui.fill(hx, hy, hx + hintW, hy + 10, hudBg);
        AquaTheme.drawText(gui, font, clipped, hx + 4, hy + 1, hudTextColor);
    }

    private static void drawMiniControl(
            GuiGraphics gui,
            int x,
            int y,
            boolean hovered,
            boolean activeToggle,
            boolean enabled,
            String[] icon) {
        int topColor;
        int botColor;
        int borderColor;
        int iconColor;
        if (!enabled) {
            topColor = 0x99354354;
            botColor = 0x99273240;
            borderColor = 0xAA56667A;
            iconColor = 0xFF7B8B9E;
        } else if (activeToggle) {
            topColor = hovered ? 0xEE6AC0FF : 0xEE4FA9F5;
            botColor = hovered ? 0xEE2C7DE5 : 0xEE1D68CE;
            borderColor = 0xFF9AD4FF;
            iconColor = 0xFFFFFFFF;
        } else {
            topColor = hovered ? 0xF2F7FBFF : 0xDCE8EFF8;
            botColor = hovered ? 0xF2DAE6F5 : 0xDCCCD8E8;
            borderColor = hovered ? AquaTheme.AQUA_BLUE : 0xFF758AA6;
            iconColor = hovered ? AquaTheme.TEXT_HEADER_NAVY : 0xFF2C3B50;
        }
        gui.fillGradient(x, y, x + CTRL_SIZE, y + CTRL_SIZE, topColor, botColor);
        gui.renderOutline(x, y, CTRL_SIZE, CTRL_SIZE, borderColor);
        gui.hLine(x + 1, x + CTRL_SIZE - 2, y + 1, 0x55FFFFFF);
        drawPixelIcon(gui, icon, x + 4, y + 4, iconColor);
    }

    private static void drawPixelIcon(GuiGraphics gui, String[] icon, int x, int y, int color) {
        for (int row = 0; row < icon.length; row++) {
            String line = icon[row];
            for (int col = 0; col < line.length(); col++) {
                if (line.charAt(col) == '#') {
                    gui.fill(x + col, y + row, x + col + 1, y + row + 1, color);
                }
            }
        }
    }

    public void renderOverlay(GuiGraphics gui, iTrainsPaneContext ctx, int mouseX, int mouseY) {
        if (activePopup != null) {
            activePopup.render(gui, ctx.font(), mouseX, mouseY);
            return;
        }
        if (!visibleThisFrame || ctx.isColorPickerOpen() || draggingRotate || draggingPanTrack || activeDrag != null) {
            return;
        }

        int ctrl = controlAt(mouseX, mouseY);
        if (ctrl == 0) {
            Component tip = Component.translatable(targetShell > 0.5f
                    ? "gui.hexie.itrains.overview.carriage_flow.hide_shell"
                    : "gui.hexie.itrains.overview.carriage_flow.show_shell");
            gui.renderTooltip(ctx.font(), tip, mouseX, mouseY);
            return;
        }
        if (ctrl == 1) {
            gui.renderTooltip(ctx.font(), Component.translatable("gui.hexie.itrains.overview.carriage_flow.reset_view"),
                    mouseX, mouseY);
            return;
        }
        if (hoveredHit != null) {
            Component tip = switch (hoveredHit.kind()) {
                case STICKER -> {
                    boolean win = hoveredHit.sticker() != null && hoveredHit.sticker().entry().mode() == StickerMode.WINDOW;
                    yield Component.translatable(win
                            ? "gui.hexie.itrains.overview.carriage_flow.sticker_window_hint"
                            : "gui.hexie.itrains.overview.carriage_flow.sticker_decal_hint");
                }
                case FREE_PLACE -> Component.translatable("gui.hexie.itrains.overview.carriage_flow.freeplace_hint");
                case EDITABLE_BLOCK -> Component.translatable("gui.hexie.itrains.overview.carriage_flow.part_hint",
                        hoveredHit.rootState().getBlock().getName(), hoveredHit.categories().size());
            };
            gui.renderTooltip(ctx.font(), tip, mouseX, mouseY);
        }
    }

    public boolean mouseClicked(iTrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        if (activePopup != null) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && activePopup.contains(mouseX, mouseY)) {
                iTrainsCategory chosen = activePopup.clickAt(mouseX, mouseY);
                if (chosen != null) {
                    activePopup = null;
                    playClickSound();
                    ctx.jumpToCategory(chosen);
                }
                return true;
            }
            activePopup = null;
            if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && isInsideViewport(mouseX, mouseY)) {
                startRotateDrag();
                return true;
            }
            if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && isInsideViewport(mouseX, mouseY)) {
                startTrackPanDrag();
                return true;
            }
            return true;
        }

        if (!visibleThisFrame || !isInsideViewport(mouseX, mouseY)) return false;

        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            startRotateDrag();
            return true;
        }

        if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE) {
            startTrackPanDrag();
            return true;
        }

        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;

        int ctrl = controlAt(mouseX, mouseY);
        if (ctrl == 0) {
            if (preview != null && preview.hasShellBlocks()) {
                toggleShell();
            }
            return true;
        }
        if (ctrl == 1) {
            startSmoothReset();
            playClickSound();
            return true;
        }

        if (!isSwitching() && preview != null && lastModelTransform != null
                && (shellVisibility > 0.99f || shellVisibility < 0.01f)) {
            iTrainsCarriageFlowPreview.PickResult hit = preview.pick(lastModelTransform, mouseX, mouseY,
                    shellVisibility > 0.5f, ctx.draft().visibleCategoryMask);
            if (hit == null) return false;

            if (hit.kind() == iTrainsCarriageFlowPreview.PickKind.STICKER && hit.sticker() != null) {
                return beginStickerPlanarDrag(hit.sticker(), hit.stickerSurfaceOut(), mouseX, mouseY);
            }
            if (hit.kind() == iTrainsCarriageFlowPreview.PickKind.FREE_PLACE && hit.freePlace() != null) {
                return beginFreePlacePlanarDrag(hit.freePlace(), mouseX, mouseY);
            }
            if (!hit.categories().isEmpty() && hit.rootState() != null) {
                Minecraft mc = Minecraft.getInstance();
                int sw = mc.screen != null ? mc.screen.width : (ctx.leftPos() + ctx.contentW() + 140);
                int sh = mc.screen != null ? mc.screen.height : (ctx.topPos() + ctx.contentH() + 100);
                this.activePopup = new iTrainsCarriageFlowEditPopup(
                        ctx.font(), ctx.draft(), hit.rootState(), hit.categories(),
                        (int) Math.round(mouseX), (int) Math.round(mouseY), sw, sh);
                playClickSound();
                return true;
            }
        }
        return false;
    }

    private boolean beginStickerPlanarDrag(LiveCarriageFlowSnapshot.StickerItem item, double surfOut,
            double mouseX, double mouseY) {
        if (preview == null || lastModelTransform == null) return false;
        Direction facing = item.entry().facing();
        Vec3 normal = StickerPlaneMath.outward(facing);
        Vec3 axisU = StickerPlaneMath.axisU(facing);
        Vec3 axisV = StickerPlaneMath.axisV(facing);
        Vec3 planeOrigin = StickerPlaneMath.faceCenter(item.normAnchorPos(), facing).add(normal.scale(surfOut));
        StickerPlaneMath.UV startUv = intersectScreenRayPlane(lastModelTransform, mouseX, mouseY, planeOrigin, normal, axisU, axisV);
        if (startUv == null) return false;
        float[] off = preview.effectiveStickerOffset(item);
        this.activeDrag = new PlanarDrag(
                item, surfOut, mouseX, mouseY, planeOrigin, normal, axisU, axisV,
                startUv.u(), startUv.v(), off[0], off[1]);
        this.hoveredHit = null;
        return true;
    }

    private boolean beginFreePlacePlanarDrag(LiveCarriageFlowSnapshot.FreePlaceItem item, double mouseX, double mouseY) {
        if (preview == null || lastModelTransform == null) return false;
        Direction planeDir = item.planeNormal();
        Vec3 normal = StickerPlaneMath.outward(planeDir);
        Vec3 axisU = StickerPlaneMath.axisU(planeDir);
        Vec3 axisV = StickerPlaneMath.axisV(planeDir);
        float[] off = preview.effectiveFreePlaceOffset(item);
        Vec3 planeOrigin = Vec3.atCenterOf(item.normPos()).add(off[0], off[1], off[2]);
        StickerPlaneMath.UV startUv = intersectScreenRayPlane(lastModelTransform, mouseX, mouseY, planeOrigin, normal, axisU, axisV);
        if (startUv == null) return false;
        this.activeDrag = new PlanarDrag(
                item, mouseX, mouseY, planeOrigin, normal, axisU, axisV,
                startUv.u(), startUv.v(), off[0], off[1], off[2]);
        this.hoveredHit = null;
        return true;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && draggingRotate) {
            resettingView = false;
            yaw += dragX * 0.65;
            pitch = Mth.clamp(pitch + dragY * 0.55, MIN_PITCH, MAX_PITCH);
            hoveredHit = null;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && draggingPanTrack && preview != null && lastRotationScaleMatrix != null) {
            resettingView = false;
            Vector3f trackAxis = preview.alongX() ? new Vector3f(1, 0, 0) : new Vector3f(0, 0, 1);
            lastRotationScaleMatrix.transformDirection(trackAxis);
            double lenSq = (double) trackAxis.x * trackAxis.x + (double) trackAxis.y * trackAxis.y;
            if (lenSq > 1e-6) {
                double deltaBlocks = (dragX * trackAxis.x + dragY * trackAxis.y) / lenSq;
                double limit = maxTrackPan();
                panTrack = Mth.clamp(panTrack + deltaBlocks, -limit, limit);
            }
            hoveredHit = null;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && activeDrag != null && preview != null && lastModelTransform != null) {
            if (!activeDrag.moved) {
                double distSq = Math.pow(mouseX - activeDrag.pressMouseX, 2) + Math.pow(mouseY - activeDrag.pressMouseY, 2);
                if (distSq < DRAG_START_SLOP_PX * DRAG_START_SLOP_PX) return true;
                activeDrag.moved = true;
            }
            updateActivePlanarDrag(mouseX, mouseY);
            return true;
        }
        return false;
    }

    private void updateActivePlanarDrag(double mouseX, double mouseY) {
        if (activeDrag == null || preview == null || lastModelTransform == null) return;
        StickerPlaneMath.UV curUv = intersectScreenRayPlane(
                lastModelTransform, mouseX, mouseY,
                activeDrag.planeOrigin, activeDrag.planeNormal, activeDrag.axisU, activeDrag.axisV);
        if (curUv == null) return;

        boolean fine = isCtrlHeld();
        float step = fine ? STEP_FINE_PX_M : STEP_COARSE_M;
        float rawDu = (float) (curUv.u() - activeDrag.startHitU);
        float rawDv = (float) (curUv.v() - activeDrag.startHitV);
        float snapDu = Math.round(rawDu / step) * step;
        float snapDv = Math.round(rawDv / step) * step;
        activeDrag.lastFineMode = fine;

        if (activeDrag.kind == iTrainsCarriageFlowPreview.PickKind.STICKER && activeDrag.sticker != null) {
            float maxOff = DecalStickerParams.MAX_OFFSET;
            float nextU = Mth.clamp(activeDrag.origU + snapDu, -maxOff, maxOff);
            float nextV = Mth.clamp(activeDrag.origV + snapDv, -maxOff, maxOff);
            activeDrag.lastDeltaU = nextU - activeDrag.origU;
            activeDrag.lastDeltaV = nextV - activeDrag.origV;
            if (Math.abs(nextU - activeDrag.curU) > 1e-4f || Math.abs(nextV - activeDrag.curV) > 1e-4f) {
                activeDrag.curU = nextU;
                activeDrag.curV = nextV;
                preview.setStickerOverride(activeDrag.sticker.entry().id(), nextU, nextV);
            }
        } else if (activeDrag.freePlace != null) {
            Vec3 delta3d = activeDrag.axisU.scale(snapDu).add(activeDrag.axisV.scale(snapDv));
            float nextOx = Mth.clamp((float) (activeDrag.origOx + delta3d.x), -FreePlaceConfig.MAX_OFFSET, FreePlaceConfig.MAX_OFFSET);
            float nextOy = Mth.clamp((float) (activeDrag.origOy + delta3d.y), -FreePlaceConfig.MAX_OFFSET, FreePlaceConfig.MAX_OFFSET);
            float nextOz = Mth.clamp((float) (activeDrag.origOz + delta3d.z), -FreePlaceConfig.MAX_OFFSET, FreePlaceConfig.MAX_OFFSET);
            Vec3 actualDelta = new Vec3(nextOx - activeDrag.origOx, nextOy - activeDrag.origOy, nextOz - activeDrag.origOz);
            activeDrag.lastDeltaU = (float) actualDelta.dot(activeDrag.axisU);
            activeDrag.lastDeltaV = (float) actualDelta.dot(activeDrag.axisV);
            if (Math.abs(nextOx - activeDrag.curOx) > 1e-4f
                    || Math.abs(nextOy - activeDrag.curOy) > 1e-4f
                    || Math.abs(nextOz - activeDrag.curOz) > 1e-4f) {
                activeDrag.curOx = nextOx;
                activeDrag.curOy = nextOy;
                activeDrag.curOz = nextOz;
                preview.setFreePlaceOverride(activeDrag.freePlace.rawPos(), nextOx, nextOy, nextOz);
            }
        }
    }

    public boolean mouseReleased(iTrainsPaneContext ctx, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && draggingRotate) {
            draggingRotate = false;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && draggingPanTrack) {
            draggingPanTrack = false;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && activeDrag != null) {
            PlanarDrag finished = activeDrag;
            activeDrag = null;
            if (finished.moved && finished.changed() && loadedEntityId >= 0) {
                if (finished.kind == iTrainsCarriageFlowPreview.PickKind.STICKER && finished.sticker != null) {
                    HexieBridges.createPanel().sendCarriageFlowStickerMove(
                            ctx.menuContainerId(), loadedEntityId,
                            finished.sticker.entry().id(), finished.curU, finished.curV);
                } else if (finished.freePlace != null) {
                    HexieBridges.createPanel().sendCarriageFlowFreePlaceMove(
                            ctx.menuContainerId(), loadedEntityId,
                            finished.freePlace.rawPos(), finished.curOx, finished.curOy, finished.curOz);
                }
                playClickSound();
            }
            return true;
        }
        return false;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (activePopup != null) return true;
        if (!visibleThisFrame || scrollY == 0.0 || !isInsideViewport(mouseX, mouseY)) return false;
        resettingView = false;
        double factor = scrollY > 0.0 ? 1.12 : (1.0 / 1.12);
        zoom = Mth.clamp(zoom * factor, MIN_ZOOM, MAX_ZOOM);
        return true;
    }

    public boolean keyPressed(int keyCode) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (activeDrag != null) {
                cancelActiveDrag();
                return true;
            }
            if (activePopup != null) {
                activePopup = null;
                return true;
            }
        }
        return false;
    }

    private void cancelActiveDrag() {
        if (activeDrag == null) return;
        if (preview != null) {
            if (activeDrag.kind == iTrainsCarriageFlowPreview.PickKind.STICKER && activeDrag.sticker != null) {
                preview.setStickerOverride(activeDrag.sticker.entry().id(), activeDrag.origU, activeDrag.origV);
            } else if (activeDrag.freePlace != null) {
                preview.setFreePlaceOverride(activeDrag.freePlace.rawPos(), activeDrag.origOx, activeDrag.origOy, activeDrag.origOz);
            }
        }
        activeDrag = null;
    }

    private static @Nullable StickerPlaneMath.UV intersectScreenRayPlane(
            Matrix4f modelTransform,
            double mouseX, double mouseY,
            Vec3 planeOrigin, Vec3 planeNormal, Vec3 axisU, Vec3 axisV) {
        Matrix4f inverse;
        try {
            inverse = new Matrix4f(modelTransform).invert();
        } catch (RuntimeException ignored) {
            return null;
        }
        Vector3f a = inverse.transformPosition(new Vector3f((float) mouseX, (float) mouseY, 2000));
        Vector3f b = inverse.transformPosition(new Vector3f((float) mouseX, (float) mouseY, -2000));
        Vec3 start = new Vec3(a.x, a.y, a.z);
        Vec3 dir = new Vec3(b.x - a.x, b.y - a.y, b.z - a.z);
        double denom = dir.dot(planeNormal);
        if (Math.abs(denom) < 1e-6) return null;
        double t = planeOrigin.subtract(start).dot(planeNormal) / denom;
        Vec3 hit = start.add(dir.scale(t));
        Vec3 rel = hit.subtract(planeOrigin);
        return new StickerPlaneMath.UV(rel.dot(axisU), rel.dot(axisV));
    }

    public boolean isInsideViewport(double mouseX, double mouseY) {
        return visibleThisFrame
                && mouseX >= viewX && mouseX < viewX + viewW
                && mouseY >= viewY && mouseY < viewY + viewH;
    }

    private void startRotateDrag() {
        this.draggingRotate = true;
        this.draggingPanTrack = false;
        this.resettingView = false;
        this.activePopup = null;
        this.hoveredHit = null;
    }

    private void startTrackPanDrag() {
        this.draggingPanTrack = true;
        this.draggingRotate = false;
        this.resettingView = false;
        this.activePopup = null;
        this.hoveredHit = null;
    }

    private int controlButtonY() {
        return viewY + 4;
    }

    private int resetButtonX() {
        return viewX + viewW - CTRL_SIZE - 4;
    }

    private int shellButtonX() {
        return resetButtonX() - CTRL_SIZE - CTRL_GAP;
    }

    private int controlAt(double mx, double my) {
        int by = controlButtonY();
        if (my < by || my >= by + CTRL_SIZE) return -1;
        int sx = shellButtonX();
        if (mx >= sx && mx < sx + CTRL_SIZE) return 0;
        int rx = resetButtonX();
        if (mx >= rx && mx < rx + CTRL_SIZE) return 1;
        return -1;
    }

    private static void drawOutline(Matrix4f matrix, VoxelShape shape, int argb) {
        try (ByteBufferBuilder memory = new ByteBufferBuilder(2048)) {
            BufferBuilder lines = new BufferBuilder(memory, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            shape.forAllEdges((x1, y1, z1, x2, y2, z2) -> {
                lines.addVertex(matrix, (float) x1, (float) y1, (float) z1).setColor(argb);
                lines.addVertex(matrix, (float) x2, (float) y2, (float) z2).setColor(argb);
            });
            var mesh = lines.build();
            if (mesh != null) {
                RenderSystem.disableDepthTest();
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                BufferUploader.drawWithShader(mesh);
            }
        }
    }

    private static void drawLoop(Matrix4f matrix, List<Vec3> loop, int argb) {
        if (loop.size() < 2) return;
        try (ByteBufferBuilder memory = new ByteBufferBuilder(512)) {
            BufferBuilder lines = new BufferBuilder(memory, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            for (int i = 0; i < loop.size(); i++) {
                Vec3 p0 = loop.get(i);
                Vec3 p1 = loop.get((i + 1) % loop.size());
                addLine(lines, matrix, p0, p1, argb);
            }
            var mesh = lines.build();
            if (mesh != null) {
                RenderSystem.disableDepthTest();
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                BufferUploader.drawWithShader(mesh);
            }
        }
    }

    private static void addLine(BufferBuilder lines, Matrix4f matrix, Vec3 p0, Vec3 p1, int argb) {
        lines.addVertex(matrix, (float) p0.x, (float) p0.y, (float) p0.z).setColor(argb);
        lines.addVertex(matrix, (float) p1.x, (float) p1.y, (float) p1.z).setColor(argb);
    }

    private static void playClickSound() {
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
    }

    private void setupStudioLighting() {
        float invYawRad = (float) Math.toRadians(-yaw);
        Vector3f keyLight = new Vector3f(-0.35f, 0.78f, 0.68f).normalize().rotateY(invYawRad);
        Vector3f fillLight = new Vector3f(0.45f, 0.55f, 0.20f).normalize().rotateY(invYawRad);
        RenderSystem.setShaderLights(keyLight, fillLight);
    }

    private static float computeBaseScale(iTrainsCarriageFlowPreview p, int w, int h) {
        float diagHoriz = (float) Math.hypot(p.width(), p.length());
        float fitW = (w - 18.0f) / Math.max(4.0f, diagHoriz * 0.88f);
        float fitH = (h - 18.0f) / Math.max(3.5f, (p.height() + (p.hasRails() ? 0.8f : 0.0f)) * 1.12f + diagHoriz * 0.36f);
        return Mth.clamp(Math.min(fitW, fitH), 3.0f, 18.0f);
    }

    private static Matrix4f buildAlignedTransform(
            Matrix4f guiPose,
            Matrix4f rotScale,
            float centerX,
            float centerY,
            iTrainsCarriageFlowPreview target,
            iTrainsCarriageFlowPreview reference,
            double trackOffset,
            float referenceCenterOffsetY) {
        boolean referenceAlongX = reference.alongX();
        float offsetY = (reference.hasRails() && target.hasRails())
                ? (referenceCenterOffsetY + (reference.bogeyRailY() - target.bogeyRailY()))
                : (target.hasRails() ? -(target.height() - 0.5f) / 2.0f : -target.height() / 2.0f);
        float refLat = referenceAlongX
                ? (reference.railCenterZ() - reference.length() / 2.0f)
                : (reference.railCenterX() - reference.width() / 2.0f);
        float tx = referenceAlongX ? (float) trackOffset : refLat;
        float tz = referenceAlongX ? refLat : (float) trackOffset;
        Matrix4f m = new Matrix4f(guiPose)
                .translate(centerX, centerY, 220.0f)
                .mul(rotScale)
                .translate(tx, 0.0f, tz);
        if (target.alongX() != referenceAlongX) {
            m.rotateY((float) (Math.PI * 0.5));
        }
        float pivotX = target.alongX() ? (target.width() / 2.0f) : target.railCenterX();
        float pivotZ = target.alongX() ? target.railCenterZ() : (target.length() / 2.0f);
        return m.translate(-pivotX, offsetY, -pivotZ);
    }

    private void unload() {
        clearExitingPreview();
        if (preview != null) {
            preview.close();
            preview = null;
        }
        loadedEntityId = -1;
        loadedCarriageIndex = -1;
        loadedFingerprint = 0;
        switchStartedAt = Double.NEGATIVE_INFINITY;
        switchProgress = 1.0;
        hoveredHit = null;
        activePopup = null;
        activeDrag = null;
        draggingRotate = false;
        draggingPanTrack = false;
        visibleThisFrame = false;
    }

    @Override
    public void close() {
        unload();
    }
}
