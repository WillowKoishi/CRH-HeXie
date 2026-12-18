package willow.train.hexie.carbody;

import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Z7 unified logical state switches for carriage doors, windows, pantographs, wipers, and covers.
 * Operates exclusively via {@link BlockSpace} (API-3) so static worlds and moving carriages share identical behavior.
 */
public final class CarbodyPartSwitches {
    private CarbodyPartSwitches() {}

    /**
     * Toggles {@code open=true/false} atomically across both halves of a double door (or single-cell door),
     * synchronizing any attached {@link DoorCellData} payload while preserving all other cell payloads unchanged.
     */
    public static boolean toggleDoor(BlockSpace space, Cell pos) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(pos, "pos");
        BlockStateData state = space.getBlock(pos);
        if (state.isAir() || !state.properties().containsKey("open")) return false;
        boolean nextOpen = !"true".equals(state.properties().get("open"));
        return updateDoor(space, pos, state, half -> withDoorOpen(half, nextOpen));
    }

    /** Mirrors {@code hinge=left/right} across both halves of a double door (Harmony Wrench right-click). */
    public static boolean mirrorDoorHinge(BlockSpace space, Cell pos) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(pos, "pos");
        BlockStateData state = space.getBlock(pos);
        if (state.isAir() || !state.properties().containsKey("hinge")) return false;
        String nextHinge = "left".equals(state.properties().get("hinge")) ? "right" : "left";
        return updateDoor(space, pos, state, half -> half.withProperty("hinge", nextHinge));
    }

    /** Returns lower then upper, or an empty list for an incomplete or incompatible double door. */
    public static List<Cell> matchingDoorCells(BlockSpace space, Cell pos, boolean requireMatchingProperties) {
        DoorPair pair = doorPair(space, pos, space.getBlock(pos));
        if (pair == null || (requireMatchingProperties && !pair.propertiesMatch())) return List.of();
        return List.of(pair.lowerPos, pair.upperPos);
    }

    private record DoorPair(Cell lowerPos, BlockStateData lower, Cell upperPos, BlockStateData upper) {
        boolean propertiesMatch() {
            if (lower.properties().size() != upper.properties().size()) return false;
            for (var entry : lower.properties().entrySet()) {
                if ("half".equals(entry.getKey())) continue;
                if (!entry.getValue().equals(upper.properties().get(entry.getKey()))) return false;
            }
            return true;
        }
    }

    private static DoorPair doorPair(BlockSpace space, Cell pos, BlockStateData state) {
        String half = state.properties().get("half");
        if (!"lower".equals(half) && !"upper".equals(half)) return null;
        boolean atLower = "lower".equals(half);
        Cell lowerPos = atLower ? pos : new Cell(pos.x(), pos.y() - 1, pos.z());
        Cell upperPos = atLower ? new Cell(pos.x(), pos.y() + 1, pos.z()) : pos;
        BlockStateData lower = atLower ? state : space.getBlock(lowerPos);
        BlockStateData upper = atLower ? space.getBlock(upperPos) : state;
        if (!lower.blockId().equals(upper.blockId())
                || !"lower".equals(lower.properties().get("half"))
                || !"upper".equals(upper.properties().get("half"))) {
            return null;
        }
        return new DoorPair(lowerPos, lower, upperPos, upper);
    }

    private static boolean updateDoor(BlockSpace space, Cell pos, BlockStateData state,
                                      UnaryOperator<BlockStateData> update) {
        String half = state.properties().get("half");
        if (!"lower".equals(half) && !"upper".equals(half)) {
            return space.setBlock(pos, update.apply(state));
        }
        DoorPair pair = doorPair(space, pos, state);
        if (pair == null) return false;
        BlockStateData nextLower = update.apply(pair.lower);
        BlockStateData nextUpper = update.apply(pair.upper);
        // In a partially updated door one half may already match. A no-op write would return false.
        boolean changeLower = !pair.lower.equals(nextLower);
        if (changeLower && !space.setBlock(pair.lowerPos, nextLower)) return false;
        if (pair.upper.equals(nextUpper)) return changeLower;
        if (space.setBlock(pair.upperPos, nextUpper)) return true;
        if (changeLower) space.setBlock(pair.lowerPos, pair.lower);
        return false;
    }

    /** Toggles an openable carriage window ({@code open=true/false}). */
    public static boolean toggleWindow(BlockSpace space, Cell pos) {
        return toggleBooleanProperty(space, pos, "open");
    }

    /** Toggles a roof pantograph ({@code raised=true/false} or legacy {@code open=true/false}). */
    public static boolean togglePantograph(BlockSpace space, Cell pos) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(pos, "pos");
        BlockStateData state = space.getBlock(pos);
        if (state.properties().containsKey("raised")) {
            return toggleBooleanProperty(space, pos, "raised");
        }
        return toggleBooleanProperty(space, pos, "open");
    }

    /** Cycles wiper mode ({@code auto -> on -> off -> auto}) on a locomotive/EMU cab head. */
    public static String cycleWiperMode(BlockSpace space, Cell pos) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(pos, "pos");
        BlockStateData state = space.getBlock(pos);
        if (state.isAir()) return "auto";
        String cur = state.properties().getOrDefault("wiper_mode", "auto");
        String next = switch (cur) {
            case "auto" -> "on";
            case "on" -> "off";
            default -> "auto";
        };
        return space.setBlock(pos, state.withProperty("wiper_mode", next)) ? next : cur;
    }

    private static boolean toggleBooleanProperty(BlockSpace space, Cell pos, String key) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(pos, "pos");
        BlockStateData state = space.getBlock(pos);
        if (state.isAir() || !state.properties().containsKey(key)) return false;
        boolean next = !"true".equals(state.properties().get(key));
        return space.setBlock(pos, state.withProperty(key, Boolean.toString(next)));
    }

    private static BlockStateData withDoorOpen(BlockStateData state, boolean nextOpen) {
        BlockStateData updated = state.withProperty("open", Boolean.toString(nextOpen));
        if (updated.payload().orElse(null) instanceof DoorCellData door) {
            float target = nextOpen ? 1.0f : 0.0f;
            return updated.withPayload(door.withOpen(nextOpen).withAnimation(target, target));
        }
        return updated;
    }
}
