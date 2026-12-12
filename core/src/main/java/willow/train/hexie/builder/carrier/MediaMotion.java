package willow.train.hexie.builder.carrier;

/** Pure presentation timing. Phase increases clockwise in texture space. */
public final class MediaMotion {
    public static final int FRAMES = 10;
    public static final long FLIP_MS = 1000;
    private static final double RAMP_MS = 1200;
    private static final double TURNS_PER_MS = 1.5 / 1000;
    private static final double SLIDE_MS = 360;

    private MediaMotion() {}

    public static double tableTurns(long elapsedMs) {
        double t = Math.max(0, elapsedMs);
        // Integrated linear acceleration, with continuous velocity at the end of the ramp.
        return TURNS_PER_MS * (t < RAMP_MS ? t * t / (2 * RAMP_MS) : t - RAMP_MS / 2);
    }

    public static int tableFrame(long elapsedMs) {
        return (int) ((long) (tableTurns(elapsedMs) * FRAMES) % FRAMES);
    }

    public static float slide(long elapsedMs) {
        double t = Math.max(0, Math.min(1, elapsedMs / SLIDE_MS));
        return (float) (t * t * (3 - 2 * t));
    }

    /** Fast start, brake over the final 400 ms. Finish on the idle sprite even on rapid re-flips. */
    public static int handFrame(long elapsedMs, int startFrame, boolean reversed) {
        if (elapsedMs >= FLIP_MS) return 0;
        double t = Math.max(0, elapsedMs) / (double) FLIP_MS;
        double progress = t < 0.6 ? t / 0.8 : 1 - (1 - t) * (1 - t) / 0.64;
        int travel = (reversed ? -2 : 2) * FRAMES;
        if (startFrame > FRAMES / 2) startFrame -= FRAMES;
        int delta = (int) (Math.abs(travel - startFrame) * progress);
        return Math.floorMod(startFrame + (reversed ? -delta : delta), FRAMES);
    }
}
