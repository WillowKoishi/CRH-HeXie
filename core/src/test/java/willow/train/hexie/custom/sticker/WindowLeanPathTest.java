package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.UUID;
import willow.train.hexie.base.collision.WindowLeanPath;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;

/** Runs without a Minecraft world or a test framework. */
public final class WindowLeanPathTest {
    private static final double FRONT = -.10, BACK = -.35;

    private static StickerEntry window(Face face, Style style, float inner, float outer) {
        // One metre of clear space in each axis. Non-zero offsets catch accidental use of the cell centre.
        var w = new WindowParams(0, 0, .3f, .125f, .25f, 1.25f, 1.25f, .375f, -.125f,
                new WindowMotion(style, inner, outer, .6f, false));
        return new StickerEntry(new UUID(1, 1), new Cell(15, 67, -12), face, StickerMode.WINDOW, w, null, 1);
    }

    private static Vec point(StickerEntry e, double u, double v, double depth) {
        return StickerPlaneMath.unproject(e.anchorCell(), e.facing(),
                u + e.window().offsetU(), v + e.window().offsetV(), depth);
    }

    private static WindowLeanPath fit(StickerEntry entry, Vec eye, double front, double back, boolean inward) {
        return WindowLeanPath.solve(StickerWindowView.aperture(entry, front, back), eye, inward, true);
    }

    private static WindowLeanPath against(StickerEntry entry, Vec eye, double front, double back, boolean inward) {
        return WindowLeanPath.solve(StickerWindowView.aperture(entry, front, back), eye, inward, false);
    }

    private static boolean fits(StickerEntry e) {
        return fit(e, point(e, 0, 0, BACK - .5), FRONT, BACK, false) != null;
    }

    private static StickerEntry reversed(StickerEntry e) {
        return e.withWindow(e.window().withMotion(e.window().motion().withReversed(true)));
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }

    private static void near(Vec expected, Vec actual, String description) {
        check(expected.sub(actual).lengthSquared() < 1e-12, description + ": " + expected + " != " + actual);
    }

    private static void openings() {
        check(!fits(window(Face.WEST, Style.SEALED, 1, 1)), "sealed");
        check(!fits(window(Face.WEST, Style.INWARD_TILT, 1, 1)), "tilt");
        check(!fits(reversed(window(Face.WEST, Style.INWARD_TILT, 1, 1))), "reversed tilt");
        check(!fits(window(Face.UP, Style.DOUBLE_LIFT, 1, 1)), "roof");
        check(!fits(window(Face.WEST, Style.DOUBLE_LIFT, 0, 1)), "closed inner layer");
        check(!fits(window(Face.WEST, Style.DOUBLE_LIFT, 1, .31f)), "insufficient shared gap");
        check(fits(window(Face.WEST, Style.DOUBLE_LIFT, .32f, .82f)), "shared threshold");
        check(!fits(window(Face.WEST, Style.HALF_LIFT, .63f, 0)), "half travel");
        check(fits(window(Face.WEST, Style.HALF_LIFT, .64f, 0)), "half travel threshold");
        check(!fits(reversed(window(Face.WEST, Style.HALF_LIFT, .63f, 0))), "upper sash too low");
        check(fits(reversed(window(Face.WEST, Style.HALF_LIFT, .64f, 0))), "upper sash threshold");
        var e = window(Face.WEST, Style.HALF_LIFT, 1, 0);
        check(!fits(e.withWindow(e.window().withSize(.64f, 1.25f))), "narrow opening");
        check(fit(e, point(e, 0, 0, BACK - 1.3), FRONT, BACK, false) == null, "too far");
        check(fit(e, point(e, 0, 0, FRONT + .3), FRONT, BACK, false) == null, "outside");
    }

