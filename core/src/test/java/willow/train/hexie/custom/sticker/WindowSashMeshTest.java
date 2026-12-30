package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import willow.train.hexie.animation.emitter.WindowPaneEmitter;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath.UV;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;

/** Headless checks of the actual mesh submitted to the renderer. */
public final class WindowSashMeshTest {
    private static final WindowParams UNIT = new WindowParams(0, 0, .38f, .125f, .25f, 1.25f, 1.25f, .3f, -.1f);

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static List<Vec> vertices(Tri t) {
        return List.of(new Vec(t.ax(), t.ay(), t.az()), new Vec(t.bx(), t.by(), t.bz()), new Vec(t.cx(), t.cy(), t.cz()));
    }

    private static List<Tri> mesh(WindowMotion motion) {
        var w = UNIT.withMotion(motion);
        var entry = new StickerEntry(new UUID(1, 2), new Cell(60, 4, 8), Face.SOUTH, StickerMode.WINDOW, w, null, 1);
        var emitter = new WindowPaneEmitter(new UUID(41, 42), entry.id());
        var result = emitter.draw(1, 1, entry, motion, -.125, WindowSashMesh.aperture(w, null), false);
        check(result.openings().isEmpty(), "dragging never resubmits the frame");
        var triangles = new ArrayList<Tri>();
        for (var mesh : result.proceduralMeshes()) {
            check(!mesh.diskCacheable(), "no animation frames in persistent cache");
            for (var t : mesh.triangles()) {
                var vertices = vertices(t);
                Vec a = vertices.get(0), b = vertices.get(1), c = vertices.get(2);
                check(b.sub(a).cross(c.sub(a)).dot(new Vec(t.anx(), t.any(), t.anz())) > 0, "face winding");
                triangles.add(t);
            }
        }
        return triangles;
    }

    private static List<Vec> glass(WindowMotion motion) {
        var points = new ArrayList<Vec>();
        for (var t : mesh(motion)) if (t.translucent()) points.addAll(vertices(t));
        return points;
    }

    private static void slides() {
        for (boolean reverse : new boolean[]{false, true}) {
            var half = glass(new WindowMotion(Style.HALF_LIFT, .75f, 0, .6f, true, reverse));
            double min = half.stream().mapToDouble(p -> reverse ? -p.y() : p.y()).min().orElseThrow();
            check(Math.abs(min + .125 - .048) < 1e-6, "half travel, including the 48 mm rail");
        }
        var both = glass(new WindowMotion(Style.DOUBLE_LIFT, .3f, .65f, .6f, true));
        for (var p : both) {
            check(Math.abs(p.x()) <= .5 - .048 * 1.23 + 1e-6 && Math.abs(p.y()) <= .500001,
                    "glass stays in the guides and below the pocket");
            check(p.y() >= (p.z() > 0 ? -.200001 : .149999), "independent pockets");
        }
        check(glass(new WindowMotion(Style.DOUBLE_LIFT, 1, 1, .6f, false)).isEmpty(), "full travel");
    }

    private static void pivot(float ratio, boolean reverse, boolean positive) {
        var points = glass(new WindowMotion(Style.INWARD_TILT, 1, 0, ratio, positive, reverse));
        double hinge = ratio - .5;
        double arm = reverse ? -ratio : 1.0 - ratio;
        double angle = Math.toRadians(reverse ? -140 : 30);
        for (double distance : new double[]{Math.copySign(.048 * .52, arm), arm - Math.copySign(.048, arm)}) {
            double depth = distance * Math.sin(angle) * (positive ? 1 : -1);
            double height = hinge + distance * Math.cos(angle);
            check(points.stream().anyMatch(p -> Math.abs(p.y() - height) < 1e-6 && Math.abs(p.z() - depth) < 1e-6),
                    "both glazing edges rotate around the selected hinge");
        }
    }

    private static void corners(float hinge, boolean reverse) {
        var triangles = mesh(new WindowMotion(Style.INWARD_TILT, 0, 0, hinge, true, reverse));
        double area = 0;
        for (var t : triangles) {
            if (t.anz() < .999 || !t.translucent() && t.argb() != UNIT.frameArgb()
                    && (t.argb() & 0xFFFFFF) != WindowSashMesh.RUBBER) continue;
            area += ((t.bx() - t.ax()) * (t.cy() - t.ay()) - (t.by() - t.ay()) * (t.cx() - t.ax())) * .5;
            if (t.translucent()) for (var p : vertices(t)) {
                double distance = Math.hypot(Math.max(0, Math.abs(p.x()) - .375), Math.max(0, Math.abs(p.y()) - .375));
                check(distance <= .125 - .048 * .49 + 1e-6, "glazing must stay inside all four rounded rails");
            }
        }
        var loop = WindowSashMesh.aperture(UNIT, null).get(0);
        for (int i = 0; i < loop.size(); i++) {
            UV a = loop.get(i), b = loop.get((i + 1) % loop.size());
            area -= (a.u() * b.v() - b.u() * a.v()) * .5;
        }
        check(Math.abs(area) < 1e-7, "frame and glass cover the opening exactly once");
    }

