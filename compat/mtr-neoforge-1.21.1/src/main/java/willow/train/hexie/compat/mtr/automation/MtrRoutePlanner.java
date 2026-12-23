package willow.train.hexie.compat.mtr.automation;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import willow.train.hexie.compat.mtr.automation.MtrDepotBridge.Service;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ConsistState;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.graph.TrackNetwork;

/** A depot path indexed by occurrence, so a second visit to the same rail remains a distinct stop. */
public final class MtrRoutePlanner {
    /** The plan starts under the leading bogey and ends on the stopping rail, in travel order. */
    public record Guide(int cursor, int targetIndex, int direction, double distanceM,
                        List<DirectedEdge> plan, boolean turnback, boolean home) {}

    private final String dimension;
    private final TrackNetwork network;
    private final int loopStart;
    private final List<DirectedEdge> edges;
    private final double[] starts;
    private final boolean[] turnbacks;
    private final int[] nextStop;

    static boolean onSiding(ConsistState state, Service service) {
        return service != null && sidingRail(state).filter(service.sidingRailHexId()::equals).isPresent();
    }

    /** Only a siding containing the entire bogey span can be selected by a block. */
    static Optional<String> sidingRail(ConsistState state) {
        if (state == null) return Optional.empty();
        RouteBinding binding = state.routeBinding();
        double rear = state.headDistanceM(-1), front = state.headDistanceM(1);
        if (!placed(binding, rear, front) || !binding.dimensionId().equals(state.dimensionId())) return Optional.empty();
        int first = binding.route().segmentIndex(rear, 1);
        int last = binding.route().segmentIndex(front, -1);
        if (first != last) return Optional.empty();
        long id = binding.edges().get(first).edgeId();
        return MtrTrackGraphBridge.lookupEdge(state.dimensionId(), id)
                .filter(ref -> ref.isSiding()).map(ref -> ref.railHexId());
    }

    private static boolean placed(RouteBinding binding, double rear, double front) {
        return binding != null && rear >= 0 && rear <= front && front <= binding.route().length();
    }

    static MtrRoutePlanner create(String dimension, Service service) {
        if (service == null) throw new IllegalStateException("找不到 MTR 车厂交路");
        if (!service.problem().isBlank()) throw new IllegalStateException(service.problem());
        TrackNetwork network = NeoForgeHexieServerState.trackNetwork(dimension);
        if (network == null) throw new IllegalStateException("和谐轨道网络尚未加载");
        return new MtrRoutePlanner(dimension, service, network);
    }

    private MtrRoutePlanner(String dimension, Service service, TrackNetwork network) {
        this.dimension = dimension;
        this.network = network;
        loopStart = service.loopStart();
        int size = service.path().size();
        if (size < 2 || loopStart < -1 || loopStart >= size) throw new IllegalStateException("MTR 交路不完整");
        var path = new ArrayList<DirectedEdge>(size);
        turnbacks = new boolean[size];
        nextStop = new int[size + 1];
        double[] lengths = new double[size];
        for (int i = 0; i < size; i++) {
            var step = service.path().get(i);
            String rail = step.railHexId();
            var ref = MtrTrackGraphBridge.lookupHexieEdgeId(dimension, rail)
                    .flatMap(id -> MtrTrackGraphBridge.lookupEdge(dimension, id))
                    .filter(edge -> network.hasEdge(edge.hexieEdgeId()) && edge.railHexId().equals(rail))
                    .orElseThrow(() -> new IllegalStateException("MTR 轨道尚未同步或已拆除 " + rail));
            boolean siding = i == 0 || (loopStart < 0 && i == size - 1);
            if (siding && (!ref.isSiding() || !rail.equals(service.sidingRailHexId())))
                throw new IllegalStateException("MTR 路径与绑定的停车轨不一致");
            if (step.platformId() != 0 && !ref.isPlatform())
                throw new IllegalStateException("MTR 停靠点已不是站台轨道 " + rail);
            Direction direction = (step.reversed() ^ ref.reversed()) ? Direction.BACKWARD : Direction.FORWARD;
            long id = ref.hexieEdgeId();
            if (!network.edgeAttributes(id).allowsDirection(direction))
                throw new IllegalStateException("MTR 交路逆向通过单行轨道 " + rail);
            lengths[i] = network.arcLength(id).length();
            if (!Double.isFinite(lengths[i]) || lengths[i] <= 0)
                throw new IllegalStateException("MTR 轨道长度无效 " + rail);
            path.add(new DirectedEdge(id, direction));
        }

        // A reversal reuses the occupied rail in the opposite direction after stopping.
        // Sending it as a turnout exit would ask the graph to turn through 180 degrees.
        int stop = -1;
        for (int i = size - 1; i >= 0; i--) {
            int next = i + 1 < size ? i + 1 : loopStart;
            if (next >= 0) {
                DirectedEdge from = path.get(i), to = path.get(next);
                turnbacks[i] = from.equals(to.reverse());
                if (!turnbacks[i] && !network.canContinue(from, to))
                    throw new IllegalStateException("MTR 交路在第 " + (i + 1) + " 段后断开或道岔不通");
            }
            if (next < 0 || turnbacks[i] || service.path().get(i).platformId() != 0) stop = i;
            nextStop[i] = stop;
        }

        // Append only the approach to the first stop of the next lap. This keeps every
        // guide a single immutable sublist, including a one-stop loop across the seam.
        nextStop[size] = -1;
        if (loopStart >= 0) {
            int first = nextStop[loopStart];
            if (first < 0) throw new IllegalStateException("MTR 循环交路内没有停车点");
            for (int i = loopStart; i <= first; i++) path.add(path.get(i));
            for (int i = size; i >= 0 && nextStop[i] < 0; i--) nextStop[i] = path.size() - 1;
        }
        edges = List.copyOf(path);
        starts = new double[edges.size() + 1];
        for (int i = 0; i < edges.size(); i++) starts[i + 1] = starts[i] + lengths[index(i)];
    }

