package willow.train.hexie.animation.emitter;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator.BogeySample;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator.Motion;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation.Sample;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation.Window;
import willow.train.hexie.render.RenderPose;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BogeyPlaybackTest {
    private static final UUID ID = new UUID(11, 7);

    private static Sample<Motion> sample(int tick, double z) {
        var point = new Point3(0, 0, z);
        var pose = RenderPose.translated(0, 0, z);
        var bogey = new BogeySample("bogey", false, pose, pose, z * 100);
        return new Sample<>(tick, point, point, Quat.IDENTITY, new Motion(75, Map.of(ID, bogey)));
    }

    @Test void eachEndpointUsesItsOwnSamplePair() {
        var a = sample(0, 0);
        var b = sample(2, 2);
        var c = sample(4, 6);
        var prev = ConsistVisualOrchestrator.sampleBogey(new Window<>(a, b, .75f), ID, null);
        var curr = ConsistVisualOrchestrator.sampleBogey(new Window<>(b, c, .25f), ID, null);
        assertEquals(1.5, prev.support().translation().z());
        assertEquals(3, curr.support().translation().z());
        assertEquals(3, curr.bodyMount().translation().z());
        assertEquals(150, prev.wheelDegrees());
        assertEquals(300, curr.wheelDegrees());
    }
}
