package willow.train.hexie.traincontrol.customconsole;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2DmiSurface;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCatalog.ControlPartDef;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCatalog.DeskStyleDef;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCatalog.MotionAxis;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig.*;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleMeshLibrary.DeskTriangle;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleMeshRaycaster.MeshHit;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleMeshRaycaster.SurfaceFrame;

/**
 * Pure-Java Zero-BER API-6 visual emitter for the Customizable Driving Console.
 *
 * <p>Emits desk shells (built-in {@link ModelPartRef} OR auto-DMI-cutout / custom-model
 * {@link ProceduralMeshSpec}), animated handles/switches, depressed/lit colored push buttons,
 * embedded DMI shells + live {@link Ctcs2DmiSurface} {@link VectorTextSurface}s, and Channel E
 * editor placement gizmos.</p>
 */
public final class CustomConsoleVisualEmitter {
    /** Exact Ctcs2DmiDisplay.mainSurface() center offset in lkc_x_2000s local frame. */
    private static final Vec DMI_SCREEN_OFFSET = new Vec(-0.000336, -0.007248, -0.0015);
    /** Button cap depression travel along -normal when pressed or latched (6.5 mm inside stationary bezel). */
    private static final double BUTTON_PRESS_DEPTH_M = 0.0065;

    private CustomConsoleVisualEmitter() {}

    /**
     * Emits the complete custom driving console (desk shell + all placed controls + all live DMI screens)
     * into an API-6 {@link RenderSubmission.Builder}.
     *
     * <p>Works identically in static worlds, moving carriages, and real-time editor live previews.</p>
     */
    public static void emitInto(
            RenderSubmission.Builder builder,
            long deskGroupId,
            long controlsGroupId,
            long parentGroupId,
            ActionGroupFrame.GroupKind groupKind,
            long deskRevision,
            long controlsRevision,
            Cell cell,
            Face facing,
            CustomConsoleConfig config,
            Map<String, Integer> controlValues,
            Function<String, WorkbenchMeshData> customMeshLookup,
            CabDisplayState displayState,
            int dmiRangeM,
            long gameTick,
            String surfacePrefix,
            boolean diskCacheableMesh) {
        emitIntoSmooth(builder, deskGroupId, controlsGroupId, parentGroupId, groupKind,
                deskRevision, controlsRevision, cell, facing, config, toDoubleMap(controlValues),
                customMeshLookup, displayState, dmiRangeM, gameTick, surfacePrefix, diskCacheableMesh);
    }

