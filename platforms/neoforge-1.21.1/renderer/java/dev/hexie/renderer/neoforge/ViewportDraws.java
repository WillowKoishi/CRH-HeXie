package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ViewportScene;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reusable commands for a single viewport. Vertex offsets refer to one upload for the entire scene. */
final class ViewportDraws {
    static final class Item {
        int vbo, firstVertex, vertexCount, texId;
        boolean cutout, flipsWinding;
        Pose pose;
        InstanceStyle style;
        float viewZ;
    }

    static final class Layer {
        private static final Comparator<Item> BACK_TO_FRONT = Comparator.comparingDouble(item -> item.viewZ);
        final List<Item> opaque = new ArrayList<>();
        final List<Item> translucent = new ArrayList<>();
        float opacity = 1f;

        void sortGlass() {
            if (translucent.size() > 1) translucent.sort(BACK_TO_FRONT);
        }

        private void clear() {
            opaque.clear();
            translucent.clear();
        }
    }

    // A single group can contain parts tinted with different alpha values.
    private record Fade(long group, int alpha) {}

    final Layer direct = new Layer();
    private final List<Item> items = new ArrayList<>();
    private final List<Layer> layers = new ArrayList<>();
    private final Map<Fade, Layer> fades = new HashMap<>();
    private int used;

    int fadeCount() {
        return fades.size();
    }

    Layer faded(int index) {
        return layers.get(index);
    }

    Layer layer(ViewportScene.Part part, boolean dither) {
        if (!dither || part.layerId() == 0 || !part.style().isTranslucentTint()) return direct;
        int alpha = part.style().argbTint() >>> 24;
        if (alpha == 0) return null;
        Fade key = new Fade(part.layerId(), alpha);
        Layer existing = fades.get(key);
        if (existing != null) return existing;
        int index = fades.size();
        if (index == layers.size()) layers.add(new Layer());
        Layer layer = layers.get(index);
        layer.opacity = alpha / 255f;
        fades.put(key, layer);
        return layer;
    }

    void add(Layer layer, ViewportScene.Part part, boolean translucent, int texture, boolean cutout,
             int vbo, int firstVertex, int count, float depth) {
        if (used == items.size()) items.add(new Item());
        Item item = items.get(used++);
        item.vbo = vbo;
        item.firstVertex = firstVertex;
        item.vertexCount = count;
        item.texId = texture;
        item.cutout = cutout;
        item.pose = part.worldPose();
        item.flipsWinding = item.pose.flipsWinding();
        item.style = part.style();
        item.viewZ = depth;
        (translucent ? layer.translucent : layer.opaque).add(item);
    }

    void clear() {
        for (int i = 0; i < used; ++i) {
            Item item = items.get(i);
            item.pose = null;
            item.style = null;
        }
        used = 0;
        direct.clear();
        for (int i = 0; i < fades.size(); ++i) layers.get(i).clear();
        fades.clear();
    }
}
