package willow.train.hexie.mc.forge1201.traincontrol;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.picking.CaptureSession;
import willow.train.hexie.base.picking.ControlInput;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.mc.forge1201.world.ForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.CaptureActionMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.CaptureResultMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.DmiSnapshotMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.ToggleModeMsg;
import willow.train.hexie.traincontrol.cab.CabState;
import willow.train.hexie.traincontrol.cab.CabTrainControl;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.ctcs2.Z1SignalRouteObserver;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed;
import willow.train.hexie.traincontrol.spi.RouteLimits;
import willow.train.hexie.traincontrol.spi.TrainControlInput;
import willow.train.hexie.traincontrol.spi.TrainControlOutput;
import willow.train.hexie.traincontrol.spi.TrainControlSystem;

/**
 * Thin MC 1.20.1 Forge server cab-interaction bridge (mirror-symmetric with NeoForge 1.21.1).
 */
public final class ForgeCabBridge {
    private static final Map<UUID, CabState> CAB_STATES = new ConcurrentHashMap<>();
    private static final Map<UUID, StationStopControl.State> STOP_STATES = new ConcurrentHashMap<>();

    private ForgeCabBridge() {}

    public static void registerNetwork() {
        HexieCore.network().register(PacketDirection.C2S, CabInteractionProtocol.CAPTURE_ACTION_C2S, (ctx, payload) -> {
            CaptureActionMsg msg = CabInteractionProtocol.CAPTURE_ACTION_CODEC.decode(payload);
            TrainSimulationWorld sim = ForgeHexieServerState.simulationWorld();
            if (sim == null) return;

            if (msg.phase() == CaptureSession.Phase.OPEN) {
                boolean valid = !msg.inCarriage() || sim.consists().consistOfCarriage(msg.targetId()).isPresent();
                ctx.reply(CabInteractionProtocol.CAPTURE_RESULT_S2C,
                        CabInteractionProtocol.CAPTURE_RESULT_CODEC.encode(
                                new CaptureResultMsg(msg.targetId(), msg.cell(), msg.seated(), msg.requestId(), valid)));
                return;
            }

            if (msg.phase() == CaptureSession.Phase.CLOSE || msg.phase() == CaptureSession.Phase.EXIT) {
                CAB_STATES.remove(msg.targetId());
                return;
            }

            sim.consists().consistOfCarriage(msg.targetId()).ifPresent(topo -> {
                CabState updated = applyInput(CAB_STATES.getOrDefault(topo.trainId(), defaultCabState()), msg.input());
                CAB_STATES.put(topo.trainId(), updated);
                evaluateAndBroadcast(sim, topo, updated);
            });
        });

        HexieCore.network().register(PacketDirection.C2S, CabInteractionProtocol.TOGGLE_MODE_C2S, (ctx, payload) -> {
            ToggleModeMsg msg = CabInteractionProtocol.TOGGLE_MODE_CODEC.decode(payload);
            TrainSimulationWorld sim = ForgeHexieServerState.simulationWorld();
            if (sim == null) return;
            sim.consists().consist(msg.trainId()).ifPresent(topo -> {
                CabState cur = CAB_STATES.getOrDefault(topo.trainId(), defaultCabState());
                CabState.Mode nextMode = msg.toggleAutomatic()
                        ? (cur.mode() == CabState.Mode.AUTOMATIC ? CabState.Mode.MANUAL : CabState.Mode.AUTOMATIC)
                        : cur.mode();
                CabState next = new CabState(cur.input(), nextMode, cur.brakes(),
                        cur.approachHeld(), true, cur.simple(), cur.handlePositions());
                CAB_STATES.put(topo.trainId(), next);
                evaluateAndBroadcast(sim, topo, next);
            });
        });
    }

