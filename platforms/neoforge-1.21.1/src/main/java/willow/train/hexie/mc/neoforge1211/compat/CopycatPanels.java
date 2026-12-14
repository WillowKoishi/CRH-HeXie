package willow.train.hexie.mc.neoforge1211.compat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;

/** Create and Copycats+ panel data shared by assembly and client rendering. */
public final class CopycatPanels {
    private static final Set<BlockId> PANELS = Set.of(BlockId.parse("create:copycat_panel"),
            BlockId.parse("copycats:copycat_board"), BlockId.parse("copycats:copycat_byte_panel"),
            BlockId.parse("copycats:copycat_half_panel"));
    private static final List<String> SIDES = List.of("north", "east", "south", "west");
    private static final List<String> CORNERS = List.of("top_left", "top_right", "bottom_right", "bottom_left");

    private CopycatPanels() {}

    public static boolean supports(BlockId id) {
        return PANELS.contains(id);
    }

    public static BlockStateData rotate(BlockStateData source, BlockStateData rotated, int steps) {
        BlockId id = source.blockId();
        if (!supports(id)) return rotated;
        List<String> slots = List.of();
        int slotSteps = steps;
        String facing = source.properties().get("facing");
        switch (id.path()) {
            case "copycat_board" -> slots = SIDES;
            case "copycat_byte_panel" -> {
                // Wall quadrants follow facing. Floor and ceiling have opposite local vertical axes.
                if ("down".equals(facing) || "up".equals(facing)) {
                    slots = CORNERS;
                    if ("up".equals(facing)) slotSteps = -steps;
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
        if (!slots.isEmpty()) {
            Map<String, String> props = new HashMap<>(rotated.properties());
            for (String key : slots) {
                String value = source.properties().get(key);
                String target = rotateSlot(slots, key, slotSteps);
                if (value == null) props.remove(target);
                else props.put(target, value);
            }
            rotated = new BlockStateData(id, props, rotated.payload());
        }

        if (!(source.payload().orElse(null) instanceof OpaqueNbtFallback opaque)) return rotated;
        CompoundTag tag = BlockEntityPayloadCodec.decodeTagGzip(opaque.gzippedNbt());
        if (tag == null) return rotated;
        boolean changed = rotateMaterial(tag.getCompound("Material"), steps);
        if (tag.contains("material_data", Tag.TAG_COMPOUND)) {
            CompoundTag original = tag.getCompound("material_data");
            CompoundTag moved = new CompoundTag();
            for (String key : original.getAllKeys()) {
                String target = rotateSlot(slots, key, slotSteps);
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

    private static String rotateSlot(List<String> slots, String key, int steps) {
        int index = slots.indexOf(key);
        return index < 0 ? key : slots.get((index + steps) & 3);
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
        var rotated = state.rotateCW(steps);
        if (rotated == state) return false;
        rotated.properties().forEach(properties::putString);
        return true;
    }
}
