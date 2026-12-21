package dev.hexie.renderer.mc;

import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.PresentationFrame;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.*;

/**
 * One of the render thread's two frame buffers. Retain attachment order while the
 * graph is stable. Consumers that know last frame's row must still validate its ID.
 */
public final class WorldPoseTable extends AbstractMap<Long, Pose> {
    private static final int MISSING = -2; // Row -1 is a real world-space root.
    private final Long2IntOpenHashMap rows = new Long2IntOpenHashMap();
    private List<GroupPose> inputs = List.of();
    private Object layoutKey = new Object();
    private float partial;
    private int[] parent = new int[0], order = new int[0];
    private byte[] visited = new byte[0];
    private Pose[] world = new Pose[0];
    private InstanceStyle[] styles = new InstanceStyle[0];
    private Map<Long, InstanceStyle> overrides = Map.of();

    WorldPoseTable() {
        rows.defaultReturnValue(-1);
    }

    /** Attachment identity for draw counts. Tint or lamp changes do not detach any group. */
    public Object layoutKey() {
        return layoutKey;
    }

    public int row(long id, int hint) {
        return hint >= 0 && hint < inputs.size() && inputs.get(hint).groupId() == id ? hint : rows.get(id);
    }

    public Pose poseAt(int row) {
        return row < 0 ? null : world[row];
    }

    public InstanceStyle styleAt(int row) {
        return row < 0 ? null : styles[row];
    }

    Map<Long, InstanceStyle> overrides() {
        return overrides;
    }

    @Override public int size() { return inputs.size(); }

    @Override public Pose get(Object key) {
        return key instanceof Long id ? poseAt(rows.get(id.longValue())) : null;
    }

    @Override public boolean containsKey(Object key) { return get(key) != null; }

    @Override public Set<Entry<Long, Pose>> entrySet() {
        return new AbstractSet<>() {
            @Override public int size() { return inputs.size(); }

            @Override public Iterator<Entry<Long, Pose>> iterator() {
                return new Iterator<>() {
                    int i;
                    @Override public boolean hasNext() { return i < inputs.size(); }
                    @Override public Entry<Long, Pose> next() {
                        if (!hasNext()) throw new NoSuchElementException();
                        return Map.entry(inputs.get(i).groupId(), world[i++]);
                    }
                };
            }
        };
    }

    private static boolean sameLink(GroupPose a, GroupPose b) {
        return a == b || (a.groupId() == b.groupId() && a.attachParentId() == b.attachParentId());
    }

    private boolean rebuild(List<GroupPose> poses) {
        int n = poses.size();
        // A bad graph must not leave an apparently valid layout in this buffer.
        inputs = List.of();
        rows.clear();
        if (order.length < n || order.length > 4L * n + 256) {
            int capacity = n + (n >> 3);
            parent = new int[capacity];
            order = new int[capacity];
            world = new Pose[capacity];
            styles = new InstanceStyle[capacity];
            visited = new byte[capacity];
            rows.trim();
            rows.ensureCapacity(capacity);
        } else {
            Arrays.fill(visited, 0, n, (byte) 0);
            Arrays.fill(world, n, world.length, null);
            Arrays.fill(styles, n, styles.length, null);
        }
        for (int i = 0; i < n; i++) {
            long id = poses.get(i).groupId();
            if (id == GroupPose.ROOT || rows.put(id, i) >= 0) throw new IllegalArgumentException("invalid group");
        }
        boolean complete = true;
        for (int i = 0; i < n; i++) {
            long id = poses.get(i).attachParentId();
            parent[i] = id == GroupPose.ROOT ? -1 : rows.getOrDefault(id, MISSING);
            if (parent[i] == MISSING) complete = false;
        }
        // Walk each unsolved chain once. Emit its parents first even for reversed input.
        int used = 0;
        for (int i = 0; i < n; i++) {
            int j = i, first = used;
            while (j >= 0 && visited[j] == 0) {
                visited[j] = 1;
                order[used++] = j;
                j = parent[j];
            }
            if (j >= 0 && visited[j] == 1) throw new IllegalArgumentException("attachment cycle");
            for (int a = first, b = used - 1; a < b; a++, b--) {
                int tmp = order[a];
                order[a] = order[b];
                order[b] = tmp;
            }
            for (int a = first; a < used; a++) visited[order[a]] = 2;
        }
        return complete;
    }

