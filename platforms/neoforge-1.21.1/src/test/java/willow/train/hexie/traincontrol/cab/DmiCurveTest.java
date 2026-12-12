package willow.train.hexie.traincontrol.cab;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DmiCurveTest {
    @Test
    void visibleCurvePreservesBreakpointsAndExactSpeeds() {
        var profile = new CtcsProfile.Profile(CtcsProfile.Code.U, List.of(
                new CtcsProfile.SpeedTarget(1123.45, 160),
                new CtcsProfile.SpeedTarget(5378.9, 0)));
        var limits = new TrainControlLimits(405000, 315000, 6600, 225, 3.1, 1.0);
        var target = new DmiState.Target(DmiState.TargetKind.SPEED_RESTRICTION, "", 1123.45, 160);
        var dmi = new DmiState(DmiState.Mode.MANUAL, target, 350, 0.7, 0, 0,
                "", "", "", "", "", profile, null, limits);
        var resolved = DmiGuidance.resolve(new CabDisplayState(308, Map.of(), dmi));
        var full = resolved.plotPoints(16000);
        assertEquals(0d, full.getFirst().distanceM());
        assertEquals(5378.9, full.getLast().distanceM());
        assertTrue(full.stream().anyMatch(p -> p.distanceM() == 1123.45));
        assertEquals(1111.25, resolved.plotPoints(1111.25).getLast().distanceM());
        for (var p : full) {
            assertEquals(profile.speedAt(p.distanceM(), limits, 350), p.speedKmh());
            assertEquals(p.speedKmh(), resolved.speedAtDistance(p.distanceM()));
        }
    }
}
