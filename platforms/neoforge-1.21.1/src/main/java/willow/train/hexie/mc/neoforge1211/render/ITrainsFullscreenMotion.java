package willow.train.hexie.mc.neoforge1211.render;

/** Screen-independent samples of the desktop slide, window bounds and layout dissolve. */
record ITrainsFullscreenMotion(float desktop, float expansion, float newLayout, boolean finished) {
    static ITrainsFullscreenMotion at(boolean entering, double seconds) {
        // The window expands faster than the desktop slides. On return, the two spaces
        // are already side by side when the shrinking window first uncovers them.
        double duration = entering ? .370 : .450;
        double window = ease(seconds / (entering ? duration : .390));
        double t = Math.clamp(seconds / duration, 0, 1);
        double slide = smoothStep(entering ? t : .5 + .5 * t);
        double fade = smoothStep(Math.clamp((seconds - .025) / .105, 0, 1));
        return new ITrainsFullscreenMotion((float) (entering ? slide : 1 - slide),
                (float) (entering ? window : 1 - window), (float) fade,
                seconds >= duration);
    }

    private static double smoothStep(double t) {
        return t * t * (3 - 2 * t);
    }

    // Invert the time coordinate of cubic-bezier(.22, .02, .10, 1).
    private static double ease(double x) {
        if (x <= 0 || x >= 1) return Math.clamp(x, 0, 1);
        double lo = 0, hi = 1;
        for (int i = 0; i < 16; i++) {
            double t = (lo + hi) * .5;
            double s = 1 - t;
            if (3 * s * t * (.22 * s + .10 * t) + t * t * t < x) lo = t;
            else hi = t;
        }
        double t = (lo + hi) * .5;
        return 3 * (1 - t) * t * (.02 * (1 - t) + t) + t * t * t;
    }
}
