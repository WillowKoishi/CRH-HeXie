package willow.train.hexie.custom.workbench;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.picking.CarriagePickVolume;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.bench.BlockStateRotator;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.carrier.DeployAndPickupService;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.packs.series25.Series25Pack;
import willow.train.hexie.consist.CarriagePickVolumes;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistEnd;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.CustomSceneEmitter.WorkbenchLampBucket;
import willow.train.hexie.custom.CustomSceneEmitter.WorkbenchSplitMeshes;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageWorkbenchApplyMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.WorkbenchApplyMsg;
import willow.train.hexie.interaction.CarriageInteractionEngine;
import willow.train.hexie.interaction.CarriageInteractionEngine.InteractOutcome;
import willow.train.hexie.interaction.CarriageInteractionEngine.InteractRequest;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.CouplerHandleKind;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.DragKind;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OutlinerRow;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.ToolMode;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.TransformSpace;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.CouplerSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorDirection;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorMotionType;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorPreset;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampMode;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.RenderLayer;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.custom.workbench.WorkbenchTransform.MirrorAxis;
import willow.train.hexie.custom.workbench.WorkbenchTransform.Rotation90;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;

import static org.junit.jupiter.api.Assertions.*;

class WorkbenchUpgradesTest {

    private static final float EPS = 1e-4f;

    // ==================== 1. Reparenting Preserves Absolute World Transform ====================

    @Test
    void reparentingPreservesAbsoluteBindPoseWorldTransform() {
        Node cube = Node.createCube("child_cube")
                .withPos(0.5f, 0.25f, -0.4f)
                .withRot(10f, 25f, -15f)
                .withScale(1.2f, 0.8f, 1.5f);
        Node grpA = Node.createGroup("grp_a")
                .withPos(1.0f, 0.5f, -2.0f)
                .withRot(0f, 45f, 0f)
                .withScale(1.5f, 1.5f, 1.5f)
                .withChildren(List.of(cube));
        Node grpB = Node.createGroup("grp_b")
                .withPos(-1.5f, 1.25f, 0.75f)
                .withRot(0f, -30f, 0f)
                .withScale(0.75f, 0.75f, 0.75f);

        SceneConfig scene = new SceneConfig(List.of(grpA, grpB), SceneConfig.CURRENT_VERSION);
        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(new Cell(10, 64, -5), scene);

        Mat4 worldBefore = state.worldMatrixOfNode(cube.id());
        Vec[] samples = {
                new Vec(0, 0, 0), new Vec(0.5, 1.0, -0.5),
                new Vec(-0.5, 0.0, 0.5), new Vec(0.25, 0.75, 0.25)
        };
        Vec[] expectedWorld = new Vec[samples.length];
        for (int i = 0; i < samples.length; i++) {
            expectedWorld[i] = worldBefore.transformPosition(samples[i]);
        }

        // Move cube from grpA into grpB
        assertTrue(state.moveNodeToParent(cube.id(), grpB.id(), 0));
        assertEquals(grpB.id(), state.findParentId(cube.id()));
        Mat4 worldInB = state.worldMatrixOfNode(cube.id());
        for (int i = 0; i < samples.length; i++) {
            Vec actual = worldInB.transformPosition(samples[i]);
            assertEquals(expectedWorld[i].x(), actual.x(), 1e-3, "X drifted on move into grpB");
            assertEquals(expectedWorld[i].y(), actual.y(), 1e-3, "Y drifted on move into grpB");
            assertEquals(expectedWorld[i].z(), actual.z(), 1e-3, "Z drifted on move into grpB");
        }

        // Move cube out to top level via reparentSelectedIntoGroup()
        state.selectNode(cube.id());
        assertTrue(state.reparentSelectedIntoGroup());
        assertNull(state.findParentId(cube.id()));
        Mat4 worldAtRoot = state.worldMatrixOfNode(cube.id());
        for (int i = 0; i < samples.length; i++) {
            Vec actual = worldAtRoot.transformPosition(samples[i]);
            assertEquals(expectedWorld[i].x(), actual.x(), 1e-3, "X drifted on reparent to root");
            assertEquals(expectedWorld[i].y(), actual.y(), 1e-3, "Y drifted on reparent to root");
            assertEquals(expectedWorld[i].z(), actual.z(), 1e-3, "Z drifted on reparent to root");
        }
    }

    // ==================== 2. Gizmo Origin at Visual AABB Center ====================

    @Test
    void gizmoOriginSitsAtVisualAabbCenterForNodeGroupAndFallsBackToPivotForEmptyGroup() {
        // BUILTIN_CUBE spans [-0.5..0.5, 0..1, -0.5..0.5]; scaled (2,4,2) at pos (2,1,-1) -> AABB [1..3, 1..5, -2..0], center (2,3,-1)
        Node scaledCube = Node.createCube("tall_cube").withPos(2f, 1f, -1f).withScale(2f, 4f, 2f);
        Node leftCube = Node.createCube("left").withPos(-2f, 0f, 0f);
        Node rightCube = Node.createCube("right").withPos(4f, 2f, 0f);
        Node parentGrp = Node.createGroup("pair_grp").withChildren(List.of(leftCube, rightCube));
        Node emptyGrp = Node.createGroup("empty_grp").withPos(1f, 2f, 3f).withPivot(0.5f, 0.25f, -0.5f);

        Cell anchor = new Cell(10, 64, 20);
        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(
                anchor, new SceneConfig(List.of(scaledCube, parentGrp, emptyGrp), SceneConfig.CURRENT_VERSION));

        state.selectNode(scaledCube.id());
        Vec cubeLocal = state.activeGizmoLocalOrigin(null);
        assertEquals(2.0, cubeLocal.x(), EPS);
        assertEquals(3.0, cubeLocal.y(), EPS);
        assertEquals(-1.0, cubeLocal.z(), EPS);
        Vec cubeWorld = state.activeGizmoWorldOrigin(null);
        assertEquals(12.5, cubeWorld.x(), EPS);
        assertEquals(67.0, cubeWorld.y(), EPS);
        assertEquals(19.5, cubeWorld.z(), EPS);

        // Group with two cubes: X [-2.5..4.5] mid 1.0, Y [0..3] mid 1.5, Z [-0.5..0.5] mid 0.0
        state.selectNode(parentGrp.id());
        Vec grpLocal = state.activeGizmoLocalOrigin(null);
        assertEquals(1.0, grpLocal.x(), EPS);
        assertEquals(1.5, grpLocal.y(), EPS);
        assertEquals(0.0, grpLocal.z(), EPS);

        // Empty group falls back cleanly to pivot (pos + pivot = (1.5, 2.25, 2.5))
        state.selectNode(emptyGrp.id());
        Vec emptyLocal = state.activeGizmoLocalOrigin(null);
        assertEquals(1.5, emptyLocal.x(), EPS);
        assertEquals(2.25, emptyLocal.y(), EPS);
        assertEquals(2.5, emptyLocal.z(), EPS);
    }

    // ==================== 3. 3D Pick Auto-Expands Ancestors & Scrolls Outliner ====================

    @Test
    void threeDClickAutoExpandsAncestorsAndScrollsOutlinerToSelectedRow() {
        List<Node> roots = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            roots.add(Node.createGroup("filler_" + i));
        }
        Node leafCube = Node.createCube("deep_target").withPos(0f, 0f, 0f);
        Node subGrp = Node.createGroup("sub_grp").withChildren(List.of(leafCube));
        Node topGrp = Node.createGroup("top_grp").withChildren(List.of(subGrp));
        roots.add(topGrp);

        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(
                new Cell(0, 64, 0), new SceneConfig(roots, SceneConfig.CURRENT_VERSION));
        state.setOutlinerBounds(0, ModelWorkbenchEditorState.ROW_H * 4); // 4 visible rows
        state.toggleGroupCollapsed(subGrp.id());
        state.toggleGroupCollapsed(topGrp.id());
        state.setOutlinerScroll(0);
        assertTrue(state.isGroupCollapsed(topGrp.id()));
        assertTrue(state.isGroupCollapsed(subGrp.id()));

        // Ray-pick leafCube at world (0.5, 64.5, 0.5)
        assertTrue(state.pickObjectByRay(new double[]{0.5, 64.5, 3.0}, new double[]{0, 0, -1}, true, null));
        assertEquals(leafCube.id(), state.selectedNodeId());
        assertFalse(state.isGroupCollapsed(topGrp.id()), "Top ancestor must auto-expand on 3D pick");
        assertFalse(state.isGroupCollapsed(subGrp.id()), "Sub ancestor must auto-expand on 3D pick");

