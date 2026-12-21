package willow.train.hexie.interaction;

import static willow.train.hexie.interaction.CarriageInteractionEngine.BLOCK_MODEL_WORKBENCH;
import static willow.train.hexie.interaction.CarriageInteractionEngine.BLOCK_MODEL_WORKBENCH_COLLIDER;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.custom.workbench.ModelWorkbenchSessionManager;
import willow.train.hexie.custom.workbench.WorkbenchColliderPlanner;

/** One click uses the same owner for picking and for publishing the changed collision cells. */
final class WorkbenchDoorLinks {
    private final CarriageBlockSpace space;
    private LegacyDoors legacy;

    WorkbenchDoorLinks(CarriageBlockSpace space) {
        this.space = space;
    }

    Cell ownerOf(Cell cell, BlockStateData state) {
        if (BLOCK_MODEL_WORKBENCH.equals(state.blockId())) return cell;
        if (!BLOCK_MODEL_WORKBENCH_COLLIDER.equals(state.blockId())) return null;
        var proxy = state.payloadAs(WorkbenchColliderCellData.class).orElse(null);
        if (proxy != null && proxy.hasAnchor()) {
            // A missing explicit owner must never redirect a click to the next door.
            return WorkbenchColliderPlanner.resolveAnchorCell(cell, proxy).orElse(null);
        }
        if (legacy == null) legacy = new LegacyDoors(space);
        return legacy.owner(cell);
    }

    List<Cell> toggle(Cell anchor, BlockStateData state, ModelWorkbenchCellData model) {
        boolean next = !state.booleanProperty("open", model.doorOpen());
        String open = Boolean.toString(next);
        Set<Cell> linked = new LinkedHashSet<>();
        // Keep the original patch order, including proxies omitted from old spawn lists.
        for (Cell offset : model.spawnedColliderOffsets()) {
            Cell cell = WorkbenchColliderPlanner.offsetCell(anchor, offset).orElse(null);
            if (cell != null && !cell.equals(anchor) && anchor.equals(ownerOf(cell, space.getBlock(cell)))) linked.add(cell);
        }
        space.cells().forEach((cell, candidate) -> {
            if (BLOCK_MODEL_WORKBENCH_COLLIDER.equals(candidate.blockId()) && !linked.contains(cell)
                    && anchor.equals(ownerOf(cell, candidate))) linked.add(cell);
        });

        List<Cell> changed = new ArrayList<>(1 + linked.size());
        changed.add(anchor);
        changed.addAll(linked);
        space.runBulkStructureEdit(() -> {
            space.setBlock(anchor, state.withProperty("open", open).withPayload(model.withDoorOpen(next)));
            for (Cell cell : linked) space.setBlock(cell, space.getBlock(cell).withProperty("open", open));
        });
        return changed;
    }

    /** Only old proxies without anchorOffset need a reverse lookup. Scan the carriage once per click. */
    private static final class LegacyDoors {
        private final List<Cell> doors = new ArrayList<>();
        private final Map<Cell, Cell> spawnedBy = new HashMap<>();

        LegacyDoors(CarriageBlockSpace space) {
            space.cells().forEach((cell, state) -> {
                if (!BLOCK_MODEL_WORKBENCH.equals(state.blockId())) return;
                var model = state.payloadAs(ModelWorkbenchCellData.class).orElse(null);
                if (model == null || !model.hasDoorRoots()) return;
                doors.add(cell);
                for (Cell offset : model.spawnedColliderOffsets()) {
                    WorkbenchColliderPlanner.offsetCell(cell, offset).ifPresent(p -> spawnedBy.putIfAbsent(p, cell));
                }
            });
        }

        Cell owner(Cell cell) {
            Cell declared = spawnedBy.get(cell);
            if (declared != null) return declared;
            return ModelWorkbenchSessionManager.findNearestAnchorForCollider(cell, doors).orElse(null);
        }
    }
}
