package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.runtime.VehicleRuntime;

/** Builds the Create geometry without touching live trains, schedules or cargo. */
record ShadowCarriageLayout(List<Carriage> carriages, List<Integer> spacings) {
    static ShadowCarriageLayout prepare(ConsistTopology topo, VehicleRuntime runtime, String dim, RouteBinding route) {
        var ids = topo.orderedCarriages();
        if (ids.isEmpty() || runtime.placement() == null) return null;
        var positions = runtime.placement().bogeyPositions();
        List<Carriage> cars = new ArrayList<>(ids.size());
        List<Integer> spacings = new ArrayList<>(ids.size() - 1);
        double previousRear = 0;
        for (UUID id : ids) {
            // Create supports at most two bogeys. Use the outer samples even for reversed,
            // off-centre and multi-bogey cars. The solved gap includes both coupler heads.
            double front = Double.NEGATIVE_INFINITY;
            double rear = Double.POSITIVE_INFINITY;
            for (var bogey : topo.definitions().get(id).bogeys()) {
                var position = positions.get(bogey.id());
                if (position == null || !Double.isFinite(position.distance())) return null;
                front = Math.max(front, position.distance());
                rear = Math.min(rear, position.distance());
            }
            Carriage car = carriage(dim, route, front, rear);
            if (car == null) return null;
            if (!cars.isEmpty()) spacings.add(spacing(previousRear - front));
            cars.add(car);
            previousRear = rear;
        }
        return new ShadowCarriageLayout(cars, spacings);
    }

    private static Carriage carriage(String dim, RouteBinding route, double front, double rear) {
        TravellingPoint leading = ShadowTrackPoint.initial(dim, route, front);
        if (leading == null) return null;
        if (front == rear) return new Carriage(bogey(leading), null, 0);
        TravellingPoint trailing = ShadowTrackPoint.initial(dim, route, rear);
        if (trailing == null) return null;
        return new Carriage(bogey(leading), bogey(trailing), spacing(front - rear));
    }

    private static int spacing(double metres) {
        return Math.clamp(Math.round(metres), 1, Integer.MAX_VALUE);
    }

    private static CarriageBogey bogey(TravellingPoint point) {
        var other = point.edge == null ? new TravellingPoint() : CreateWaypointSupport.copyPoint(point);
        return new CarriageBogey(RailwaysCompat.bogey(point), false, new CompoundTag(), point, other);
    }
}
