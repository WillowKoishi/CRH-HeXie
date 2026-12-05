package willow.train.hexie.core.api.vehicle;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class HuntingFrameTest {
    @Test void reconstructsFastBogeyMotionBetweenThreeTickPackets() {
        double rate = 2 * Math.PI * 3.4, interval = .15;
        var from = frame(new HuntingFrame.Bogey(0, 0, .007, .006, 0, rate));
        var to = frame(new HuntingFrame.Bogey(0, 0, .007, .006, rate * interval, rate));
        var sample = HuntingFrame.interpolate(from, to, 1.0 / 3, interval).bogey(0);
        assertEquals(.007 * Math.sin(rate * .05), sample.lateral(), 1e-12);
        assertEquals(.006 * Math.cos(rate * .05), sample.yaw(), 1e-12);
        assertTrue(sample.lateral() > .005, "A lerp of undersampled positions would lose the fast oscillation");
    }

    @Test void optionalWireExtensionRoundTripsAndMissingDataStaysNeutral() {
        var value = new HuntingFrame(new HuntingFrame.Pose(new Point3(.02, .001, -.003), .002, -.01),
                List.of(new HuntingFrame.Bogey(.001, -.002, .007, .006, 1.2, -12)), 30, .6);
        assertEquals(value, HuntingFrameNbt.read(HuntingFrameNbt.write(value)));
        assertEquals(HuntingFrame.NONE, HuntingFrameNbt.read(new net.minecraft.nbt.CompoundTag()));
        var invalid = HuntingFrameNbt.write(value); invalid.putDouble("Yaw", Double.NaN);
        assertEquals(HuntingFrame.NONE, HuntingFrameNbt.read(invalid));
    }

    private static HuntingFrame frame(HuntingFrame.Bogey bogey) {
        return new HuntingFrame(HuntingFrame.Pose.ZERO, List.of(bogey), 30, 1);
    }
}
