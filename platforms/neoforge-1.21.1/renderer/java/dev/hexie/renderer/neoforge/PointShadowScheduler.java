package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ForwardLight;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import static dev.hexie.renderer.mc.ForwardLight.MAX_POINT_LAMPS;

/** Assigns lamp cubemaps and budgets their six faces. Only completed draws retire work. */
final class PointShadowScheduler {
    private static final int ALL_FACES = 0x3F;
    private static final int DISTANT_CADENCE = 4;
    private static final double NEAR_DISTANCE = 24.0;
    private static final double SLOT_HYSTERESIS_BLOCKS = 4.0;
    private static final double MAX_POINT_LAMP_RANGE = 136.0;

    record Revisions(long boxes, long triangles, long dynamic) {}
    record FaceJob(int slot, int mask, boolean highPriority, Vec position, float radius) {}
    private record LampCand(ForwardLight.Lamp lamp, double effDist) {}

    private static final class Slot {
        long lampId, lastUsedFrame, lastDrawFrame;
        Vec position, refreshOrigin;
        double radius, refreshRadius;
        Revisions seen;
        int rendered, dirty, deferred;

        boolean occupied() { return seen != null; }
        boolean complete() { return rendered == ALL_FACES; }

        void refresh() {
            refreshOrigin = position;
            refreshRadius = radius;
            dirty = ALL_FACES;
            deferred = 0;
        }
    }

    private final Slot[] slots = new Slot[MAX_POINT_LAMPS];
    private final Long2IntOpenHashMap renderedSlots = new Long2IntOpenHashMap(MAX_POINT_LAMPS);
    private final ArrayList<LampCand> candidates = new ArrayList<>(128);
    private final int[] matched = new int[MAX_POINT_LAMPS];
    private final boolean[] assigned = new boolean[MAX_POINT_LAMPS];
    private final boolean[] willComplete = new boolean[MAX_POINT_LAMPS];
    private final IntArrayList urgent = new IntArrayList();
    private final IntArrayList nearby = new IntArrayList();
    private final IntArrayList moving = new IntArrayList();
    private final IntArrayList remaining = new IntArrayList();
    private final ArrayList<ForwardLight.ShadowedLamp> selected = new ArrayList<>(128);
    private final ArrayList<FaceJob> jobs = new ArrayList<>(32);
    private final DynamicChanges changes = new DynamicChanges();
    private long frame;

    PointShadowScheduler() {
        renderedSlots.defaultReturnValue(-1);
        Arrays.setAll(slots, i -> new Slot());
    }

    void clear() {
        for (Slot slot : slots) {
            slot.seen = null;
            slot.position = slot.refreshOrigin = null;
            slot.rendered = slot.dirty = slot.deferred = 0;
            slot.lastDrawFrame = 0L;
        }
        renderedSlots.clear();
        candidates.clear();
        selected.clear();
        jobs.clear();
        changes.reset();
    }

    void invalidateAtlas() {
        for (Slot slot : slots) {
            slot.rendered = 0;
            if (slot.occupied()) slot.refresh();
        }
    }

    List<FaceJob> jobs() { return jobs; }

    List<ForwardLight.ShadowedLamp> plan(long frame, Vec focus, List<ForwardLight.Lamp> lamps,
                                       int maxLamps, int faceBudget, Revisions revisions,
                                       List<double[]> dirtyTerrain, List<double[]> previous, List<double[]> current) {
        this.frame = frame;
        jobs.clear();
        selected.clear();
        candidates.clear();
        changes.reset();
        if (maxLamps <= 0 || lamps == null || lamps.isEmpty()) return List.of();

        int count = rank(focus, lamps, Math.min(MAX_POINT_LAMPS, maxLamps));
        matchSlots(count);
        changes.collect(previous, current);
        urgent.clear();
        nearby.clear();
        moving.clear();
        remaining.clear();
        for (int i = 0; i < count; i++) {
            updateSlot(matched[i], candidates.get(i).lamp, focus, revisions, dirtyTerrain);
        }

        Arrays.fill(willComplete, false);
        faceBudget -= schedule(urgent, faceBudget, true);
        faceBudget -= schedule(nearby, Math.min(faceBudget, 16), true);
        faceBudget -= schedule(moving, Math.min(faceBudget, 8), false);
        schedule(remaining, Math.min(faceBudget, 6), false);

        for (int i = 0; i < count; i++) {
            int index = matched[i];
            if (slots[index].complete() || willComplete[index]) {
                selected.add(new ForwardLight.ShadowedLamp(candidates.get(i).lamp, index));
            }
        }
        return List.copyOf(selected);
    }

