package willow.train.hexie.mc.neoforge1211.itrains.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.LayoutMember;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Edit;
import static willow.train.hexie.mc.neoforge1211.itrains.client.ProLayout.*;

/** A group exists only while all server-issued slots exist together in the current carriage.
 * Never infer missing members from cells: placing the same item again cannot revive a group. */
record ProGroup(UUID id, ProPattern pattern, List<Edit> members) {
    static LayoutMember tag(ProLayout layout, Edit item) {
        if (item.beforeSticker() != null) return item.beforeSticker().member();
        var cell = layout.cells.get(item.cell());
        return item.beforeSeat() != null && cell != null && cell.payload() instanceof FreePlaceCellData data
                ? data.member() : null;
    }

    static Map<UUID, ProGroup> scan(ProLayout layout) {
        Map<UUID, Map<Integer, Edit>> indexed = new LinkedHashMap<>();
        var invalid = new java.util.HashSet<UUID>();
        for (var item : layout.objects) {
            if (!window(item) && !furniture(item)) continue;
            var m = tag(layout, item);
            if (m == null) continue;
            if (indexed.computeIfAbsent(m.group(), key -> new HashMap<>()).put(m.index(), item) != null)
                invalid.add(m.group());
        }
        Map<UUID, ProGroup> groups = new LinkedHashMap<>();
        indexed.forEach((id, map) -> {
            if (invalid.contains(id) || !map.containsKey(0)) return;
            List<Edit> ordered = new ArrayList<>(map.size());
            for (int i = 0; i < map.size(); i++) {
                var e = map.get(i);
                if (e == null || tag(layout, e).count() != map.size()) return;
                ordered.add(e);
            }
            var pattern = ProPattern.decode(tag(layout, ordered.getFirst()).recipe());
            if (pattern == null) return;
            Edit seed = ordered.getFirst();
            if (!window(seed) && (pattern.fixed() || pattern.array().joint())) return;
            if (window(seed) && (pattern.array().columns != 1 || pattern.array().oppositeColumns != 1)) return;
            groups.put(id, new ProGroup(id, pattern, List.copyOf(ordered)));
        });
        return groups;
    }

    Array restore(ProLayout layout) {
        var a = pattern.array().copy();
        // Archive rotation and reversal can change the sign of the carriage's long axis.
        if (!pattern.fixed() && a.rows() > 1 && members.size() > 1) {
            var p = point(members.getFirst());
            var q = point(members.get(1));
            double delta = along(layout.scene, q) - along(layout.scene, p);
            if (Math.abs(delta) > 1e-4) a.reverse = delta < 0;
        }
        return a;
    }

    record Changes(List<Edit> edits, Edit occupiedRack, boolean incompatible) {}

    Changes reconcile(ProLayout layout, List<Edit> proposed) {
        Map<Cell, Edit> furniture = new LinkedHashMap<>();
        Map<Face, ArrayDeque<StickerEntry>> panes = new LinkedHashMap<>();
        for (var e : members) {
            if (seat(e)) furniture.put(e.cell(), e);
            else panes.computeIfAbsent(e.beforeSticker().facing(), f -> new ArrayDeque<>()).add(e.beforeSticker());
        }
        var next = new ArrayList<Edit>();
        boolean incompatible = false;
        for (var e : proposed) {
            if (seat(e)) {
                var old = furniture.remove(e.cell());
                if (old != null && rack(old) != rack(e)) incompatible = true;
                next.add(Edit.seat(e.cell(), old == null ? null : old.beforeSeat(), e.afterSeat()));
            } else {
                var pane = e.afterSticker();
                var onSide = panes.get(pane.facing());
                var old = onSide == null ? null : onSide.pollFirst();
                // Preserve each sash's state unless the user deliberately changed the opening.
                if (old != null) {
                    var motion = pane.window().motion();
                    var original = members.getFirst().beforeSticker().window().motion();
                    var initial = WindowMechanics.convert(original, motion.style());
                    var converted = WindowMechanics.convert(old.window().motion(), motion.style());
                    if (!pattern.fixed() && motion.inner() == initial.inner())
                        motion = motion.withOpening(false, converted.inner());
                    if (!pattern.fixed() && motion.outer() == initial.outer())
                        motion = motion.withOpening(true, converted.outer());
                    pane = WindowMechanics.withMotion(pane, motion).withNewId(old.id());
                }
                next.add(Edit.sticker(old, pane));
            }
        }
        Edit full = null;
        for (var e : furniture.values()) {
            next.add(remove(e));
            var cell = layout.cells.get(e.cell());
            if (full == null && rack(e) && cell != null && cell.payload() instanceof FreePlaceCellData data
                    && data.hasCargo()) full = e;
        }
        for (var side : panes.values()) for (var old : side) next.add(Edit.sticker(old, null));
        return new Changes(List.copyOf(next), full, incompatible);
    }
}
