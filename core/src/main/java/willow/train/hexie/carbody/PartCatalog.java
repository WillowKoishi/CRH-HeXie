package willow.train.hexie.carbody;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.util.MiniJson;

/**
 * Z7 pure-Java vehicle part capability catalog migrated verbatim from {@code PartDefinitions}
 * ({@code data/hexie/vehicle_parts.json}).
 *
 * <p>Classifies every carbody block's coplanar extension axis, facing polarity, and {@code thin_only}
 * thickness gate without any Minecraft or Gson dependency.
 */
public final class PartCatalog {
    public enum Extension { NONE, SIDE, FLOOR, ROOF, SKIRT }
    public enum RunAxis { PERPENDICULAR, FACING }

    public record PartDefinition(Extension extension, boolean reverseFacing, boolean thinOnly, RunAxis runAxis) {
        public static final PartDefinition NONE =
                new PartDefinition(Extension.NONE, false, false, RunAxis.PERPENDICULAR);

        public PartDefinition {
            Objects.requireNonNull(extension, "extension");
            Objects.requireNonNull(runAxis, "runAxis");
        }

        public PartDefinition(Extension extension, boolean reverseFacing, boolean thinOnly) {
            this(extension, reverseFacing, thinOnly, RunAxis.PERPENDICULAR);
        }
    }

    private volatile Map<String, PartDefinition> definitions = Map.of();

    public synchronized void loadJson(InputStream stream) throws IOException {
        Objects.requireNonNull(stream, "stream");
        String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        parseAndMerge(json);
    }

    public synchronized void loadJsonString(String json) {
        Objects.requireNonNull(json, "json");
        try {
            parseAndMerge(json);
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid vehicle parts JSON", e);
        }
    }

    private void parseAndMerge(String json) throws IOException {
        MiniJson.Obj root = MiniJson.parseObject(json);
        Map<String, PartDefinition> merged = new LinkedHashMap<>(definitions);
        for (Map.Entry<String, MiniJson.Value> entry : root.entries().entrySet()) {
            String blockId = entry.getKey();
            MiniJson.Value rawVal = entry.getValue();
            if (!(rawVal instanceof MiniJson.Obj body)) {
                throw new IOException("Expected JSON object for vehicle part definition: " + blockId);
            }
            String extStr = body.getString("extension", null);
            Extension ext = extStr != null ? Extension.valueOf(extStr) : Extension.NONE;
            boolean reverseFacing = body.getBoolean("reverse_facing", false);
            boolean thinOnly = body.getBoolean("thin_only", false);
            String axisStr = body.getString("run_axis", null);
            RunAxis runAxis = axisStr != null ? RunAxis.valueOf(axisStr) : RunAxis.PERPENDICULAR;
            merged.putIfAbsent(blockId, new PartDefinition(ext, reverseFacing, thinOnly, runAxis));
        }
        this.definitions = Collections.unmodifiableMap(merged);
    }

    public synchronized void register(String blockId, PartDefinition definition) {
        Objects.requireNonNull(blockId, "blockId");
        Objects.requireNonNull(definition, "definition");
        if (definitions.containsKey(blockId)) {
            throw new IllegalArgumentException("Vehicle part definition already registered: " + blockId);
        }
        Map<String, PartDefinition> next = new LinkedHashMap<>(definitions);
        next.put(blockId, definition);
        this.definitions = Collections.unmodifiableMap(next);
    }

    public PartDefinition raw(String blockId) {
        return blockId == null ? PartDefinition.NONE : definitions.getOrDefault(blockId, PartDefinition.NONE);
    }

    /**
     * Resolves a block's effective part definition enforcing the exact {@code thin_only} rule:
     * when {@code thinOnly} is true, the block's extent along its horizontal facing axis must be {@code <= 0.5}.
     */
    public PartDefinition resolve(String blockId, AABB localShapeBounds, Face horizontalFacing) {
        PartDefinition def = raw(blockId);
        if (!def.thinOnly()) return def;
        if (localShapeBounds == null || horizontalFacing == null
                || horizontalFacing == Face.UP || horizontalFacing == Face.DOWN) {
            return PartDefinition.NONE;
        }
        double thickness = (horizontalFacing == Face.EAST || horizontalFacing == Face.WEST)
                ? (localShapeBounds.maxX() - localShapeBounds.minX())
                : (localShapeBounds.maxZ() - localShapeBounds.minZ());
        return thickness > 0.5 ? PartDefinition.NONE : def;
    }

    public int size() {
        return definitions.size();
    }
}
