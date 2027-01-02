package willow.train.hexie.base.space.payload;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.spatial.model.Face;

/** Block-local anchors, in sixteenths. The original stack is opaque to core. */
public record TableMealData(List<Cup> cups) implements CellPayload {
    public static final TableMealData EMPTY = new TableMealData(List.of());
    public static final double RADIUS = 1.625, HEIGHT = 3, TOP = 15;
    public static final int STEEP_TICKS = 1200, SOUP = 5, EMPTY_CUP = 6;
    public enum Flavor { BRAISED, SPICY, MUSHROOM }

    public TableMealData { cups = List.copyOf(cups); }
    @Override public int typeTag() { return TAG_TABLE_MEAL; }

    /** Covered until opened (bites = -1). One fork is issued on opening. */
    public record Cup(float x, float z, Flavor flavor, long readyAt, int bites, String stack) {
        public boolean covered() { return bites == -1; }
        public boolean ready(long tick) { return tick >= readyAt; }
        public Cup advance() { return new Cup(x, z, flavor, readyAt, bites + 1, stack); }
        public double distance(double px, double pz) { return Math.hypot(x - px, z - pz); }
        Cup rotate() { return new Cup(16 - z, x, flavor, readyAt, bites, stack); }
    }

    public Cup at(double x, double z) {
        Cup nearest = null;
        double best = RADIUS + .35;
        for (Cup cup : cups) {
            double d = cup.distance(x, z);
            if (d < best) { nearest = cup; best = d; }
        }
        return nearest;
    }

    public record Spot(float x, float z) {}
    public Spot spot(Face facing, double x, double z) {
        int minX = switch (facing) { case EAST -> 8; case WEST -> 0; default -> 3; };
        int minZ = switch (facing) { case SOUTH -> 8; case NORTH -> 0; default -> 3; };
        int w = minX == 3 ? 10 : 8;
        int d = minZ == 3 ? 10 : 8;
        if (x < minX || x > minX + w || z < minZ || z > minZ + d) return null;
        float cx = (float) Math.max(minX + RADIUS, Math.min(x, minX + w - RADIUS));
        float cz = (float) Math.max(minZ + RADIUS, Math.min(z, minZ + d - RADIUS));
        for (Cup other : cups) if (other.distance(cx, cz) < 2 * RADIUS + .125) return null;
        return new Spot(cx, cz);
    }

    public TableMealData replace(Cup old, Cup next) {
        var copy = new ArrayList<>(cups);
        if (old == null) copy.add(next);
        else if (next == null) copy.remove(old);
        else copy.set(copy.indexOf(old), next);
        return new TableMealData(copy);
    }

    @Override public TableMealData rotateCW(int steps) {
        TableMealData result = this;
        for (int i = 0; i < CellPayload.normalizeQuarterTurns(steps); i++)
            result = new TableMealData(result.cups.stream().map(Cup::rotate).toList());
        return result;
    }
}
