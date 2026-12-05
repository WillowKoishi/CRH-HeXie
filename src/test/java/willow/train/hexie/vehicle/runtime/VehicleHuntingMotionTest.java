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
        assertEquals(0, quiet, 1e-12);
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
