package willow.train.hexie.mc.neoforge1211.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import willow.music.tracker.api.CompiledModule;
import willow.music.tracker.api.RuntimeConfig;
import willow.music.tracker.api.TrackerCompiler;
import willow.music.tracker.api.TrackerEngine;
import willow.music.tracker.api.TrackerPlayer;
import willow.music.tracker.codec.WtkCodec;
import willow.music.tracker.core.sequencer.ModuleData;

class WillowTrackerMegaphoneEasterEggTest {

    @Test
    void bundledAllaFigaroWtkDecodesCompilesAndRendersMonoPcm() throws Exception {
        byte[] wtkBytes;
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream("assets/hexie/music/alla_figaro.wtk")) {
            assertNotNull(in, "Bundled assets/hexie/music/alla_figaro.wtk must be present on classpath");
            wtkBytes = in.readAllBytes();
        }
        assertTrue(wtkBytes.length > 0);
        assertTrue(WtkCodec.hasBusEffectsChunk(wtkBytes), "Alla Figaro WTK should be self-contained with BFX1");

        RuntimeConfig cfg = RuntimeConfig.builder().sampleRate(48_000).build();
        ModuleData module = WtkCodec.decode(wtkBytes);
        assertTrue(module.loopEnabled(), "Alla Figaro WTK should loop until stopped");
        CompiledModule compiled = TrackerCompiler.compile(module, cfg);

        TrackerPlayer player = TrackerEngine.create(compiled, cfg);
        try (WillowTrackerPcmRenderer renderer = new WillowTrackerPcmRenderer(player, false)) {
            assertEquals(48_000, renderer.sampleRate());
            assertEquals(1, renderer.channels(), "Positional megaphone stream must downmix to mono for OpenAL attenuation");
            assertEquals(2, renderer.bytesPerFrame());

            int frames = 48_000;
            ByteBuffer buf = ByteBuffer.allocateDirect(frames * renderer.bytesPerFrame())
                    .order(ByteOrder.nativeOrder());
            int written = renderer.renderInto(buf, frames);
            assertEquals(frames, written);
            buf.flip();

            int maxAbs = 0;
            while (buf.remaining() >= 2) {
                int sample = Math.abs((int) buf.getShort());
                if (sample > maxAbs) maxAbs = sample;
            }
            assertTrue(maxAbs > 500, "Rendered PCM should contain audible non-zero audio, peak=" + maxAbs);
            assertFalse(renderer.isFinished());

            renderer.close();
            assertTrue(renderer.isFinished());
            buf.clear();
            assertEquals(0, renderer.renderInto(buf, 1024));
        }
    }

    @Test
    void floatToPcm16ClampsAndHandlesNonFinite() {
        assertEquals(0, WillowTrackerPcmRenderer.floatToPcm16(0.0f));
        assertEquals(32767, WillowTrackerPcmRenderer.floatToPcm16(1.0f));
        assertEquals(-32767, WillowTrackerPcmRenderer.floatToPcm16(-1.0f));
        assertEquals(32767, WillowTrackerPcmRenderer.floatToPcm16(5.0f));
        assertEquals(-32767, WillowTrackerPcmRenderer.floatToPcm16(-5.0f));
        assertEquals(0, WillowTrackerPcmRenderer.floatToPcm16(Float.NaN));
        assertEquals(0, WillowTrackerPcmRenderer.floatToPcm16(Float.POSITIVE_INFINITY));
        assertEquals(0, WillowTrackerPcmRenderer.floatToPcm16(Float.NEGATIVE_INFINITY));
    }

    @Test
    void megaphoneEasterEggInteractionRules() {
        assertTrue(MegaphoneEasterEggRules.isTriggerItemId("hexie:df11g_front2"));
        assertTrue(MegaphoneEasterEggRules.isTriggerItemId("hexie:df11g_cowcatcher"));
        assertFalse(MegaphoneEasterEggRules.isTriggerItemId("hexie:megaphone"));
        assertFalse(MegaphoneEasterEggRules.isTriggerItemId("minecraft:stone"));

        // Idle + DF11G trigger item -> start easter egg
        assertEquals(MegaphoneEasterEggRules.EVENT_EASTER_EGG_START,
                MegaphoneEasterEggRules.resolveRightClickEvent(false, true));
        // Idle + empty hand / other item -> preserve original crossing ring
        assertEquals(MegaphoneEasterEggRules.EVENT_RING,
                MegaphoneEasterEggRules.resolveRightClickEvent(false, false));
        // Playing + DF11G trigger item -> stop easter egg
        assertEquals(MegaphoneEasterEggRules.EVENT_EASTER_EGG_STOP,
                MegaphoneEasterEggRules.resolveRightClickEvent(true, true));
        // Playing + empty hand / block / non-block item -> stop easter egg
        assertEquals(MegaphoneEasterEggRules.EVENT_EASTER_EGG_STOP,
                MegaphoneEasterEggRules.resolveRightClickEvent(true, false));
    }

    @Test
    void concurrentCloseIsSafeAndIdempotent() throws Exception {
        byte[] wtkBytes;
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream("assets/hexie/music/alla_figaro.wtk")) {
            assertNotNull(in);
            wtkBytes = in.readAllBytes();
        }
        RuntimeConfig cfg = RuntimeConfig.builder().sampleRate(48_000).build();
        CompiledModule compiled = TrackerCompiler.compile(WtkCodec.decode(wtkBytes), cfg);
        WillowTrackerPcmRenderer renderer = new WillowTrackerPcmRenderer(
                TrackerEngine.create(compiled, cfg), false);

        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch latch = new CountDownLatch(4);
        try {
            for (int i = 0; i < 4; i++) {
                pool.submit(() -> {
                    try {
                        renderer.close();
                    } finally {
                        latch.countDown();
                    }
                });
            }
            assertTrue(latch.await(5, TimeUnit.SECONDS));
            assertTrue(renderer.isFinished());
            ByteBuffer buf = ByteBuffer.allocateDirect(2048).order(ByteOrder.nativeOrder());
            assertEquals(0, renderer.renderInto(buf, 1024));
        } finally {
            pool.shutdownNow();
        }
    }
}
