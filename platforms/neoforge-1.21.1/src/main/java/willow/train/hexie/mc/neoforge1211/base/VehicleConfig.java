package willow.train.hexie.mc.neoforge1211.base;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Verbatim port of original {@code H:\hexie} {@code VehicleConfig}: world/server gameplay tuning. */
public final class VehicleConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.DoubleValue ACCELERATION_MULTIPLIER;
    public static final ModConfigSpec.DoubleValue BRAKING_MULTIPLIER;
    public static final ModConfigSpec.DoubleValue LINE_POWER_MULTIPLIER;
    public static final ModConfigSpec.BooleanValue HUNTING_ENABLED;
    public static final ModConfigSpec.DoubleValue HUNTING_INTENSITY;
    public static final ModConfigSpec.DoubleValue HUNTING_FALLBACK_SPEED_KMH;
    public static final ModConfigSpec.DoubleValue HUNTING_CAMERA_INTENSITY;

    static {
        var builder = new ModConfigSpec.Builder();
        builder.push("vehicle");
        ACCELERATION_MULTIPLIER = builder.comment("Powered motion multiplier. 2 doubles net acceleration without raising the force-balance top speed. Coasting is unchanged.")
                .defineInRange("accelerationMultiplier", 1.0, .1, 10.0);
        BRAKING_MULTIPLIER = builder.comment("Braking motion multiplier. 2 doubles deceleration at the same speed and brake input. Coasting is unchanged.")
                .defineInRange("brakingMultiplier", 1.0, .1, 10.0);
        LINE_POWER_MULTIPLIER = builder.comment("Wheel power multiplier for motor-equipped carriages on live catenary. Off wire, wheel power remains at 1x. Starting tractive force is unchanged.")
                .defineInRange("linePowerMultiplier", 1.5, 1.0, 4.0);
        HUNTING_ENABLED = builder.comment("Animate consist suspension, low-speed wandering, start/brake sway and coupling impacts without changing rail physics.")
                .define("huntingEnabled", true);
        HUNTING_INTENSITY = builder.comment("Suspension presentation amplitude. 1 uses the standard presets; high-speed hunting grows from 50% to 100% of the consist reference speed. 0 disables all suspension motion.")
                .defineInRange("huntingIntensity", 1.0, 0.0, 2.0);
        HUNTING_FALLBACK_SPEED_KMH = builder.comment("Animation reference speed for unpowered consists or profiles without a finite force-balance top speed.")
                .defineInRange("huntingFallbackSpeedKmh", 160.0, 10.0, 600.0);
        HUNTING_CAMERA_INTENSITY = builder.comment("Camera rotation following the hunting presentation, independent of the exterior amplitude.")
                .defineInRange("huntingCameraIntensity", .65, 0.0, 1.0);
        builder.pop();
        SPEC = builder.build();
    }

    private VehicleConfig() {}
}
