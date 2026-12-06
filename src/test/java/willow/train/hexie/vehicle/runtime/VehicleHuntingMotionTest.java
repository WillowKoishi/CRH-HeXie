package willow.train.hexie.vehicle.runtime;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import willow.train.hexie.bridge.railway.TrackPathView;
import willow.train.hexie.bridge.railway.TrackGeometryView;
import willow.train.hexie.bridge.vehicle.CouplingBridge;
import willow.train.hexie.core.api.bogey.BogeyGeometry;
import willow.train.hexie.core.api.bogey.BogeyParameters;
import willow.train.hexie.core.api.vehicle.HuntingFrame;
import willow.train.hexie.core.api.vehicle.Point3;

class VehicleHuntingMotionTest {
    @Test void forceBalanceIncludesTrailersAndExternalPowerButIgnoresThrottle() {
        var runtime = train(1, true);
        runtime.tickHunting(.05, true, 1, 160 / 3.6, Set.of());
        assertEquals(30, runtime.huntingFrame(id("car0")).referenceSpeedMps(), 1e-8);
        runtime.poweredCarriages(Set.of(id("car0")), 1.5);
        runtime.tickHunting(.05, true, 1, 160 / 3.6, Set.of());
        assertTrue(runtime.huntingFrame(id("car0")).referenceSpeedMps() > 30);
        var trailer = definition(1, false);
        runtime.addCarriage(trailer, 26, 0);
        runtime.couple(id("front0"), id("rear1"));
        runtime.tickHunting(.05, true, 1, 160 / 3.6, Set.of());
        assertTrue(runtime.huntingFrame(id("car0")).referenceSpeedMps() < 30);
        assertEquals(runtime.huntingFrame(id("car0")).referenceSpeedMps(), runtime.huntingFrame(id("car1")).referenceSpeedMps());
    }

    @Test void startsClearlyAtHalfSpeedAndGrowsToFullSpeedWithoutMovingPhysics() {
        assertEquals(0, VehicleHuntingMotion.envelope(.4));
        assertEquals(.25, VehicleHuntingMotion.envelope(.5));
        assertEquals(.6, VehicleHuntingMotion.envelope(.75));
        assertEquals(1, VehicleHuntingMotion.envelope(1.5));
        var slow = train(1, true); var half = train(1, true); var full = train(1, true);
        var authoritative = full.placement();
        double quiet = rms(slow, 9, 500), medium = rms(half, 15, 500), large = rms(full, 30, 500);
        assertTrue(quiet > .0001 && quiet < .01, "Below the hunting threshold only a small running wander remains");
        assertTrue(medium > .01, "Half speed must already be visibly moving");
        assertTrue(large > medium * 2, "Full speed must have a substantially larger sway");
        assertSame(authoritative, full.placement(), "Animation must never replace the rail/collision solution");
        assertNotEquals(full.placement(), full.presentationPlacement());
    }

    @Test void couplingInfluencesBothCarsAndDoesNotDependOnEntityInsertionOrder() {
        var linked = train(2, true); var independent = train(2, false);
        var reverse = new VehicleRuntime();
        reverse.addCarriage(definition(1, true), 26, 0); reverse.addCarriage(definition(0, true), 0, 0);
        reverse.couple(id("front0"), id("rear1"));
        double firstDifference = 0, secondDifference = 0;
        for (int i = 0; i < 400; i++) {
            step(linked, 30); step(independent, 30); step(reverse, 30);
            for (int c = 0; c < 2; c++) {
                var actual = linked.huntingFrame(id("car" + c)).body();
                var other = independent.huntingFrame(id("car" + c)).body();
                var reordered = reverse.huntingFrame(id("car" + c)).body();
                assertEquals(actual.offset().x(), reordered.offset().x(), 1e-10);
                assertEquals(actual.yaw(), reordered.yaw(), 1e-10);
                if (c == 0) firstDifference += Math.abs(actual.offset().x() - other.offset().x());
                else secondDifference += Math.abs(actual.offset().x() - other.offset().x());
            }
        }
        assertTrue(firstDifference > .01); assertTrue(secondDifference > .01);
    }

