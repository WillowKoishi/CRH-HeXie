package willow.train.hexie.mc.neoforge1211.audio;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jetbrains.annotations.Nullable;
import willow.music.tracker.api.RuntimeConfig;

/**
 * Client-side lifecycle manager for WillowTracker megaphone streaming instances.
 * Integrates with Minecraft's {@code SoundManager}, world logout, {@code SoundEngineLoadEvent},
 * and {@code F3+T} resource reload.
 */
public final class HexieWillowAudioManager {
    private static final HexieWillowAudioManager INSTANCE = new HexieWillowAudioManager();
    private static final AtomicInteger WORKER_ID = new AtomicInteger(1);

    private final WtkModuleRepository repository = new WtkModuleRepository();
    private final Map<BlockPos, MegaphoneWtkSoundInstance> activeSounds = new ConcurrentHashMap<>();
    private final ExecutorService audioRenderExecutor = Executors.newFixedThreadPool(
            2,
            runnable -> {
                Thread thread = new Thread(runnable, "HeXie-WillowAudio-" + WORKER_ID.getAndIncrement());
                thread.setDaemon(true);
                return thread;
            });

    private HexieWillowAudioManager() {}

    public static HexieWillowAudioManager instance() {
        return INSTANCE;
    }

    public static void install() {
        MegaphoneEasterEggAudioHooks.install(new MegaphoneEasterEggAudioHooks.Handler() {
            @Override
            public void play(BlockPos pos, ResourceLocation trackLocation) {
                INSTANCE.playAt(pos, trackLocation);
            }

            @Override
            public void stop(BlockPos pos) {
                INSTANCE.stopAt(pos);
            }
        });
    }

    public void playAt(BlockPos pos, ResourceLocation trackLocation) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        BlockPos immutable = pos.immutable();
        mc.execute(() -> {
            stopAtOnMainThread(mc, immutable);
            MegaphoneWtkSoundInstance[] holder = new MegaphoneWtkSoundInstance[1];
            MegaphoneWtkSoundInstance sound = new MegaphoneWtkSoundInstance(
                    immutable,
                    trackLocation,
                    repository,
                    audioRenderExecutor,
                    () -> activeSounds.remove(immutable, holder[0]));
            holder[0] = sound;
            activeSounds.put(immutable, sound);
            mc.getSoundManager().play(sound);
        });
    }

    public void stopAt(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        BlockPos immutable = pos.immutable();
        mc.execute(() -> stopAtOnMainThread(mc, immutable));
    }

    public void stopAll() {
        List<MegaphoneWtkSoundInstance> snapshot = new ArrayList<>(activeSounds.values());
        activeSounds.clear();
        Minecraft mc = Minecraft.getInstance();
        for (MegaphoneWtkSoundInstance sound : snapshot) {
            sound.stopPlayback();
            if (mc != null && mc.getSoundManager() != null) {
                mc.getSoundManager().stop(sound);
            }
        }
    }

    public void onSoundEngineLoaded() {
        stopAll();
        // SoundEngineLoadEvent also fires before the initial pack list is installed.
        // The resource listener warms that first load. Later device changes can change sample rate.
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.isGameLoadFinished()) prewarmDefaultTrack(mc.getResourceManager());
    }

    public void onResourceReload() {
        onResourceReload(null);
    }

    public void onResourceReload(@Nullable ResourceManager resourceManager) {
        stopAll();
        repository.clearCache();
        prewarmDefaultTrack(resourceManager);
    }

    public void prewarmDefaultTrack(@Nullable ResourceManager explicitResourceManager) {
        ResourceManager resourceManager = explicitResourceManager;
        if (resourceManager == null) {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return;
            resourceManager = mc.getResourceManager();
        }
        if (resourceManager == null) return;

        int sampleRate = MegaphoneWtkSoundInstance.detectOpenAlSampleRate();
        RuntimeConfig runtimeConfig = RuntimeConfig.builder()
                .sampleRate(sampleRate)
                .build();
        repository.loadAsync(
                resourceManager,
                MegaphoneEasterEggAudioHooks.ALLA_FIGARO_TRACK,
                runtimeConfig,
                audioRenderExecutor);
    }

    public void onLoggingOut() {
        stopAll();
    }

    public boolean isPlayingAt(BlockPos pos) {
        MegaphoneWtkSoundInstance sound = activeSounds.get(pos);
        return sound != null && !sound.isStopped();
    }

    private void stopAtOnMainThread(Minecraft mc, BlockPos pos) {
        MegaphoneWtkSoundInstance existing = activeSounds.remove(pos);
        if (existing != null) {
            existing.stopPlayback();
            mc.getSoundManager().stop(existing);
        }
    }
}
