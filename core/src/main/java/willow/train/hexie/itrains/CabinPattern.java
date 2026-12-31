package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.custom.freeplace.FreePlaceModel;

/** Longitudinal placement rules in carriage coordinates. Components can consume one or
 * several bays, or fill an uninterrupted wall span. One interval may yield many parts. */
public final class CabinPattern {
    private CabinPattern() {}

    public enum Facing { FORWARD, REVERSE, FACE_TO_FACE, BACK_TO_BACK }
    public enum Range { WINDOWS, CABIN, CUSTOM }
    public enum Align { CENTER, START, END }
    public record Seating(boolean soft, boolean pillars, boolean ends, boolean paired, Facing facing,
                          double gap, double fromWall, double shift, double lift) {}
    public record Racks(Range range, Align align, boolean automatic, boolean snap, double height,
                        double gap, double fromWall, double start, double end, RackProfile profile) {
        public static final double STANDARD_HEIGHT = 1.935;
        public static final double DUPLEX_HEIGHT = 1.55;

        public Racks(Range range, Align align, boolean automatic, boolean snap, double height,
                     double gap, double fromWall, double start, double end) {
            this(range, align, automatic, snap, height, gap, fromWall, start, end, RackProfile.STANDARD);
        }

        public double defaultHeight(boolean lowCeiling) {
            return lowCeiling || RackProfile.DUPLEX.equals(profile) ? DUPLEX_HEIGHT : STANDARD_HEIGHT;
        }
    }
    public record Bay(double along, double width, double bottom, double top, double clearTop) {}
    public record Interval(double min, double max) {
        public double length() { return max - min; }
    }
    public record Station(double along, int direction) {}

    /** A rule is independent of server inventory, rendering, and the eventual cell anchor. */
    @FunctionalInterface
    public interface Rule {
        List<Station> stations(List<Bay> ordered, Interval span, double pitch, int direction);
    }
    public record Part(FreePlaceModel model, Rule rule) {}

    public static Part seats(Seating seats) {
        return new Part(seats.soft() ? FreePlaceModel.SOFT_SEAT : FreePlaceModel.HARD_SEAT,
                (windows, span, pitch, direction) -> {
            var result = new ArrayList<Station>();
            if (windows.isEmpty()) return result;
            double shift = direction * seats.shift();
            int n = windows.size();
            if (!seats.soft() && seats.pillars()) {
                // One shared backrest per pillar. Complete an end using the adjacent bay's spacing.
                for (int i = seats.ends() ? 0 : 1; i < (seats.ends() ? n + 1 : n); i++) {
                    double a = windows.get(Math.max(0, i - 1)).along();
                    double b = windows.get(Math.min(n - 1, i)).along();
                    if (i == 0) a -= n == 1 ? pitch : windows.get(1).along() - a;
                    if (i == n) b += n == 1 ? pitch : b - windows.get(n - 2).along();
                    result.add(new Station((a + b) * .5 + shift, direction));
                }
            } else {
                for (var window : windows) {
                    double center = window.along() + shift;
                    boolean pair = seats.soft() && seats.paired();
                    int d = seats.soft() && seats.facing() == Facing.REVERSE ? -direction : direction;
                    if (pair) {
                        if (seats.facing() == Facing.FACE_TO_FACE) d = 1;
                        if (seats.facing() == Facing.BACK_TO_BACK) d = -1;
                        result.add(new Station(center - seats.gap() / 2, d));
                        if (seats.facing() == Facing.FACE_TO_FACE || seats.facing() == Facing.BACK_TO_BACK) d = -d;
                    }
                    result.add(new Station(center + (pair ? seats.gap() / 2 : 0), d));
                }
            }
            return result;
        });
    }

    public static Part racks(Racks racks) {
        return new Part(FreePlaceModel.LUGGAGE_RACK, (windows, span, pitch, direction) -> {
            var bounds = racks.profile().bounds();
            double width = bounds.maxX() - bounds.minX();
            int count = (int) Math.floor((span.length() + 1e-6) / width);
            double slack = Math.max(0, span.length() - count * width);
            double offset = switch (racks.align()) {
                case CENTER -> slack / 2;
                case START -> direction > 0 ? 0 : slack;
                case END -> direction < 0 ? 0 : slack;
            };
            var result = new ArrayList<Station>();
            for (int i = 0; i < count; i++) {
                result.add(new Station(span.min() + offset + (i + .5) * width, direction));
            }
            return result;
        });
    }
}
