package willow.train.hexie.mc.neoforge1211.traincontrol;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.signage.PanelDisplayLayout;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.ConsoleTarget;

/** Per-consist console positions and passenger signs. Only edited carriages need a block scan. */
final class ConsistCabLayout {
    private record Carriage(CarriageBlockSpace space, long revision, List<Cell> consoles, boolean hasSign) {
        static Carriage scan(CarriageBlockSpace space) {
            var consoles = new ArrayList<Cell>();
            boolean sign = false;
            for (var entry : space.cells().entrySet()) {
                BlockStateData state = entry.getValue();
                if (!sign && isPassengerSign(state)) sign = true;
                if (CabServerSessionManager.isDrivingConsoleBlock(state)) consoles.add(entry.getKey());
            }
            return new Carriage(space, space.revision(), List.copyOf(consoles), sign);
        }

        private static boolean isPassengerSign(BlockStateData block) {
            if (block.blockId().path().contains("electronic_signage")) return true;
            String mount = PanelDisplayLayout.visibleMount(block.properties());
            return mount != null && ("both".equals(mount) || "destination".equals(mount)
                    || PanelDisplayLayout.fromName(mount).hasSign());
        }
    }

    private Carriage[] cars = new Carriage[0];
    private long revision;
    private String dimension;
    private boolean passengerSign;

    boolean hasPassengerSign() {
        return passengerSign;
    }

    boolean refresh(ConsistManager consists, ConsistTopology topo) {
        var ids = topo.orderedCarriages();
        boolean changed = revision != topo.revision() || !topo.dimensionId().equals(dimension);
        if (cars.length != ids.size()) {
            cars = new Carriage[ids.size()];
            changed = true;
        }
        boolean sign = false;
        for (int i = 0; i < ids.size(); i++) {
            CarriageBlockSpace space = consists.blockSpace(ids.get(i)).orElse(null);
            Carriage old = cars[i];
            if (space == null) {
                if (old != null) changed = true;
                cars[i] = null;
                continue;
            }
            // Pickup and replacement can reuse both the UUID and the revision.
            if (old == null || old.space != space || old.revision != space.revision()) {
                cars[i] = Carriage.scan(space);
                changed = true;
            }
            sign |= cars[i].hasSign;
        }
        passengerSign = sign;
        revision = topo.revision();
        dimension = topo.dimensionId();
        return changed;
    }

    List<ConsoleTarget> targets(ConsistTopology topo) {
        var targets = new ArrayList<ConsoleTarget>();
        for (int i = 0; i < cars.length; i++) {
            Carriage car = cars[i];
            if (car == null || car.consoles.isEmpty()) continue;
            var id = topo.orderedCarriages().get(i);
            long token = NeoForgeCabBridge.carriageInstanceToken(car.space);
            for (Cell cell : car.consoles) {
                ConsoleTarget.fromCarriage(topo, car.space, id, cell, token).ifPresent(targets::add);
            }
        }
        return targets;
    }
}