    private int rank(Vec focus, List<ForwardLight.Lamp> lamps, int limit) {
        renderedSlots.clear();
        for (int i = 0; i < slots.length; i++) {
            if (slots[i].complete()) renderedSlots.put(slots[i].lampId, i);
        }
        double maxRangeSq = MAX_POINT_LAMP_RANGE * MAX_POINT_LAMP_RANGE;
        double fx = focus.x(), fy = focus.y(), fz = focus.z();
        for (int i = 0, sz = lamps.size(); i < sz; i++) {
            var lamp = lamps.get(i);
            var src = lamp.source();
            if (!src.enabled() || src.intensity() <= 0.0 || src.radius() <= 0.25) continue;
            Vec lp = lamp.position();
            double dx = lp.x() - fx, dy = lp.y() - fy, dz = lp.z() - fz;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (d2 > maxRangeSq) continue;
            double dist = Math.sqrt(d2);
            double effDist = renderedSlots.containsKey(src.lightId())
                    ? Math.max(0.0, dist - SLOT_HYSTERESIS_BLOCKS) : dist;
            candidates.add(new LampCand(lamp, effDist));
        }
        if (candidates.size() > limit) candidates.sort(Comparator.comparingDouble(LampCand::effDist));
        return Math.min(candidates.size(), limit);
    }

    private void matchSlots(int count) {
        // Reserve all existing assignments before recycling any slot.
        Arrays.fill(assigned, false);
        for (int i = 0; i < count; i++) {
            long id = candidates.get(i).lamp.source().lightId();
            int index = renderedSlots.get(id);
            if (index < 0 || assigned[index]) index = findExisting(id);
            matched[i] = index;
            if (index >= 0) assigned[index] = true;
        }
        for (int i = 0; i < count; i++) {
            if (matched[i] >= 0) continue;
            int index = leastRecentlyUsed();
            assigned[index] = true;
            matched[i] = index;
        }
    }

    private int findExisting(long id) {
        for (int i = 0; i < slots.length; i++) {
            if (!assigned[i] && slots[i].occupied() && slots[i].lampId == id) return i;
        }
        return -1;
    }

    private int leastRecentlyUsed() {
        int oldest = -1;
        for (int i = 0; i < slots.length; i++) {
            if (assigned[i]) continue;
            if (!slots[i].occupied()) return i;
            if (oldest < 0 || slots[i].lastUsedFrame < slots[oldest].lastUsedFrame) oldest = i;
        }
        return oldest;
    }

    private void updateSlot(int index, ForwardLight.Lamp lamp, Vec focus, Revisions revisions,
                            List<double[]> dirtyTerrain) {
        Slot slot = slots[index];
        long id = lamp.source().lightId();
        Vec p = lamp.position();
        slot.position = p;
        slot.radius = Math.max(2.0, lamp.source().radius());
        double distance = Math.hypot(p.x() - focus.x(), p.z() - focus.z());
        boolean near = distance < NEAR_DISTANCE;
        boolean reassigned = !slot.occupied() || slot.lampId != id;
        double travel = reassigned ? 0.0 : Math.abs(slot.refreshOrigin.x() - p.x())
                + Math.abs(slot.refreshOrigin.y() - p.y()) + Math.abs(slot.refreshOrigin.z() - p.z());
        boolean moved = travel > (distance > NEAR_DISTANCE ? 0.32 : 0.14)
                || Math.abs(slot.refreshRadius - slot.radius) > 0.08;
        if (reassigned) {
            slot.rendered = 0;
            slot.lampId = id;
            slot.refresh();
        } else if (moved || needsFullRefresh(slot, revisions, dirtyTerrain)) {
            slot.refresh();
        } else {
            // Keep every changed face, even if this distant lamp cannot draw until a later frame.
            if (slot.seen.dynamic != revisions.dynamic && slot.dirty != ALL_FACES) {
                slot.deferred |= changes.faceMask(p, slot.radius + 1.0);
            }
            if (near || frame - slot.lastDrawFrame >= DISTANT_CADENCE) {
                slot.dirty |= slot.deferred;
                slot.deferred = 0;
            }
        }
        slot.seen = revisions;
        slot.lastUsedFrame = frame;
        if (!slot.complete()) urgent.add(index);
        else if (slot.dirty != 0) {
            if (near) nearby.add(index);
            else if (travel > 1.0) moving.add(index);
            else remaining.add(index);
        }
    }

