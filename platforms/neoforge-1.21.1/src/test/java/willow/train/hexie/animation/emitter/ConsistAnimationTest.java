package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.bogey.QjRunningGearKinematics;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator.BogeySample;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator.Motion;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.hunting.HuntingFrame;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.SyncClientCache;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.scene.PoseBatch;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.render.scene.SceneTxnQueue;

import static org.junit.jupiter.api.Assertions.*;

class ConsistAnimationTest {
    private static final UUID TRAIN = new UUID(44, 0), CAR = new UUID(44, 1), NEIGHBOR = new UUID(44, 2);
    private static final UUID BOGEY = new UUID(44, 3);
    private static final Point3 ORIGIN = new Point3(0, 0, 0);
    private static final String SOURCE = ConsistVisualOrchestrator.SOURCE_CONSIST_PREFIX + TRAIN;
    private static final String MOTOR = "crh1a_motor";
    private final SyncClientCache<Object> cache = new SyncClientCache<>();
    private final ConsistVisualOrchestrator orch;
    private int tick;

    ConsistAnimationTest() {
        var v = new PartTriangleSource.TriangleVertex(new Vec(.5, 1, -.54), new Vec(0, 0, -1));
        orch = new ConsistVisualOrchestrator(cache, null, null, null, null, null,
                (model, material) -> List.of(v, v, v));
        orch.setComposition(new TrainComposition(TRAIN, List.of(CAR), List.of(false), List.of(1L)));
    }

    @AfterEach void cleanup() {
        orch.clear();
        EndFaceDeformEmitter.clearDeformCache();
    }

    private static Motion motion(String model, double angle, HuntingFrame hunting) {
        return new Motion(10, Map.of(BOGEY, new BogeySample(model, false,
                RenderPose.IDENTITY, RenderPose.IDENTITY, angle)), hunting);
    }

    private static HuntingFrame sway(double x, double z) {
        return new HuntingFrame(new HuntingFrame.Pose(new Point3(x, 0, z), 0, 0, 0), List.of(), 40, 1);
    }

    private void sample(UUID id, Point3 position, Motion from, Motion to) {
        orch.acceptDirectPose(TRAIN, id, tick, position, ORIGIN, Quat.IDENTITY, from,
                tick + 1, position, ORIGIN, Quat.IDENTITY, to);
    }

    private RenderSubmission emit(Motion prev, Motion curr, double distance) {
        if (cache.body(CAR).isEmpty()) cache.seedPersistentBody(CAR, new CarriageBody<>(1, Map.of(), Optional.empty()));
        sample(CAR, ORIGIN, prev, curr);
        orch.markTrainDirty(TRAIN);
        List<RenderSubmission> output = new ArrayList<>();
        orch.emitDirtyTrainSnapshots(++tick, new Vec(distance, 0, 0), output::add);
        assertEquals(1, output.size());
        return output.get(0);
    }

    private PoseBatch sampleBatch(float pt) {
        orch.emitFastWheelOverrides(100 + tick, pt);
        PoseBatch batch = SceneTxnQueue.poseBatchFor(SOURCE);
        assertNotNull(batch);
        return batch;
    }

    private static List<ActionGroupFrame> bogeyGroups(RenderSubmission sub) {
        return sub.groups().stream().filter(g -> g.kind() == ActionGroupFrame.GroupKind.BOGEY).toList();
    }