    @Test void longConsistsRespectJointTravelAndSettleAfterStoppingAndReversing() {
        var runtime = train(16, true);
        for (int i = 0; i < 700; i++) {
            step(runtime, i < 350 ? 30 : -30);
            var shown = runtime.presentationPlacement();
            for (var link : runtime.connections) {
                var a = shown.endpoints().get(link.first()); var b = shown.endpoints().get(link.second());
                var delta = a.complete().subtract(b.complete());
                assertTrue(Math.sqrt(delta.dot(delta)) <= 1.000011);
            }
            for (var car : runtime.definitions()) {
                var body = runtime.huntingFrame(car.id()).body();
                assertTrue(Double.isFinite(body.offset().x()));
                assertTrue(Math.abs(body.yaw()) <= VehicleHuntingMotion.MAX_YAW + 1e-10);
                assertTrue(Math.abs(body.roll()) <= VehicleHuntingMotion.MAX_ROLL + 1e-10);
            }
        }
        for (int i = 0; i < 400; i++) step(runtime, 0);
        for (var car : runtime.definitions()) assertEquals(HuntingFrame.Pose.ZERO, runtime.huntingFrame(car.id()).body());
    }

    @Test void routeCopiesPreserveOscillationAndResetDistanceAnchors() {
        var runtime = train(2, true);
        for (int i = 0; i < 200; i++) step(runtime, 30);
        var before = runtime.hunting.snapshot();
        var copy = runtime.subset(Set.of(id("car0"), id("car1")));
        assertEquals(before, copy.hunting.snapshot());
        for (var car : runtime.definitions()) assertEquals(runtime.huntingFrame(car.id()), copy.huntingFrame(car.id()),
                "A live route copy must not publish a neutral intermediate frame");
        step(runtime, 30); step(copy, 30);
        for (var car : runtime.definitions()) assertEquals(runtime.huntingFrame(car.id()), copy.huntingFrame(car.id()));
    }

    @Test void curvesAndCantUseEachCarriagesLocalFrameAndRespectCouplerTravel() {
        double radius = 300, cant = .06;
        TrackPathView curve = distance -> {
            double angle = distance / radius;
            return new TrackGeometryView.Sample(new TrackGeometryView.Vector(radius * (1 - Math.cos(angle)), 0, radius * Math.sin(angle)),
                    new TrackGeometryView.Vector(Math.sin(angle), 0, Math.cos(angle)),
                    new TrackGeometryView.Vector(Math.cos(angle) * Math.sin(cant), Math.cos(cant), -Math.sin(angle) * Math.sin(cant)), cant);
        };
        var runtime = new VehicleRuntime(curve);
        for (int i = 0; i < 8; i++) runtime.addCarriage(definition(i, true), i * 26, 0);
        for (int i = 0; i < 7; i++) runtime.couple(id("front" + i), id("rear" + (i + 1)));
        var physical = runtime.placement();
        for (int i = 0; i < 250; i++) {
            step(runtime, 30);
            for (var link : runtime.connections) {
                var shown = runtime.presentationPlacement().endpoints();
                var delta = shown.get(link.first()).complete().subtract(shown.get(link.second()).complete());
                assertTrue(delta.dot(delta) <= 1.000022);
            }
        }
        assertSame(physical, runtime.placement());
    }

