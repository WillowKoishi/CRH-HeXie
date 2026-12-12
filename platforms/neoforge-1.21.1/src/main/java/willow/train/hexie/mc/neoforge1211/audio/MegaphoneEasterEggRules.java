package willow.train.hexie.mc.neoforge1211.audio;

/**
 * Pure-Java interaction rules for the megaphone DF11G WillowTracker easter egg.
 * Kept free of Minecraft imports so headless unit tests exercise the exact production logic.
 */
public final class MegaphoneEasterEggRules {
    public static final int EVENT_RING = 0;
    public static final int EVENT_EASTER_EGG_START = 1;
    public static final int EVENT_EASTER_EGG_STOP = 2;

    public static final String DF11G_FRONT_ID = "hexie:df11g_front2";
    public static final String DF11G_COWCATCHER_ID = "hexie:df11g_cowcatcher";

    private MegaphoneEasterEggRules() {}

    public static boolean isTriggerItemId(String itemId) {
        return DF11G_FRONT_ID.equals(itemId) || DF11G_COWCATCHER_ID.equals(itemId);
    }

    /**
     * Resolves the megaphone block event for a right-click interaction:
     * <ul>
     *   <li>If already playing: any right-click (empty hand, DF11G item, block, or non-block item) stops playback.</li>
     *   <li>If idle with DF11G front/cowcatcher: starts easter egg playback.</li>
     *   <li>If idle with anything else: preserves original crossing ring behavior.</li>
     * </ul>
     */
    public static int resolveRightClickEvent(boolean currentlyPlaying, boolean triggerItemHeld) {
        if (currentlyPlaying) {
            return EVENT_EASTER_EGG_STOP;
        }
        return triggerItemHeld ? EVENT_EASTER_EGG_START : EVENT_RING;
    }
}
