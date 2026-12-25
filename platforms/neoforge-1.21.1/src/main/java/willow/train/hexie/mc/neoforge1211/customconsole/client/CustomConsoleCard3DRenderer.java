package willow.train.hexie.mc.neoforge1211.customconsole.client;

import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2DmiSurface;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCatalog;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCatalog.ControlPartDef;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCatalog.DeskStyleDef;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCatalog.SeatStyleDef;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig.ControlKind;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig.CustomDeskMeshRef;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCutoutBuilder;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleMeshLibrary;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleMeshLibrary.DeskTriangle;

/**
 * Pure API-6 live 3D model thumbnail renderer for every Desk ({@code 台体}) and Control ({@code 控件})
 * card inside {@link CustomConsoleEditorScreen}.
 *
 * <p>Auto-computes exact bounding boxes from compiled meshes (cached per key) and projects each real
 * 3D model with orthographic studio lighting via {@link willow.train.hexie.render.HexieRenderer#renderGuiViewport}.
 * Zero direct OpenGL calls, zero 2D placeholder drawings.</p>
 */
public final class CustomConsoleCard3DRenderer {
    private static final Vec DMI_SCREEN_OFFSET = new Vec(-0.000336, -0.007248, -0.0015);
    private static final int CUSTOM_PLACEHOLDER_TINT = 0xFFD9B8F8;

    private record MeshBounds(Vec center, double hx, double hy, double hz, double radius) {}

    private static final Map<String, MeshBounds> BOUNDS_CACHE = new ConcurrentHashMap<>();
    private static volatile String cachedCustomMeshKey = "";
    private static volatile ProceduralMeshSpec cachedCustomMeshSpec = null;
    private static volatile MeshBounds cachedCustomMeshBounds = null;

    private CustomConsoleCard3DRenderer() {}

    public static void clearCache() {
        BOUNDS_CACHE.clear();
        cachedCustomMeshKey = "";
        cachedCustomMeshSpec = null;
        cachedCustomMeshBounds = null;
    }

    /** Renders a real live 3D desk model (built-in OR player's imported custom mesh) inside {@code (x, y, w, h)}. */
    public static void renderDeskCard(DeskStyleDef desk, CustomDeskMeshRef customDesk,
                                      int x, int y, int w, int h, boolean hovered) {
        if (desk == null || w <= 2 || h <= 2) return;
        double sway = hovered ? hoverSwayDeg() : 0.0;
        double yawDeg = -28.0 + sway;
        double pitchDeg = 24.0;

        if (desk.customModel()) {
            renderCustomDeskCard(customDesk, x, y, w, h, yawDeg, pitchDeg);
            return;
        }
        String modelPath = desk.modelPath();
        if (modelPath == null || modelPath.isEmpty()) return;

        MeshBounds bounds = boundsForModels("desk:" + desk.id(), List.of(modelPath));
        if (bounds == null) return;

        ModelPartRef ref = new ModelPartRef(modelPath, "cutout", RenderPose.IDENTITY, InstanceParams.DEFAULT);
        ActionGroupFrame group = new ActionGroupFrame(
                1L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                1L, RenderPose.IDENTITY, Optional.empty(), List.of(ref), InstanceParams.DEFAULT);

        Viewport3DRequest req = buildOrthoRequest(
                "cc_card_desk_" + desk.id(), w, h, bounds, yawDeg, pitchDeg,
                List.of(group), List.of(), List.of());
        HexieCore.renderer().renderGuiViewport(req, x, y, w, h);
    }

