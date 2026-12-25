package willow.train.hexie.base.space;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Face;

/**
 * Pure-Java immutable block state + optional strong-typed {@link CellPayload}.
 *
 * <p>Shared across static world spaces, running carriage local spaces, network replication,
 * and {@code .crh} archives with zero raw SNBT string fields.
 */
public record BlockStateData(
        BlockId blockId,
        Map<String, String> properties,
        Optional<CellPayload> payload
) {
    public static final BlockStateData AIR = new BlockStateData(BlockId.AIR, Map.of(), Optional.empty());
    public static final BlockStateData WATER = new BlockStateData(BlockId.WATER, Map.of(), Optional.empty());

    /**
     * Exact {@code PartMemberBlock.OFFSET_BIAS = 3}: integer properties {@code owner_x},
     * {@code owner_y}, {@code owner_z} in {@code [0, 6]} encode signed offsets in {@code [-3, +3]}.
     */
    public static final int OWNER_OFFSET_BIAS = 3;
    public static final int MAX_OWNER_PROPERTY_VALUE = OWNER_OFFSET_BIAS * 2;

    private static final String[] CARDINAL_RING = {"north", "east", "south", "west"};
    private static final String[] RAIL_ASCENDING_RING = {
            "ascending_north", "ascending_east", "ascending_south", "ascending_west"
    };
    private static final String[] RAIL_CORNER_RING = {
            "north_east", "south_east", "south_west", "north_west"
    };
    private static final String[] TRACK_ASCENDING_RING = {"an", "ae", "as", "aw"};

    public BlockStateData {
        Objects.requireNonNull(blockId, "blockId");
        properties = Map.copyOf(Objects.requireNonNull(properties, "properties"));
        Objects.requireNonNull(payload, "payload");
    }

    public BlockStateData(BlockId blockId) {
        this(blockId, Map.of(), Optional.empty());
    }

    public BlockStateData(BlockId blockId, Map<String, String> properties) {
        this(blockId, properties, Optional.empty());
    }

    /** Convenience alias for {@link #blockId()}. */
    public BlockId id() {
        return blockId;
    }

    public boolean isAir() {
        return blockId.isAir();
    }

    public boolean isWaterlogged() {
        return "true".equals(properties.get("waterlogged"));
    }

    /**
     * Returns {@code true} for still water source blocks matching both pure-Java {@link #WATER}
     * (empty properties) and Minecraft's {@code minecraft:water[level=0]}, rejecting flowing water
     * ({@code level=1..15}).
     */
    public boolean isWaterSource() {
        if (!blockId.isWater()) {
            return false;
        }
        if (properties.isEmpty()) {
            return true;
        }
        return properties.size() == 1 && "0".equals(properties.get("level"));
    }

    /**
     * Exact pure-Java equivalent of {@code CarriageWorldBlocks.vacantState}:
     * returns {@link #WATER} when {@code waterlogged=true}, otherwise {@link #AIR}.
     */
    public BlockStateData vacantState() {
        return isWaterlogged() ? WATER : AIR;
    }

    public Optional<String> property(String name) {
        Objects.requireNonNull(name, "name");
        return Optional.ofNullable(properties.get(name));
    }

    public String propertyOrDefault(String name, String fallback) {
        Objects.requireNonNull(name, "name");
        return properties.getOrDefault(name, fallback);
    }

    public boolean booleanProperty(String name, boolean fallback) {
        String raw = properties.get(Objects.requireNonNull(name, "name"));
        if ("true".equals(raw)) return true;
        if ("false".equals(raw)) return false;
        return fallback;
    }

    public int intProperty(String name, int fallback) {
        String raw = properties.get(Objects.requireNonNull(name, "name"));
        if (raw == null) return fallback;
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    public BlockStateData withProperty(String key, String value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        if (value.equals(properties.get(key))) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(properties);
        next.put(key, value);
        return new BlockStateData(blockId, next, payload);
    }

    public BlockStateData withProperties(Map<String, String> additions) {
        Objects.requireNonNull(additions, "additions");
        if (additions.isEmpty()) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(properties);
        next.putAll(additions);
        return next.equals(properties) ? this : new BlockStateData(blockId, next, payload);
    }

    public BlockStateData withoutProperty(String key) {
        Objects.requireNonNull(key, "key");
        if (!properties.containsKey(key)) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(properties);
        next.remove(key);
        return new BlockStateData(blockId, next, payload);
    }

    public BlockStateData withPayload(CellPayload nextPayload) {
        Optional<CellPayload> wrapped = Optional.ofNullable(nextPayload);
        return wrapped.equals(payload) ? this : new BlockStateData(blockId, properties, wrapped);
    }

    public BlockStateData withPayload(Optional<CellPayload> nextPayload) {
        Objects.requireNonNull(nextPayload, "nextPayload");
        return nextPayload.equals(payload) ? this : new BlockStateData(blockId, properties, nextPayload);
    }

    public BlockStateData withoutPayload() {
        return payload.isEmpty() ? this : new BlockStateData(blockId, properties, Optional.empty());
    }

    public <T extends CellPayload> Optional<T> payloadAs(Class<T> type) {
        Objects.requireNonNull(type, "type");
        return payload.filter(type::isInstance).map(type::cast);
    }

    /** All content-addressed SHA-256 {@link AssetHash}es referenced by this state's {@link #payload()}. */
    public Set<AssetHash> referencedAssets() {
        return payload.map(CellPayload::referencedAssets).orElse(Set.of());
    }

    /**
     * Rotates horizontal properties and payload from the same original frame. Relative values
     * (stair and door handedness, equipment_rotation) move with their parent without changing.
     */
    public BlockStateData rotateCW(int steps) {
        int turns = CellPayload.normalizeQuarterTurns(steps);
        if (turns == 0) return this;

        var nextPayload = payload;
        if (payload.isPresent()) {
            CellPayload raw = payload.get();
            CellPayload next = rotatePayloadWithContext(raw, turns, properties);
            if (!next.equals(raw)) nextPayload = Optional.of(next);
        }
        var next = rotateProperties(turns);
        if (next == properties && nextPayload == payload) return this;
        return new BlockStateData(blockId, next, nextPayload);
    }

    private Map<String, String> rotateProperties(int turns) {
        if (properties.isEmpty()) return properties;
        Map<String, String> result = properties;
        String facing = properties.get("facing");
        if (facing != null) {
            String rotated = rotateCardinal(facing, turns);
            result = update(result, "facing", rotated);
            // This window's blockstate uses the opposite half for its mirrored model on
            // south/west. Preserve the authored model (including its cutout UVs) on assembly.
            if (blockId.isHexie() && "original_color_window_25z_small2".equals(blockId.path())
                    && reversedWindowHalf(facing) != reversedWindowHalf(rotated)) {
                String half = properties.get("half");
                if ("bottom".equals(half) || "top".equals(half)) {
                    result = update(result, "half", "bottom".equals(half) ? "top" : "bottom");
                }
            }
        }
        String hinge = properties.get("hinge");
        if (hinge != null) result = update(result, "hinge", rotateCardinal(hinge, turns));
        String orientation = properties.get("orientation");
        if (orientation != null) result = update(result, "orientation", rotateOrientation(orientation, turns));
        String axis = properties.get("axis");
        if (axis != null) result = update(result, "axis", rotateAxis(axis, turns));
        int rotation = intProperty("rotation", -1);
        if (rotation >= 0 && rotation < 16) {
            result = update(result, "rotation", Integer.toString(rotateRotation16(rotation, turns)));
        }
        String shape = properties.get("shape");
        if (shape != null) {
            String rotated = isCreateTrack() ? rotateTrackShape(shape, turns) : rotateRailShape(shape, turns);
            result = update(result, "shape", rotated);
        }
        if (properties.containsKey("owner_x")) result = rotateOwner(result, turns);
        if (properties.size() >= 4 && properties.containsKey("north") && properties.containsKey("east")
                && properties.containsKey("south") && properties.containsKey("west")) {
            for (int i = 0; i < 4; i++) {
                result = update(result, CARDINAL_RING[(i + turns) & 3], properties.get(CARDINAL_RING[i]));
            }
        }
        return result;
    }

    // Copy only on first change. Always read from the original map when rotating pairs or rings.
    private Map<String, String> update(Map<String, String> result, String key, String value) {
        if (value.equals(properties.get(key))) return result;
        if (result == properties) result = new LinkedHashMap<>(properties);
        result.put(key, value);
        return result;
    }

    private static boolean reversedWindowHalf(String facing) {
        return "south".equals(facing) || "west".equals(facing);
    }

    private static String rotateAxis(String value, int turns) {
        if ((turns & 1) == 0) return value;
        return switch (value) {
            case "x" -> "z";
            case "z" -> "x";
            default -> value;
        };
    }

    private Map<String, String> rotateOwner(Map<String, String> result, int turns) {
        int x = intProperty("owner_x", -1);
        int z = intProperty("owner_z", -1);
        if (!validOwner(x) || !validOwner(z) || (x == OWNER_OFFSET_BIAS && z == OWNER_OFFSET_BIAS)) return result;
        int[] pair = rotateOwnerPropertyPair(x, z, turns);
        result = update(result, "owner_x", Integer.toString(pair[0]));
        return update(result, "owner_z", Integer.toString(pair[1]));
    }

    private static boolean validOwner(int value) {
        return value >= 0 && value <= MAX_OWNER_PROPERTY_VALUE;
    }

    /** A sign flip about the biased origin maps a stored coordinate v to 2 * bias - v. */
    public static int[] rotateOwnerPropertyPair(int x, int z, int steps) {
        if (!validOwner(x) || !validOwner(z)) {
            throw new IllegalArgumentException("owner_x/owner_z must lie in [0, "
                    + MAX_OWNER_PROPERTY_VALUE + "], got (" + x + ", " + z + ")");
        }
        return switch (CellPayload.normalizeQuarterTurns(steps)) {
            case 1 -> new int[]{MAX_OWNER_PROPERTY_VALUE - z, x};
            case 2 -> new int[]{MAX_OWNER_PROPERTY_VALUE - x, MAX_OWNER_PROPERTY_VALUE - z};
            case 3 -> new int[]{z, MAX_OWNER_PROPERTY_VALUE - x};
            default -> new int[]{x, z};
        };
    }

    private static CellPayload rotatePayloadWithContext(
            CellPayload raw, int normalizedSteps, Map<String, String> sourceProperties) {
        if (raw instanceof BogeyCellData bogey) {
            String axis = sourceProperties.get("axis");
            if ("x".equals(axis) || "z".equals(axis)) {
                return bogey.rotateCW(normalizedSteps, "x".equals(axis));
            }
            return bogey.rotateCW(normalizedSteps);
        }
        if (raw instanceof HeadCellData.Crh2Head crh2) {
            Face sourceFace = parseHorizontalFace(sourceProperties.get("facing"));
            if (sourceFace != null) {
                return crh2.rotateCW(normalizedSteps, sourceFace);
            }
            return crh2.rotateCW(normalizedSteps);
        }
        return raw.rotateCW(normalizedSteps);
    }

    /** Parses a horizontal cardinal property value ({@code north/east/south/west}), or {@code null}. */
    public static Face parseHorizontalFace(String raw) {
        if (raw == null) return null;
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "north" -> Face.NORTH;
            case "east" -> Face.EAST;
            case "south" -> Face.SOUTH;
            case "west" -> Face.WEST;
            default -> null;
        };
    }

    /** Rotates a horizontal cardinal string ({@code north/east/south/west}) CW by {@code steps}. */
    public static String rotateCardinal(String name, int steps) {
        if (name == null || (steps & 3) == 0) return name;
        return rotateRing(CARDINAL_RING, name, steps);
    }

    private static String rotateRing(String[] ring, String name, int steps) {
        for (int i = 0; i < 4; i++) {
            if (ring[i].equals(name)) return ring[(i + steps) & 3];
        }
        return name;
    }

    /** Rotates a 16-step sign/banner/skull rotation ({@code 0..15}) CW by {@code steps}. */
    public static int rotateRotation16(int rot0to15, int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        return (rot0to15 + s * 4) & 15;
    }

    /**
     * Rotates a vanilla rail {@code shape} property CW by {@code steps}.
     * Non-rail values (including stair shapes {@code straight}/{@code inner_*}/{@code outer_*})
     * are returned unchanged.
     */
    public static String rotateRailShape(String shape, int steps) {
        if (shape == null) return null;
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 0) return shape;
        return switch (shape) {
            case "north_south" -> (s & 1) == 0 ? shape : "east_west";
            case "east_west" -> (s & 1) == 0 ? shape : "north_south";
            default -> shape.startsWith("ascending_")
                    ? rotateRing(RAIL_ASCENDING_RING, shape, s)
                    : rotateRing(RAIL_CORNER_RING, shape, s);
        };
    }

    private boolean isCreateTrack() {
        if ("create".equals(blockId.namespace())) return "track".equals(blockId.path());
        if (!blockId.isHexie()) return false;
        return switch (blockId.path()) {
            case "create_standard_track", "create_ballastless_track", "create_tieless_track" -> true;
            default -> false;
        };
    }

    // Create track shapes are short registry names, including diagonal crossings.
    private static String rotateTrackShape(String shape, int turns) {
        if (shape.length() != 2 && !shape.startsWith("cr_")) return rotateRailShape(shape, turns);
        if ((turns & 1) == 0) return rotateRing(TRACK_ASCENDING_RING, shape, turns);
        return switch (shape) {
            case "xo" -> "zo";
            case "zo" -> "xo";
            case "pd" -> "nd";
            case "nd" -> "pd";
            case "cr_pdx" -> "cr_ndz";
            case "cr_ndz" -> "cr_pdx";
            case "cr_ndx" -> "cr_pdz";
            case "cr_pdz" -> "cr_ndx";
            default -> rotateRing(TRACK_ASCENDING_RING, shape, turns);
        };
    }

    private static String rotateOrientation(String orientation, int normalizedSteps) {
        int sep = orientation.indexOf('_');
        if (sep <= 0 || sep >= orientation.length() - 1 || orientation.indexOf('_', sep + 1) >= 0) {
            return orientation;
        }
        String first = orientation.substring(0, sep);
        String second = orientation.substring(sep + 1);
        String rotFirst = rotateCardinal(first, normalizedSteps);
        String rotSecond = rotateCardinal(second, normalizedSteps);
        if (rotFirst.equals(first) && rotSecond.equals(second)) {
            return orientation;
        }
        return rotFirst + "_" + rotSecond;
    }
}
