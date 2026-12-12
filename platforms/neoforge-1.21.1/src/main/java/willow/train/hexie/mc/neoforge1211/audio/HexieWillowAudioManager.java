package willow.train.hexie.mc.neoforge1211.audio;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

/**
 * Client-side lifecycle manager for WillowTracker megaphone streaming instances.
 * Integrates with Minecraft's {@code SoundManager}, world logout, and {@code F3+T} resource reload.
 */
public final class HexieWillowAudioManager {
    private static final HexieWillowAudioManager INSTANCE = new HexieWillowAudioManager();

    private final WtkModuleRepository repository = new WtkModuleRepository();
    private final Map<BlockPos, MegaphoneWtkSoundInstance> activeSounds = new ConcurrentHashMap<>();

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

    public void onResourceReload() {
        stopAll();
        repository.clearCache();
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