    private static void passenger(Face facing, boolean inward, double eyeHeight, boolean upperGap) {
        var e = window(facing, Style.HALF_LIFT, 1, 0);
        if (upperGap) e = reversed(e);
        Vec normal = StickerPlaneMath.outward(facing).scale(inward ? -1 : 1);
        Vec eye = point(e, .48, eyeHeight, inward ? FRONT + .6 : BACK - .6);
        var path = fit(e, eye, FRONT, BACK, inward);
        check(path != null, "passenger at " + facing + " facing inward " + inward);
        near(normal, path.outward(), "direction");
        near(eye, path.position(eye, .25, 0), "no entry jump");
        near(path.outside().add(normal.scale(.25)), path.position(eye, .25, 1), "exterior depth");
        near(path.outside().add(normal.scale(.45)), path.position(eye, 9, 1), "maximum extension");
        var closed = e.withWindow(e.window().withMotion(e.window().motion().withOpening(false, 0)));
        var rest = against(closed, eye, FRONT, BACK, inward);
        check(path.canExtend() && rest != null && !rest.canExtend(), "only open window permits A/D");
        near(rest.position(eye, .45, 1), path.position(eye, -9, 1), "same cabin position when retracted");
        check(Math.abs(path.minDepth() + FRONT - BACK + .07) < 1e-6, "retract through wall to cabin");
        near(rest.clearFrame().rest(), path.clearFrame().position(eye, -9, 1), "same stop at a partial wall");
        check(path.roll(0, -9) == rest.roll(0, .45), "same lean angle when retracted");
        double previous = Double.NEGATIVE_INFINITY;
        for (int i = 0; i <= 100; i++) {
            double depth = path.minDepth() + (.45 - path.minDepth()) * i / 100;
            var position = path.position(eye, depth, 1);
            double progress = position.sub(path.inside()).dot(normal);
            check(progress > previous, "continuous travel along the window normal");
            previous = progress;
            if (progress >= 0) near(Vec.ZERO, position.sub(path.inside()).cross(normal), "retract through opening");
        }
        var uv = StickerPlaneMath.project(e.anchorCell(), e.facing(), path.inside());
        double v = uv.v() - e.window().offsetV();
        if (upperGap) check(v >= .159999 && v <= .340001, "clear upper sash and lintel");
        else check(v >= -.340001 && v <= -.159999, "clear sill and sash");
        check(Math.abs(uv.u() - e.window().offsetU()) <= .300001, "clear side post");
        for (int i = 0; i <= 100; i++) {
            Vec fromInner = path.position(eye, .45, i * .01).sub(path.inside());
            if (fromInner.dot(normal) >= 0) near(Vec.ZERO, fromInner.cross(normal), "aligned before crossing");
        }
        // Minecraft yaw 0 faces +Z, with -X on the right. Yaw 90 faces -X, with -Z on the right.
        double yaw = normal.x() == 0 ? 90 : 0;
        int side = normal.x() + normal.z() < 0 ? 1 : -1;
        check(path.extensionSide(yaw, 0) == side, "extension follows screen side");
        check(path.extensionSide(yaw + 180, side) == -side, "turn around swaps A/D");
        check(path.extensionSide(yaw + 360, -side) == side, "full turn restores A/D");
        check(path.extensionSide(yaw + 92, side) == side, "head-on jitter from one side");
        check(path.extensionSide(yaw + 88, -side) == -side, "head-on jitter from other side");
        check(path.extensionSide(yaw + 96, side) == -side, "swap beyond dead band");
        check(path.extensionSide(yaw + 90, 0) == path.side(), "stable initial head-on mapping");
        double forwardYaw = normal.x() == 0 ? -90 : 180;
        check(path.roll(forwardYaw, .25) * path.roll(forwardYaw + 180, .25) < 0, "reverse lean");
        check(Math.abs(path.roll(forwardYaw, .25) - path.roll(forwardYaw + 360, .25)) < 1e-6, "full turn");
    }

    private static void cabinOnly(Face face, boolean inward) {
        var sealed = window(face, Style.SEALED, 0, 0);
        var half = window(face, Style.HALF_LIFT, 0, 0);
        var tilt = window(face, Style.INWARD_TILT, 1, 0);
        var narrow = window(face, Style.DOUBLE_LIFT, 1, 1);
        for (var e : new StickerEntry[] {sealed, half, reversed(half), tilt, reversed(tilt),
                window(face, Style.DOUBLE_LIFT, 1, .25f), narrow.withWindow(narrow.window().withSize(.55f, 1))}) {
            Vec eye = point(e, .18, .1, inward ? FRONT + .65 : BACK - .65);
            var path = against(e, eye, FRONT, BACK, inward);
            check(path != null && !path.canExtend(), "available from the cabin " + e.window().motion());
            check(fit(e, eye, FRONT, BACK, inward) == null, "cannot pass through glazing");
            near(eye, path.position(eye, .25, 0), "start at eye");
            near(path.rest(), path.position(eye, 1, 1), "A/D cannot push through glass");
            double clearance = path.inside().sub(path.rest()).dot(path.outward());
            check(clearance >= .07 - 1e-6, "keep lens in cabin");
            if (e.window().motion().style() == Style.SEALED) {
                near(point(e, .18, .1, inward ? FRONT + .07 : BACK - .07), path.rest(), "closer without changing height");
                near(point(e, .18, .1, inward ? FRONT + .12 : BACK - .12), path.clearFrame().rest(), "partial frame");
            }
            check(Math.abs(path.roll(0, 0)) > 5, "visible tilt");
            for (int i = 0; i <= 30; i++) {
                check(path.position(eye, .45, i / 30.).sub(path.inside()).dot(path.outward()) < 0, "stay inside");
            }
        }
        var far = point(sealed, 0, 0, inward ? FRONT + 1.3 : BACK - 1.3);
        check(against(sealed, far, FRONT, BACK, inward) == null, "out of reach");
        var outside = point(sealed, 0, 0, inward ? BACK - .3 : FRONT + .3);
        check(against(sealed, outside, FRONT, BACK, inward) == null, "wrong side");
    }