    /** Renders a real live 3D driver seat model inside {@code (x, y, w, h)}. */
    public static void renderSeatCard(SeatStyleDef seat, int x, int y, int w, int h, boolean hovered) {
        if (seat == null || w <= 2 || h <= 2) return;
        String modelPath = seat.modelPath();
        if (modelPath == null || modelPath.isEmpty()) return;

        MeshBounds bounds = boundsForModels("seat:" + seat.id(), List.of(modelPath));
        if (bounds == null) return;

        double sway = hovered ? hoverSwayDeg() : 0.0;
        double yawDeg = -34.0 + sway;
        double pitchDeg = 20.0;

        ModelPartRef ref = new ModelPartRef(modelPath, "cutout", RenderPose.IDENTITY, InstanceParams.DEFAULT);
        ActionGroupFrame group = new ActionGroupFrame(
                1L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                1L, RenderPose.IDENTITY, Optional.empty(), List.of(ref), InstanceParams.DEFAULT);

        Viewport3DRequest req = buildOrthoRequest(
                "cc_card_seat_" + seat.id(), w, h, bounds, yawDeg, pitchDeg,
                List.of(group), List.of(), List.of());
        HexieCore.renderer().renderGuiViewport(req, x, y, w, h);
    }

    /** Renders a real live 3D control model (handles/switches, colored buttons, or DMI with live LCD) inside {@code (x, y, w, h)}. */
    public static void renderControlCard(ControlPartDef part, int x, int y, int w, int h, boolean hovered) {
        if (part == null || w <= 2 || h <= 2) return;
        double sway = hovered ? hoverSwayDeg() : 0.0;

        double yawDeg;
        double pitchDeg;
        if (part.kind() == ControlKind.DMI) {
            yawDeg = -18.0 + sway * 0.7;
            pitchDeg = 12.0;
        } else if (part.kind() == ControlKind.BUTTON) {
            yawDeg = -30.0 + sway;
            pitchDeg = 38.0;
        } else {
            yawDeg = -32.0 + sway;
            pitchDeg = 28.0;
        }

        List<String> paths = new ArrayList<>(2);
        List<ModelPartRef> refs = new ArrayList<>(2);
        String renderType = part.kind() == ControlKind.DMI ? "solid" : "cutout";
        if (part.baseModelPath() != null && !part.baseModelPath().isEmpty()) {
            paths.add(part.baseModelPath());
            refs.add(new ModelPartRef(part.baseModelPath(), renderType, RenderPose.IDENTITY, InstanceParams.DEFAULT));
        }
        if (part.movingModelPath() != null && !part.movingModelPath().isEmpty()) {
            paths.add(part.movingModelPath());
            refs.add(new ModelPartRef(part.movingModelPath(), renderType, RenderPose.IDENTITY, InstanceParams.DEFAULT));
        }
        if (refs.isEmpty()) return;

        MeshBounds bounds = boundsForModels("ctrl:" + part.id(), paths);
        if (bounds == null) return;

        ActionGroupFrame group = new ActionGroupFrame(
                1L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                1L, RenderPose.IDENTITY, Optional.empty(), refs, InstanceParams.DEFAULT);

        List<VectorTextSurface> surfaces = List.of();
        if (part.kind() == ControlKind.DMI) {
            VectorTextSurface dmiScreen = Ctcs2DmiSurface.buildSurface(
                    "cc_card_dmi_lcd_" + part.id(), 1L, 1L,
                    RenderPose.translated(DMI_SCREEN_OFFSET.x(), DMI_SCREEN_OFFSET.y(), DMI_SCREEN_OFFSET.z()),
                    DrivingConsoleVisualEmitter.staticBenchDisplayState(), 4000, 0L);
            if (dmiScreen != null) {
                surfaces = List.of(dmiScreen);
            }
        }

        Viewport3DRequest req = buildOrthoRequest(
                "cc_card_ctrl_" + part.id(), w, h, bounds, yawDeg, pitchDeg,
                List.of(group), List.of(), surfaces);
        HexieCore.renderer().renderGuiViewport(req, x, y, w, h);
    }