    @Test void reanchoringRouteDistanceKeepsTheNextPhaseContinuous() {
        var runtime = train(2, true);
        for (int i = 0; i < 200; i++) step(runtime, 30);
        var straight = TrackPathView.straight();
        var rebound = runtime.rebind(distance -> straight.sample(distance - 1000), 1000);
        step(runtime, 30); step(rebound, 30);
        for (var car : runtime.definitions()) {
            var expected = runtime.huntingFrame(car.id()); var actual = rebound.huntingFrame(car.id());
            assertEquals(expected.body().offset().x(), actual.body().offset().x(), 1e-12);
            assertEquals(expected.bogey(0).phase(), actual.bogey(0).phase(), 1e-12);
        }
    }

    @Test void mergingLiveRouteDomainsPreservesBothCarriagesPresentation() {
        var first = train(1, true);
        var second = new VehicleRuntime(); second.addCarriage(definition(1, true), 26, 0);
        for (int i = 0; i < 150; i++) { step(first, 30); step(second, 30); }
        var merged = VehicleRuntime.merge(TrackPathView.straight(), first.checkpoint(), 0, second.checkpoint(), 0, false);
        assertEquals(first.huntingFrame(id("car0")), merged.huntingFrame(id("car0")));
        assertEquals(second.huntingFrame(id("car1")), merged.huntingFrame(id("car1")));
    }

    @Test void tightJointsPreserveCommonSwayInsteadOfFreezingTheWholeTrain() {
        var runtime = new VehicleRuntime();
        for (int i = 0; i < 2; i++) {
            var old = definition(i, true);
            var hooks = old.couplings().stream().map(e -> new CouplingEndpoint(e.id(), e.blockCenter(), e.facing(), e.axis(),
                    e.start(), e.complete(), e.kind(), 0, e.model())).toList();
            runtime.addCarriage(new CarriageDefinition(old.id(), old.bogeys(), hooks, old.rearExtent(), old.frontExtent()), i * 26, 0);
        }
        runtime.couple(id("front0"), id("rear1"));
        double movement = 0;
        for (int i = 0; i < 300; i++) {
            step(runtime, 30);
            var endpoints = runtime.presentationPlacement().endpoints();
            var gap = endpoints.get(id("front0")).complete().subtract(endpoints.get(id("rear1")).complete());
            assertTrue(Math.sqrt(gap.dot(gap)) <= 1.00001e-5);
            movement += Math.abs(runtime.huntingFrame(id("car0")).body().offset().x());
        }
        assertTrue(movement > 1, "Coupler limits should retain the admissible common translation");
    }

    @Test void lowSpeedUsesDistanceRatherThanReferenceSpeedAndStopsExcitingAtRest() {
        var runtime = train(1, false);
        for (int i = 0; i < 100; i++) step(runtime, 1);
        var moving = runtime.huntingFrame(id("car0"));
        assertEquals(0, moving.strength());
        assertTrue(moving.bogey(0).baseLateralAmplitude() > .001);
        assertEquals(2 * Math.PI / 36, moving.bogey(0).baseRadiansPerSecond(), 1e-10);
        assertNotEquals(HuntingFrame.Pose.ZERO, moving.body());
        step(runtime, 0);
        var stopped = runtime.huntingFrame(id("car0"));
        assertEquals(moving.bogey(0).basePhase(), stopped.bogey(0).basePhase(), 1e-10);
        assertEquals(0, stopped.bogey(0).baseRadiansPerSecond(), 1e-10);
        for (int i = 0; i < 400; i++) step(runtime, 0);
        assertEquals(HuntingFrame.Pose.ZERO, runtime.huntingFrame(id("car0")).body());
        assertEquals(HuntingFrame.Bogey.ZERO, runtime.huntingFrame(id("car0")).bogey(0).sample(0));
    }

