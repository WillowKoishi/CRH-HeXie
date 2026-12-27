package willow.train.hexie.mc.neoforge1211.omniconsole.client;

import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.gui.GuiGraphics;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2DmiSurface;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog.ControlPartDef;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog.DeskStyleDef;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig.*;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCutoutBuilder;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshLibrary;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshLibrary.DeskTriangle;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshRaycaster;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshRaycaster.MeshHit;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshRaycaster.SurfaceFrame;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleVisualEmitter;

/**
 * Dedicated self-contained Koikatsu 3D Studio Viewport renderer &amp; exact analytic raycaster for
 * {@link OmniConsoleEditorScreen}.
 *
 * <p>Renders the isolated studio-lit driving console directly into the right-hand studio canvas via
 * API-6 {@link willow.train.hexie.render.HexieRenderer#renderGuiViewport} — completely independent
 * of world lighting, terrain, walls, ceilings, or cab obstructions — matching the luminous pastel
 * 3D studio preview of {@code koikatsu_cab_editor_design.html} 1:1.</p>
 */
public final class OmniConsoleStudioViewport {
    public static final double STUDIO_FOV_DEG = 38.0;
    private static final Vec DMI_SCREEN_OFFSET = new Vec(-0.000336, -0.007248, -0.0015);
    private static final int GHOST_TINT = 0xCCFFD8EE;

    public record DeskBounds(Vec center, double hx, double hy, double hz, double minY) {
        public static final DeskBounds FALLBACK = new DeskBounds(new Vec(0.5, 0.65, 0.55), 0.9, 0.65, 0.5, 0.0);

        public double idealCameraDistance(double aspect) {
            double asp = Math.max(0.4, aspect);
            double halfTanV = Math.tan(Math.toRadians(STUDIO_FOV_DEG) * 0.5);
            double halfTanH = halfTanV * asp;
            double needV = (hy * 1.10 + hz * 0.52) * 1.38 / halfTanV;
            double needH = (hx * 1.08 + hz * 0.45) * 1.32 / halfTanH;
            return MathClamp.clamp(Math.max(needV, needH), 1.65, 6.2);
        }
    }

    private static final AtomicLong MESH_REV = new AtomicLong(1L);

    // Cached carved / custom procedural desk mesh (rebuilt only when desk style, custom mesh, or DMI layout changes)
    private String cachedDeskKey = "";
    private ProceduralMeshSpec cachedDeskMesh = null;

    // Last rendered camera matrices for 100% pixel-accurate perspective raycasting & 3D->2D projection
    private final Matrix4f lastViewProj = new Matrix4f();
    private final Matrix4f lastInvViewProj = new Matrix4f();
    private boolean hasValidCamera = false;

    public void invalidateCache() {
        cachedDeskKey = "";
        cachedDeskMesh = null;
    }

    /**
     * Draws a bright, crisp Koikatsu daylight sky-blue studio backdrop matching real vanilla
     * Koikatsu! CharaMaker so the translucent dark charcoal menus, cyan/pink tabs, and 3D console
     * stand out with maximum clarity.
     */
    public static void drawStudioBackdrop(GuiGraphics gui, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return;
        int split1 = y + (int) (h * 0.48f);
        int split2 = y + (int) (h * 0.78f);
        gui.fillGradient(x, y, x + w, split1, 0xFF5A9CE6, 0xFFA6CEF5);
        gui.fillGradient(x, split1, x + w, split2, 0xFFA6CEF5, 0xFFD6E6F6);
        gui.fillGradient(x, split2, x + w, y + h, 0xFFD6E6F6, 0xFFBACBDF);
    }

