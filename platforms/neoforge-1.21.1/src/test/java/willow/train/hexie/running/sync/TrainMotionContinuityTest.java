package willow.train.hexie.running.sync;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation;
import willow.train.hexie.consist.sync.ConsistSyncProtocol.RegionMsg;
import willow.train.hexie.running.sync.TrainMotionProtocol.*;
import willow.train.hexie.track.engine.*;

import static org.junit.jupiter.api.Assertions.*;

class TrainMotionContinuityTest {
    private static final UUID TRAIN = new UUID(0, 1), CAR = new UUID(0, 2), BOGEY = new UUID(0, 3);
    private static final RegionKey KEY = new RegionKey(new Id("minecraft", "overworld"), 1L, 0, 0);
    private final ClientTrackMotionSolver solver = new ClientTrackMotionSolver();

    private static Point3 point(double z) { return new Point3(0, 0, z); }

    private void loadTrack() {
        var edge = new EdgeGeometry(1, 1, 2, 1, List.of(point(0), point(2000)), List.of());
        var page = new RegionPage(KEY, 1, List.of(1L), List.of());
        solver.onRegionMsg(new RegionMsg.Snapshot(new RegionSnapshot(page, Map.of(1L, edge)), true));
    }

    private void meta(long revision) {
        var bogey = new BogeyMeta(BOGEY, "test", .45f, false, 0, 0, 0);
        solver.onTrainMeta(new TrainMetaMsg(TRAIN, revision, "minecraft:overworld",
                List.of(new CarriageMeta(CAR, false, 0, List.of(bogey)))));
    }

    private static TrainMotionBatchMsg packet(long tick, double z, float speed, boolean absolute, long revision) {
        return packet(tick, z, speed, absolute, revision, (float) -Math.PI);
    }

    private static TrainMotionBatchMsg packet(long tick, double z, float speed, boolean absolute, long revision, float yaw) {
        var bogey = new FallbackBogeyPose(BOGEY, 0, 0, z, 0, 0, 1, 0, 1, 0, 120);
        var car = new FallbackCarriagePose(CAR, 0, 0, z, yaw, 0, 0, List.of(bogey));
        var entry = new TrainMotionEntry(TRAIN, revision, DerailState.Status.ON_TRACK, true, speed == 0,
                speed, 0, 1, true, z, 1, absolute ? List.of() : List.of(new RouteEdgeRef(1, true)),
                List.of(0f), absolute ? List.of(car) : List.of());
        return new TrainMotionBatchMsg(tick, List.of(entry), List.of());
    }

    private double advance() {
        var car = solver.advanceAndSolve(.05).get(CAR);
        assertNotNull(car);
        assertEquals(car.bodyPose().position().z(), car.bogeys().get(BOGEY).position().z(), 1e-6);
        return car.bodyPose().position().z();
    }

    @Test void highSpeedHandoffsAndBatchedHeartbeats() {
        for (int kmh : new int[]{230, 250, 300, 350}) {
            for (int interval : new int[]{2, 4, 5, 6}) {
                solver.clearSession();
                loadTrack();
                meta(1);
                float speed = (float) (kmh / 3.6);
                double step = speed * .05;
                double prev = 200;
                for (int t = 0; t < 100; t++) {
                    boolean absolute = t >= 20 && t < 80;
                    if (!absolute || t == 20 || (t - 20) % interval == 0) {
                        int first = interval == 6 && absolute && t > 20 ? t - 4 : t;
                        for (int sent = first; sent <= t; sent += 2) {
                            solver.onTrainMotionBatch(packet(sent, 200 + sent * step, speed, absolute, 1));
                        }
                    }
                    double current = advance();
                    assertEquals(step, current - prev, step * .02,
                            kmh + "km/h interval=" + interval + " tick=" + t);
                    prev = current;
                }
            }
        }
    }

    @Test void firstFallbackPacketMayAlreadyBeInThePast() {
        loadTrack();
        meta(1);
        for (int t = 0; t < 24; t++) {
            if (t < 20 && t % 2 == 0) solver.onTrainMotionBatch(packet(t, 200 + t * 3.5, 70, false, 1));
            assertEquals(200 + (t + 1) * 3.5, advance(), 1e-6);
        }
        for (int t = 20; t <= 24; t += 2) solver.onTrainMotionBatch(packet(t, 200 + t * 3.5, 70, true, 1));
        assertEquals(200 + 25 * 3.5, advance(), 1e-6);
    }

    @Test void coldFallbackRetainsIntermediatePackets() {
        meta(1);
        solver.onTrainMotionBatch(packet(0, 200, 70, true, 1));
        assertEquals(200, advance());
        solver.onTrainMotionBatch(packet(2, 207, 70, true, 1));
        solver.onTrainMotionBatch(packet(4, 213, 60, true, 1));
        solver.onTrainMotionBatch(packet(6, 218, 50, true, 1));
        for (double expected : new double[]{203.5, 207, 210, 213, 215.5, 218}) {
            assertEquals(expected, advance(), 1e-6);
        }
    }

    @Test void actualStopCanResumeAfterAnIdleGap() {
        meta(1);
        solver.onTrainMotionBatch(packet(0, 200, 0, true, 1));
        assertEquals(200, advance());
        solver.onTrainMotionBatch(packet(1000, 200.1, 2, true, 1));
        assertEquals(200.1, advance(), 1e-6);
    }

