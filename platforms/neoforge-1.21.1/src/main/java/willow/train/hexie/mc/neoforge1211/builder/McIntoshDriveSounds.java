package willow.train.hexie.mc.neoforge1211.builder;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * Sound event registry and playback helpers for {@link McIntosh128KBlock}'s 3.5" floppy drive and
 * magneto-optical (MO) drive mechanics (synchronous spindle motor spin-up/down, motorized auto-eject
 * gear train, and randomized stepper-motor head/sled seek pulses).
 */
public final class McIntoshDriveSounds {
    public static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(Registries.SOUND_EVENT, HexieCore.MOD_ID);

    public static final DeferredHolder<SoundEvent, SoundEvent> FLOPPY_INSERT =
            registerSound("builder.mcintosh_floppy_insert");
    public static final DeferredHolder<SoundEvent, SoundEvent> FLOPPY_EJECT =
            registerSound("builder.mcintosh_floppy_eject");
    public static final DeferredHolder<SoundEvent, SoundEvent> FLOPPY_STEPPER =
            registerSound("builder.mcintosh_floppy_stepper");

    public static final DeferredHolder<SoundEvent, SoundEvent> OPTICAL_INSERT =
            registerSound("builder.mcintosh_optical_insert");
    public static final DeferredHolder<SoundEvent, SoundEvent> OPTICAL_EJECT =
            registerSound("builder.mcintosh_optical_eject");
    public static final DeferredHolder<SoundEvent, SoundEvent> OPTICAL_STEPPER =
            registerSound("builder.mcintosh_optical_stepper");

    private static final float WORLD_INSERT_VOLUME = 0.72f;
    private static final float WORLD_EJECT_VOLUME = 0.74f;
    private static final float WORLD_STEPPER_VOLUME_MIN = 0.64f;
    private static final float WORLD_STEPPER_VOLUME_MAX = 0.76f;

    private static final float UI_INSERT_VOLUME = 0.50f;
    private static final float UI_EJECT_VOLUME = 0.52f;
    private static final float UI_STEPPER_VOLUME_MIN = 0.44f;
    private static final float UI_STEPPER_VOLUME_MAX = 0.54f;

    private static final float INSERT_EJECT_PITCH_MIN = 0.97f;
    private static final float INSERT_EJECT_PITCH_MAX = 1.03f;
    private static final float STEPPER_PITCH_MIN = 0.94f;
    private static final float STEPPER_PITCH_MAX = 1.07f;

    private McIntoshDriveSounds() {}

