package willow.train.hexie.builder.carrier;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.SuitcaseCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.archive.CrhArchive;

/**
 * The transferable passenger luggage contents of real physical media (floppy / MO disc):
 * both luggage rack slots AND floor-standing suitcases ({@code hexie:suitcase}).
 * Repeatable blueprint archive bytes never contain either.
 */
public record RackCargo(List<Load> loads, List<FloorSuitcase> floorSuitcases) {
    public static final RackCargo EMPTY = new RackCargo(List.of(), List.of());
    private static final BlockId RACK = BlockId.hexie("free_place_luggage_rack");
    private static final BlockId SUITCASE = BlockId.hexie("suitcase");

    public record Load(int carriage, Cell cell, String left, String right) {}

    public record FloorSuitcase(int carriage, Cell cell, SuitcaseCellData data) {}

    /** Backward-compatible 1-arg constructor for luggage rack loads only. */
    public RackCargo(List<Load> loads) {
        this(loads, List.of());
    }

    public RackCargo {
        loads = loads == null ? List.of() : List.copyOf(loads);
        floorSuitcases = floorSuitcases == null ? List.of() : List.copyOf(floorSuitcases);
    }

    public boolean isEmpty() {
        return loads.isEmpty() && floorSuitcases.isEmpty();
    }

    /** Read only the primary map, never its redundant custom participant copy. */
    public static RackCargo capture(CrhArchive archive) {
        if (archive == null) return EMPTY;
        var loads = new ArrayList<Load>();
        var suitcases = new ArrayList<FloorSuitcase>();
        for (int i = 0; i < archive.carriages().size(); i++) {
            for (var e : archive.carriages().get(i).blocks().entrySet()) {
                BlockStateData st = e.getValue();
                if (occupied(st)) {
                    var data = st.payloadAs(FreePlaceCellData.class).orElseThrow();
                    loads.add(new Load(i, e.getKey(), data.leftCargo(), data.rightCargo()));
                } else if (isFloorSuitcase(st)) {
                    var data = st.payloadAs(SuitcaseCellData.class).orElse(SuitcaseCellData.DEFAULT);
                    suitcases.add(new FloorSuitcase(i, e.getKey(), data));
                }
            }
        }
        return (loads.isEmpty() && suitcases.isEmpty()) ? EMPTY : new RackCargo(loads, suitcases);
    }

    public static boolean occupied(BlockStateData state) {
        return RACK.equals(state.blockId())
                && state.payload().orElse(null) instanceof FreePlaceCellData data && data.hasCargo();
    }

    public static boolean isFloorSuitcase(BlockStateData state) {
        return state != null && SUITCASE.equals(state.blockId());
    }

    public void restore(int index, int carriages, BlockSpace space, UnaryOperator<Cell> toTarget) {
        restore(index, carriages, space, toTarget, 0);
    }

    /** Called inside a bench transaction or on an unpublished carriage, after all archive sections. */
    public void restore(int index, int carriages, BlockSpace space, UnaryOperator<Cell> toTarget, int cwSteps) {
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
        for (FloorSuitcase sc : floorSuitcases) {
            if (sc.carriage < 0 || sc.carriage >= carriages) {
                throw new IllegalStateException("Missing carriage for floor suitcase");
            }
            if (sc.carriage != index) continue;
            Cell target = toTarget.apply(sc.cell);
            BlockStateData existing = space.getBlock(target);
            if (!existing.isAir()) {
                throw new IllegalStateException("Occupied cell for floor suitcase at " + target);
            }
            BlockStateData placed = new BlockStateData(SUITCASE).withPayload(sc.data.rotateCW(cwSteps));
            if (!space.setBlock(target, placed, BlockSpace.WriteMode.STRUCTURE_RAW)
                    || !space.getBlock(target).equals(placed)) {
                throw new IllegalStateException("Could not restore floor suitcase at " + target);
            }
        }
    }
}
