package willow.train.hexie.consist.model;

public enum CouplingFacing {
    NORTH,
    EAST,
    SOUTH,
    WEST;

    public CouplingFacing opposite() {
        return switch (this) {
            case NORTH -> SOUTH;
            case EAST -> WEST;
            case SOUTH -> NORTH;
            case WEST -> EAST;
        };
    }
}
