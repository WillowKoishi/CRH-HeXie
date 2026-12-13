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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.picking.CarriagePickVolume;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.consist.CarriagePickVolumes;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.CustomSceneEmitter.WorkbenchItemFitTransform;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageWorkbenchApplyMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.WorkbenchApplyMsg;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.DragKind;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OutlinerRow;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.ToolMode;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorTag;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorDirection;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorMotionType;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorPreset;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.RenderLayer;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.custom.workbench.WorkbenchTransform.MirrorAxis;
import willow.train.hexie.custom.workbench.WorkbenchTransform.Rotation90;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.ProceduralMeshSpec;

import static org.junit.jupiter.api.Assertions.*;

class WorkbenchDoorPresetTest {

    private static final float EPS = 1e-5f;

    private static ModelWorkbenchEditorState createDoorEditor() {
        Node doorGroup = Node.createGroup("door_root").withNodeType(NodeType.DOOR);
        SceneConfig scene = new SceneConfig(List.of(doorGroup), SceneConfig.CURRENT_VERSION);
        return new ModelWorkbenchEditorState(new Cell(0, 64, 0), scene);
    }

    private static void assertKeyframeEquals(
            Keyframe kf,
            float time,
            float posX, float posY, float posZ,
            float rotX, float rotY, float rotZ) {
        assertEquals(time, kf.time(), EPS);
        assertEquals(posX, kf.posX(), EPS);
        assertEquals(posY, kf.posY(), EPS);
        assertEquals(posZ, kf.posZ(), EPS);
        assertEquals(rotX, kf.rotX(), EPS);
        assertEquals(rotY, kf.rotY(), EPS);
        assertEquals(rotZ, kf.rotZ(), EPS);
    }

    // ==================== 1. Plug Door (塞拉门) ====================

    @Test
    void plugDoorGeneratesThreeKeyframesWithExactOnePixelOutwardThenSlide() {
        assertEquals(1.0f / 16.0f, DoorPreset.PLUG_OUTWARD_PIXELS, EPS);
        assertEquals(0.0625f, DoorPreset.PLUG_OUTWARD_PIXELS, EPS);
        assertEquals(0.25f, DoorPreset.PLUG_UNPLUG_TIME, EPS);

        DoorPreset preset = new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_X, DoorDirection.NEG_Z);
        Keyframe start = new Keyframe(0.0f, 0.25f, -0.5f, 0.1f, 5f, 15f, -10f);
        List<Keyframe> kfs = preset.buildKeyframes(start, 0.85f, 90f);

        assertEquals(3, kfs.size());
        assertKeyframeEquals(kfs.get(0), 0.0f, 0.25f, -0.5f, 0.1f, 5f, 15f, -10f);
        assertKeyframeEquals(kfs.get(1), 0.25f, 0.25f, -0.5f, 0.1f - 0.0625f, 5f, 15f, -10f);
        assertKeyframeEquals(kfs.get(2), 1.0f, 0.25f + 0.85f, -0.5f, 0.1f - 0.0625f, 5f, 15f, -10f);

        // Sampling at 0%, 25%, 100% reproduces the exact plug trajectory
        assertKeyframeEquals(Keyframe.sample(kfs, 0.0f), 0.0f, 0.25f, -0.5f, 0.1f, 5f, 15f, -10f);
        assertKeyframeEquals(Keyframe.sample(kfs, 0.25f), 0.25f, 0.25f, -0.5f, 0.0375f, 5f, 15f, -10f);
        assertKeyframeEquals(Keyframe.sample(kfs, 1.0f), 1.0f, 1.10f, -0.5f, 0.0375f, 5f, 15f, -10f);

