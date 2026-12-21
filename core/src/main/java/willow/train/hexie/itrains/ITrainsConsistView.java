package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.panel.ITrainsCouplerEnd;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.itrains.ITrainsConsistController.WindowSlice;
import willow.train.hexie.itrains.ITrainsConsistOp.CarriageEnds;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.runtime.VehicleRuntime;

/** One read of the physical consist and its optional reversed editor order. */
final class ITrainsConsistView {
    final ConsistTopology topology;
    final List<UUID> order;
    final boolean reversed;
    final VehicleRuntime runtime;
    private final TrainSimulationWorld sim;
    private final CouplerRegistry couplers;
    private final double gameTime;
    private final Set<UUID> coupled;

    ITrainsConsistView(ConsistTopology topology, boolean reversed, TrainSimulationWorld sim,
                       CouplerRegistry couplers, double gameTime) {
        this.topology = topology;
        this.order = ITrainsConsistController.buildFullUiOrder(topology, reversed);
        this.reversed = reversed;
        this.sim = sim;
        this.couplers = couplers;
        this.gameTime = gameTime;
        this.runtime = sim == null ? null : sim.runtimeState(topology.trainId())
                .map(TrainSimulationWorld.ConsistState::runtime).orElse(null);
        this.coupled = new HashSet<>(topology.connections().size() * 2);
        for (CouplingConnection link : topology.connections()) {
            coupled.add(link.first());
            coupled.add(link.second());
        }
    }

    ITrainsConsistView afterEdit() {
        ConsistTopology updated = sim.consists().consist(topology.trainId()).orElse(topology);
        return new ITrainsConsistView(updated, reversed, sim, couplers, gameTime);
    }

    int physicalIndex(int uiIndex) {
        return reversed ? order.size() - 1 - uiIndex : uiIndex;
    }

    WindowSlice window(UUID clicked) {
        int position = clicked == null ? 0 : Math.max(0, order.indexOf(clicked));
        int size = Math.min(order.size(), ITrainsConsistController.MAX_WINDOW_CARRIAGES);
        int start = Math.max(0, Math.min(order.size() - size, position - size / 2));
        int end = start + size;
        // Only the inward-facing end of each neighbor constrains this window.
        ITrainsCouplerEnd before = start > 0 ? endAt(start - 1, reversed) : ITrainsCouplerEnd.NONE;
        ITrainsCouplerEnd after = end < order.size() ? endAt(end, !reversed) : ITrainsCouplerEnd.NONE;
        return new WindowSlice(start, end, order.size(), position - start, before, after);
    }

    List<CarriageEnds> windowEnds(int start, int end) {
        List<CarriageEnds> result = new ArrayList<>(end - start);
        for (int i = start; i < end; i++) result.add(endsAt(i));
        return List.copyOf(result);
    }

    CarriageEnds endsAt(int uiIndex) {
        return new CarriageEnds(endAt(uiIndex, !reversed), endAt(uiIndex, reversed));
    }

    private ITrainsCouplerEnd endAt(int uiIndex, boolean highSide) {
        return end(order.get(uiIndex), topology.isReversedAt(physicalIndex(uiIndex)), highSide);
    }

    ITrainsCouplerEnd end(UUID id, boolean flipped, boolean highSide) {
        CarriageBlockSpace space = sim == null ? null : sim.consists().blockSpace(id).orElse(null);
        return ITrainsConsistController.extractCouplerEnd(topology.definition(id), flipped, highSide,
                coupled, couplers, space, runtime, gameTime);
    }
}