    @Test void accelerationTiltsWithTravelDirectionAndUniformRunningSettlesTheTransient() {
        var forward = train(1, false); var backward = train(1, false);
        step(forward, 0); step(backward, 0);
        for (int i = 1; i <= 80; i++) { step(forward, i * .05); step(backward, -i * .05); }
        var a = forward.huntingFrame(id("car0")).body(); var b = backward.huntingFrame(id("car0")).body();
        assertTrue(a.offset().z() > .005); assertTrue(a.pitch() > .001);
        assertEquals(-a.offset().z(), b.offset().z(), 1e-10);
        assertEquals(-a.pitch(), b.pitch(), 1e-10);
        for (int i = 0; i < 300; i++) step(forward, 4);
        assertEquals(0, forward.huntingFrame(id("car0")).body().pitch(), 1e-7);
        assertEquals(0, forward.huntingFrame(id("car0")).body().offset().z(), 1e-7);
    }

    @Test void easingBrakingBeforeStoppingLeavesLessPitchThanAnAbruptStop() {
        var hard = train(1, false); var gentle = train(1, false);
        for (int i = 0; i < 40; i++) { step(hard, 4); step(gentle, 4); }
        for (int i = 1; i <= 100; i++) {
            double time = i * .05;
            step(hard, Math.max(0, 4 - .8 * time));
            double used = time <= 3 ? time : 3 + (time - 3) - Math.pow(time - 3, 2) / 4;
            step(gentle, Math.max(0, 4 - used));
        }
        double hardEnergy = 0, gentleEnergy = 0;
        assertNotEquals(0, hard.huntingFrame(id("car0")).body().pitch(), "Zero speed must not snap the body to rest");
        for (int i = 0; i < 80; i++) {
            hardEnergy += Math.pow(hard.huntingFrame(id("car0")).body().pitch(), 2);
            gentleEnergy += Math.pow(gentle.huntingFrame(id("car0")).body().pitch(), 2);
            step(hard, 0); step(gentle, 0);
        }
        assertTrue(gentleEnergy < hardEnergy * .5);
    }

    @Test void liveCopiesKeepLowSpeedAndAccelerationHistoryWithoutRestartingTheResponse() {
        var runtime = train(2, true);
        for (int i = 0; i < 60; i++) step(runtime, i * .025);
        var copy = runtime.subset(Set.of(id("car0"), id("car1")));
        var straight = TrackPathView.straight();
        var rebound = runtime.rebind(distance -> straight.sample(distance - 1000), 1000);
        for (int i = 0; i < 30; i++) {
            double speed = Math.max(0, 1.5 - i * .05);
            step(runtime, speed); step(copy, speed); step(rebound, speed);
            for (var car : runtime.definitions()) {
                assertEquals(runtime.huntingFrame(car.id()), copy.huntingFrame(car.id()));
                assertEquals(runtime.huntingFrame(car.id()).body().pitch(), rebound.huntingFrame(car.id()).body().pitch(), 1e-12);
                assertEquals(runtime.huntingFrame(car.id()).bogey(0).basePhase(), rebound.huntingFrame(car.id()).bogey(0).basePhase(), 1e-10);
            }
        }
    }

    @Test void couplingPreservesBodyVelocityAndProducesOneDampedReciprocalImpact() {
        var runtime = incoming(.4);
        var oldBodies = runtime.definitions().stream().map(c -> runtime.huntingFrame(c.id()).body()).toList();
        runtime.couple(id("front0"), id("rear1"));
        var captured = runtime.hunting.snapshot();
        double momentum = 0;
        for (var car : runtime.definitions()) {
            var state = captured.cars().get(car.id());
            momentum += state.longitudinalVelocity() * car.massKg();
            assertEquals(0, state.acceleration(), 1e-12);
        }
        assertEquals(0, momentum, 1e-8);
        assertTrue(captured.cars().get(id("car0")).longitudinalVelocity() < 0);
        assertTrue(captured.cars().get(id("car1")).longitudinalVelocity() > 0);
        assertEquals(oldBodies, runtime.definitions().stream().map(c -> runtime.huntingFrame(c.id()).body()).toList(),
                "Connecting must not reset the previous visible pose");
        double nearPeak = 0, farPeak = 0; int nearTick = 0, farTick = 0;
        for (int i = 0; i < 100; i++) {
            step(runtime, .4 / 3);
            var near = runtime.huntingFrame(id("car1")).body(); var far = runtime.huntingFrame(id("car2")).body();
            if (Math.abs(near.pitch()) > nearPeak) { nearPeak = Math.abs(near.pitch()); nearTick = i; }
            if (Math.abs(far.pitch()) > farPeak) { farPeak = Math.abs(far.pitch()); farTick = i; }
            for (var c : runtime.hunting.snapshot().cars().values()) assertEquals(0, c.acceleration(), 1e-10);
        }
        assertTrue(nearPeak > 1e-5 && farPeak > 1e-6);
        assertTrue(farTick > nearTick, "The new joint excites its neighbour before the far carriage");
        for (int i = 0; i < 300; i++) step(runtime, .4 / 3);
        for (var car : runtime.definitions()) {
            assertEquals(0, runtime.huntingFrame(car.id()).body().pitch(), 1e-7);
            assertEquals(0, runtime.hunting.snapshot().cars().get(car.id()).longitudinal(), 1e-7);
        }
    }