    private int index(int occurrence) {
        return occurrence < turnbacks.length ? occurrence : loopStart + occurrence - turnbacks.length;
    }

    /** On a turnback the caller advances both indices onto the reversed copy of the rail. */
    Guide guide(ConsistState state, int cursor, int nextIndex) {
        if (cursor < 0 || cursor >= turnbacks.length || nextIndex < 0 || nextIndex >= nextStop.length
                || nextStop[nextIndex] < cursor) throw new IllegalStateException("MTR 交路进度无效或已越过停车点");
        RouteBinding binding = state.routeBinding();
        double low = state.headDistanceM(-1), high = state.headDistanceM(1);
        if (!placed(binding, low, high) || binding.network() != network || !dimension.equals(binding.dimensionId()))
            throw new IllegalStateException("列车未在绑定的轨道网络上");
        int target = nextStop[nextIndex];
        int forward = binding.route().segmentIndex(high, 1);
        int backward = binding.route().segmentIndex(low, -1);
        DirectedEdge front = binding.edges().get(forward);
        DirectedEdge back = binding.edges().get(backward).reverse();
        for (int i = cursor; i <= target; i++) {
            DirectedEdge edge = edges.get(i);
            int direction = edge.equals(front) ? 1 : edge.equals(back) ? -1 : 0;
            if (direction == 0) continue;
            int segment = direction > 0 ? forward : backward;
            if (!traversed(binding, segment, direction, cursor, i)) continue;
            double local = (direction > 0 ? high : low) - binding.route().segmentStart(segment);
            if (direction < 0) local = binding.route().segmentLength(segment) - local;
            int stop = index(target);
            boolean home = loopStart < 0 && stop == turnbacks.length - 1;
            double length = starts[target + 1] - starts[target];
            double span = high - low;
            if ((home || turnbacks[stop]) && span >= length)
                throw new IllegalStateException(home ? "停车轨无法容纳整列车" : "折返轨无法容纳整列车");
            // Centre the consist. At a short platform keep the leading bogey inside the rail.
            double offset = (length + span) * 0.5;
            if (!home && !turnbacks[stop]) offset = Math.min(offset, Math.max(length * 0.5, length - 0.5));
            double distance = starts[target] - starts[i] + offset - local;
            List<DirectedEdge> plan = edges.subList(i, target + 1);
            // Give the simulation one tick to select the requested branch. A submitted
            // plan is advisory and may still be rejected by steering or a turnout.
            if (plan.size() > 1 && plan.equals(state.plannedRoute())) {
                int next = segment + direction;
                if (next < 0 || next >= binding.edges().size())
                    throw new IllegalStateException("列车前方路径未延伸至 MTR 交路");
                DirectedEdge exit = binding.edges().get(next);
                if (!plan.get(1).equals(direction > 0 ? exit : exit.reverse()))
                    throw new IllegalStateException("前方道岔未选中 MTR 交路");
            }
            return new Guide(index(i), stop, direction, distance, plan, turnbacks[stop], home);
        }
        throw new IllegalStateException("列车偏离 MTR 交路或已越过停车点");
    }

    // The sliding route window can move between ticks. Verify the actual joins crossed
    // since the last cursor, without requiring an unoccupied turnout to be set already.
    private boolean traversed(RouteBinding binding, int segment, int direction, int cursor, int current) {
        for (int i = current - 1; i >= cursor; i--) {
            segment -= direction;
            if (segment < 0 || segment >= binding.edges().size()) return false;
            DirectedEdge actual = binding.edges().get(segment);
            if (!edges.get(i).equals(direction > 0 ? actual : actual.reverse())) return false;
        }
        return true;
    }
}
