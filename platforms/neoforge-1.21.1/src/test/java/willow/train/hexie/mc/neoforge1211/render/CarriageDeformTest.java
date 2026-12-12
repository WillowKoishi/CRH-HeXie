package willow.train.hexie.mc.neoforge1211.render;

import java.util.Collections;
import org.junit.jupiter.api.Test;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.DeformedMeshSubmission;

import static org.junit.jupiter.api.Assertions.*;

class CarriageDeformTest {
    private static DeformedMeshSubmission mesh(int revision, int count, double x, Vec normal) {
        return new DeformedMeshSubmission(1, 1, revision, Collections.nCopies(count, new Vec(x, 0, 0)),
                Collections.nCopies(count, normal));
    }

    @Test void interpolatePositionAndUnitNormalOnlyAcrossCompatibleMotion() {
        var a = mesh(2, 3, 0, new Vec(1, 0, 0));
        var b = mesh(3, 3, .004, new Vec(0, 1, 0));
        var first = CarriageDeform.next("bellows", a, null);
        var track = CarriageDeform.next("bellows", b, first);
        var mid = track.sample(.5f);
        assertEquals(.002, mid.frameVertices().getFirst().x(), 1e-12);
        assertEquals(Math.sqrt(.5), mid.frameNormals().getFirst().x(), 1e-12);
        assertEquals(Math.sqrt(.5), mid.frameNormals().getFirst().y(), 1e-12);
        assertNull(first.from());
        assertNull(CarriageDeform.next("bellows", b, track).from());
        assertNull(CarriageDeform.next("other", b, first).from());
        assertNull(CarriageDeform.next("bellows", mesh(4, 6, 1, Vec.ZERO), first).from());
    }
}
