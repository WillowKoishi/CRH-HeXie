package willow.train.hexie.mc.neoforge1211.flow;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.flow.CarriageFlowCatalog;
import willow.train.hexie.flow.CarriageFlowNavigationState;
import willow.train.hexie.flow.CarriageFlowPreviewEmitter;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.Viewport3DRequest;

import static willow.train.hexie.flow.CarriageFlowPanBounds.BOTTOM;
import static willow.train.hexie.flow.CarriageFlowPanBounds.LEFT;
import static willow.train.hexie.flow.CarriageFlowPanBounds.RIGHT;
import static willow.train.hexie.flow.CarriageFlowPanBounds.TOP;

/**
 * Thin NeoForge 1.21.1 CarriageFlow scene renderer driving BOTH the top side-view consist strip AND
 * the main interactive 3D close-up showcase + parent-bound BE signage + Channel E golden hover
 * wireframe strictly through {@link CarriageFlowPreviewEmitter} and API-6 Channel D/E/B.
 */
final class CarriageFlowScene {
    private final CarriageFlowView view;

    CarriageFlowScene(CarriageFlowView view) {
        this.view = view;
    }

    static final ResourceLocation SLOT_TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/gui/container/creative_inventory/tab_items.png");
    static final int STRIP_Y = 17;
    static final int STRIP_HEIGHT = 18;
    private static final int CONTROL_X = 174, CONTROL_Y = 19, CONTROL_SIZE = 14, CONTROL_PITCH = 18;
    private static final double CAMERA_DISTANCE = 32.0;
    private static final double CAMERA_FOV_DEG = 45.0;

    private static final long STRIP_GROUP_ID_BASE = 0x43465300_00000001L;
    private static final long MAIN_RAIL_GROUP_ID = 0x43464D00_00000001L;
    private static final long MAIN_FOCUSED_GROUP_ID = 0x43464D00_00000002L;
    private static final long MAIN_NEIGHBOR_GROUP_ID_BASE = 0x43464D00_00000010L;

    float sceneScale, stripScale, trackOriginY;
    @Nullable CarriageFlowPreviewEmitter.PickHit hovered;
    final List<StripEntry> stripEntries = new ArrayList<>();

    private @Nullable Mat4 lastMainInvViewProj;
    private double lastFocusedOriginX, lastFocusedOriginY, lastFocusedOriginZ;
    private int lastFocusedModelIdx = -1;

    record StripEntry(long index, double left, double right) {}

    void clearPickState() {
        hovered = null;
        lastMainInvViewProj = null;
        lastFocusedModelIdx = -1;
    }