    private static List<ModelPartRef> expected(String id, double angle, double offset) {
        return BogeyRenderEmitter.emitParts(id, angle, false, Mat4.translation(offset, 0, 0),
                true, .5, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
    }

    @Test void suspensionFollowsBodyEvenBeyondFormerLodAndDuringFastSpin() {
        Motion start = motion(MOTOR, 0, HuntingFrame.ZERO);
        Motion end = motion(MOTOR, 66.25, sway(.04, 0));
        var groups = bogeyGroups(emit(start, end, 150));
        var reference = expected(MOTOR, 66.25, .04);
        assertEquals(-.04, groups.get(0).currentPose().translation().x(), 1e-10);
        int changed = 0;
        for (int i = 1; i < groups.size(); i++) {
            assertEquals(reference.get(i).localPose(), groups.get(i).currentPose());
            if (groups.get(i).previousMotionPose().isPresent()) changed++;
        }
        assertEquals(14, changed);
        assertEquals(2, sampleBatch(.5f).count());
        var stopped = bogeyGroups(emit(end, end, 2));
        assertNull(SceneTxnQueue.poseBatchFor(SOURCE));
        for (int i = 0; i < groups.size(); i++) {
            assertEquals(groups.get(i).currentPose(), stopped.get(i).currentPose());
            assertEquals(groups.get(i).structureRevision(), stopped.get(i).structureRevision());
        }
    }

    private static Motion wave(double phase) {
        return motion(MOTOR, 0, new HuntingFrame(HuntingFrame.Pose.ZERO,
                List.of(new HuntingFrame.Bogey(0, 0, .007, 0, phase, 3.4 * 2 * Math.PI)), 40, 1));
    }

    @Test void analyticPeakDrivesBothFrameAndLinks() {
        double step = 3.4 * Math.PI / 20;
        var groups = bogeyGroups(emit(wave(Math.PI / 2 - step), wave(Math.PI / 2 + step), 160));
        for (float pt : new float[]{0, .25f, .5f, .75f, 1}) {
            var batch = sampleBatch(pt);
            assertEquals(groups.size(), batch.count());
            double x = .007 * Math.cos((2 * pt - 1) * step);
            assertEquals(x, batch.currTrans()[0], 1e-10);
            var reference = expected(MOTOR, 0, -x);
            for (int i = 1; i < batch.count(); i++) {
                assertEquals(groups.get(i).groupId(), batch.nodeIds()[i]);
                assertEquals(groups.get(0).groupId(), batch.parentIds()[i]);
                assertEquals(reference.get(i).localPose().translation().x(), batch.currTrans()[3 * i], 1e-10);
            }
        }
    }

    @Test void bothSteamGearsMatchContinuousKinematics() {
        for (String model : List.of("qj", "qj_backward")) {
            for (double angle : new double[]{12, -65, 393}) {
                var groups = bogeyGroups(emit(motion(model, 0, HuntingFrame.ZERO),
                        motion(model, angle, HuntingFrame.ZERO), 140));
                var batch = sampleBatch(.5f);
                var reference = expected(model, angle / 2, 0);
                assertEquals(31, batch.count());
                for (int i = 0; i < batch.count(); i++) {
                    assertEquals(groups.get(i).groupId(), batch.nodeIds()[i]);
                    assertEquals(groups.get(i).parentGroupId(), batch.parentIds()[i]);
                    RenderPose pose = reference.get(i).localPose();
                    assertEquals(pose.translation().x(), batch.currTrans()[3 * i], 1e-8);
                    assertEquals(pose.translation().y(), batch.currTrans()[3 * i + 1], 1e-8);
                    assertEquals(pose.translation().z(), batch.currTrans()[3 * i + 2], 1e-8);
                    assertEquals(pose.rotation().x(), batch.currRotScale()[7 * i], 1e-6);
                    assertEquals(pose.rotation().w(), batch.currRotScale()[7 * i + 3], 1e-6);
                }
            }
        }
    }

    @Test void customArticulationUsesInterpolatedSupportAndWheelPhase() {
        String id = "test_articulated";
        BogeyRenderEmitter.registerCustomAnimator(id, (out, angle, reversed, mount, inConsist, speed, max, east) ->
                out.add(new ModelPartRef("test:rod", "cutout",
                        RenderPose.translated(Math.sin(Math.toRadians(angle)), speed, 0),
                        willow.train.hexie.render.InstanceParams.DEFAULT)));
        Motion a = new Motion(0, Map.of(BOGEY, new BogeySample(id, false,
                RenderPose.IDENTITY, RenderPose.IDENTITY, 0)));
        Motion b = new Motion(20, Map.of(BOGEY, new BogeySample(id, false,
                RenderPose.translated(0, 0, .5), RenderPose.IDENTITY, 180)));
        var groups = bogeyGroups(emit(a, b, 0));
        var batch = sampleBatch(.5f);
        assertEquals(1, batch.count());
        assertEquals(groups.get(0).groupId(), batch.nodeIds()[0]);
        assertEquals(1, batch.currTrans()[0], 1e-9);
        assertEquals(.5, batch.currTrans()[1], 1e-9);
        assertEquals(.25, batch.currTrans()[2], 1e-9);
    }

    @Test void registeredPivotsArriveWithBodyWithoutRescanningEachTick() {
        var registry = new CouplerRegistry();
        registry.registerStandardCoupler(BlockId.hexie(EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH),
                "hexie:test", true, 0, -.45, ORIGIN, new Point3(0, .125, -1.1), .5, false);
        assertTrue(orch.huntingCouplers(CAR, registry).isEmpty());
        endFace(CAR, "north");
        var endpoints = orch.huntingCouplers(CAR, registry);
        assertSame(endpoints, orch.huntingCouplers(CAR, registry));
        var pivot = endpoints.getFirst().localPivot();
        assertEquals(.05, pivot.z(), 1e-9);
        assertEquals(.625, pivot.y(), 1e-9);
    }

    private void endFace(UUID car, String facing) {
        var state = new BlockStateData(BlockId.hexie(EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH),
                Map.of("facing", facing), Optional.empty());
        assertTrue(cache.seedPersistentBody(car, new CarriageBody<>(2, Map.of(new Cell(0, 0, 0), state), Optional.empty())));
    }

    @Test void delayedNeighborConnectsAndSmallRelativeMotionDeformsBothEnds() {
        orch.setComposition(new TrainComposition(TRAIN, List.of(CAR, NEIGHBOR),
                List.of(false, false), List.of(2L, 2L)));
        endFace(CAR, "north");
        Motion rest = new Motion(0, Map.of());
        var alone = emit(rest, rest, 0);
        assertEquals(4, alone.deformedMeshes().size());
        endFace(NEIGHBOR, "south");
        Point3 rear = new Point3(0, 0, -2);
        sample(NEIGHBOR, rear, rest, rest);
        var together = emit(rest, rest, 0);
        assertEquals(17, together.deformedMeshes().size());
        Motion moving = new Motion(0, Map.of(), sway(.003, .002));
        sample(NEIGHBOR, rear, rest, moving);
        var swaying = emit(rest, rest, 0);
        assertEquals(together.deformedMeshes().size(), swaying.deformedMeshes().size());
        for (int i = 0; i < together.deformedMeshes().size(); i++) {
            var before = together.deformedMeshes().get(i);
            var after = swaying.deformedMeshes().get(i);
            assertEquals(before.groupId(), after.groupId());
            assertNotEquals(before.poseRevision(), after.poseRevision());
            assertNotEquals(before.vertices(), after.vertices());
        }
    }
}
