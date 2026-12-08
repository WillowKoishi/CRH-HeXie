package willow.train.hexie.mc.neoforge1211.signage;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import willow.train.hexie.signage.PanelAttachmentPicker;

/**
 * Packaged upright model heights, independent of client baking and coarse collision shapes.
 * Thin MC asset-JSON lookup shim delegating element rotation math to {@link PanelAttachmentPicker}.
 */
final class PanelAttachmentGeometry {
    private static final Map<String, Optional<JsonObject>> JSON = new HashMap<>();
    private static final Map<ResourceLocation, Double> TOPS = new HashMap<>();

    private PanelAttachmentGeometry() {}

    static synchronized double top(BlockState state, double fallback) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        JsonObject definition = json("/assets/" + id.getNamespace() + "/blockstates/" + id.getPath() + ".json");
        if (definition == null || !definition.has("variants")) return fallback;
        double top = Double.NEGATIVE_INFINITY;
        for (var entry : definition.getAsJsonObject("variants").entrySet()) {
            if (!matches(state, entry.getKey())) continue;
            var variants = entry.getValue().isJsonArray() ? entry.getValue().getAsJsonArray() : List.of(entry.getValue());
            for (var value : variants) {
                JsonObject variant = value.getAsJsonObject();
                // Mounted panels are upright. Other model transforms keep their declared common shape.
                if (variant.has("x") && variant.get("x").getAsInt() % 360 != 0) return fallback;
                if (!variant.has("model")) return fallback;
                ResourceLocation model = ResourceLocation.tryParse(variant.get("model").getAsString());
                if (model == null) return fallback;
                double modelTop = modelTop(model, 0);
                if (!Double.isFinite(modelTop)) return fallback;
                top = Math.max(top, modelTop);
            }
        }
        return Double.isFinite(top) ? top : fallback;
    }

    private static boolean matches(BlockState state, String selector) {
        if (selector.isEmpty()) return true;
        for (String term : selector.split(",")) {
            String[] pair = term.split("=", 2);
            if (pair.length != 2) return false;
            Property<?> property = state.getBlock().getStateDefinition().getProperty(pair[0]);
            if (property == null || !name(state, property).equals(pair[1])) return false;
        }
        return true;
    }

    private static <T extends Comparable<T>> String name(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private static double modelTop(ResourceLocation id, int depth) {
        if (depth > 16) return Double.NaN;
        if (TOPS.containsKey(id)) return TOPS.get(id);
        JsonObject model = json("/assets/" + id.getNamespace() + "/models/" + id.getPath() + ".json");
        double top = Double.NEGATIVE_INFINITY;
        if (model != null && !model.has("loader")) {
            if (model.has("elements")) {
                for (var value : model.getAsJsonArray("elements")) {
                    JsonObject element = value.getAsJsonObject();
                    if (!element.has("faces") || element.getAsJsonObject("faces").size() == 0) continue;
                    var from = element.getAsJsonArray("from");
                    var to = element.getAsJsonArray("to");
                    JsonObject rotation = element.has("rotation") ? element.getAsJsonObject("rotation") : null;
                    for (int corner = 0; corner < 8; corner++) {
                        double[] p = new double[3];
                        for (int axis = 0; axis < 3; axis++) {
                            p[axis] = ((corner & (1 << axis)) == 0 ? from : to).get(axis).getAsDouble();
                        }
                        if (rotation != null) rotate(p, rotation);
                        top = Math.max(top, p[1] / 16d);
                    }
                }
            } else if (model.has("parent")) {
                ResourceLocation parent = ResourceLocation.tryParse(model.get("parent").getAsString());
                if (parent != null) top = modelTop(parent, depth + 1);
            }
        }
        TOPS.put(id, top);
        return top;
    }

    private static void rotate(double[] p, JsonObject rotation) {
        String axis = rotation.get("axis").getAsString();
        if (axis.isEmpty()) return;
        var origin = rotation.getAsJsonArray("origin");
        boolean rescale = rotation.has("rescale") && rotation.get("rescale").getAsBoolean();
        PanelAttachmentPicker.rotateModelElementPoint(
                p,
                axis.charAt(0),
                origin.get(0).getAsDouble(),
                origin.get(1).getAsDouble(),
                origin.get(2).getAsDouble(),
                rotation.get("angle").getAsDouble(),
                rescale);
    }

    private static JsonObject json(String path) {
        return JSON.computeIfAbsent(path, ignored -> {
            try (var input = PanelAttachmentGeometry.class.getResourceAsStream(path)) {
                return input == null ? Optional.empty()
                        : Optional.of(JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject());
            } catch (Exception invalid) {
                return Optional.empty();
            }
        }).orElse(null);
    }
}
