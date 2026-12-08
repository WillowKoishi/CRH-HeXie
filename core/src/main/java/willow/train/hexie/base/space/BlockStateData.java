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
     * Pure-Java clockwise 90-degree horizontal rotation ({@code steps} normalized mod 4 into {@code 0..3}).
     *
     * <p>Transforms standard blockstate properties ({@code facing}, {@code orientation}, {@code axis},
     * {@code hinge} if cardinal while preserving chirality for {@code left}/{@code right}, {@code rotation}
     * {@code 0..15}, rail {@code shape} while preserving chirality-invariant stair shapes, 4-way cardinal
     * connections {@code north}/{@code east}/{@code south}/{@code west}, and {@code owner_x}/{@code owner_z}
     * using {@link #OWNER_OFFSET_BIAS}{@code = 3}) AND delegates payload rotation with pre-rotation
     * {@code axis}/{@code facing} context for {@link BogeyCellData} and {@link HeadCellData.Crh2Head}.
     *
     * <p>Note: {@code equipment_rotation} ({@code Carriage25GFloorBlock}) is relative to {@code facing}
     * ({@code y = facing_y + equipment_rotation * 90}, see {@code Carriage25GFloorBlock.rotate} and
     * {@code Carriage25FloorCheck}), so it is intentionally preserved unchanged when {@code facing} rotates.
     */
    public BlockStateData rotateCW(int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 0) {
            return this;
        }

        // Rotate payload using PRE-rotation axis/facing properties.
        Optional<CellPayload> rotatedPayload = payload;
        boolean payloadChanged = false;
        if (payload.isPresent()) {
            CellPayload raw = payload.get();
            CellPayload nextPayload = rotatePayloadWithContext(raw, s, properties);
            if (!nextPayload.equals(raw)) {
                rotatedPayload = Optional.of(nextPayload);
                payloadChanged = true;
            }
        }

        Map<String, String> nextProps = properties;
        boolean propsChanged = false;
        if (!properties.isEmpty()) {
            Map<String, String> working = new LinkedHashMap<>(properties);
            boolean modified = false;

            String facing = properties.get("facing");
            if (facing != null) {
                String rotated = rotateCardinal(facing, s);
                if (!rotated.equals(facing)) {
                    working.put("facing", rotated);
                    modified = true;
                }
            }

            String orientation = properties.get("orientation");
            if (orientation != null) {
                String rotated = rotateOrientation(orientation, s);
                if (!rotated.equals(orientation)) {
                    working.put("orientation", rotated);
                    modified = true;
                }
            }

            if (s == 1 || s == 3) {
                String axis = properties.get("axis");
                if ("x".equals(axis)) {
                    working.put("axis", "z");
                    modified = true;
                } else if ("z".equals(axis)) {
                    working.put("axis", "x");
                    modified = true;
                }
            }

            // Proper horizontal rotation preserves left/right hinge chirality (only mirror flips hinge);
            // if a custom block encodes a cardinal name in hinge, rotate that cardinal cleanly.
            String hinge = properties.get("hinge");
            if (hinge != null) {
                String rotated = rotateCardinal(hinge, s);
                if (!rotated.equals(hinge)) {
                    working.put("hinge", rotated);
                    modified = true;
                }
            }

            String rotation = properties.get("rotation");
            if (rotation != null) {
                try {
                    int r = Integer.parseInt(rotation);
                    if (r >= 0 && r < 16) {
                        int nextRot = rotateRotation16(r, s);
                        if (nextRot != r) {
                            working.put("rotation", Integer.toString(nextRot));
                            modified = true;
                        }
                    }
                } catch (NumberFormatException ignored) {
                    // Non-integer rotation property: leave untouched.
                }
            }

            // equipment_rotation (Carriage25GFloorBlock) is relative to facing (y = facing_y + equipment_rotation * 90),
            // so rotating facing alone preserves exact world equipment orientation without double-rotation.

            String shape = properties.get("shape");
            if (shape != null) {
                // Rail shapes rotate; stair shapes (straight/inner_left/inner_right/outer_left/outer_right)
                // are chirality-invariant under proper CW rotation and remain unchanged.
                String rotated = rotateRailShape(shape, s);
                if (!rotated.equals(shape)) {
                    working.put("shape", rotated);
                    modified = true;
                }
            }

            String ownerXRaw = properties.get("owner_x");
            String ownerZRaw = properties.get("owner_z");
            if (ownerXRaw != null && ownerZRaw != null) {
                try {
                    int ox = Integer.parseInt(ownerXRaw);
                    int oz = Integer.parseInt(ownerZRaw);
                    if (ox >= 0 && ox <= MAX_OWNER_PROPERTY_VALUE && oz >= 0 && oz <= MAX_OWNER_PROPERTY_VALUE) {
                        int dx = ox - OWNER_OFFSET_BIAS;
                        int dz = oz - OWNER_OFFSET_BIAS;
                        int ndx;
                        int ndz;
                        switch (s) {
                            case 1 -> { ndx = -dz; ndz = dx; }
                            case 2 -> { ndx = -dx; ndz = -dz; }
                            case 3 -> { ndx = dz; ndz = -dx; }
                            default -> { ndx = dx; ndz = dz; }
                        }
                        int rx = ndx + OWNER_OFFSET_BIAS;
                        int rz = ndz + OWNER_OFFSET_BIAS;
                        if (rx != ox || rz != oz) {
                            working.put("owner_x", Integer.toString(rx));
                            working.put("owner_z", Integer.toString(rz));
                            modified = true;
                        }
                    }
                } catch (NumberFormatException ignored) {
                    // Non-integer owner offset: leave untouched.
                }
            }

            if (properties.containsKey("north") && properties.containsKey("east")
                    && properties.containsKey("south") && properties.containsKey("west")) {
                String[] orig = {
                        properties.get("north"),
                        properties.get("east"),
                        properties.get("south"),
                        properties.get("west")
                };
                for (int i = 0; i < 4; i++) {
                    String dstKey = CARDINAL_RING[(i + s) & 3];
                    String val = orig[i];
                    if (!val.equals(working.get(dstKey))) {
                        working.put(dstKey, val);
                        modified = true;
                    }
                }
            }

            if (modified) {
                nextProps = working;
                propsChanged = true;
            }
        }

        if (!propsChanged && !payloadChanged) {
            return this;
        }
        return new BlockStateData(blockId, nextProps, rotatedPayload);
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
        if (name == null) return null;
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 0) return name;
        for (int i = 0; i < 4; i++) {
            if (CARDINAL_RING[i].equals(name)) {
                return CARDINAL_RING[(i + s) & 3];
            }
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
        if ("north_south".equals(shape)) {
            return (s == 1 || s == 3) ? "east_west" : shape;
        }
        if ("east_west".equals(shape)) {
            return (s == 1 || s == 3) ? "north_south" : shape;
        }
        for (int i = 0; i < 4; i++) {
            if (RAIL_ASCENDING_RING[i].equals(shape)) {
                return RAIL_ASCENDING_RING[(i + s) & 3];
            }
        }
        for (int i = 0; i < 4; i++) {
            if (RAIL_CORNER_RING[i].equals(shape)) {
                return RAIL_CORNER_RING[(i + s) & 3];
            }
        }
        return shape;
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
