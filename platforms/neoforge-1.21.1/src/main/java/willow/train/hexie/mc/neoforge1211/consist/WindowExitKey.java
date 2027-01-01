package willow.train.hexie.mc.neoforge1211.consist;

/** The press belongs to the window until release, even if the view has already returned. */
final class WindowExitKey {
    private boolean keyboard;
    private boolean held;

    boolean press(boolean viewing) {
        keyboard = viewing;
        held = false;
        return keyboard;
    }

    boolean consume(boolean viewing, boolean down) {
        // Toggle sneak may be off while the physical key still generates repeats.
        held = down && (viewing || keyboard || held);
        return held;
    }

    void release() {
        keyboard = false;
        held = false;
    }
}
