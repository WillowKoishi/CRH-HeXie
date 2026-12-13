package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.content.trains.entity.Train;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.interaction.CarriageInteractionEngine;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeCarriageInteractionAdapter;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/** An S&R coupler selects cars. Only HeXie may change the physical consist. */
public final class RailwaysCoupling {
    private RailwaysCoupling() {}

    private static ConsistTopology current(TrainSimulationWorld sim, HexieShadowTrain train) {
        if (sim == null || train.invalid || CreateShadowTrainManager.shadowTrain(train.id).orElse(null) != train) return null;
        var topo = sim.consists().consist(train.id).orElse(null);
        return topo != null && !topo.derailState().isDerailed() && topo.orderedCarriages().equals(train.carriageIds)
                ? topo : null;
    }

    public static void split(HexieShadowTrain train, int count) {
        var sim = NeoForgeHexieServerState.simulationWorld();
        var topo = current(sim, train);
        if (topo == null || count < 1 || count >= train.carriageIds.size()) return;
        int index = train.carriageIds.size() - count - 1;
        var next = topo.definitions().get(train.carriageIds.get(index + 1));
        for (var ep : topo.definitions().get(train.carriageIds.get(index)).couplings()) {
            var link = sim.consists().findConnection(train.id, ep.id()).orElse(null);
            if (link == null || next.couplings().stream().noneMatch(other ->
                    link.first().equals(other.id()) || link.second().equals(other.id()))) continue;
            if (sim.consists().splitConsistAtEndpoint(train.id, ep.id()).isPresent()) changed();
            return;
        }
    }

    public static void combine(Train front, Train back, long gameTime) {
        if (!(front instanceof HexieShadowTrain a) || !(back instanceof HexieShadowTrain b) || a == b) return;
        var sim = NeoForgeHexieServerState.simulationWorld();
        var leading = current(sim, a);
        var trailing = current(sim, b);
        if (leading == null || trailing == null || !leading.dimensionId().equals(trailing.dimensionId())) return;
        var rear = a.carriageIds.getLast();
        var head = b.carriageIds.getFirst();
        var from = sim.consists().blockSpace(rear).orElse(null);
        var to = sim.consists().blockSpace(head).orElse(null);
        if (from == null || to == null) return;
        var link = CouplingRules.selectConnection(
                leading.definition(rear).couplings(), leading.isCarriageReversed(rear),
                trailing.definition(head).couplings(), trailing.isCarriageReversed(head),
                (first, second) -> !sim.consists().isEndpointConnected(a.id, first.id())
                        && !sim.consists().isEndpointConnected(b.id, second.id())
                        && CarriageInteractionEngine.isCouplerReady(from, first, gameTime)
                        && CarriageInteractionEngine.isCouplerReady(to, second, gameTime)
                        && CarriageInteractionEngine.couplingObstruction(
                                from.worldPose(), first, to.worldPose(), second, leading.dimensionId(),
                                (dim, f, t) -> NeoForgeCarriageInteractionAdapter.isObstructed(null, dim, f, t)) == null)
                .orElse(null);
        if (link == null) return;
        try {
            if (!sim.beginCouplingApproach(a.id, rear, link.first(), b.id, head, link.second(), 0.5)) return;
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