    private static void seals(Style style, boolean positive) {
        var motion = new WindowMotion(style, .3f, .65f, .62f, positive);
        var triangles = mesh(motion);
        int rubber = 0, weather = 0;
        boolean tilted = false, stationary = false;
        for (var t : triangles) {
            int rgb = t.argb() & 0xFFFFFF;
            double normal = positive ? t.anz() : -t.anz();
            if (rgb == WindowSashMesh.RUBBER) {
                check(normal > .9, "rubber faces the cabin");
                rubber++;
                tilted |= Math.abs(t.any()) > .1;
                stationary |= Math.abs(t.any()) < 1e-6;
            }
            if (rgb == WindowSashMesh.WEATHER_LIP) {
                check(normal < -.9, "weather lip faces outside");
                weather++;
            }
        }
        check(rubber > 0, "missing inner seal");
        check((weather > 0) == (style == Style.HALF_LIFT || style == Style.DOUBLE_LIFT), "wrong exterior seal");
        if (style == Style.INWARD_TILT) check(tilted && stationary, "separate fixed and hinged beads");
        if (style == Style.SEALED) check(triangles.stream().noneMatch(Tri::translucent), "F already has the fixed glass");
        if (style == Style.DOUBLE_LIFT) {
            var w = UNIT.withMotion(motion);
            check(WindowSashMesh.aperture(w, null).get(0).size() == 4, "square YZ22 outer frame");
            var guides = mesh(motion.withOpening(false, 1).withOpening(true, 1));
            var trim = guides.stream().filter(t -> t.argb() == UNIT.frameArgb()).toList();
            check(!trim.isEmpty() && trim.stream().allMatch(t -> (positive ? t.anz() : -t.anz()) > .99),
                    "only the cabin sees the fixed aluminium liner even when both sashes are raised");
            for (int side : new int[]{-1, 1}) {
                double start = side > 0 ? -.2 : .15;
                double lowest = triangles.stream().filter(t -> (t.argb() & 0xFFFFFF) == WindowSashMesh.RUBBER)
                        .filter(t -> t.az() * (positive ? side : -side) > 0)
                        .flatMap(t -> vertices(t).stream()).mapToDouble(Vec::y).min().orElseThrow();
                check(Math.abs(lowest - start - .048 * (2.30 - .51)) < 1e-6, "seal follows its own lower rail");
            }
        }
    }

    public static void main(String[] args) {
        slides();
        for (Style style : Style.values()) {
            seals(style, true);
            seals(style, false);
        }
        for (float ratio : new float[]{.1f, .62f, .9f}) {
            for (boolean reverse : new boolean[]{false, true}) {
                corners(ratio, reverse);
                pivot(ratio, reverse, true);
                pivot(ratio, reverse, false);
            }
        }
        var mask = List.of(List.of(new UV(-1, -1), new UV(0, -1), new UV(0, 1), new UV(-1, 1)));
        var cut = WindowSashMesh.aperture(UNIT, mask);
        check(!cut.isEmpty() && cut.stream().flatMap(List::stream).allMatch(p -> p.u() <= 1e-6), "wall coverage");
        var partial = new ArrayList<Tri>();
        WindowSashMesh.append(partial, UNIT, new WindowMotion(Style.INWARD_TILT, 0, 0, .62f, true), Vec.ZERO,
                new Vec(1, 0, 0), new Vec(0, 1, 0), new Vec(0, 0, 1), cut, false);
        for (var t : partial) {
            if (t.translucent() || Math.abs(t.anx()) < .999) continue;
            var pts = vertices(t);
            if (pts.stream().anyMatch(p -> Math.abs(p.x()) > 1e-6)) continue;
            check(pts.stream().noneMatch(p -> p.y() < 0) || pts.stream().noneMatch(p -> p.y() > 0),
                    "clipped host must not extrude an opaque side through glass");
        }
    }
}
