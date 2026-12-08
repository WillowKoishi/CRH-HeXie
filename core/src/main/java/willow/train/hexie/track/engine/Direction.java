package willow.train.hexie.track.engine;

public enum Direction {
    FORWARD, BACKWARD;

    public Direction opposite() {
        return this == FORWARD ? BACKWARD : FORWARD;
    }
}
