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
    private final Map<DirectedEdge, RouteCursor> entries = new HashMap<>();
    private final Set<DirectedEdge> waiting = new LinkedHashSet<>();
    private final Set<RegionKey> missing = new LinkedHashSet<>();
    private final Set<RegionKey> touched = new HashSet<>();
    private long generation;
    private long nextSeq;
    private DirectedEdge cycleTail;
    private SearchStep.DeadEnd deadEnd;
    private SearchStep result;

    public RouteSearch(RailwayGraph graph, ArcLengthTable.Cache lengths, RouteCursor start, LongPredicate goalNode) {
        this(graph, lengths, start, goalNode, (in, out) -> true);
    }

    public RouteSearch(RailwayGraph graph, ArcLengthTable.Cache lengths, RouteCursor start,
                       LongPredicate goalNode, BiPredicate<DirectedEdge, DirectedEdge> allowedTurn) {
        this(graph, lengths, start, goalNode, allowedTurn, false, null, id -> true);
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
        return new RouteSearch(
                graph,
                lengths,
                start,
                goalNode,
                allowedTurn == null ? (in, out) -> true : allowedTurn,
                true,
                goalPosition,
                edgeFilter == null ? id -> true : edgeFilter);
    }

    private RouteSearch(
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
        this.allowedTurn = allowedTurn == null ? (in, out) -> true : allowedTurn;
        this.weighted = weighted;
        this.goalPosition = goalPosition;
        this.edgeFilter = edgeFilter == null ? id -> true : edgeFilter;
        reset();
    }

    private void reset() {
        parent.clear();
        entries.clear();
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
        if (!weighted) {
            parent.put(first, null);
            queue.add(first);
        } else {
            if (!edgeFilter.test(first.edgeId())) {
                EdgeGeometry g = graph.geometry(first.edgeId());
                long node = first.direction() == Direction.FORWARD ? g.toNode() : g.fromNode();
                deadEnd = new SearchStep.DeadEnd(node);
            } else {
                double g0 = initialRemainingMeters(first, start);
                parent.put(first, null);
                bestG.put(first, g0);
                openHeap.add(new OpenEntry(first, g0, g0 + heuristic(first), nextSeq++));
            }
        }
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
        if (weighted) {
            return tickWeighted(budget);
        }
        return tickBfs(budget);
    }

    private SearchStep tickBfs(int budget) {
        if (generation != graph.loadGeneration()) {
            generation = graph.loadGeneration();
            queue.addAll(waiting);
            waiting.clear();
            missing.clear();
        }
        while (budget-- > 0 && !queue.isEmpty()) {
            var in = queue.removeFirst();
            if (awaitRegions(in, graph.regions(in.edgeId()))) continue;
            var edge = graph.geometry(in.edgeId());
            boolean forward = in.direction() == Direction.FORWARD;
            long node = forward ? edge.toNode() : edge.fromNode();
            entries.put(in, in.equals(first) ? start : in.at(forward ? 0 : lengths.get(edge).lengthM()));
            var turnout = graph.switchRegion(node);
            if (turnout != null) touched.add(turnout);
            if (goalNode.test(node)) {
                var path = chain(in).stream().map(entries::get).toList();
                return result = new SearchStep.Found(path);
            }
            boolean blocked = awaitRegions(in, graph.neighbors(node));
            boolean connected = false;
            for (var out : graph.exits(node)) {
                if (out.equals(in.reverse()) || !allowedTurn.test(in, out)) continue;
                connected = true;
                if (out.equals(first)) {
                    if (cycleTail == null) cycleTail = in;
                } else if (!parent.containsKey(out)) {
                    touched.addAll(graph.regions(out.edgeId()));
                    queue.addLast(out);
                    parent.put(out, in);
                }
            }
            if (!connected && !blocked && deadEnd == null && graph.endState(in) == EndState.TRUE_END) {
                deadEnd = new SearchStep.DeadEnd(node);
            }
        }
        if (!queue.isEmpty()) return new SearchStep.Continue();
        if (!missing.isEmpty()) return new SearchStep.Pending(missing);
        if (cycleTail != null) return result = new SearchStep.Cycle(chain(cycleTail).stream().map(graph::directedId).toList());
        if (deadEnd != null) return result = deadEnd;
        // A switch can lead into a non-start circuit or block all exits. Wait for a route edit.
        return new SearchStep.Continue();
    }

    private SearchStep tickWeighted(int budget) {
        if (generation != graph.loadGeneration()) {
            generation = graph.loadGeneration();
            for (DirectedEdge w : waiting) {
                if (graph.hasEdge(w.edgeId())) {
                    double g = bestG.getOrDefault(w, 0.0);
                    openHeap.add(new OpenEntry(w, g, g + heuristic(w), nextSeq++));
                }
            }
            waiting.clear();
            missing.clear();
        }
        while (budget > 0 && !openHeap.isEmpty()) {
            OpenEntry current = openHeap.poll();
            DirectedEdge in = current.edge();
            if (closed.contains(in)) {
                continue;
            }
            Double knownBest = bestG.get(in);
            if (knownBest != null && current.gMeters() > knownBest + 1e-9) {
                continue;
            }
            budget--;
            if (awaitRegions(in, graph.regions(in.edgeId()))) {
                continue;
            }
            EdgeGeometry edge = graph.geometry(in.edgeId());
            boolean forward = in.direction() == Direction.FORWARD;
            long node = forward ? edge.toNode() : edge.fromNode();
            entries.put(in, in.equals(first) ? start : in.at(forward ? 0 : lengths.get(edge).lengthM()));
            RegionKey turnout = graph.switchRegion(node);
            if (turnout != null) touched.add(turnout);
            if (goalNode.test(node)) {
                var path = chain(in).stream().map(entries::get).toList();
                return result = new SearchStep.Found(path);
            }
            boolean blocked = awaitRegions(in, graph.neighbors(node));
            if (!blocked) {
                closed.add(in);
            }
            boolean connected = false;
            double gIn = current.gMeters();
            for (DirectedEdge out : graph.exits(node)) {
                if (out.equals(in.reverse()) || !allowedTurn.test(in, out)) continue;
                if (!edgeFilter.test(out.edgeId())) continue;
                connected = true;
                if (out.equals(first)) {
                    if (cycleTail == null) cycleTail = in;
                    continue;
                }
                double outLen = lengths.get(graph.geometry(out.edgeId())).lengthM();
                double tentativeG = gIn + outLen;
                double prevG = bestG.getOrDefault(out, Double.POSITIVE_INFINITY);
                if (tentativeG + 1e-9 < prevG) {
                    bestG.put(out, tentativeG);
                    parent.put(out, in);
                    closed.remove(out);
                    touched.addAll(graph.regions(out.edgeId()));
                    openHeap.add(new OpenEntry(out, tentativeG, tentativeG + heuristic(out), nextSeq++));
                }
            }
            if (!connected && !blocked && deadEnd == null && graph.endState(in) == EndState.TRUE_END) {
                deadEnd = new SearchStep.DeadEnd(node);
            }
        }
        while (!openHeap.isEmpty()) {
            OpenEntry peek = openHeap.peek();
            Double knownBest = bestG.get(peek.edge());
            if (closed.contains(peek.edge()) || (knownBest != null && peek.gMeters() > knownBest + 1e-9)) {
                openHeap.poll();
            } else {
                break;
            }
        }
        if (!openHeap.isEmpty()) return new SearchStep.Continue();
        if (!missing.isEmpty()) return new SearchStep.Pending(missing);
        if (cycleTail != null) {
            return result = new SearchStep.Cycle(chain(cycleTail).stream().map(graph::directedId).toList());
        }
        if (deadEnd != null) return result = deadEnd;
        return new SearchStep.Continue();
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
            var edge = graph.geometry(cursor.edgeId());
            var turnout = graph.switchRegion(cursor.direction() == Direction.FORWARD ? edge.toNode() : edge.fromNode());
            if (turnout != null) touched.add(turnout);
        }
        Collections.reverse(path);
        return path;
    }
}
