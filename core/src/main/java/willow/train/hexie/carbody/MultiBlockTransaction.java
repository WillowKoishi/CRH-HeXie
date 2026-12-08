package willow.train.hexie.carbody;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;

/**
 * Z7 atomic multi-cell placement, teardown, and self-repair over unified {@link BlockSpace}.
 * Used for multi-block carriage doors, locomotive/EMU heads, 3x3 station signs (reused by Z10),
 * and compound carbody panels across both static worlds and running carriages.
 */
public final class MultiBlockTransaction {
    public record MemberSpec(int rightOffset, int upOffset, int forwardOffset, int partIndex, BlockStateData state) {
        public MemberSpec {
            Objects.requireNonNull(state, "state");
        }
    }

    public record MultiBlockLayout(Cell root, Face facing, List<MemberSpec> members) {
        public MultiBlockLayout {
            Objects.requireNonNull(root, "root");
            Objects.requireNonNull(facing, "facing");
            if (facing == Face.UP || facing == Face.DOWN) {
                throw new IllegalArgumentException("Multi-block layout facing must be horizontal: " + facing);
            }
            members = List.copyOf(Objects.requireNonNull(members, "members"));
            if (members.isEmpty()) throw new IllegalArgumentException("Multi-block layout requires at least one member");
        }

        public Cell resolveCell(MemberSpec m) {
            int fx = facingStepX(facing), fz = facingStepZ(facing);
            // Clockwise right vector of horizontal facing
            int rx = -fz, rz = fx;
            return new Cell(
                    root.x() + rx * m.rightOffset() + fx * m.forwardOffset(),
                    root.y() + m.upOffset(),
                    root.z() + rz * m.rightOffset() + fz * m.forwardOffset()
            );
        }
    }

    public record Result(boolean success, List<Cell> blockedCells, int modifiedCount) {
        public Result { blockedCells = List.copyOf(blockedCells); }
    }

    private MultiBlockTransaction() {}

    /**
     * Atomically places all cells of {@code layout}. If ANY cell is out of bounds or already occupied
     * (non-air), zero blocks are modified and all conflicting cells are returned. If an error occurs
     * mid-write, all written cells are rolled back to their prior states.
     */
    public static Result placeAtomically(BlockSpace space, MultiBlockLayout layout) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(layout, "layout");

        List<Cell> blocked = new ArrayList<>();
        Map<Cell, BlockStateData> targetStates = new LinkedHashMap<>();
        for (MemberSpec m : layout.members()) {
            Cell c = layout.resolveCell(m);
            if (!space.inBounds(c) || !space.getBlock(c).isAir()) {
                blocked.add(c);
            } else {
                targetStates.put(c, m.state());
            }
        }
        if (!blocked.isEmpty()) {
            return new Result(false, blocked, 0);
        }

