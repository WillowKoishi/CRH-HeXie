package willow.train.hexie.mc.neoforge1211.traincontrol;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.*;
import willow.train.hexie.running.dynamics.DynamicsSolverRegistry;
import willow.train.hexie.running.feedback.TrainMotionFeedbackSink;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.traincontrol.cab.CabState;
import willow.train.hexie.traincontrol.cab.CabTrainControl;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2TrainControlSystem;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.RouteObservation;
import willow.train.hexie.traincontrol.spi.TrainControlInput;
import willow.train.hexie.traincontrol.spi.TrainControlInput.DeskInput;

import static org.junit.jupiter.api.Assertions.*;
import static willow.train.hexie.traincontrol.cab.SimpleCabControls.*;

class ManualCabInputTest {
    private final UUID train = UUID.randomUUID();
    private final UUID car = UUID.randomUUID();
    private final ConsistManager consists = new ConsistManager();
    private final TrainSimulationWorld sim = new TrainSimulationWorld(consists,
            new DynamicsSolverRegistry(), new TrainMotionFeedbackSink.Registry());
    private final ConsistTopology topo = consists.createConsist(train, List.of(new CarriageDefinition(car,
            List.of(new BogeyDefinition(UUID.randomUUID(), "test:bogey", 0, new BogeyGeometry(.5, List.of(-1., 1.)),
                    new BogeyParameters(100000, 80000, 100000, 0, .5, 1))), List.of(), 6, 6)),
            List.of(false), List.of(), Map.of(), VehicleKind.NATIVE);
    private final ManualCabInput input = new ManualCabInput(UUID.randomUUID(), 1);

    @AfterEach void release() {
        NeoForgeCabBridge.releaseManualInput(sim, train, NeoForgeCabBridge.manualInput(train));
    }

    private TrainCommand tick(int keys) {
        input.update(keys);
        NeoForgeCabBridge.tickActiveCabs(sim, false);
        return consists.commandForCarriage(car);
    }

    @Test void analogRemoteCanChangeStrengthWithoutReleasingTheDirection() {
        assertTrue(NeoForgeCabBridge.claimManualInput(sim, topo, input));
        double full = tick(FORWARD).throttle();
        assertTrue(full > 0);
        input.update(FORWARD, 5);
        NeoForgeCabBridge.tickActiveCabs(sim, false);
        assertEquals(full / 3, consists.commandForCarriage(car).throttle(), 1e-7);
        input.update(FORWARD, 0);
        NeoForgeCabBridge.tickActiveCabs(sim, false);
        assertEquals(0, consists.commandForCarriage(car).throttle());
        assertEquals(full, tick(FORWARD).throttle());
    }

    @Test void noConsoleRequiredAndExitClearsPowerAndOwnership() {
        assertTrue(NeoForgeCabBridge.claimManualInput(sim, topo, input));
        assertTrue(tick(FORWARD).throttle() > 0);
        assertTrue(NeoForgeCabBridge.sessionManager().deskInputsForTrain(train).isEmpty());
        assertFalse(NeoForgeCabBridge.claimManualInput(sim, topo, new ManualCabInput(UUID.randomUUID(), -1)));
        release();
        assertEquals(TrainCommand.NEUTRAL, consists.commandForCarriage(car));
        assertNull(NeoForgeCabBridge.manualInput(train));
        var other = new ManualCabInput(UUID.randomUUID(), -1);
        assertTrue(NeoForgeCabBridge.claimManualInput(sim, topo, other));
        NeoForgeCabBridge.releaseManualInput(sim, train, input);
        assertSame(other, NeoForgeCabBridge.manualInput(train));
        other.update(FORWARD);
        NeoForgeCabBridge.tickActiveCabs(sim, false);
        assertTrue(consists.commandForCarriage(car).throttle() < 0);
    }

    @Test void oppositeDirectionBrakesBeforeReversing() {
        assertTrue(NeoForgeCabBridge.claimManualInput(sim, topo, input));
        consists.updateMotionState(train, 12, 1, topo.derailState());
        var brake = tick(BACKWARD);
        assertEquals(0, brake.throttle(), 1e-9);
        assertTrue(brake.brake() > 0);
        assertEquals(TrainCommand.NEUTRAL, tick(0));
        consists.updateMotionState(train, 0, 1, topo.derailState());
        assertTrue(tick(BACKWARD).throttle() < 0);
    }

    @Test void directionSteeringAndApproachUseSimpleCabSemantics() {
        var reversed = new ManualCabInput(UUID.randomUUID(), -1);
        reversed.update(FORWARD | LEFT | APPROACH);
        assertEquals(-1, reversed.travelDirection());
        assertEquals(1, reversed.steering());
        assertTrue(reversed.desk().approachingStation());
        reversed.update(BACKWARD | RIGHT);
        assertEquals(1, reversed.travelDirection());
        assertEquals(-1, reversed.steering());
        assertFalse(reversed.desk().approachingStation());
        reversed.update(RIGHT | LEFT);
        assertEquals(0, reversed.steering());
    }

    @Test void derailmentDropsControlEvenIfTheForwardKeyIsHeld() {
        assertTrue(NeoForgeCabBridge.claimManualInput(sim, topo, input));
        assertTrue(tick(FORWARD).throttle() > 0);
        var derailed = consists.updateMotionState(train, 0, 1,
                DerailState.derailed(DerailState.Reason.COLLISION, "test", Map.of()));
        assertEquals(0, tick(FORWARD).throttle(), 1e-9);
        assertNull(NeoForgeCabBridge.manualInput(train));
        assertFalse(NeoForgeCabBridge.claimManualInput(sim, derailed, input));
    }

    @Test void physicalDeskAndTrainInterlocksHavePriority() {
        input.update(FORWARD);
        var enabled = CabState.NEUTRAL.withEnabled(true);
        assertFalse(ManualCabInput.available(List.of(new DeskInput(enabled, CabTrainControl.NONE, 1, 0, false))));
        var held = CabState.NEUTRAL.withDemands(new CabState.Input(0, .7, 0), CabState.BrakeState.NORMAL);
        var brake = new DeskInput(held, CabTrainControl.NONE, 1, 0, false);
        var stopped = evaluate(List.of(brake, input.desk()), RouteObservation.UNAVAILABLE);
        assertEquals(.7, stopped.brake(), 1e-9);
        assertEquals(0, stopped.throttle(), 1e-9);
        var unpowered = new RouteObservation(null, "", "", "", "", "", List.of(), List.of(),
                false, false, false, null, false);
        assertEquals(0, evaluate(List.of(input.desk()), unpowered).throttle(), 1e-9);
    }

    private TrainCommand evaluate(List<DeskInput> desks, RouteObservation route) {
        return Ctcs2TrainControlSystem.INSTANCE.tick(new TrainControlInput(train, topo, topo.readings(), desks,
                route, StationStopControl.State.RUNNING, .05)).command();
    }
}
