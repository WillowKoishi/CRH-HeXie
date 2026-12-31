package willow.train.hexie.builder.carrier;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.archive.CrhArchive;

/** The transferable contents of real media. Repeatable archive bytes contain only empty racks. */
public record RackCargo(List<Load> loads) {
    public static final RackCargo EMPTY = new RackCargo(List.of());
    private static final BlockId RACK = BlockId.hexie("free_place_luggage_rack");

    public record Load(int carriage, Cell cell, String left, String right) {}

    public RackCargo {
        loads = List.copyOf(loads);
    }

    /** Read only the primary map, never its redundant custom participant copy. */
    public static RackCargo capture(CrhArchive archive) {
        if (archive == null) return EMPTY;
        var loads = new ArrayList<Load>();
        for (int i = 0; i < archive.carriages().size(); i++) {
            for (var e : archive.carriages().get(i).blocks().entrySet()) {
                if (occupied(e.getValue())) {
                    var data = e.getValue().payloadAs(FreePlaceCellData.class).orElseThrow();
                    loads.add(new Load(i, e.getKey(), data.leftCargo(), data.rightCargo()));
                }
            }
        }
        return loads.isEmpty() ? EMPTY : new RackCargo(loads);
    }

    public static boolean occupied(BlockStateData state) {
        return RACK.equals(state.blockId())
                && state.payload().orElse(null) instanceof FreePlaceCellData data && data.hasCargo();
    }

    /** Called inside a bench transaction or on an unpublished carriage, after all archive sections. */
    public void restore(int index, int carriages, BlockSpace space, UnaryOperator<Cell> toTarget) {
        for (Load load : loads) {
            if (load.carriage < 0 || load.carriage >= carriages) {
                throw new IllegalStateException("Missing carriage for luggage rack");
            }
            if (load.carriage != index) continue;
            Cell target = toTarget.apply(load.cell);
            BlockStateData state = space.getBlock(target);
            if (!RACK.equals(state.blockId()) || !(state.payload().orElse(null) instanceof FreePlaceCellData rack)
                    || rack.hasCargo()) {
                throw new IllegalStateException("Missing or occupied luggage rack at " + target);
            }
            var next = state.withPayload(rack.withCargo(load.left, load.right));
            if (!space.setBlock(target, next, BlockSpace.WriteMode.STRUCTURE_RAW)
                    || !space.getBlock(target).equals(next)) {
                throw new IllegalStateException("Could not restore luggage rack at " + target);
            }
        }
    }
}
