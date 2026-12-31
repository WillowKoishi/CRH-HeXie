package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath.UV;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;

import static willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.*;

/**
 * Channel C insert in the permanent Channel F frame. All coordinates are relative to
 * the middle of the clear opening. The world, carriage and both previews use the
 * same tracks, aperture clipping, meeting rails and hinge.
 */
public final class WindowSashMesh {
    private WindowSashMesh() {}

    /** A disjoint set of convex pieces. A null host mask means an unrestricted preview. */
    public static List<List<UV>> aperture(WindowParams w, List<List<UV>> mask) {
        double x = w.width() * .5 - w.frameThickness(), y = w.height() * .5 - w.frameThickness();
        if (x < .0005 || y < .0005) return List.of();
        double r = Math.max(0, w.effectiveCornerRadius() - w.frameThickness());
        var inner = deduplicateLoop(StickerPlaneMath.sampleRoundedRect(0, 0, x, y, r, ROUNDED_CORNER_STEPS));
        if (mask == null) return List.of(inner);
        var pieces = new ArrayList<List<UV>>();
        double area = 0;
        for (var cap : mask) {
            var piece = clipByConvexLoop2D(cap, inner);
            if (!isNonDegenerateUv(piece)) continue;
            pieces.add(StickerPlaneMath.ensureCcw(piece));
            area += area(piece);
        }
        // Avoid interior triangle seams on a continuous wall and keep sliding cheap.
        return Math.abs(area(inner) - area) < 1e-7 ? List.of(inner) : List.copyOf(pieces);
    }

    private static double area(List<UV> loop) {
        double area = 0;
        UV a = loop.get(loop.size() - 1);
        for (UV b : loop) {
            area += a.u() * b.v() - b.u() * a.v();
            a = b;
        }
        return Math.abs(area * .5);
    }

    // Colour is per side of the glass seat. The exposed metal pressure strip on a 25G
    // must hide the interior rubber even in renderers which draw both triangle windings.
    static final int RUBBER = 0x191C1E;
    static final int WEATHER_LIP = 0x434749;

    private static List<UV> rounded(double x, double bottom, double top, double radius) {
        if (top <= bottom || x <= 0) return List.of();
        return deduplicateLoop(StickerPlaneMath.sampleRoundedRect(
                0, (top + bottom) * .5, x, (top - bottom) * .5, radius, ROUNDED_CORNER_STEPS));
    }

    /** An installed fixed window already has glass from the structural cut. */
    public static void appendFixedSeal(List<Tri> triangles, WindowParams w, Vec center, Vec u, Vec v,
                                       Vec normal, List<List<UV>> aperture) {
        insert(triangles, w, w.motion(), center, u, v, normal, aperture, w.frameArgb(), 0);
    }

    public static void append(List<Tri> triangles, WindowParams w, WindowMotion motion, Vec center,
                              Vec u, Vec v, Vec normal, List<List<UV>> aperture, boolean preview) {
        insert(triangles, w, motion, center, u, v, normal, aperture,
                preview ? framePreviewArgb(w) : w.frameArgb(), preview ? glassPreviewArgb(w) : w.glassArgb());
    }

