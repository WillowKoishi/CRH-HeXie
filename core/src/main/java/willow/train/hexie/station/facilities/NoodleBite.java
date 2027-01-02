package willow.train.hexie.station.facilities;

/** Upward travel shortens a 30 tick bite to as little as 12 ticks. */
public final class NoodleBite {
    private int ticks, lift;

    public void raise(int steps) { lift = Math.min(18, lift+steps); }
    public boolean tick() { return ++ticks + lift >= 30; }

    public float progress() { return Math.min(1, (ticks+lift)/30f); }
}