    @Test void strongerClosingSpeedProducesMoreImpactAndLiveMergeDoesNotReplayIt() {
        double[] peaks = new double[2];
        for (int index = 0; index < 2; index++) {
            double speed = index == 0 ? .2 : .4;
            var runtime = incoming(speed);
            runtime.couple(id("front0"), id("rear1"));
            var copy = runtime.subset(Set.of(id("car0"), id("car1"), id("car2")));
            for (int i = 0; i < 80; i++) {
                step(runtime, speed / 3); step(copy, speed / 3);
                for (var car : runtime.definitions()) {
                    assertEquals(runtime.huntingFrame(car.id()), copy.huntingFrame(car.id()));
                    peaks[index] = Math.max(peaks[index], Math.abs(runtime.hunting.snapshot().cars().get(car.id()).longitudinal()));
                }
            }
        }
        assertTrue(peaks[0] > .001);
        assertEquals(2, peaks[1] / peaks[0], .02);
    }

    @Test void stationarySeparatingAndReloadedConnectionsDoNotInventAnImpact() {
        for (double speed : new double[]{0, -.4}) {
            var runtime = train(2, false);
            runtime.cars.get(id("car0")).speed = speed;
            runtime.tickHunting(.05, true, 1, 160 / 3.6, Set.of());
            runtime.couple(id("front0"), id("rear1"));
            for (int i = 0; i < 30; i++) {
                step(runtime, speed / 2);
                for (var car : runtime.definitions()) {
                    assertEquals(0, runtime.huntingFrame(car.id()).body().pitch(), 1e-12);
                    assertEquals(0, runtime.huntingFrame(car.id()).body().offset().z(), 1e-12);
                }
            }
        }
        var runtime = incoming(.4);
        runtime.couple(id("front0"), id("rear1"));
        var saved = runtime.checkpoint();
        var cold = VehicleRuntime.restore(new VehicleRuntime.Checkpoint(saved.carriages(), saved.connections(), saved.approaches(),
                saved.placement(), saved.bogeySpeeds(), saved.motionDistances()), TrackPathView.straight());
        for (int i = 0; i < 20; i++) {
            step(cold, .4 / 3);
            for (var car : cold.definitions()) assertEquals(0, cold.huntingFrame(car.id()).body().pitch(), 1e-12);
        }
    }

    @Test void liveCopiesKeepImpactIntensityBeforeTheirFirstAnimationTick() {
        var runtime = incoming(.4);
        runtime.tickHunting(.05, true, .5, 160 / 3.6, Set.of());
        var copy = runtime.subset(Set.of(id("car0"), id("car1"), id("car2")));
        runtime.couple(id("front0"), id("rear1")); copy.couple(id("front0"), id("rear1"));
        assertEquals(runtime.hunting.snapshot(), copy.hunting.snapshot());
        runtime.tickHunting(.05, false, 1, 160 / 3.6, Set.of());
        assertEquals(0, runtime.subset(Set.of(id("car0"), id("car1"), id("car2"))).hunting.snapshot().intensity());
    }

