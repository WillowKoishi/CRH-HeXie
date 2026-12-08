package willow.train.hexie.station.facilities;

import java.util.List;
import java.util.Objects;

/**
 * Z10 station facilities: electric fence wall variants (Harmony Wrench cycled — zero {@code create:wrench}),
 * electric fence door sliding kinematics ({@code STEP = 0.005f}), loudspeaker (大喇叭) 24-tick redstone ringing
 * with ZERO manual right-click cooldown (verbatim {@code H:\hexie} Turn 94–98), turnstile gate timing (60 ticks),
 * and Chinese railway dining meal ({@code hexie:train_diet_1}) + {@code hexie:noodle_smell} effect constants.
 */
public final class StationFacilities {
    /** Number of {@code electric_fence_wall_block} {@code TYPE} variants ({@code 0..2}). */
    public static final int ELECTRIC_FENCE_WALL_VARIANT_COUNT = 3;

    /** Turnstile open duration in 20 Hz server ticks (verbatim {@code FacilityBlockInteract}: {@code 60}). */
    public static final int TURNSTILE_OPEN_TICKS = 60;
    public static final float TURNSTILE_BEEP_VOLUME = 1.0f;
    public static final float TURNSTILE_BEEP_PITCH = 1.0f;
    public static final float TURNSTILE_DOOR_SOUND_VOLUME = 1.0f;
    public static final float TURNSTILE_DOOR_SOUND_PITCH = 1.0f;
    /** Number of China Railway turnstile ({@code turns_b_block}) {@code HINGE} variants ({@code 0..2}). */
    public static final int TURNSTILE_CR_HINGE_COUNT = 3;

    private StationFacilities() {}

    /** Cycles electric fence wall variant type {@code 0..2} (replaces legacy {@code create:wrench} coupling). */
    public static int cycleElectricFenceWallType(int currentType, boolean reverse) {
        int clamped = Math.max(0, Math.min(ELECTRIC_FENCE_WALL_VARIANT_COUNT - 1, currentType));
        return reverse
                ? (clamped + ELECTRIC_FENCE_WALL_VARIANT_COUNT - 1) % ELECTRIC_FENCE_WALL_VARIANT_COUNT
                : (clamped + 1) % ELECTRIC_FENCE_WALL_VARIANT_COUNT;
    }

    /** Cycles China Railway turnstile {@code HINGE} variant {@code 0 -> 1 -> 2 -> 0} matching {@code TurnstileCRBlock.nextHinge}. */
    public static int cycleTurnstileCrHinge(int currentHinge) {
        int clamped = Math.max(0, Math.min(TURNSTILE_CR_HINGE_COUNT - 1, currentHinge));
        return (clamped + 1) % TURNSTILE_CR_HINGE_COUNT;
    }

    /** Sliding kinematics for {@code electric_fence_door_block} matching original {@code ElectricFenceDoorRenderer} &amp; {@code ElectricFenceDoorEntity}. */
    public static final class ElectricFenceDoorAnimator {
        public static final float MIN_OFFSET = 0.0f;
        public static final float MAX_OFFSET = 0.80f;
        public static final float STEP = 0.005f;

        private ElectricFenceDoorAnimator() {}

        public static float step(float currentOffset, boolean open) {
            if (open) {
                return currentOffset < MAX_OFFSET ? Math.min(MAX_OFFSET, currentOffset + STEP) : MAX_OFFSET;
            }
            return currentOffset > MIN_OFFSET ? Math.max(MIN_OFFSET, currentOffset - STEP) : MIN_OFFSET;
        }
    }

    /**
     * Loudspeaker (大喇叭) controller matching original {@code MegaphoneBlock} &amp; {@code MegaphoneBlockEntity} verbatim:
     * 24-tick redstone ring interval, {@code 10.0f} volume, {@code 1.0f} pitch, {@code NOTE} particle at
     * {@code (x + 0.5, y + 1.2, z + 0.5)} with color {@code 1.0 / 24.0}, and ZERO manual right-click cooldown.
     */
    public static final class MegaphoneController {
        public static final int REDSTONE_RING_INTERVAL_TICKS = 24;
        /** Manual right-click ringing has ZERO cooldown (verbatim {@code MegaphoneBlock} / Override #1). */
        public static final int MANUAL_RING_COOLDOWN_TICKS = 0;
        public static final float RING_SOUND_VOLUME = 10.0f;
        public static final float RING_SOUND_PITCH = 1.0f;
        public static final double NOTE_PARTICLE_OFFSET_X = 0.5d;
        public static final double NOTE_PARTICLE_OFFSET_Y = 1.2d;
        public static final double NOTE_PARTICLE_OFFSET_Z = 0.5d;
        public static final double NOTE_PARTICLE_COLOR = 1.0d / 24.0d;

        private int redstoneTimer = 0;

        /** Advances one server tick; returns true when redstone power should emit a {@code crossing_ringing} sound. */
        public boolean tickRedstone(boolean powered) {
            redstoneTimer--;
            if (redstoneTimer <= 0) {
                redstoneTimer = REDSTONE_RING_INTERVAL_TICKS;
                return powered;
            }
            return false;
        }

        public int redstoneTimer() { return redstoneTimer; }
    }

    /** Real HeXie dining item specification matching {@code DietInit} + {@code EffectInit} + {@code InstantNoodlesEffect}. */
    public record TrainMealSpec(
            String itemId,
            int nutrition,
            float saturationModifier,
            boolean alwaysEdible,
            int hungerDurationTicks,
            int confusionDurationTicks,
            int noodleSmellDurationTicks
    ) {
        public TrainMealSpec {
            Objects.requireNonNull(itemId, "itemId");
            if (nutrition <= 0 || !Float.isFinite(saturationModifier) || saturationModifier < 0f) {
                throw new IllegalArgumentException("Invalid TrainMealSpec");
            }
        }
    }

    public static final String TRAIN_DIET_1_TOOLTIP_KEY = "item.hexie.train_diet_1.tooltip";
    public static final float TRAIN_DIET_EFFECT_PROBABILITY = 1.0f;
    public static final int TRAIN_DIET_EFFECT_AMPLIFIER = 0;

    public static final String NOODLE_SMELL_EFFECT_ID = "hexie:noodle_smell";
    public static final int NOODLE_SMELL_EFFECT_COLOR = 14723418;
    public static final float NOODLE_SMELL_EXHAUSTION_PER_LEVEL = -0.05f;

    /** Exact per-tick food exhaustion delta matching {@code InstantNoodlesEffect.applyEffectTick}. */
    public static float noodleSmellExhaustionDelta(int amplifier) {
        return NOODLE_SMELL_EXHAUSTION_PER_LEVEL * (amplifier + 1);
    }

    public static final TrainMealSpec TRAIN_DIET_1 = new TrainMealSpec(
            "hexie:train_diet_1", 4, 2.5f, true, 1000, 1000, 2000);

    public static final List<TrainMealSpec> BUILTIN_MEALS = List.of(TRAIN_DIET_1);
}
