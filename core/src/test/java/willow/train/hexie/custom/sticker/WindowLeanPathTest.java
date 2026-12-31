package willow.train.hexie.custom.sticker;

import java.util.UUID;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;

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

    private static boolean fits(StickerEntry e) {
        return WindowLeanPath.fit(e, point(e, 0, 0, BACK - .5), FRONT, BACK, false) != null;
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
        check(WindowLeanPath.fit(e, point(e, 0, 0, BACK - 1.3), FRONT, BACK, false) == null, "too far");
        check(WindowLeanPath.fit(e, point(e, 0, 0, FRONT + .3), FRONT, BACK, false) == null, "outside");
    }

    private static void passenger(Face facing, boolean inward, double eyeHeight, boolean upperGap) {
        var e = window(facing, Style.HALF_LIFT, 1, 0);
        if (upperGap) e = reversed(e);
        Vec normal = StickerPlaneMath.outward(facing).scale(inward ? -1 : 1);
        Vec eye = point(e, .48, eyeHeight, inward ? FRONT + .6 : BACK - .6);
        var path = WindowLeanPath.fit(e, eye, FRONT, BACK, inward);
        check(path != null, "passenger at " + facing + " facing inward " + inward);
        near(normal, path.outward(), "direction");
        near(eye, path.position(eye, .25, 0), "no entry jump");
        near(path.outside().add(normal.scale(.25)), path.position(eye, .25, 1), "exterior depth");
        var uv = StickerPlaneMath.project(e.anchorCell(), e.facing(), path.inside());
        double v = uv.v() - e.window().offsetV();
        if (upperGap) check(v >= .159999 && v <= .340001, "clear upper sash and lintel");
        else check(v >= -.340001 && v <= -.159999, "clear sill and sash");
        check(Math.abs(uv.u() - e.window().offsetU()) <= .300001, "clear side post");
        for (int i = 0; i <= 100; i++) {
            Vec fromInner = path.position(eye, .45, i * .01).sub(path.inside());
            if (fromInner.dot(normal) >= 0) near(Vec.ZERO, fromInner.cross(normal), "aligned before crossing");
        }
        check(path.side() == (normal.x() + normal.z() < 0 ? -1 : 1), "fixed movement sign");
        double forwardYaw = normal.x() == 0 ? -90 : 180;
        check(path.roll(forwardYaw, .25) * path.roll(forwardYaw + 180, .25) < 0, "reverse lean");
        check(Math.abs(path.roll(forwardYaw, .25) - path.roll(forwardYaw + 360, .25)) < 1e-6, "full turn");
    }

    private static void curvedSill() {
        var e = window(Face.EAST, Style.HALF_LIFT, .8f, 0);
        var w = new WindowParams(0, 0, .3f, .125f, .625f, 1.25f, 1.25f, 0, 0, e.window().motion());
        e = e.withWindow(w);
        var path = WindowLeanPath.fit(e, point(e, .5, -.6, BACK - .25), FRONT, BACK, false);
        check(path != null, "seated user can rise to clear the curved sill");
        var uv = StickerPlaneMath.project(e.anchorCell(), e.facing(), path.inside());
        check(Math.hypot(Math.abs(uv.u()) + .04, uv.v()) <= .340001, "rounded corner clearance");
        var square = e.withWindow(w.withMotion(WindowMechanics.convert(w.motion(), Style.DOUBLE_LIFT)));
        var straight = WindowLeanPath.fit(square, point(square, .5, -.6, BACK - .25), FRONT, BACK, false);
        check(straight != null, "square sill");
        near(point(square, .30, -.34, BACK), straight.inside(), "switching to square removes the arc constraint");
    }

    private static void presets() {
        var e = window(Face.EAST, Style.HALF_LIFT, 1, 0);
        var slide = e.withWindow(WindowPreset.UPPER_SLIDE.apply(e.window()));
        Vec seatedEye = point(slide, 0, -.4, BACK - .45);
        var path = WindowLeanPath.fit(slide, seatedEye, FRONT, BACK, false);
        check(path != null, "25G upper sash reachable from a seat");
        check(path.inside().y() > point(slide, 0, 0, BACK).y(), "25G gap above divider");
        for (var preset : new WindowPreset[]{WindowPreset.VENT, WindowPreset.RESCUE}) {
            var panel = preset.apply(e.window());
            check(!fits(e.withWindow(panel.withMotion(panel.motion().withOpening(false, 1)))), "tilt " + preset);
        }
    }

    public static void main(String[] args) {
        openings();
        curvedSill();
        presets();
        for (Face f : new Face[]{Face.EAST, Face.WEST, Face.NORTH, Face.SOUTH}) {
            for (boolean inside : new boolean[]{false, true}) {
                for (boolean upperGap : new boolean[]{false, true}) {
                    passenger(f, inside, .45, upperGap);
                    passenger(f, inside, -.55, upperGap);
                }
            }
        }
    }
}
