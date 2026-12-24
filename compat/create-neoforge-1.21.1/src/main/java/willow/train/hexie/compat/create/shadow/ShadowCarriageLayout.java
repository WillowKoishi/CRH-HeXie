package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.runtime.VehicleRuntime;

/** Builds the Create geometry without touching live trains, schedules or cargo. */
record ShadowCarriageLayout(List<Carriage> carriages, List<Integer> spacings, int[] railSources) {
    static ShadowCarriageLayout prepare(ConsistTopology topo, VehicleRuntime runtime, String dim, RouteBinding route) {
        var ids = topo.orderedCarriages();
        if (ids.isEmpty() || runtime.placement() == null) return null;
        var positions = runtime.placement().bogeyPositions();
        double[] fronts = new double[ids.size()];
        double[] rears = new double[ids.size()];
        int[] sources = new int[ids.size()];
        int lastContact = -1;
        for (int i = 0; i < ids.size(); i++) {
            // Create supports at most two bogeys. Use the outer samples even for reversed,
            // off-centre and multi-bogey cars. The solved gap includes both coupler heads.
            double front = Double.NEGATIVE_INFINITY;
            double rear = Double.POSITIVE_INFINITY;
            for (var bogey : topo.definitions().get(ids.get(i)).bogeys()) {
                var position = positions.get(bogey.id());
                if (position == null || !Double.isFinite(position.distance())) return null;
                if (position.seatDriven()) continue;
                front = Math.max(front, position.distance());
                rear = Math.min(rear, position.distance());
            }
            fronts[i] = front;
            rears[i] = rear;
            if (Double.isFinite(front)) {
                // Create needs one point per car. A suspended car shares an actual contact
                // of the adjacent supported section, without occupying another signal block.
                if (lastContact < 0) java.util.Arrays.fill(sources, 0, i, i);
                lastContact = i;
            }
            sources[i] = lastContact;
        }
        if (lastContact < 0) return null;
        List<Carriage> cars = new ArrayList<>(ids.size());
        List<Integer> spacings = new ArrayList<>(ids.size() - 1);
        double previousRear = 0;
        for (int i = 0; i < ids.size(); i++) {
            int source = sources[i];
            double front = source < i ? rears[source] : fronts[source];
            double rear = source > i ? fronts[source] : rears[source];
            Carriage car = carriage(dim, route, front, rear);
            if (car == null) return null;
            if (!cars.isEmpty()) spacings.add(spacing(previousRear - front));
            cars.add(car);
            previousRear = rear;
        }
        return new ShadowCarriageLayout(cars, spacings, sources);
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
