package willow.train.hexie.builder;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static willow.train.hexie.builder.carrier.MediaMotion.*;

class MediaMotionTest {
    @Test void driveRampsThenCoastsAndShutterStops() {
        assertEquals(0, tableTurns(0));
        double previous = 0;
        for (int t = 100; t <= 1200; t += 100) {
            double step = tableTurns(t) - tableTurns(t - 100);
            assertTrue(step > previous);
            previous = step;
        }
        assertEquals(3.0, tableTurns(2200) - tableTurns(1200), 1e-9);
        assertEquals(3.0, tableTurns(6200) - tableTurns(5200), 1e-9);
        assertEquals(0, slide(0));
        assertEquals(0.5f, slide(180));
        assertEquals(1, slide(360));
        assertEquals(1, slide(10000));
    }

    @Test void reflectionTracksYawAcrossBothSeams() {
        assertEquals(0, reflectionFrame(0));
        assertEquals(0, reflectionFrame(-1));
        assertEquals(0, reflectionFrame(359));
        assertEquals(5, reflectionFrame(179));
        assertEquals(5, reflectionFrame(-179));
        for (int i = -30; i <= 30; i++) {
            assertEquals(Math.floorMod(i, 10), reflectionFrame(i * 36));
            assertEquals(Math.floorMod(i, 10), reflectionFrame(i * 36 + 17));
            assertEquals(Math.floorMod(i, 10), reflectionFrame(i * 36 - 17));
        }
    }

    @Test void fourTurnsInOneSecondInBothDirections() {
        for (boolean reverse : new boolean[]{false, true}) {
            int previous = 0, steps = 0;
            for (int t = 0; t <= 1000; t++) {
                int frame = handFrame(t, 0, reverse);
                if (frame == previous) continue;
                assertEquals(Math.floorMod(previous + (reverse ? -1 : 1), FRAMES), frame);
                steps++;
                previous = frame;
            }
            assertEquals(40, steps);
            assertEquals(0, previous);
            for (int f = 0; f < FRAMES; f++) {
                assertEquals(f, handFrame(0, f, reverse));
                assertEquals(0, handFrame(1000, f, reverse));
                assertEquals(0, handFrame(1100, f, reverse));
            }
        }
    }
}
