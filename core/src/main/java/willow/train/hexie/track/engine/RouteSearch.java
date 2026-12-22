package willow.train.hexie.track.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import willow.train.hexie.base.math.Point3;

/**
 * Resumable budgeted graph search supporting both legacy unweighted BFS and distance-weighted A*
 * (with optional Euclidean lower-bound heuristic, turnout restrictions, and gauge/edge filtering).
 */
public final class RouteSearch {
    public static final int DEFAULT_BUDGET = 2048;

    private record OpenEntry(DirectedEdge edge, double gMeters, double fMeters, long seq)
            implements Comparable<OpenEntry> {
        @Override
        public int compareTo(OpenEntry other) {
            int cmp = Double.compare(this.fMeters, other.fMeters);
            if (cmp != 0) return cmp;
            cmp = Double.compare(this.gMeters, other.gMeters);
            if (cmp != 0) return cmp;
            return Long.compare(this.seq, other.seq);
        }
    }

    private final RailwayGraph graph;
    private final ArcLengthTable.Cache lengths;
    private RouteCursor start;
    private DirectedEdge first;
    private final LongPredicate goalNode;
    private final BiPredicate<DirectedEdge, DirectedEdge> allowedTurn;
    private final boolean weighted;
    private final Point3 goalPosition;
    private final Predicate<Long> edgeFilter;

    private final ArrayDeque<DirectedEdge> queue = new ArrayDeque<>();
    private final PriorityQueue<OpenEntry> openHeap = new PriorityQueue<>();
    private final Map<DirectedEdge, Double> bestG = new HashMap<>();
    private final Set<DirectedEdge> closed = new HashSet<>();
    private final Map<DirectedEdge, DirectedEdge> parent = new HashMap<>();
    private final Set<DirectedEdge> waiting = new LinkedHashSet<>();
    private final Set<RegionKey> missing = new LinkedHashSet<>();
    private final Set<RegionKey> touched = new HashSet<>();
    private long generation;
    private long nextSeq;
    private DirectedEdge cycleTail;
    private SearchStep.DeadEnd deadEnd;
    private long lastNode;
    private SearchStep result;

    public RouteSearch(RailwayGraph graph, ArcLengthTable.Cache lengths, RouteCursor start, LongPredicate goalNode) {
        this(graph, lengths, start, goalNode, null);
    }

    public RouteSearch(RailwayGraph graph, ArcLengthTable.Cache lengths, RouteCursor start,
                       LongPredicate goalNode, BiPredicate<DirectedEdge, DirectedEdge> allowedTurn) {
        this(graph, lengths, start, goalNode, forwardTurns(allowedTurn), false, null, null);
    }

    /**
     * Creates a resumable budgeted weighted A* route search.
     *
     * @param graph        owning railway graph
     * @param lengths      arc-length cache for edge lengths
     * @param start        starting cursor
     * @param goalNode     predicate matching target node IDs
     * @param goalPosition optional 3D world goal position for admissible Euclidean heuristic
     *                     ({@code null} degrades cleanly to weighted Dijkstra)
     * @param allowedTurn  optional turnout/continuity filter (defaults to allow-all when {@code null})
     * @param edgeFilter   optional edge-level filter (e.g. {@code VehicleTrackProfile::supports})
     */
    public static RouteSearch weightedAStar(
            RailwayGraph graph,
            ArcLengthTable.Cache lengths,
            RouteCursor start,
            LongPredicate goalNode,
            Point3 goalPosition,
            BiPredicate<DirectedEdge, DirectedEdge> allowedTurn,
            Predicate<Long> edgeFilter) {
        return new RouteSearch(graph, lengths, start, goalNode, forwardTurns(allowedTurn), true, goalPosition, edgeFilter);
    }

    private static BiPredicate<DirectedEdge, DirectedEdge> forwardTurns(BiPredicate<DirectedEdge, DirectedEdge> filter) {
        return (in, out) -> (in.edgeId() != out.edgeId() || in.direction() == out.direction())
                && (filter == null || filter.test(in, out));
    }