    private static DeferredHolder<SoundEvent, SoundEvent> registerSound(String path) {
        return SOUNDS.register(path, () -> SoundEvent.createVariableRangeEvent(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, path)));
    }

    public static void register(IEventBus modBus) {
        Objects.requireNonNull(modBus, "modBus");
        SOUNDS.register(modBus);
    }

    /** Resolves the {@link StorageMediaRef.MediaKind} for a media stack, defaulting to {@code FLOPPY}. */
    public static StorageMediaRef.MediaKind resolveMediaKind(@Nullable ItemStack stack) {
        if (stack != null && !stack.isEmpty() && stack.getItem() instanceof HarmonyMediaItem mediaItem) {
            return mediaItem.mediaKind();
        }
        return StorageMediaRef.MediaKind.FLOPPY;
    }

    public static SoundEvent insertEvent(@Nullable StorageMediaRef.MediaKind kind) {
        return isOptical(kind) ? OPTICAL_INSERT.get() : FLOPPY_INSERT.get();
    }

    public static SoundEvent ejectEvent(@Nullable StorageMediaRef.MediaKind kind) {
        return isOptical(kind) ? OPTICAL_EJECT.get() : FLOPPY_EJECT.get();
    }

    public static SoundEvent stepperEvent(@Nullable StorageMediaRef.MediaKind kind) {
        return isOptical(kind) ? OPTICAL_STEPPER.get() : FLOPPY_STEPPER.get();
    }

    /**
     * Plays the drive insertion + synchronous spindle spin-up sound at the workstation block position.
     * Safe to call on server (broadcasts to nearby players) or client (plays locally).
     */
    public static void playInsert(@Nullable Level level, @Nullable BlockPos pos,
                                  @Nullable StorageMediaRef.MediaKind kind) {
        if (level == null || pos == null) return;
        float pitch = randomRange(level.getRandom(), INSERT_EJECT_PITCH_MIN, INSERT_EJECT_PITCH_MAX);
        playWorld(level, pos, insertEvent(kind), WORLD_INSERT_VOLUME, pitch);
    }

    /**
     * Plays the drive eject (motorized floppy auto-eject / optical spindle spin-down &amp; tray click)
     * sound at the workstation block position.
     */
    public static void playEject(@Nullable Level level, @Nullable BlockPos pos,
                                 @Nullable StorageMediaRef.MediaKind kind) {
        if (level == null || pos == null) return;
        float pitch = randomRange(level.getRandom(), INSERT_EJECT_PITCH_MIN, INSERT_EJECT_PITCH_MAX);
        playWorld(level, pos, ejectEvent(kind), WORLD_EJECT_VOLUME, pitch);
    }

    /**
     * Plays a randomized stepper-motor head/sled seek burst at the workstation block position.
     * Combines multiple randomized {@code sounds.json} variants with subtle pitch and volume jitter
     * so consecutive reads, writes, exports, and imports never sound repetitive.
     */
    public static void playStepperSeek(@Nullable Level level, @Nullable BlockPos pos,
                                       @Nullable StorageMediaRef.MediaKind kind) {
        if (level == null || pos == null) return;
        RandomSource rng = level.getRandom();
        float volume = randomRange(rng, WORLD_STEPPER_VOLUME_MIN, WORLD_STEPPER_VOLUME_MAX);
        float pitch = randomRange(rng, STEPPER_PITCH_MIN, STEPPER_PITCH_MAX);
        playWorld(level, pos, stepperEvent(kind), volume, pitch);
    }

    /** Client-only UI sound for media insertion (use only when server world playback is not already triggered). */
    public static void playUiInsert(@Nullable StorageMediaRef.MediaKind kind) {
        if (FMLEnvironment.dist != Dist.CLIENT) return;
        float pitch = randomRange(INSERT_EJECT_PITCH_MIN, INSERT_EJECT_PITCH_MAX);
        ClientUi.play(insertEvent(kind), pitch, UI_INSERT_VOLUME);
    }

    /** Client-only UI sound for media ejection (use only when server world playback is not already triggered). */
    public static void playUiEject(@Nullable StorageMediaRef.MediaKind kind) {
        if (FMLEnvironment.dist != Dist.CLIENT) return;
        float pitch = randomRange(INSERT_EJECT_PITCH_MIN, INSERT_EJECT_PITCH_MAX);
        ClientUi.play(ejectEvent(kind), pitch, UI_EJECT_VOLUME);
    }

    /**
     * Client-only UI sound for randomized stepper-motor head/sled seek bursts (e.g. browsing local
     * blueprints or loading previews in {@code McIntosh128KScreen}).
     */
    public static void playUiStepperSeek(@Nullable StorageMediaRef.MediaKind kind) {
        if (FMLEnvironment.dist != Dist.CLIENT) return;
        float volume = randomRange(UI_STEPPER_VOLUME_MIN, UI_STEPPER_VOLUME_MAX);
        float pitch = randomRange(STEPPER_PITCH_MIN, STEPPER_PITCH_MAX);
        ClientUi.play(stepperEvent(kind), pitch, volume);
    }

    private static boolean isOptical(@Nullable StorageMediaRef.MediaKind kind) {
        return kind == StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC;
    }

    private static void playWorld(Level level, BlockPos pos, SoundEvent sound, float volume, float pitch) {
        if (level.isClientSide) {
            level.playLocalSound(
                    pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    sound, SoundSource.BLOCKS, volume, pitch, false);
        } else {
            level.playSound(null, pos, sound, SoundSource.BLOCKS, volume, pitch);
        }
    }

    private static float randomRange(RandomSource rng, float min, float max) {
        return min + rng.nextFloat() * (max - min);
    }

    private static float randomRange(float min, float max) {
        return min + ThreadLocalRandom.current().nextFloat() * (max - min);
    }

    private static final class ClientUi {
        private static void play(SoundEvent sound, float pitch, float volume) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getSoundManager() != null) {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
            }
        }
    }
}
