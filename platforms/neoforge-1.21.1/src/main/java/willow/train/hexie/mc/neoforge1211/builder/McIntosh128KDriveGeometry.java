package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.core.Direction;

/**
 * Exact model-space geometry &amp; non-clipping animation math for {@code hexie:mcintosh128k}
 * derived from {@code art_assets/tools/mcintosh.bbmodel} / {@code mcintosh128k.obj}
 * ({@code facing=north}, front bezel facing {@code -Z}, {@code 0..1} block coordinates).
 */
public final class McIntosh128KDriveGeometry {
    // -------------------------------------------------------------------------
    // CRT screen face (2SaOQffx in mcintosh.bbmodel / lines 4897-4909 of mcintosh128k.obj)
    // -------------------------------------------------------------------------
    public static final double SCREEN_LEFT_X = 0.6718750;
    public static final double SCREEN_RIGHT_X = 0.1406250;
    public static final double SCREEN_TOP_Y = 0.9061644;
    public static final double SCREEN_BOT_Y = 0.5463419;
    public static final double SCREEN_TOP_Z = 0.2885850;
    public static final double SCREEN_BOT_Z = 0.2556600;

    /** Unit outward normal of the CRT screen face in {@code facing=north} space. */
    public static final double SCREEN_NORMAL_X = 0.0;
    public static final double SCREEN_NORMAL_Y = 0.0911228;
    public static final double SCREEN_NORMAL_Z = -0.9958397;

    /**
     * Tiny outward offset along the screen normal (0.0025 blocks = 0.04 px, well inside the 0.5 px
     * bezel recess) so the HeXie emissive screen quad never Z-fights with the backing mesh.
     */
    public static final double SCREEN_NORMAL_OFFSET = 0.0025;

    /** Normalized UV rectangle on {@code hexie:block/mcintosh128k} ({@code 64x64} bbmodel grid). */
    public static final double SCREEN_U_MIN = 28.0 / 64.0;
    public static final double SCREEN_U_MAX = 37.0 / 64.0;
    public static final double SCREEN_V_MIN = 0.0 / 64.0;
    public static final double SCREEN_V_MAX = 6.0 / 64.0;

    /** Center of the CRT screen quad in {@code facing=north} local block coords. */
    public static final double SCREEN_CENTER_X = 0.5 * (SCREEN_LEFT_X + SCREEN_RIGHT_X);
    public static final double SCREEN_CENTER_Y = 0.5 * (SCREEN_TOP_Y + SCREEN_BOT_Y);
    public static final double SCREEN_CENTER_Z = 0.5 * (SCREEN_TOP_Z + SCREEN_BOT_Z);

    /** Soft cyan point-light origin strictly in front of the CRT bezel ({@code z = 0.093 < 0.194}). */
    public static final double SCREEN_LIGHT_OFFSET = 0.18;
    public static final double SCREEN_LIGHT_LOCAL_X = SCREEN_CENTER_X + SCREEN_NORMAL_X * SCREEN_LIGHT_OFFSET;
    public static final double SCREEN_LIGHT_LOCAL_Y = SCREEN_CENTER_Y + SCREEN_NORMAL_Y * SCREEN_LIGHT_OFFSET;
    public static final double SCREEN_LIGHT_LOCAL_Z = SCREEN_CENTER_Z + SCREEN_NORMAL_Z * SCREEN_LIGHT_OFFSET;

    // -------------------------------------------------------------------------
    // Floppy drive slot opening (3D recessed channel in mcintosh.bbmodel)
    // -------------------------------------------------------------------------
    /** Exact mouth center of the 3.5" floppy slit at the front bezel ({@code facing=north}). */
    public static final double SLOT_MOUTH_X = 0.28125;
    public static final double SLOT_MOUTH_Y = 0.38405;
    public static final double SLOT_MOUTH_Z = 0.20953;