    void renderScene(GuiGraphics gui, int mouseX, int mouseY) {
        view.animateNavigation();
        // Stretch only the flat slot interior; preserve authentic vanilla window bevel, divider, and prefab slot frame.
        gui.blit(SLOT_TEXTURE, 8, 17, 162, 90, 9, 18, 16, 16, 256, 256);
        gui.blit(SLOT_TEXTURE, 173, 17, 16, 114, 4, 4, 1, 1, 256, 256);
        gui.blit(SLOT_TEXTURE, 8, 17, 162, 1, 8, 17, 18, 1, 256, 256);
        gui.blit(SLOT_TEXTURE, 8, 17, 1, 90, 8, 17, 1, 18, 256, 256);
        gui.blit(SLOT_TEXTURE, 169, 17, 1, 90, 25, 17, 1, 18, 256, 256);
        gui.blit(SLOT_TEXTURE, 8, BOTTOM, 162, 1, 8, 34, 18, 1, 256, 256);
        gui.blit(SLOT_TEXTURE, 8, 34, 162, 2, 8, 34, 18, 2, 256, 256);
        gui.blit(SLOT_TEXTURE, CarriageFlowSchematicSlot.SCHEMATIC_X - 1, CarriageFlowSchematicSlot.SCHEMATIC_Y - 1,
                8, 17, 18, 18);

        clearPickState();
        stripEntries.clear();
        if (view.layout == null || view.previews.isEmpty()) {
            renderControls(gui, mouseX, mouseY);
            return;
        }

        CarriageFlowNavigationState nav = view.navigation;
        long previewIndex = view.gestures.draggingStrip ? view.gestures.stripSelection : nav.selected();
        int guiLeft = view.host.getGuiLeft();
        int guiTop = view.host.getGuiTop();

        // 1. Top side-view consist strip rendered via API-6 Channel D (orthographic side camera).
        // yawDeg = +90.0 maps +Z -> +X (right), matching stripEntries, markerX, and dragStrip 1:1.
        // lookAtY = stripHalfH + 1/stripScale puts world Y=0 on rail baseline guiY=35 (STRIP_Y + STRIP_HEIGHT).
        gui.flush();
        int stripVpW = 160;
        int stripVpH = 16;
        double stripRadius = 81.0 / stripScale + view.maxLength / 2.0;
        long stripFirst = view.layout.floorIndex(nav.position() - stripRadius);
        long stripLast = view.layout.floorIndex(nav.position() + stripRadius) + 1;
        List<ActionGroupFrame> stripGroups = new ArrayList<>();
        long gid = STRIP_GROUP_ID_BASE;
        view.previews.get(view.layout.model(previewIndex)).appendRailGroup(stripGroups, gid++, -stripRadius, stripRadius);
        for (long index = stripFirst; index <= stripLast; index++) {
            int mi = view.layout.model(index);
            CarriageFlowCatalog.ModelSpec model = view.catalog.models().get(mi);
            double relZ = view.layout.center(index) - nav.position();
            double x = CarriageFlowView.WIDTH / 2.0 + relZ * stripScale;
            double half = model.length() * stripScale / 2.0;
            if (x + half < 8.0 || x - half > CarriageFlowView.WIDTH - 8.0) {
                continue;
            }
            view.previews.get(mi).appendCarriageGroups(
                    stripGroups, gid, -model.width() / 2.0, 0.0, relZ - model.length() / 2.0, 1.0f, 1.0f);
            gid += 2;
            stripEntries.add(new StripEntry(index, x - half, x + half));
        }
        double stripHalfH = stripVpH / (2.0 * stripScale);
        double stripLookAtY = stripHalfH + (1.0 / stripScale);
        Viewport3DRequest stripReq = new Viewport3DRequest(
                "carriage_flow_strip", Viewport3DRequest.Target.GUI_VIEWPORT,
                stripVpW, stripVpH, CAMERA_DISTANCE, 90.0, 0.0, CAMERA_FOV_DEG,
                new Vec(0.0, stripLookAtY, 0.0),
                Viewport3DRequest.LightingPreset.DAYLIGHT,
                stripGroups, List.of(), List.of(), List.of(), List.of(), stripHalfH);
        renderGuiViewport(stripReq, guiLeft + 9, guiTop + STRIP_Y + 1, stripVpW, stripVpH);

        int markerX = CarriageFlowView.WIDTH / 2;
        if (view.gestures.draggingStrip) {
            markerX += (int) Math.round((view.layout.center(previewIndex) - nav.position()) * stripScale);
        }
        int markerLeft = Math.max(9, markerX - 1);
        int markerRight = Math.min(169, markerX + 1);
        if (markerLeft < markerRight) {
            gui.fill(markerLeft, 18, markerRight, 20, 0xFF875312);
        }

        // 2. Main 3D close-up showcase via API-6 Channel D + Channel B signage + Channel E hover outline,
        // aligned 1:1 to trackOriginY (81.85) and CarriageFlowNavigationState.localCamera.
        int mainVpW = RIGHT - LEFT;
        int mainVpH = BOTTOM - TOP;
        if (mainVpW > 0 && mainVpH > 0) {
            gui.flush();
            double focusZ = nav.focusZ() + nav.panZ();
            double mainHalfH = mainVpH / (2.0 * sceneScale);
            double yawDeg = nav.yaw();
            double pitchDeg = CarriageFlowNavigationState.CAMERA_PITCH;
            double vpCenterY = TOP + mainVpH * 0.5;
            double cosPitch = Math.max(0.1, Math.cos(Math.toRadians(pitchDeg)));
            double alignedLookAtY = (trackOriginY - vpCenterY) / (sceneScale * cosPitch);
            Vec lookAt = new Vec(0.0, alignedLookAtY, focusZ);

            lastMainInvViewProj = buildOrthoInverseViewProj(
                    mainVpW, mainVpH, mainHalfH, CAMERA_DISTANCE, yawDeg, pitchDeg, lookAt);

            double sceneCenter = nav.position() + focusZ;
            long first = view.layout.floorIndex(sceneCenter - view.visibleRadius - view.maxLength / 2.0);
            long last = view.layout.floorIndex(sceneCenter + view.visibleRadius + view.maxLength / 2.0) + 1;
            float focusBlend = nav.focusBlend(view.gestures.draggingStrip);

            List<ActionGroupFrame> mainGroups = new ArrayList<>();
            List<VectorTextSurface> mainSurfaces = new ArrayList<>();
            view.previews.get(view.layout.model(previewIndex))
                    .appendRailGroup(mainGroups, MAIN_RAIL_GROUP_ID,
                            focusZ - view.visibleRadius, focusZ + view.visibleRadius);

            long neighborGid = MAIN_NEIGHBOR_GROUP_ID_BASE;
            for (long index = first; index <= last; index++) {
                int modelIndex = view.layout.model(index);
                CarriageFlowCatalog.ModelSpec model = view.catalog.models().get(modelIndex);
                double ox = -model.width() / 2.0;
                double oz = view.layout.center(index) - nav.position() - model.length() / 2.0;
                boolean focused = index == previewIndex;
                float emphasis = focused
                        ? focusBlend
                        : (index == nav.previousFocus() ? 1.0f - focusBlend : 0.0f);
                float alpha = Mth.lerp(emphasis, nav.neighborVisibility(), 1.0f);
                float shellVis = Mth.lerp(emphasis, 1.0f, nav.shell());
                long carriageGid;
                if (focused) {
                    carriageGid = MAIN_FOCUSED_GROUP_ID;
                } else {
                    carriageGid = neighborGid;
                    neighborGid += 2L;
                }
                view.previews.get(modelIndex).appendCarriageGroups(
                        mainGroups, focused ? mainSurfaces : null, carriageGid, ox, 0.0, oz, alpha, shellVis);
                if (focused) {
                    lastFocusedModelIdx = modelIndex;
                    lastFocusedOriginX = ox;
                    lastFocusedOriginY = 0.0;
                    lastFocusedOriginZ = oz;
                    if (!nav.draggingPan() && view.gestures.stripPress == null
                            && mouseX >= LEFT && mouseX < RIGHT && mouseY >= TOP && mouseY < BOTTOM
                            && nav.isHoverPickReady()) {
                        hovered = view.previews.get(modelIndex).pick(
                                lastMainInvViewProj, LEFT, TOP, mainVpW, mainVpH,
                                mouseX, mouseY, ox, 0.0, oz, nav.shell() > 0.5f);
                    }
                }
            }

            List<GizmoOverlaySubmission> gizmos = List.of();
            if (hovered != null) {
                GizmoOverlaySubmission outline = CarriageFlowPreviewEmitter.buildOutlineGizmo(
                        hovered, lastFocusedOriginX, lastFocusedOriginY, lastFocusedOriginZ);
                if (outline != null) {
                    gizmos = List.of(outline);
                }
            }

            Viewport3DRequest mainReq = new Viewport3DRequest(
                    "carriage_flow_main", Viewport3DRequest.Target.GUI_VIEWPORT,
                    mainVpW, mainVpH, CAMERA_DISTANCE, yawDeg, pitchDeg, CAMERA_FOV_DEG, lookAt,
                    Viewport3DRequest.LightingPreset.DAYLIGHT,
                    mainGroups, List.of(), List.of(), mainSurfaces, gizmos, mainHalfH);
            renderGuiViewport(mainReq, guiLeft + LEFT, guiTop + TOP, mainVpW, mainVpH);
        }

        renderControls(gui, mouseX, mouseY);
    }