    @Test void missingTrackAndMetadataDoNotRemoveCars() {
        loadTrack();
        meta(1);
        solver.onTrainMotionBatch(packet(0, 200, 70, false, 1));
        assertEquals(203.5, advance(), 1e-6);
        solver.onRegionMsg(new RegionMsg.Leave(KEY));
        meta(2);
        for (int t = 2; t <= 5; t++) assertEquals(200 + 3.5 * t, advance(), 1e-6);
        loadTrack();
        solver.onTrainMotionBatch(packet(5, 217.5, 70, false, 2));
        assertEquals(221, advance(), 1e-6);
        assertFalse(solver.tryApplyTrainMotionBatch(new TrainMotionBatchMsg(4, List.of(), List.of(TRAIN))));
        assertEquals(224.5, advance(), 1e-6);
        assertTrue(solver.tryApplyTrainMotionBatch(new TrainMotionBatchMsg(7, List.of(), List.of(TRAIN))));
        assertTrue(solver.advanceAndSolve(.05).isEmpty());
    }

    @Test void revisionGapDoesNotResurrectRemovedMembers() {
        for (boolean absolute : new boolean[]{false, true}) {
            solver.clearSession();
            loadTrack();
            meta(1);
            solver.onTrainMotionBatch(packet(0, 200, 70, absolute, 1));
            advance();
            solver.onTrainMeta(new TrainMetaMsg(TRAIN, 2, "minecraft:overworld", List.of()));
            meta(1);
            for (int t = 0; t < 10; t++) assertTrue(solver.advanceAndSolve(.05).isEmpty());
        }
    }

    @Test void shortPacketDelayCanArriveOneUpdateAtATime() {
        loadTrack();
        meta(1);
        for (int t = 0; t < 24; t++) {
            if (t < 20 && t % 2 == 0) solver.onTrainMotionBatch(packet(t, 200 + t * 3.5, 70, false, 1));
            advance();
        }
        for (int t = 24; t < 50; t++) {
            if (t % 2 == 0) solver.onTrainMotionBatch(packet(t - 4, 200 + (t - 4) * 3.5, 70, true, 1));
            assertEquals(200 + (t + 1) * 3.5, advance(), 1e-6);
        }
    }

    @Test void noPredictionPastStopOrLostTrackBinding() {
        for (var status : DerailState.Status.values()) {
            for (boolean stop : new boolean[]{false, true}) {
                solver.clearSession();
                loadTrack();
                meta(1);
                solver.onTrainMotionBatch(packet(0, 200, 70, false, 1));
                advance();
                advance();
                solver.onTrainMotionBatch(packet(2, 207, 70, true, 1));
                assertEquals(210.5, advance());
                assertEquals(214, advance());
                var absolute = packet(4, 214, 70, true, 1).updatedTrains().get(0);
                var entry = new TrainMotionEntry(TRAIN, 1, status, stop && status == DerailState.Status.ON_TRACK,
                        stop, stop ? 0 : 70, 0, 0, true, 0, 1, List.of(), List.of(), absolute.fallbackPoses());
                solver.onTrainMotionBatch(new TrainMotionBatchMsg(4, List.of(entry), List.of()));
                for (int t = 0; t < 10; t++) assertEquals(214, advance());
            }
        }
    }

    @Test void deletedTrackIsNeverUsedForPrediction() {
        loadTrack();
        meta(1);
        solver.onTrainMotionBatch(packet(0, 200, 70, false, 1));
        double last = advance();
        solver.onRegionMsg(new RegionMsg.Delta(new RegionPatch(KEY, 1, 2, Map.of(), Set.of(1L), Optional.empty())));
        assertEquals(last, advance());
    }

    @Test void yawWrapUsesTheShortArc() {
        meta(1);
        solver.onTrainMotionBatch(packet(0, 200, 70, true, 1, (float) Math.toRadians(179)));
        advance();
        solver.onTrainMotionBatch(packet(2, 207, 70, true, 1, (float) Math.toRadians(-179)));
        var halfway = solver.advanceAndSolve(.05).get(CAR).bodyPose();
        assertEquals(Math.PI, Math.abs(halfway.yaw()), 1e-6);
        assertEquals(203.5, halfway.position().z(), 1e-6);
    }

    @Test void genuineReversalDoesNotSpinThroughTheIntermediateTick() {
        meta(1);
        solver.onTrainMotionBatch(packet(0, 200, 70, true, 1));
        advance();
        solver.onTrainMotionBatch(packet(2, 207, 70, true, 1, 0));
        assertEquals(-Math.PI, solver.advanceAndSolve(.05).get(CAR).bodyPose().yaw(), 1e-6);
        assertEquals(0, solver.advanceAndSolve(.05).get(CAR).bodyPose().yaw(), 1e-6);
    }

    @Test void finiteCoastingAndRealRelocations() {
        meta(1);
        solver.onTrainMotionBatch(packet(0, 200, 70, true, 1));
        advance();
        solver.onTrainMotionBatch(packet(2, 600, 70, true, 1));
        assertEquals(200, advance());
        assertEquals(600, advance());
        assertTrue(CarriagePoseInterpolation.discontinuous(400 * 400, 70, 2));
        assertFalse(CarriagePoseInterpolation.discontinuous(21 * 21, 70, 6));
        solver.clearSession();
        loadTrack();
        meta(1);
        solver.onTrainMotionBatch(packet(0, 200, 70, false, 1));
        advance();
        solver.onRegionMsg(new RegionMsg.Leave(KEY));
        for (int i = 0; i < CarriagePoseInterpolation.BUFFER_TICKS; i++) advance();
        assertEquals(advance(), advance());
    }
}