    // Independent providers may start or stop tracking on different frames. Only
    // publish chains that reach a real root. Never interpret a child as world space
    // or borrow the last pose of a vehicle which may have left the world.
    private PresentationFrame attachedFrame(PresentationFrame frame) {
        var poses = frame.poses();
        for (int j = 0; j < poses.size(); j++) {
            int i = order[j], up = parent[i];
            if (up >= 0 && parent[up] == MISSING) parent[i] = MISSING;
        }
        var live = new ArrayList<GroupPose>(poses.size());
        for (int i = 0; i < poses.size(); i++) {
            if (parent[i] != MISSING) live.add(poses.get(i));
        }
        var deforms = frame.deforms();
        if (!deforms.isEmpty()) deforms = deforms.stream().filter(d -> !detached(d.groupId())).toList();
        var lights = frame.lights();
        if (!lights.isEmpty()) lights = lights.stream()
                .filter(l -> !detached(l.ownerGroup()) && !detached(l.attachment())).toList();
        return new PresentationFrame(frame.frameId(), frame.partialTick(), live, deforms, lights);
    }

    private boolean detached(long group) {
        int row = rows.get(group);
        return row >= 0 && parent[row] == MISSING;
    }

    PresentationFrame resolve(PresentationFrame frame, WorldPoseTable previous) {
        List<GroupPose> next = frame.poses();
        int n = next.size();
        boolean sameGraph = inputs.size() == n;
        boolean sameLayout = previous != null && previous.size() == n;
        boolean sameStyle = sameLayout;
        boolean sharedLayout = sameLayout && layoutKey == previous.layoutKey;
        for (int i = 0; i < n && (sameGraph || sameLayout); i++) {
            GroupPose p = next.get(i);
            if (sameGraph) sameGraph = sameLink(p, inputs.get(i));
            if (sameLayout) {
                GroupPose old = previous.inputs.get(i);
                sameLayout = sharedLayout ? sameGraph : sameLink(p, old);
                sameStyle = sameStyle && sameLayout && (p.style() == old.style() || p.style().equals(old.style()));
            }
        }
        if ((!sameGraph || rows.size() != n) && !rebuild(next)) {
            frame = attachedFrame(frame);
            next = frame.poses();
            n = next.size();
            // Compact row hints and inherited styles in the original submission order.
            rebuild(next);
            sameLayout = sameStyle = false;
        }
        partial = frame.partialTick();
        Long2ObjectOpenHashMap<InstanceStyle> changed = null;
        for (int j = 0; j < n; j++) {
            int i = order[j], up = parent[i];
            GroupPose p = next.get(i);
            Pose base = up < 0 ? Pose.IDENTITY : world[up];
            GroupPose old = previous == null || i >= previous.size() ? null : previous.inputs.get(i);
            boolean reusable = (sameLayout || old != null && sameLink(p, old))
                    && p.evaluatedOrCurr() == old.evaluatedOrCurr()
                    && (p.prevForInterp().isEmpty() ? old.prevForInterp().isEmpty()
                            : partial == previous.partial && p.prevForInterp() == old.prevForInterp())
                    && (up < 0 || previous.world[previous.parent[i]] == base);
            world[i] = reusable ? previous.world[i] : base.compose(p.localAt(partial));
            if (sameStyle) {
                styles[i] = previous.styles[i];
            } else {
                InstanceStyle inherited = up < 0 ? null : styles[up];
                if (sameLayout && p.style() == old.style() && (up < 0 || inherited == previous.styles[up])) {
                    styles[i] = previous.styles[i];
                } else {
                    InstanceStyle style = inherited == null ? p.style() : inherited.compose(p.style());
                    styles[i] = style.isDefault() ? null : style;
                }
                if (styles[i] != null) {
                    if (changed == null) changed = new Long2ObjectOpenHashMap<>();
                    changed.put(p.groupId(), styles[i]);
                }
            }
        }
        layoutKey = sameLayout ? previous.layoutKey : new Object();
        overrides = sameStyle ? previous.overrides : (changed == null ? Map.of() : changed);
        inputs = next;
        return frame;
    }
}
