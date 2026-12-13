package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.content.trains.entity.Train;
import java.util.UUID;
import willow.train.hexie.consist.model.ConsistEnd;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.interaction.CarriageInteractionEngine;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeCarriageInteractionAdapter;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/** An S&R coupler selects cars. Only HeXie may change the physical consist. */
public final class RailwaysCoupling {
    private RailwaysCoupling() {}

    private static boolean current(TrainSimulationWorld sim, HexieShadowTrain train) {
        if (sim == null || train.invalid || CreateShadowTrainManager.shadowTrain(train.id).orElse(null) != train) return false;
        var topo = sim.consists().consist(train.id).orElse(null);
        return topo != null && !topo.derailState().isDerailed() && topo.orderedCarriages().equals(train.carriageIds);
    }

    public static void split(HexieShadowTrain train, int count) {
        var sim = NeoForgeHexieServerState.simulationWorld();
        if (!current(sim, train) || count < 1 || count >= train.carriageIds.size()) return;
        int index = train.carriageIds.size() - count - 1;
        var topo = sim.consists().consist(train.id).orElseThrow();
        var next = topo.definitions().get(train.carriageIds.get(index + 1));
        for (var ep : topo.definitions().get(train.carriageIds.get(index)).couplings()) {
            var link = sim.consists().findConnection(train.id, ep.id()).orElse(null);
            if (link == null || next.couplings().stream().noneMatch(other ->
                    link.first().equals(other.id()) || link.second().equals(other.id()))) continue;
            if (sim.consists().splitConsistAtEndpoint(train.id, ep.id()).isPresent()) changed();
            return;
        }
    }

    private static CouplingEndpoint hook(TrainSimulationWorld sim, UUID train, UUID car, ConsistEnd end) {
        var def = sim.consists().consist(train).orElseThrow().definitions().get(car);
        return def.couplings().stream().filter(ep ->
                sim.consists().resolveCouplingEnd(train, car, ep.id()).orElse(null) == end
                        && !sim.consists().isEndpointConnected(train, ep.id())).findFirst().orElse(null);
    }

    public static void combine(Train front, Train back, long gameTime) {
        if (!(front instanceof HexieShadowTrain a) || !(back instanceof HexieShadowTrain b) || a == b) return;
        var sim = NeoForgeHexieServerState.simulationWorld();
        if (!current(sim, a) || !current(sim, b)) return;
        var rear = a.carriageIds.getLast();
        var head = b.carriageIds.getFirst();
        var first = hook(sim, a.id, rear, ConsistEnd.REAR);
        var second = hook(sim, b.id, head, ConsistEnd.FRONT);
        if (!CouplingRules.canCouple(first, second)) return;
        var from = sim.consists().blockSpace(rear).orElse(null);
        var to = sim.consists().blockSpace(head).orElse(null);
        String dimension = sim.consists().consist(a.id).orElseThrow().dimensionId();
        if (from == null || to == null || !CarriageInteractionEngine.isCouplerReady(from, first, gameTime)
                || !CarriageInteractionEngine.isCouplerReady(to, second, gameTime)) return;
        if (CarriageInteractionEngine.couplingObstruction(
                from.worldPose(), first, to.worldPose(), second, dimension,
                (dim, f, t) -> NeoForgeCarriageInteractionAdapter.isObstructed(null, dim, f, t)) != null) return;
        try {
            if (!sim.beginCouplingApproach(a.id, rear, first.id(), b.id, head, second.id(), 0.5)) return;
        } catch (IllegalArgumentException | IllegalStateException rejected) {
            // An occupied approach or an incompatible route leaves both consists untouched.
            return;
        }
        changed();
    }

    private static void changed() {
        NeoForgeHexieServerState.markSavedDirty();
        NeoForgeConsistRuntimeBridge.flushImmediateMotionSync();
    }
}
