package willow.train.hexie.mc.neoforge1211.compat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;

/** Create and Copycats+ material data shared by assembly and client rendering. */
public final class CopycatPanels {
    private static final List<String> SIDES = List.of("north", "east", "south", "west");
    private static final List<String> CORNERS = List.of("top_left", "top_right", "bottom_right", "bottom_left");
    private static final List<String> TOP = List.of("top_northwest", "top_northeast", "top_southeast", "top_southwest");
    private static final List<String> BOTTOM = List.of("bottom_northwest", "bottom_northeast", "bottom_southeast", "bottom_southwest");
    private static final Map<String, String> SWAP_LAYERS = Map.of(
            "negative_layers", "positive_layers", "positive_layers", "negative_layers");
    private static final Map<String, String> SWAP_SLAB = Map.of("top", "bottom", "bottom", "top");
    private static final Set<String> BOARD = Set.of("up", "down", "north", "south", "east", "west");
    private static final Set<String> SLOT_FIELDS = Set.of("material", "consumedItem", "enableCT");

    private CopycatPanels() {}

    /** Blocks using the Copycat material format, including functional variants. */
    public static boolean supports(BlockId id) {
        if ("create".equals(id.namespace())) {
            return "copycat_panel".equals(id.path()) || "copycat_step".equals(id.path());
        }
        return "copycats".equals(id.namespace()) && id.path().startsWith("copycat_");
    }

    /** Only passive building blocks allow wrench picking underneath. */
    public static boolean isCladding(BlockId id) {
        if (!supports(id)) return false;
        return switch (id.path()) {
            case "copycat_panel", "copycat_step", "copycat_board", "copycat_half_panel", "copycat_byte_panel",
                    "copycat_byte", "copycat_block", "copycat_slab", "copycat_beam", "copycat_layer",
                    "copycat_half_layer", "copycat_stacked_half_layer", "copycat_vertical_half_layer",
                    "copycat_pane", "copycat_flat_pane", "copycat_slice", "copycat_corner_slice",
                    "copycat_vertical_slice", "copycat_slope", "copycat_slope_layer", "copycat_vertical_slope",
                    "copycat_stairs", "copycat_vertical_stairs", "copycat_vertical_step", "copycat_wall",
                    "copycat_fence", "copycat_ladder", "copycat_ghost_block" -> true;
            default -> false;
        };
    }

    /**
     * A neighbour query can leave a default material under another block's slot name.
     * Only clean HeXie's own copy. Keep unoccupied real slots, items and addon-specific data.
     */
    public static boolean removeQueryPlaceholders(@Nullable BlockId id, CompoundTag tag) {
        if (id == null || !"copycats".equals(id.namespace()) || !tag.contains("material_data", Tag.TAG_COMPOUND))
            return false;
        CompoundTag data = tag.getCompound("material_data");
        return data.getAllKeys().removeIf(key -> isForeignSlot(id.path(), key) && isDefaultSlot(data.getCompound(key)));
    }

    private static boolean isForeignSlot(String block, String key) {
        return switch (block) {
            case "copycat_board" -> !BOARD.contains(key);
            case "copycat_slab" -> !SWAP_SLAB.containsKey(key);
            case "copycat_half_layer" -> !SWAP_LAYERS.containsKey(key);
            case "copycat_byte" -> !TOP.contains(key) && !BOTTOM.contains(key);
            case "copycat_byte_panel" -> !CORNERS.contains(key);
            default -> false;
        };
    }

    private static boolean isDefaultSlot(CompoundTag slot) {
        CompoundTag material = slot.getCompound("material");
        return material.size() == 1 && "create:copycat_base".equals(material.getString("Name"))
                && slot.contains("consumedItem", Tag.TAG_COMPOUND) && slot.getCompound("consumedItem").isEmpty()
                && (!slot.contains("enableCT") || slot.contains("enableCT", Tag.TAG_BYTE) && slot.getByte("enableCT") == 1)
                && SLOT_FIELDS.containsAll(slot.getAllKeys());
    }

