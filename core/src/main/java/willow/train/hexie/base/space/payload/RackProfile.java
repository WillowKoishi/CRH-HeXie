package willow.train.hexie.base.space.payload;

import willow.train.hexie.base.spatial.model.AABB;

/**
 * Top of a shelf, measured horizontally from its wall mounting line towards the aisle.
 * Depth is in metres, angle in degrees, and bend is the fraction that stays level.
 * The wall edge is always at local (y=.5, z=1) so changing depth never moves the mount.
 */
public record RackProfile(float depth, float angle, float bend) {
    public static final RackProfile STANDARD = new RackProfile(.480f, 5f, 0f);
    public static final RackProfile DUPLEX = new RackProfile(.450f, 10f, .45f);
    public static final RackProfile FLAT = new RackProfile(.480f, 0f, 0f);
    public static final double DECK = .5;
    // The original 25-series frame has a two-pixel mounting rail, a half-pixel
    // grating, and two small hooks. Match its section to the scaled carriage.
    public static final double UNIT_Y = 1.0 / 32;
    public static final double THICKNESS = 2.03492 * UNIT_Y;
    public static final double LIP = .25 * UNIT_Y;

    public RackProfile {
        depth = PayloadUtil.clampFinite(depth, .20f, .80f, .480f);
        angle = PayloadUtil.clampFinite(angle, 0f, 18f, 5f);
        bend = PayloadUtil.clampFinite(bend, 0f, 1f, 0f);
    }

    public double rise(double fromWall) {
        return Math.max(0, Math.min(depth, fromWall) - depth * (double) bend)
                * Math.tan(Math.toRadians(angle));
    }

    public AABB bounds() {
        return new AABB(0, DECK - .097, 1 - depth, 1, DECK + rise(depth) + LIP, 1);
    }
}
