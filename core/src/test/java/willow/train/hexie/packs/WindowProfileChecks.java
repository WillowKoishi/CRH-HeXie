package willow.train.hexie.packs;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.collision.WindowLeanPath;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;

public final class WindowProfileChecks {
    private static final Cell ROOT = new Cell(19, 42, -8);

    private static void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }

    public static void run() {
        var registry = HexieCore.packs();
        var through = new HashSet<String>();
        int count = 0;
        for (var spec : registry.allBlocks()) {
            var id = spec.id();
            var profile = registry.windowProfile(id).orElse(null);
            if (profile == null) continue;
            count++;
            String name = id.path();
            for (String direction : new String[]{"north", "south", "east", "west"}) {
                for (boolean mirror : new boolean[]{false, true}) {
                    var state = new BlockStateData(id, Map.of("facing", direction, "open", "false",
                            "half", mirror ? "top" : "bottom", "hinge", mirror ? "right" : "left"));
                    var closed = profile.resolve(ROOT, state);
                    var open = profile.resolve(ROOT, state.withProperty("open", "true"));
                    check(closed.center().equals(open.center()), "opening moved frame " + name);
                    check(closed.contains(closed.center()), "missed pane " + name);
                    check(!closed.contains(closed.center().add(new Vec(0, closed.height() * .5 + .01, 0))), "lintel " + name);
                    if (direction.equals("north") && (name.equals("original_color_window_25b_wide")
                            || name.equals("crh2a_panel_wide_window") || name.equals("original_color_window_25z_level"))) {
                        check(closed.center().x() == ROOT.x() + (mirror ? 1 : 0), "wide root " + name);
                        check(!closed.contains(closed.center().add(new Vec(.8, 0, 0))), "adjacent panel " + name);
                    }
                    for (boolean positive : new boolean[]{true, false}) {
                        var eye = closed.center().add(closed.normal().scale(positive ? .7 : -.7)).add(new Vec(0, .2, 0));
                        var rest = WindowLeanPath.solve(closed, eye, positive, false);
                        check(rest != null && !rest.canExtend(), "closed cabin " + name);
                        check(WindowLeanPath.solve(closed, eye, positive, true) == null, "closed glass " + name);
                        var cabin = WindowLeanPath.solve(open, eye, positive, false);
                        check(cabin != null, "open cabin " + name);
                        double distance = open.center().sub(cabin.rest()).dot(cabin.outward());
                        check(distance >= (positive ? open.frontReach() : open.backReach()) + .095 - 1e-6,
                                "hardware clearance " + name);
                        var path = WindowLeanPath.solve(open, eye, positive, true);
                        if (path == null) continue;
                        through.add(name);
                        check(path.rest().sub(rest.rest()).lengthSquared() < 1e-10, "same retracted position " + name);
                        double y = path.inside().y() - open.center().y() + open.height() / 2;
                        check(y >= .16 - 1e-6 && y <= open.opening() - .16 + 1e-6, "clear lower rail " + name);
                    }
                }
            }
        }
        check(count >= 55, "missing pack windows " + count);
        check(through.containsAll(Set.of("original_color_window_25b", "original_color_window_25b_small",
                "original_color_window_25b_wide", "original_color_window_25g_small_2")), "unexpected openings " + through);
        for (String name : Set.of("original_color_window_25b_toilet", "original_color_window_25g_wide",
                "original_color_window_25z_level", "marshalled_window_cr200j_wide", "crh1a_panel_small_window")) {
            check(!through.contains(name), "blocked sash " + name);
        }
        var custom = new WindowProfile(8, 8, 16, 12, 14, 1, 2, WindowProfile.Mirror.NONE, true, -6, 0, 0);
        var state = new BlockStateData(BlockId.hexie("fixture"), Map.of("facing", "north", "open", "true"));
        var upper = custom.resolve(ROOT, state);
        var path = WindowLeanPath.solve(upper, upper.center().add(new Vec(0, 0, .6)), false, true);
        check(path != null && path.inside().y() > upper.center().y(), "future upper openings");
        check(custom.resolve(ROOT, state.withProperty("part", "3")) == null, "unresolved member");
        check(custom.resolve(ROOT, state.withProperty("facing", "up")) == null, "invalid direction");
        check(registry.windowProfile(BlockId.hexie("crh2a_panel_nowindow")).isEmpty(), "blank panel");
        check(registry.windowProfile(BlockId.hexie("original_25b_door")).isEmpty(), "door");
        System.out.println("Pack window profiles checked: " + count + ", through openings: " + through.size());
    }
}