    private static void insert(List<Tri> triangles, WindowParams w, WindowMotion motion, Vec center,
                               Vec u, Vec v, Vec normal, List<List<UV>> aperture, int frame, int glass) {
        if (aperture.isEmpty()) return;
        double x = w.width() * .5 - w.frameThickness(), y = w.height() * .5 - w.frameThickness();
        double rail = Math.min(.048, Math.min(x, y) * .12);
        int inward = motion.inwardPositive() ? 1 : -1;
        double depth = Math.min(.065, rail * 1.5);
        double track = depth * (motion.style() == WindowMotion.Style.DOUBLE_LIFT ? .33 : .27) * inward;
        double halfDepth = depth * switch (motion.style()) {
            case SEALED -> .15;
            case DOUBLE_LIFT -> .17;
            case HALF_LIFT -> .23;
            case INWARD_TILT -> .5;
        };
        double inset = rail * .49;
        double radius = Math.max(0, w.effectiveCornerRadius() - w.frameThickness());
        boolean clipped = aperture.size() != 1 || !aperture.equals(aperture(w, null));
        var fixed = new Pane(triangles, aperture, radius, clipped, center, u, v, normal, x, y, rail, halfDepth, frame, inward);
        switch (motion.style()) {
            case SEALED -> {
                double gasket = rail * .40;
                var opening = rounded(x - gasket, -y + gasket, y - gasket, radius - gasket);
                fixed.glazed(-y, y, null, null, opening, glass);
            }
            case DOUBLE_LIFT -> {
                // Preserve the chosen total tint when both leaves are shut.
                int alpha = (int) Math.round(255 * (1 - Math.sqrt(1 - (glass >>> 24) / 255.0)));
                int tint = (glass & 0xFFFFFF) | (alpha << 24);
                fixed.guides();
                fixed.shift(-track).fullLift(-y + 2 * y * motion.outer(), tint);
                fixed.shift(track).fullLift(-y + 2 * y * motion.inner(), tint);
            }
            case HALF_LIFT -> {
                var stationary = fixed.shift(-track);
                double travel = y * motion.inner();
                if (motion.reversed()) {
                    stationary.framed(-y, 0, inset, rail * .72, glass, rail * .26, true);
                    fixed.shift(track).halfLift(-travel, y - travel, glass, true);
                } else {
                    stationary.framed(0, y, rail * .72, inset, glass, rail * .26, true);
                    fixed.shift(track).halfLift(-y + travel, travel, glass, false);
                }
            }
            case INWARD_TILT -> {
                double hinge = -y + 2 * y * motion.hinge();
                boolean lower = motion.reversed();
                if (lower) {
                    fixed.framed(hinge, y, rail * .62, inset, glass, rail * .29, false);
                } else {
                    fixed.framed(-y, hinge, inset, rail * .62, glass, rail * .29, false);
                }
                double radians = inward * motion.inner() * Math.toRadians(lower ? -140 : 30);
                Vec up = v.scale(Math.cos(radians)).add(normal.scale(Math.sin(radians)));
                Vec n = normal.scale(Math.cos(radians)).subtract(v.scale(Math.sin(radians)));
                Vec origin = center.add(v.subtract(up).scale(hinge));
                var sash = new Pane(triangles, aperture, radius, clipped, origin, u, up, n, x, y, rail, halfDepth, frame, inward);
                double bottom = lower ? -y : hinge;
                double top = lower ? hinge : y;
                sash.framed(bottom, top, rail * (lower ? 1 : .52), rail * (lower ? .52 : 1), glass, rail * .38, false);
                sash.handle(0, (lower ? -1 : 1) * (y - rail * .58));
            }
        }
    }

