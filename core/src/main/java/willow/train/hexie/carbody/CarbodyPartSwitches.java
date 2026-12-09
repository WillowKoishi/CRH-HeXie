package willow.train.hexie.carbody;

import java.util.Objects;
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

        String half = state.properties().get("half");
        if ("lower".equals(half) || "upper".equals(half)) {
            Cell lowerPos = "upper".equals(half) ? new Cell(pos.x(), pos.y() - 1, pos.z()) : pos;
            Cell upperPos = new Cell(lowerPos.x(), lowerPos.y() + 1, lowerPos.z());
            BlockStateData lower = space.getBlock(lowerPos);
            BlockStateData upper = space.getBlock(upperPos);
            if (!lower.blockId().equals(state.blockId()) || !upper.blockId().equals(state.blockId())) {
                return false;
            }
            if (!space.setBlock(lowerPos, withDoorOpen(lower, nextOpen))) {
                return false;
            }
            if (!space.setBlock(upperPos, withDoorOpen(upper, nextOpen))) {
                space.setBlock(lowerPos, lower);
                return false;
            }
            return true;
        }
        return space.setBlock(pos, withDoorOpen(state, nextOpen));
    }

    /** Mirrors {@code hinge=left/right} across both halves of a double door (Harmony Wrench right-click). */
    public static boolean mirrorDoorHinge(BlockSpace space, Cell pos) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(pos, "pos");
        BlockStateData state = space.getBlock(pos);
        if (state.isAir() || !state.properties().containsKey("hinge")) return false;
        String nextHinge = "left".equals(state.properties().get("hinge")) ? "right" : "left";

        String half = state.properties().get("half");
        if ("lower".equals(half) || "upper".equals(half)) {
            Cell lowerPos = "upper".equals(half) ? new Cell(pos.x(), pos.y() - 1, pos.z()) : pos;
            Cell upperPos = new Cell(lowerPos.x(), lowerPos.y() + 1, lowerPos.z());
            BlockStateData lower = space.getBlock(lowerPos);
            BlockStateData upper = space.getBlock(upperPos);
            if (!lower.blockId().equals(state.blockId()) || !upper.blockId().equals(state.blockId())) {
                return false;
            }
            if (!space.setBlock(lowerPos, lower.withProperty("hinge", nextHinge))) {
                return false;
            }
            if (!space.setBlock(upperPos, upper.withProperty("hinge", nextHinge))) {
                space.setBlock(lowerPos, lower);
                return false;
            }
            return true;
        }
        return space.setBlock(pos, state.withProperty("hinge", nextHinge));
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