    /**
     * Smoothly-interpolated overload used by {@code CarriageDynamicVisualEmitter} and {@code WorldVisualEmitter}
     * so custom handles rotate and button plungers depress smoothly across ticks in both static world and carriages.
     */
    public static void emitIntoSmooth(
            RenderSubmission.Builder builder,
            long deskGroupId,
            long controlsGroupId,
            long parentGroupId,
            ActionGroupFrame.GroupKind groupKind,
            long deskRevision,
            long controlsRevision,
            Cell cell,
            Face facing,
            CustomConsoleConfig config,
            Map<String, Double> smoothControlValues,
            Function<String, WorkbenchMeshData> customMeshLookup,
            CabDisplayState displayState,
            int dmiRangeM,
            long gameTick,
            String surfacePrefix,
            boolean diskCacheableMesh) {
        if (builder == null || cell == null) return;
        CustomConsoleConfig cfg = config != null ? config : CustomConsoleConfig.DEFAULT;
        Map<String, Double> vals = smoothControlValues != null ? smoothControlValues : Map.of();
        Mat4 orient = ControlSurface.orientMatrix(facing);
        RenderPose cellPose = RenderPose.translated(cell.x(), cell.y(), cell.z());

        // 1. Desk Shell: use ModelPartRef when built-in with 0 DMIs; use carved ProceduralMeshSpec
        //    whenever 1+ DMIs exist (auto-cutout on BOTH built-in & custom models) OR custom desk model is used!
        boolean needsProceduralDesk = cfg.hasCustomModel() || cfg.hasDmi();
        if (!needsProceduralDesk) {
            DeskStyleDef style = CustomConsoleCatalog.deskStyle(cfg.deskStyleId());
            if (!style.modelPath().isEmpty()) {
                ModelPartRef deskRef = new ModelPartRef(
                        style.modelPath(), "cutout", RenderPose.fromMat4(orient), InstanceParams.DEFAULT);
                builder.addGroup(new ActionGroupFrame(
                        deskGroupId, parentGroupId, groupKind, deskRevision, cellPose,
                        Optional.empty(), List.of(deskRef), InstanceParams.DEFAULT));
            }
        } else {
            List<DeskTriangle> rawTris = CustomConsoleMeshLibrary.resolveDeskTriangles(cfg, customMeshLookup);
            List<DeskTriangle> finalTris = cfg.hasDmi()
                    ? CustomConsoleCutoutBuilder.carveDmiCutouts(rawTris, cfg)
                    : rawTris;
            String geomId = "hexie:cc_desk_" + Long.toUnsignedString(deskGroupId, 16) + "_" + Long.toUnsignedString(deskRevision, 16);
            ProceduralMeshSpec mesh = CustomConsoleCutoutBuilder.buildDeskProceduralMesh(
                    geomId, deskRevision, diskCacheableMesh, finalTris, facing);
            if (!mesh.isEmpty()) {
                builder.addProceduralMesh(mesh);
                builder.addGroup(new ActionGroupFrame(
                        deskGroupId, parentGroupId, groupKind, deskRevision, cellPose,
                        Optional.empty(), List.of(ModelPartRef.of(geomId, "solid")), InstanceParams.DEFAULT));
            }
        }

        // 2. Placed Controls + Driver Seats (handles, toggle switches, colored buttons, DMI housings, seats)
        List<ModelPartRef> controlParts = new ArrayList<>(emitControlPartsSmooth(cfg, facing, vals));
        controlParts.addAll(emitSeatParts(cfg, facing));
        if (!controlParts.isEmpty()) {
            builder.addGroup(new ActionGroupFrame(
                    controlsGroupId, parentGroupId, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                    controlsRevision, cellPose,
                    Optional.empty(), controlParts, InstanceParams.DEFAULT));
        }

        // 3. Live DMI LCD VectorTextSurfaces for every placed DMI control
        if (cfg.hasDmi()) {
            CabDisplayState disp = displayState != null ? displayState : DrivingConsoleVisualEmitter.staticBenchDisplayState();
            int dmiIndex = 0;
            for (PlacedControl ctrl : cfg.controls()) {
                if (ctrl.kind() != ControlKind.DMI) continue;
                SurfaceFrame frame = CustomConsoleMeshRaycaster.frameFromNormal(ctrl.pos(), ctrl.normal(), ctrl.rotDeg());
                Mat4 dmiMat = frame.dmiTransform(ctrl.scale());
                Mat4 screenMat = Mat4.translation(cell.x(), cell.y(), cell.z())
                        .mul(orient)
                        .mul(dmiMat)
                        .mul(Mat4.translation(DMI_SCREEN_OFFSET));
                String sid = (surfacePrefix != null ? surfacePrefix : "ccdmi_") + "_" + dmiIndex++;
                VectorTextSurface surf = Ctcs2DmiSurface.buildSurface(
                        sid, parentGroupId, controlsRevision, RenderPose.fromMat4(screenMat), disp, dmiRangeM, gameTick);
                if (surf != null) {
                    builder.addVectorTextSurface(surf);
                }
            }
        }
    }

    /** Emits all placed control {@link ModelPartRef}s in console block-local space (oriented to {@code facing}). */
    public static List<ModelPartRef> emitControlParts(
            CustomConsoleConfig config, Face facing, Map<String, Integer> controlValues) {
        return emitControlPartsSmooth(config, facing, toDoubleMap(controlValues));
    }

