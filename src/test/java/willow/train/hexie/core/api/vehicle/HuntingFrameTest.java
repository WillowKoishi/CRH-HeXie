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
        var value = new HuntingFrame(new HuntingFrame.Pose(new Point3(.02, .001, -.003), .002, .005, -.01),
                List.of(new HuntingFrame.Bogey(.001, -.002, .007, .006, 1.2, -12, .0025, .0007, .4, .8)), 30, .6);
        assertEquals(value, HuntingFrameNbt.read(HuntingFrameNbt.write(value)));
        assertEquals(HuntingFrame.NONE, HuntingFrameNbt.read(new net.minecraft.nbt.CompoundTag()));
        var invalid = HuntingFrameNbt.write(value); invalid.putDouble("Yaw", Double.NaN);
        assertEquals(HuntingFrame.NONE, HuntingFrameNbt.read(invalid));
        invalid = HuntingFrameNbt.write(value); invalid.putDouble("Pitch", Double.NaN);
        assertEquals(HuntingFrame.NONE, HuntingFrameNbt.read(invalid));
    }

    @Test void oldFramesHaveNoPitchOrLowSpeedWave() {
        var value = frame(new HuntingFrame.Bogey(.001, .002, .007, .006, .2, 12));
        var tag = HuntingFrameNbt.write(value);
        tag.remove("Pitch");
        var part = tag.getList("Bogeys", net.minecraft.nbt.Tag.TAG_COMPOUND).getCompound(0);
        for (String key : List.of("BaseLateralAmplitude", "BaseYawAmplitude", "BasePhase", "BaseRate")) part.remove(key);
        assertEquals(value, HuntingFrameNbt.read(tag));
    }

    @Test void twoDistanceWavesAreSampledAtOnePlaybackInstant() {
        double interval = .15, fastRate = 2 * Math.PI * 3.4, slowRate = 2 * Math.PI * .4;
        var from = frame(new HuntingFrame.Bogey(0, 0, .007, .006, 0, fastRate, .0025, .0007, .3, slowRate));
        var to = frame(new HuntingFrame.Bogey(0, 0, .007, .006, fastRate * interval, fastRate,
                .0025, .0007, .3 + slowRate * interval, slowRate));
        double time = interval / 3;
        var sample = HuntingFrame.interpolate(from, to, 1.0 / 3, interval).bogey(0);
        assertEquals(.007 * Math.sin(fastRate * time) + .0025 * Math.sin(.3 + slowRate * time), sample.lateral(), 1e-12);
        assertEquals(.006 * Math.cos(fastRate * time) + .0007 * Math.cos(.3 + slowRate * time), sample.yaw(), 1e-12);
    }

    private static HuntingFrame frame(HuntingFrame.Bogey bogey) {
        return new HuntingFrame(HuntingFrame.Pose.ZERO, List.of(bogey), 30, 1);
    }
}
