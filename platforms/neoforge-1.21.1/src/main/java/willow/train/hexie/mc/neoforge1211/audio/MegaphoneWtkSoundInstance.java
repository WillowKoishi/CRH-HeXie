package willow.train.hexie.mc.neoforge1211.audio;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.valueproviders.ConstantFloat;
import net.minecraft.world.level.Level;
import org.lwjgl.openal.ALC10;
import willow.music.tracker.api.CompiledModule;
import willow.music.tracker.api.RuntimeConfig;
import willow.music.tracker.api.TrackerEngine;
import willow.music.tracker.api.TrackerPlayer;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.station.NeoForgeStationRegistries;
import willow.train.hexie.station.facilities.StationFacilities;

/**
 * Positional streaming {@link AbstractTickableSoundInstance} modeled after TartaricAcid/NetMusic's
 * {@code NetMusicSound}:
 * <ul>
 *   <li>Routed through Minecraft's native {@link SoundSource#RECORDS} (Jukebox/Note Blocks) +
 *       {@link SoundSource#MASTER} buses.</li>
 *   <li>Uses {@link Attenuation#LINEAR} with a 64-block spatial falloff radius centered on the megaphone block
 *       while keeping {@code volume = 1.0F} so the Records slider scales linearly across 0%–100%.</li>
 *   <li>Overrides NeoForge's {@link #getStream} to decode/compile the {@code .wtk} and pre-render
 *       progressive startup buffers on a dedicated background audio executor so OpenAL's
 *       {@code Sound engine} thread never stalls during {@code attachBufferStream} or {@code updateStream}.</li>
 *   <li>Stops automatically if the megaphone block is removed, the chunk unloads, or the track finishes.</li>
 * </ul>
 */