    private boolean needsFullRefresh(Slot slot, Revisions revisions, List<double[]> dirtyTerrain) {
        // The current bounds only describe changes since the preceding frame.
        if (slot.lastUsedFrame != frame - 1) return !slot.seen.equals(revisions);
        if (slot.seen.boxes == revisions.boxes && slot.seen.triangles == revisions.triangles) return false;
        Vec p = slot.position;
        return dirtyTerrain == null || intersectsAny(p.x(), p.y(), p.z(), slot.radius + 1.0, dirtyTerrain);
    }

    private int schedule(IntArrayList queue, int budget, boolean highPriority) {
        int used = 0;
        for (int i = 0; i < queue.size() && used < budget; i++) {
            int index = queue.getInt(i);
            Slot slot = slots[index];
            int pending = slot.complete() ? slot.dirty : ALL_FACES & ~slot.rendered;
            int mask = takeFaceBits(pending, budget - used);
            if (mask == 0) continue;
            jobs.add(new FaceJob(index, mask, highPriority, slot.position, (float) slot.radius));
            used += Integer.bitCount(mask);
            willComplete[index] = (slot.rendered | mask) == ALL_FACES;
        }
        return used;
    }

    void rendered(FaceJob job) {
        Slot slot = slots[job.slot];
        slot.rendered |= job.mask;
        slot.dirty &= ~job.mask;
        slot.deferred &= ~job.mask;
        slot.lastDrawFrame = frame;
    }

    private static int takeFaceBits(int mask, int limit) {
        int out = 0, taken = 0;
        for (int face = 0; face < 6 && taken < limit; face++) {
            int bit = 1 << face;
            if ((mask & bit) != 0) {
                out |= bit;
                taken++;
            }
        }
        return out;
    }

    /** A different pose or mesh produces a different bounds object even when
     * the six coordinates coincide. Both old and new silhouettes need updating. */
    private static final class DynamicChanges {
        private final ArrayList<double[]> changed = new ArrayList<>(32);
        private double x0, y0, z0, x1, y1, z1;

        void reset() {
            changed.clear();
            x0 = y0 = z0 = Double.POSITIVE_INFINITY;
            x1 = y1 = z1 = Double.NEGATIVE_INFINITY;
        }

        void collect(List<double[]> previous, List<double[]> current) {
            int shared = Math.min(previous.size(), current.size());
            for (int i = 0; i < shared; i++) {
                var old = previous.get(i);
                var next = current.get(i);
                if (old == next) continue;
                include(old);
                include(next);
            }
            for (int i = shared; i < previous.size(); i++) include(previous.get(i));
            for (int i = shared; i < current.size(); i++) include(current.get(i));
        }

        private void include(double[] b) {
            changed.add(b);
            x0 = Math.min(x0, b[0]); y0 = Math.min(y0, b[1]); z0 = Math.min(z0, b[2]);
            x1 = Math.max(x1, b[3]); y1 = Math.max(y1, b[4]); z1 = Math.max(z1, b[5]);
        }

        int faceMask(Vec p, double radius) {
            if (p.x() + radius < x0 || p.x() - radius > x1
                    || p.y() + radius < y0 || p.y() - radius > y1
                    || p.z() + radius < z0 || p.z() - radius > z1) return 0;
            return intersectedFaceMask(p.x(), p.y(), p.z(), radius, changed);
        }
    }

    private static boolean intersectsAny(double px, double py, double pz, double r, List<double[]> bounds) {
        if (bounds.isEmpty()) return false;
        double r2 = r * r;
        for (double[] b : bounds) {
            if (distanceSquared(px, py, pz, b) <= r2) return true;
        }
        return false;
    }

    private static int intersectedFaceMask(double px, double py, double pz, double r, List<double[]> bounds) {
        if (bounds.isEmpty()) return 0;
        double r2 = r * r;
        int mask = 0;
        for (int i = 0, n = bounds.size(); i < n; i++) {
            double[] b = bounds.get(i);
            if (distanceSquared(px, py, pz, b) > r2) continue;
            if (b[3] >= px) mask |= 1;      // +X
            if (b[0] <= px) mask |= 2;      // -X
            if (b[4] >= py) mask |= 4;      // +Y
            if (b[1] <= py) mask |= 8;      // -Y
            if (b[5] >= pz) mask |= 16;     // +Z
            if (b[2] <= pz) mask |= 32;     // -Z
            if (mask == ALL_FACES) return ALL_FACES;
        }
        return mask;
    }

    private static double distanceSquared(double x, double y, double z, double[] bounds) {
        double dx = GeometryBounds.intervalDistance(x, bounds[0], bounds[3]);
        double dy = GeometryBounds.intervalDistance(y, bounds[1], bounds[4]);
        double dz = GeometryBounds.intervalDistance(z, bounds[2], bounds[5]);
        return dx * dx + dy * dy + dz * dz;
    }
}