        // Verify another orthogonal axis pair (+Y outward, -Z slide) with custom slide distance
        DoorPreset verticalPlug = new DoorPreset(DoorMotionType.PLUG, DoorDirection.NEG_Z, DoorDirection.POS_Y);
        List<Keyframe> verticalKfs = verticalPlug.buildKeyframes(null, 1.2f, 90f);
        assertEquals(3, verticalKfs.size());
        assertKeyframeEquals(verticalKfs.get(0), 0.0f, 0f, 0f, 0f, 0f, 0f, 0f);
        assertKeyframeEquals(verticalKfs.get(1), 0.25f, 0f, 0.0625f, 0f, 0f, 0f, 0f);
        assertKeyframeEquals(verticalKfs.get(2), 1.0f, 0f, 0.0625f, -1.2f, 0f, 0f, 0f);
    }

    @Test
    void plugDoorOutwardAndSlideDirectionsAreNeverParallel() {
        // Constructor auto-adjusts when move and outward are parallel (same or opposite sign)
        for (DoorDirection move : DoorDirection.values()) {
            for (DoorDirection outward : DoorDirection.values()) {
                DoorPreset preset = new DoorPreset(DoorMotionType.PLUG, move, outward);
                assertFalse(preset.outwardDirection().isParallelTo(preset.moveDirection()),
                        "Constructor must enforce perpendicular axes for move=" + move + ", outward=" + outward);
                if (!move.isParallelTo(outward)) {
                    assertEquals(move, preset.moveDirection());
                    assertEquals(outward, preset.outwardDirection());
                }
            }
        }

        // Choosing a slide direction parallel to current outward auto-adjusts outward to a perpendicular axis
        DoorPreset base = new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_X, DoorDirection.NEG_Z);
        DoorPreset parallelSlideSame = base.withMoveDirection(DoorDirection.NEG_Z);
        assertEquals(DoorDirection.NEG_Z, parallelSlideSame.moveDirection());
        assertFalse(parallelSlideSame.outwardDirection().isParallelTo(parallelSlideSame.moveDirection()));
        assertEquals(DoorDirection.POS_X, parallelSlideSame.outwardDirection());

        DoorPreset parallelSlideOpp = base.withMoveDirection(DoorDirection.POS_Z);
        assertEquals(DoorDirection.POS_Z, parallelSlideOpp.moveDirection());
        assertFalse(parallelSlideOpp.outwardDirection().isParallelTo(parallelSlideOpp.moveDirection()));
        assertEquals(DoorDirection.POS_X, parallelSlideOpp.outwardDirection());

        // Choosing an outward direction parallel to current slide auto-adjusts slide to a perpendicular axis
        DoorPreset parallelOutSame = base.withOutwardDirection(DoorDirection.POS_X);
        assertEquals(DoorDirection.POS_X, parallelOutSame.outwardDirection());
        assertFalse(parallelOutSame.moveDirection().isParallelTo(parallelOutSame.outwardDirection()));
        assertEquals(DoorDirection.NEG_Z, parallelOutSame.moveDirection());

        DoorPreset parallelOutOpp = base.withOutwardDirection(DoorDirection.NEG_X);
        assertEquals(DoorDirection.NEG_X, parallelOutOpp.outwardDirection());
        assertFalse(parallelOutOpp.moveDirection().isParallelTo(parallelOutOpp.outwardDirection()));
        assertEquals(DoorDirection.NEG_Z, parallelOutOpp.moveDirection());

        // Exhaustive transition check across every direction
        for (DoorDirection d : DoorDirection.values()) {
            DoorPreset m = base.withMoveDirection(d);
            assertEquals(d, m.moveDirection());
            assertFalse(m.outwardDirection().isParallelTo(m.moveDirection()));

            DoorPreset o = base.withOutwardDirection(d);
            assertEquals(d, o.outwardDirection());
            assertFalse(o.moveDirection().isParallelTo(o.outwardDirection()));
        }
    }

    // ==================== 2. Sliding Door (滑动门) ====================

    @Test
    void slidingDoorTranslatesAlongAllSixDirectionsAndPreservesCustomDistance() {
        Keyframe start = new Keyframe(0.0f, 0.1f, 0.2f, 0.3f, 0f, 10f, 0f);
        float customDistance = 1.45f;

        for (DoorDirection dir : DoorDirection.values()) {
            DoorPreset preset = new DoorPreset(DoorMotionType.SLIDING, dir, dir.defaultOutwardForSlide());
            List<Keyframe> kfs = preset.buildKeyframes(start, customDistance, 90f);

            assertEquals(2, kfs.size());
            assertKeyframeEquals(kfs.get(0), 0.0f, 0.1f, 0.2f, 0.3f, 0f, 10f, 0f);
            assertKeyframeEquals(kfs.get(1), 1.0f,
                    0.1f + dir.dx() * customDistance,
                    0.2f + dir.dy() * customDistance,
                    0.3f + dir.dz() * customDistance,
                    0f, 10f, 0f);
            assertEquals(customDistance, preset.extractSlideDistance(kfs), EPS);
        }

        // Verify distance preservation across all 6 direction changes via editor state
        ModelWorkbenchEditorState state = createDoorEditor();
        String rootId = state.currentDraft().roots().get(0).id();

        state.selectEndKeyframe(rootId);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_X, 1.6f, true);
        assertEquals(1.6f, state.findNode(rootId).doorKeyframes().get(1).posX(), EPS);

        for (DoorDirection dir : DoorDirection.values()) {
            state.setDoorMoveDirection(rootId, dir);
            Node door = state.findNode(rootId);
            assertEquals(DoorMotionType.SLIDING, door.doorPreset().motionType());
            assertEquals(dir, door.doorPreset().moveDirection());
            assertEquals(2, door.doorKeyframes().size());
            Keyframe end = door.doorKeyframes().get(1);
            assertKeyframeEquals(end, 1.0f, dir.dx() * 1.6f, dir.dy() * 1.6f, dir.dz() * 1.6f, 0f, 0f, 0f);
        }
    }

    // ==================== 3. Folding Door (折页门) ====================

    @Test
    void foldingDoorDefaultsToPosY90SupportsAllSixDirectionsAndPreservesCustomAngle() {
        // Switching from default SLIDING (+X) to FOLDING defaults to +Y (+90 deg)
        DoorPreset foldFromDefault = DoorPreset.DEFAULT.withMotionType(DoorMotionType.FOLDING);
        assertEquals(DoorMotionType.FOLDING, foldFromDefault.motionType());
        assertEquals(DoorDirection.POS_Y, foldFromDefault.moveDirection());

        List<Keyframe> defaultFoldKfs = foldFromDefault.buildKeyframes(null, DoorPreset.DEFAULT_SLIDE_DISTANCE, DoorPreset.DEFAULT_FOLD_ANGLE_DEG);
        assertEquals(2, defaultFoldKfs.size());
        assertKeyframeEquals(defaultFoldKfs.get(0), 0.0f, 0f, 0f, 0f, 0f, 0f, 0f);
        assertKeyframeEquals(defaultFoldKfs.get(1), 1.0f, 0f, 0f, 0f, 0f, 90f, 0f);

        // Constructor with null moveDirection defaults FOLDING to POS_Y
        DoorPreset nullDirFold = new DoorPreset(DoorMotionType.FOLDING, null, null);
        assertEquals(DoorDirection.POS_Y, nullDirFold.moveDirection());

        // All 6 rotation directions preserve custom angle and start position/rotation
        Keyframe start = new Keyframe(0.0f, 0.2f, 0.0f, -0.3f, 5f, -10f, 15f);
        float customAngle = 125.0f;
        for (DoorDirection dir : DoorDirection.values()) {
            DoorPreset preset = new DoorPreset(DoorMotionType.FOLDING, dir, dir.defaultOutwardForSlide());
            List<Keyframe> kfs = preset.buildKeyframes(start, 0.85f, customAngle);

            assertEquals(2, kfs.size());
            assertKeyframeEquals(kfs.get(0), 0.0f, 0.2f, 0.0f, -0.3f, 5f, -10f, 15f);
            assertKeyframeEquals(kfs.get(1), 1.0f, 0.2f, 0.0f, -0.3f,
                    5f + dir.dx() * customAngle,
                    -10f + dir.dy() * customAngle,
                    15f + dir.dz() * customAngle);
            assertEquals(customAngle, preset.extractFoldAngle(kfs), EPS);
        }

        // Verify angle magnitude preservation across all 6 directions via editor state
        ModelWorkbenchEditorState state = createDoorEditor();
        String rootId = state.currentDraft().roots().get(0).id();

        state.setDoorMotionType(rootId, DoorMotionType.FOLDING);
        assertEquals(DoorDirection.POS_Y, state.doorPreset(rootId).moveDirection());
        assertEquals(90.0f, state.findNode(rootId).doorKeyframes().get(1).rotY(), EPS);

        state.selectEndKeyframe(rootId);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Y, 135.0f, true);

        for (DoorDirection dir : DoorDirection.values()) {
            state.setDoorMoveDirection(rootId, dir);
            Node door = state.findNode(rootId);
            assertEquals(DoorMotionType.FOLDING, door.doorPreset().motionType());
            assertEquals(dir, door.doorPreset().moveDirection());
            assertEquals(2, door.doorKeyframes().size());
            Keyframe end = door.doorKeyframes().get(1);
            assertKeyframeEquals(end, 1.0f, 0f, 0f, 0f, dir.dx() * 135f, dir.dy() * 135f, dir.dz() * 135f);
        }

        // Switching from FOLDING (Y-axis) back to SLIDING resets vertical Y to horizontal +X / -Z
        state.setDoorMoveDirection(rootId, DoorDirection.NEG_Y);
        state.setDoorMotionType(rootId, DoorMotionType.SLIDING);
        assertEquals(DoorMotionType.SLIDING, state.doorPreset(rootId).motionType());
        assertEquals(DoorDirection.POS_X, state.doorPreset(rootId).moveDirection());
        assertEquals(DoorDirection.NEG_Z, state.doorPreset(rootId).outwardDirection());
    }

    // ==================== 4. DoorPreset.inferFromKeyframes ====================

    @Test
    void inferFromKeyframesAccuratelyDetectsPlugSlidingAndFolding() {
        assertEquals(DoorPreset.DEFAULT, DoorPreset.inferFromKeyframes(null));
        assertEquals(DoorPreset.DEFAULT, DoorPreset.inferFromKeyframes(List.of()));
        assertEquals(DoorPreset.DEFAULT, DoorPreset.inferFromKeyframes(List.of(new Keyframe(0f, 0f, 0f, 0f, 0f, 0f, 0f))));

        Keyframe shiftedStart = new Keyframe(0.0f, 0.3f, -0.2f, 0.5f, 10f, -20f, 5f);

        // PLUG: test every perpendicular (move, outward) pair
        for (DoorDirection outward : DoorDirection.values()) {
            for (DoorDirection slide : DoorDirection.values()) {
                if (outward.isParallelTo(slide)) continue;
                DoorPreset expected = new DoorPreset(DoorMotionType.PLUG, slide, outward);
                List<Keyframe> kfs = expected.buildKeyframes(shiftedStart, 0.9f, 90f);
                DoorPreset inferred = DoorPreset.inferFromKeyframes(kfs);
                assertEquals(DoorMotionType.PLUG, inferred.motionType(), "Failed PLUG inference for " + expected);
                assertEquals(slide, inferred.moveDirection(), "Wrong slide dir for " + expected);
                assertEquals(outward, inferred.outwardDirection(), "Wrong outward dir for " + expected);
            }
        }

        // SLIDING: test all 6 directions
        for (DoorDirection slide : DoorDirection.values()) {
            DoorPreset expected = new DoorPreset(DoorMotionType.SLIDING, slide, slide.defaultOutwardForSlide());
            List<Keyframe> kfs = expected.buildKeyframes(shiftedStart, 0.75f, 90f);
            DoorPreset inferred = DoorPreset.inferFromKeyframes(kfs);
            assertEquals(DoorMotionType.SLIDING, inferred.motionType());
            assertEquals(slide, inferred.moveDirection());
        }

        // FOLDING: test all 6 rotation directions
        for (DoorDirection rotDir : DoorDirection.values()) {
            DoorPreset expected = new DoorPreset(DoorMotionType.FOLDING, rotDir, rotDir.defaultOutwardForSlide());
            List<Keyframe> kfs = expected.buildKeyframes(shiftedStart, 0.85f, 75f);
            DoorPreset inferred = DoorPreset.inferFromKeyframes(kfs);
            assertEquals(DoorMotionType.FOLDING, inferred.motionType());
            assertEquals(rotDir, inferred.moveDirection());
        }
    }

    // ==================== 5. Editor State Start/End Frame Editing & Undo/Redo ====================

    @Test
    void editorStateEditsStartAndEndFramePositionAndRotationViaFieldsAndGizmo() {
        ModelWorkbenchEditorState state = createDoorEditor();
        String rootId = state.currentDraft().roots().get(0).id();

        // selectStartKeyframe selects index 0, toggles off when clicked again; editKeyframe does not toggle off
        state.selectStartKeyframe(rootId);
        assertEquals(0, state.selectedKeyframeIndex());
        assertEquals(0.0f, state.doorPreviewProgress(), EPS);
        state.selectStartKeyframe(rootId);
        assertEquals(-1, state.selectedKeyframeIndex());

        state.editKeyframe(rootId, 0);
        assertEquals(0, state.selectedKeyframeIndex());
        state.editKeyframe(rootId, 0);
        assertEquals(0, state.selectedKeyframeIndex());

        // Edit start frame position & rotation via numeric fields
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_X, 0.15f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Y, -0.25f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z, 0.35f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_X, 12f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Y, -30f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Z, 8f, true);

        assertEquals(0.15f, state.readFieldValue(ModelWorkbenchEditorState.FIELD_POS_X), EPS);
        assertEquals(-0.25f, state.readFieldValue(ModelWorkbenchEditorState.FIELD_POS_Y), EPS);
        assertEquals(0.35f, state.readFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z), EPS);
        assertEquals(12f, state.readFieldValue(ModelWorkbenchEditorState.FIELD_ROT_X), EPS);
        assertEquals(-30f, state.readFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Y), EPS);
        assertEquals(8f, state.readFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Z), EPS);
        assertKeyframeEquals(state.findNode(rootId).doorKeyframes().get(0),
                0.0f, 0.15f, -0.25f, 0.35f, 12f, -30f, 8f);

        // Select end frame and edit position & rotation via fields
        state.selectEndKeyframe(rootId);
        assertEquals(1, state.selectedKeyframeIndex());
        assertEquals(1.0f, state.doorPreviewProgress(), EPS);

        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_X, 1.25f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Y, 0.4f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z, -0.5f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_X, -5f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Y, 45f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Z, 20f, true);

        assertKeyframeEquals(state.findNode(rootId).doorKeyframes().get(1),
                1.0f, 1.25f, 0.4f, -0.5f, -5f, 45f, 20f);

        // Gizmo drag MOVE on end frame along +Y (1/16 snap) and Shift fine-snap (0.01) on +Z
        state.setToolMode(ToolMode.MOVE);
        state.beginGizmoDrag(100, 100, ModelWorkbenchGizmoEngine.AXIS_Y);
        state.applyGizmoDragDelta(0.5f, 10.0, false);
        state.handleMouseReleased(110, 100, 0, null, null, 0, 0, 800, 600, true);
        assertEquals(0.9f, state.findNode(rootId).doorKeyframes().get(1).posY(), EPS);

        state.beginGizmoDrag(100, 100, ModelWorkbenchGizmoEngine.AXIS_Z);
        state.applyGizmoDragDelta(0.104f, 10.0, true); // shiftDown -> 0.01 snap -> +0.10
        state.handleMouseReleased(110, 100, 0, null, null, 0, 0, 800, 600, true);
        assertEquals(-0.4f, state.findNode(rootId).doorKeyframes().get(1).posZ(), EPS);

        // Gizmo drag ROTATE on end frame around Y (dx * 0.75 when !shiftDown)
        state.setToolMode(ToolMode.ROTATE);
        state.beginGizmoDrag(100, 100, ModelWorkbenchGizmoEngine.AXIS_Y);
        state.applyGizmoDragDelta(0.0f, 20.0, false); // +15 deg
        state.handleMouseReleased(120, 100, 0, null, null, 0, 0, 800, 600, true);
        assertEquals(60f, state.findNode(rootId).doorKeyframes().get(1).rotY(), EPS);

        // Undo gizmo rotation restores 45 deg, redo restores 60 deg
        assertTrue(state.undo());
        assertEquals(45f, state.findNode(rootId).doorKeyframes().get(1).rotY(), EPS);
        assertTrue(state.redo());
        assertEquals(60f, state.findNode(rootId).doorKeyframes().get(1).rotY(), EPS);
    }

    @Test
    void plugModeEditingStartFrameKeepsUnplugFrameAlignedWithStartPlusOnePixelOutward() {
        ModelWorkbenchEditorState state = createDoorEditor();
        String rootId = state.currentDraft().roots().get(0).id();

        state.setDoorMotionType(rootId, DoorMotionType.PLUG);
        state.setDoorOutwardDirection(rootId, DoorDirection.POS_Z);
        state.setDoorMoveDirection(rootId, DoorDirection.NEG_X);

        Node initial = state.findNode(rootId);
        assertEquals(3, initial.doorKeyframes().size());
        assertKeyframeEquals(initial.doorKeyframes().get(1), 0.25f, 0f, 0f, 0.0625f, 0f, 0f, 0f);

        // Edit start frame position & rotation via fields
        state.selectStartKeyframe(rootId);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_X, 0.5f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Y, 0.25f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z, -0.75f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_X, 10f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Y, 25f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Z, -15f, true);

        List<Keyframe> afterFields = state.findNode(rootId).doorKeyframes();
        assertEquals(3, afterFields.size());
        assertKeyframeEquals(afterFields.get(0), 0.0f, 0.5f, 0.25f, -0.75f, 10f, 25f, -15f);
        assertKeyframeEquals(afterFields.get(1), 0.25f, 0.5f, 0.25f, -0.75f + 0.0625f, 10f, 25f, -15f);

        // Edit start frame via gizmo MOVE (1/16 snap: -0.2 -> -0.1875) and ROTATE drags: middle unplug frame stays aligned
        state.setToolMode(ToolMode.MOVE);
        state.beginGizmoDrag(50, 50, ModelWorkbenchGizmoEngine.AXIS_X);
        state.applyGizmoDragDelta(-0.2f, -5.0, false);
        state.handleMouseReleased(45, 50, 0, null, null, 0, 0, 800, 600, true);

        state.setToolMode(ToolMode.ROTATE);
        state.beginGizmoDrag(50, 50, ModelWorkbenchGizmoEngine.AXIS_Z);
        state.applyGizmoDragDelta(0.0f, 40.0, false); // +30 deg
        state.handleMouseReleased(90, 50, 0, null, null, 0, 0, 800, 600, true);

        List<Keyframe> afterGizmo = state.findNode(rootId).doorKeyframes();
        assertKeyframeEquals(afterGizmo.get(0), 0.0f, 0.3125f, 0.25f, -0.75f, 10f, 25f, 15f);
        assertKeyframeEquals(afterGizmo.get(1), 0.25f, 0.3125f, 0.25f, -0.75f + 0.0625f, 10f, 25f, 15f);

        // Editing end frame (index 2) leaves start and 25% unplug frame untouched
        state.selectEndKeyframe(rootId);
        assertEquals(2, state.selectedKeyframeIndex());
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_X, -1.5f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Y, 40f, true);

        List<Keyframe> afterEndEdit = state.findNode(rootId).doorKeyframes();
        assertKeyframeEquals(afterEndEdit.get(0), 0.0f, 0.3125f, 0.25f, -0.75f, 10f, 25f, 15f);
        assertKeyframeEquals(afterEndEdit.get(1), 0.25f, 0.3125f, 0.25f, -0.75f + 0.0625f, 10f, 25f, 15f);
        assertEquals(-1.5f, afterEndEdit.get(2).posX(), EPS);
        assertEquals(40f, afterEndEdit.get(2).rotY(), EPS);
    }

    @Test
    void switchingModeAndDirectionPreservesStartFrameSelectionAndSupportsUndoRedo() {
        ModelWorkbenchEditorState state = createDoorEditor();
        String rootId = state.currentDraft().roots().get(0).id();

        // Customize start frame
        state.selectStartKeyframe(rootId);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_X, 0.2f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Y, 0.1f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z, -0.3f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_ROT_Y, 15f, true);

        // Switch to end frame editing before changing modes to verify end-index tracking
        state.selectEndKeyframe(rootId);
        assertEquals(1, state.selectedKeyframeIndex());

        // SLIDING -> PLUG: start frame preserved, end selection tracks index 2
        state.setDoorMotionType(rootId, DoorMotionType.PLUG);
        assertEquals(2, state.selectedKeyframeIndex());
        Node plugDoor = state.findNode(rootId);
        assertEquals(DoorMotionType.PLUG, plugDoor.doorPreset().motionType());
        assertEquals(3, plugDoor.doorKeyframes().size());
        assertKeyframeEquals(plugDoor.doorKeyframes().get(0), 0.0f, 0.2f, 0.1f, -0.3f, 0f, 15f, 0f);
        assertKeyframeEquals(plugDoor.doorKeyframes().get(1), 0.25f, 0.2f, 0.1f, -0.3f - 0.0625f, 0f, 15f, 0f);

        // Change outward direction on PLUG: start frame preserved
        state.setDoorOutwardDirection(rootId, DoorDirection.POS_Z);
        Node plugOutPosZ = state.findNode(rootId);
        assertEquals(DoorDirection.POS_Z, plugOutPosZ.doorPreset().outwardDirection());
        assertKeyframeEquals(plugOutPosZ.doorKeyframes().get(0), 0.0f, 0.2f, 0.1f, -0.3f, 0f, 15f, 0f);
        assertKeyframeEquals(plugOutPosZ.doorKeyframes().get(1), 0.25f, 0.2f, 0.1f, -0.3f + 0.0625f, 0f, 15f, 0f);

        // PLUG -> FOLDING: start frame preserved, end selection tracks index 1
        state.setDoorMotionType(rootId, DoorMotionType.FOLDING);
        assertEquals(1, state.selectedKeyframeIndex());
        Node foldDoor = state.findNode(rootId);
        assertEquals(DoorMotionType.FOLDING, foldDoor.doorPreset().motionType());
        assertEquals(2, foldDoor.doorKeyframes().size());
        assertKeyframeEquals(foldDoor.doorKeyframes().get(0), 0.0f, 0.2f, 0.1f, -0.3f, 0f, 15f, 0f);
        assertKeyframeEquals(foldDoor.doorKeyframes().get(1), 1.0f, 0.2f, 0.1f, -0.3f, 0f, 105f, 0f);

        // Undo back through FOLDING -> PLUG(POS_Z) -> PLUG(NEG_Z) -> SLIDING
        assertTrue(state.undo());
        assertEquals(DoorMotionType.PLUG, state.doorPreset(rootId).motionType());
        assertEquals(DoorDirection.POS_Z, state.doorPreset(rootId).outwardDirection());
        assertEquals(3, state.findNode(rootId).doorKeyframes().size());

        assertTrue(state.undo());
        assertEquals(DoorMotionType.PLUG, state.doorPreset(rootId).motionType());
        assertEquals(DoorDirection.NEG_Z, state.doorPreset(rootId).outwardDirection());

        assertTrue(state.undo());
        assertEquals(DoorMotionType.SLIDING, state.doorPreset(rootId).motionType());
        assertEquals(2, state.findNode(rootId).doorKeyframes().size());
        assertKeyframeEquals(state.findNode(rootId).doorKeyframes().get(0), 0.0f, 0.2f, 0.1f, -0.3f, 0f, 15f, 0f);

        // Redo all three steps back to FOLDING
        assertTrue(state.redo());
        assertEquals(DoorMotionType.PLUG, state.doorPreset(rootId).motionType());
        assertEquals(DoorDirection.NEG_Z, state.doorPreset(rootId).outwardDirection());

        assertTrue(state.redo());
        assertEquals(DoorDirection.POS_Z, state.doorPreset(rootId).outwardDirection());

        assertTrue(state.redo());
        assertEquals(DoorMotionType.FOLDING, state.doorPreset(rootId).motionType());
        assertKeyframeEquals(state.findNode(rootId).doorKeyframes().get(1), 1.0f, 0.2f, 0.1f, -0.3f, 0f, 105f, 0f);
    }

    // ==================== 6. WorkbenchTransform on PLUG Door ====================

    @Test
    void workbenchTransformRotatePreservesPlugKinematicsAndInfersDirections() {
        DoorPreset plugPreset = new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_X, DoorDirection.NEG_Z);
        List<Keyframe> kfs = plugPreset.buildKeyframes(null, 0.85f, 90f);
        Node plugNode = Node.createGroup("plug_door")
                .withNodeType(NodeType.DOOR)
                .withDoorPreset(plugPreset)
                .withDoorKeyframes(kfs);
        SceneConfig scene = new SceneConfig(List.of(plugNode), SceneConfig.CURRENT_VERSION);

        // CW_90: (-z, y, x) -> outward -Z becomes +X, slide +X becomes +Z
        Node rot90 = WorkbenchTransform.rotate(scene, Rotation90.CW_90).roots().get(0);
        assertPlugTransform(rot90, DoorDirection.POS_Z, DoorDirection.POS_X, 0.85f);

        // CW_180: (-x, y, -z) -> outward -Z becomes +Z, slide +X becomes -X
        Node rot180 = WorkbenchTransform.rotate(scene, Rotation90.CW_180).roots().get(0);
        assertPlugTransform(rot180, DoorDirection.NEG_X, DoorDirection.POS_Z, 0.85f);

        // CW_270: (z, y, -x) -> outward -Z becomes -X, slide +X becomes -Z
        Node rot270 = WorkbenchTransform.rotate(scene, Rotation90.CW_270).roots().get(0);
        assertPlugTransform(rot270, DoorDirection.NEG_Z, DoorDirection.NEG_X, 0.85f);

        // 4 x CW_90 restores original plug directions & keyframes
        SceneConfig fullTurn = scene;
        for (int i = 0; i < 4; i++) {
            fullTurn = WorkbenchTransform.rotate(fullTurn, Rotation90.CW_90);
        }
        assertPlugTransform(fullTurn.roots().get(0), DoorDirection.POS_X, DoorDirection.NEG_Z, 0.85f);
    }

    @Test
    void workbenchTransformMirrorAndFlipVerticalPreservePlugKinematicsAndInferDirections() {
        DoorPreset horizPlug = new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_X, DoorDirection.NEG_Z);
        Node horizNode = Node.createGroup("plug_h")
                .withNodeType(NodeType.DOOR)
                .withDoorPreset(horizPlug)
                .withDoorKeyframes(horizPlug.buildKeyframes(null, 1.1f, 90f));
        SceneConfig horizScene = new SceneConfig(List.of(horizNode), SceneConfig.CURRENT_VERSION);

        // Mirror LEFT_RIGHT flips Z: outward -Z -> +Z, slide +X stays +X
        SceneConfig leftRight = WorkbenchTransform.mirror(horizScene, MirrorAxis.LEFT_RIGHT);
        assertPlugTransform(leftRight.roots().get(0), DoorDirection.POS_X, DoorDirection.POS_Z, 1.1f);
        // Double mirror restores original
        assertPlugTransform(WorkbenchTransform.mirror(leftRight, MirrorAxis.LEFT_RIGHT).roots().get(0),
                DoorDirection.POS_X, DoorDirection.NEG_Z, 1.1f);

        // Mirror FRONT_BACK flips X: outward -Z stays -Z, slide +X -> -X
        SceneConfig frontBack = WorkbenchTransform.mirror(horizScene, MirrorAxis.FRONT_BACK);
        assertPlugTransform(frontBack.roots().get(0), DoorDirection.NEG_X, DoorDirection.NEG_Z, 1.1f);
        assertPlugTransform(WorkbenchTransform.mirror(frontBack, MirrorAxis.FRONT_BACK).roots().get(0),
                DoorDirection.POS_X, DoorDirection.NEG_Z, 1.1f);

        // Flip vertical on horizontal plug door keeps horizontal outward & slide intact
        SceneConfig horizFlipped = WorkbenchTransform.flipVertical(horizScene);
        assertPlugTransform(horizFlipped.roots().get(0), DoorDirection.POS_X, DoorDirection.NEG_Z, 1.1f);

        // Flip vertical on vertical-slide plug door (+Y slide, -Z outward -> -Y slide, -Z outward)
        DoorPreset vertSlidePlug = new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_Y, DoorDirection.NEG_Z);
        Node vertSlideNode = Node.createGroup("plug_vs")
                .withNodeType(NodeType.DOOR)
                .withDoorPreset(vertSlidePlug)
                .withDoorKeyframes(vertSlidePlug.buildKeyframes(null, 0.9f, 90f));
        SceneConfig vertSlideFlipped = WorkbenchTransform.flipVertical(
                new SceneConfig(List.of(vertSlideNode), SceneConfig.CURRENT_VERSION));
        assertPlugTransform(vertSlideFlipped.roots().get(0), DoorDirection.NEG_Y, DoorDirection.NEG_Z, 0.9f);

        // Flip vertical on vertical-outward plug door (+X slide, +Y outward -> +X slide, -Y outward)
        DoorPreset vertOutPlug = new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_X, DoorDirection.POS_Y);
        Node vertOutNode = Node.createGroup("plug_vo")
                .withNodeType(NodeType.DOOR)
                .withDoorPreset(vertOutPlug)
                .withDoorKeyframes(vertOutPlug.buildKeyframes(null, 0.9f, 90f));
        SceneConfig vertOutFlipped = WorkbenchTransform.flipVertical(
                new SceneConfig(List.of(vertOutNode), SceneConfig.CURRENT_VERSION));
        assertPlugTransform(vertOutFlipped.roots().get(0), DoorDirection.POS_X, DoorDirection.NEG_Y, 0.9f);
    }

    private static void assertPlugTransform(
            Node transformed,
            DoorDirection expectedSlide,
            DoorDirection expectedOutward,
            float expectedSlideDistance) {
        assertEquals(NodeType.DOOR, transformed.nodeType());
        List<Keyframe> kfs = transformed.doorKeyframes();
        assertEquals(3, kfs.size());

        DoorPreset inferred = DoorPreset.inferFromKeyframes(kfs);
        assertEquals(DoorMotionType.PLUG, inferred.motionType());
        assertEquals(expectedSlide, inferred.moveDirection());
        assertEquals(expectedOutward, inferred.outwardDirection());
        assertEquals(inferred, transformed.doorPreset());

        Keyframe start = kfs.get(0);
        Keyframe unplug = kfs.get(1);
        Keyframe open = kfs.get(2);
        assertKeyframeEquals(unplug, DoorPreset.PLUG_UNPLUG_TIME,
                start.posX() + expectedOutward.dx() * DoorPreset.PLUG_OUTWARD_PIXELS,
                start.posY() + expectedOutward.dy() * DoorPreset.PLUG_OUTWARD_PIXELS,
                start.posZ() + expectedOutward.dz() * DoorPreset.PLUG_OUTWARD_PIXELS,
                start.rotX(), start.rotY(), start.rotZ());
        assertKeyframeEquals(open, 1.0f,
                unplug.posX() + expectedSlide.dx() * expectedSlideDistance,
                unplug.posY() + expectedSlide.dy() * expectedSlideDistance,
                unplug.posZ() + expectedSlide.dz() * expectedSlideDistance,
                start.rotX(), start.rotY(), start.rotZ());
        assertEquals(expectedSlideDistance, inferred.extractSlideDistance(kfs), EPS);
    }

    // ==================== 7. Node Pure-Java Door Domain Helpers ====================

    @Test
    void nodeApplyDoorPresetAndWithUpdatedDoorKeyframeDirectlyEnforceDomainRules() {
        Node door = Node.createGroup("direct_door").withNodeType(NodeType.DOOR);
        assertSame(door, door.applyDoorPreset(null));
        assertSame(door, door.withUpdatedDoorKeyframe(-1, new Keyframe(0f, 1f, 0f, 0f, 0f, 0f, 0f)));
        assertSame(door, door.withUpdatedDoorKeyframe(99, new Keyframe(0f, 1f, 0f, 0f, 0f, 0f, 0f)));
        assertSame(door, door.withUpdatedDoorKeyframe(0, null));

        // Customize start & slide distance, then apply PLUG preset directly on Node
        Node customSlide = door
                .withUpdatedDoorKeyframe(0, new Keyframe(0.0f, 0.1f, 0.2f, 0.3f, 0f, 10f, 0f))
                .withUpdatedDoorKeyframe(1, new Keyframe(1.0f, 1.3f, 0.2f, 0.3f, 0f, 10f, 0f));
        DoorPreset plugPreset = new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_Z, DoorDirection.NEG_X);
        Node plugNode = customSlide.applyDoorPreset(plugPreset);

        assertEquals(plugPreset, plugNode.doorPreset());
        assertEquals(3, plugNode.doorKeyframes().size());
        assertKeyframeEquals(plugNode.doorKeyframes().get(0), 0.0f, 0.1f, 0.2f, 0.3f, 0f, 10f, 0f);
        assertKeyframeEquals(plugNode.doorKeyframes().get(1), 0.25f, 0.1f - 0.0625f, 0.2f, 0.3f, 0f, 10f, 0f);
        assertKeyframeEquals(plugNode.doorKeyframes().get(2), 1.0f, 0.1f - 0.0625f, 0.2f, 0.3f + 1.2f, 0f, 10f, 0f);

        // Directly updating start frame on PLUG Node keeps middle 25% frame aligned at start + 1px outward
        Node shiftedPlug = plugNode.withUpdatedDoorKeyframe(0,
                new Keyframe(0.0f, -0.4f, 0.5f, 0.6f, 5f, -15f, 20f));
        assertKeyframeEquals(shiftedPlug.doorKeyframes().get(0), 0.0f, -0.4f, 0.5f, 0.6f, 5f, -15f, 20f);
        assertKeyframeEquals(shiftedPlug.doorKeyframes().get(1), 0.25f, -0.4f - 0.0625f, 0.5f, 0.6f, 5f, -15f, 20f);
    }

    // ==================== 8. Persistence, .crh Archive, Network Codecs & Transitive Textures ====================

    private static SceneConfig buildAmbiguousDoorScene() {
        // 1) SLIDING +X whose custom end frame also rotates 30 deg (inferFromKeyframes would misclassify as FOLDING)
        List<Keyframe> slidingWithRot = List.of(
                new Keyframe(0.0f, 0.1f, 0f, -0.1f, 0f, 0f, 0f),
                new Keyframe(1.0f, 0.95f, 0f, -0.1f, 0f, 30f, 0f));
        assertEquals(DoorMotionType.FOLDING, DoorPreset.inferFromKeyframes(slidingWithRot).motionType());
        Node slidingNode = Node.createGroup("ambig_slide")
                .withNodeType(NodeType.DOOR)
                .withDoorPreset(new DoorPreset(DoorMotionType.SLIDING, DoorDirection.POS_X, DoorDirection.NEG_Z))
                .withDoorKeyframes(slidingWithRot);

        // 2) PLUG (-Z slide, +X outward) whose custom middle frame moved 0.45 > 0.30 (inferFromKeyframes would misclassify as SLIDING)
        List<Keyframe> wideUnplug = List.of(
                new Keyframe(0.0f, 0f, 0f, 0f, 0f, 0f, 0f),
                new Keyframe(0.25f, 0.45f, 0f, 0f, 0f, 0f, 0f),
                new Keyframe(1.0f, 0.45f, 0f, -0.85f, 0f, 0f, 0f));
        assertEquals(DoorMotionType.SLIDING, DoorPreset.inferFromKeyframes(wideUnplug).motionType());
        Node plugNode = Node.createGroup("ambig_plug")
                .withNodeType(NodeType.DOOR)
                .withDoorPreset(new DoorPreset(DoorMotionType.PLUG, DoorDirection.NEG_Z, DoorDirection.POS_X))
                .withDoorKeyframes(wideUnplug);

        // 3) FOLDING (-Y) with small 10 deg angle + 0.6 translation (inferFromKeyframes would misclassify as SLIDING)
        List<Keyframe> foldWithTranslation = List.of(
                new Keyframe(0.0f, 0f, 0f, 0f, 0f, 0f, 0f),
                new Keyframe(1.0f, 0.6f, 0f, 0f, 0f, -10f, 0f));
        assertEquals(DoorMotionType.SLIDING, DoorPreset.inferFromKeyframes(foldWithTranslation).motionType());
        Node foldNode = Node.createGroup("ambig_fold")
                .withNodeType(NodeType.DOOR)
                .withDoorPreset(new DoorPreset(DoorMotionType.FOLDING, DoorDirection.NEG_Y, DoorDirection.NEG_Z))
                .withDoorKeyframes(foldWithTranslation);

        return new SceneConfig(List.of(slidingNode, plugNode, foldNode), SceneConfig.CURRENT_VERSION);
    }

    @Test
    void cellPayloadAndCrhArchiveRoundTripPreservesExplicitDoorPresetDespiteAmbiguousKeyframes() throws IOException {
        SceneConfig scene = buildAmbiguousDoorScene();
        ModelWorkbenchCellData cellData = WorkbenchModels.toCellData(scene, true);
        assertEquals(3, cellData.version());

        // Z0 CellPayloadBinaryCodec round-trip
        byte[] encodedPayload = CellPayloadBinaryCodec.encode(cellData);
        CellPayload decodedPayload = CellPayloadBinaryCodec.decode(encodedPayload);
        assertInstanceOf(ModelWorkbenchCellData.class, decodedPayload);
        ModelWorkbenchCellData decodedCell = (ModelWorkbenchCellData) decodedPayload;
        assertEquals(cellData, decodedCell);

        SceneConfig fromCell = WorkbenchModels.fromCellData(decodedCell);
        assertEquals(scene, fromCell);
        assertEquals(DoorMotionType.SLIDING, fromCell.roots().get(0).doorPreset().motionType());
        assertEquals(DoorMotionType.PLUG, fromCell.roots().get(1).doorPreset().motionType());
        assertEquals(DoorDirection.NEG_Z, fromCell.roots().get(1).doorPreset().moveDirection());
        assertEquals(DoorDirection.POS_X, fromCell.roots().get(1).doorPreset().outwardDirection());
        assertEquals(DoorMotionType.FOLDING, fromCell.roots().get(2).doorPreset().motionType());
        assertEquals(DoorDirection.NEG_Y, fromCell.roots().get(2).doorPreset().moveDirection());

        // Full .crh v3.1 archive round-trip via CrhArchiveCodec
        BlockStateData wbBlock = new BlockStateData(
                BlockId.hexie("model_workbench"),
                Map.of("facing", "north"),
                Optional.of(cellData));
        CrhArchive.CarriageEntry carriage = new CrhArchive.CarriageEntry(
                3, 3, 5, 2.5, 2.5, false,
                Map.of(new Cell(0, 0, 0), wbBlock),
                List.of(), List.of(), Map.of());
        CrhArchive archive = new CrhArchive(
                CrhArchive.Kind.CARRIAGE, "door_preset_test", "tester", 1_700_000_000_000L, "3.1.0",
                List.of(carriage), List.of(), Map.of());

        byte[] crhBytes = CrhArchiveCodec.encode(archive);
        CrhArchive decodedArchive = CrhArchiveCodec.decode(crhBytes);

        BlockStateData restoredBlock = decodedArchive.carriages().get(0).blocks().get(new Cell(0, 0, 0));
        assertNotNull(restoredBlock);
        assertTrue(restoredBlock.payload().isPresent());
        ModelWorkbenchCellData restoredCell = assertInstanceOf(ModelWorkbenchCellData.class, restoredBlock.payload().get());
        assertEquals(cellData, restoredCell);

        SceneConfig restoredScene = WorkbenchModels.fromCellData(restoredCell);
        assertEquals(scene, restoredScene);
    }

    @Test
    void legacyV1AndV2ModelWorkbenchCellDataDecodesAndFallsBackToInferFromKeyframes() throws IOException {
        for (int legacyVer : new int[]{1, 2}) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(baos)) {
                out.writeByte(CellPayload.TAG_MODEL_WORKBENCH);
                out.writeInt(legacyVer);
                out.writeBoolean(false); // doorOpen
                out.writeInt(1); // 1 root node

                // WorkbenchNode body (v1/v2 has no doorPreset bytes)
                writeLenUtf(out, "grp_legacy");
                writeLenUtf(out, "legacy_plug");
                out.writeBoolean(true);  // group
                out.writeBoolean(true);  // visible
                out.writeBoolean(false); // locked
                out.writeFloat(0f); out.writeFloat(0f); out.writeFloat(0f); // pos
                out.writeFloat(0f); out.writeFloat(0f); out.writeFloat(0f); // rot
                out.writeFloat(1f); out.writeFloat(1f); out.writeFloat(1f); // scale
                out.writeFloat(0f); out.writeFloat(0f); out.writeFloat(0f); // pivot
                writeLenUtf(out, ""); // meshHash
                writeLenUtf(out, ""); // textureHash
                writeLenUtf(out, ""); // sourceFormat
                out.writeByte(ModelWorkbenchCellData.NodeType.DOOR.ordinal());
                out.writeInt(20); // durationTicks

                // 3 PLUG keyframes: outward -Z (1/16), slide +X (0.85)
                out.writeInt(3);
                writeKf(out, 0.0f, 0f, 0f, 0f, 0f, 0f, 0f);
                writeKf(out, 0.25f, 0f, 0f, -0.0625f, 0f, 0f, 0f);
                writeKf(out, 1.0f, 0.85f, 0f, -0.0625f, 0f, 0f, 0f);

                out.writeInt(0); // collisionBoxes
                if (legacyVer >= 2) {
                    out.writeInt(1); // 1 doorInteractBox in v2
                    writeLenUtf(out, "cb_interact");
                    writeLenUtf(out, "door_hit");
                    out.writeFloat(0f); out.writeFloat(0f); out.writeFloat(0f);
                    out.writeFloat(1f); out.writeFloat(2f); out.writeFloat(0.25f);
                    out.writeBoolean(true);
                }
                out.writeInt(0); // children
                out.writeInt(0); // spawnedColliderOffsets
            }

            CellPayload decoded = CellPayloadBinaryCodec.decode(baos.toByteArray());
            ModelWorkbenchCellData cellData = assertInstanceOf(ModelWorkbenchCellData.class, decoded);
            assertEquals(1, cellData.roots().size());
            ModelWorkbenchCellData.WorkbenchNode z0Node = cellData.roots().get(0);
            assertNull(z0Node.doorPreset(), "Legacy v" + legacyVer + " payload must decode with null Z0 doorPreset");
            assertTrue(z0Node.doorInteractBoxes().isEmpty(), "Legacy doorInteractBoxes must normalize into collisionBoxes");
            assertEquals(legacyVer >= 2 ? 1 : 0, z0Node.collisionBoxes().size());
            assertEquals(legacyVer >= 2 ? 1 : 0, cellData.doorInteractBoxes().size());

            SceneConfig scene = WorkbenchModels.fromCellData(cellData);
            Node node = scene.roots().get(0);
            assertEquals(new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_X, DoorDirection.NEG_Z), node.doorPreset());
            assertEquals(3, node.doorKeyframes().size());
        }
    }

    @Test
    void customBinaryCodecRoundTripsDoorPresetsAcrossWorkbenchAndCarriagePackets() throws IOException {
        SceneConfig baseScene = buildAmbiguousDoorScene();
        Node taggedFirst = baseScene.roots().get(0)
                .withAnchorTag(new AnchorTag(true, 1, 0, -2, Face.EAST, true));
        SceneConfig sceneWithTag = new SceneConfig(
                List.of(taggedFirst, baseScene.roots().get(1), baseScene.roots().get(2)),
                SceneConfig.CURRENT_VERSION);

        // 1) encodeWorkbench / decodeWorkbench
        SceneConfig decodedWb = CustomBinaryCodec.decodeWorkbench(CustomBinaryCodec.encodeWorkbench(baseScene));
        assertEquals(baseScene, decodedWb);

        // 2) encodeWorkbenchApply / decodeWorkbenchApply (preserving both DoorPreset and AnchorTag)
        Cell targetCell = new Cell(12, 65, -34);
        WorkbenchApplyMsg applyMsg = new WorkbenchApplyMsg(targetCell, sceneWithTag);
        WorkbenchApplyMsg decodedApply = CustomBinaryCodec.decodeWorkbenchApply(
                CustomBinaryCodec.encodeWorkbenchApply(applyMsg));
        assertEquals(targetCell, decodedApply.pos());
        assertEquals(sceneWithTag, decodedApply.config());
        assertEquals(new AnchorTag(true, 1, 0, -2, Face.EAST, true), decodedApply.config().roots().get(0).anchorTag());
        assertEquals(DoorMotionType.SLIDING, decodedApply.config().roots().get(0).doorPreset().motionType());
        assertEquals(DoorMotionType.PLUG, decodedApply.config().roots().get(1).doorPreset().motionType());
        assertEquals(DoorMotionType.FOLDING, decodedApply.config().roots().get(2).doorPreset().motionType());

        // 3) encodeCarriageWorkbenchApply / decodeCarriageWorkbenchApply
        UUID carriageId = UUID.fromString("12345678-1234-5678-9abc-def012345678");
        Cell localCell = new Cell(1, 2, -3);
        CarriageWorkbenchApplyMsg carMsg = new CarriageWorkbenchApplyMsg(carriageId, localCell, baseScene);
        CarriageWorkbenchApplyMsg decodedCar = CustomBinaryCodec.decodeCarriageWorkbenchApply(
                CustomBinaryCodec.encodeCarriageWorkbenchApply(carMsg));
        assertEquals(carriageId, decodedCar.carriageId());
        assertEquals(localCell, decodedCar.localCell());
        assertEquals(baseScene, decodedCar.config());

        // 4) Direct writeNode / readNode
        Node origNode = baseScene.roots().get(1);
        ByteArrayOutputStream nodeOut = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(nodeOut)) {
            CustomBinaryCodec.writeNode(dos, origNode, 0);
        }
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(nodeOut.toByteArray()))) {
            Node readBack = CustomBinaryCodec.readNode(dis, 0);
            assertEquals(origNode, readBack);
        }
    }

    @Test
    void workbenchTransformTransformsExplicitDoorPresetOnSceneAndCellDataIncludingFoldingAxialReflection() {
        // Explicit SLIDING +X with custom 30 deg rotY must NOT be reclassified as FOLDING after rotate/mirror/flip
        SceneConfig ambigScene = buildAmbiguousDoorScene();
        Node ambigSlideRot = WorkbenchTransform.rotate(ambigScene, Rotation90.CW_90).roots().get(0);
        assertEquals(DoorMotionType.SLIDING, ambigSlideRot.doorPreset().motionType());
        assertEquals(DoorDirection.POS_Z, ambigSlideRot.doorPreset().moveDirection());

        Node ambigSlideMir = WorkbenchTransform.mirror(ambigScene, MirrorAxis.FRONT_BACK).roots().get(0);
        assertEquals(DoorMotionType.SLIDING, ambigSlideMir.doorPreset().motionType());
        assertEquals(DoorDirection.NEG_X, ambigSlideMir.doorPreset().moveDirection());

        Node ambigSlideFlip = WorkbenchTransform.flipVertical(ambigScene).roots().get(0);
        assertEquals(DoorMotionType.SLIDING, ambigSlideFlip.doorPreset().motionType());
        assertEquals(DoorDirection.POS_X, ambigSlideFlip.doorPreset().moveDirection());

        // FOLDING axial reflection on SceneConfig:
        Node foldX = Node.createGroup("fx").withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.FOLDING, DoorDirection.POS_X, DoorDirection.NEG_Z));
        Node foldY = Node.createGroup("fy").withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.FOLDING, DoorDirection.POS_Y, DoorDirection.NEG_Z));
        Node foldZ = Node.createGroup("fz").withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.FOLDING, DoorDirection.POS_Z, DoorDirection.POS_X));
        SceneConfig foldScene = new SceneConfig(List.of(foldX, foldY, foldZ), SceneConfig.CURRENT_VERSION);

        // Rotate CW_90: +X -> +Z, +Y -> +Y, +Z -> -X
        SceneConfig foldRot = WorkbenchTransform.rotate(foldScene, Rotation90.CW_90);
        assertEquals(DoorDirection.POS_Z, foldRot.roots().get(0).doorPreset().moveDirection());
        assertEquals(DoorDirection.POS_Y, foldRot.roots().get(1).doorPreset().moveDirection());
        assertEquals(DoorDirection.NEG_X, foldRot.roots().get(2).doorPreset().moveDirection());

        // Mirror FRONT_BACK (flips X): axial flips Y & Z, keeps X
        SceneConfig foldFrontBack = WorkbenchTransform.mirror(foldScene, MirrorAxis.FRONT_BACK);
        assertEquals(DoorDirection.POS_X, foldFrontBack.roots().get(0).doorPreset().moveDirection());
        assertEquals(DoorDirection.NEG_Y, foldFrontBack.roots().get(1).doorPreset().moveDirection());
        assertEquals(DoorDirection.NEG_Z, foldFrontBack.roots().get(2).doorPreset().moveDirection());

        // Mirror LEFT_RIGHT (flips Z): axial flips X & Y, keeps Z
        SceneConfig foldLeftRight = WorkbenchTransform.mirror(foldScene, MirrorAxis.LEFT_RIGHT);
        assertEquals(DoorDirection.NEG_X, foldLeftRight.roots().get(0).doorPreset().moveDirection());
        assertEquals(DoorDirection.NEG_Y, foldLeftRight.roots().get(1).doorPreset().moveDirection());
        assertEquals(DoorDirection.POS_Z, foldLeftRight.roots().get(2).doorPreset().moveDirection());

        // Flip vertical (flips Y): axial flips X & Z, keeps Y
        SceneConfig foldFlipV = WorkbenchTransform.flipVertical(foldScene);
        assertEquals(DoorDirection.NEG_X, foldFlipV.roots().get(0).doorPreset().moveDirection());
        assertEquals(DoorDirection.POS_Y, foldFlipV.roots().get(1).doorPreset().moveDirection());
        assertEquals(DoorDirection.NEG_Z, foldFlipV.roots().get(2).doorPreset().moveDirection());

        // Same verification on Z0 ModelWorkbenchCellData via WorkbenchTransform & rotateCW
        ModelWorkbenchCellData foldCell = WorkbenchModels.toCellData(foldScene, false);
        ModelWorkbenchCellData foldCellRot = WorkbenchTransform.rotate(foldCell, Rotation90.CW_90);
        ModelWorkbenchCellData foldCellDirectRot = foldCell.rotateCW(1);
        assertEquals(ModelWorkbenchCellData.DoorDirection.POS_Z, foldCellRot.roots().get(0).doorPreset().moveDirection());
        assertEquals(ModelWorkbenchCellData.DoorDirection.POS_Y, foldCellRot.roots().get(1).doorPreset().moveDirection());
        assertEquals(ModelWorkbenchCellData.DoorDirection.NEG_X, foldCellRot.roots().get(2).doorPreset().moveDirection());
        for (int i = 0; i < 3; i++) {
            assertEquals(foldCellRot.roots().get(i).doorPreset(), foldCellDirectRot.roots().get(i).doorPreset());
            ModelWorkbenchCellData.DoorKeyframe kfA = foldCellRot.roots().get(i).doorKeyframes().get(1);
            ModelWorkbenchCellData.DoorKeyframe kfB = foldCellDirectRot.roots().get(i).doorKeyframes().get(1);
            assertEquals(kfA.rotX(), kfB.rotX(), EPS);
            assertEquals(kfA.rotY(), kfB.rotY(), EPS);
            assertEquals(kfA.rotZ(), kfB.rotZ(), EPS);
        }

        ModelWorkbenchCellData foldCellFB = WorkbenchTransform.mirror(foldCell, MirrorAxis.FRONT_BACK);
        assertEquals(ModelWorkbenchCellData.DoorDirection.POS_X, foldCellFB.roots().get(0).doorPreset().moveDirection());
        assertEquals(ModelWorkbenchCellData.DoorDirection.NEG_Y, foldCellFB.roots().get(1).doorPreset().moveDirection());
        assertEquals(ModelWorkbenchCellData.DoorDirection.NEG_Z, foldCellFB.roots().get(2).doorPreset().moveDirection());

        ModelWorkbenchCellData foldCellLR = WorkbenchTransform.mirror(foldCell, MirrorAxis.LEFT_RIGHT);
        assertEquals(ModelWorkbenchCellData.DoorDirection.NEG_X, foldCellLR.roots().get(0).doorPreset().moveDirection());
        assertEquals(ModelWorkbenchCellData.DoorDirection.NEG_Y, foldCellLR.roots().get(1).doorPreset().moveDirection());
        assertEquals(ModelWorkbenchCellData.DoorDirection.POS_Z, foldCellLR.roots().get(2).doorPreset().moveDirection());

        // PLUG on Z0 ModelWorkbenchCellData preserves explicit preset through rotate & mirror
        ModelWorkbenchCellData ambigCell = WorkbenchModels.toCellData(ambigScene, false);
        ModelWorkbenchCellData ambigCellRot = WorkbenchTransform.rotate(ambigCell, Rotation90.CW_90);
        ModelWorkbenchCellData.DoorPreset rotPlugPreset = ambigCellRot.roots().get(1).doorPreset();
        assertNotNull(rotPlugPreset);
        assertEquals(ModelWorkbenchCellData.DoorMotionType.PLUG, rotPlugPreset.motionType());
        assertEquals(ModelWorkbenchCellData.DoorDirection.POS_X, rotPlugPreset.moveDirection());
        assertEquals(ModelWorkbenchCellData.DoorDirection.POS_Z, rotPlugPreset.outwardDirection());
    }

    @Test
    void crhArchiveCollectEmbeddedAssetsTransitivelyBundlesHxmbMaterialTextures() throws IOException {
        try (ContentAssetStore assetStore = new ContentAssetStore(null)) {
            byte[] pngBytes = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4};
            AssetHash texHash = assetStore.put(AssetKind.WORKBENCH_PNG, pngBytes);

            List<WorkbenchMeshData.MaterialGroup> mats = List.of(
                    new WorkbenchMeshData.MaterialGroup(texHash.hex(), 0xFFFFFFFF, false));
            List<WorkbenchMeshData.Tri> tris = new ArrayList<>();
            WorkbenchMeshData.addBoxQuads(tris, 0, -0.5f, 0f, -0.5f, 0.5f, 1f, 0.5f);
            WorkbenchMeshData mesh = new WorkbenchMeshData(mats, tris);
            byte[] hxmbBytes = mesh.encodeGzip();
            AssetHash meshHash = assetStore.put(AssetKind.WORKBENCH_MESH, hxmbBytes);

            // ExternalModelImporter stores material textures inside HXMB and leaves node.textureHash empty
            Node importedLeaf = Node.createImportedModel("door_panel", meshHash.hex(), "", "bbmodel");
            Node doorGroup = Node.createGroup("imported_door")
                    .withChildren(List.of(importedLeaf))
                    .withNodeType(NodeType.DOOR)
                    .applyDoorPreset(new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_X, DoorDirection.NEG_Z));
            SceneConfig scene = new SceneConfig(List.of(doorGroup), SceneConfig.CURRENT_VERSION);
            ModelWorkbenchCellData cellData = WorkbenchModels.toCellData(scene, false);

            // Direct refs only contain meshHash; collectEmbeddedAssets must transitively harvest texHash
            assertTrue(cellData.referencedAssets().contains(meshHash));
            assertFalse(cellData.referencedAssets().contains(texHash));

            Map<AssetHash, CrhArchive.EmbeddedAsset> embedded =
                    CrhArchiveCodec.collectEmbeddedAssets(cellData.referencedAssets(), assetStore);
            assertEquals(2, embedded.size());
            assertEquals(AssetKind.WORKBENCH_MESH, embedded.get(meshHash).kind());
            assertArrayEquals(hxmbBytes, embedded.get(meshHash).bytes());
            assertEquals(AssetKind.WORKBENCH_PNG, embedded.get(texHash).kind());
            assertArrayEquals(pngBytes, embedded.get(texHash).bytes());

            // Encode & decode full .crh archive and verify both mesh and transitive PNG survive intact
            BlockStateData wbBlock = new BlockStateData(
                    BlockId.hexie("model_workbench"),
                    Map.of("facing", "north"),
                    Optional.of(cellData));
            CrhArchive.CarriageEntry carriage = new CrhArchive.CarriageEntry(
                    3, 3, 5, 2.5, 2.5, false,
                    Map.of(new Cell(0, 0, 0), wbBlock),
                    List.of(), List.of(), Map.of());
            CrhArchive archive = new CrhArchive(
                    CrhArchive.Kind.CARRIAGE, "hxmb_tex_test", "tester", 1_700_000_000_000L, "3.1.0",
                    List.of(carriage), List.of(), embedded);

            CrhArchive decoded = CrhArchiveCodec.decode(CrhArchiveCodec.encode(archive));
            assertEquals(2, decoded.embeddedAssets().size());
            assertArrayEquals(hxmbBytes, decoded.embeddedAssets().get(meshHash).bytes());
            assertArrayEquals(pngBytes, decoded.embeddedAssets().get(texHash).bytes());

            WorkbenchMeshData decodedMesh = WorkbenchMeshData.decodeGzip(decoded.embeddedAssets().get(meshHash).bytes());
            assertTrue(decodedMesh.referencedTextureHashes().contains(texHash.hex()));
        }
    }

    private static void writeLenUtf(DataOutputStream out, String s) throws IOException {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static void writeKf(
            DataOutputStream out,
            float t, float px, float py, float pz,
            float rx, float ry, float rz) throws IOException {
        out.writeFloat(t);
        out.writeFloat(px); out.writeFloat(py); out.writeFloat(pz);
        out.writeFloat(rx); out.writeFloat(ry); out.writeFloat(rz);
    }

    // ==================== 9. Unified Door Collision + Interact Boxes & CarriagePickVolumes ====================

    @Test
    void unifiedDoorCollisionAndInteractBoxesMergeLegacyAndDeduplicate() {
        CollisionBox colBox = new CollisionBox("cb_main", "door_col", 0f, 0f, 0f, 1f, 2f, 0.25f, true);
        CollisionBox dupById = new CollisionBox("cb_main", "dup_id", 0.5f, 0f, 0f, 1.5f, 2f, 0.25f, true);
        CollisionBox dupByBounds = new CollisionBox("cb_dup_bounds", "dup_bounds", 0f, 0f, 0f, 1f, 2f, 0.25f, true);
        CollisionBox distinctLegacy = new CollisionBox("cb_legacy", "legacy_hit", 1f, 0f, 0f, 2f, 2f, 0.25f, true);

        Node doorWithLegacy = new Node(
                "grp_door", "door", true, true, false,
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f, 0f,
                "", "", "", List.of(), NodeType.DOOR, 20, Keyframe.defaultDoor(),
                List.of(colBox), List.of(dupById, dupByBounds, distinctLegacy),
                AnchorTag.NONE, DoorPreset.DEFAULT);

        // Legacy doorInteractBoxes are merged into collisionBoxes (deduplicated) and normalized to empty
        assertTrue(doorWithLegacy.doorInteractBoxes().isEmpty());
        assertEquals(2, doorWithLegacy.collisionBoxes().size());
        assertEquals("cb_main", doorWithLegacy.collisionBoxes().get(0).id());
        assertEquals("cb_legacy", doorWithLegacy.collisionBoxes().get(1).id());

        CollisionBox staticBox = new CollisionBox("cb_static", "frame", -1f, 0f, 0f, 0f, 2f, 0.25f, true);
        Node staticRoot = Node.createGroup("frame_root").withCollisionBoxes(List.of(staticBox));
        SceneConfig scene = new SceneConfig(List.of(staticRoot, doorWithLegacy), SceneConfig.CURRENT_VERSION);

        // Unified interact boxes equal door collision boxes; when open, door boxes move to the 100% open pose (+0.85 X)
        assertTrue(scene.hasManualDoorInteractBoxes());
        assertEquals(scene.doorCollisionBoxes(), scene.doorInteractBoxes());
        assertEquals(2, scene.doorInteractBoxes().size());
        assertEquals(3, scene.activeCollisionBoxes(false).size());
        List<CollisionBox> openBoxes = scene.activeCollisionBoxes(true);
        assertEquals(3, openBoxes.size());
        assertEquals("cb_static", openBoxes.get(0).id());
        assertEquals(-1f, openBoxes.get(0).minX(), EPS);
        assertEquals("cb_main", openBoxes.get(1).id());
        assertEquals(0.85f, openBoxes.get(1).minX(), EPS);
        assertEquals(1.85f, openBoxes.get(1).maxX(), EPS);
        assertEquals("cb_legacy", openBoxes.get(2).id());
        assertEquals(1.85f, openBoxes.get(2).minX(), EPS);
        assertEquals(2.85f, openBoxes.get(2).maxX(), EPS);

        // Same legacy merge & deduplication invariant on Z0 ModelWorkbenchCellData.WorkbenchNode
        ModelWorkbenchCellData.CollisionBox z0Col =
                new ModelWorkbenchCellData.CollisionBox("cb_main", "door_col", 0f, 0f, 0f, 1f, 2f, 0.25f, true);
        ModelWorkbenchCellData.CollisionBox z0DupBounds =
                new ModelWorkbenchCellData.CollisionBox("cb_dup", "dup", 0f, 0f, 0f, 1f, 2f, 0.25f, true);
        ModelWorkbenchCellData.CollisionBox z0Distinct =
                new ModelWorkbenchCellData.CollisionBox("cb_leg", "leg", 1f, 0f, 0f, 2f, 2f, 0.25f, true);
        List<ModelWorkbenchCellData.DoorKeyframe> z0Kfs = List.of(
                new ModelWorkbenchCellData.DoorKeyframe(0f, 0f, 0f, 0f, 0f, 0f, 0f),
                new ModelWorkbenchCellData.DoorKeyframe(1f, 0.85f, 0f, 0f, 0f, 0f, 0f));
        ModelWorkbenchCellData.WorkbenchNode z0Door = new ModelWorkbenchCellData.WorkbenchNode(
                "grp_z0", "door", true, true, false,
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f, 0f,
                "", "", "", List.of(), ModelWorkbenchCellData.NodeType.DOOR, 20, z0Kfs,
                List.of(z0Col), List.of(z0DupBounds, z0Distinct), null);
        assertTrue(z0Door.doorInteractBoxes().isEmpty());
        assertEquals(2, z0Door.collisionBoxes().size());

        ModelWorkbenchCellData cellData = new ModelWorkbenchCellData(List.of(z0Door), false);
        assertTrue(cellData.hasManualDoorInteractBoxes());
        assertEquals(cellData.doorCollisionBoxes(), cellData.doorInteractBoxes());
        assertEquals(2, cellData.activeCollisionBoxes(false).size());
        List<ModelWorkbenchCellData.CollisionBox> z0OpenBoxes = cellData.activeCollisionBoxes(true);
        assertEquals(2, z0OpenBoxes.size());
        assertEquals(0.85f, z0OpenBoxes.get(0).minX(), EPS);
        assertEquals(1.85f, z0OpenBoxes.get(0).maxX(), EPS);

        // Editor state: unified outliner rows & isSelectedBoxDoorInteract() reflects root NodeType
        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(new Cell(0, 64, 0), scene);
        List<OutlinerRow> rows = state.outlinerRows();
        long doorBoxRows = rows.stream()
                .filter(r -> r.isCollisionBox() && doorWithLegacy.id().equals(r.ownerRootId()))
                .count();
        assertEquals(2, doorBoxRows);

        state.selectCollisionBox(doorWithLegacy.id(), "cb_main");
        assertTrue(state.isSelectedBoxDoorInteract());
        state.selectCollisionBox(staticRoot.id(), "cb_static");
        assertFalse(state.isSelectedBoxDoorInteract());

        // Compat addDoorInteractBox forwards into unified collisionBoxes
        CollisionBox added = state.addDoorInteractBox(doorWithLegacy.id());
        assertNotNull(added);
        Node updatedDoor = state.findNode(doorWithLegacy.id());
        assertTrue(updatedDoor.doorInteractBoxes().isEmpty());
        assertEquals(3, updatedDoor.collisionBoxes().size());
        assertTrue(state.isSelectedBoxDoorInteract());
    }

    @Test
    void carriagePickVolumesEmitsUnifiedDoorCollisionBoxesAsDoorLeafOpenOrClosed() {
        CollisionBox staticBox = new CollisionBox("cb_s", "static", -0.5f, 0f, 0f, 0f, 1f, 0.5f, true);
        CollisionBox doorBox = new CollisionBox("cb_d", "door", 0f, 0f, 0f, 1f, 2f, 0.25f, true);
        CollisionBox disabledDoorBox = new CollisionBox("cb_off", "disabled", 2f, 0f, 0f, 3f, 2f, 0.25f, false);

        Node staticRoot = Node.createGroup("static_root").withCollisionBoxes(List.of(staticBox));
        Node doorRoot = Node.createGroup("door_root")
                .withNodeType(NodeType.DOOR)
                .withCollisionBoxes(List.of(doorBox, disabledDoorBox));
        SceneConfig scene = new SceneConfig(List.of(staticRoot, doorRoot), SceneConfig.CURRENT_VERSION);

        Cell wbCell = new Cell(2, 1, -3);
        for (boolean open : new boolean[]{false, true}) {
            ModelWorkbenchCellData cellData = WorkbenchModels.toCellData(scene, open);
            BlockStateData state = new BlockStateData(
                    BlockId.hexie("model_workbench"),
                    Map.of("facing", "north", "open", Boolean.toString(open)),
                    Optional.of(cellData));

            List<CarriagePickVolume> vols = CarriagePickVolumes.build(Map.of(wbCell, state));
            assertEquals(2, vols.size(), "Expected 1 DOOR_LEAF + 1 DEFAULT volume when open=" + open);

            CarriagePickVolume doorVol = vols.stream()
                    .filter(v -> v.subPart() == PickSubPart.DOOR_LEAF)
                    .findFirst().orElseThrow();
            double expectedShift = open ? 0.85 : 0.0;
            assertEquals(2.0 + expectedShift, doorVol.localBox().minX(), 1e-4);
            assertEquals(1.0, doorVol.localBox().minY(), 1e-4);
            assertEquals(-3.0, doorVol.localBox().minZ(), 1e-4);
            assertEquals(3.0 + expectedShift, doorVol.localBox().maxX(), 1e-4);
            assertEquals(3.0, doorVol.localBox().maxY(), 1e-4);
            assertEquals(-2.75, doorVol.localBox().maxZ(), 1e-4);

            CarriagePickVolume staticVol = vols.stream()
                    .filter(v -> v.subPart() == PickSubPart.DEFAULT)
                    .findFirst().orElseThrow();
            assertEquals(new AABB(1.5, 1.0, -3.0, 2.0, 2.0, -2.5), staticVol.localBox());
        }

        // Explicit intermediate doorProgress (50% -> smoothstep 0.5 -> +0.425 X)
        ModelWorkbenchCellData midCell = WorkbenchModels.toCellData(scene, false);
        BlockStateData midState = new BlockStateData(
                BlockId.hexie("model_workbench"), Map.of("facing", "north"), Optional.of(midCell));
        List<CarriagePickVolume> midVols = CarriagePickVolumes.build(Map.of(wbCell, midState), Map.of(wbCell, 0.5f));
        CarriagePickVolume midDoorVol = midVols.stream()
                .filter(v -> v.subPart() == PickSubPart.DOOR_LEAF)
                .findFirst().orElseThrow();
        assertEquals(2.425, midDoorVol.localBox().minX(), 1e-4);
        assertEquals(3.425, midDoorVol.localBox().maxX(), 1e-4);

        // DOOR workbench with no door collision boxes falls back to [3/16..13/16]^3 DOOR_LEAF
        Node emptyDoor = Node.createGroup("empty_door").withNodeType(NodeType.DOOR);
        ModelWorkbenchCellData emptyDoorCell = WorkbenchModels.toCellData(
                new SceneConfig(List.of(emptyDoor), SceneConfig.CURRENT_VERSION), false);
        BlockStateData emptyState = new BlockStateData(
                BlockId.hexie("model_workbench"), Map.of("facing", "north"), Optional.of(emptyDoorCell));
        List<CarriagePickVolume> fallbackVols = CarriagePickVolumes.build(Map.of(new Cell(0, 0, 0), emptyState));
        assertEquals(1, fallbackVols.size());
        assertEquals(PickSubPart.DOOR_LEAF, fallbackVols.get(0).subPart());
        assertEquals(new AABB(3.0 / 16.0, 3.0 / 16.0, 3.0 / 16.0, 13.0 / 16.0, 13.0 / 16.0, 13.0 / 16.0),
                fallbackVols.get(0).localBox());
    }

    // ==================== 10. CustomSceneEmitter Auto-Fit Workbench Item Bounds & Mesh ====================

    @Test
    void workbenchItemFitTransformAndMeshFitHugeTinyOffCenterAndMultiRootModelsStrictlyInsideUnitSlot() {
        // 1) Huge 20-block model (20 x 4 x 2)
        Node hugeCube = Node.createCube("huge_body").withScale(20f, 4f, 2f);
        SceneConfig hugeScene = new SceneConfig(List.of(hugeCube), SceneConfig.CURRENT_VERSION);
        WorkbenchItemFitTransform hugeFit = CustomSceneEmitter.computeWorkbenchItemFitTransform(hugeScene, h -> null)
                .orElseThrow();
        assertEquals(CustomSceneEmitter.WORKBENCH_ITEM_TARGET_FIT / 20.0f, hugeFit.scale(), EPS);
        assertFittedMeshStrictlyInsideUnitSlot(
                CustomSceneEmitter.buildWorkbenchItemMesh("wb_item_huge", 1L, hugeScene, h -> null, h -> false),
                CustomSceneEmitter.WORKBENCH_ITEM_TARGET_FIT);

        // 2) Tiny 0.1-block model
        Node tinyCube = Node.createCube("tiny_part").withScale(0.1f, 0.1f, 0.1f);
        SceneConfig tinyScene = new SceneConfig(List.of(tinyCube), SceneConfig.CURRENT_VERSION);
        WorkbenchItemFitTransform tinyFit = CustomSceneEmitter.computeWorkbenchItemFitTransform(tinyScene, h -> null)
                .orElseThrow();
        assertEquals(CustomSceneEmitter.WORKBENCH_ITEM_TARGET_FIT / 0.1f, tinyFit.scale(), 1e-4f);
        assertFittedMeshStrictlyInsideUnitSlot(
                CustomSceneEmitter.buildWorkbenchItemMesh("wb_item_tiny", 2L, tinyScene, h -> null, h -> false),
                CustomSceneEmitter.WORKBENCH_ITEM_TARGET_FIT);

        // 3) Far off-center model at (15, -8, 12)
        Node offCenter = Node.createCube("far_away").withPos(15f, -8f, 12f).withScale(2f, 3f, 1f);
        SceneConfig offCenterScene = new SceneConfig(List.of(offCenter), SceneConfig.CURRENT_VERSION);
        assertFittedMeshStrictlyInsideUnitSlot(
                CustomSceneEmitter.buildWorkbenchItemMesh("wb_item_off", 3L, offCenterScene, h -> null, h -> false),
                CustomSceneEmitter.WORKBENCH_ITEM_TARGET_FIT);

        // 4) Rotated + multi-root hierarchy (with imported custom mesh + DOOR root + hidden outlier ignored)
        List<WorkbenchMeshData.Tri> customTris = new ArrayList<>();
        WorkbenchMeshData.addBoxQuads(customTris, 0, -1.5f, 0.0f, -0.5f, 1.5f, 2.5f, 0.5f);
        WorkbenchMeshData customMesh = new WorkbenchMeshData(
                List.of(new WorkbenchMeshData.MaterialGroup("", 0xFF88AAFF, false)), customTris);
        String meshHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

        Node rotatedParent = Node.createGroup("rot_grp")
                .withPos(2f, 0.5f, -1f)
                .withRot(0f, 45f, 0f)
                .withChildren(List.of(Node.createCube("child_cube").withPos(1f, 0f, 0f)));
        Node importedRoot = Node.createImportedModel("custom_mesh", meshHash, "", "obj")
                .withPos(-3f, 1f, 2f);
        Node doorRoot = Node.createGroup("door_grp")
                .withNodeType(NodeType.DOOR)
                .withChildren(List.of(Node.createCube("door_leaf")))
                .withDoorKeyframes(List.of(
                        new Keyframe(0.0f, 0.5f, 0f, 0f, 0f, 0f, 0f),
                        new Keyframe(1.0f, 20.0f, 0f, 0f, 0f, 0f, 0f))); // open pose ignored; closed pose (0%) used
        Node hiddenOutlier = Node.createCube("hidden_giant")
                .withVisible(false)
                .withPos(30f, 30f, 30f)
                .withScale(30f, 30f, 30f);

        SceneConfig multiScene = new SceneConfig(
                List.of(rotatedParent, importedRoot, doorRoot, hiddenOutlier), SceneConfig.CURRENT_VERSION);
        java.util.function.Function<String, WorkbenchMeshData> lookup =
                h -> meshHash.equals(h) ? customMesh : null;

        WorkbenchItemFitTransform multiFit = CustomSceneEmitter.computeWorkbenchItemFitTransform(multiScene, lookup)
                .orElseThrow();
        // Hidden outlier must not inflate bounds
        assertTrue(multiFit.sourceBounds().maxX() < 10.0, "Hidden node must be excluded from scene bounds");
        // apply() must match toMatrix() and map source midpoint to (0.5, 0.5, 0.5)
        Vec srcMid = new Vec(
                (multiFit.sourceBounds().minX() + multiFit.sourceBounds().maxX()) * 0.5,
                (multiFit.sourceBounds().minY() + multiFit.sourceBounds().maxY()) * 0.5,
                (multiFit.sourceBounds().minZ() + multiFit.sourceBounds().maxZ()) * 0.5);
        Vec mappedMid = multiFit.apply(srcMid);
        Vec matMid = multiFit.toMatrix().transformPosition(srcMid);
        assertEquals(0.5, mappedMid.x(), 1e-4);
        assertEquals(0.5, mappedMid.y(), 1e-4);
        assertEquals(0.5, mappedMid.z(), 1e-4);
        assertEquals(mappedMid.x(), matMid.x(), 1e-5);
        assertEquals(mappedMid.y(), matMid.y(), 1e-5);
        assertEquals(mappedMid.z(), matMid.z(), 1e-5);
        assertEquals(multiFit.scale(), multiFit.toRenderPose().scale().x(), 1e-5);

        assertFittedMeshStrictlyInsideUnitSlot(
                CustomSceneEmitter.buildWorkbenchItemMesh("wb_item_multi", 4L, multiScene, lookup, h -> false),
                CustomSceneEmitter.WORKBENCH_ITEM_TARGET_FIT);
    }

    @Test
    void workbenchItemFitHandlesDegenerateZeroSpanHiddenAndMissingMeshFallbacksCleanly() {
        // Degenerate zero-span AABB must not divide by zero or produce NaN/Inf
        AABB zeroSpan = new AABB(3.0, -4.0, 5.0, 3.0, -4.0, 5.0);
        WorkbenchItemFitTransform degFit = CustomSceneEmitter.computeWorkbenchItemFitTransform(zeroSpan);
        assertEquals(1.0f, degFit.scale(), EPS);
        Vec centered = degFit.apply(new Vec(3.0, -4.0, 5.0));
        assertEquals(0.5, centered.x(), 1e-5);
        assertEquals(0.5, centered.y(), 1e-5);
        assertEquals(0.5, centered.z(), 1e-5);

        // Null / empty scene -> empty bounds & empty mesh (triggers default icon fallback)
        assertTrue(CustomSceneEmitter.computeWorkbenchSceneBounds(null, h -> null).isEmpty());
        assertTrue(CustomSceneEmitter.computeWorkbenchSceneBounds(SceneConfig.EMPTY, h -> null).isEmpty());
        assertTrue(CustomSceneEmitter.buildWorkbenchItemMesh("wb_empty", 1L, SceneConfig.EMPTY, h -> null, h -> false).isEmpty());

        // Hidden-only scene -> empty bounds & empty mesh
        SceneConfig hiddenOnly = new SceneConfig(
                List.of(Node.createCube("hidden").withVisible(false)), SceneConfig.CURRENT_VERSION);
        assertTrue(CustomSceneEmitter.computeWorkbenchSceneBounds(hiddenOnly, h -> null).isEmpty());
        assertTrue(CustomSceneEmitter.buildWorkbenchItemMesh("wb_hidden", 2L, hiddenOnly, h -> null, h -> false).isEmpty());

        // Missing/unloaded custom mesh -> empty bounds & empty mesh
        SceneConfig missingMesh = new SceneConfig(
                List.of(Node.createImportedModel("unloaded", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "", "glb")),
                SceneConfig.CURRENT_VERSION);
        assertTrue(CustomSceneEmitter.computeWorkbenchSceneBounds(missingMesh, h -> null).isEmpty());
        assertTrue(CustomSceneEmitter.buildWorkbenchItemMesh("wb_missing", 3L, missingMesh, h -> null, h -> false).isEmpty());
    }

    private static void assertFittedMeshStrictlyInsideUnitSlot(ProceduralMeshSpec spec, float expectedTargetSpan) {
        assertFalse(spec.isEmpty(), "Fitted item mesh must emit triangles");
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (ProceduralMeshSpec.Tri t : spec.triangles()) {
            double[][] verts = {{t.ax(), t.ay(), t.az()}, {t.bx(), t.by(), t.bz()}, {t.cx(), t.cy(), t.cz()}};
            for (double[] v : verts) {
                assertTrue(Double.isFinite(v[0]) && Double.isFinite(v[1]) && Double.isFinite(v[2]));
                assertTrue(v[0] > 0.0 && v[0] < 1.0, "Vertex X outside (0,1): " + v[0]);
                assertTrue(v[1] > 0.0 && v[1] < 1.0, "Vertex Y outside (0,1): " + v[1]);
                assertTrue(v[2] > 0.0 && v[2] < 1.0, "Vertex Z outside (0,1): " + v[2]);
                minX = Math.min(minX, v[0]); maxX = Math.max(maxX, v[0]);
                minY = Math.min(minY, v[1]); maxY = Math.max(maxY, v[1]);
                minZ = Math.min(minZ, v[2]); maxZ = Math.max(maxZ, v[2]);
            }
        }
        double midX = (minX + maxX) * 0.5;
        double midY = (minY + maxY) * 0.5;
        double midZ = (minZ + maxZ) * 0.5;
        assertEquals(0.5, midX, 1e-4);
        assertEquals(0.5, midY, 1e-4);
        assertEquals(0.5, midZ, 1e-4);

        double maxSpan = Math.max(maxX - minX, Math.max(maxY - minY, maxZ - minZ));
        assertEquals(expectedTargetSpan, maxSpan, 1e-4);
    }

    // ==================== 11. Editor State Unsaved Changes & ESC Close Confirm ====================

    @Test
    void editorStateTracksUnsavedChangesAndCloseConfirmModalCancelsActiveDrags() {
        // Null initial scene normalizes to EMPTY with no unsaved changes
        ModelWorkbenchEditorState emptyState = new ModelWorkbenchEditorState(new Cell(0, 64, 0), null);
        assertFalse(emptyState.hasUnsavedChanges());
        assertFalse(emptyState.isCloseConfirmOpen());

        // Clean -> modified -> undo back to clean -> redo back to modified
        ModelWorkbenchEditorState state = createDoorEditor();
        String rootId = state.currentDraft().roots().get(0).id();
        assertFalse(state.hasUnsavedChanges());
        assertFalse(state.isCloseConfirmOpen());

        state.setDoorMotionType(rootId, DoorMotionType.PLUG);
        assertTrue(state.hasUnsavedChanges());
        assertTrue(state.undo());
        assertFalse(state.hasUnsavedChanges());
        assertTrue(state.redo());
        assertTrue(state.hasUnsavedChanges());

        // Undo back to clean before testing active GIZMO drag settlement on openCloseConfirm()
        assertTrue(state.undo());
        assertFalse(state.hasUnsavedChanges());

        state.setToolMode(ToolMode.MOVE);
        state.beginGizmoDrag(100, 100, ModelWorkbenchGizmoEngine.AXIS_X);
        state.applyGizmoDragDelta(0.75f, 10.0, false);
        assertEquals(DragKind.GIZMO, state.dragKind());
        assertEquals(ModelWorkbenchGizmoEngine.AXIS_X, state.activeGizmoAxis());
        assertTrue(state.hasUnsavedChanges());

        state.openCloseConfirm();
        assertTrue(state.isCloseConfirmOpen());
        assertEquals(DragKind.NONE, state.dragKind());
        assertEquals(ModelWorkbenchGizmoEngine.AXIS_NONE, state.activeGizmoAxis());
        assertFalse(state.isDraggedEnough());
        // Partial gizmo drag snapshot was committed to undo stack so undo returns to clean state
        assertTrue(state.undo());
        assertFalse(state.hasUnsavedChanges());

        state.dismissCloseConfirm();
        assertFalse(state.isCloseConfirmOpen());

        // Active SCRUB_FIELD drag cancels cleanly on openCloseConfirm()
        state.beginScrubField(ModelWorkbenchEditorState.FIELD_POS_Y, 0.0f);
        assertEquals(DragKind.SCRUB_FIELD, state.dragKind());
        assertEquals(ModelWorkbenchEditorState.FIELD_POS_Y, state.scrubFieldId());
        state.openCloseConfirm();
        assertTrue(state.isCloseConfirmOpen());
        assertEquals(DragKind.NONE, state.dragKind());
        assertEquals(-1, state.scrubFieldId());
        state.dismissCloseConfirm();

        // Active OUTLINER_DRAG cancels cleanly on openCloseConfirm()
        OutlinerRow firstRow = state.outlinerRows().get(0);
        state.beginOutlinerDrag(firstRow, 700, 120);
        assertEquals(DragKind.OUTLINER_DRAG, state.dragKind());
        assertNotNull(state.draggedOutlinerRow());
        state.openCloseConfirm();
        assertTrue(state.isCloseConfirmOpen());
        assertEquals(DragKind.NONE, state.dragKind());
        assertFalse(state.isOutlinerDragActive());
        assertNull(state.draggedOutlinerRow());
        assertNull(state.outlinerDropTarget());
        state.dismissCloseConfirm();

        // Active ORBIT drag cancels cleanly on openCloseConfirm()
        state.beginOrbitDrag(200, 200);
        assertEquals(DragKind.ORBIT, state.dragKind());
        state.openCloseConfirm();
        assertTrue(state.isCloseConfirmOpen());
        assertEquals(DragKind.NONE, state.dragKind());
        state.dismissCloseConfirm();
        assertFalse(state.isCloseConfirmOpen());
    }

    // ==================== 12. Folding Door Movable 3D Hinge Axis ("门轴") ====================

    @Test
    void foldingDoorWithMovedDoorHingeKeepsClosedMeshStationaryAndRotatesAroundNewHinge() {
        Node door = Node.createGroup("fold_hinge_test")
                .withPos(0.3f, 0.1f, -0.2f)
                .withRot(15f, -35f, 20f)
                .withScale(2.0f, 1.5f, 0.5f)
                .withPivot(0.2f, -0.3f, 0.4f)
                .withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.FOLDING, DoorDirection.POS_Y, DoorDirection.NEG_Z));

        Mat4 beforeLocal = door.localMatrix();
        Node moved = door.withMovedDoorHinge(1.25f, 0.5f, -0.75f);

        float[] h = moved.doorHingeLocalPos();
        assertEquals(1.25f, h[0], 1e-4f);
        assertEquals(0.5f, h[1], 1e-4f);
        assertEquals(-0.75f, h[2], 1e-4f);

        // Closed-door localMatrix() must remain strictly stationary across arbitrary mesh vertices
        Mat4 afterLocal = moved.localMatrix();
        Vec[] samples = {
                new Vec(0, 0, 0), new Vec(1, 0, 0), new Vec(0, 1, 0),
                new Vec(0, 0, 1), new Vec(-0.5, 2.0, 0.7)
        };
        for (Vec s : samples) {
            Vec a = beforeLocal.transformPosition(s);
            Vec b = afterLocal.transformPosition(s);
            assertEquals(a.x(), b.x(), 1e-4, "Closed mesh X shifted for " + s);
            assertEquals(a.y(), b.y(), 1e-4, "Closed mesh Y shifted for " + s);
            assertEquals(a.z(), b.z(), 1e-4, "Closed mesh Z shifted for " + s);
        }

        // Open doorAnimationMatrix(1.0) must keep H' fixed and rotate (+1, 0, 0) around +Y by +90 deg to (0, 0, -1)
        Mat4 openAnim = moved.doorAnimationMatrix(1.0f);
        Vec hingePt = new Vec(1.25, 0.5, -0.75);
        Vec fixedHinge = openAnim.transformPosition(hingePt);
        assertEquals(hingePt.x(), fixedHinge.x(), 1e-4);
        assertEquals(hingePt.y(), fixedHinge.y(), 1e-4);
        assertEquals(hingePt.z(), fixedHinge.z(), 1e-4);

        Vec leafEdge = openAnim.transformPosition(new Vec(2.25, 0.5, -0.75));
        assertEquals(1.25, leafEdge.x(), 1e-4);
        assertEquals(0.5, leafEdge.y(), 1e-4);
        assertEquals(-1.75, leafEdge.z(), 1e-4);
    }

    @Test
    void editorStateFoldingDoorHingeOutlinerSelectionFieldGizmoUndoAndOverlayEmission() {
        ModelWorkbenchEditorState state = createDoorEditor();
        String rootId = state.currentDraft().roots().get(0).id();

        // SLIDING door has no virtual hinge row
        assertTrue(state.outlinerRows().stream().noneMatch(OutlinerRow::isDoorHinge));

        // Collapse root, switch to FOLDING -> auto-uncollapses and exposes virtual "门轴" row
        state.toggleGroupCollapsed(rootId);
        assertTrue(state.isGroupCollapsed(rootId));
        state.setDoorMotionType(rootId, DoorMotionType.FOLDING);
        assertFalse(state.isGroupCollapsed(rootId));

        OutlinerRow hingeRow = state.outlinerRows().stream()
                .filter(OutlinerRow::isDoorHinge)
                .findFirst().orElseThrow();
        assertEquals("hinge:" + rootId, hingeRow.id());
        assertEquals("门轴", hingeRow.label());
        assertEquals(rootId, hingeRow.ownerRootId());

        // Single and double-clicking the virtual hinge row selects hinge without starting inline rename
        assertFalse(state.clickOutlinerRow(hingeRow, 1000L));
        assertTrue(state.isEditingDoorHinge());
        assertEquals(rootId, state.selectedDoorHingeRootId());
        assertFalse(state.clickOutlinerRow(hingeRow, 1100L));
        assertFalse(state.isRenaming());
        assertTrue(state.isEditingDoorHinge());

        // Tool mode forces MOVE gizmo while editing door hinge even if ROTATE is selected
        state.setToolMode(ToolMode.ROTATE);
        assertEquals(ToolMode.MOVE, state.activeGizmoToolMode());

        // Edit hinge position via numeric fields and verify world gizmo origin snaps to hinge
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_X, -0.5f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Y, 0.25f, true);
        state.applyFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z, 0.125f, true);
        assertEquals(-0.5f, state.readFieldValue(ModelWorkbenchEditorState.FIELD_POS_X), 1e-4f);
        assertEquals(0.25f, state.readFieldValue(ModelWorkbenchEditorState.FIELD_POS_Y), 1e-4f);
        assertEquals(0.125f, state.readFieldValue(ModelWorkbenchEditorState.FIELD_POS_Z), 1e-4f);

        Vec gizmoOrigin = state.activeGizmoWorldOrigin();
        assertNotNull(gizmoOrigin);
        assertEquals(0.0, gizmoOrigin.x(), 1e-4);      // anchor 0 + 0.5 + (-0.5)
        assertEquals(64.25, gizmoOrigin.y(), 1e-4);    // anchor 64 + 0.25
        assertEquals(0.625, gizmoOrigin.z(), 1e-4);    // anchor 0 + 0.5 + 0.125

        // Gizmo drag moves hinge along +X (1/16 snap: +0.4 -> +0.375) and supports undo/redo
        state.beginGizmoDrag(100, 100, ModelWorkbenchGizmoEngine.AXIS_X);
        state.applyGizmoDragDelta(0.4f, 10.0, false);
        state.handleMouseReleased(110, 100, 0, null, null, 0, 0, 800, 600, true);
        assertEquals(-0.125f, state.findNode(rootId).doorHingeLocalPos()[0], 1e-4f);
        assertTrue(state.undo());
        assertEquals(-0.5f, state.findNode(rootId).doorHingeLocalPos()[0], 1e-4f);
        assertTrue(state.redo());
        assertEquals(-0.125f, state.findNode(rootId).doorHingeLocalPos()[0], 1e-4f);

        // Ray pick directly onto the 3D hinge rod selects hinge
        state.exitDoorHingeEdit();
        assertFalse(state.isEditingDoorHinge());
        float[] pickBox = ModelWorkbenchGizmoEngine.computeFoldingDoorHingePickBox(
                state.findNode(rootId), 0.5, 64.0, 0.5, null);
        double midX = (pickBox[0] + pickBox[3]) * 0.5;
        double midY = (pickBox[1] + pickBox[4]) * 0.5;
        double midZ = (pickBox[2] + pickBox[5]) * 0.5;
        assertTrue(state.pickObjectByRay(new double[]{midX, midY, midZ + 2.0}, new double[]{0, 0, -1}, true, null));
        assertTrue(state.isEditingDoorHinge());

        // 3D Gizmo overlay emits hinge rod + end-caps + center diamond + 90 deg swing-arc primitives for FOLDING
        // (pass cameraWorldPos = null to isolate hinge overlay primitives from the 3D gizmo)
        state.setShowGrid(false);
        GizmoOverlaySubmission foldHingeOnly = ModelWorkbenchGizmoEngine.buildWorldOverlay(state, null, null);
        assertTrue(foldHingeOnly.primitives().size() >= 20,
                "FOLDING overlay must emit 3D hinge rod + end-caps + diamond + swing-arc primitives, got "
                        + foldHingeOnly.primitives().size());

        // With ToolMode.ROTATE active, editing the hinge still forces MOVE gizmo (fewer primitives than 3x48 ROTATE rings)
        GizmoOverlaySubmission foldWithGizmo = ModelWorkbenchGizmoEngine.buildWorldOverlay(
                state, new Vec(2, 66, 2), null);

        // Switching away from FOLDING auto-exits hinge edit, removes virtual row, and removes hinge overlay primitives
        state.setDoorMotionType(rootId, DoorMotionType.SLIDING);
        assertFalse(state.isEditingDoorHinge());
        assertNull(state.selectedDoorHingeRootId());
        assertTrue(state.outlinerRows().stream().noneMatch(OutlinerRow::isDoorHinge));

        GizmoOverlaySubmission slideHingeOnly = ModelWorkbenchGizmoEngine.buildWorldOverlay(state, null, null);
        assertEquals(0, slideHingeOnly.primitives().size(), "SLIDING door must not emit folding hinge overlay primitives");
        GizmoOverlaySubmission slideRotateGizmo = ModelWorkbenchGizmoEngine.buildWorldOverlay(
                state, new Vec(2, 66, 2), null);
        assertTrue(slideRotateGizmo.primitives().size() > foldWithGizmo.primitives().size(),
                "Hinge editing must force MOVE gizmo instead of ROTATE rings");
    }

    // ==================== 13. Moving Door Collision & Interact Boxes ====================

    @Test
    void movingDoorCollisionAndInteractBoxesTrackPlugSlidingAndFoldingAcrossProgressAndSweepExternalCells() {
        CollisionBox baseBox = new CollisionBox("cb_leaf", "door_leaf", 0f, 0f, 0f, 1f, 2f, 0.25f, true);
        assertSame(baseBox, baseBox.transformedByRootAnim(Mat4.IDENTITY));

        // 1) SLIDING (+X, 0.85): 0%, 50%, 100%, spannedExternalCells, planner, and CollisionProvider
        Node slideDoor = Node.createGroup("slide_door")
                .withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.SLIDING, DoorDirection.POS_X, DoorDirection.NEG_Z))
                .withCollisionBoxes(List.of(baseBox));
        SceneConfig slideScene = new SceneConfig(List.of(slideDoor), SceneConfig.CURRENT_VERSION);

        CollisionBox s0 = slideScene.doorCollisionBoxes(0.0f).get(0);
        CollisionBox s50 = slideScene.doorCollisionBoxes(0.5f).get(0);
        CollisionBox s100 = slideScene.doorCollisionBoxes(1.0f).get(0);
        assertEquals(0.0f, s0.minX(), EPS);
        assertEquals(1.0f, s0.maxX(), EPS);
        assertEquals(0.425f, s50.minX(), 1e-4f);
        assertEquals(1.425f, s50.maxX(), 1e-4f);
        assertEquals(0.85f, s100.minX(), 1e-4f);
        assertEquals(1.85f, s100.maxX(), 1e-4f);
        assertEquals(slideScene.doorCollisionBoxes(0.5f), slideScene.doorInteractBoxes(0.5f));

        // Open doorway cell (1, 0, 0) and (1, 1, 0) must be included in swept external cells & collider plan
        assertTrue(slideScene.spannedExternalCells().contains(new Cell(1, 0, 0)));
        assertTrue(slideScene.spannedExternalCells().contains(new Cell(1, 1, 0)));
        var plan = WorkbenchColliderPlanner.plan(slideScene);
        assertTrue(plan.spawnedColliderOffsets().contains(new Cell(1, 0, 0)));
        assertTrue(plan.spawnedColliderOffsets().contains(new Cell(1, 1, 0)));

        // CollisionProvider: doorway (x=0.2) blocks when closed (0%), clears when open (100%); opened leaf (x=1.5) blocks when open
        Cell anchor = new Cell(10, 64, 20);
        AABB doorwayProbe = new AABB(10.1, 64.2, 20.05, 10.4, 65.2, 20.2);
        AABB openedLeafProbe = new AABB(11.3, 64.2, 20.05, 11.6, 65.2, 20.2);
        assertFalse(slideScene.asCollisionProvider(anchor, 0.0f).collectCollisionBoxes(doorwayProbe).isEmpty());
        assertTrue(slideScene.asCollisionProvider(anchor, 1.0f).collectCollisionBoxes(doorwayProbe).isEmpty());
        assertFalse(slideScene.asCollisionProvider(anchor, 1.0f).collectCollisionBoxes(openedLeafProbe).isEmpty());

        // 2) PLUG (-Z outward 1/16 at 25%, then +X 0.85 at 100%) + Z0 ModelWorkbenchCellData parity
        Node plugDoor = Node.createGroup("plug_door")
                .withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_X, DoorDirection.NEG_Z))
                .withCollisionBoxes(List.of(baseBox));
        SceneConfig plugScene = new SceneConfig(List.of(plugDoor), SceneConfig.CURRENT_VERSION);

        CollisionBox p25 = plugScene.doorCollisionBoxes(0.25f).get(0);
        assertEquals(0.0f, p25.minX(), 1e-4f);
        assertEquals(1.0f, p25.maxX(), 1e-4f);
        assertEquals(-0.0625f, p25.minZ(), 1e-4f);
        assertEquals(0.1875f, p25.maxZ(), 1e-4f);

        CollisionBox p100 = plugScene.doorCollisionBoxes(1.0f).get(0);
        assertEquals(0.85f, p100.minX(), 1e-4f);
        assertEquals(1.85f, p100.maxX(), 1e-4f);
        assertEquals(-0.0625f, p100.minZ(), 1e-4f);
        assertEquals(0.1875f, p100.maxZ(), 1e-4f);

        // Z0 ModelWorkbenchCellData matches SceneConfig across 0% / 25% / 100% / activeCollisionBoxes(true)
        ModelWorkbenchCellData plugCell = WorkbenchModels.toCellData(plugScene, false);
        ModelWorkbenchCellData.CollisionBox z0p25 = plugCell.activeCollisionBoxes(0.25f).get(0);
        assertEquals(p25.minX(), z0p25.minX(), 1e-4f);
        assertEquals(p25.minZ(), z0p25.minZ(), 1e-4f);
        assertEquals(p25.maxZ(), z0p25.maxZ(), 1e-4f);
        ModelWorkbenchCellData.CollisionBox z0p100 = plugCell.activeCollisionBoxes(true).get(0);
        assertEquals(p100.minX(), z0p100.minX(), 1e-4f);
        assertEquals(p100.maxX(), z0p100.maxX(), 1e-4f);
        assertEquals(p100.minZ(), z0p100.minZ(), 1e-4f);

        // 3) FOLDING (+Y, +90 deg around hinge at anchor-space (0, 0, 0) = local (-0.5, 0, -0.5))
        Node foldDoor = Node.createGroup("fold_door")
                .withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.FOLDING, DoorDirection.POS_Y, DoorDirection.NEG_Z))
                .withMovedDoorHinge(-0.5f, 0.0f, -0.5f)
                .withCollisionBoxes(List.of(baseBox));
        SceneConfig foldScene = new SceneConfig(List.of(foldDoor), SceneConfig.CURRENT_VERSION);

        CollisionBox f100 = foldScene.doorCollisionBoxes(1.0f).get(0);
        // Rotating [0..1, 0..2, 0..0.25] +90 deg around +Y at (0, 0, 0) -> [0..0.25, 0..2, -1..0]
        assertEquals(0.0f, f100.minX(), 1e-4f);
        assertEquals(0.25f, f100.maxX(), 1e-4f);
        assertEquals(-1.0f, f100.minZ(), 1e-4f);
        assertEquals(0.0f, f100.maxZ(), 1e-4f);
        assertTrue(foldScene.spannedExternalCells().contains(new Cell(0, 0, -1)));
        assertTrue(foldScene.spannedExternalCells().contains(new Cell(0, 1, -1)));
    }

    // ==================== 14. Group/Node RenderLayer (Glass / Cutout / Opaque / Auto) ====================

    @Test
    void customSceneEmitterPropagatesGroupRenderLayerAndSupportsChildOverride() {
        String texHash = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc";
        String meshHash = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd";

        // Single-triangle mesh with translucent material (alpha=160) to verify OPAQUE overrides alpha & translucency,
        // and single-triangle opaque mesh (alpha=255) to verify GLASS / CUTOUT routing.
        WorkbenchMeshData.Tri tri = new WorkbenchMeshData.Tri(
                0, 0, 0, 0, 0, 0, 1, 0, 0,
                1, 0, 0, 0, 0, 1, 1, 0,
                0, 1, 0, 0, 0, 1, 0, 1);
        WorkbenchMeshData texturedOpaqueMesh = new WorkbenchMeshData(
                List.of(new WorkbenchMeshData.MaterialGroup(texHash, 0xFFFFFFFF, false)), List.of(tri));
        WorkbenchMeshData semiTransMesh = new WorkbenchMeshData(
                List.of(new WorkbenchMeshData.MaterialGroup(texHash, 0xA0336699, true)), List.of(tri));
        String semiHash = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee";

        java.util.function.Function<String, WorkbenchMeshData> lookup = h -> {
            if (meshHash.equals(h)) return texturedOpaqueMesh;
            if (semiHash.equals(h)) return semiTransMesh;
            return null;
        };

        // 1) GLASS group inherits to AUTO children (both textured & untextured) and child overrides work
        Node autoTexturedChild = Node.createImportedModel("windshield_tex", meshHash, "", "obj");
        Node autoUntexturedChild = Node.createCube("windshield_cube"); // 12 tris, untextured opaque 0xFFD2D8E0
        Node opaqueOverrideChild = Node.createImportedModel("pillar_opaque", semiHash, "", "obj")
                .withRenderLayer(RenderLayer.OPAQUE);
        Node cutoutOverrideChild = Node.createImportedModel("grille_cutout", meshHash, "", "obj")
                .withRenderLayer(RenderLayer.CUTOUT);

        Node glassGroup = Node.createGroup("cab_glass_group")
                .withRenderLayer(RenderLayer.GLASS)
                .withChildren(List.of(autoTexturedChild, autoUntexturedChild, opaqueOverrideChild, cutoutOverrideChild));
        SceneConfig scene = new SceneConfig(List.of(glassGroup), SceneConfig.CURRENT_VERSION);

        ProceduralMeshSpec compiled = CustomSceneEmitter.buildWorkbenchStaticMesh(
                "wb_rl_test", 1L, scene, true, false, 0, 0, 0, lookup, texHash::equals);

        // Expected counts:
        // - autoTexturedChild (GLASS): 1 tri * 2 (double-sided) = 2 tris, matId = paint:sm_tr_<hash>:translucent, translucent=true
        // - autoUntexturedChild (GLASS): 12 tris * 2 = 24 tris, matId = hexie:window_glass, alpha = DEFAULT_GLASS_ALPHA, translucent=true
        // - opaqueOverrideChild (OPAQUE): 1 tri (single-sided), matId = paint:sm_<hash> (no :cutout), alpha = 255, translucent=false
        // - cutoutOverrideChild (CUTOUT): 1 tri (single-sided), matId = paint:sm_<hash>:cutout, translucent=false
        assertEquals(2 + 24 + 1 + 1, compiled.triangles().size());

        List<ProceduralMeshSpec.Tri> glassTexTris = compiled.triangles().stream()
                .filter(t -> t.materialId().equals(CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX + texHash + ":translucent"))
                .toList();
        assertEquals(2, glassTexTris.size());
        assertTrue(glassTexTris.stream().allMatch(ProceduralMeshSpec.Tri::translucent));
        int expectedDefaultGlassAlpha = Math.round(255 * Node.DEFAULT_GLASS_OPACITY);
        assertEquals(expectedDefaultGlassAlpha, (glassTexTris.get(0).argb() >>> 24) & 0xFF);

        List<ProceduralMeshSpec.Tri> glassUntexTris = compiled.triangles().stream()
                .filter(t -> t.materialId().equals("hexie:window_glass"))
                .toList();
        assertEquals(24, glassUntexTris.size());
        assertTrue(glassUntexTris.stream().allMatch(ProceduralMeshSpec.Tri::translucent));
        assertEquals(expectedDefaultGlassAlpha, (glassUntexTris.get(0).argb() >>> 24) & 0xFF);

        List<ProceduralMeshSpec.Tri> opaqueTris = compiled.triangles().stream()
                .filter(t -> t.materialId().equals(CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX + texHash))
                .toList();
        assertEquals(1, opaqueTris.size());
        assertFalse(opaqueTris.get(0).translucent());
        assertEquals(0xFF, (opaqueTris.get(0).argb() >>> 24) & 0xFF);

        List<ProceduralMeshSpec.Tri> cutoutTris = compiled.triangles().stream()
                .filter(t -> t.materialId().equals(CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX + texHash + ":cutout"))
                .toList();
        assertEquals(1, cutoutTris.size());
        assertFalse(cutoutTris.get(0).translucent());

        // 2) Untextured CUTOUT & OPAQUE & AUTO verification
        Node untexCutout = Node.createCube("cutout_cube").withRenderLayer(RenderLayer.CUTOUT);
        ProceduralMeshSpec cutoutSpec = CustomSceneEmitter.buildWorkbenchStaticMesh(
                "wb_rl_cutout", 2L, new SceneConfig(List.of(untexCutout), 1), true, false, 0, 0, 0, lookup, h -> false);
        assertEquals(12, cutoutSpec.triangles().size());
        assertTrue(cutoutSpec.triangles().stream().allMatch(t -> !t.translucent() && "cutout".equals(t.materialId())));

        Node autoSemi = Node.createImportedModel("auto_semi", semiHash, "", "obj");
        ProceduralMeshSpec autoSpec = CustomSceneEmitter.buildWorkbenchStaticMesh(
                "wb_rl_auto", 3L, new SceneConfig(List.of(autoSemi), 1), true, false, 0, 0, 0, lookup, texHash::equals);
        assertEquals(2, autoSpec.triangles().size()); // AUTO respects semiTransMesh translucent=true (double-sided)
        assertTrue(autoSpec.triangles().stream().allMatch(ProceduralMeshSpec.Tri::translucent));
    }

    @Test
    void editorStateSetNodeRenderLayerUpdatesOutlinerRenderSignatureAndSupportsUndoRedo() {
        Node child = Node.createCube("window_pane");
        Node grp = Node.createGroup("window_group").withChildren(List.of(child));
        SceneConfig initial = new SceneConfig(List.of(grp), SceneConfig.CURRENT_VERSION);
        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(new Cell(0, 64, 0), initial);

        long sigAuto = state.currentDraft().renderSignature();
        assertEquals(RenderLayer.AUTO, state.findNode(grp.id()).renderLayer());
        assertEquals(RenderLayer.AUTO, state.outlinerRows().get(0).renderLayer());

        state.setNodeRenderLayer(grp.id(), RenderLayer.GLASS);
        assertEquals(RenderLayer.GLASS, state.findNode(grp.id()).renderLayer());
        assertEquals(RenderLayer.GLASS, state.outlinerRows().get(0).renderLayer());
        assertEquals(RenderLayer.AUTO, state.outlinerRows().get(1).renderLayer());
        long sigGlass = state.currentDraft().renderSignature();
        assertNotEquals(sigAuto, sigGlass);
        assertTrue(state.hasUnsavedChanges());

        // Switch to CUTOUT, then undo -> GLASS, undo -> AUTO, redo -> GLASS
        state.setNodeRenderLayer(grp.id(), RenderLayer.CUTOUT);
        assertEquals(RenderLayer.CUTOUT, state.findNode(grp.id()).renderLayer());
        assertNotEquals(sigGlass, state.currentDraft().renderSignature());

        assertTrue(state.undo());
        assertEquals(RenderLayer.GLASS, state.findNode(grp.id()).renderLayer());
        assertEquals(sigGlass, state.currentDraft().renderSignature());

        assertTrue(state.undo());
        assertEquals(RenderLayer.AUTO, state.findNode(grp.id()).renderLayer());
        assertEquals(sigAuto, state.currentDraft().renderSignature());
        assertFalse(state.hasUnsavedChanges());

        assertTrue(state.redo());
        assertEquals(RenderLayer.GLASS, state.findNode(grp.id()).renderLayer());
    }

    @Test
    void renderLayerRoundTripsThroughCrhCellPayloadCustomCodecTransformsAndLegacyV3Compat() throws IOException {
        Node childOpaque = Node.createCube("pillar").withRenderLayer(RenderLayer.OPAQUE);
        Node childCutout = Node.createCube("grille").withRenderLayer(RenderLayer.CUTOUT);
        Node childAuto = Node.createCube("pane");
        Node glassDoorRoot = Node.createGroup("glass_door")
                .withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_X, DoorDirection.NEG_Z))
                .withRenderLayer(RenderLayer.GLASS)
                .withChildren(List.of(childOpaque, childCutout, childAuto));
        SceneConfig scene = new SceneConfig(List.of(glassDoorRoot), SceneConfig.CURRENT_VERSION);

        // 1) CellPayloadBinaryCodec v4 + CrhArchiveCodec .crh round-trip
        ModelWorkbenchCellData cellData = WorkbenchModels.toCellData(scene, false);
        assertEquals(4, cellData.version());
        ModelWorkbenchCellData decodedCell = assertInstanceOf(
                ModelWorkbenchCellData.class,
                CellPayloadBinaryCodec.decode(CellPayloadBinaryCodec.encode(cellData)));
        assertEquals(cellData, decodedCell);
        SceneConfig fromCell = WorkbenchModels.fromCellData(decodedCell);
        assertEquals(scene, fromCell);
        assertEquals(RenderLayer.GLASS, fromCell.roots().get(0).renderLayer());
        assertEquals(RenderLayer.OPAQUE, fromCell.roots().get(0).children().get(0).renderLayer());
        assertEquals(RenderLayer.CUTOUT, fromCell.roots().get(0).children().get(1).renderLayer());
        assertEquals(RenderLayer.AUTO, fromCell.roots().get(0).children().get(2).renderLayer());

        BlockStateData wbBlock = new BlockStateData(
                BlockId.hexie("model_workbench"), Map.of("facing", "north"), Optional.of(cellData));
        CrhArchive.CarriageEntry carriage = new CrhArchive.CarriageEntry(
                3, 3, 5, 2.5, 2.5, false, Map.of(new Cell(0, 0, 0), wbBlock), List.of(), List.of(), Map.of());
        CrhArchive archive = new CrhArchive(
                CrhArchive.Kind.CARRIAGE, "render_layer_crh", "tester", 1_700_000_000_000L, "3.1.0",
                List.of(carriage), List.of(), Map.of());
        CrhArchive decodedArchive = CrhArchiveCodec.decode(CrhArchiveCodec.encode(archive));
        ModelWorkbenchCellData archiveCell = assertInstanceOf(
                ModelWorkbenchCellData.class,
                decodedArchive.carriages().get(0).blocks().get(new Cell(0, 0, 0)).payload().orElseThrow());
        assertEquals(scene, WorkbenchModels.fromCellData(archiveCell));

        // 2) Legacy v3 payload (with doorPreset, without v4 renderLayer byte) decodes with RenderLayer.AUTO
        ByteArrayOutputStream v3Bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(v3Bytes)) {
            out.writeByte(CellPayload.TAG_MODEL_WORKBENCH);
            out.writeInt(3); // legacy v3
            out.writeBoolean(false);
            out.writeInt(1); // 1 root
            writeLenUtf(out, "grp_v3");
            writeLenUtf(out, "legacy_v3_door");
            out.writeBoolean(true); out.writeBoolean(true); out.writeBoolean(false);
            out.writeFloat(0f); out.writeFloat(0f); out.writeFloat(0f);
            out.writeFloat(0f); out.writeFloat(0f); out.writeFloat(0f);
            out.writeFloat(1f); out.writeFloat(1f); out.writeFloat(1f);
            out.writeFloat(0f); out.writeFloat(0f); out.writeFloat(0f);
            writeLenUtf(out, ""); writeLenUtf(out, ""); writeLenUtf(out, "");
            out.writeByte(ModelWorkbenchCellData.NodeType.DOOR.ordinal());
            out.writeInt(20);
            out.writeInt(2);
            writeKf(out, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
            writeKf(out, 1f, 0.85f, 0f, 0f, 0f, 0f, 0f);
            out.writeInt(0); // collisionBoxes
            out.writeInt(0); // doorInteractBoxes (v2+)
            out.writeBoolean(true); // hasPreset (v3)
            out.writeByte(ModelWorkbenchCellData.DoorMotionType.SLIDING.ordinal());
            out.writeByte(ModelWorkbenchCellData.DoorDirection.POS_X.ordinal());
            out.writeByte(ModelWorkbenchCellData.DoorDirection.NEG_Z.ordinal());
            out.writeInt(0); // children
            out.writeInt(0); // spawnedColliderOffsets
        }
        ModelWorkbenchCellData decodedV3 = assertInstanceOf(
                ModelWorkbenchCellData.class, CellPayloadBinaryCodec.decode(v3Bytes.toByteArray()));
        assertEquals(ModelWorkbenchCellData.RenderLayer.AUTO, decodedV3.roots().get(0).renderLayer());
        assertEquals(RenderLayer.AUTO, WorkbenchModels.fromCellData(decodedV3).roots().get(0).renderLayer());

        // 3) CustomBinaryCodec round-trips (workbench, WorkbenchApplyMsg, CarriageWorkbenchApplyMsg, writeNode/readNode)
        assertEquals(scene, CustomBinaryCodec.decodeWorkbench(CustomBinaryCodec.encodeWorkbench(scene)));
        WorkbenchApplyMsg decodedApply = CustomBinaryCodec.decodeWorkbenchApply(
                CustomBinaryCodec.encodeWorkbenchApply(new WorkbenchApplyMsg(new Cell(1, 64, 2), scene)));
        assertEquals(scene, decodedApply.config());
        CarriageWorkbenchApplyMsg decodedCar = CustomBinaryCodec.decodeCarriageWorkbenchApply(
                CustomBinaryCodec.encodeCarriageWorkbenchApply(
                        new CarriageWorkbenchApplyMsg(UUID.randomUUID(), new Cell(0, 1, 0), scene)));
        assertEquals(scene, decodedCar.config());

        ByteArrayOutputStream nodeBytes = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(nodeBytes)) {
            CustomBinaryCodec.writeNode(dos, glassDoorRoot, 0);
        }
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(nodeBytes.toByteArray()))) {
            assertEquals(glassDoorRoot, CustomBinaryCodec.readNode(dis, 0));
        }

        // 4) WorkbenchTransform preserves RenderLayer across rotate, mirror, flipVertical, translate (SceneConfig & Z0 CellData)
        assertEquals(RenderLayer.GLASS, WorkbenchTransform.rotate(scene, Rotation90.CW_90).roots().get(0).renderLayer());
        assertEquals(RenderLayer.GLASS, WorkbenchTransform.mirror(scene, MirrorAxis.LEFT_RIGHT).roots().get(0).renderLayer());
        assertEquals(RenderLayer.GLASS, WorkbenchTransform.flipVertical(scene).roots().get(0).renderLayer());
        assertEquals(RenderLayer.GLASS, WorkbenchTransform.translateNodeRoot(glassDoorRoot, 1f, 0f, -1f).renderLayer());

        assertEquals(ModelWorkbenchCellData.RenderLayer.GLASS,
                WorkbenchTransform.rotate(cellData, Rotation90.CW_90).roots().get(0).renderLayer());
        assertEquals(ModelWorkbenchCellData.RenderLayer.GLASS,
                WorkbenchTransform.mirror(cellData, MirrorAxis.FRONT_BACK).roots().get(0).renderLayer());
        assertEquals(ModelWorkbenchCellData.RenderLayer.GLASS,
                cellData.rotateCW(1).roots().get(0).renderLayer());
    }
}