    private static void evaluateAndBroadcast(TrainSimulationWorld sim, ConsistTopology topo, CabState cabState) {
        TrainControlSystem tcs = HexieCore.trainControls().equipped(
                topo.orderedCarriages(), null, ForgeHexieServerState::equipment);
        StationStopControl.State stop = STOP_STATES.getOrDefault(topo.trainId(), StationStopControl.State.RUNNING);
        TrainControlInput.DeskInput desk = new TrainControlInput.DeskInput(
                cabState, CabTrainControl.NONE, 1, 0, false);
        TrainControlInput input = new TrainControlInput(
                topo.trainId(), topo, topo.readings(), List.of(desk),
                observeRoute(sim, topo, cabState), stop, 0.05);
        TrainControlOutput out = tcs.tick(input);
        STOP_STATES.put(topo.trainId(), out.nextStationStop());
        if (out.hasCommand()) sim.consists().setCommand(topo.trainId(), out.command());

        DmiSnapshotMsg snap = DmiSnapshotMsg.fromDisplayState(topo.trainId(), out.displayState());
        HexieCore.network().sendToAll(CabInteractionProtocol.DMI_STATE_S2C,
                CabInteractionProtocol.DMI_SNAPSHOT_CODEC.encode(snap));
    }

    private static ExternalDispatchFeed.RouteObservation observeRoute(
            TrainSimulationWorld sim, ConsistTopology topo, CabState cabState) {
        var state = sim.runtimeState(topo.trainId()).orElse(null);
        var binding = state == null ? null : state.routeBinding();
        if (binding == null || binding.network() == null) return ExternalDispatchFeed.RouteObservation.UNAVAILABLE;
        double speed = topo.speedMps();
        double travel = Math.abs(speed) > 1e-5 ? speed : cabState.input().reverser();
        int direction = travel < 0 ? -1 : 1;
        double head = state.headDistanceM(direction);
        if (!Double.isFinite(head)) return ExternalDispatchFeed.RouteObservation.UNAVAILABLE;

        List<Z1SignalRouteObserver.OccupiedTrackPoint> occupied = new ArrayList<>();
        for (var other : sim.allRuntimeStates()) {
            if (other.trainId().equals(topo.trainId()) || !other.dimensionId().equals(state.dimensionId())) continue;
            var otherBinding = other.routeBinding();
            if (otherBinding == null) continue;
            for (var bogey : other.runtime().placement().bogeyPositions().values()) {
                var point = otherBinding.locateEdge(bogey.distance());
                occupied.add(new Z1SignalRouteObserver.OccupiedTrackPoint(point.edgeId(), point.edgeArcLengthM()));
            }
        }
        var observation = Z1SignalRouteObserver.observePrecise(binding.network(), binding.route(), binding.edges(),
                head, state.lastSpeedMps(), direction, occupied, "", "");
        return RouteLimits.apply(observation, binding.network(), binding.route(), binding.edges(), head, direction);
    }

    private static CabState defaultCabState() {
        return new CabState(new CabState.Input(0.0, 0.0, 1),
                CabState.Mode.MANUAL, CabState.BrakeState.NORMAL, false, true, false);
    }

    private static CabState applyInput(CabState cur, ControlInput input) {
        double power = cur.input().power();
        double brake = cur.input().brake();
        int rev = cur.input().reverser();
        boolean emerg = cur.brakes().emergencyHandle();
        String cid = input.controlId();

        if ("throttle".equals(cid)) {
            if (input.kind() == ControlInput.Kind.STEP) {
                power = Math.max(0.0, Math.min(1.0, power + input.value() * 0.1));
            } else if (input.kind() == ControlInput.Kind.SET) {
                power = Math.max(0.0, Math.min(1.0, input.value() * 0.1));
            } else if (input.kind() == ControlInput.Kind.RELEASE_HANDLE) {
                power = 0.0;
            }
        } else if ("reverser".equals(cid)) {
            rev = Math.max(-1, Math.min(1, input.kind() == ControlInput.Kind.STEP ? rev + input.value() : input.value()));
        } else if ("brake".equals(cid)) {
            if (input.kind() == ControlInput.Kind.STEP) {
                brake = Math.max(0.0, Math.min(1.0, brake + input.value() * 0.1));
            } else if (input.kind() == ControlInput.Kind.SET) {
                brake = Math.max(0.0, Math.min(1.0, input.value() * 0.1));
            }
            if (brake == 0.0) emerg = false;
        } else if ("emergency_brake".equals(cid)) {
            power = 0.0;
            brake = 1.0;
            emerg = true;
        }
        return cur.withDemands(
                new CabState.Input(power, brake, rev),
                new CabState.BrakeState(brake, emerg, emerg, cur.brakes().parking(), brake == 0.0));
    }
}