    private record Pane(List<Tri> out, List<List<UV>> mask, double radius, boolean clipped,
                        Vec center, Vec u, Vec v, Vec normal,
                        double x, double y, double rail, double halfDepth, int frame, int inward) {
        Pane shift(double depth) {
            return new Pane(out, mask, radius, clipped, center.add(normal.scale(depth)), u, v, normal,
                    x, y, rail, halfDepth, frame, inward);
        }

        int color(int rgb) {
            return (frame & 0xFF000000) | rgb;
        }

        void halfLift(double bottom, double top, int glass, boolean down) {
            framed(bottom, top, rail * (down ? .56 : 1), rail * (down ? 1 : .56), glass, rail * .36, true);
            double handleHeight = down ? top - rail * .51 : bottom + rail * .51;
            handle(-x * .68, handleHeight);
            handle(x * .68, handleHeight);
        }

        // YZ22: the aluminium liner is cabin-side only. Its recessed backs are dark.
        // The aluminium sashes, their rounded rubber seats and the catches move independently.
        void guides() {
            double z = inward * (halfDepth * 3 + rail * .32);
            double post = rail * .38;
            int channel = color(0x414343);
            strip(-x, x, y - rail * .74, y, z, rail * .14, frame, channel);
            strip(-x, x, -y, -y + rail * .62, z, rail * .18, frame, channel);
            for (int side : new int[]{-1, 1}) {
                double mid = side * (x - post * .5);
                strip(mid - post * .5, mid + post * .5, -y + rail * .62, y - rail * .74, z, rail * .14, frame, channel);
                double guide = side * (x - post - rail * .20);
                strip(guide - rail * .20, guide + rail * .20, -y + rail * .62, y - rail * .74,
                        z - inward * rail * .12, rail * .12, channel);
                for (int i = 1; i <= 6; i++) {
                    double h = y * (2.0 * i / 7 - 1);
                    strip(guide - rail * .12, guide + rail * .12, h - rail * .09, h + rail * .09,
                            z + inward * rail * .025, rail * .03, color(0x232321));
                }
            }
        }

        void fullLift(double bottom, int glass) {
            if (bottom >= y - 1e-6) return;
            double low = bottom + rail * 2.30, high = bottom + 2 * y - rail * .83;
            double width = x - rail * 1.23, r = rail * 1.36;
            // Build the entire rounded glass seat first. Only then crop it at the top pocket.
            double seal = rail * .51, lip = rail * .34;
            glazed(bottom, y, rounded(width + seal, low - seal, high + seal, r + seal),
                    rounded(width + lip, low - lip, high + lip, r + lip),
                    rounded(width, low, high, r), glass);
            double z = inward * halfDepth;
            // The wide lower rail travels with the glass. Its weather edge is visible from outside.
            strip(-x, x, bottom, bottom + rail * .15, -z - inward * rail * .035, rail * .04, color(0x606363));
            strip(-x, x, bottom + rail * .23, bottom + rail * .35,
                    z + inward * rail * .03, rail * .035, color(0x767773));
            double cy = bottom + rail * .96;
            for (int side : new int[]{-1, 1}) {
                double cx = side * (x - rail * 2.09);
                strip(cx - rail * 1.07, cx + rail * 1.07, cy - rail * .40, cy + rail * .40,
                        z + inward * rail * .06, rail * .07, color(0x555755));
                double tongue = cx - side * rail * .30;
                strip(tongue - rail * .70, tongue + rail * .70, cy - rail * .22, cy + rail * .28,
                        z + inward * rail * .21, rail * .095, color(0xDADAD2));
                double pin = cx + side * rail * .73;
                strip(pin - rail * .10, pin + rail * .10, cy - rail * .10, cy + rail * .10,
                        z + inward * rail * .15, rail * .04, color(0xB6B6AE));
            }
        }

        List<UV> seat(double bottom, double top, double inset) {
            return band(rounded(x - inset, -y + inset, y - inset, radius - inset), bottom, top);
        }

        void framed(double bottom, double top, double sill, double head, int glass, double seal, boolean outsideLip) {
            double inset = rail * .49;
            double low = bottom + sill, high = top - head, lip = seal * .55;
            glazed(bottom, top, seat(low - seal, high + seal, inset - seal),
                    outsideLip ? seat(low - lip, high + lip, inset - lip) : null,
                    seat(low, high, inset), glass);
        }

        /** Nested convex contours divide a solid rail into metal, cabin rubber and (on sliding
         * windows) a narrower exterior lip. All three share edges, including at a curved hinge. */
        void glazed(double bottom, double top, List<UV> gasket, List<UV> lip, List<UV> opening, int glass) {
            for (var cap : mask) {
                var rim = band(cap, bottom, top);
                if (!isNonDegenerateUv(rim)) continue;
                if (!isNonDegenerateUv(opening)) {
                    faces(rim, 0, halfDepth, frame);
                    sides(rim, 0, halfDepth, frame, false);
                    continue;
                }
                // On a partial wall only extrude opaque fragments, never a raw edge across glass.
                if (!clipped) sides(rim, 0, halfDepth, frame, false);
                var remaining = gasket == null ? rim : ring(rim, gasket, frame, frame);
                if (lip != null) remaining = ring(remaining, lip, color(RUBBER), frame);
                remaining = ring(remaining, opening, color(RUBBER), lip == null ? frame : color(WEATHER_LIP));
                if (!isNonDegenerateUv(remaining)) continue;
                if (!clipped) sides(remaining, 0, halfDepth, frame, true);
                if ((glass >>> 24) != 0) faces(remaining, 0, 0, glass);
            }
        }

        List<UV> ring(List<UV> remaining, List<UV> opening, int cabin, int outside) {
            for (int i = 0; i < opening.size() && remaining.size() >= 3; i++) {
                var split = splitByEdge2D(remaining, opening.get(i), opening.get((i + 1) % opening.size()));
                var edge = deduplicateLoop(split.out());
                if (isNonDegenerateUv(edge)) {
                    faces(edge, 0, halfDepth, inward > 0 ? cabin : outside, inward > 0 ? outside : cabin);
                    if (clipped) sides(edge, 0, halfDepth, frame, false);
                }
                remaining = deduplicateLoop(split.in());
            }
            return remaining;
        }

        List<UV> band(List<UV> points, double bottom, double top) {
            if (bottom >= top) return List.of();
            if (bottom > -y) points = clipHalfPlane(points, 0, 1, -bottom);
            if (top < y) points = clipHalfPlane(points, 0, -1, top);
            return deduplicateLoop(points);
        }

        void handle(double cx, double cy) {
            double reach = Math.min(x * .21, rail * 1.32);
            int dark = (frame & 0xFF000000) | 0x383B3E;
            int steel = (frame & 0xFF000000) | 0xD5D7D6;
            strip(cx - reach, cx + reach, cy - rail * .29, cy + rail * .29,
                    inward * (halfDepth + rail * .10), rail * .11, dark);
            strip(cx - reach * .81, cx + reach * .81, cy - rail * .13, cy + rail * .13,
                    inward * (halfDepth + rail * .32), rail * .12, steel);
        }

        /** Clip before rotation. A sash disappears into its pocket and never sticks out above the roof. */
        void strip(double left, double right, double bottom, double top, double offset, double depth, int color) {
            strip(left, right, bottom, top, offset, depth, color, color);
        }

        void strip(double left, double right, double bottom, double top, double offset, double depth, int cabin, int outside) {
            if (bottom >= y || top <= -y || top <= bottom) return;
            for (var cap : mask) {
                var poly = cap;
                if (left > -x) poly = clipHalfPlane(poly, 1, 0, -left);
                if (right < x) poly = clipHalfPlane(poly, -1, 0, right);
                if (bottom > -y) poly = clipHalfPlane(poly, 0, 1, -bottom);
                if (top < y) poly = clipHalfPlane(poly, 0, -1, top);
                if (!isNonDegenerateUv(poly)) continue;
                faces(poly, offset, depth, inward > 0 ? cabin : outside, inward > 0 ? outside : cabin);
                if (depth > 0) sides(poly, offset, depth, outside, false);
            }
        }

        void faces(List<UV> poly, double offset, double depth, int color) {
            faces(poly, offset, depth, color, color);
        }

        void faces(List<UV> poly, double offset, double depth, int frontColor, int backColor) {
            Vec origin = center.add(normal.scale(offset + depth));
            Vec thickness = normal.scale(2 * depth);
            Vec back = normal.scale(-1);
            Vec first = point(origin, poly.get(0));
            Vec a = point(origin, poly.get(1));
            for (int i = 2; i < poly.size(); i++) {
                Vec b = point(origin, poly.get(i));
                tri(first, a, b, normal, frontColor, depth == 0);
                tri(first.sub(thickness), b.sub(thickness), a.sub(thickness), back, backColor, depth == 0);
                a = b;
            }
        }

        void sides(List<UV> poly, double offset, double depth, int color, boolean inside) {
            Vec origin = center.add(normal.scale(offset + depth));
            Vec thickness = normal.scale(2 * depth);
            Vec a = point(origin, poly.get(inside ? 0 : poly.size() - 1));
            for (int i = 0; i < poly.size(); i++) {
                Vec b = point(origin, poly.get(inside ? poly.size() - 1 - i : i));
                Vec side = b.sub(a).cross(normal);
                double len = side.length();
                if (len > 1e-7) {
                    side = side.scale(1 / len);
                    tri(a, a.sub(thickness), b, side, color, false);
                    tri(a.sub(thickness), b.sub(thickness), b, side, color, false);
                }
                a = b;
            }
        }

        Vec point(Vec origin, UV p) {
            return origin.add(u.scale(p.u())).add(v.scale(p.v()));
        }

        void tri(Vec a, Vec b, Vec c, Vec n, int color, boolean glass) {
            if (b.sub(a).cross(c.sub(a)).lengthSquared() <= 1e-20) return;
            out.add(new Tri(out.size(),
                    a.x(), a.y(), a.z(), n.x(), n.y(), n.z(), 0, 0,
                    b.x(), b.y(), b.z(), n.x(), n.y(), n.z(), 1, 0,
                    c.x(), c.y(), c.z(), n.x(), n.y(), n.z(), 1, 1,
                    glass ? "hexie:window_glass" : "hexie:window_frame", color,
                    glass || (color >>> 24) < 255));
        }
    }
}
