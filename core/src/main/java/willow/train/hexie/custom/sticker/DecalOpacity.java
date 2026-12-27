package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntBinaryOperator;

/** Model alpha in texture UV, independent of the PNG being placed. Equal runs across rows
 * share one rectangle, so a texture with a large clear pane usually costs just four clips. */
public final class DecalOpacity {
    private static final int RUN = 16;
    public record Rect(double left, double top, double right, double bottom) {
        boolean misses(double u0, double v0, double u1, double v1) {
            return u0 >= right || u1 < left || v0 >= bottom || v1 < top;
        }
    }
    public static final DecalOpacity SOLID = new DecalOpacity(List.of(new Rect(0, 0, 1, 1)));
    public static final DecalOpacity CLEAR = new DecalOpacity(List.of());
    private final List<Rect> rectangles;
    private final Rect[] runs;

    private DecalOpacity(List<Rect> rects) {
        rectangles = List.copyOf(rects);
        // Greedy rectangles are in order of their first row. Keep that order for deterministic
        // clipping, skipping whole groups on detailed skins. Tiny masks need no index.
        if (rects.size() < 2 * RUN) {
            runs = null;
            return;
        }
        runs = new Rect[(rects.size() + RUN - 1) / RUN];
        for (int i = 0; i < rects.size(); i += RUN) {
            double left = 1, right = 0, bottom = 0;
            for (int j = i, end = Math.min(rects.size(), i + RUN); j < end; j++) {
                Rect r = rects.get(j);
                left = Math.min(left, r.left);
                right = Math.max(right, r.right);
                bottom = Math.max(bottom, r.bottom);
            }
            runs[i / RUN] = new Rect(left, rects.get(i).top, right, bottom);
        }
    }

    public static DecalOpacity of(int width, int height, IntBinaryOperator alpha) {
        if (width <= 0 || height <= 0) return CLEAR;
        int[] above = new int[width];
        Arrays.fill(above, -1);
        var result = new ArrayList<Rect>();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width;) {
                // Match the renderer's opaque / translucent split.
                if (alpha.applyAsInt(x, y) < 250) {
                    above[x++] = -1;
                    continue;
                }
                int left = x++;
                while (x < width && alpha.applyAsInt(x, y) >= 250) above[x++] = -1;
                int prev = above[left];
                double right = x / (double) width, bottom = (y + 1.0) / height;
                if (prev >= 0 && result.get(prev).right == right) {
                    Rect r = result.get(prev);
                    result.set(prev, new Rect(r.left, r.top, right, bottom));
                } else {
                    if (result.size() >= 65536) throw new IllegalArgumentException("Texture mask too complex");
                    above[left] = result.size();
                    result.add(new Rect(left / (double) width, y / (double) height, right, bottom));
                }
            }
        }
        if (result.isEmpty()) return CLEAR;
        if (result.equals(SOLID.rectangles)) return SOLID;
        return new DecalOpacity(result);
    }

    List<Rect> rectangles() { return rectangles; }

    int next(int i, double u0, double v0, double u1, double v1) {
        if (runs == null || i % RUN != 0) return i;
        while (i < rectangles.size()) {
            Rect run = runs[i / RUN];
            if (v1 < run.top) return rectangles.size();
            if (!run.misses(u0, v0, u1, v1)) break;
            i += RUN;
        }
        return i;
    }

    public boolean opaque(double u, double v) {
        if (this == SOLID) return true;
        u -= Math.floor(u);
        v -= Math.floor(v);
        for (int i = next(0, u, v, u, v); i < rectangles.size(); i = next(i + 1, u, v, u, v)) {
            if (!rectangles.get(i).misses(u, v, u, v)) return true;
        }
        return false;
    }

    /** For glass, the mask describes where the pane exists, never a paintable surface. */
    public record Surface(DecalOpacity mask, double au, double av, double bu, double bv, double cu, double cv,
                          boolean glass) {
        public static final Surface EMPTY = new Surface(CLEAR, 0, 0, 0, 0, 0, 0);

        public Surface(DecalOpacity mask, double au, double av, double bu, double bv, double cu, double cv) {
            this(mask, au, av, bu, bv, cu, cv, false);
        }

        public boolean opaque(double b, double c) {
            return !glass && mask.opaque(au + b * (bu - au) + c * (cu - au), av + b * (bv - av) + c * (cv - av));
        }
    }
}