    /** Exact inner clearance dimensions of the full-width floppy slot channel in block units. */
    public static final double SLOT_INNER_WIDTH = 0.28125;      // 4.50 px
    public static final double SLOT_INNER_THICKNESS = 0.015625; // 0.25 px
    public static final double SLOT_INNER_DEPTH = 0.2500;       // 4.00 px

    /** Unit inward travel vector along the tilted floppy channel (into {@code +Z} chassis). */
    public static final double SLOT_INWARD_X = 0.0;
    public static final double SLOT_INWARD_Y = -0.09056;
    public static final double SLOT_INWARD_Z = 0.99589;

    /** Channel downward tilt angle (degrees) matching {@code atan2(-SLOT_INWARD_Y, SLOT_INWARD_Z)}. */
    public static final float SLOT_TILT_DEG = (float) Math.toDegrees(Math.atan2(-SLOT_INWARD_Y, SLOT_INWARD_Z));

    /**
     * Exact opaque sprite extent along rotated {@code -135 deg} axes for both
     * {@code harmony_floppy.png} and {@code harmony_magneto_optical_disc.png} (45°-diamond sprites).
     */
    public static final double RAW_ITEM_ROTATED_WIDTH = 0.8839;
    public static final double RAW_ITEM_ROTATED_LENGTH = 0.8839;
    /** Raw Minecraft {@code item/generated} thickness in {@code ItemDisplayContext.NONE} space. */
    public static final double RAW_ITEM_THICKNESS = 1.0 / 16.0;

    /**
     * Strict non-clipping scale factors:
     * <ul>
     *   <li>Width: {@code 0.8839 * 0.27 = 0.2387 <= 84.9%} of {@code 0.28125} slot width.</li>
     *   <li>Length: {@code 0.8839 * 0.27 = 0.2387 < 0.2500} slot depth (hides completely inside).</li>
     *   <li>Thickness: {@code 0.0625 * 0.16 = 0.0100 <= 64.0%} of {@code 0.015625} slot slit height.</li>
     * </ul>
     */
    public static final float DISC_SCALE_XY = 0.27f;
    public static final float DISC_SCALE_THICKNESS = 0.16f;

    /** Item-space Z rotation (degrees) aligning the 45°-diamond floppy shutter into {@code +Z} inward. */
    public static final float DISC_SPRITE_ALIGN_DEG = -135.0f;

    /** Animation durations (ms) matching the mechanical insert/eject motor sounds. */
    public static final long INSERT_DURATION_MS = 520L;
    public static final long EJECT_DURATION_MS = 520L;

    /** Travel endpoints along {@link #SLOT_INWARD_Z} relative to {@link #SLOT_MOUTH_Z}. */
    public static final double SLIDE_OUTSIDE_OFFSET = -0.155;
    public static final double SLIDE_SEATED_OFFSET = 0.125;

    public record MediaSlideSample(boolean visible, double slideAlongChannel, float scaleMultiplier) {
        public static final MediaSlideSample HIDDEN = new MediaSlideSample(false, 0.0, 0.0f);
    }

    private McIntosh128KDriveGeometry() {}