    @Test void manualApproachTriggersTheImpactThroughTheRealContactStep() {
        var runtime = new VehicleRuntime();
        runtime.addCarriage(definition(0, true), 0, 0);
        runtime.addCarriage(definition(1, true), 29, 0);
        runtime.collisionEnabled(false); // The Create adapter also keeps manual coupling enabled this way.
        runtime.tickHunting(.05, true, 1, 160 / 3.6, Set.of());
        runtime.beginCoupling(id("front0"), id("rear1"), .4);
        boolean connected = false;
        double movement = 0;
        for (int i = 0; i < 250; i++) {
            runtime.tick(.05);
            runtime.tickHunting(.05, true, 1, 160 / 3.6, Set.of());
            if (runtime.connected(id("car0"), id("car1"))) {
                connected = true;
                movement = Math.max(movement, Math.abs(runtime.hunting.snapshot().cars().get(id("car0")).longitudinal()));
            }
        }
        assertTrue(connected);
        assertEquals(1, runtime.connections.size());
        assertEquals(1, runtime.couplingControlResets.size());
        assertTrue(movement > .001);
    }

    @Test void reversingAMergedRouteKeepsPitchLongitudinalMotionAndLowSpeedPhase() {
        var straight = TrackPathView.straight();
        TrackPathView reversed = distance -> {
            var sample = straight.sample(52 - distance);
            return new TrackGeometryView.Sample(sample.position(), sample.tangent().scale(-1), sample.normal(), -sample.cantRadians());
        };
        var first = train(1, true);
        var second = new VehicleRuntime(reversed);
        second.addCarriage(definition(1, true), 26, 0);
        step(first, 0); step(second, 0);
        for (int i = 1; i <= 60; i++) { step(first, i * .025); step(second, -i * .025); }
        var merged = VehicleRuntime.merge(straight, first.checkpoint(), 0, second.checkpoint(), 52, true);
        for (int i = 0; i < 20; i++) {
            var oldFrame = second.huntingFrame(id("car1")); var nextFrame = merged.huntingFrame(id("car1"));
            var oldBody = VehicleHuntingMotion.presented(second.placement().bodyPoses().get(id("car1")), oldFrame.body());
            var nextBody = VehicleHuntingMotion.presented(merged.placement().bodyPoses().get(id("car1")), nextFrame.body());
            var a = oldBody.transform(new Point3(1, 3, 4)); var b = nextBody.transform(new Point3(-1, 3, -4));
            assertEquals(a.x(), b.x(), 1e-8); assertEquals(a.y(), b.y(), 1e-8); assertEquals(a.z(), b.z(), 1e-8);
            assertEquals(oldFrame.bogey(0).basePhase(), nextFrame.bogey(0).basePhase(), 1e-10);
            assertEquals(-oldFrame.body().pitch(), nextFrame.body().pitch(), 1e-10);
            double speed = 1.5 + i * .025;
            step(second, -speed); step(merged, speed);
        }
    }

    @Test void disablingOrSuppressingMotionRemovesBothRunningWavesAndTransientDrive() {
        var runtime = incoming(.4);
        runtime.couple(id("front0"), id("rear1"));
        for (int i = 0; i < 40; i++) step(runtime, 1 + i * .05);
        runtime.tickHunting(.05, false, 1, 160 / 3.6, Set.of());
        for (var car : runtime.definitions()) assertEquals(HuntingFrame.NONE, runtime.huntingFrame(car.id()));
        runtime.tickHunting(.05, true, 0, 160 / 3.6, Set.of());
        for (var car : runtime.definitions()) assertEquals(HuntingFrame.NONE, runtime.huntingFrame(car.id()));
        var ids = Set.of(id("car0"), id("car1"), id("car2"));
        for (int i = 0; i < 200; i++) runtime.tickHunting(.05, true, 1, 160 / 3.6, ids);
        for (var car : runtime.definitions()) assertEquals(HuntingFrame.Pose.ZERO, runtime.huntingFrame(car.id()).body());
    }