    /** Smoothly interpolated control part emitter supporting continuous fractional notch &amp; plunger positions. */
    public static List<ModelPartRef> emitControlPartsSmooth(
            CustomConsoleConfig config, Face facing, Map<String, Double> smoothControlValues) {
        if (config == null || config.controls().isEmpty()) return List.of();
        Map<String, Double> vals = smoothControlValues != null ? smoothControlValues : Map.of();
        Mat4 orient = ControlSurface.orientMatrix(facing);
        List<ModelPartRef> out = new ArrayList<>(config.controls().size() * 2);

        for (PlacedControl ctrl : config.controls()) {
            ControlPartDef def = CustomConsoleCatalog.controlPart(ctrl.partId());
            SurfaceFrame frame = CustomConsoleMeshRaycaster.frameFromNormal(ctrl.pos(), ctrl.normal(), ctrl.rotDeg());

            switch (ctrl.kind()) {
                case HANDLE -> {
                    Mat4 baseMat = orient.mul(frame.controlTransform(ctrl.scale()));
                    if (def.baseModelPath() != null && !def.baseModelPath().isEmpty()) {
                        out.add(new ModelPartRef(def.baseModelPath(), "cutout",
                                RenderPose.fromMat4(baseMat), InstanceParams.DEFAULT));
                    }
                    if (def.movingModelPath() != null && !def.movingModelPath().isEmpty()) {
                        int count = Math.max(2, ctrl.notches().size());
                        double posVal = MathClamp.clamp(
                                vals.getOrDefault(ctrl.uid(), (double) ctrl.defaultNotch()),
                                0.0, (double) (count - 1));
                        double t = posVal / (double) (count - 1);
                        double angleDeg = def.minAngleDeg() + (def.maxAngleDeg() - def.minAngleDeg()) * t;
                        double angleRad = Math.toRadians(angleDeg);
                        Mat4 localMotion = def.motionAxis() == MotionAxis.SPIN_NORMAL
                                ? Mat4.rotationY(angleRad)
                                : Mat4.rotationX(angleRad);
                        Mat4 movingMat = baseMat.mul(localMotion);
                        out.add(new ModelPartRef(def.movingModelPath(), "cutout",
                                RenderPose.fromMat4(movingMat), InstanceParams.DEFAULT));
                    }
                }
                case BUTTON -> {
                    double pressFrac = MathClamp.clamp(vals.getOrDefault(ctrl.uid(), 0.0), 0.0, 1.0);
                    double pressOffset = -BUTTON_PRESS_DEPTH_M * pressFrac;
                    Mat4 baseMat = orient.mul(frame.controlTransform(ctrl.scale()));
                    // Stationary dark metallic bezel stays firmly mounted on the desk face
                    out.add(new ModelPartRef(CustomConsoleCatalog.BUTTON_BASE_MODEL, "cutout",
                            RenderPose.fromMat4(baseMat), InstanceParams.DEFAULT));
                    // Only the colored button plunger cap depresses smoothly into the bezel
                    Mat4 capMat = baseMat.mul(Mat4.translation(0.0, pressOffset, 0.0));
                    String modelPath = CustomConsoleCatalog.buttonModelPath(ctrl.buttonColor());
                    out.add(new ModelPartRef(modelPath, "cutout",
                            RenderPose.fromMat4(capMat), InstanceParams.DEFAULT));
                }
                case DMI -> {
                    String shellModel = ctrl.darkShell()
                            ? CustomConsoleCatalog.DMI_SHELL_DARK
                            : CustomConsoleCatalog.DMI_SHELL_GREY;
                    Mat4 dmiMat = orient.mul(frame.dmiTransform(ctrl.scale()));
                    out.add(new ModelPartRef(shellModel, "solid",
                            RenderPose.fromMat4(dmiMat), InstanceParams.DEFAULT));
                }
            }
        }
        return out;
    }

