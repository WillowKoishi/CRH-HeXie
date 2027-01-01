package willow.train.hexie.mc.neoforge1211.consist;

public final class WindowExitKeyChecks {
    public static void run() {
        var key = new WindowExitKey();
        assert !key.consume(false, true) : "ordinary seat dismount";
        assert !key.consume(true, false) : "view stays active without sneak";
        assert key.press(true) : "a tap can exit before the next movement tick";
        assert key.consume(true, true) : "sneak exits the window";
        for (int tick = 0; tick < 40; tick++) {
            assert key.consume(false, true) : "holding after camera return must not dismount";
        }
        key.release();
        assert !key.consume(false, true) : "next press dismounts even between two movement ticks";
        assert key.press(true);
        assert !key.consume(false, false) : "toggle cleared on press";
        assert key.consume(false, true) : "physical key repeat still belongs to the window";
        key.release();
        assert !key.press(false);
        assert key.consume(true, true);
        assert !key.consume(false, false) : "input release also clears the latch";
        assert !key.consume(false, true) : "next press after a non-keyboard release";
    }
}