        Map<Cell, BlockStateData> rollback = new LinkedHashMap<>();
        try {
            for (var e : targetStates.entrySet()) {
                rollback.put(e.getKey(), space.getBlock(e.getKey()));
                if (!space.setBlock(e.getKey(), e.getValue())) {
                    throw new IllegalStateException("Failed to place member cell at " + e.getKey());
                }
            }
            return new Result(true, List.of(), targetStates.size());
        } catch (RuntimeException ex) {
            for (var e : rollback.entrySet()) {
                space.setBlock(e.getKey(), e.getValue());
            }
            return new Result(false, List.copyOf(targetStates.keySet()), 0);
        }
    }

    /**
     * Atomically replaces {@code previousCells} with {@code nextCells} inside {@code space}
     * (verbatim transactional semantics of {@code PartInstallation.replace}):
     * verifies bounds &amp; replaceability first, removes vanished previous cells, writes new cells,
     * and rolls back every touched cell on any mid-transaction failure.
     */
    public static Result replaceAtomically(BlockSpace space, Map<Cell, BlockStateData> previousCells,
                                           Map<Cell, BlockStateData> nextCells) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(previousCells, "previousCells");
        Objects.requireNonNull(nextCells, "nextCells");

        List<Cell> blocked = new ArrayList<>();
        for (var e : nextCells.entrySet()) {
            Cell c = e.getKey();
            if (!space.inBounds(c)) {
                blocked.add(c);
                continue;
            }
            BlockStateData cur = space.getBlock(c);
            BlockStateData prevExpected = previousCells.get(c);
            boolean ownedByPrevious = prevExpected != null && cur.equals(prevExpected);
            if (!cur.equals(e.getValue()) && !ownedByPrevious && !cur.isAir()) {
                blocked.add(c);
            }
        }
        for (Cell c : previousCells.keySet()) {
            if (!space.inBounds(c)) blocked.add(c);
        }
        if (!blocked.isEmpty()) {
            return new Result(false, blocked, 0);
        }

        Map<Cell, BlockStateData> targets = new LinkedHashMap<>();
        for (var e : previousCells.entrySet()) {
            if (!nextCells.containsKey(e.getKey()) && space.getBlock(e.getKey()).equals(e.getValue())) {
                targets.put(e.getKey(), BlockStateData.AIR);
            }
        }
        targets.putAll(nextCells);

        Map<Cell, BlockStateData> saved = new LinkedHashMap<>();
        int changed = 0;
        try {
            for (var e : targets.entrySet()) {
                BlockStateData cur = space.getBlock(e.getKey());
                if (cur.equals(e.getValue())) continue;
                saved.put(e.getKey(), cur);
                boolean ok = e.getValue().isAir() ? space.removeBlock(e.getKey()) : space.setBlock(e.getKey(), e.getValue());
                if (!ok) {
                    throw new IllegalStateException("Failed replacing cell " + e.getKey());
                }
                changed++;
            }
            return new Result(true, List.of(), changed);
        } catch (RuntimeException ex) {
            for (var e : saved.entrySet()) {
                if (e.getValue().isAir()) space.removeBlock(e.getKey());
                else space.setBlock(e.getKey(), e.getValue());
            }
            return new Result(false, List.copyOf(targets.keySet()), 0);
        }
    }

    /** Atomically removes every member cell matching its expected blockId. */
    public static int removeAtomically(BlockSpace space, MultiBlockLayout layout) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(layout, "layout");
        int removed = 0;
        for (MemberSpec m : layout.members()) {
            Cell c = layout.resolveCell(m);
            BlockStateData cur = space.getBlock(c);
            if (cur.blockId().equals(m.state().blockId())) {
                if (space.removeBlock(c)) removed++;
            }
        }
        return removed;
    }

    /**
     * Self-repairs a damaged multi-block assembly (matching legacy {@code CRH1DoorRepair}):
     * if the root cell is intact, restores any missing (air) member cells; if the root cell was
     * destroyed, cleans up orphaned member cells.
     */
    public static int repair(BlockSpace space, MultiBlockLayout layout, int rootPartIndex) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(layout, "layout");
        MemberSpec rootSpec = null;
        for (MemberSpec m : layout.members()) {
            if (m.partIndex() == rootPartIndex) {
                rootSpec = m;
                break;
            }
        }
        if (rootSpec == null) return 0;

        Cell rootCell = layout.resolveCell(rootSpec);
        boolean rootIntact = space.getBlock(rootCell).blockId().equals(rootSpec.state().blockId());
        int changes = 0;
        if (rootIntact) {
            for (MemberSpec m : layout.members()) {
                Cell c = layout.resolveCell(m);
                if (space.inBounds(c) && space.getBlock(c).isAir()) {
                    if (space.setBlock(c, m.state())) changes++;
                }
            }
        } else {
            changes = removeAtomically(space, layout);
        }
        return changes;
    }

    private static int facingStepX(Face f) {
        return switch (f) {
            case EAST -> 1;
            case WEST -> -1;
            default -> 0;
        };
    }

    private static int facingStepZ(Face f) {
        return switch (f) {
            case SOUTH -> 1;
            case NORTH -> -1;
            default -> 0;
        };
    }
}