    /** A network supplies all legal transitions, including any explicitly permitted turnbacks. */
    public RouteSearch(
            RailwayGraph graph,
            ArcLengthTable.Cache lengths,
            RouteCursor start,
            LongPredicate goalNode,
            BiPredicate<DirectedEdge, DirectedEdge> allowedTurn,
            boolean weighted,
            Point3 goalPosition,
            Predicate<Long> edgeFilter) {
        this.graph = Objects.requireNonNull(graph, "graph");
        this.lengths = Objects.requireNonNull(lengths, "lengths");
        this.start = Objects.requireNonNull(start, "start");
        this.first = new DirectedEdge(start.edgeId(), start.direction());
        this.goalNode = Objects.requireNonNull(goalNode, "goalNode");
        this.allowedTurn = Objects.requireNonNull(allowedTurn, "allowedTurn");
        this.weighted = weighted;
        this.goalPosition = goalPosition;
        this.edgeFilter = edgeFilter == null ? id -> true : edgeFilter;
        reset();
    }

    private void reset() {
        parent.clear();
        queue.clear();
        openHeap.clear();
        bestG.clear();
        closed.clear();
        waiting.clear();
        missing.clear();
        touched.clear();
        result = null;
        cycleTail = null;
        deadEnd = null;
        nextSeq = 0L;
        touched.addAll(graph.regions(first.edgeId()));
        generation = graph.loadGeneration();
        lastNode = exitNode(first);
        if (weighted && !edgeFilter.test(first.edgeId())) {
            result = new SearchStep.DeadEnd(lastNode);
            return;
        }
        parent.put(first, null);
        if (weighted) {
            double cost = initialRemainingMeters(first, start);
            bestG.put(first, cost);
            enqueueWeighted(first, cost);
        } else {
            queue.add(first);
        }
    }

    private long exitNode(DirectedEdge edge) {
        EdgeGeometry geometry = graph.geometry(edge.edgeId());
        return edge.direction() == Direction.FORWARD ? geometry.toNode() : geometry.fromNode();
    }

    private RouteCursor entryCursor(DirectedEdge edge) {
        if (edge.equals(first)) return start;
        return edge.at(edge.direction() == Direction.FORWARD ? 0 : lengths.get(graph.geometry(edge.edgeId())).lengthM());
    }

    private double initialRemainingMeters(DirectedEdge edge, RouteCursor cursor) {
        double total = lengths.get(graph.geometry(edge.edgeId())).lengthM();
        double s = Math.max(0.0, Math.min(total, cursor.sM()));
        return edge.direction() == Direction.FORWARD ? (total - s) : s;
    }

    private double heuristic(DirectedEdge edge) {
        if (goalPosition == null) return 0.0;
        EdgeGeometry g = graph.geometry(edge.edgeId());
        List<Point3> samples = g.samples();
        Point3 exitPos = edge.direction() == Direction.FORWARD
                ? samples.get(samples.size() - 1)
                : samples.get(0);
        return exitPos.minus(goalPosition).length();
    }

    /** Feed the published region patches to active searches on the railway tick thread. */
    public boolean invalidate(RegionPatch patch) {
        return invalidate(patch, start);
    }

    /** Supply the train's rebound cursor when the edit removed its original edge. */
    public boolean invalidate(RegionPatch patch, RouteCursor currentHead) {
        return invalidate(patch.key(), currentHead);
    }

    public boolean invalidate(RegionKey changedRegion, RouteCursor currentHead) {
        if (!touched.contains(changedRegion)) return false;
        graph.geometry(currentHead.edgeId());
        start = currentHead;
        first = new DirectedEdge(start.edgeId(), start.direction());
        reset();
        return true;
    }

    public SearchStep tick() { return tick(DEFAULT_BUDGET); }

