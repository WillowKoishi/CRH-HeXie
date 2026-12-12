package willow.train.hexie.consist.hunting;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.hunting.ClientHuntingController.BogeyInput;
import willow.train.hexie.consist.hunting.ClientHuntingController.CarriageInput;
import willow.train.hexie.consist.hunting.VehicleHuntingMotion.BodyPose;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

import static org.junit.jupiter.api.Assertions.*;

class HuntingInputTest {
    private static final UUID ID = new UUID(1, 1);
    private static final Point3 ZERO = new Point3(0, 0, 0);

    private static CarriageInput input(double route, double z, boolean reversed, List<CouplingEndpoint> ends) {
        var bogey = new BogeyInput(new UUID(1, 2), "test", new Point3(0, 0, z), new Point3(0, 0, -1),
                ZERO, false, route);
        return new CarriageInput(ID, ID, reversed, false, false, 20, new BodyPose(new Vector(0, 0, z), 0, 0, 0),
                List.of(bogey), ends);
    }

    @Test void phaseStartsOnRailAndSurvivesRouteRebase() {
        var controller = new ClientHuntingController(null);
        controller.tick(.05, true, 1, 40, List.of(), Map.of(ID, input(9, 0, false, List.of())));
        assertEquals(Math.PI / 2, controller.frame(ID).bogey(0).basePhase(), 1e-9);
        controller.tick(.05, true, 1, 40, List.of(), Map.of(ID, input(110, -1, false, List.of())));
        assertEquals(10 * Math.PI / 18, controller.frame(ID).bogey(0).basePhase(), 1e-9);
    }

    @Test void flippedCarUsesOppositeRegisteredMount() {
        var hook = new CouplingEndpoint(new UUID(1, 3), new Point3(.2, .1, 11), CouplingFacing.SOUTH,
                new CouplingEndpoint.Axis(.05, .35), ZERO, new Point3(0, .4, -.7), CouplingKind.RIGID, .5);
        var car = input(1, 0, true, List.of(hook));
        var front = ClientHuntingController.endpoint(car, CouplingFacing.NORTH, -8);
        assertEquals(hook.id(), front.id());
        assertEquals(-hook.localPivot().x(), front.localPivot().x(), 1e-9);
        assertEquals(-hook.localPivot().z(), front.localPivot().z(), 1e-9);
        assertEquals(hook.localPivot().y(), front.localPivot().y(), 1e-9);
        assertEquals(8, ClientHuntingController.endpoint(car, CouplingFacing.SOUTH, 8).blockCenter().z());
    }
}
