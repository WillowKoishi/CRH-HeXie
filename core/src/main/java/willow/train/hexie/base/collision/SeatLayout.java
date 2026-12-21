package willow.train.hexie.base.collision;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/** Seat positions, selection and persisted quadrant indices. */
public final class SeatLayout {
    public static final double SEAT_MATCH_TOLERANCE = 0.001;

    public static final List<Vec> HARD_SEAT_LOCAL_OFFSETS = List.of(
            new Vec(-0.25, 0.0, -0.3125),
            new Vec(0.25, 0.0, -0.3125),
            new Vec(0.25, 0.0, 0.3125),
            new Vec(-0.25, 0.0, 0.3125));
    public static final Vec SOFT_SEAT_LOCAL_OFFSET = new Vec(0.0, -0.5, 0.0);

    private SeatLayout() {}

    /** Return feet positions in stable slot order. Rotation is around the displaced block center. */
    public static List<Vec> freePlacePositions(Cell cell, Quat rotation, boolean hard,
                                               float offsetX, float offsetY, float offsetZ) {
        Vec center = new Vec(cell.x() + 0.5 + offsetX, cell.y() + 0.5 + offsetY, cell.z() + 0.5 + offsetZ);
        if (!hard) return List.of(center.add(rotation.rotate(SOFT_SEAT_LOCAL_OFFSET)));
        List<Vec> seats = new ArrayList<>(HARD_SEAT_LOCAL_OFFSETS.size());
        for (Vec offset : HARD_SEAT_LOCAL_OFFSETS) {
            seats.add(center.add(rotation.rotate(offset.add(SOFT_SEAT_LOCAL_OFFSET))));
        }
        return List.copyOf(seats);
    }

    public static boolean isNorthSouth(Face facing) {
        Objects.requireNonNull(facing, "facing");
        return facing == Face.NORTH || facing == Face.SOUTH;
    }

    public static int getPositionForHit(Face facing, Cell cell, Vec hitLocation) {
        boolean rightHalf = hitLocation.x() - cell.x() >= 0.5;
        boolean farHalf = hitLocation.z() - cell.z() >= 0.5;
        if (isNorthSouth(facing)) {
            if (!rightHalf && !farHalf) return 0;
            if (rightHalf && !farHalf) return 1;
            if (rightHalf) return 2;
            return 3;
        }
        if (rightHalf && farHalf) return 0;
        if (rightHalf) return 1;
        if (!farHalf) return 2;
        return 3;
    }

    public static Vec getSeatCoordinates(Face facing, int index) {
        if (isNorthSouth(facing)) {
            return switch (index) {
                case 0 -> new Vec(0.25, 0, 0.1875);
                case 1 -> new Vec(0.75, 0, 0.1875);
                case 2 -> new Vec(0.75, 0, 0.8125);
                case 3 -> new Vec(0.25, 0, 0.8125);
                default -> new Vec(0.25, 0, 0.1875);
            };
        }
        return switch (index) {
            case 0 -> new Vec(0.8125, 0, 0.75);
            case 1 -> new Vec(0.8125, 0, 0.25);
            case 2 -> new Vec(0.1875, 0, 0.25);
            case 3 -> new Vec(0.1875, 0, 0.75);
            default -> new Vec(0.8125, 0, 0.75);
        };
    }

    public static int getGridX(Face facing, int position) {
        return getSeatCoordinates(facing, position).x() >= 0.5 ? 1 : 0;
    }

    public static int getGridZ(Face facing, int position) {
        return getSeatCoordinates(facing, position).z() >= 0.5 ? 1 : 0;
    }

    public static int getNearestAvailablePosition(Face facing, int preferred, boolean[] occupied) {
        if (preferred < 0 || preferred >= 4 || occupied == null || occupied.length < 4) return -1;
        if (!occupied[preferred]) return preferred;
        int preferredX = getGridX(facing, preferred);
        int preferredZ = getGridZ(facing, preferred);
        int nearest = -1;
        int nearestDistance = Integer.MAX_VALUE;
        for (int candidate = 0; candidate < 4; candidate++) {
            if (occupied[candidate]) continue;
            int distance = Math.abs(getGridX(facing, candidate) - preferredX)
                    + Math.abs(getGridZ(facing, candidate) - preferredZ);
            if (distance < nearestDistance) {
                nearest = candidate;
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    public static boolean matchesSeatPosition(Cell cell, Vec seatOffset, double entityX, double entityZ) {
        return Math.abs(entityX - (cell.x() + seatOffset.x())) < SEAT_MATCH_TOLERANCE
                && Math.abs(entityZ - (cell.z() + seatOffset.z())) < SEAT_MATCH_TOLERANCE;
    }

    public static String hardSeatTag(int seatIndex, int position) {
        if (seatIndex < 0 || position < 0 || position >= 4) {
            throw new IllegalArgumentException("Invalid hard-seat position");
        }
        return "seats" + seatIndex + "," + position;
    }

    public static int readHardSeatTag(Set<String> tags, int seatIndex) {
        if (seatIndex < 0 || tags == null) return -1;
        for (int position = 0; position < 4; position++) {
            if (tags.contains(hardSeatTag(seatIndex, position))) return position;
        }
        return -1;
    }
}