    private static void renderCustomDeskCard(CustomDeskMeshRef customDesk,
                                             int x, int y, int w, int h, double yawDeg, double pitchDeg) {
        if (customDesk != null && customDesk.isValid()) {
            WorkbenchMeshData meshData = CustomClientAssetCache.meshForHash(customDesk.meshHash());
            if (meshData != null && !meshData.isEmpty()) {
                String cacheKey = customDesk.meshHash() + ":" + customDesk.scale() + ":" + customDesk.yawDeg()
                        + ":" + customDesk.offsetX() + ":" + customDesk.offsetY() + ":" + customDesk.offsetZ();
                if (!cacheKey.equals(cachedCustomMeshKey) || cachedCustomMeshSpec == null || cachedCustomMeshBounds == null) {
                    List<DeskTriangle> tris = CustomConsoleMeshLibrary.fromWorkbenchMesh(meshData, customDesk);
                    if (!tris.isEmpty()) {
                        String geomId = "hexie:cc_card_custom_" + Integer.toHexString(cacheKey.hashCode());
                        cachedCustomMeshSpec = CustomConsoleCutoutBuilder.buildDeskProceduralMesh(
                                geomId, cacheKey.hashCode() & 0x7FFFFFFFL, false, tris, Face.NORTH);
                        cachedCustomMeshBounds = boundsFromTriangles(tris);
                        cachedCustomMeshKey = cacheKey;
                    }
                }
                if (cachedCustomMeshSpec != null && !cachedCustomMeshSpec.isEmpty() && cachedCustomMeshBounds != null) {
                    ModelPartRef ref = ModelPartRef.of(cachedCustomMeshSpec.geometryId(), "solid");
                    ActionGroupFrame group = new ActionGroupFrame(
                            1L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                            1L, RenderPose.IDENTITY, Optional.empty(), List.of(ref), InstanceParams.DEFAULT);
                    Viewport3DRequest req = buildOrthoRequest(
                            "cc_card_desk_custom_live", w, h, cachedCustomMeshBounds, yawDeg, pitchDeg,
                            List.of(group), List.of(cachedCustomMeshSpec), List.of());
                    HexieCore.renderer().renderGuiViewport(req, x, y, w, h);
                    return;
                }
            }
        }

        // Before a custom model is imported, display a clean lavender-tinted 3D studio desk shell
        DeskStyleDef fallback = CustomConsoleCatalog.deskStyle(CustomConsoleCatalog.DESK_MINI_LOCO_A);
        MeshBounds bounds = boundsForModels("desk:" + fallback.id(), List.of(fallback.modelPath()));
        if (bounds == null) return;
        ModelPartRef ref = new ModelPartRef(
                fallback.modelPath(), "cutout", RenderPose.IDENTITY,
                InstanceParams.DEFAULT.withTint(CUSTOM_PLACEHOLDER_TINT));
        ActionGroupFrame group = new ActionGroupFrame(
                1L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                1L, RenderPose.IDENTITY, Optional.empty(), List.of(ref), InstanceParams.DEFAULT);
        Viewport3DRequest req = buildOrthoRequest(
                "cc_card_desk_custom_placeholder", w, h, bounds, yawDeg, pitchDeg,
                List.of(group), List.of(), List.of());
        HexieCore.renderer().renderGuiViewport(req, x, y, w, h);
    }

    private static Viewport3DRequest buildOrthoRequest(
            String requestId, int w, int h, MeshBounds bounds,
            double yawDeg, double pitchDeg,
            List<ActionGroupFrame> groups,
            List<ProceduralMeshSpec> inlineMeshes,
            List<VectorTextSurface> inlineSurfaces) {
        double aspect = Math.max(0.25, (double) w / Math.max(1.0, (double) h));
        double yRad = Math.toRadians(yawDeg);
        double pRad = Math.toRadians(pitchDeg);
        double cy = Math.abs(Math.cos(yRad));
        double sy = Math.abs(Math.sin(yRad));
        double cp = Math.abs(Math.cos(pRad));
        double sp = Math.abs(Math.sin(pRad));

        // Exact projected AABB extents under Rx(pitch) * Ry(yaw)
        double projHalfW = cy * bounds.hx() + sy * bounds.hz();
        double projHalfH = sp * sy * bounds.hx() + cp * bounds.hy() + sp * cy * bounds.hz();
        double orthoHalfH = Math.max(0.015, Math.max(projHalfH, projHalfW / aspect) * 1.18);
        double camDist = Math.max(2.0, bounds.radius() * 4.0);

        return new Viewport3DRequest(
                requestId,
                Viewport3DRequest.Target.GUI_VIEWPORT,
                w, h,
                camDist, yawDeg, pitchDeg, 35.0,
                bounds.center(),
                Viewport3DRequest.LightingPreset.STUDIO,
                groups,
                List.of(),
                inlineMeshes,
                inlineSurfaces,
                List.of(),
                orthoHalfH);
    }

