package willow.train.hexie.mc.neoforge1211.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.HexieCore;

/**
 * Side-safe bridge connecting common {@code MegaphoneBlock} events to the client-only
 * WillowTracker audio playback runtime without loading client/OpenAL classes on dedicated servers.
 */
public final class MegaphoneEasterEggAudioHooks {
    public static final ResourceLocation ALLA_FIGARO_TRACK =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "music/alla_figaro.wtk");

    public interface Handler {
        void play(BlockPos pos, ResourceLocation trackLocation);

        void stop(BlockPos pos);
    }

    private static volatile Handler handler;

    private MegaphoneEasterEggAudioHooks() {}

    public static void install(Handler clientHandler) {
        handler = clientHandler;
    }

    public static void startEasterEgg(BlockPos pos) {
        Handler h = handler;
        if (h != null && pos != null) {
            h.play(pos.immutable(), ALLA_FIGARO_TRACK);
        }
    }

    public static void stopEasterEgg(BlockPos pos) {
        Handler h = handler;
        if (h != null && pos != null) {
            h.stop(pos.immutable());
        }
    }
}