public final class MegaphoneWtkSoundInstance extends AbstractTickableSoundInstance {
    public static final ResourceLocation SOUND_EVENT_ID =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "megaphone_wtk_stream");
    private static final SoundEvent SOUND_EVENT = SoundEvent.createVariableRangeEvent(SOUND_EVENT_ID);
    public static final int ATTENUATION_DISTANCE = 64;
    private static final int DEFAULT_SAMPLE_RATE = 48_000;
    private static final int NOTE_PARTICLE_INTERVAL_TICKS = 12;

    private final BlockPos pos;
    private final ResourceLocation trackLocation;
    private final WtkModuleRepository repository;
    private final Executor audioRenderExecutor;
    private final Runnable onStopped;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean stopCallbackFired = new AtomicBoolean(false);
    private volatile WillowTrackerAudioStream activeStream;
    private int tickCounter;

    public MegaphoneWtkSoundInstance(
            BlockPos pos,
            ResourceLocation trackLocation,
            WtkModuleRepository repository,
            Runnable onStopped) {
        this(pos, trackLocation, repository, Util.backgroundExecutor(), onStopped);
    }

    public MegaphoneWtkSoundInstance(
            BlockPos pos,
            ResourceLocation trackLocation,
            WtkModuleRepository repository,
            Executor audioRenderExecutor,
            Runnable onStopped) {
        super(SOUND_EVENT, SoundSource.RECORDS, SoundInstance.createUnseededRandom());
        this.pos = Objects.requireNonNull(pos, "pos").immutable();
        this.trackLocation = Objects.requireNonNull(trackLocation, "trackLocation");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.audioRenderExecutor = Objects.requireNonNull(audioRenderExecutor, "audioRenderExecutor");
        this.onStopped = onStopped;
        this.x = this.pos.getX() + 0.5D;
        this.y = this.pos.getY() + 0.5D;
        this.z = this.pos.getZ() + 0.5D;
        this.volume = 1.0F;
        this.pitch = 1.0F;
        this.attenuation = Attenuation.LINEAR;
        this.relative = false;
        this.looping = false;
    }

    public BlockPos pos() {
        return pos;
    }

    @Override
    public WeighedSoundEvents resolve(SoundManager soundManager) {
        Sound synthetic = new Sound(
                SOUND_EVENT_ID,
                ConstantFloat.of(1.0F),
                ConstantFloat.of(1.0F),
                1,
                Sound.Type.FILE,
                true,
                false,
                ATTENUATION_DISTANCE);
        WeighedSoundEvents weighed = new WeighedSoundEvents(SOUND_EVENT_ID, null);
        weighed.addSound(synthetic);
        this.sound = synthetic;
        return weighed;
    }

    @Override
    public CompletableFuture<AudioStream> getStream(
            SoundBufferLibrary soundBuffers,
            Sound sound,
            boolean looping) {
        if (isCancelledOrStopped()) {
            return CompletableFuture.completedFuture(WillowTrackerAudioStream.EMPTY);
        }
        Minecraft mc = Minecraft.getInstance();
        ResourceManager resourceManager = mc.getResourceManager();
        int sampleRate = detectOpenAlSampleRate();
        RuntimeConfig runtimeConfig = RuntimeConfig.builder()
                .sampleRate(sampleRate)
                .build();

        return CompletableFuture.supplyAsync(() -> {
            if (isCancelledOrStopped()) {
                return WillowTrackerAudioStream.EMPTY;
            }
            Optional<CompiledModule> compiledOpt = repository.loadBlocking(
                    resourceManager, trackLocation, runtimeConfig);
            if (compiledOpt.isEmpty() || isCancelledOrStopped()) {
                stopPlayback();
                return WillowTrackerAudioStream.EMPTY;
            }
            TrackerPlayer player = TrackerEngine.create(compiledOpt.get(), runtimeConfig);
            WillowTrackerAudioStream stream = new WillowTrackerAudioStream(player, false, audioRenderExecutor);
            this.activeStream = stream;
            if (isCancelledOrStopped()) {
                this.activeStream = null;
                stream.close();
                return WillowTrackerAudioStream.EMPTY;
            }
            stream.prefillInitialBuffers(this::isCancelledOrStopped);
            if (isCancelledOrStopped()) {
                this.activeStream = null;
                stream.close();
                return WillowTrackerAudioStream.EMPTY;
            }
            return stream;
        }, audioRenderExecutor);
    }

    @Override
    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null
                || !level.isLoaded(pos)
                || !level.getBlockState(pos).is(NeoForgeStationRegistries.MEGAPHONE.get())) {
            stopPlayback();
            return;
        }
        WillowTrackerAudioStream stream = this.activeStream;
        if (stream != null && stream.isFinished()) {
            stopPlayback();
            return;
        }
        // Prevent vanilla background music from overlapping with megaphone playback.
        mc.getMusicManager().stopPlaying();

        if (++tickCounter % NOTE_PARTICLE_INTERVAL_TICKS == 0) {
            double hue = ((tickCounter / NOTE_PARTICLE_INTERVAL_TICKS) % 24) / 24.0D;
            level.addParticle(
                    ParticleTypes.NOTE,
                    pos.getX() + StationFacilities.MegaphoneController.NOTE_PARTICLE_OFFSET_X,
                    pos.getY() + StationFacilities.MegaphoneController.NOTE_PARTICLE_OFFSET_Y,
                    pos.getZ() + StationFacilities.MegaphoneController.NOTE_PARTICLE_OFFSET_Z,
                    hue,
                    0.0D,
                    0.0D);
        }
    }

    public void stopPlayback() {
        cancelled.set(true);
        this.stop();
        WillowTrackerAudioStream stream = this.activeStream;
        this.activeStream = null;
        if (stream != null) {
            stream.close();
        }
        if (stopCallbackFired.compareAndSet(false, true) && onStopped != null) {
            onStopped.run();
        }
    }

    private boolean isCancelledOrStopped() {
        return cancelled.get() || this.isStopped();
    }

    static int detectOpenAlSampleRate() {
        try {
            long ctx = ALC10.alcGetCurrentContext();
            if (ctx != 0L) {
                long device = ALC10.alcGetContextsDevice(ctx);
                if (device != 0L) {
                    int freq = ALC10.alcGetInteger(device, ALC10.ALC_FREQUENCY);
                    if (freq >= 8_000 && freq <= 192_000) {
                        return freq;
                    }
                }
            }
        } catch (Throwable ignored) {
            // Fall back to 48 kHz if ALC frequency query is unavailable.
        }
        return DEFAULT_SAMPLE_RATE;
    }
}