    private static void thinWall() {
        // Measure the generated hardware from its track centre, including the rescue sash
        // near maximum protrusion, where it is perpendicular to the wall.
        for (var style : Style.values()) {
            for (float travel : new float[]{0, .64f, 1}) {
                var entry = window(Face.SOUTH, style, travel, travel);
                for (var e : new StickerEntry[]{entry, reversed(entry)}) {
                    var w = e.window();
                    var mesh = new ArrayList<Tri>();
                    WindowSashMesh.append(mesh, w, w.motion(), Vec.ZERO, new Vec(1, 0, 0), new Vec(0, 1, 0),
                            new Vec(0, 0, 1), WindowSashMesh.aperture(w, null), false);
                    for (boolean positive : new boolean[]{false, true}) {
                        Vec eye = point(e, 0, .25, positive ? .9 : -.9);
                        var cabin = against(e, eye, .01, -.01, positive);
                        double distance = .01 + cabin.inside().sub(cabin.rest()).dot(cabin.outward());
                        for (var t : mesh) {
                            double closest = positive ? Math.max(t.az(), Math.max(t.bz(), t.cz()))
                                    : -Math.min(t.az(), Math.min(t.bz(), t.cz()));
                            check(distance - closest >= .095 - 1e-6, "lens clears " + w.motion());
                        }
                        var open = fit(e, eye, .01, -.01, positive);
                        if (open == null) continue;
                        near(cabin.rest(), open.position(eye, open.minDepth() + 1e-8, 1), "smooth thin-wall stop");
                        var aligned = open.position(eye, -.11, 1);
                        near(Vec.ZERO, aligned.sub(open.inside()).cross(open.outward()), "align before handle");
                    }
                }
            }
        }
    }

    private static void curvedSill() {
        var e = window(Face.EAST, Style.HALF_LIFT, .8f, 0);
        var w = new WindowParams(0, 0, .3f, .125f, .625f, 1.25f, 1.25f, 0, 0, e.window().motion());
        e = e.withWindow(w);
        var path = fit(e, point(e, .5, -.6, BACK - .25), FRONT, BACK, false);
        check(path != null, "seated user can rise to clear the curved sill");
        var uv = StickerPlaneMath.project(e.anchorCell(), e.facing(), path.inside());
        check(Math.hypot(Math.abs(uv.u()) + .04, uv.v()) <= .340001, "rounded corner clearance");
        var square = e.withWindow(w.withMotion(WindowMechanics.convert(w.motion(), Style.DOUBLE_LIFT)));
        var straight = fit(square, point(square, .5, -.6, BACK - .25), FRONT, BACK, false);
        check(straight != null, "square sill");
        near(point(square, .30, -.34, BACK), straight.inside(), "switching to square removes the arc constraint");
    }

    private static void presets() {
        var e = window(Face.EAST, Style.HALF_LIFT, 1, 0);
        var slide = e.withWindow(WindowPreset.UPPER_SLIDE.apply(e.window()));
        Vec seatedEye = point(slide, 0, -.4, BACK - .45);
        var path = fit(slide, seatedEye, FRONT, BACK, false);
        check(path != null, "25G upper sash reachable from a seat");
        check(path.inside().y() > point(slide, 0, 0, BACK).y(), "25G gap above divider");
        for (var preset : new WindowPreset[]{WindowPreset.VENT, WindowPreset.RESCUE}) {
            var panel = preset.apply(e.window());
            check(!fits(e.withWindow(panel.withMotion(panel.motion().withOpening(false, 1)))), "tilt " + preset);
        }
    }

    public static void main(String[] args) {
        openings();
        thinWall();
        curvedSill();
        presets();
        for (Face f : new Face[]{Face.EAST, Face.WEST, Face.NORTH, Face.SOUTH}) {
            for (boolean inside : new boolean[]{false, true}) {
                cabinOnly(f, inside);
                for (boolean upperGap : new boolean[]{false, true}) {
                    passenger(f, inside, .45, upperGap);
                    passenger(f, inside, -.55, upperGap);
                }
            }
        }
    }
}