        List<OutlinerRow> rows = state.outlinerRows();
        int leafIdx = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).id().equals(leafCube.id())) {
                leafIdx = i;
                break;
            }
        }
        assertTrue(leafIdx >= 12);
        assertTrue(leafIdx >= state.outlinerScroll() && leafIdx < state.outlinerScroll() + 4,
                "Outliner scroll=" + state.outlinerScroll() + " must keep row " + leafIdx + " visible");
    }

    // ==================== 4. Coupler Groups, Directory, Compatibility, Assembly/Deploy & Transform ====================

    @Test
    void couplerDirectoryCompatibilityEditorHandlesAssemblyDeployAndTransform() throws IOException {
        // Directory built-ins + custom ID + legacy canonicalization
        assertEquals(CouplerTypeDirectory.ID_KNUCKLE, CouplerSpec.canonicalizeModelId("railways:knuckle"));
        assertEquals("詹氏/通用", CouplerTypeDirectory.displayNameOf(CouplerTypeDirectory.ID_KNUCKLE));
        assertEquals("CRH2A密接", CouplerTypeDirectory.displayNameOf(CouplerTypeDirectory.ID_CRH2_AUTO));
        assertEquals("夏芬伯格", CouplerTypeDirectory.displayNameOf(CouplerTypeDirectory.ID_SCHARFENBERG));

        String customModelId = "testmod:coupler_unit_x";
        CouplerTypeDirectory.registerCustomType(customModelId, "测试车钩X");
        assertEquals("测试车钩X", CouplerTypeDirectory.displayNameOf(customModelId));
        assertTrue(CouplerTypeDirectory.listAll().stream().anyMatch(e -> e.id().equals(customModelId)));
        assertEquals(CouplerTypeDirectory.ID_CRH2_AUTO, CouplerTypeDirectory.nextModelId(CouplerTypeDirectory.ID_KNUCKLE));

        // CouplingRules compatibility for built-ins + custom ID
        CouplingEndpoint epKnuckleA = endpoint(CouplerTypeDirectory.ID_KNUCKLE, CouplingFacing.NORTH);
        CouplingEndpoint epKnuckleB = endpoint("railways:knuckle", CouplingFacing.SOUTH);
        CouplingEndpoint epCrh2A = endpoint(CouplerTypeDirectory.ID_CRH2_AUTO, CouplingFacing.NORTH);
        CouplingEndpoint epScharfA = endpoint(CouplerTypeDirectory.ID_SCHARFENBERG, CouplingFacing.NORTH);
        CouplingEndpoint epScharfB = endpoint(CouplerTypeDirectory.ID_SCHARFENBERG, CouplingFacing.SOUTH);
        CouplingEndpoint epCustomA = endpoint(customModelId, CouplingFacing.NORTH);
        CouplingEndpoint epCustomB = endpoint(customModelId, CouplingFacing.SOUTH);

        assertTrue(CouplingRules.compatible(epKnuckleA, epKnuckleB));
        assertTrue(CouplingRules.compatible(epScharfA, epScharfB));
        assertFalse(CouplingRules.compatible(epKnuckleA, epCrh2A));
        assertFalse(CouplingRules.compatible(epKnuckleA, epScharfA));
        assertTrue(CouplingRules.compatible(epCustomA, epCustomB));
        assertFalse(CouplingRules.compatible(epCustomA, epKnuckleA));

        // Editor state coupler controls, virtual rows, and gizmo drag
        Node couplerGrp = Node.createGroup("front_coupler").withChildren(List.of(Node.createCube("head")));
        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(
                new Cell(0, 64, 0), new SceneConfig(List.of(couplerGrp), SceneConfig.CURRENT_VERSION));
        state.setTopRootType(couplerGrp.id(), NodeType.COUPLER);
        state.setCouplerModelId(couplerGrp.id(), customModelId);
        state.setCouplerFacing(couplerGrp.id(), Face.SOUTH);
        state.setCouplerMaxExtension(couplerGrp.id(), 0.75f, true);

        assertTrue(state.outlinerRows().stream().anyMatch(OutlinerRow::isCouplerPivot));
        assertTrue(state.outlinerRows().stream().anyMatch(OutlinerRow::isCouplerContact));

        state.selectCouplerPivot(couplerGrp.id());
        assertTrue(state.isEditingCouplerPivot());
        assertEquals(CouplerHandleKind.PIVOT, state.selectedCouplerHandleKind());
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z, 0.25f, true);
        assertEquals(0.25f, state.couplerSpec(couplerGrp.id()).pivotZ(), EPS);

        state.selectCouplerContact(couplerGrp.id());
        assertTrue(state.isEditingCouplerContact());
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z, 0.90f, true);
        assertEquals(0.90f, state.couplerSpec(couplerGrp.id()).contactZ(), EPS);

        // End-to-end CarriageAssemblyBench -> .crh -> DeployAndPickupService canonical CouplingEndpoint
        Node northCoupler = Node.createGroup("wb_coupler")
                .withNodeType(NodeType.COUPLER)
                .withCouplerSpec(new CouplerSpec(customModelId, Face.NORTH, 0.0f, 0.5f, 0.1f, 0.0f, 0.5f, -0.8f, 0.65f))
                .withChildren(List.of(Node.createCube("body")));
        SceneConfig couplerScene = new SceneConfig(List.of(northCoupler), SceneConfig.CURRENT_VERSION);
        ModelWorkbenchCellData couplerCellData = WorkbenchModels.toCellData(couplerScene, false);
        assertTrue(couplerCellData.hasCouplerRoots());

        // WorkbenchTransform transforms CouplerSpec on both SceneConfig and ModelWorkbenchCellData
        CouplerSpec rot90 = WorkbenchTransform.rotate(couplerScene, Rotation90.CW_90).roots().get(0).couplerSpec();
        assertEquals(Face.EAST, rot90.facing());
        assertEquals(-0.1f, rot90.pivotX(), EPS);
        assertEquals(0.8f, rot90.contactX(), EPS);

        CouplerSpec mirZ = WorkbenchTransform.mirror(couplerScene, MirrorAxis.LEFT_RIGHT).roots().get(0).couplerSpec();
        assertEquals(Face.SOUTH, mirZ.facing());
        assertEquals(-0.1f, mirZ.pivotZ(), EPS);
        assertEquals(0.8f, mirZ.contactZ(), EPS);

        ModelWorkbenchCellData.CouplerSpec z0Rot90 =
                WorkbenchTransform.rotate(couplerCellData, Rotation90.CW_90).roots().get(0).couplerSpec();
        assertEquals(Face.EAST, z0Rot90.facing());
        assertEquals(0.8f, z0Rot90.contactX(), EPS);

        // Assemble in CarriageAssemblyBench & deploy via DeployAndPickupService
        try (ContentAssetStore assetStore = new ContentAssetStore(null)) {
            CarriageAssemblyBench bench = new CarriageAssemblyBench(new Cell(0, 60, 0), Face.NORTH);
            assertTrue(bench.insertEmptyFloppy(StorageMediaRef.empty(StorageMediaRef.MediaKind.FLOPPY)).success());

            Cell origin = bench.captureOrigin();
            CarriageBlockSpace worldSpace = new CarriageBlockSpace(UUID.randomUUID(), 1L, Map.of());
            worldSpace.setBlock(origin, new BlockStateData(BlockId.hexie("hx_standard_bogey")), BlockSpace.WriteMode.STRUCTURE_RAW);
            worldSpace.setBlock(new Cell(origin.x(), origin.y() + 1, origin.z() - 2),
                    new BlockStateData(BlockId.hexie("model_workbench"), Map.of("facing", "north"), Optional.of(couplerCellData)),
                    BlockSpace.WriteMode.STRUCTURE_RAW);

            CarriageAssemblyBench.ExtractResult extracted = bench.extractPackAndClear(
                    worldSpace, assetStore, HexieCore.archives(), HexieCore.couplers(), "tester", 1_700_000_000_000L, "3.1.0");
            assertTrue(extracted.success(), "Bench extract failed: " + extracted.message());
            List<CrhArchive.CouplerSnapshot> snaps = extracted.archive().carriages().get(0).couplers();
            assertEquals(1, snaps.size());
            assertEquals(customModelId, snaps.get(0).profileId());
            assertEquals(CouplingFacing.NORTH, snaps.get(0).facing());
            assertEquals(0.65, snaps.get(0).reachMeters(), 1e-4);

            ConsistManager consistManager = new ConsistManager();
            DeployAndPickupService.RailHit railHit = new DeployAndPickupService.RailHit(
                    new DirectedEdge(1L, Direction.FORWARD), 5.0, new Point3(0.0, 64.0, 0.0));
            DeployAndPickupService.DeployResult deployed = DeployAndPickupService.deployOntoRail(
                    extracted.floppyRef(), railHit, consistManager, assetStore,
                    HexieCore.archives(), HexieCore.bogeys(), HexieCore.couplers());
            assertTrue(deployed.success(), "Deploy failed: " + deployed.message());

            UUID carId = deployed.spawnedConsist().orderedCarriages().get(0);
            CarriageDefinition carDef = consistManager.definition(carId).orElseThrow();
            assertEquals(1, carDef.baseCouplings().size());
            CouplingEndpoint deployedEp = carDef.baseCouplings().get(0);
            assertEquals(customModelId, deployedEp.model());
            assertEquals(CouplingFacing.NORTH, deployedEp.facing());
            assertEquals(0.65, deployedEp.maxExtension(), 1e-4);
            assertEquals(0.1, deployedEp.axis().z(), 1e-4);
            assertEquals(-0.8, deployedEp.complete().z(), 1e-4);
            assertTrue(CouplingRules.canCouple(deployedEp, epCustomB));
        }
    }

    private static CouplingEndpoint endpoint(String model, CouplingFacing facing) {
        return new CouplingEndpoint(
                UUID.randomUUID(), new Point3(0.5, 0.5, 0.5), facing,
                new CouplingEndpoint.Axis(0.0, 0.0), new Point3(0.0, 0.0, -0.75), new Point3(0.0, 0.0, -0.75),
                CouplingKind.RIGID, 0.5, model, null);
    }

    // ==================== 5. LampSpec & CustomSceneEmitter Normal/Emissive Split ====================

    @Test
    void lampSpecSplitsNormalAndEmissiveMeshesWithHdrIntensityAndEditorUndo() {
        Node body = Node.createCube("car_body");
        Node alwaysChild = Node.createCube("interior_light");
        Node headlightChild = Node.createCube("head_lamp")
                .withLampSpec(new LampSpec(LampMode.HEADLIGHT, 2.4f));
        Node alwaysGrp = Node.createGroup("lamp_grp")
                .withLampSpec(new LampSpec(LampMode.ALWAYS, 1.8f))
                .withChildren(List.of(alwaysChild, headlightChild));
        Node taillight = Node.createCube("tail_lamp")
                .withLampSpec(new LampSpec(LampMode.TAILLIGHT, 1.2f));

        SceneConfig scene = new SceneConfig(List.of(body, alwaysGrp, taillight), SceneConfig.CURRENT_VERSION);
        assertTrue(CustomSceneEmitter.hasAnyLampNode(scene));
        assertTrue(CustomSceneEmitter.hasAnyDirectionalLampNode(scene));

        WorkbenchSplitMeshes split = CustomSceneEmitter.buildWorkbenchSplitMeshes(
                "wb_lamp_split", 1L, scene, 0f, h -> null, h -> false);
        assertEquals(12, split.normalMesh().triangles().size());
        assertEquals(3, split.lampBuckets().size());

        WorkbenchLampBucket alwaysB = split.lampBuckets().stream()
                .filter(b -> b.mode() == LampMode.ALWAYS).findFirst().orElseThrow();
        WorkbenchLampBucket headB = split.lampBuckets().stream()
                .filter(b -> b.mode() == LampMode.HEADLIGHT).findFirst().orElseThrow();
        WorkbenchLampBucket tailB = split.lampBuckets().stream()
                .filter(b -> b.mode() == LampMode.TAILLIGHT).findFirst().orElseThrow();

        assertEquals(12, alwaysB.mesh().triangles().size());
        assertEquals(1.8f, alwaysB.intensity(), EPS);
        assertTrue(alwaysB.litParams().emissive());
        assertEquals(15, alwaysB.litParams().blockLightOverride());
        assertEquals(15, alwaysB.litParams().skyLightOverride());
        assertEquals(1.8f, alwaysB.litParams().shaderParams().get("emissive"), EPS);

        assertEquals(12, headB.mesh().triangles().size());
        assertEquals(2.4f, headB.intensity(), EPS);
        assertEquals(12, tailB.mesh().triangles().size());
        assertEquals(1.2f, tailB.intensity(), EPS);

        // Editor state lamp controls + undo/redo
        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(new Cell(0, 64, 0), scene);
        state.selectNode(body.id());
        state.setNodeLampMode(body.id(), LampMode.HEADLIGHT);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_LAMP_INTENSITY, 2.25f, true);
        assertEquals(LampMode.HEADLIGHT, state.findNode(body.id()).lampSpec().mode());
        assertEquals(2.25f, state.findNode(body.id()).lampSpec().intensity(), EPS);
        assertEquals(LampMode.HEADLIGHT, state.outlinerRows().get(0).lampMode());
        assertTrue(state.undo());
        assertEquals(LampSpec.DEFAULT_INTENSITY, state.findNode(body.id()).lampSpec().intensity(), EPS);
        assertTrue(state.undo());
        assertEquals(LampMode.OFF, state.findNode(body.id()).lampSpec().mode());
    }

    // ==================== 6. Cumulative Drag Snapping ====================

    @Test
    void cumulativeGizmoDragSnapsLinearAndRotationAccurately() {
        Node cube = Node.createCube("snap_cube");
        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(
                new Cell(0, 64, 0), new SceneConfig(List.of(cube), SceneConfig.CURRENT_VERSION));
        state.setToolMode(ToolMode.MOVE);

        // Default linear snap = 1/16 (0.0625)
        state.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_X);
        state.applyGizmoDragDelta(0.04f, 0.0f, false, false);
        assertEquals(0.0625f, state.findNode(cube.id()).posX(), EPS);
        state.applyGizmoDragDelta(0.04f, 0.0f, false, false); // accum = 0.08 -> still 0.0625
        assertEquals(0.0625f, state.findNode(cube.id()).posX(), EPS);
        state.applyGizmoDragDelta(0.04f, 0.0f, false, false); // accum = 0.12 -> 0.125
        assertEquals(0.125f, state.findNode(cube.id()).posX(), EPS);
        state.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);

        // Ctrl linear snap = 0.1
        state.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_Y);
        state.applyGizmoDragDelta(0.14f, 0.0f, true, false);
        assertEquals(0.1f, state.findNode(cube.id()).posY(), EPS);
        state.applyGizmoDragDelta(0.03f, 0.0f, true, false); // accum = 0.17 -> 0.2
        assertEquals(0.2f, state.findNode(cube.id()).posY(), EPS);
        state.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);

        // Shift linear snap = 0.01
        state.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_Z);
        state.applyGizmoDragDelta(0.014f, 0.0f, false, true);
        assertEquals(0.01f, state.findNode(cube.id()).posZ(), EPS);
        state.applyGizmoDragDelta(0.004f, 0.0f, false, true); // accum = 0.018 -> 0.02
        assertEquals(0.02f, state.findNode(cube.id()).posZ(), EPS);
        state.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);

        // Rotation snap: default 15 deg, Ctrl 5 deg, Shift 1 deg
        state.setToolMode(ToolMode.ROTATE);
        state.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_Y);
        state.applyGizmoDragDelta(0.0f, 10.0f, false, false);
        assertEquals(15.0f, state.findNode(cube.id()).rotY(), 1e-2f);
        state.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);

        state.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_Y);
        state.applyGizmoDragDelta(0.0f, 7.0f, true, false); // +5 -> 20
        assertEquals(20.0f, state.findNode(cube.id()).rotY(), 1e-2f);
        state.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);

        state.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_Y);
        state.applyGizmoDragDelta(0.0f, 2.4f, false, true); // +2 -> 22
        assertEquals(22.0f, state.findNode(cube.id()).rotY(), 1e-2f);
        state.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);
    }

    // ==================== 7. Outliner Scrollbar Thumb & Drag ====================

    @Test
    void outlinerScrollbarThumbMathAndDragWorkAccurately() {
        List<Node> roots = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            roots.add(Node.createGroup("item_" + i));
        }
        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(
                new Cell(0, 64, 0), new SceneConfig(roots, SceneConfig.CURRENT_VERSION));
        // When all rows fit, thumb is null
        state.setOutlinerBounds(100, 100 + ModelWorkbenchEditorState.ROW_H * 25);
        assertNull(state.computeOutlinerScrollbarThumb(100, 200));

        // 20 rows, 5 visible -> maxScroll = 15, thumbH = 100 * 5 / 20 = 25
        state.setOutlinerBounds(100, 100 + ModelWorkbenchEditorState.ROW_H * 5);
        int[] thumb = state.computeOutlinerScrollbarThumb(100, 100);
        assertNotNull(thumb);
        assertEquals(100, thumb[0]);
        assertEquals(25, thumb[1]);
        assertEquals(15, thumb[2]);

        // Grab thumb center (y=112) and drag to bottom (y=188 -> thumb top at 175 -> scroll = 15)
        assertTrue(state.beginOutlinerScrollbarDrag(112, 100, 100));
        assertEquals(DragKind.OUTLINER_SCROLLBAR, state.dragKind());
        state.updateOutlinerScrollbarFromMouse(188);
        assertEquals(15, state.outlinerScroll());
        state.updateOutlinerScrollbarFromMouse(112);
        assertEquals(0, state.outlinerScroll());
    }

    // ==================== 8. Sub-Group Auto-Fit Collision Boxes & Recursive Support ====================

    @Test
    void subGroupAutoFitCollisionBoxesStoreInSubGroupAnimateWithDoorAndTransformRecursively() {
        Node panelCube = Node.createCube("panel_cube").withPos(1f, 0f, 0f);
        Node subGrp = Node.createGroup("sub_panel").withChildren(List.of(panelCube));
        Node doorRoot = Node.createGroup("door_root")
                .withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.SLIDING, DoorDirection.POS_X, DoorDirection.NEG_Z))
                .withChildren(List.of(subGrp));

        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(
                new Cell(0, 64, 0), new SceneConfig(List.of(doorRoot), SceneConfig.CURRENT_VERSION));

        state.selectNode(subGrp.id());
        CollisionBox fitted = state.addCollisionBox(true, null);
        assertNotNull(fitted);
        // Stored inside subGrp (not hoisted to doorRoot)
        assertTrue(state.findNode(doorRoot.id()).collisionBoxes().isEmpty());
        assertEquals(1, state.findNode(subGrp.id()).collisionBoxes().size());
        // Cube at local (1,0,0) -> anchor-space X [1.0..2.0], Y [0.0..1.0], Z [0.0..1.0]
        assertEquals(1.0f, fitted.minX(), EPS);
        assertEquals(2.0f, fitted.maxX(), EPS);

        // SceneConfig, ModelWorkbenchCellData, and CarriagePickVolumes recursively collect & animate sub-group box
        SceneConfig scene = state.currentDraft();
        CollisionBox openBox = scene.doorCollisionBoxes(1.0f).get(0);
        assertEquals(1.85f, openBox.minX(), EPS);
        assertEquals(2.85f, openBox.maxX(), EPS);

        ModelWorkbenchCellData cellData = WorkbenchModels.toCellData(scene, true);
        assertEquals(1, cellData.doorCollisionBoxes(1.0f).size());
        assertEquals(1.85f, cellData.doorCollisionBoxes(1.0f).get(0).minX(), EPS);

        BlockStateData wbState = new BlockStateData(
                BlockId.hexie("model_workbench"), Map.of("facing", "north", "open", "true"), Optional.of(cellData));
        List<CarriagePickVolume> vols = CarriagePickVolumes.build(Map.of(new Cell(0, 0, 0), wbState));
        assertEquals(1, vols.size());
        assertEquals(PickSubPart.DOOR_LEAF, vols.get(0).subPart());
        assertEquals(1.85, vols.get(0).localBox().minX(), 1e-4);

        // WorkbenchTransform recursively transforms descendant sub-group collision boxes on SceneConfig & CellData
        SceneConfig rotScene = WorkbenchTransform.rotate(scene, Rotation90.CW_90);
        CollisionBox rotSubBox = rotScene.roots().get(0).children().get(0).collisionBoxes().get(0);
        // CW_90 around (0.5, 0.5): x [1..2], z [0..1] -> x' = [1-1..1-0] = [0..1], z' = [1..2]
        assertEquals(0.0f, rotSubBox.minX(), EPS);
        assertEquals(1.0f, rotSubBox.maxX(), EPS);
        assertEquals(1.0f, rotSubBox.minZ(), EPS);
        assertEquals(2.0f, rotSubBox.maxZ(), EPS);

        ModelWorkbenchCellData rotCell = WorkbenchTransform.rotate(cellData, Rotation90.CW_90);
        ModelWorkbenchCellData.CollisionBox z0RotSubBox = rotCell.roots().get(0).children().get(0).collisionBoxes().get(0);
        assertEquals(1.0f, z0RotSubBox.minZ(), EPS);
        assertEquals(2.0f, z0RotSubBox.maxZ(), EPS);
    }

    // ==================== 9. Glass Opacity Alpha Modulation ====================

    @Test
    void glassOpacityModulatesTexturedAndUntexturedGlassAlphaAndSupportsInheritanceOverride() {
        String texHash = "1111111111111111111111111111111111111111111111111111111111111111";
        String meshHash = "2222222222222222222222222222222222222222222222222222222222222222";
        WorkbenchMeshData.Tri tri = new WorkbenchMeshData.Tri(
                0, 0, 0, 0, 0, 0, 1, 0, 0,
                1, 0, 0, 0, 0, 1, 1, 0,
                0, 1, 0, 0, 0, 1, 0, 1);
        WorkbenchMeshData mesh = new WorkbenchMeshData(
                List.of(new WorkbenchMeshData.MaterialGroup(texHash, 0xFFFFFFFF, false)), List.of(tri));

        Node inheritedTex = Node.createImportedModel("tex_glass", meshHash, "", "obj");
        Node overrideChild = Node.createCube("custom_opacity_glass")
                .withRenderLayer(RenderLayer.GLASS)
                .withGlassOpacity(0.25f);
        Node glassGrp = Node.createGroup("glass_grp")
                .withRenderLayer(RenderLayer.GLASS)
                .withGlassOpacity(0.80f)
                .withChildren(List.of(inheritedTex, overrideChild));

        ProceduralMeshSpec spec = CustomSceneEmitter.buildWorkbenchStaticMesh(
                "wb_glass_op", 1L, new SceneConfig(List.of(glassGrp), 1),
                true, false, 0, 0, 0, h -> meshHash.equals(h) ? mesh : null, texHash::equals);

        ProceduralMeshSpec.Tri texTri = spec.triangles().stream()
                .filter(t -> t.materialId().contains(texHash)).findFirst().orElseThrow();
        assertEquals(Math.round(255 * 0.80f), (texTri.argb() >>> 24) & 0xFF);

        ProceduralMeshSpec.Tri overrideTri = spec.triangles().stream()
                .filter(t -> t.materialId().equals("hexie:window_glass")).findFirst().orElseThrow();
        assertEquals(Math.round(255 * 0.25f), (overrideTri.argb() >>> 24) & 0xFF);

        // Opacity 1.0 preserves full 255 alpha
        Node opaqueGlass = Node.createImportedModel("full_alpha_glass", meshHash, "", "obj")
                .withRenderLayer(RenderLayer.GLASS)
                .withGlassOpacity(1.0f);
        ProceduralMeshSpec fullSpec = CustomSceneEmitter.buildWorkbenchStaticMesh(
                "wb_glass_full", 2L, new SceneConfig(List.of(opaqueGlass), 1),
                true, false, 0, 0, 0, h -> meshHash.equals(h) ? mesh : null, texHash::equals);
        assertEquals(255, (fullSpec.triangles().get(0).argb() >>> 24) & 0xFF);
    }

    // ==================== 10. TransformSpace LOCAL vs WORLD Matrix Rotation ====================

    @Test
    void transformSpaceLocalVsWorldRotatesAroundCenterWithoutGimbalLockTumbling() {
        // Cube pre-rotated +90 deg around Y: local +X points along world -Z, local +Z points along world +X
        Node cube = Node.createCube("rot_cube").withPos(2f, 1f, 0f).withRot(0f, 90f, 0f);
        SceneConfig scene = new SceneConfig(List.of(cube), SceneConfig.CURRENT_VERSION);

        // WORLD X +90 deg: local +Y=(0,1,0) tilts toward world +Z=(0,0,1)
        ModelWorkbenchEditorState worldState = new ModelWorkbenchEditorState(new Cell(0, 64, 0), scene);
        assertEquals(TransformSpace.LOCAL, worldState.transformSpace());
        worldState.toggleTransformSpace();
        assertEquals(TransformSpace.WORLD, worldState.transformSpace());
        Vec centerBefore = worldState.activeGizmoLocalOrigin(null);
        worldState.setToolMode(ToolMode.ROTATE);
        worldState.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_X);
        worldState.applyGizmoDragDelta(0.0f, 90.0f, false, false);
        worldState.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);

        Mat4 worldRotMat = worldState.localMatrixOfNode(cube.id());
        Vec upAfterWorldX = worldRotMat.transformNormal(new Vec(0, 1, 0));
        assertEquals(0.0, upAfterWorldX.x(), 1e-3);
        assertEquals(0.0, upAfterWorldX.y(), 1e-3);
        assertEquals(1.0, upAfterWorldX.z(), 1e-3);
        Vec centerAfterWorld = worldState.activeGizmoLocalOrigin(null);
        assertEquals(centerBefore.x(), centerAfterWorld.x(), 1e-3);
        assertEquals(centerBefore.y(), centerAfterWorld.y(), 1e-3);
        assertEquals(centerBefore.z(), centerAfterWorld.z(), 1e-3);

        // LOCAL X +90 deg: local X points along world -Z, so local +Y tilts toward world +X=(1,0,0)!
        ModelWorkbenchEditorState localState = new ModelWorkbenchEditorState(new Cell(0, 64, 0), scene);
        assertEquals(TransformSpace.LOCAL, localState.transformSpace());
        localState.setToolMode(ToolMode.ROTATE);
        localState.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_X);
        localState.applyGizmoDragDelta(0.0f, 90.0f, false, false);
        localState.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);

        Mat4 localRotMat = localState.localMatrixOfNode(cube.id());
        Vec upAfterLocalX = localRotMat.transformNormal(new Vec(0, 1, 0));
        assertEquals(1.0, upAfterLocalX.x(), 1e-3);
        assertEquals(0.0, upAfterLocalX.y(), 1e-3);
        assertEquals(0.0, upAfterLocalX.z(), 1e-3);
    }

    // ==================== 11. Multi-Select & Batch Operations ====================

    @Test
    void multiSelectCtrlToggleShiftRangeAndBatchOperationsWorkCleanly() {
        Node c0 = Node.createCube("c0").withPos(0f, 0f, 0f);
        Node c1 = Node.createCube("c1").withPos(1f, 0f, 0f);
        Node c2 = Node.createCube("c2").withPos(2f, 0f, 0f);
        Node c3 = Node.createCube("c3").withPos(3f, 0f, 0f);
        Node targetGrp = Node.createGroup("target_grp");
        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(
                new Cell(0, 64, 0),
                new SceneConfig(List.of(c0, c1, c2, c3, targetGrp), SceneConfig.CURRENT_VERSION));

        List<OutlinerRow> rows = state.outlinerRows();
        // Click c0, Shift-click c2 -> {c0, c1, c2}
        state.clickOutlinerRow(rows.get(0), false, false, 100L);
        state.clickOutlinerRow(rows.get(2), false, true, 500L);
        assertEquals(Set.of(c0.id(), c1.id(), c2.id()), state.selectedNodeIds());
        assertEquals(3, state.selectedNodeCount());

        // Ctrl-click c1 -> toggles c1 off -> {c0, c2}
        state.clickOutlinerRow(rows.get(1), true, false, 900L);
        assertEquals(Set.of(c0.id(), c2.id()), state.selectedNodeIds());

        // Batch renderLayer & lampMode
        state.setNodeRenderLayer(c0.id(), RenderLayer.GLASS);
        assertEquals(RenderLayer.GLASS, state.findNode(c0.id()).renderLayer());
        assertEquals(RenderLayer.AUTO, state.findNode(c1.id()).renderLayer());
        assertEquals(RenderLayer.GLASS, state.findNode(c2.id()).renderLayer());

        state.setNodeLampMode(c0.id(), LampMode.HEADLIGHT);
        assertEquals(LampMode.HEADLIGHT, state.findNode(c0.id()).lampSpec().mode());
        assertEquals(LampMode.OFF, state.findNode(c1.id()).lampSpec().mode());
        assertEquals(LampMode.HEADLIGHT, state.findNode(c2.id()).lampSpec().mode());

        // Batch MOVE gizmo translates both c0 and c2 by +0.5 X (c1 untouched)
        state.setToolMode(ToolMode.MOVE);
        state.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_X);
        state.applyGizmoDragDelta(0.5f, 0.0f, false, false);
        state.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);
        assertEquals(0.5f, state.findNode(c0.id()).posX(), EPS);
        assertEquals(1.0f, state.findNode(c1.id()).posX(), EPS);
        assertEquals(2.5f, state.findNode(c2.id()).posX(), EPS);

        // Batch auto-fit collision box spans combined {c0, c2} X range [0.5..3.5]
        CollisionBox combinedBox = state.addCollisionBox(true, null);
        assertNotNull(combinedBox);
        assertEquals(0.5f, combinedBox.minX(), EPS);
        assertEquals(3.5f, combinedBox.maxX(), EPS);

        // Re-select {c0, c2}, batch duplicate, batch reparent, batch delete
        rows = state.outlinerRows();
        OutlinerRow rowC0 = rows.stream().filter(r -> r.id().equals(c0.id())).findFirst().orElseThrow();
        OutlinerRow rowC2 = rows.stream().filter(r -> r.id().equals(c2.id())).findFirst().orElseThrow();
        state.clickOutlinerRow(rowC0, false, false, 1500L);
        state.clickOutlinerRow(rowC2, true, false, 1900L);
        assertEquals(2, state.selectedNodeCount());

        int beforeDup = state.currentDraft().roots().size();
        assertTrue(state.duplicateSelected());
        assertEquals(beforeDup + 2, state.currentDraft().roots().size());
        assertEquals(2, state.selectedNodeCount());

        // Batch delete removes both newly duplicated nodes in one step
        assertTrue(state.deleteSelected());
        assertEquals(beforeDup, state.currentDraft().roots().size());

        // Batch reparent {c0, c2} into targetGrp
        rows = state.outlinerRows();
        rowC0 = rows.stream().filter(r -> r.id().equals(c0.id())).findFirst().orElseThrow();
        rowC2 = rows.stream().filter(r -> r.id().equals(c2.id())).findFirst().orElseThrow();
        state.clickOutlinerRow(rowC0, false, false, 2500L);
        state.clickOutlinerRow(rowC2, true, false, 2900L);
        assertTrue(state.reparentSelectedIntoGroup());
        assertEquals(targetGrp.id(), state.findParentId(c0.id()));
        assertEquals(targetGrp.id(), state.findParentId(c2.id()));
    }

    // ==================== 12. v5 .crh / Binary Codecs Round-Trip & v4 Backward Compat ====================

    @Test
    void v5PersistenceRoundTripsCouplerLampGlassOpacityAndNestedBoxesWithV4BackwardCompat() throws IOException {
        CollisionBox nestedBox = new CollisionBox("cb_sub", "sub_box", 0.2f, 0f, 0.2f, 0.8f, 1.2f, 0.8f, true);
        Node subLampGlass = Node.createGroup("sub_lg")
                .withRenderLayer(RenderLayer.GLASS)
                .withGlassOpacity(0.35f)
                .withLampSpec(new LampSpec(LampMode.HEADLIGHT, 2.25f))
                .withCollisionBoxes(List.of(nestedBox))
                .withChildren(List.of(Node.createCube("lens")));
        Node couplerRoot = Node.createGroup("v5_coupler")
                .withNodeType(NodeType.COUPLER)
                .withCouplerSpec(new CouplerSpec("mymod:v5_hook", Face.WEST, -0.1f, 0.45f, 0.05f, -0.85f, 0.45f, 0.05f, 0.9f))
                .withChildren(List.of(subLampGlass));
        SceneConfig scene = new SceneConfig(List.of(couplerRoot), SceneConfig.CURRENT_VERSION);

        ModelWorkbenchCellData cellData = WorkbenchModels.toCellData(scene, false);
        assertEquals(5, cellData.version());

        // CellPayloadBinaryCodec v5 round-trip
        ModelWorkbenchCellData decodedCell = assertInstanceOf(
                ModelWorkbenchCellData.class,
                CellPayloadBinaryCodec.decode(CellPayloadBinaryCodec.encode(cellData)));
        assertEquals(cellData, decodedCell);
        assertEquals(scene, WorkbenchModels.fromCellData(decodedCell));

        // .crh archive round-trip
        BlockStateData wbBlock = new BlockStateData(
                BlockId.hexie("model_workbench"), Map.of("facing", "north"), Optional.of(cellData));
        CrhArchive.CarriageEntry car = new CrhArchive.CarriageEntry(
                3, 3, 5, 2.5, 2.5, false, Map.of(new Cell(0, 0, 0), wbBlock), List.of(), List.of(), Map.of());
        CrhArchive archive = new CrhArchive(
                CrhArchive.Kind.CARRIAGE, "v5_test", "tester", 1_700_000_000_000L, "3.1.0",
                List.of(car), List.of(), Map.of());
        CrhArchive decodedArchive = CrhArchiveCodec.decode(CrhArchiveCodec.encode(archive));
        ModelWorkbenchCellData crhCell = assertInstanceOf(
                ModelWorkbenchCellData.class,
                decodedArchive.carriages().get(0).blocks().get(new Cell(0, 0, 0)).payload().orElseThrow());
        assertEquals(scene, WorkbenchModels.fromCellData(crhCell));

        // CustomBinaryCodec round-trips
        assertEquals(scene, CustomBinaryCodec.decodeWorkbench(CustomBinaryCodec.encodeWorkbench(scene)));
        WorkbenchApplyMsg applyMsg = CustomBinaryCodec.decodeWorkbenchApply(
                CustomBinaryCodec.encodeWorkbenchApply(new WorkbenchApplyMsg(new Cell(5, 64, 5), scene)));
        assertEquals(scene, applyMsg.config());
        CarriageWorkbenchApplyMsg carMsg = CustomBinaryCodec.decodeCarriageWorkbenchApply(
                CustomBinaryCodec.encodeCarriageWorkbenchApply(
                        new CarriageWorkbenchApplyMsg(UUID.randomUUID(), new Cell(0, 1, 0), scene)));
        assertEquals(scene, carMsg.config());

        ByteArrayOutputStream nodeBytes = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(nodeBytes)) {
            CustomBinaryCodec.writeNode(dos, couplerRoot, 0);
        }
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(nodeBytes.toByteArray()))) {
            assertEquals(couplerRoot, CustomBinaryCodec.readNode(dis, 0));
        }

        // Legacy v4 stream (has renderLayer, omits v5 glassOpacity / lampSpec / couplerSpec) decodes cleanly with defaults
        ByteArrayOutputStream v4Bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(v4Bytes)) {
            out.writeByte(CellPayload.TAG_MODEL_WORKBENCH);
            out.writeInt(4); // legacy v4
            out.writeBoolean(false);
            out.writeInt(1); // 1 root
            writeLenUtf(out, "grp_v4");
            writeLenUtf(out, "legacy_v4_glass");
            out.writeBoolean(true); out.writeBoolean(true); out.writeBoolean(false);
            out.writeFloat(0f); out.writeFloat(0f); out.writeFloat(0f);
            out.writeFloat(0f); out.writeFloat(0f); out.writeFloat(0f);
            out.writeFloat(1f); out.writeFloat(1f); out.writeFloat(1f);
            out.writeFloat(0f); out.writeFloat(0f); out.writeFloat(0f);
            writeLenUtf(out, ""); writeLenUtf(out, ""); writeLenUtf(out, "");
            out.writeByte(ModelWorkbenchCellData.NodeType.STATIC.ordinal());
            out.writeInt(20);
            out.writeInt(0); // keyframes
            out.writeInt(0); // collisionBoxes
            out.writeInt(0); // doorInteractBoxes (v2)
            out.writeBoolean(false); // hasPreset (v3)
            out.writeByte(ModelWorkbenchCellData.RenderLayer.GLASS.ordinal()); // v4 renderLayer
            out.writeInt(0); // children
            out.writeInt(0); // spawnedColliderOffsets
        }
        ModelWorkbenchCellData decodedV4 = assertInstanceOf(
                ModelWorkbenchCellData.class, CellPayloadBinaryCodec.decode(v4Bytes.toByteArray()));
        ModelWorkbenchCellData.WorkbenchNode z0v4 = decodedV4.roots().get(0);
        assertEquals(ModelWorkbenchCellData.RenderLayer.GLASS, z0v4.renderLayer());
        assertEquals(ModelWorkbenchCellData.WorkbenchNode.DEFAULT_GLASS_OPACITY, z0v4.glassOpacity(), EPS);
        assertEquals(ModelWorkbenchCellData.LampSpec.NONE, z0v4.lampSpec());
        assertNull(z0v4.couplerSpec());
    }

    private static void writeLenUtf(DataOutputStream out, String s) throws IOException {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    // ==================== 13. Deployed Suixindao Coupler Unified Pick & Right-Click Coupling ====================

    @Test
    void deployedSuixindaoCouplerEmitsCouplerHeadAndHandlesRightClickSelectionAndCoupling() throws IOException {
        // 1) CarriagePickVolumes: manual unified box emits COUPLER_HEAD, static emits DEFAULT,
        //    linked model_workbench_collider proxy is deduplicated (does not shadow COUPLER_HEAD)
        CollisionBox couplerBox = new CollisionBox("cb_c", "coupler_box", 0.1f, 0.2f, -0.5f, 0.9f, 0.8f, 0.5f, true);
        CollisionBox staticBox = new CollisionBox("cb_s", "static_box", 0.0f, 1.0f, 0.0f, 1.0f, 2.0f, 1.0f, true);
        Node couplerNode = Node.createGroup("c_root")
                .withNodeType(NodeType.COUPLER)
                .withCouplerSpec(new CouplerSpec(CouplerTypeDirectory.ID_KNUCKLE, Face.NORTH, 0f, 0.5f, 0f, 0f, 0.5f, -0.75f, 0.5f))
                .withCollisionBoxes(List.of(couplerBox))
                .withChildren(List.of(Node.createCube("hook")));
        Node staticNode = Node.createGroup("s_root")
                .withCollisionBoxes(List.of(staticBox));
        ModelWorkbenchCellData manualData = WorkbenchModels.toCellData(
                new SceneConfig(List.of(couplerNode, staticNode), SceneConfig.CURRENT_VERSION), false);

        Cell anchorCell = new Cell(0, 1, -2);
        Cell proxyCell = new Cell(0, 1, -3);
        BlockStateData anchorState = new BlockStateData(
                BlockId.hexie("model_workbench"), Map.of("facing", "north"), Optional.of(manualData));
        WorkbenchColliderCellData proxyPayload = new WorkbenchColliderCellData(
                Optional.of(new Cell(0, 0, 1)), List.of(new AABB(0.1, 0.2, 0.5, 0.9, 0.8, 1.0)), List.of());
        BlockStateData proxyState = new BlockStateData(
                BlockId.hexie("model_workbench_collider"), Map.of(), Optional.of(proxyPayload));

        List<CarriagePickVolume> manualVols = CarriagePickVolumes.build(Map.of(anchorCell, anchorState, proxyCell, proxyState));
        assertEquals(2, manualVols.size(), "Linked proxy cell must be deduplicated so it never shadows COUPLER_HEAD");
        CarriagePickVolume headVol = manualVols.stream()
                .filter(v -> v.subPart() == PickSubPart.COUPLER_HEAD).findFirst().orElseThrow();
        assertEquals(anchorCell, headVol.ownerCell());
        assertEquals(0.1, headVol.localBox().minX(), 1e-4);
        assertEquals(-2.5, headVol.localBox().minZ(), 1e-4);
        assertEquals(1, manualVols.stream().filter(v -> v.subPart() == PickSubPart.DEFAULT).count());

        // 2) Fallback COUPLER_HEAD box when COUPLER root has NO manual collision boxes
        Node unboxedCoupler = Node.createGroup("unboxed_c")
                .withNodeType(NodeType.COUPLER)
                .withCouplerSpec(new CouplerSpec(CouplerTypeDirectory.ID_KNUCKLE, Face.SOUTH, 0f, 0.5f, 0f, 0f, 0.5f, 0.8f, 0.5f));
        ModelWorkbenchCellData unboxedData = WorkbenchModels.toCellData(
                new SceneConfig(List.of(unboxedCoupler), SceneConfig.CURRENT_VERSION), false);
        BlockStateData unboxedState = new BlockStateData(
                BlockId.hexie("model_workbench"), Map.of("facing", "south"), Optional.of(unboxedData));
        List<CarriagePickVolume> fallbackVols = CarriagePickVolumes.build(Map.of(new Cell(0, 1, 2), unboxedState));
        assertEquals(1, fallbackVols.size());
        assertEquals(PickSubPart.COUPLER_HEAD, fallbackVols.get(0).subPart());
        assertTrue(fallbackVols.get(0).localBox().maxZ() >= 2.5 + 0.8 + 0.2);

        // 3) End-to-end CarriageInteractionEngine right-click selection, proxy click, static pass-through & two-click coupling
        try (ContentAssetStore assetStore = new ContentAssetStore(null)) {
            ConsistManager consistManager = new ConsistManager();
            DeployAndPickupService.RailHit railHit = new DeployAndPickupService.RailHit(
                    new DirectedEdge(1L, Direction.FORWARD), 5.0, new Point3(0.0, 64.0, 0.0));

            // Carriage A: SOUTH-facing Suixindao coupler at local (0, 1, 0) + linked proxy at (0, 1, 1) + static-only workbench at (0, 1, -2)
            ModelWorkbenchCellData staticOnlyData = WorkbenchModels.toCellData(
                    new SceneConfig(List.of(staticNode), SceneConfig.CURRENT_VERSION), false);
            ConsistTopology topA = deploySingleCarriageWithWorkbenchCoupler(
                    assetStore, consistManager, railHit,
                    new Cell(0, 1, 0), unboxedData,
                    Map.of(
                            new Cell(0, 1, 1), new BlockStateData(BlockId.hexie("model_workbench_collider"), Map.of(),
                                    Optional.of(new WorkbenchColliderCellData(Optional.of(new Cell(0, 0, -1)),
                                            List.of(new AABB(0.2, 0.2, 0.0, 0.8, 0.8, 0.5)), List.of()))),
                            new Cell(0, 1, -2), new BlockStateData(BlockId.hexie("model_workbench"), Map.of("facing", "north"),
                                    Optional.of(staticOnlyData))));

            // Carriage B: NORTH-facing Suixindao coupler at local (0, 1, 3) (facing -Z toward Carriage A's +Z coupler!)
            ConsistTopology topB = deploySingleCarriageWithWorkbenchCoupler(
                    assetStore, consistManager, railHit,
                    new Cell(0, 1, 3), manualData, Map.of());

            UUID trainA = topA.trainId();
            UUID carA = topA.orderedCarriages().get(0);
            UUID trainB = topB.trainId();
            UUID carB = topB.orderedCarriages().get(0);
            UUID playerId = UUID.randomUUID();

            CarriageInteractionEngine engine = new CarriageInteractionEngine(consistManager);

            // Static-only workbench remains non-interactive (NoOp.PASS)
            InteractOutcome staticOut = engine.interact(new InteractRequest(
                    playerId, ConsistTopology.DEFAULT_DIMENSION_ID, new Vec(0.5, 2.0, -1.5),
                    false, true, true,
                    new CarriageInteractionProtocol.InteractMsg(trainA, carA, new Cell(0, 1, -2), Face.UP, new Vec(0.5, 1.5, -1.5), false, false, PickSubPart.DEFAULT),
                    null, null, 100L));
            assertEquals(InteractOutcome.NoOp.PASS, staticOut);

            // Right-click Carriage A's coupler head -> SELECTED
            InteractOutcome selA = engine.interact(new InteractRequest(
                    playerId, ConsistTopology.DEFAULT_DIMENSION_ID, new Vec(0.5, 2.0, 1.0),
                    false, true, true,
                    new CarriageInteractionProtocol.InteractMsg(trainA, carA, new Cell(0, 1, 0), Face.SOUTH, new Vec(0.5, 1.5, 1.2), false, false, PickSubPart.COUPLER_HEAD),
                    null, null, 101L));
            InteractOutcome.CouplerAction actA = assertInstanceOf(InteractOutcome.CouplerAction.class, selA);
            assertEquals(InteractOutcome.CouplerAction.Kind.SELECTED, actA.kind());
            assertEquals(carA, actA.carriageId());

            // Clicking the linked model_workbench_collider proxy resolves anchor -> DESELECTED, then re-click -> SELECTED
            InteractOutcome deselProxy = engine.interact(new InteractRequest(
                    playerId, ConsistTopology.DEFAULT_DIMENSION_ID, new Vec(0.5, 2.0, 1.0),
                    false, true, true,
                    new CarriageInteractionProtocol.InteractMsg(trainA, carA, new Cell(0, 1, 1), Face.SOUTH, new Vec(0.5, 1.5, 1.2), false, false, PickSubPart.COUPLER_HEAD),
                    null, null, 102L));
            assertEquals(InteractOutcome.CouplerAction.Kind.DESELECTED,
                    assertInstanceOf(InteractOutcome.CouplerAction.class, deselProxy).kind());

            InteractOutcome reSelA = engine.interact(new InteractRequest(
                    playerId, ConsistTopology.DEFAULT_DIMENSION_ID, new Vec(0.5, 2.0, 1.0),
                    false, true, true,
                    new CarriageInteractionProtocol.InteractMsg(trainA, carA, new Cell(0, 1, 0), Face.SOUTH, new Vec(0.5, 1.5, 1.2), false, false, PickSubPart.COUPLER_HEAD),
                    null, null, 103L));
            assertEquals(InteractOutcome.CouplerAction.Kind.SELECTED,
                    assertInstanceOf(InteractOutcome.CouplerAction.class, reSelA).kind());

            // Second click on Carriage B's compatible NORTH coupler -> COUPLED!
            InteractOutcome coupledOut = engine.interact(new InteractRequest(
                    playerId, ConsistTopology.DEFAULT_DIMENSION_ID, new Vec(0.5, 2.0, 3.0),
                    false, true, true,
                    new CarriageInteractionProtocol.InteractMsg(trainB, carB, new Cell(0, 1, 3), Face.NORTH, new Vec(0.5, 1.5, 2.8), false, false, PickSubPart.COUPLER_HEAD),
                    null, null, 104L));
            InteractOutcome.CouplerAction coupledAct = assertInstanceOf(InteractOutcome.CouplerAction.class, coupledOut);
            assertEquals(InteractOutcome.CouplerAction.Kind.COUPLED, coupledAct.kind(),
                    "Coupling failed: " + coupledAct.actionBarMessage());

            ConsistTopology merged = consistManager.consistOfCarriage(carA).orElseThrow();
            assertEquals(2, merged.orderedCarriages().size());
            assertEquals(1, merged.connections().size());
        }
    }

    @Test
    void multiHookSelectionSkipsBlockedAndWrongFacingCandidates() {
        var blocked = endpoint(CouplerTypeDirectory.ID_KNUCKLE, CouplingFacing.SOUTH);
        var usable = endpoint(CouplerTypeDirectory.ID_KNUCKLE, CouplingFacing.SOUTH);
        var target = endpoint(CouplerTypeDirectory.ID_KNUCKLE, CouplingFacing.NORTH);
        var wrongEnd = endpoint(CouplerTypeDirectory.ID_KNUCKLE, CouplingFacing.NORTH);
        var hooks = List.of(wrongEnd, blocked, usable);
        var link = CouplingRules.selectConnection(hooks, false, List.of(target), false,
                (a, b) -> !a.id().equals(blocked.id())).orElseThrow();
        assertEquals(new CouplingConnection(usable.id(), target.id()), link);
        assertTrue(CouplingRules.selectConnection(hooks, false, List.of(target), false, (a, b) -> false).isEmpty());
        assertTrue(CouplingRules.selectConnection(hooks, false, List.of(target), true, (a, b) -> true).isEmpty());
    }

    @Test
    void wholeConsistRedeployMatchesCompatibleHooksOnMultiHookWorkbench() throws IOException {
        Node outer = Node.createGroup("outer").withNodeType(NodeType.COUPLER)
                .withCouplerSpec(new CouplerSpec(CouplerTypeDirectory.ID_SCHARFENBERG, Face.SOUTH,
                        0, .5f, 0, 0, .5f, 1, .5f));
        Node inner = Node.createGroup("inner").withNodeType(NodeType.COUPLER)
                .withCouplerSpec(new CouplerSpec(CouplerTypeDirectory.ID_KNUCKLE, Face.SOUTH,
                        0, .5f, 0, 0, .5f, .75f, .5f));
        var both = WorkbenchModels.toCellData(new SceneConfig(List.of(outer, inner), SceneConfig.CURRENT_VERSION), false);
        var single = WorkbenchModels.toCellData(new SceneConfig(List.of(inner), SceneConfig.CURRENT_VERSION), false);
        try (var store = new ContentAssetStore(null)) {
            var manager = new ConsistManager();
            var rail = new DeployAndPickupService.RailHit(new DirectedEdge(1L, Direction.FORWARD), 5, new Point3(0, 64, 0));
            var a = deploySingleCarriageWithWorkbenchCoupler(store, manager, rail, new Cell(0, 1, 1), both, Map.of());
            var b = deploySingleCarriageWithWorkbenchCoupler(store, manager, rail, new Cell(0, 1, 1), single, Map.of());
            var hooks = a.definition(a.orderedCarriages().get(0)).baseCouplings();
            assertEquals(2, hooks.size());
            var selected = hooks.stream().filter(e -> e.model().equals(CouplerTypeDirectory.ID_KNUCKLE)).findFirst().orElseThrow();
            var mate = b.definition(b.orderedCarriages().get(0)).baseCouplings().get(0);
            var train = manager.coupleConsists(a.trainId(), ConsistEnd.REAR, b.trainId(), ConsistEnd.REAR,
                    new CouplingConnection(selected.id(), mate.id()));
            var packed = DeployAndPickupService.pickUpConsistWithMagnetoOpticalDisc(train.trainId(), manager,
                    store, HexieCore.archives(), "Two hooks", "tester", 1_700_000_000_000L, "3.1.0");
            assertTrue(packed.success(), packed.message());
            var result = DeployAndPickupService.deployOntoRail(packed.populatedMedia(), rail, manager, store,
                    HexieCore.archives(), HexieCore.bogeys(), HexieCore.couplers());
            assertTrue(result.success(), result.message());
            var restored = result.spawnedConsist();
            assertEquals(List.of(false, true), restored.reversed());
            assertEquals(1, restored.connections().size());
            var link = restored.connections().get(0);
            var restoredHooks = restored.definition(restored.orderedCarriages().get(0)).baseCouplings();
            assertEquals(2, restoredHooks.size());
            var coupled = restoredHooks.stream().filter(e -> e.id().equals(link.first())).findFirst().orElseThrow();
            assertEquals(selected.model(), coupled.model());
            assertEquals(selected.localComplete(), coupled.localComplete());
        }
    }

    private static ConsistTopology deploySingleCarriageWithWorkbenchCoupler(
            ContentAssetStore assetStore,
            ConsistManager consistManager,
            DeployAndPickupService.RailHit railHit,
            Cell localWbCell,
            ModelWorkbenchCellData wbData,
            Map<Cell, BlockStateData> extraLocalBlocks) throws IOException {
        CarriageAssemblyBench bench = new CarriageAssemblyBench(new Cell(0, 60, 0), Face.NORTH);
        assertTrue(bench.insertEmptyFloppy(StorageMediaRef.empty(StorageMediaRef.MediaKind.FLOPPY)).success());
        Cell origin = bench.captureOrigin();
        CarriageBlockSpace space = new CarriageBlockSpace(UUID.randomUUID(), 1L, Map.of());
        space.setBlock(origin, new BlockStateData(BlockId.hexie("hx_standard_bogey")), BlockSpace.WriteMode.STRUCTURE_RAW);
        space.setBlock(new Cell(origin.x() + localWbCell.x(), origin.y() + localWbCell.y(), origin.z() + localWbCell.z()),
                new BlockStateData(BlockId.hexie("model_workbench"), Map.of("facing", "north"), Optional.of(wbData)),
                BlockSpace.WriteMode.STRUCTURE_RAW);
        for (var e : extraLocalBlocks.entrySet()) {
            Cell c = e.getKey();
            space.setBlock(new Cell(origin.x() + c.x(), origin.y() + c.y(), origin.z() + c.z()),
                    e.getValue(), BlockSpace.WriteMode.STRUCTURE_RAW);
        }
        CarriageAssemblyBench.ExtractResult ex = bench.extractPackAndClear(
                space, assetStore, HexieCore.archives(), HexieCore.couplers(), "tester", 1_700_000_000_000L, "3.1.0");
        assertTrue(ex.success(), "Bench extract failed: " + ex.message());
        DeployAndPickupService.DeployResult dep = DeployAndPickupService.deployOntoRail(
                ex.floppyRef(), railHit, consistManager, assetStore,
                HexieCore.archives(), HexieCore.bogeys(), HexieCore.couplers());
        assertTrue(dep.success(), "Deploy failed: " + dep.message());
        return dep.spawnedConsist();
    }

    // ==================== 14. Outliner Right-Click Context Menu ("移动到根目录组") ====================

    @Test
    void outlinerContextMenuMovesSingleAndMultiSelectedNodesToRootPreservingWorldTransformAndUndo() {
        Node cube1 = Node.createCube("nested_cube_1").withPos(0f, 0.5f, 0f).withRot(0f, 15f, 0f);
        Node cube2 = Node.createCube("nested_cube_2").withPos(0f, 0f, 1f).withScale(1.2f, 0.8f, 1.0f);
        Node subFolder = Node.createGroup("sub_folder").withPos(1f, 0f, 0f).withChildren(List.of(cube1, cube2));
        Node parentGrp = Node.createGroup("parent_grp")
                .withPos(2f, 1f, -1f)
                .withRot(0f, 45f, 0f)
                .withChildren(List.of(subFolder));
        Node topCube = Node.createCube("top_cube");

        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(
                new Cell(0, 64, 0), new SceneConfig(List.of(parentGrp, topCube), SceneConfig.CURRENT_VERSION));

        // 1) Top-level node: context menu opens, canMoveContextTargetToRoot() is false
        state.openOutlinerContextMenu(topCube.id(), 720, 200);
        assertTrue(state.isOutlinerContextMenuOpen());
        assertEquals(topCube.id(), state.outlinerContextMenuNodeId());
        assertEquals(720.0, state.outlinerContextMenuX(), EPS);
        assertEquals(200.0, state.outlinerContextMenuY(), EPS);
        assertFalse(state.canMoveContextTargetToRoot());
        assertFalse(state.moveContextTargetToRoot());
        state.dismissOutlinerContextMenu();
        assertFalse(state.isOutlinerContextMenuOpen());

        // 2) Single nested component: moveContextTargetToRoot preserves absolute world transform & supports undo/redo
        Mat4 worldBefore1 = state.worldMatrixOfNode(cube1.id());
        Vec sample = new Vec(0.25, 0.75, -0.25);
        Vec expected1 = worldBefore1.transformPosition(sample);

        state.openOutlinerContextMenu(cube1.id(), 710, 220);
        assertTrue(state.isOutlinerContextMenuOpen());
        assertTrue(state.canMoveContextTargetToRoot());
        assertTrue(state.moveContextTargetToRoot());
        assertFalse(state.isOutlinerContextMenuOpen());
        assertNull(state.findParentId(cube1.id()));

        Vec actual1 = state.worldMatrixOfNode(cube1.id()).transformPosition(sample);
        assertEquals(expected1.x(), actual1.x(), 1e-3);
        assertEquals(expected1.y(), actual1.y(), 1e-3);
        assertEquals(expected1.z(), actual1.z(), 1e-3);

        assertTrue(state.undo());
        assertEquals(subFolder.id(), state.findParentId(cube1.id()));
        assertTrue(state.redo());
        assertNull(state.findParentId(cube1.id()));
        assertTrue(state.undo());

        // 3) Multi-select {cube1, cube2}: right-clicking one preserves selection and batch-moves both to root in 1 undo step
        List<OutlinerRow> rows = state.outlinerRows();
        OutlinerRow row1 = rows.stream().filter(r -> r.id().equals(cube1.id())).findFirst().orElseThrow();
        OutlinerRow row2 = rows.stream().filter(r -> r.id().equals(cube2.id())).findFirst().orElseThrow();
        state.clickOutlinerRow(row1, false, false, 100L);
        state.clickOutlinerRow(row2, true, false, 500L);
        assertEquals(Set.of(cube1.id(), cube2.id()), state.selectedNodeIds());

        Vec expected2 = state.worldMatrixOfNode(cube2.id()).transformPosition(sample);
        state.openOutlinerContextMenu(cube1.id(), 710, 230);
        assertTrue(state.isOutlinerContextMenuOpen());
        assertEquals(Set.of(cube1.id(), cube2.id()), state.selectedNodeIds());
        assertTrue(state.canMoveContextTargetToRoot());
        assertTrue(state.moveContextTargetToRoot());
        assertFalse(state.isOutlinerContextMenuOpen());
        assertNull(state.findParentId(cube1.id()));
        assertNull(state.findParentId(cube2.id()));

        Vec actual1Batch = state.worldMatrixOfNode(cube1.id()).transformPosition(sample);
        Vec actual2Batch = state.worldMatrixOfNode(cube2.id()).transformPosition(sample);
        assertEquals(expected1.x(), actual1Batch.x(), 1e-3);
        assertEquals(expected1.y(), actual1Batch.y(), 1e-3);
        assertEquals(expected1.z(), actual1Batch.z(), 1e-3);
        assertEquals(expected2.x(), actual2Batch.x(), 1e-3);
        assertEquals(expected2.y(), actual2Batch.y(), 1e-3);
        assertEquals(expected2.z(), actual2Batch.z(), 1e-3);

        // Single undo restores both back inside subFolder
        assertTrue(state.undo());
        assertEquals(subFolder.id(), state.findParentId(cube1.id()));
        assertEquals(subFolder.id(), state.findParentId(cube2.id()));

        // openCloseConfirm() auto-dismisses open context menu
        state.openOutlinerContextMenu(subFolder.id(), 710, 210);
        assertTrue(state.isOutlinerContextMenuOpen());
        state.openCloseConfirm();
        assertFalse(state.isOutlinerContextMenuOpen());
        assertTrue(state.isCloseConfirmOpen());
    }

    // ==================== 15. Near-Component Virtual Handle Placement ====================

    @Test
    void offOriginVirtualHandlesSpawnNearSelectedComponentInsteadOfOrigin() {
        // 1) Off-origin FOLDING door at (3.0, 1.5, -10.0), leaf scale (2.0, 2.0, 0.25) -> AABB X[2..4], Y[1.5..3.5], Z[-10.125..-9.875]
        Node doorLeaf = Node.createCube("far_door_leaf").withPos(3.0f, 1.5f, -10.0f).withScale(2.0f, 2.0f, 0.25f);
        Node doorRoot = Node.createGroup("far_door_root")
                .withNodeType(NodeType.DOOR)
                .withChildren(List.of(doorLeaf));

        // 2) Off-origin NORTH coupler at (3.0, 1.5, -10.0), scale (0.5, 0.4, 1.2) -> AABB X[2.75..3.25], Y[1.5..1.9], Z[-10.6..-9.4]
        Node northCouplerLeaf = Node.createCube("far_north_hook").withPos(3.0f, 1.5f, -10.0f).withScale(0.5f, 0.4f, 1.2f);
        Node northCouplerRoot = Node.createGroup("far_north_coupler").withChildren(List.of(northCouplerLeaf));

        // 3) Off-origin EAST coupler at (8.0, 0.5, 1.0), scale (1.0, 0.4, 0.4) -> AABB X[7.5..8.5], Y[0.5..0.9], Z[0.8..1.2]
        Node eastCouplerLeaf = Node.createCube("far_east_hook").withPos(8.0f, 0.5f, 1.0f).withScale(1.0f, 0.4f, 0.4f);
        Node eastCouplerRoot = Node.createGroup("far_east_coupler").withChildren(List.of(eastCouplerLeaf));

        // 4) Off-origin static component at (3.0, 1.5, -10.0), scale (1, 2, 1) -> center (3.0, 2.5, -10.0)
        Node manualBoxTarget = Node.createCube("far_static").withPos(3.0f, 1.5f, -10.0f).withScale(1.0f, 2.0f, 1.0f);

        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(
                new Cell(0, 64, 0),
                new SceneConfig(List.of(doorRoot, northCouplerRoot, eastCouplerRoot, manualBoxTarget), SceneConfig.CURRENT_VERSION));

        // Folding door hinge spawns on the door's side edge (2.0, 1.5, -10.0) while closed leaf stays strictly stationary
        Vec sample = new Vec(0.25, 0.5, -0.25);
        Vec leafBefore = state.worldMatrixOfNode(doorLeaf.id()).transformPosition(sample);
        state.setDoorMotionType(doorRoot.id(), DoorMotionType.FOLDING, null);
        float[] hinge = state.findNode(doorRoot.id()).doorHingeLocalPos();
        assertEquals(2.0f, hinge[0], 1e-3f);
        assertEquals(1.5f, hinge[1], 1e-3f);
        assertEquals(-10.0f, hinge[2], 1e-3f);
        Vec leafAfter = state.worldMatrixOfNode(doorLeaf.id()).transformPosition(sample);
        assertEquals(leafBefore.x(), leafAfter.x(), 1e-3);
        assertEquals(leafBefore.y(), leafAfter.y(), 1e-3);
        assertEquals(leafBefore.z(), leafAfter.z(), 1e-3);

        // Single undo restores both SLIDING mode and original hinge
        assertTrue(state.undo());
        assertEquals(DoorMotionType.SLIDING, state.doorPreset(doorRoot.id()).motionType());
        assertEquals(0.0f, state.findNode(doorRoot.id()).doorHingeLocalPos()[0], 1e-3f);

        // North coupler infers Face.NORTH, places pivot at rear (maxZ=-9.4) and contact at front (minZ=-10.6)
        state.setTopRootType(northCouplerRoot.id(), NodeType.COUPLER, null);
        CouplerSpec nSpec = state.couplerSpec(northCouplerRoot.id());
        assertEquals(Face.NORTH, nSpec.facing());
        assertEquals(3.0f, nSpec.pivotX(), 1e-3f);
        assertEquals(1.7f, nSpec.pivotY(), 1e-3f);
        assertEquals(-9.4f, nSpec.pivotZ(), 1e-3f);
        assertEquals(3.0f, nSpec.contactX(), 1e-3f);
        assertEquals(1.7f, nSpec.contactY(), 1e-3f);
        assertEquals(-10.6f, nSpec.contactZ(), 1e-3f);

        // East coupler infers Face.EAST, places pivot at rear (minX=7.5) and contact at front (maxX=8.5)
        state.setTopRootType(eastCouplerRoot.id(), NodeType.COUPLER, null);
        CouplerSpec eSpec = state.couplerSpec(eastCouplerRoot.id());
        assertEquals(Face.EAST, eSpec.facing());
        assertEquals(7.5f, eSpec.pivotX(), 1e-3f);
        assertEquals(0.7f, eSpec.pivotY(), 1e-3f);
        assertEquals(1.0f, eSpec.pivotZ(), 1e-3f);
        assertEquals(8.5f, eSpec.contactX(), 1e-3f);
        assertEquals(0.7f, eSpec.contactY(), 1e-3f);
        assertEquals(1.0f, eSpec.contactZ(), 1e-3f);

        // Manual 1x1x1 collision box spawns centered near selected off-origin component (anchor-corner (3.5, 2.5, -9.5))
        state.selectNode(manualBoxTarget.id());
        CollisionBox manualBox = state.addCollisionBox(false, null);
        assertNotNull(manualBox);
        assertEquals(3.5f, manualBox.centerX(), 1e-3f);
        assertEquals(2.5f, manualBox.centerY(), 1e-3f);
        assertEquals(-9.5f, manualBox.centerZ(), 1e-3f);
        assertEquals(1.0f, manualBox.sizeX(), 1e-3f);
        assertEquals(1.0f, manualBox.sizeY(), 1e-3f);
        assertEquals(1.0f, manualBox.sizeZ(), 1e-3f);
    }

    // ==================== 16. Suixindao Coupler vs Native Coupler Across All 4 Orientations & Handle Drags ====================

    @Test
    void suixindaoCouplerCouplesWithNativeJanneyAcrossAllFourOrientationsAndHandleDrags() throws IOException {
        // Part A: Dragging 车钩轴 (PIVOT) / 接触面 (CONTACT) in editor without ever manually cycling 朝向
        // auto-aligns facing to (contact - pivot), and cycling 朝向 rotates (contact - pivot) around pivot.
        Node dragRoot = Node.createGroup("drag_coupler")
                .withNodeType(NodeType.COUPLER)
                .withCouplerSpec(new CouplerSpec(
                        CouplerTypeDirectory.ID_KNUCKLE, Face.NORTH,
                        0.0f, 0.5f, 0.25f,
                        0.0f, 0.5f, -0.5f,
                        0.5f))
                .withChildren(List.of(Node.createCube("drag_head")));
        ModelWorkbenchEditorState dragState = new ModelWorkbenchEditorState(
                new Cell(0, 64, 0), new SceneConfig(List.of(dragRoot), SceneConfig.CURRENT_VERSION));
        assertEquals(Face.NORTH, dragState.couplerSpec(dragRoot.id()).facing());

        // Drag CONTACT along +Z past pivot (from -0.5 to +1.0) -> facing auto-flips to SOUTH without cycling 朝向
        dragState.selectCouplerContact(dragRoot.id());
        dragState.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_Z);
        dragState.applyGizmoDragDelta(1.5f, 0.0f, false, false);
        dragState.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);
        CouplerSpec afterSouthDrag = dragState.couplerSpec(dragRoot.id());
        assertEquals(1.0f, afterSouthDrag.contactZ(), EPS);
        assertEquals(Face.SOUTH, afterSouthDrag.facing());
        assertEquals(Face.SOUTH, afterSouthDrag.effectiveFacing());

        // Drag CONTACT along +X by +1.5 -> |dx|=1.5 > |dz|=0.75 -> facing auto-updates to EAST
        dragState.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_X);
        dragState.applyGizmoDragDelta(1.5f, 0.0f, false, false);
        dragState.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);
        assertEquals(Face.EAST, dragState.couplerSpec(dragRoot.id()).facing());

        // Drag PIVOT along +X past contact (0.0 -> 3.0 while contactX=1.5) -> facing auto-updates to WEST
        dragState.selectCouplerPivot(dragRoot.id());
        dragState.beginGizmoDrag(0, 0, ModelWorkbenchGizmoEngine.AXIS_X);
        dragState.applyGizmoDragDelta(3.0f, 0.0f, false, false);
        dragState.handleMouseReleased(0, 0, 0, null, null, 0, 0, 800, 600, true);
        CouplerSpec afterWestDrag = dragState.couplerSpec(dragRoot.id());
        assertEquals(Face.WEST, afterWestDrag.facing());
        assertEquals(Face.WEST, afterWestDrag.effectiveFacing());

        // Cycling 朝向 rotates (contact - pivot) around pivot so contact stays strictly in front of pivot
        dragState.cycleCouplerFacing(dragRoot.id());
        CouplerSpec afterCycleNorth = dragState.couplerSpec(dragRoot.id());
        assertEquals(Face.NORTH, afterCycleNorth.facing());
        assertEquals(Face.NORTH, afterCycleNorth.effectiveFacing());
        assertTrue(afterCycleNorth.contactZ() < afterCycleNorth.pivotZ(),
                "Expected contactZ < pivotZ after cycling to NORTH, got " + afterCycleNorth);

        // Part B: End-to-end Suixindao loco coupler facing a deployed NATIVE general_janney_coupler
        // across ALL 4 world orientations (NORTH, EAST, SOUTH, WEST), authored by handle drags without cycling 朝向.
        for (Face worldDir : List.of(Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST)) {
            Face locoWorldDir = worldDir.opposite();
            Vec dirVec = horizontalUnitVec(worldDir);
            Vec locoDirVec = horizontalUnitVec(locoWorldDir);
            Vec locoRightVec = horizontalUnitVec(cwNext(locoWorldDir));

            try (ContentAssetStore assetStore = new ContentAssetStore(null)) {
                ConsistManager consistManager = new ConsistManager();
                DeployAndPickupService.RailHit railHit = new DeployAndPickupService.RailHit(
                        new DirectedEdge(500L + worldDir.ordinal(), Direction.FORWARD), 10.0, new Point3(0.0, 64.0, 0.0));

                // 1) Assemble & deploy native carriage with hexie:general_janney_coupler facing worldDir
                CarriageAssemblyBench nativeBench = new CarriageAssemblyBench(new Cell(0, 60, 0), worldDir);
                assertTrue(nativeBench.insertEmptyFloppy(StorageMediaRef.empty(StorageMediaRef.MediaKind.FLOPPY)).success());
                Cell nativeOrigin = nativeBench.captureOrigin();
                CarriageBlockSpace nativeWorldSpace = new CarriageBlockSpace(UUID.randomUUID(), 1L, Map.of());
                nativeWorldSpace.setBlock(nativeOrigin,
                        new BlockStateData(BlockId.hexie("hx_standard_bogey")), BlockSpace.WriteMode.STRUCTURE_RAW);
                Cell nativeCouplerWorldCell = BlockStateRotator.toWorldCell(
                        nativeOrigin, new Cell(0, 1, -2), BlockStateRotator.cwStepsFromNorth(worldDir));
                nativeWorldSpace.setBlock(nativeCouplerWorldCell,
                        new BlockStateData(Series25Pack.GENERAL_JANNEY_COUPLER_ID,
                                Map.of("facing", worldDir.name().toLowerCase(java.util.Locale.ROOT))),
                        BlockSpace.WriteMode.STRUCTURE_RAW);
                CarriageAssemblyBench.ExtractResult nativeEx = nativeBench.extractPackAndClear(
                        nativeWorldSpace, assetStore, HexieCore.archives(), HexieCore.couplers(),
                        "tester", 1_700_000_000_000L, "3.1.0");
                assertTrue(nativeEx.success(), "Native extract failed (" + worldDir + "): " + nativeEx.message());
                DeployAndPickupService.DeployResult nativeDep = DeployAndPickupService.deployOntoRail(
                        nativeEx.floppyRef(), railHit, consistManager, assetStore,
                        HexieCore.archives(), HexieCore.bogeys(), HexieCore.couplers());
                assertTrue(nativeDep.success(), "Native deploy failed (" + worldDir + "): " + nativeDep.message());

                ConsistTopology topNative = nativeDep.spawnedConsist();
                UUID trainNative = topNative.trainId();
                UUID carNative = topNative.orderedCarriages().get(0);
                CarriageDefinition defNative = topNative.definition(carNative);
                assertEquals(1, defNative.baseCouplings().size());
                CouplingEndpoint epNative = defNative.baseCouplings().get(0);
                assertEquals(CouplingFacing.NORTH, epNative.facing());
                assertEquals(Series25Pack.JANNEY_COUPLER_MODEL, epNative.effectiveModel());

                // 2) Author Suixindao loco coupler starting at default NORTH, move pivot & contact via Inspector
                //    fields WITHOUT ever manually cycling 朝向 so (contact - pivot) points along locoWorldDir.
                Node locoRoot = Node.createGroup("loco_coupler")
                        .withNodeType(NodeType.COUPLER)
                        .withCouplerSpec(CouplerSpec.DEFAULT)
                        .withChildren(List.of(Node.createCube("loco_hook")));
                ModelWorkbenchEditorState locoEditor = new ModelWorkbenchEditorState(
                        new Cell(0, 64, 0), new SceneConfig(List.of(locoRoot), SceneConfig.CURRENT_VERSION));

                float pX = (float) (-0.25 * locoDirVec.x() + 0.125 * locoRightVec.x());
                float pY = 0.625f;
                float pZ = (float) (-0.25 * locoDirVec.z() + 0.125 * locoRightVec.z());
                float cX = (float) (0.5 * locoDirVec.x() + 0.125 * locoRightVec.x());
                float cY = 0.625f;
                float cZ = (float) (0.5 * locoDirVec.z() + 0.125 * locoRightVec.z());

                locoEditor.selectCouplerPivot(locoRoot.id());
                locoEditor.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_X, pX, true);
                locoEditor.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Y, pY, true);
                locoEditor.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z, pZ, true);
                locoEditor.selectCouplerContact(locoRoot.id());
                locoEditor.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_X, cX, true);
                locoEditor.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Y, cY, true);
                locoEditor.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z, cZ, true);

                CouplerSpec authoredSpec = locoEditor.couplerSpec(locoRoot.id());
                assertEquals(locoWorldDir, authoredSpec.facing(),
                        "Dragging handles must auto-align facing to " + locoWorldDir);
                assertEquals(locoWorldDir, authoredSpec.effectiveFacing());

                ModelWorkbenchCellData locoWbData = WorkbenchModels.toCellData(locoEditor.currentDraft(), false);
                CarriageAssemblyBench locoBench = new CarriageAssemblyBench(new Cell(0, 60, 0), locoWorldDir);
                assertTrue(locoBench.insertEmptyFloppy(StorageMediaRef.empty(StorageMediaRef.MediaKind.FLOPPY)).success());
                Cell locoOrigin = locoBench.captureOrigin();
                CarriageBlockSpace locoWorldSpace = new CarriageBlockSpace(UUID.randomUUID(), 1L, Map.of());
                locoWorldSpace.setBlock(locoOrigin,
                        new BlockStateData(BlockId.hexie("hx_standard_bogey")), BlockSpace.WriteMode.STRUCTURE_RAW);
                Cell locoWbWorldCell = BlockStateRotator.toWorldCell(
                        locoOrigin, new Cell(0, 1, -2), BlockStateRotator.cwStepsFromNorth(locoWorldDir));
                locoWorldSpace.setBlock(locoWbWorldCell,
                        new BlockStateData(BlockId.hexie("model_workbench"), Map.of("facing", "north"), Optional.of(locoWbData)),
                        BlockSpace.WriteMode.STRUCTURE_RAW);
                CarriageAssemblyBench.ExtractResult locoEx = locoBench.extractPackAndClear(
                        locoWorldSpace, assetStore, HexieCore.archives(), HexieCore.couplers(),
                        "tester", 1_700_000_000_000L, "3.1.0");
                assertTrue(locoEx.success(), "Loco extract failed (" + worldDir + "): " + locoEx.message());
                DeployAndPickupService.DeployResult locoDep = DeployAndPickupService.deployOntoRail(
                        locoEx.floppyRef(), railHit, consistManager, assetStore,
                        HexieCore.archives(), HexieCore.bogeys(), HexieCore.couplers());
                assertTrue(locoDep.success(), "Loco deploy failed (" + worldDir + "): " + locoDep.message());

                ConsistTopology topLoco = locoDep.spawnedConsist();
                UUID trainLoco = topLoco.trainId();
                UUID carLoco = topLoco.orderedCarriages().get(0);
                CarriageDefinition defLoco = topLoco.definition(carLoco);
                assertEquals(1, defLoco.baseCouplings().size());
                CouplingEndpoint epLoco = defLoco.baseCouplings().get(0);

                // Verify canonical CouplingEndpoint facing, localPivot(), and localComplete() match exact geometry
                assertEquals(CouplingFacing.NORTH, epLoco.facing(), "World dir " + worldDir);
                assertEquals(0.625, epLoco.localPivot().x(), 1e-4, "localPivot.x (" + worldDir + ")");
                assertEquals(1.625, epLoco.localPivot().y(), 1e-4, "localPivot.y (" + worldDir + ")");
                assertEquals(-1.25, epLoco.localPivot().z(), 1e-4, "localPivot.z (" + worldDir + ")");
                assertEquals(0.625, epLoco.localComplete().x(), 1e-4, "localComplete.x (" + worldDir + ")");
                assertEquals(1.625, epLoco.localComplete().y(), 1e-4, "localComplete.y (" + worldDir + ")");
                assertEquals(-2.0, epLoco.localComplete().z(), 1e-4, "localComplete.z (" + worldDir + ")");

                // 3) Position deployed carriages face-to-face in world orientation worldDir (~2.5 blocks apart)
                Pose nativePose = new Pose(Vec.ZERO, yawQuatForFacing(worldDir));
                Pose locoPose = new Pose(dirVec.scale(6.0), yawQuatForFacing(locoWorldDir));
                consistManager.blockSpace(carNative).orElseThrow().updateWorldPose(nativePose);
                consistManager.blockSpace(carLoco).orElseThrow().updateWorldPose(locoPose);

                // Also verify nose-to-nose slight overlap (contact planes overlap 0.2m while pivots remain ordered)
                Pose overlapLocoPose = new Pose(
                        dirVec.scale(3.3).add(horizontalUnitVec(cwNext(worldDir)).scale(1.125)),
                        yawQuatForFacing(locoWorldDir));
                assertNull(CarriageInteractionEngine.couplingObstruction(
                                nativePose, epNative, overlapLocoPose, epLoco,
                                ConsistTopology.DEFAULT_DIMENSION_ID, null),
                        "Nose-to-nose overlap must not falsely reject with 目标不在车钩前方 (" + worldDir + ")");

                // 4) Right-click Suixindao loco coupler then native general_janney_coupler -> COUPLED!
                CarriageInteractionEngine engine = new CarriageInteractionEngine(consistManager);
                UUID playerId = UUID.randomUUID();
                Vec playerEye = dirVec.scale(2.75).add(new Vec(0.0, 2.0, 0.0));

                InteractOutcome clickLoco = engine.interact(new InteractRequest(
                        playerId, ConsistTopology.DEFAULT_DIMENSION_ID, playerEye,
                        false, true, true,
                        new CarriageInteractionProtocol.InteractMsg(
                                trainLoco, carLoco, new Cell(0, 1, -2), Face.NORTH,
                                new Vec(epLoco.localComplete().x(), epLoco.localComplete().y(), epLoco.localComplete().z()),
                                false, false, PickSubPart.COUPLER_HEAD),
                        null, null, 200L));
                InteractOutcome.CouplerAction selLoco = assertInstanceOf(InteractOutcome.CouplerAction.class, clickLoco);
                assertEquals(InteractOutcome.CouplerAction.Kind.SELECTED, selLoco.kind(),
                        "Selecting loco coupler failed (" + worldDir + "): " + selLoco.actionBarMessage());

                InteractOutcome clickNative = engine.interact(new InteractRequest(
                        playerId, ConsistTopology.DEFAULT_DIMENSION_ID, playerEye,
                        false, true, true,
                        new CarriageInteractionProtocol.InteractMsg(
                                trainNative, carNative, new Cell(0, 1, -2), Face.NORTH,
                                new Vec(epNative.localComplete().x(), epNative.localComplete().y(), epNative.localComplete().z()),
                                false, false, PickSubPart.COUPLER_HEAD),
                        null, null, 201L));
                InteractOutcome.CouplerAction coupled = assertInstanceOf(InteractOutcome.CouplerAction.class, clickNative);
                assertEquals(InteractOutcome.CouplerAction.Kind.COUPLED, coupled.kind(),
                        "Coupling failed for world orientation " + worldDir + ": " + coupled.actionBarMessage());
                if (coupled.actionBarMessage() != null) {
                    assertFalse(coupled.actionBarMessage().toString().contains("目标不在车钩前方"));
                }

                ConsistTopology merged = consistManager.consistOfCarriage(carLoco).orElseThrow();
                assertEquals(2, merged.orderedCarriages().size());
                assertEquals(1, merged.connections().size());
            }
        }

        // Part C: Legacy/stale saved ModelWorkbenchCellData.CouplerSpec (raw facing stuck on Face.NORTH while
        // contact - pivot points along NORTH/EAST/SOUTH/WEST) self-heals facing(), localPivot(), localComplete(),
        // and passes couplingObstruction against an opposing native coupler for all 4 CouplingFacing directions.
        for (Face geomFace : List.of(Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST)) {
            Vec v = horizontalUnitVec(geomFace);
            Vec r = horizontalUnitVec(cwNext(geomFace));
            float pX = (float) (-0.3 * v.x() + 0.1 * r.x());
            float pY = 0.7f;
            float pZ = (float) (-0.3 * v.z() + 0.1 * r.z());
            float cX = (float) (0.55 * v.x() + 0.1 * r.x());
            float cY = 0.7f;
            float cZ = (float) (0.55 * v.z() + 0.1 * r.z());

            // Deliberately store stale Face.NORTH even when geometry points EAST/SOUTH/WEST
            CouplerSpec staleEditorSpec = new CouplerSpec(
                    CouplerTypeDirectory.ID_KNUCKLE, Face.NORTH, pX, pY, pZ, cX, cY, cZ, 0.5f);
            assertEquals(Face.NORTH, staleEditorSpec.facing());
            assertEquals(geomFace, staleEditorSpec.effectiveFacing());

            Node staleRoot = Node.createGroup("stale_" + geomFace.name())
                    .withNodeType(NodeType.COUPLER)
                    .withCouplerSpec(staleEditorSpec)
                    .withChildren(List.of(Node.createCube("stale_hook")));
            ModelWorkbenchCellData staleWb = WorkbenchModels.toCellData(
                    new SceneConfig(List.of(staleRoot), SceneConfig.CURRENT_VERSION), false);
            ModelWorkbenchCellData.CouplerSpec staleZ0Spec = staleWb.couplerRoots().get(0).couplerSpec();
            assertEquals(Face.NORTH, staleZ0Spec.facing());
            assertEquals(geomFace, staleZ0Spec.effectiveFacing());

            try (ContentAssetStore assetStore = new ContentAssetStore(null)) {
                ConsistManager cm = new ConsistManager();
                DeployAndPickupService.RailHit railHit = new DeployAndPickupService.RailHit(
                        new DirectedEdge(600L + geomFace.ordinal(), Direction.FORWARD), 10.0, new Point3(0.0, 64.0, 0.0));
                ConsistTopology top = deploySingleCarriageWithWorkbenchCoupler(
                        assetStore, cm, railHit, new Cell(0, 1, 0), staleWb, Map.of());
                CouplingEndpoint ep = top.definition(top.orderedCarriages().get(0)).baseCouplings().get(0);

                assertEquals(BlockStateRotator.toCouplingFacing(geomFace), ep.facing(),
                        "Stale CouplerSpec must self-heal facing to " + geomFace);
                assertEquals(0.5 + pX, ep.localPivot().x(), 1e-4);
                assertEquals(1.5 + (pY - 0.5), ep.localPivot().y(), 1e-4);
                assertEquals(0.5 + pZ, ep.localPivot().z(), 1e-4);
                assertEquals(0.5 + cX, ep.localComplete().x(), 1e-4);
                assertEquals(1.5 + (cY - 0.5), ep.localComplete().y(), 1e-4);
                assertEquals(0.5 + cZ, ep.localComplete().z(), 1e-4);

                // Opposing native Janney coupler placed 2.5 blocks directly ahead along geomFace
                Point3 nativeCenter = new Point3(0.5 + 2.5 * v.x(), 1.5, 0.5 + 2.5 * v.z());
                CouplingEndpoint opposingNative = new CouplingEndpoint(
                        UUID.randomUUID(), nativeCenter,
                        BlockStateRotator.toCouplingFacing(geomFace.opposite()),
                        new CouplingEndpoint.Axis(0.0, 0.549429375),
                        new Point3(0.0, 0.1051, 0.0),
                        new Point3(0.0, 0.1051, 0.0),
                        CouplingKind.RIGID, Series25Pack.JANNEY_MAX_EXTENSION,
                        Series25Pack.JANNEY_COUPLER_MODEL);
                Pose identity = new Pose(Vec.ZERO, Quat.IDENTITY);
                assertNull(CarriageInteractionEngine.couplingObstruction(
                                identity, ep, identity, opposingNative,
                                ConsistTopology.DEFAULT_DIMENSION_ID, null),
                        "Self-healed " + geomFace + " Suixindao coupler must face opposing native coupler");
            }
        }
    }

    private static Vec horizontalUnitVec(Face f) {
        return switch (f) {
            case NORTH -> new Vec(0.0, 0.0, -1.0);
            case EAST -> new Vec(1.0, 0.0, 0.0);
            case SOUTH -> new Vec(0.0, 0.0, 1.0);
            case WEST -> new Vec(-1.0, 0.0, 0.0);
            default -> throw new IllegalArgumentException("Expected horizontal face: " + f);
        };
    }

    private static Face cwNext(Face f) {
        return switch (f) {
            case NORTH -> Face.EAST;
            case EAST -> Face.SOUTH;
            case SOUTH -> Face.WEST;
            case WEST -> Face.NORTH;
            default -> throw new IllegalArgumentException("Expected horizontal face: " + f);
        };
    }

    /** Yaw quaternion rotating canonical NORTH (0,0,-1) to {@code facing} in world space. */
    private static Quat yawQuatForFacing(Face facing) {
        double theta = switch (facing) {
            case NORTH -> 0.0;
            case EAST -> -Math.PI * 0.5;
            case SOUTH -> Math.PI;
            case WEST -> Math.PI * 0.5;
            default -> throw new IllegalArgumentException("Expected horizontal face: " + facing);
        };
        return new Quat(0.0, Math.sin(theta * 0.5), 0.0, Math.cos(theta * 0.5));
    }

    // ==================== 17. Compact GZIP Workbench Codec (2,000+ Node Round-Trip & Zip-Bomb Guards) ====================

    @Test
    void workbenchGzipCodecCompressesHugeMultiThousandNodeSceneAndGuardsAgainstZipBombs() throws IOException {
        // 1) Compact threshold checks
        assertFalse(CustomBinaryCodec.shouldUseCompactWorkbenchNbt(SceneConfig.EMPTY));
        SceneConfig smallScene = new SceneConfig(
                List.of(Node.createGroup("small").withChildren(List.of(Node.createCube("c1"), Node.createCube("c2")))),
                SceneConfig.CURRENT_VERSION);
        assertFalse(CustomBinaryCodec.shouldUseCompactWorkbenchNbt(smallScene));

        // 64 weighted nodes hits threshold exactly
        List<Node> sixtyFourLeaves = new ArrayList<>(CustomBinaryCodec.COMPACT_WORKBENCH_NBT_THRESHOLD);
        for (int i = 0; i < CustomBinaryCodec.COMPACT_WORKBENCH_NBT_THRESHOLD; i++) {
            sixtyFourLeaves.add(Node.createCube("n_" + i));
        }
        assertTrue(CustomBinaryCodec.shouldUseCompactWorkbenchNbt(
                new SceneConfig(List.of(Node.createGroup("g64").withChildren(sixtyFourLeaves)), SceneConfig.CURRENT_VERSION)));

        // 2) Realistic 2,000+ node multi-depth imported model (mirroring 2,003-node '6k' scene from saves/新的世界)
        List<Node> roots = new ArrayList<>();
        String fakeMeshHash = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
        String fakeTexHash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        int totalNodes = 0;

        // 20 top-level groups x 5 nested sub-groups x 20 leaves = 2,120 nodes (depth 3-4)
        for (int g = 0; g < 20; g++) {
            List<Node> subGroups = new ArrayList<>(5);
            for (int s = 0; s < 5; s++) {
                List<Node> leaves = new ArrayList<>(20);
                for (int l = 0; l < 20; l++) {
                    Node leaf = Node.createImportedModel("part_" + g + "_" + s + "_" + l, fakeMeshHash, fakeTexHash, "bbmodel")
                            .withPos((l - 10) * 0.125f, s * 0.25f, g * 0.5f)
                            .withRot(0f, (l % 4) * 90f, 0f)
                            .withScale(1.0f, 1.0f, 1.0f);
                    if (l == 0) {
                        leaf = leaf.withRenderLayer(RenderLayer.GLASS).withGlassOpacity(0.45f);
                    } else if (l == 1) {
                        leaf = leaf.withLampSpec(new LampSpec(LampMode.HEADLIGHT, 1.25f));
                    }
                    leaves.add(leaf);
                    totalNodes++;
                }
                subGroups.add(Node.createGroup("sub_" + g + "_" + s).withChildren(leaves));
                totalNodes++;
            }
            Node topGrp = Node.createGroup("assembly_" + g)
                    .withChildren(subGroups)
                    .withCollisionBoxes(List.of(new CollisionBox(
                            "cb_" + g, "cb_" + g, 0.0f, 0.0f, g * 0.5f, 1.0f, 1.0f, g * 0.5f + 1.0f, true)));
            roots.add(topGrp);
            totalNodes++;
        }

        // Add specialized DOOR (PLUG) and COUPLER roots to verify full v5 fidelity
        Node doorRoot = Node.createGroup("cab_door")
                .withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_Z, DoorDirection.POS_X))
                .withChildren(List.of(Node.createCube("door_panel")));
        Node couplerRoot = Node.createGroup("front_coupler")
                .withNodeType(NodeType.COUPLER)
                .withCouplerSpec(new CouplerSpec(CouplerTypeDirectory.ID_KNUCKLE, Face.NORTH, 0f, 0.5f, 0.2f, 0f, 0.5f, -0.6f, 0.5f))
                .withChildren(List.of(Node.createCube("coupler_head")));
        roots.add(doorRoot);
        roots.add(couplerRoot);
        totalNodes += 4;
        assertTrue(totalNodes > 2_000, "Expected > 2,000 nodes, got " + totalNodes);

        SceneConfig hugeScene = new SceneConfig(roots, SceneConfig.CURRENT_VERSION);
        assertTrue(CustomBinaryCodec.shouldUseCompactWorkbenchNbt(hugeScene));

        byte[] gz = CustomBinaryCodec.encodeWorkbenchGzip(hugeScene);
        assertTrue(gz.length > 0 && gz.length < 128 * 1024,
                "Compressed 2,000+ node scene must stay far below 2 MiB (got " + gz.length + " bytes)");

        SceneConfig decoded = CustomBinaryCodec.decodeWorkbenchGzip(gz);
        assertEquals(hugeScene, decoded);

        // 3) Safety & DoS guards: null, empty, garbage, truncated, trailing bytes, and >16 MiB zip-bomb
        assertThrows(IllegalArgumentException.class, () -> CustomBinaryCodec.decodeWorkbenchGzip(null));
        assertThrows(IllegalArgumentException.class, () -> CustomBinaryCodec.decodeWorkbenchGzip(new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> CustomBinaryCodec.decodeWorkbenchGzip(new byte[]{1, 2, 3, 4, 5}));
        assertThrows(IllegalArgumentException.class, () -> CustomBinaryCodec.decodeWorkbenchGzip(
                java.util.Arrays.copyOf(gz, gz.length / 2)));

        // GZIP-wrapped binary payload with trailing garbage byte
        byte[] rawValid = CustomBinaryCodec.encodeWorkbench(smallScene);
        ByteArrayOutputStream trailingOut = new ByteArrayOutputStream();
        try (GZIPOutputStream gzos = new GZIPOutputStream(trailingOut)) {
            gzos.write(rawValid);
            gzos.write(0x7F);
        }
        assertThrows(IllegalArgumentException.class,
                () -> CustomBinaryCodec.decodeWorkbenchGzip(trailingOut.toByteArray()));

        // Zip-bomb: tiny compressed stream (~17 KiB) inflating beyond MAX_WORKBENCH_GZIP_UNCOMPRESSED_BYTES (16 MiB)
        ByteArrayOutputStream bombOut = new ByteArrayOutputStream();
        byte[] zeroChunk = new byte[65_536];
        int targetUncompressed = CustomBinaryCodec.MAX_WORKBENCH_GZIP_UNCOMPRESSED_BYTES + 65_536;
        try (GZIPOutputStream gzos = new GZIPOutputStream(bombOut)) {
            for (int written = 0; written < targetUncompressed; written += zeroChunk.length) {
                gzos.write(zeroChunk);
            }
        }
        byte[] zipBomb = bombOut.toByteArray();
        assertTrue(zipBomb.length < 64 * 1024, "Zip bomb compressed size should be tiny: " + zipBomb.length);
        IllegalArgumentException bombEx = assertThrows(IllegalArgumentException.class,
                () -> CustomBinaryCodec.decodeWorkbenchGzip(zipBomb));
        assertTrue(bombEx.getMessage().contains("exceeds max uncompressed size"),
                "Unexpected zip-bomb exception message: " + bombEx.getMessage());
    }
}
