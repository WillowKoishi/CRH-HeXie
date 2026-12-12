package willow.train.hexie.running.sync;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.consist.hunting.ClientHuntingController;
import willow.train.hexie.consist.hunting.ClientHuntingController.BogeyInput;
import willow.train.hexie.consist.hunting.ClientHuntingController.CarriageInput;
import willow.train.hexie.consist.hunting.VehicleHuntingMotion.BodyPose;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation;
import willow.train.hexie.consist.sync.SyncClientCache;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

import static org.junit.jupiter.api.Assertions.*;

class TrainPlaybackTest {
    private static final UUID TRAIN = new UUID(0, 1), CAR = new UUID(0, 2);
    private static final double STEP = 250.0 / 72;
    private static final ConsistVisualOrchestrator.Motion MOTION =
            new ConsistVisualOrchestrator.Motion(STEP * 20, Map.of());

    private static Point3 p(double z) { return new Point3(0, 0, z); }

    private static void direct(CarriagePoseInterpolation<Void> car, int tick) {
        car.setDirectWindow(
                new CarriagePoseInterpolation.Sample<>(tick - 1, p((tick - 1) * STEP), p(STEP), Quat.IDENTITY, null),
                new CarriagePoseInterpolation.Sample<>(tick, p(tick * STEP), p(STEP), Quat.IDENTITY, null));
    }

    @Test void peerSnapDoesNotResetDirectWindowInEitherOrder() {
        for (boolean snapFirst : new boolean[]{false, true}) {
            var a = new CarriagePoseInterpolation<Void>();
            var b = new CarriagePoseInterpolation<Void>();
            var clock = new CarriagePoseInterpolation.Timeline();
            a.attach(clock);
            b.attach(clock);
            direct(a, 49);
            direct(b, 49);
            clock.tick(49);
            if (snapFirst) b.snap(p(210), p(0), Quat.IDENTITY, 50, null);
            direct(a, 50);
            if (!snapFirst) b.snap(p(210), p(0), Quat.IDENTITY, 50, null);
            clock.tick(50);
            assertFalse(a.accept(p(0), p(0), 48));
            assertEquals(49 * STEP, a.position(0).z(), 1e-6);
            assertEquals(49.5 * STEP, a.position(.5f).z(), 1e-6);
            assertEquals(50 * STEP, a.position(1).z(), 1e-6);
            assertEquals(210, b.position(0).z());
        }
    }

    @Test void peerSnapDoesNotRewindBufferedClock() {
        var a = new CarriagePoseInterpolation<Void>();
        var b = new CarriagePoseInterpolation<Void>();
        var clock = new CarriagePoseInterpolation.Timeline();
        a.attach(clock);
        b.attach(clock);
        double previous = 0;
        for (int t = 0; t <= 36; t++) {
            if (t % 2 == 0) {
                a.accept(p(t * STEP), p(STEP), t);
                if (t == 30) b.snap(p(t * STEP + 30), p(0), Quat.IDENTITY, t, null);
                else b.accept(p(t * STEP + 30), p(STEP), t);
            }
            clock.tick(t);
            clock.tick(t);
            if (t >= 20) {
                assertEquals(previous, a.position(0).z(), 1e-6);
                assertEquals(STEP, a.position(1).z() - previous, 1e-6);
            }
            previous = a.position(1).z();
        }
    }

    @Test void unknownInitialVelocityDoesNotImplyAStop() {
        var a = new CarriagePoseInterpolation<Void>();
        a.snap(p(0), p(0), Quat.IDENTITY, 0, null);
        a.accept(p(8 * STEP), p(STEP), 8);
        a.tick(8);
        assertEquals(0, a.span(1).fromTick());
        assertEquals(8, a.span(1).toTick());
    }

    @Test void cameraUsesTheSameEndpointsAsTheRenderedBody() {
        var orch = new ConsistVisualOrchestrator(new SyncClientCache<>(), null, null, null, null, null, null);
        orch.acceptPose(TRAIN, CAR, 0, p(0), p(0), Quat.IDENTITY, MOTION, true);
        orch.acceptPose(TRAIN, CAR, 8, p(8 * STEP), p(STEP), Quat.IDENTITY, MOTION, false);
        orch.tick(8);
        double start = orch.renderedPose(CAR, 0).orElseThrow().translation().z();
        double end = orch.renderedPose(CAR, 1).orElseThrow().translation().z();
        assertTrue(end > start);
        assertEquals((start + end) / 2, orch.renderedPose(CAR, .5f).orElseThrow().translation().z(), 1e-6);
    }

    @Test void removingOldTrainDoesNotRemoveTransferredCar() {
        var orch = new ConsistVisualOrchestrator(new SyncClientCache<>(), null, null, null, null, null, null);
        var next = new UUID(1, 1);
        orch.setComposition(new TrainComposition(TRAIN, List.of(CAR), List.of(false), List.of(1L)));
        orch.acceptDirectPose(TRAIN, CAR, 0, p(0), p(STEP), Quat.IDENTITY, MOTION,
                1, p(STEP), p(STEP), Quat.IDENTITY, MOTION);
        orch.setComposition(new TrainComposition(TRAIN, List.of(), List.of(), List.of()));
        orch.setComposition(new TrainComposition(next, List.of(CAR), List.of(false), List.of(1L)));
        orch.removeConsist(TRAIN);
        assertEquals(STEP / 2, orch.renderedPose(CAR, .5f).orElseThrow().translation().z(), 1e-6);
        orch.removeConsist(next);
        assertTrue(orch.renderedPose(CAR, 1).isEmpty());
    }

    private static CarriageInput huntingCar(int id, int tick) {
        double z = tick * STEP;
        return new CarriageInput(new UUID(0, id + 200), new UUID(0, id), false, false, false, STEP * 20,
                new BodyPose(new Vector(0, 0, z), 0, 0, 0), List.of(
                new BogeyInput(new UUID(id, 0), "test", p(z - 8), p(-1), p(-8), false),
                new BogeyInput(new UUID(id, 1), "test", p(z + 8), p(-1), p(8), false)));
    }

    @Test void distanceCullingPreservesHuntingUntilActualRemoval() {
        var controller = new ClientHuntingController(null);
        for (int t = 0; t <= 62; t++) {
            var a = huntingCar(2, t);
            var b = huntingCar(3, t);
            controller.tick(.05, true, 1, 160.0 / 3.6, List.of(), t == 60
                    ? Map.of(b.carriageId(), b) : Map.of(CAR, a, b.carriageId(), b));
            if (t == 61) {
                assertTrue(controller.frame(CAR).strength() > .95);
                controller.removeCarriage(CAR);
                assertTrue(controller.frame(CAR).isZero());
            }
        }
        assertTrue(controller.frame(CAR).strength() < .5);
    }
}