    /**
     * Samples the non-clipping slide distance (along the inward channel vector from mouth) and
     * uniform scale multiplier ({@code <= 1.0f} always!) for an insert or eject animation frame.
     */
    public static MediaSlideSample sampleMediaSlide(McIntosh128KBlockEntity.MediaAnimState state, float progress) {
        if (state == null || state == McIntosh128KBlockEntity.MediaAnimState.IDLE) {
            return MediaSlideSample.HIDDEN;
        }
        float p = Math.max(0.0f, Math.min(1.0f, progress));
        if (p >= 1.0f) {
            return MediaSlideSample.HIDDEN;
        }
        if (state == McIntosh128KBlockEntity.MediaAnimState.INSERTING) {
            if (p < 0.18f) {
                float t = smoothstep(p / 0.18f);
                double slide = lerp(-0.175, SLIDE_OUTSIDE_OFFSET, t);
                float scale = (float) lerp(0.82, 1.0, t);
                return new MediaSlideSample(true, slide, scale);
            }
            if (p < 0.86f) {
                float t = smoothstep((p - 0.18f) / 0.68f);
                double slide = lerp(SLIDE_OUTSIDE_OFFSET, 0.112, t);
                return new MediaSlideSample(true, slide, 1.0f);
            }
            // Final mechanical latch seating pull-in strictly inside the 0.25-deep slot.
            float t = smoothstep((p - 0.86f) / 0.14f);
            double slide = lerp(0.112, SLIDE_SEATED_OFFSET, t);
            return new MediaSlideSample(true, slide, 1.0f);
        } else {
            // EJECTING: motorized pop-out along the slot channel, then clean fade/retract outside bezel.
            if (p < 0.72f) {
                float t = easeOutCubic(p / 0.72f);
                double slide = lerp(SLIDE_SEATED_OFFSET, SLIDE_OUTSIDE_OFFSET, t);
                return new MediaSlideSample(true, slide, 1.0f);
            }
            float t = smoothstep((p - 0.72f) / 0.28f);
            double slide = lerp(SLIDE_OUTSIDE_OFFSET, -0.195, t);
            float scale = 1.0f - t;
            if (scale <= 0.01f) {
                return MediaSlideSample.HIDDEN;
            }
            return new MediaSlideSample(true, slide, scale);
        }
    }

    /**
     * Rotates a {@code facing=north} point {@code (x, z)} in {@code [0, 1]} block space around
     * block center {@code (0.5, 0.5)} to match {@code blockstates/mcintosh128k.json}
     * ({@code N=0, E=90 CW, S=180, W=270 CW}).
     */
    public static double rotatePointX(double x, double z, Direction facing) {
        return switch (facing) {
            case EAST -> 1.0 - z;
            case SOUTH -> 1.0 - x;
            case WEST -> z;
            default -> x;
        };
    }

    public static double rotatePointZ(double x, double z, Direction facing) {
        return switch (facing) {
            case EAST -> x;
            case SOUTH -> 1.0 - z;
            case WEST -> 1.0 - x;
            default -> z;
        };
    }

    /** Rotates a {@code facing=north} direction/normal vector {@code (nx, nz)} to match {@code facing}. */
    public static double rotateVectorX(double nx, double nz, Direction facing) {
        return switch (facing) {
            case EAST -> -nz;
            case SOUTH -> -nx;
            case WEST -> nz;
            default -> nx;
        };
    }

    public static double rotateVectorZ(double nx, double nz, Direction facing) {
        return switch (facing) {
            case EAST -> nx;
            case SOUTH -> -nz;
            case WEST -> -nx;
            default -> nz;
        };
    }

    /** Right-handed Y-axis rotation in degrees for {@code PoseStack} matching {@code facing}. */
    public static float facingYawDegrees(Direction facing) {
        return switch (facing) {
            case EAST -> -90.0f;
            case SOUTH -> 180.0f;
            case WEST -> 90.0f;
            default -> 0.0f;
        };
    }

    public static double renderedMaxWidth() {
        return RAW_ITEM_ROTATED_WIDTH * DISC_SCALE_XY;
    }

    public static double renderedMaxLength() {
        return RAW_ITEM_ROTATED_LENGTH * DISC_SCALE_XY;
    }

    public static double renderedMaxThickness() {
        return RAW_ITEM_THICKNESS * DISC_SCALE_THICKNESS;
    }

    private static float smoothstep(float t) {
        float c = Math.max(0.0f, Math.min(1.0f, t));
        return c * c * (3.0f - 2.0f * c);
    }

    private static float easeOutCubic(float t) {
        float inv = 1.0f - Math.max(0.0f, Math.min(1.0f, t));
        return 1.0f - inv * inv * inv;
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