    @Test void explicitRelocationDoesNotInventABrakingAcceleration() {
        var runtime = train(1, true);
        for (int i = 0; i < 300; i++) step(runtime, 4);
        for (double speed : new double[]{0, 2}) {
            var moved = runtime.rebase(TrackPathView.straight(), java.util.Map.of(id("car0"), 100.0), speed);
            for (int i = 0; i < 20; i++) {
                step(moved, speed);
                assertEquals(0, moved.hunting.snapshot().cars().get(id("car0")).acceleration(), 1e-12);
                assertEquals(0, moved.huntingFrame(id("car0")).body().pitch(), 1e-10);
            }
        }
    }

    private static VehicleRuntime incoming(double speed) {
        var runtime = train(3, false);
        runtime.couple(id("front1"), id("rear2"));
        runtime.cars.get(id("car0")).speed = speed;
        runtime.tickHunting(.05, true, 1, 160 / 3.6, Set.of());
        return runtime;
    }

    private static double rms(VehicleRuntime runtime, double speed, int steps) {
        double sum = 0;
        for (int i = 0; i < steps; i++) {
            step(runtime, speed);
            if (i >= 100) sum += Math.pow(runtime.huntingFrame(id("car0")).body().offset().x(), 2);
        }
        return Math.sqrt(sum / (steps - 100));
    }

    private static void step(VehicleRuntime runtime, double speed) {
        for (var c : runtime.cars.values()) {
            c.speed = speed;
            for (var b : c.definition.bogeys()) runtime.motionDistances.compute(b.id(), (id, distance) -> distance + speed * .05);
        }
        runtime.tickHunting(.05, true, 1, 160 / 3.6, Set.of());
    }

    private static VehicleRuntime train(int count, boolean connected) {
        var runtime = new VehicleRuntime();
        for (int i = 0; i < count; i++) runtime.addCarriage(definition(i, true), i * 26, 0);
        if (connected) for (int i = 0; i < count - 1; i++) runtime.couple(id("front" + i), id("rear" + (i + 1)));
        return runtime;
    }

    private static CarriageDefinition definition(int index, boolean powered) {
        var bogeys = new ArrayList<BogeyDefinition>();
        for (int i = 0; i < 2; i++) {
            double offset = i == 0 ? -8 : 8;
            bogeys.add(new BogeyDefinition(id("bogey" + index + ":" + i), "hexie:test", offset,
                    new BogeyGeometry(.5, List.of(-1.2, 1.2)),
                    new BogeyParameters(20_000, powered ? 100_000 : 0, 30_000, 1_000, .5, 1, 0, 10, powered ? 300_000 : 0)));
        }
        var front = new CouplingEndpoint(id("front" + index), new Point3(0, 1, -12), CouplingBridge.CouplingEndpointFacing.NORTH,
                new CouplingEndpoint.Axis(0, 0), new Point3(0, 0, -.2), new Point3(0, 0, -1), CouplingBridge.CouplingEndpointKind.RIGID);
        var rear = new CouplingEndpoint(id("rear" + index), new Point3(0, 1, 12), CouplingBridge.CouplingEndpointFacing.SOUTH,
                new CouplingEndpoint.Axis(0, 0), new Point3(0, 0, -.2), new Point3(0, 0, -1), CouplingBridge.CouplingEndpointKind.RIGID);
        return new CarriageDefinition(id("car" + index), bogeys, List.of(front, rear), 13, 13);
    }

    private static UUID id(String text) { return UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)); }
}
