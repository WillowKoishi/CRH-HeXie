package willow.train.hexie.custom.workbench;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;

/** Immutable edits to the outliner. A batch copies only the branches that actually change. */
final class WorkbenchTree {
    private WorkbenchTree() {}

    // Store the path, not a Node from a particular draft. Position, rotation, label and box
    // edits keep every path valid even when they replace whole branches of immutable nodes.
    record Path(String id, Path parent, int slot, int depth) {
        Node resolve(List<Node> roots) {
            return (parent == null ? roots : parent.resolve(roots).children()).get(slot);
        }

        Mat4 matrix(List<Node> roots, Mat4 base) {
            if (parent == null) return base.mul(roots.get(slot).localMatrix());
            int[] slots = new int[depth + 1];
            for (Path p = this; p != null; p = p.parent) slots[p.depth] = p.slot;
            List<Node> siblings = roots;
            for (int index : slots) {
                Node node = siblings.get(index);
                base = base.mul(node.localMatrix());
                siblings = node.children();
            }
            return base;
        }

        int rootSlot() {
            return parent == null ? slot : parent.rootSlot();
        }

        String parentId() {
            return parent == null ? null : parent.id;
        }

        boolean below(String ancestor) {
            for (Path p = parent; p != null; p = p.parent) if (p.id.equals(ancestor)) return true;
            return false;
        }
    }

    static final class Index {
        private final Map<String, Path> paths = new HashMap<>();

        Index(List<Node> roots) {
            add(roots, null);
        }

        private void add(List<Node> nodes, Path parent) {
            for (int i = 0; i < nodes.size(); i++) {
                var node = nodes.get(i);
                var path = new Path(node.id(), parent, i, parent == null ? 0 : parent.depth + 1);
                paths.putIfAbsent(node.id(), path);
                add(node.children(), path);
            }
        }

        Path path(String id) {
            return paths.get(id);
        }
    }

    static boolean samePaths(List<Node> previous, List<Node> next) {
        if (previous == next) return true;
        if (previous.size() != next.size()) return false;
        for (int i = 0; i < previous.size(); i++) {
            Node before = previous.get(i), after = next.get(i);
            if (before == after) continue;
            if (!before.id().equals(after.id()) || !samePaths(before.children(), after.children())) return false;
        }
        return true;
    }

    static List<Node> selectedRoots(List<Node> roots, Set<String> selected) {
        var byId = new HashMap<String, Node>();
        collect(roots, selected, byId);
        var ordered = new ArrayList<Node>(byId.size());
        for (String id : selected) {
            Node node = byId.get(id);
            if (node != null) ordered.add(node);
        }
        return ordered;
    }

    private static void collect(List<Node> nodes, Set<String> selected, Map<String, Node> result) {
        for (Node node : nodes) {
            if (selected.contains(node.id())) result.put(node.id(), node);
            else if (!node.children().isEmpty()) collect(node.children(), selected, result);
            if (result.size() == selected.size()) break;
        }
    }

    static List<Node> edit(List<Node> nodes, UnaryOperator<Node> change) {
        return rewrite(nodes, change, Map.of());
    }

    static List<Node> duplicate(List<Node> nodes, Map<String, Node> copies) {
        return rewrite(nodes, UnaryOperator.identity(), copies);
    }

    /** Visit children first, so a parent edit also contains edits to selected descendants. */
    private static List<Node> rewrite(List<Node> nodes, UnaryOperator<Node> change, Map<String, Node> copies) {
        return mapSiblings(nodes, node -> {
            if (!node.children().isEmpty()) {
                var kids = rewrite(node.children(), change, copies);
                if (kids != node.children()) node = node.withChildren(kids);
            }
            return change.apply(node);
        }, copies);
    }

    static List<Node> mapSiblings(List<Node> nodes, UnaryOperator<Node> change) {
        return mapSiblings(nodes, change, Map.of());
    }

    private static List<Node> mapSiblings(List<Node> nodes, UnaryOperator<Node> change, Map<String, Node> copies) {
        List<Node> result = null;
        for (int i = 0; i < nodes.size(); i++) {
            Node original = nodes.get(i);
            Node next = change.apply(original);
            Node copy = copies.get(original.id());
            if (result == null) {
                if (original == next && copy == null) continue;
                result = new ArrayList<>(nodes.size() + 1);
                result.addAll(nodes.subList(0, i));
            }
            if (next != null) result.add(next);
            if (copy != null) result.add(copy);
        }
        return result == null ? nodes : result;
    }

    /** Destination and capacity have already been checked. The index refers to siblings after removal. */
    static List<Node> move(List<Node> roots, List<Node> moved, String parentId, int index) {
        var ids = new HashSet<String>();
        for (Node node : moved) ids.add(node.id());
        var updated = edit(roots, node -> {
            if (ids.contains(node.id())) return null;
            return node.id().equals(parentId) ? node.withChildren(insert(node.children(), moved, index)) : node;
        });
        return parentId == null ? insert(updated, moved, index) : updated;
    }

    private static List<Node> insert(List<Node> siblings, List<Node> moved, int index) {
        var result = new ArrayList<>(siblings);
        result.addAll(Math.max(0, Math.min(siblings.size(), index)), moved);
        return result;
    }
}