    @Nullable CarriageFlowPreviewEmitter.PickHit pickFocused(double localMouseX, double localMouseY) {
        if (view.layout == null || lastMainInvViewProj == null
                || lastFocusedModelIdx < 0 || lastFocusedModelIdx >= view.previews.size()) {
            return null;
        }
        return view.previews.get(lastFocusedModelIdx).pick(
                lastMainInvViewProj, LEFT, TOP, RIGHT - LEFT, BOTTOM - TOP,
                localMouseX, localMouseY,
                lastFocusedOriginX, lastFocusedOriginY, lastFocusedOriginZ,
                view.navigation.shell() > 0.5f);
    }

    int controlAt(double x, double y) {
        if (x < CONTROL_X || x >= CONTROL_X + CONTROL_SIZE) {
            return -1;
        }
        int index = (int) Math.floor((y - CONTROL_Y) / CONTROL_PITCH);
        return index >= 0 && index < 5 && y < CONTROL_Y + index * CONTROL_PITCH + CONTROL_SIZE ? index : -1;
    }

    // Pixel masks face in screen coordinates; no rotation of an asymmetric outline.
    private static final String[] CONTROL_LEFT = {
            "....#..", "...##..", "..###..", ".####..", "..###..", "...##..", "....#.."};
    private static final String[] CONTROL_RIGHT = {
            "..#....", "..##...", "..###..", "..####.", "..###..", "..##...", "..#...."};
    private static final String[] CONTROL_UP = {
            "...#...", "..###..", ".#####.", "#######", ".......", ".......", ".#####."};
    private static final String[] CONTROL_DOWN = {
            ".......", "#######", ".#####.", "..###..", "...#...", ".......", ".#####."};
    private static final String[] CONTROL_CLOCKWISE = {
            "..###..", ".#...#.", "#....#.", "#...###", "#....#.", ".#.....", "..###.."};
    private static final String[] CONTROL_COUNTERCLOCKWISE = {
            "..###..", ".#...#.", ".#....#", "###...#", ".#....#", ".....#.", "..###.."};

