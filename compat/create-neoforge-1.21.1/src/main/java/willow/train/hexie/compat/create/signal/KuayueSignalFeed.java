package willow.train.hexie.compat.create.signal;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import willow.train.hexie.compat.create.shadow.CreateShadowTrainManager;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.mc.neoforge1211.traincontrol.TrainAutomation;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed;

/** Optional receiver on Create track. Never drives the shadow train or attaches an LKJ controller. */
public final class KuayueSignalFeed implements ExternalDispatchFeed {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SIGNAL = "cn.kycraft.kuayue.interlocking.signal.";
    private static final String DEVICE = "cn.kycraft.lattice.create.content.train.device.";
    private static KuayueSignalFeed installed;

    private final Class<?> mainSignal;
    private final Class<?> shuntSignal;
    private final Method codesAt;
    private final Method getManager;
    private final Method carriages;
    private final Method getSystem;
    private final Field connector;
    private final Method refresh;
    private boolean reportedOccupancyError;
    private boolean reportedReceiverError;

    // Bind the public KuaYue/Lattice API once. Keep Create usable when neither mod is installed.
    private KuayueSignalFeed(Class<?> collector) throws ReflectiveOperationException {
        codesAt = collector.getMethod("codesAt", TrackGraph.class, TravellingPoint.class);
        var loader = collector.getClassLoader();
        mainSignal = Class.forName(SIGNAL + "ConfiguredSignal", false, loader);
        shuntSignal = Class.forName(SIGNAL + "shunt.ShuntSignal", false, loader);
        var managers = Class.forName(DEVICE + "TrainDeviceManager", false, loader);
        getManager = managers.getMethod("getManager", Train.class);
        carriages = managers.getMethod("carriages");
        connector = Class.forName(SIGNAL + "SignalModule", false, loader).getField("BOGEY_CIRCUIT_CONNECTOR");
        getSystem = managers.getMethod("getOrCreateSystem", connector.getType());
        refresh = Class.forName(SIGNAL + "circuit.BogeyCircuitConnectorDevice", false, loader)
                .getMethod("refreshAndApply");
    }

    static void register() {
        Class<?> collector;
        try {
            collector = Class.forName(SIGNAL + "circuit.TrainSignalCollector", false, KuayueSignalFeed.class.getClassLoader());
        } catch (ClassNotFoundException absent) {
            return;
        } catch (LinkageError incompatible) {
            LOGGER.warn("Cannot load KuaYue circuit API", incompatible);
            return;
        }
        try {
            installed = new KuayueSignalFeed(collector);
            NeoForgeCabBridge.addExternalDispatchFeed(installed);
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            LOGGER.warn("KuaYue circuit API unavailable", incompatible);
        }
    }

    /** Lattice marks the consist dirty in addTrain. Bind its carriages before the next
     * KuaYue coupling scan and the threaded Create earlyTick can both initialize them. */
    public static void prepareShadow(HexieShadowTrain train) {
        var feed = installed;
        if (feed == null) return;
        try {
            var manager = feed.getManager.invoke(null, train);
            if (manager == null) return;
            feed.carriages.invoke(manager);
            feed.getSystem.invoke(manager, feed.connector.get(null));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            LOGGER.warn("Could not initialize KuaYue devices on shadow train {}", train.id, failure);
        }
    }

    /** The passive shadow overrides Train.tick, so the native bogey circuit device misses its usual tick.
     * Occupation is physical and independent of cab receiver selection, also while stopped. */
    public static void refreshOccupancy(HexieShadowTrain train) {
        var feed = installed;
        if (feed == null || train.graph == null || train.derailed) return;
        try {
            var manager = feed.getManager.invoke(null, train);
            if (manager == null) return;
            var device = feed.getSystem.invoke(manager, feed.connector.get(null));
            if (device != null) feed.refresh.invoke(device);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            if (!feed.reportedOccupancyError) LOGGER.warn("KuaYue bogey occupancy unavailable", failure);
            feed.reportedOccupancyError = true;
        }
    }

    /** Collect the forward running signals on the exact path already being scanned by Create. */
    static final class Path {
        private final List<SignalPoint> signals = new ArrayList<>();

        static Path selected(UUID train) {
            if (installed == null) return null;
            if (TrainAutomation.selectsReceiver(train, installed.sourceId())) return new Path();
            CreateShadowTrainManager.shadowTrain(train).ifPresent(shadow -> shadow.circuitReading.reset());
            return null;
        }

        void visit(TrackEdgePoint point, TrackNode entering, double ahead) {
            if (!Double.isFinite(ahead) || ahead < 0 || point.id == null) return;
            if (point instanceof SignalBoundary boundary) {
                if (boundary.blockEntities.get(boundary.isPrimary(entering)).isEmpty()) return;
            } else if (!installed.mainSignal.isInstance(point) || installed.shuntSignal.isInstance(point)
                    || !point.isPrimary(entering)) return;
            signals.add(new SignalPoint(point.id, ahead));
        }

        RouteObservation attach(RouteObservation route) {
            signals.sort(Comparator.comparingDouble(SignalPoint::distanceM));
            var seen = new HashSet<UUID>();
            signals.removeIf(point -> !seen.add(point.id()));
            return route.withSignalPoints(signals);
        }
    }

    @Override public String sourceId() { return "kuayue"; }
    @Override public boolean signalOnly() { return true; }

    @Override
    public boolean supports(UUID trainId, int direction) {
        return CreateShadowTrainManager.shadowTrain(trainId)
                .filter(train -> train.graph != null && !train.derailed && !train.carriages.isEmpty()).isPresent();
    }

    @Override
    public RouteObservation observe(UUID trainId, int direction) {
        return receive(trainId, direction, RouteObservation.UNAVAILABLE);
    }

    @Override
    public RouteObservation receive(UUID trainId, int direction, RouteObservation route) {
        var train = CreateShadowTrainManager.shadowTrain(trainId).orElse(null);
        if (train == null || train.graph == null || train.derailed || train.carriages.isEmpty()) return null;
        var point = direction < 0 ? train.carriages.getLast().getTrailingPoint()
                : train.carriages.getFirst().getLeadingPoint();
        Map<?, ?> codes = Map.of();
        try {
            if (point != null && point.edge != null
                    && codesAt.invoke(null, train.graph, point) instanceof Map<?, ?> bands) codes = bands;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            if (!reportedReceiverError) LOGGER.warn("KuaYue circuit sampling failed", failure);
            reportedReceiverError = true;
        }
        return RouteObservation.UNAVAILABLE.withSignal(
                train.circuitReading.sample(codes, TrainAutomation.band(trainId), direction, route.signalPoints()));
    }
}