    private static MeshBounds boundsForModels(String cacheKey, List<String> modelPaths) {
        MeshBounds hit = BOUNDS_CACHE.get(cacheKey);
        if (hit != null) return hit;

        HexieV3NeoForgeRenderConsumer consumer = HexieNeoForgeClientInit.renderConsumer();
        if (consumer == null || consumer.compiler() == null) return null;

        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        boolean any = false;

        for (String path : modelPaths) {
            CompiledMesh mesh = consumer.compiler().resolveBaseMesh(path);
            if (mesh == null || mesh.isEmpty()) continue;
            for (CompiledMesh.Tri tri : mesh.triangles()) {
                dev.hexie.renderer.Vec a = tri.a().pos();
                dev.hexie.renderer.Vec b = tri.b().pos();
                dev.hexie.renderer.Vec c = tri.c().pos();
                minX = Math.min(minX, Math.min(a.x(), Math.min(b.x(), c.x())));
                minY = Math.min(minY, Math.min(a.y(), Math.min(b.y(), c.y())));
                minZ = Math.min(minZ, Math.min(a.z(), Math.min(b.z(), c.z())));
                maxX = Math.max(maxX, Math.max(a.x(), Math.max(b.x(), c.x())));
                maxY = Math.max(maxY, Math.max(a.y(), Math.max(b.y(), c.y())));
                maxZ = Math.max(maxZ, Math.max(a.z(), Math.max(b.z(), c.z())));
                any = true;
            }
        }
        if (!any) return null;

        MeshBounds computed = makeBounds(minX, minY, minZ, maxX, maxY, maxZ);
        BOUNDS_CACHE.put(cacheKey, computed);
        return computed;
    }

    private static MeshBounds boundsFromTriangles(List<DeskTriangle> tris) {
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (DeskTriangle t : tris) {
            Vec a = t.a(), b = t.b(), c = t.c();
            minX = Math.min(minX, Math.min(a.x(), Math.min(b.x(), c.x())));
            minY = Math.min(minY, Math.min(a.y(), Math.min(b.y(), c.y())));
            minZ = Math.min(minZ, Math.min(a.z(), Math.min(b.z(), c.z())));
            maxX = Math.max(maxX, Math.max(a.x(), Math.max(b.x(), c.x())));
            maxY = Math.max(maxY, Math.max(a.y(), Math.max(b.y(), c.y())));
            maxZ = Math.max(maxZ, Math.max(a.z(), Math.max(b.z(), c.z())));
        }
        return makeBounds(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static MeshBounds makeBounds(double minX, double minY, double minZ,
                                         double maxX, double maxY, double maxZ) {
        double cx = (minX + maxX) * 0.5;
        double cy = (minY + maxY) * 0.5;
        double cz = (minZ + maxZ) * 0.5;
        double hx = Math.max(0.01, (maxX - minX) * 0.5);
        double hy = Math.max(0.01, (maxY - minY) * 0.5);
        double hz = Math.max(0.01, (maxZ - minZ) * 0.5);
        double radius = Math.sqrt(hx * hx + hy * hy + hz * hz);
        return new MeshBounds(new Vec(cx, cy, cz), hx, hy, hz, Math.max(0.02, radius));
    }

    private static double hoverSwayDeg() {
        double sec = (System.currentTimeMillis() % 62831L) * 0.0024;
        return Math.sin(sec) * 26.0;
    }
}