    public static BlockStateData rotate(BlockStateData source, BlockStateData rotated, int steps) {
        BlockId id = source.blockId();
        if (!supports(id)) return rotated;
        Map<String, String> slots = Map.of();
        String facing = source.properties().get("facing");
        switch (id.path()) {
            case "copycat_board" -> slots = rotateSlots(SIDES, steps);
            case "copycat_byte" -> {
                slots = rotateSlots(TOP, steps);
                slots.putAll(rotateSlots(BOTTOM, steps));
            }
            case "copycat_byte_panel" -> {
                // Wall quadrants follow facing. Floor and ceiling have opposite local vertical axes.
                if ("down".equals(facing) || "up".equals(facing)) {
                    slots = rotateSlots(CORNERS, "up".equals(facing) ? -steps : steps);
                }
            }
            case "copycat_slab", "copycat_half_layer" -> {
                // Top/positive is the positive end of the world axis. +X turns to +Z, +Z to -X.
                String axis = source.properties().get("axis");
                boolean flip = switch (steps & 3) {
                    case 1 -> "z".equals(axis);
                    case 2 -> "x".equals(axis) || "z".equals(axis);
                    case 3 -> "x".equals(axis);
                    default -> false;
                };
                if (flip) {
                    if ("copycat_slab".equals(id.path())) {
                        slots = SWAP_SLAB;
                        String type = source.propertyOrDefault("type", "double");
                        if (slots.containsKey(type)) rotated = rotated.withProperty("type", slots.get(type));
                    } else {
                        slots = SWAP_LAYERS;
                    }
                }
            }
            case "copycat_half_panel" -> {
                String offset = source.properties().get("offset");
                if (offset != null && facing != null) {
                    rotated = rotated.withProperty("offset", rotateOffset(facing, offset, steps));
                }
            }
        }

        // Read all source values before writing destinations, including unoccupied slots.
        if (!slots.isEmpty() && !"copycat_slab".equals(id.path())) {
            Map<String, String> props = new HashMap<>(rotated.properties());
            slots.forEach((key, target) -> {
                String value = source.properties().get(key);
                if (value == null) props.remove(target);
                else props.put(target, value);
            });
            rotated = new BlockStateData(id, props, rotated.payload());
        }

        if (!(source.payload().orElse(null) instanceof OpaqueNbtFallback opaque)) return rotated;
        CompoundTag tag = BlockEntityPayloadCodec.decodeTagGzip(opaque.gzippedNbt());
        if (tag == null) return rotated;
        boolean changed = removeQueryPlaceholders(id, tag);
        changed |= rotateMaterial(tag.getCompound("Material"), steps);
        if (tag.contains("material_data", Tag.TAG_COMPOUND)) {
            CompoundTag original = tag.getCompound("material_data");
            CompoundTag moved = new CompoundTag();
            for (String key : original.getAllKeys()) {
                String target = slots.getOrDefault(key, key);
                // Move the entire slot, including consumedItem, enableCT and any extra mod data.
                moved.put(target, original.get(key));
                changed |= rotateMaterial(original.getCompound(key).getCompound("material"), steps);
            }
            changed |= !original.equals(moved);
            tag.put("material_data", moved);
        }
        return changed ? rotated.withPayload(new OpaqueNbtFallback(opaque.blockEntityTypeId(),
                BlockEntityPayloadCodec.encodeTagGzip(tag))) : rotated;
    }

    private static Map<String, String> rotateSlots(List<String> slots, int steps) {
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < 4; i++) result.put(slots.get(i), slots.get((i + steps) & 3));
        return result;
    }

    private static String rotateOffset(String facing, String offset, int steps) {
        int face = SIDES.indexOf(facing);
        int side = SIDES.indexOf(offset);
        if (face < 0 || side < 0 || (face & 1) != (side & 1)) {
            return BlockStateData.rotateCardinal(offset, steps);
        }
        // An offset parallel to the wall normal encodes bottom (north/west) or top (south/east).
        boolean top = side == 1 || side == 2;
        boolean xAxis = ((face + steps) & 1) != 0;
        return xAxis ? (top ? "east" : "west") : (top ? "south" : "north");
    }

    private static boolean rotateMaterial(CompoundTag material, int steps) {
        CompoundTag properties = material.getCompound("Properties");
        if (properties.isEmpty()) return false;
        ResourceLocation name = ResourceLocation.tryParse(material.getString("Name"));
        if (name == null || name.getPath().isEmpty()) return false;
        Map<String, String> values = new HashMap<>();
        for (String key : properties.getAllKeys()) {
            if (properties.contains(key, Tag.TAG_STRING)) values.put(key, properties.getString(key));
        }
        var state = new BlockStateData(new BlockId(name.getNamespace(), name.getPath()), values);
        var rotated = CreateBlockRotation.rotate(state, state.rotateCW(steps), steps);
        if (rotated == state) return false;
        rotated.properties().forEach(properties::putString);
        return true;
    }
}
