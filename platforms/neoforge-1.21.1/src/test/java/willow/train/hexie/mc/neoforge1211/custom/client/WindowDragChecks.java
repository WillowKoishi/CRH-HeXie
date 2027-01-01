package willow.train.hexie.mc.neoforge1211.custom.client;

import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.mc.neoforge1211.consist.WindowExitKeyChecks;

public final class WindowDragChecks {
    public static void main(String[] args) {
        var live = new WindowMotion(Style.DOUBLE_LIFT, .5f, .25f, .6f, false);
        var drag = new WindowDrag(live, false);
        assert !drag.move(24, 1, false) && !drag.active : "short click still leans";
        assert !drag.move(1, -40, true) && drag.value == .75f;
        assert !drag.move(10, 1, true) && drag.value == .75f : "ignore incidental vertical motion";
        assert drag.move(10, -1, true) : "accumulate horizontal movement";
        drag.switchSash(drag.preview(live));
        assert drag.outer && drag.value == .25f;
        assert !drag.move(100, 1, true) && drag.value == .25f : "right stays outside";
        assert !drag.move(0, -40, true) && drag.value == .5f;
        assert drag.preview(live).inner() == .75f : "released height awaits the server";
        assert drag.move(-24, 0, true);
        drag.switchSash(drag.preview(live));
        assert !drag.outer && drag.value == .75f && drag.preview(live).outer() == .5f;
        drag.received(live);
        assert drag.preview(live).outer() == .5f : "stale packet";
        drag.received(live.withOpening(true, .5f));
        assert drag.preview(live.withOpening(true, .8f)).outer() == .8f : "follow other players after echo";
        assert !drag.move(13, 0, true);
        assert !drag.move(1, -80, true) && drag.value == 1;
        assert !drag.move(10, 0, true) : "vertical stroke resets sideways drift";
        drag.switchSash(drag.preview(live));
        assert drag.outer && !drag.move(-10, 0, true) : "wheel resets the threshold";
        assert !drag.move(0, 200, true) && drag.value == 0;

        var single = new WindowDrag(new WindowMotion(Style.HALF_LIFT, .5f, 0, .6f, false), false);
        assert !single.move(60, -40, true) && single.value == .75f;
        var tilt = new WindowDrag(new WindowMotion(Style.INWARD_TILT, .5f, 0, .6f, false), false);
        assert !tilt.move(60, -40, true) && tilt.value == .25f;
        WindowExitKeyChecks.run();
        System.out.println("Window drag and exit key checks passed");
    }
}