    public SearchStep tick(int budget) {
        if (budget <= 0) throw new IllegalArgumentException("Non-positive expansion budget");
        if (result != null) return result;
        if (generation != graph.loadGeneration()) resumeWaiting();
        while (budget-- > 0 && hasCandidates()) {
            DirectedEdge in = weighted ? openHeap.remove().edge() : queue.removeFirst();
            if (awaitRegions(in, graph.regions(in.edgeId()))) continue;
            lastNode = exitNode(in);
            RegionKey turnout = graph.switchRegion(lastNode);
            if (turnout != null) touched.add(turnout);
            if (goalNode.test(lastNode)) {
                return result = new SearchStep.Found(chain(in).stream().map(this::entryCursor).toList());
            }
            expand(in, lastNode);
        }
        if (hasCandidates()) return new SearchStep.Continue();
        if (!missing.isEmpty()) return new SearchStep.Pending(missing);
        if (cycleTail != null) {
            return result = new SearchStep.Cycle(chain(cycleTail).stream().map(graph::directedId).toList());
        }
        // No permitted route remains. Returning Continue with empty queues would never make progress.
        return result = deadEnd != null ? deadEnd : new SearchStep.DeadEnd(lastNode);
    }

    private void resumeWaiting() {
        generation = graph.loadGeneration();
        for (DirectedEdge edge : waiting) {
            if (!graph.hasEdge(edge.edgeId())) continue;
            if (weighted) enqueueWeighted(edge, bestG.get(edge));
            else queue.addLast(edge);
        }
        waiting.clear();
        missing.clear();
    }

    private boolean hasCandidates() {
        if (!weighted) return !queue.isEmpty();
        // A better path may have superseded the heap's head. Stale entries consume no budget.
        while (!openHeap.isEmpty()) {
            OpenEntry next = openHeap.peek();
            if (!closed.contains(next.edge()) && next.gMeters() <= bestG.get(next.edge()) + 1e-9) return true;
            openHeap.remove();
        }
        return false;
    }

    private void expand(DirectedEdge in, long node) {
        boolean blocked = awaitRegions(in, graph.neighbors(node));
        if (weighted && !blocked) closed.add(in);
        boolean connected = false;
        for (DirectedEdge out : graph.exits(node)) {
            if (!allowedTurn.test(in, out)) continue;
            if (weighted && !edgeFilter.test(out.edgeId())) continue;
            connected = true;
            if (out.equals(first)) {
                if (cycleTail == null) cycleTail = in;
            } else if (weighted) {
                relax(in, out);
            } else if (!parent.containsKey(out)) {
                touched.addAll(graph.regions(out.edgeId()));
                queue.addLast(out);
                parent.put(out, in);
            }
        }
        if (!connected && !blocked && deadEnd == null) deadEnd = new SearchStep.DeadEnd(node);
    }

    private void relax(DirectedEdge in, DirectedEdge out) {
        double cost = bestG.get(in) + lengths.get(graph.geometry(out.edgeId())).lengthM();
        if (cost + 1e-9 >= bestG.getOrDefault(out, Double.POSITIVE_INFINITY)) return;
        bestG.put(out, cost);
        parent.put(out, in);
        closed.remove(out);
        touched.addAll(graph.regions(out.edgeId()));
        enqueueWeighted(out, cost);
    }

    private void enqueueWeighted(DirectedEdge edge, double cost) {
        openHeap.add(new OpenEntry(edge, cost, cost + heuristic(edge), nextSeq++));
    }

    private boolean awaitRegions(DirectedEdge edge, Set<RegionKey> regions) {
        touched.addAll(regions);
        boolean blocked = false;
        for (var key : regions) {
            if (graph.availability(key) != EndState.CONNECTED) {
                waiting.add(edge);
                missing.add(key);
                blocked = true;
            }
        }
        return blocked;
    }

    private List<DirectedEdge> chain(DirectedEdge tail) {
        var path = new ArrayList<DirectedEdge>();
        touched.clear();
        for (var cursor = tail; cursor != null; cursor = parent.get(cursor)) {
            path.add(cursor);
            touched.addAll(graph.regions(cursor.edgeId()));
            var turnout = graph.switchRegion(exitNode(cursor));
            if (turnout != null) touched.add(turnout);
        }
        Collections.reverse(path);
        return path;
    }
}