    private static Map<String, Double> toDoubleMap(Map<String, Integer> ints) {
        if (ints == null || ints.isEmpty()) return Map.of();
        Map<String, Double> out = new java.util.LinkedHashMap<>(ints.size());
        for (Map.Entry<String, Integer> e : ints.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                out.put(e.getKey(), e.getValue().doubleValue());
            }
        }
        return out;
    }

    /** Emits all placed driver seat {@link ModelPartRef}s in console block-local space (oriented to {@code facing}). */
    public static List<ModelPartRef> emitSeatParts(CustomConsoleConfig config, Face facing) {
        if (config == null || config.seats().isEmpty()) return List.of();
        Mat4 orient = ControlSurface.orientMatrix(facing);
        List<ModelPartRef> out = new ArrayList<>(config.seats().size());
        for (PlacedSeat seat : config.seats()) {
            CustomConsoleCatalog.SeatStyleDef def = CustomConsoleCatalog.seatStyle(seat.seatStyleId());
            if (def.modelPath().isEmpty()) continue;
            Mat4 seatMat = orient
                    .mul(Mat4.translation(seat.pos()))
                    .mul(Mat4.rotationY(Math.toRadians(seat.yawDeg())))
                    .mul(Mat4.translation(-def.originOffsetX(), -def.originOffsetY(), -def.originOffsetZ()));
            out.add(new ModelPartRef(def.modelPath(), "cutout", RenderPose.fromMat4(seatMat), InstanceParams.DEFAULT));
        }
        return out;
    }

    /**
     * Builds the Channel E editor overlay highlighting the selected control and live raw-mesh face
     * normal during LMB hold-drag placement.
     */
    public static GizmoOverlaySubmission buildEditorOverlay(
            Cell cell,
            Face facing,
            CustomConsoleConfig config,
            String selectedUid,
            MeshHit dragSurfaceHit) {
        List<GizmoPrimitive> prims = new ArrayList<>();
        Mat4 orient = ControlSurface.orientMatrix(facing);
        Vec originOffset = new Vec(cell.x(), cell.y(), cell.z());

        if (config != null && selectedUid != null) {
            PlacedControl sel = config.findControl(selectedUid);
            if (sel != null) {
                ControlPartDef def = CustomConsoleCatalog.controlPart(sel.partId());
                double r = Math.max(0.045, def.pickRadiusM() * sel.scale());
                double h = Math.max(0.045, def.pickHeightM() * sel.scale());
                Vec pWorld = orient.transformPosition(sel.pos()).add(originOffset);
                Vec nWorld = orient.transformDirection(sel.normal());
                // Koikatsu sakura-pink selection box around selected control
                prims.add(GizmoPrimitive.wireframeBox(
                        new Vec(pWorld.x() - r, pWorld.y() - 0.02, pWorld.z() - r),
                        new Vec(pWorld.x() + r, pWorld.y() + h, pWorld.z() + r),
                        0xFFFF5C93, 2.2f, false));
                // Normal direction axis indicator
                Vec tip = new Vec(pWorld.x() + nWorld.x() * 0.16, pWorld.y() + nWorld.y() * 0.16, pWorld.z() + nWorld.z() * 0.16);
                prims.add(GizmoPrimitive.line(pWorld, tip, 0xFF38D4FF, 2.4f, false));
            }
        }

        if (dragSurfaceHit != null && dragSurfaceHit.triangle() != null) {
            DeskTriangle tri = dragSurfaceHit.triangle();
            Vec a = orient.transformPosition(tri.a()).add(originOffset);
            Vec b = orient.transformPosition(tri.b()).add(originOffset);
            Vec c = orient.transformPosition(tri.c()).add(originOffset);
            // Highlight raw hovered triangle edges in crisp Koikatsu pink
            prims.add(GizmoPrimitive.line(a, b, 0xFFFF7EB3, 2.0f, false));
            prims.add(GizmoPrimitive.line(b, c, 0xFFFF7EB3, 2.0f, false));
            prims.add(GizmoPrimitive.line(c, a, 0xFFFF7EB3, 2.0f, false));
            // Face-normal vector arrow from exact hit point
            Vec hp = orient.transformPosition(dragSurfaceHit.pos()).add(originOffset);
            Vec hn = orient.transformDirection(dragSurfaceHit.normal());
            Vec tip = new Vec(hp.x() + hn.x() * 0.22, hp.y() + hn.y() * 0.22, hp.z() + hn.z() * 0.22);
            prims.add(GizmoPrimitive.line(hp, tip, 0xFF00E5FF, 3.0f, false));
        }

        return new GizmoOverlaySubmission("hexie:cc_editor_overlay", 0L, RenderPose.IDENTITY, prims);
    }

    public static GizmoOverlaySubmission buildEmptyOverlay() {
        return new GizmoOverlaySubmission("hexie:cc_editor_overlay", 0L, RenderPose.IDENTITY, List.of());
    }
}
