package dev.hexie.renderer.parse;

import dev.hexie.renderer.Vec;
import dev.hexie.renderer.parse.PlaneFrame.UV;
import java.util.ArrayList;
import java.util.List;

import static dev.hexie.renderer.parse.PlaneFrame.UV.cross2D;
import static dev.hexie.renderer.parse.PlaneFrame.UV.distSq;

/** The first continuous shell under the opening. Depth increases towards the carriage interior. */
record WindowDepthField(List<Cap> entries, List<Cap> exits, double minEntry, double fallbackExit,
                        boolean zeroThickness, double maxEntry, double maxExit) {
    static final double THICKNESS_EPS = 4e-3;
    private static final double LAYER_GAP_EPS = 2e-2;
    static final double NORMAL_DOT_MIN = 0.25;
    // Only cut geometry on the aimed block/surface plane (never bridge across open air to a distant wall in the same section!)
    private static final double PLANE_ENTRY_MIN_W = -0.85;
    private static final double PLANE_ENTRY_MAX_W = 1.05;
    private static final double MAX_LAYER_THICKNESS = 1.35;

    /** Retain the clipped centroid and the original input order through layer selection and cutting. */
    record Cap(int index, Vec normal, double alignment, boolean translucent, UV a, UV b, UV c,
               double da, double db, double dc, double det, UV mid) {
        boolean covers(UV p) {
            double s = Math.signum(det);
            return cross2D(a, b, p) * s >= -1e-6 && cross2D(b, c, p) * s >= -1e-6 && cross2D(c, a, p) * s >= -1e-6;
        }
        double depthAt(UV p) {
            return da + cross2D(a, p, c) / det * (db - da) + cross2D(a, b, p) / det * (dc - da);
        }

        double depth() { return depthAt(mid); }

        double minDepth() { return Math.min(depth(), Math.min(da, Math.min(db, dc))); }

        double maxDepth() { return Math.max(depth(), Math.max(da, Math.max(db, dc))); }

        boolean canAnchorLayer() {
            double limit = PLANE_ENTRY_MAX_W + MAX_LAYER_THICKNESS;
            if (Math.max(da, Math.max(db, dc)) < PLANE_ENTRY_MIN_W || Math.min(da, Math.min(db, dc)) > limit) {
                return false;
            }
            double d = depth();
            return d >= PLANE_ENTRY_MIN_W && d <= (isEntry() ? PLANE_ENTRY_MAX_W : limit);
        }

        boolean isEntry() { return alignment < -NORMAL_DOT_MIN; }

        double nearestVertexDepth(UV p) {
            double d0 = distSq(p, a), d1 = distSq(p, b), d2 = distSq(p, c);
            if (d0 <= d1 && d0 <= d2) return da;
            return d1 <= d2 ? db : dc;
        }
        double distanceSquared(UV p) {
            return Math.min(distSq(p, mid), Math.min(distSq(p, a), Math.min(distSq(p, b), distSq(p, c))));
        }
    }

    static WindowDepthField locate(List<Cap> caps) {
        var candidates = new ArrayList<Cap>();
        var backs = new ArrayList<Cap>();
        double minEntry = Double.POSITIVE_INFINITY;
        for (Cap cap : caps) {
            if (!cap.canAnchorLayer()) continue;
            if (cap.isEntry()) {
                candidates.add(cap);
                minEntry = Math.min(minEntry, cap.minDepth());
            } else {
                backs.add(cap);
            }
        }
        if (candidates.isEmpty()) return null;

        var entries = new ArrayList<Cap>(candidates.size());
        double maxEntry = minEntry;
        for (Cap cap : candidates) {
            if (behindExit(cap, backs, Double.NEGATIVE_INFINITY, THICKNESS_EPS)) continue;
            entries.add(cap);
            maxEntry = Math.max(maxEntry, cap.maxDepth());
        }
        if (entries.isEmpty()) entries = candidates;

        var exits = new ArrayList<Cap>();
        double minExit = Double.POSITIVE_INFINITY;
        for (Cap cap : backs) {
            double front = frontDepth(entries, cap.mid);
            double depth = cap.depth();
            if (!Double.isFinite(front) || front >= depth - THICKNESS_EPS || depth - front > MAX_LAYER_THICKNESS) continue;
            if (behindExit(cap, backs, front + THICKNESS_EPS, LAYER_GAP_EPS)) continue;
            exits.add(cap);
            minExit = Math.min(minExit, depth);
        }
        // Disjoint triangle tessellations may leave no front surface directly over a back centroid.
        if (exits.isEmpty()) {
            for (Cap cap : backs) {
                double depth = cap.depth();
                if (depth > minEntry + THICKNESS_EPS && depth <= maxEntry + MAX_LAYER_THICKNESS
                        && depth < minExit + LAYER_GAP_EPS) {
                    exits.add(cap);
                    minExit = Math.min(minExit, depth);
                }
            }
        }

        boolean thin = !Double.isFinite(minExit) || minExit - minEntry <= THICKNESS_EPS;
        double fallback = thin ? minEntry : minExit;
        double maxExit = fallback;
        for (Cap cap : exits) maxExit = Math.max(maxExit, cap.maxDepth());
        if (thin) {
            exits.clear();
            for (Cap cap : backs) {
                if (Math.abs(cap.depth() - minEntry) <= THICKNESS_EPS) exits.add(cap);
            }
        }
        return new WindowDepthField(entries, exits, minEntry, fallback, thin, maxEntry, maxExit);
    }

    private static boolean behindExit(Cap cap, List<Cap> backs, double after, double gap) {
        double limit = cap.depth() - gap;
        for (Cap back : backs) {
            if (back == cap || !back.covers(cap.mid)) continue;
            double d = back.depthAt(cap.mid);
            if (d > after && d < limit) return true;
        }
        return false;
    }

    private static double frontDepth(List<Cap> entries, UV p) {
        double best = Double.POSITIVE_INFINITY;
        for (Cap cap : entries) {
            if (cap.covers(p)) best = Math.min(best, cap.depthAt(p));
        }
        return best;
    }

    private static double nearestDepth(List<Cap> caps, UV p, double after, double limit, double fallback) {
        double bestDist = Double.POSITIVE_INFINITY;
        for (Cap cap : caps) {
            double d = cap.nearestVertexDepth(p);
            if (d <= after || d > limit) continue;
            double dist = cap.distanceSquared(p);
            if (dist < bestDist) {
                bestDist = dist;
                fallback = d;
            }
        }
        return fallback;
    }

    private double entryDepthAt(UV p) {
        double d = frontDepth(entries, p);
        return Double.isFinite(d) ? d
                : nearestDepth(entries, p, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, minEntry);
    }

    double exitDepthAt(UV p, double wIn) {
        if (zeroThickness) return wIn;
        double after = wIn + THICKNESS_EPS, limit = wIn + MAX_LAYER_THICKNESS;
        double best = Double.POSITIVE_INFINITY;
        for (Cap cap : exits) {
            if (!cap.covers(p)) continue;
            double d = cap.depthAt(p);
            if (d > after && d <= limit && d < best) best = d;
        }
        if (Double.isFinite(best)) return best;
        return nearestDepth(exits, p, after, limit, Math.min(limit, Math.max(after, fallbackExit)));
    }

    boolean hiddenByOpaqueEntry(Cap cap) {
        if (!cap.translucent) return false;
        for (Cap front : entries) {
            if (!front.translucent && front.covers(cap.mid)
                    && Math.abs(front.depthAt(cap.mid) - cap.depth()) <= LAYER_GAP_EPS) return true;
        }
        return false;
    }

    boolean cuts(Cap cap) {
        double d = cap.depth();
        if (cap.isEntry()) {
            return d >= minEntry - LAYER_GAP_EPS && d <= maxEntry + LAYER_GAP_EPS
                    && !behindExit(cap, exits, Double.NEGATIVE_INFINITY, THICKNESS_EPS);
        }
        if (cap.alignment <= NORMAL_DOT_MIN) return false;
        double front = entryDepthAt(cap.mid);
        if (zeroThickness) return Math.abs(d - front) <= THICKNESS_EPS;
        return d > front + THICKNESS_EPS && d <= maxExit + LAYER_GAP_EPS
                && !behindExit(cap, exits, front + THICKNESS_EPS, LAYER_GAP_EPS);
    }
}
