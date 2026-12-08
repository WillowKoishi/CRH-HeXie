package willow.train.hexie.mc.forge1201.custom;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.mc.forge1201.base.ItemData;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;

/**
 * Save-compatible MC 1.20.1 NBT/Item/Seat-tag helpers for `:core` {@link FreePlaceConfig}.
 */
public final class FreePlaceNbtCodec {
    public static final String ITEM_MODEL_TAG = "HexieFreePlaceModel";
    private static final String SEAT_ANCHOR_PREFIX = "hexie_fp_anchor:";

    private FreePlaceNbtCodec() {}

    public static void writeNbt(CompoundTag tag, FreePlaceConfig cfg) {
        FreePlaceConfig c = cfg != null ? cfg : FreePlaceConfig.DEFAULT;
        tag.putString("fp_model", c.modelId());
        tag.putFloat("fp_yaw", c.yaw());
        tag.putFloat("fp_pitch", c.pitch());
        tag.putFloat("fp_roll", c.roll());
        tag.putFloat("fp_ox", c.offsetX());
        tag.putFloat("fp_oy", c.offsetY());
        tag.putFloat("fp_oz", c.offsetZ());
    }

    public static FreePlaceConfig readNbt(CompoundTag tag) {
        if (tag == null) return FreePlaceConfig.DEFAULT;
        String id = tag.contains("fp_model") ? tag.getString("fp_model") : FreePlaceModel.HARD_SEAT.id();
        return new FreePlaceConfig(
                FreePlaceModel.fromId(id).id(),
                tag.getFloat("fp_yaw"), tag.getFloat("fp_pitch"), tag.getFloat("fp_roll"),
                tag.getFloat("fp_ox"), tag.getFloat("fp_oy"), tag.getFloat("fp_oz"));
    }

    public static void writeBuf(FriendlyByteBuf buf, FreePlaceConfig cfg) {
        FreePlaceConfig c = cfg != null ? cfg : FreePlaceConfig.DEFAULT;
        buf.writeUtf(c.modelId(), 64);
        buf.writeFloat(c.yaw()); buf.writeFloat(c.pitch()); buf.writeFloat(c.roll());
        buf.writeFloat(c.offsetX()); buf.writeFloat(c.offsetY()); buf.writeFloat(c.offsetZ());
    }

    public static FreePlaceConfig readBuf(FriendlyByteBuf buf) {
        return new FreePlaceConfig(
                FreePlaceModel.fromId(buf.readUtf(64)).id(),
                buf.readFloat(), buf.readFloat(), buf.readFloat(),
                buf.readFloat(), buf.readFloat(), buf.readFloat());
    }

    public static String readItemModelId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return FreePlaceModel.HARD_SEAT.id();
        if (stack.getItem() instanceof FreePlaceItem fpItem) {
            return fpItem.fixedModelId();
        }
        FreePlaceBlockType type = FreePlaceBlockType.fromItem(stack);
        String fallback = type == null ? FreePlaceModel.HARD_SEAT.id() : type.defaultModelId();
        CompoundTag tag = ItemData.getTag(stack);
        if (tag.isEmpty()) return fallback;
        String requested = tag.contains(ITEM_MODEL_TAG) ? tag.getString(ITEM_MODEL_TAG) : fallback;
        return type == null ? FreePlaceModel.fromId(requested).id() : type.resolveModelId(requested);
    }

    public static void writeItemModelId(ItemStack stack, String modelId) {
        if (stack == null || stack.isEmpty()) return;
        FreePlaceBlockType type = FreePlaceBlockType.fromItem(stack);
        String valid = type == null ? FreePlaceModel.fromId(modelId).id() : type.resolveModelId(modelId);
        ItemData.updateTag(stack, tag -> tag.putString(ITEM_MODEL_TAG, valid));
    }

    public static List<Vec3> seatWorldPositions(FreePlaceConfig cfg, BlockPos pos) {
        FreePlaceModel model = FreePlaceModel.fromId(cfg.modelId());
        if (!model.seat()) return List.of();
        List<Vec> corePts = cfg.seatPositions(
                ForgeLevelBlockSpace.toCell(pos),
                model == FreePlaceModel.HARD_SEAT,
                true);
        List<Vec3> out = new ArrayList<>(corePts.size());
        for (Vec v : corePts) out.add(new Vec3(v.x(), v.y(), v.z()));
        return out;
    }

    public static AABB transformedBounds(FreePlaceConfig cfg, FreePlaceModel model) {
        var b = cfg.transformedBounds(model.coreBounds());
        return new AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
    }

    public static void tagSeatAnchor(Entity seat, BlockPos anchorPos) {
        if (seat == null || anchorPos == null) return;
        seat.addTag(SEAT_ANCHOR_PREFIX + anchorPos.getX() + "," + anchorPos.getY() + "," + anchorPos.getZ());
    }

    public static BlockPos readSeatAnchor(Entity seat) {
        if (seat == null) return null;
        for (String tag : seat.getTags()) {
            if (!tag.startsWith(SEAT_ANCHOR_PREFIX)) continue;
            String[] parts = tag.substring(SEAT_ANCHOR_PREFIX.length()).split(",");
            if (parts.length != 3) continue;
            try {
                return new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