    private void renderControls(GuiGraphics gui, int mouseX, int mouseY) {
        gui.pose().pushPose();
        gui.pose().translate(0, 0, 400);
        int hoveredControl = controlAt(mouseX, mouseY);
        for (int i = 0; i < 5; i++) {
            int x = CONTROL_X, y = CONTROL_Y + i * CONTROL_PITCH;
            boolean hover = view.layout != null && hoveredControl == i;
            // Bedrock touch D-pad: square bevel, broad solid arrow and a one-pixel recess.
            gui.fill(x, y, x + CONTROL_SIZE, y + CONTROL_SIZE, 0xFF666666);
            gui.fill(x + 1, y + 1, x + 13, y + 13, 0xFFAAAAAA);
            gui.fill(x + 1, y + 1, x + 13, y + 2, 0xFFFFFFFF);
            gui.fill(x + 1, y + 2, x + 2, y + 12, 0xFFF7F7F7);
            gui.fill(x + 2, y + 2, x + 12, y + 11, hover ? 0xFFF8F8F8 : 0xFFE2E2E2);
            gui.fill(x + 2, y + 11, x + 12, y + 12, 0xFFC4C4C4);
            String[] icon = switch (i) {
                case 0 -> view.navigation.targetShell() > 0.5f ? CONTROL_UP : CONTROL_DOWN;
                case 1 -> CONTROL_CLOCKWISE;
                case 2 -> CONTROL_COUNTERCLOCKWISE;
                case 3 -> CONTROL_LEFT;
                default -> CONTROL_RIGHT;
            };
            drawControlPixels(gui, icon, x + 3, y + 4, view.layout == null ? 0xFFC0C0C0 : 0xFFA4A4A4);
            drawControlPixels(gui, icon, x + 3, y + 3, view.layout == null ? 0xFFA8A8A8 : 0xFF555555);
        }
        gui.pose().popPose();
    }

    private static void drawControlPixels(GuiGraphics gui, String[] icon, int x, int y, int color) {
        for (int row = 0; row < icon.length; row++) {
            for (int col = 0; col < icon[row].length(); col++) {
                if (icon[row].charAt(col) == '#') {
                    gui.fill(x + col, y + row, x + col + 1, y + row + 1, color);
                }
            }
        }
    }

    /**
     * Computes the exact analytical inverse orthographic {@code (proj * view)^-1} matrix matching
     * API-6 Channel D orthographic GUI viewport framing ({@code ortho(-halfW, halfW, -halfH, halfH, -far, far)}
     * with {@code view = T(0, 0, -cameraDistance) * Rx(pitchDeg) * Ry(yawDeg) * T(-lookAt)}).
     */
    private static @Nullable Mat4 buildOrthoInverseViewProj(
            int vpW,
            int vpH,
            double orthoHalfHeight,
            double cameraDistance,
            double yawDeg,
            double pitchDeg,
            @Nullable Vec lookAt
    ) {
        if (vpW <= 0 || vpH <= 0 || lookAt == null
                || !Double.isFinite(orthoHalfHeight) || orthoHalfHeight <= 0.0
                || !Double.isFinite(cameraDistance) || cameraDistance <= 0.0
                || !Double.isFinite(yawDeg) || !Double.isFinite(pitchDeg)) {
            return null;
        }
        double aspect = (double) vpW / (double) vpH;
        double halfW = orthoHalfHeight * aspect;
        double far = Math.max(128.0, cameraDistance * 12.0);
        Mat4 invProj = Mat4.scale(halfW, orthoHalfHeight, -far);
        Mat4 invView = Mat4.translation(lookAt.x(), lookAt.y(), lookAt.z())
                .mul(Mat4.rotationY(-Math.toRadians(yawDeg)))
                .mul(Mat4.rotationX(-Math.toRadians(pitchDeg)))
                .mul(Mat4.translation(0.0, 0.0, cameraDistance));
        return invView.mul(invProj);
    }

    /** Submits an immediate GUI 3D viewport strictly through API-6 Channel D. */
    private static void renderGuiViewport(
            Viewport3DRequest request, int screenX, int screenY, int width, int height) {
        if (request == null || width <= 0 || height <= 0) {
            return;
        }
        HexieCore.renderer().renderGuiViewport(request, screenX, screenY, width, height);
    }
}