    /** Computes exact NORTH-local AABB bounds for the active desk (built-in or custom). */
    public static DeskBounds computeDeskBounds(OmniConsoleConfig config) {
        if (config == null) return DeskBounds.FALLBACK;
        List<DeskTriangle> tris = OmniConsoleMeshLibrary.resolveDeskTriangles(config, CustomClientAssetCache::meshForHash);
        if (!tris.isEmpty()) {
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
        DeskStyleDef style = OmniConsoleCatalog.deskStyle(config.deskStyleId());
        if (!style.customModel() && !style.modelPath().isEmpty()) {
            HexieV3NeoForgeRenderConsumer consumer = HexieNeoForgeClientInit.renderConsumer();
            if (consumer != null && consumer.compiler() != null) {
                CompiledMesh mesh = consumer.compiler().resolveBaseMesh(style.modelPath());
                if (mesh != null && !mesh.isEmpty()) {
                    double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
                    double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
                    for (CompiledMesh.Tri t : mesh.triangles()) {
                        dev.hexie.renderer.Vec a = t.a().pos(), b = t.b().pos(), c = t.c().pos();
                        minX = Math.min(minX, Math.min(a.x(), Math.min(b.x(), c.x())));
                        minY = Math.min(minY, Math.min(a.y(), Math.min(b.y(), c.y())));
                        minZ = Math.min(minZ, Math.min(a.z(), Math.min(b.z(), c.z())));
                        maxX = Math.max(maxX, Math.max(a.x(), Math.max(b.x(), c.x())));
                        maxY = Math.max(maxY, Math.max(a.y(), Math.max(b.y(), c.y())));
                        maxZ = Math.max(maxZ, Math.max(a.z(), Math.max(b.z(), c.z())));
                    }
                    return makeBounds(minX, minY, minZ, maxX, maxY, maxZ);
                }
            }
        }
        return DeskBounds.FALLBACK;
    }

    private static DeskBounds makeBounds(double minX, double minY, double minZ,
                                         double maxX, double maxY, double maxZ) {
        Vec center = new Vec((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5);
        double hx = Math.max(0.25, (maxX - minX) * 0.5);
        double hy = Math.max(0.25, (maxY - minY) * 0.5);
        double hz = Math.max(0.20, (maxZ - minZ) * 0.5);
        return new DeskBounds(center, hx, hy, hz, minY);
    }

    /**
     * Renders the complete live 3D studio scene into MC screen rectangle {@code (screenX, screenY, screenW, screenH)}
     * and records the exact perspective inverse ViewProj matrix for pixel-accurate raycasting.
     */
    public void renderScene(
            int screenX, int screenY, int screenW, int screenH,
            OmniConsoleConfig draft,
            Map<String, Integer> controlValues,
            Vec lookAt, double camYawDeg, double camPitchDeg, double camDist,
            String selectedUid,
            String hoveredUid,
            String selectedSeatUid,
            boolean showSeatEyeMarker,
            String ghostPartId,
            MeshHit activeHit,
            DeskBounds bounds) {
        renderScene(screenX, screenY, screenW, screenH, draft, controlValues,
                lookAt, camYawDeg, camPitchDeg, camDist,
                selectedUid, hoveredUid, selectedSeatUid, showSeatEyeMarker,
                ghostPartId, activeHit, bounds, false);
    }

    public void renderScene(
            int screenX, int screenY, int screenW, int screenH,
            OmniConsoleConfig draft,
            Map<String, Integer> controlValues,
            Vec lookAt, double camYawDeg, double camPitchDeg, double camDist,
            String selectedUid,
            String hoveredUid,
            String selectedSeatUid,
            boolean showSeatEyeMarker,
            String ghostPartId,
            MeshHit activeHit,
            DeskBounds bounds,
            boolean deferDmiCutoutRebuild) {
        if (screenW <= 4 || screenH <= 4 || draft == null) return;

        // 1. Update exact inverse VP matching Viewport3DRenderer.renderGuiViewport verbatim
        float aspect = (float) screenW / (float) screenH;
        float far = (float) Math.max(128.0, camDist * 12.0);
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(STUDIO_FOV_DEG), aspect, 0.05f, far);
        Matrix4f view = new Matrix4f()
                .translate(0.0f, 0.0f, (float) -camDist)
                .rotateX((float) Math.toRadians(camPitchDeg))
                .rotateY((float) Math.toRadians(camYawDeg))
                .translate((float) -lookAt.x(), (float) -lookAt.y(), (float) -lookAt.z());
        Matrix4f vp = new Matrix4f(proj).mul(view);
        if (Math.abs(vp.determinant()) > 1e-10f) {
            lastViewProj.set(vp);
            vp.invert(lastInvViewProj);
            hasValidCamera = true;
        }

        List<ActionGroupFrame> groups = new ArrayList<>(4);
        List<ProceduralMeshSpec> inlineMeshes = new ArrayList<>(1);
        List<VectorTextSurface> inlineSurfaces = new ArrayList<>(2);
        List<GizmoOverlaySubmission> inlineGizmos = new ArrayList<>(1);

        // 2. Desk Shell (built-in ModelPartRef OR carved/custom ProceduralMeshSpec)
        boolean needsProcedural = draft.hasCustomModel() || draft.hasDmi();
        if (!needsProcedural) {
            DeskStyleDef style = OmniConsoleCatalog.deskStyle(draft.deskStyleId());
            if (!style.modelPath().isEmpty()) {
                ModelPartRef deskRef = new ModelPartRef(style.modelPath(), "cutout", RenderPose.IDENTITY, InstanceParams.DEFAULT);
                groups.add(new ActionGroupFrame(
                        1L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                        1L, RenderPose.IDENTITY, Optional.empty(), List.of(deskRef), InstanceParams.DEFAULT));
            }
        } else {
            ProceduralMeshSpec deskMesh = resolveProceduralDesk(draft, deferDmiCutoutRebuild);
            if (deskMesh != null && !deskMesh.isEmpty()) {
                inlineMeshes.add(deskMesh);
                groups.add(new ActionGroupFrame(
                        1L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                        deskMesh.revision(), RenderPose.IDENTITY, Optional.empty(),
                        List.of(ModelPartRef.of(deskMesh.geometryId(), "solid")), InstanceParams.DEFAULT));
            }
        }

        // 3. All Placed 3D Controls + Driver Seats (live animated positions in NORTH-local space)
        List<ModelPartRef> controlParts = new ArrayList<>(OmniConsoleVisualEmitter.emitControlParts(draft, Face.NORTH, controlValues));
        controlParts.addAll(OmniConsoleVisualEmitter.emitSeatParts(draft, Face.NORTH));

        // 4. Optional Live 3D Placement Ghost under mouse cursor (follows raw triangle normal!)
        if (ghostPartId != null && activeHit != null) {
            appendGhostParts(controlParts, ghostPartId, activeHit);
        }

        if (!controlParts.isEmpty()) {
            groups.add(new ActionGroupFrame(
                    2L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    1L, RenderPose.IDENTITY, Optional.empty(), controlParts, InstanceParams.DEFAULT));
        }

        // 5. Live Glowing DMI LCD VectorTextSurfaces for every placed DMI control
        if (draft.hasDmi()) {
            CabDisplayState disp = DrivingConsoleVisualEmitter.staticBenchDisplayState();
            int dmiIdx = 0;
            for (PlacedControl ctrl : draft.controls()) {
                if (ctrl.kind() != ControlKind.DMI) continue;
                SurfaceFrame frame = OmniConsoleMeshRaycaster.frameFromNormal(ctrl.pos(), ctrl.normal(), ctrl.rotDeg());
                Mat4 screenMat = frame.dmiTransform(ctrl.scale()).mul(Mat4.translation(DMI_SCREEN_OFFSET));
                VectorTextSurface surf = Ctcs2DmiSurface.buildSurface(
                        "cc_studio_dmi_" + dmiIdx++, ActionGroupFrame.ROOT_PARENT, 1L,
                        RenderPose.fromMat4(screenMat), disp, 4000, 0L);
                if (surf != null) {
                    inlineSurfaces.add(surf);
                }
            }
        }

        // 6. Studio Floor Grid + Selection Ring + Seat Eye-Height Marker + Hover Highlight + Placement Face-Normal Vector
        inlineGizmos.add(buildStudioGizmos(draft, selectedUid, hoveredUid, selectedSeatUid, showSeatEyeMarker, activeHit, bounds));

        Viewport3DRequest req = new Viewport3DRequest(
                "hexie_cc_studio_main",
                Viewport3DRequest.Target.GUI_VIEWPORT,
                screenW, screenH,
                camDist, camYawDeg, camPitchDeg, STUDIO_FOV_DEG,
                lookAt,
                Viewport3DRequest.LightingPreset.STUDIO,
                groups,
                List.of(),
                inlineMeshes,
                inlineSurfaces,
                inlineGizmos,
                0.0);
        HexieCore.renderer().renderGuiViewport(req, screenX, screenY, screenW, screenH);
    }

    /** Unprojects normalized viewport coords {@code (nx, ny) in [0..1]^2} directly into a NORTH-local console ray. */
    public SurfaceRay unprojectNorthLocalRay(double normX, double normY) {
        if (!hasValidCamera) return null;
        float ndcX = (float) (normX * 2.0 - 1.0);
        float ndcY = (float) (1.0 - normY * 2.0);
        Vector4f near = new Vector4f(ndcX, ndcY, -1.0f, 1.0f).mul(lastInvViewProj);
        Vector4f far = new Vector4f(ndcX, ndcY, 1.0f, 1.0f).mul(lastInvViewProj);
        if (Math.abs(near.w) < 1e-6f || Math.abs(far.w) < 1e-6f) return null;
        near.div(near.w);
        far.div(far.w);
        Vec dir = new Vec(far.x - near.x, far.y - near.y, far.z - near.z);
        double len = dir.length();
        if (!Double.isFinite(len) || len < 1e-8) return null;
        return new SurfaceRay(
                new Vec(near.x, near.y, near.z),
                new Vec(dir.x() / len, dir.y() / len, dir.z() / len));
    }

    /**
     * Exact inverse of {@link #unprojectNorthLocalRay}: projects a NORTH-local 3D point onto
     * normalized viewport coordinates {@code [normX, normY]} in {@code [0..1]^2} (origin top-left).
     */
    public double[] projectNorthLocalToNormalized(Vec pt) {
        if (!hasValidCamera || pt == null) return null;
        Vector4f clip = new Vector4f((float) pt.x(), (float) pt.y(), (float) pt.z(), 1.0f).mul(lastViewProj);
        if (clip.w <= 1e-5f) return null;
        double ndcX = clip.x / clip.w;
        double ndcY = clip.y / clip.w;
        if (!Double.isFinite(ndcX) || !Double.isFinite(ndcY)) return null;
        return new double[]{(ndcX + 1.0) * 0.5, (1.0 - ndcY) * 0.5};
    }

    private ProceduralMeshSpec resolveProceduralDesk(OmniConsoleConfig draft, boolean deferDmiCutoutRebuild) {
        if (deferDmiCutoutRebuild && cachedDeskMesh != null) {
            return cachedDeskMesh;
        }
        String key = buildDeskMeshKey(draft);
        if (key.equals(cachedDeskKey) && cachedDeskMesh != null) {
            return cachedDeskMesh;
        }
        List<DeskTriangle> raw = OmniConsoleMeshLibrary.resolveDeskTriangles(draft, CustomClientAssetCache::meshForHash);
        List<DeskTriangle> carved = draft.hasDmi()
                ? OmniConsoleCutoutBuilder.carveDmiCutouts(raw, draft)
                : raw;
        long rev = MESH_REV.incrementAndGet();
        String geomId = "hexie:cc_studio_desk_" + rev;
        cachedDeskMesh = OmniConsoleCutoutBuilder.buildDeskProceduralMesh(geomId, rev, false, carved, Face.NORTH);
        cachedDeskKey = key;
        return cachedDeskMesh;
    }

    private static String buildDeskMeshKey(OmniConsoleConfig draft) {
        StringBuilder sb = new StringBuilder(128);
        sb.append(draft.deskStyleId()).append('|');
        CustomDeskMeshRef ref = draft.customDesk();
        if (ref != null) {
            sb.append(ref.meshHash()).append(':')
                    .append(ref.scale()).append(':')
                    .append(ref.offsetX()).append(':')
                    .append(ref.offsetY()).append(':')
                    .append(ref.offsetZ()).append(':')
                    .append(ref.yawDeg());
        }
        for (PlacedControl c : draft.controls()) {
            if (c.kind() != ControlKind.DMI) continue;
            sb.append('|').append(c.uid()).append(':')
                    .append(Math.round(c.pos().x() * 1000)).append(',')
                    .append(Math.round(c.pos().y() * 1000)).append(',')
                    .append(Math.round(c.pos().z() * 1000)).append(':')
                    .append(Math.round(c.normal().x() * 1000)).append(',')
                    .append(Math.round(c.normal().y() * 1000)).append(',')
                    .append(Math.round(c.normal().z() * 1000)).append(':')
                    .append(Math.round(c.rotDeg() * 10)).append(':')
                    .append(Math.round(c.scale() * 100));
        }
        return sb.toString();
    }

    private static void appendGhostParts(List<ModelPartRef> out, String partId, MeshHit hit) {
        ControlPartDef def = OmniConsoleCatalog.controlPart(partId);
        SurfaceFrame frame = OmniConsoleMeshRaycaster.frameFromNormal(hit.pos(), hit.normal(), 0.0);
        InstanceParams ghostParams = InstanceParams.DEFAULT.withTint(GHOST_TINT);
        if (def.kind() == ControlKind.DMI) {
            String model = def.darkDmiShell() ? OmniConsoleCatalog.DMI_SHELL_DARK : OmniConsoleCatalog.DMI_SHELL_GREY;
            out.add(new ModelPartRef(model, "solid", RenderPose.fromMat4(frame.dmiTransform(1.0)), ghostParams));
            return;
        }
        Mat4 mat = frame.controlTransform(1.0);
        RenderPose pose = RenderPose.fromMat4(mat);
        if (def.baseModelPath() != null && !def.baseModelPath().isEmpty()) {
            out.add(new ModelPartRef(def.baseModelPath(), "cutout", pose, ghostParams));
        }
        if (def.movingModelPath() != null && !def.movingModelPath().isEmpty()) {
            out.add(new ModelPartRef(def.movingModelPath(), "cutout", pose, ghostParams));
        }
    }

    private static GizmoOverlaySubmission buildStudioGizmos(
            OmniConsoleConfig draft, String selectedUid, String hoveredUid,
            String selectedSeatUid, boolean showSeatEyeMarker, MeshHit activeHit, DeskBounds bounds) {
        List<GizmoPrimitive> prims = new ArrayList<>(64);

        // 1. Clean Koikatsu rose-lavender studio floor grid centered beneath the desk
        double gx = bounds != null ? bounds.center().x() : 0.5;
        double gz = bounds != null ? bounds.center().z() : 0.55;
        double gy = (bounds != null ? Math.min(0.0, bounds.minY()) : 0.0) + 0.002;
        double halfExtent = Math.max(1.75, Math.ceil(Math.max(bounds != null ? bounds.hx() : 1.0,
                bounds != null ? bounds.hz() : 1.0) * 4.0) * 0.25 + 0.75);
        int steps = (int) Math.round(halfExtent / 0.25);
        for (int i = -steps; i <= steps; i++) {
            double off = i * 0.25;
            boolean major = (i == 0);
            int col = major ? 0xAA5A6D88 : 0x557688A1;
            float lw = major ? 1.5f : 1.0f;
            prims.add(GizmoPrimitive.line(
                    new Vec(gx + off, gy, gz - halfExtent),
                    new Vec(gx + off, gy, gz + halfExtent), col, lw, true));
            prims.add(GizmoPrimitive.line(
                    new Vec(gx - halfExtent, gy, gz + off),
                    new Vec(gx + halfExtent, gy, gz + off), col, lw, true));
        }

        // 2. Hovered control subtle rose ring
        if (hoveredUid != null && !hoveredUid.equals(selectedUid)) {
            PlacedControl hc = draft.findControl(hoveredUid);
            if (hc != null) {
                addSurfaceRing(prims, hc, 0xCCFF82B8, 1.8f);
            }
        }

        // 3. Selected control crisp Koikatsu pink ring + sky-blue outward normal vector
        if (selectedUid != null) {
            PlacedControl sel = draft.findControl(selectedUid);
            if (sel != null) {
                addSurfaceRing(prims, sel, 0xFFFF3E8A, 2.5f);
                Vec p = sel.pos();
                Vec n = sel.normal();
                prims.add(GizmoPrimitive.line(p,
                        new Vec(p.x() + n.x() * 0.16, p.y() + n.y() * 0.16, p.z() + n.z() * 0.16),
                        0xFF3CA8F7, 2.2f, false));
            }
        }

        // 3b. Selected driver seat floor ring + optional Eye-Height (视角高度) crosshair & forward sightline
        if (selectedSeatUid != null) {
            PlacedSeat seat = draft.findSeat(selectedSeatUid);
            if (seat != null) {
                OmniConsoleCatalog.SeatStyleDef sDef = OmniConsoleCatalog.seatStyle(seat.seatStyleId());
                double sr = Math.max(sDef.halfWidthM(), sDef.halfDepthM()) + 0.10;
                double sy = seat.pos().y() + 0.01;
                int segs = 24;
                Vec prev = null;
                for (int i = 0; i <= segs; i++) {
                    double ang = (i / (double) segs) * Math.PI * 2.0;
                    Vec pt = new Vec(seat.pos().x() + Math.cos(ang) * sr, sy, seat.pos().z() + Math.sin(ang) * sr);
                    if (prev != null) {
                        prims.add(GizmoPrimitive.line(prev, pt, 0xFFFF3E8A, 2.4f, false));
                    }
                    prev = pt;
                }
                if (showSeatEyeMarker) {
                    Vec base = seat.pos();
                    Vec eye = new Vec(base.x(), base.y() + seat.eyeHeight(), base.z());
                    double yawRad = Math.toRadians(seat.yawDeg());
                    Vec fwd = new Vec(-Math.sin(yawRad), 0.0, -Math.cos(yawRad));
                    Vec right = new Vec(Math.cos(yawRad), 0.0, -Math.sin(yawRad));
                    prims.add(GizmoPrimitive.line(base, eye, 0xCC3CA8F7, 2.0f, false));
                    double er = 0.11;
                    prims.add(GizmoPrimitive.line(eye.subtract(right.scale(er)), eye.add(right.scale(er)), 0xFF26A6F5, 2.4f, false));
                    prims.add(GizmoPrimitive.line(new Vec(eye.x(), eye.y() - er, eye.z()), new Vec(eye.x(), eye.y() + er, eye.z()), 0xFF26A6F5, 2.4f, false));
                    Vec tip = eye.add(fwd.scale(0.45));
                    prims.add(GizmoPrimitive.line(eye, tip, 0xFFFF4D94, 2.6f, false));
                    prims.add(GizmoPrimitive.line(tip, tip.subtract(fwd.scale(0.09)).add(right.scale(0.06)), 0xFFFF4D94, 2.2f, false));
                    prims.add(GizmoPrimitive.line(tip, tip.subtract(fwd.scale(0.09)).subtract(right.scale(0.06)), 0xFFFF4D94, 2.2f, false));
                }
            }
        }

        // 4. Active placement / relocate raw-triangle highlight + face normal arrow
        if (activeHit != null && activeHit.triangle() != null) {
            DeskTriangle tri = activeHit.triangle();
            prims.add(GizmoPrimitive.line(tri.a(), tri.b(), 0xFFFF7EB3, 1.8f, false));
            prims.add(GizmoPrimitive.line(tri.b(), tri.c(), 0xFFFF7EB3, 1.8f, false));
            prims.add(GizmoPrimitive.line(tri.c(), tri.a(), 0xFFFF7EB3, 1.8f, false));
            Vec hp = activeHit.pos();
            Vec hn = activeHit.normal();
            prims.add(GizmoPrimitive.line(hp,
                    new Vec(hp.x() + hn.x() * 0.22, hp.y() + hn.y() * 0.22, hp.z() + hn.z() * 0.22),
                    0xFF26A6F5, 2.8f, false));
        }

        return new GizmoOverlaySubmission("hexie:cc_studio_gizmos", 0L, RenderPose.IDENTITY, prims);
    }

    private static void addSurfaceRing(List<GizmoPrimitive> prims, PlacedControl ctrl, int argb, float lineWidth) {
        ControlPartDef def = OmniConsoleCatalog.controlPart(ctrl.partId());
        double r = Math.max(0.055, def.pickRadiusM() * ctrl.scale() * 1.25);
        SurfaceFrame f = OmniConsoleMeshRaycaster.frameFromNormal(ctrl.pos(), ctrl.normal(), ctrl.rotDeg());
        Vec lift = f.normal().scale(0.008);
        int segs = 20;
        Vec prev = null;
        for (int i = 0; i <= segs; i++) {
            double ang = (i / (double) segs) * Math.PI * 2.0;
            Vec pt = ctrl.pos().add(lift)
                    .add(f.tangent().scale(Math.cos(ang) * r))
                    .add(f.bitangent().scale(Math.sin(ang) * r));
            if (prev != null) {
                prims.add(GizmoPrimitive.line(prev, pt, argb, lineWidth, false));
            }
            prev = pt;
        }
    }
}
