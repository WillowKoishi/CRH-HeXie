package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.LayoutMember;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.RackMount;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Outer-boundary save-compatible MC 1.21.1 NBT, item, buffer, and seat-tag codecs for `:core`
 * {@link FreePlaceConfig} / {@link FreePlaceCellData}, preserving all legacy HeXie keys verbatim.
 */
public final class FreePlaceNbtCodec {
    public static final String ITEM_MODEL_TAG = FreePlaceConfig.ITEM_MODEL_TAG;
    public static final String COPIED_CONFIG_TAG = "FreePlaceCopy";
    private static final String LEFT = "fp_rack_left";
    private static final String RIGHT = "fp_rack_right";
    private static final String MEMBER = "fp_layout_member";
    private static final String DEPTH = "fp_rack_depth";
    private static final String ANGLE = "fp_rack_angle";
    private static final String BEND = "fp_rack_bend";

    private FreePlaceNbtCodec() {}

    public static void writeCopiedConfig(ItemStack stack, FreePlaceConfig cfg) {
        if (stack == null || stack.isEmpty() || cfg == null) return;
        CompoundTag copy = new CompoundTag();
        writeNbt(copy, cfg);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putString(ITEM_MODEL_TAG, cfg.modelId());
            tag.put(COPIED_CONFIG_TAG, copy);
        });
    }

    public static java.util.Optional<FreePlaceConfig> readCopiedConfig(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return java.util.Optional.empty();
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return java.util.Optional.empty();
        CompoundTag tag = data.copyTag();
        if (!tag.contains(COPIED_CONFIG_TAG, net.minecraft.nbt.Tag.TAG_COMPOUND)) return java.util.Optional.empty();
        return java.util.Optional.of(readNbt(tag.getCompound(COPIED_CONFIG_TAG)));
    }

    /**
     * Applies copied pitch, roll, and offset rotated to match {@code placementYaw} (vanilla placement facing),
     * optionally preserving fine-grid offset when Ctrl snapping is active.
     */
    public static FreePlaceConfig applyCopiedPoseForPlacement(FreePlaceConfig copied, float placementYaw,
                                                              float fallbackOx, float fallbackOy, float fallbackOz,
                                                              boolean preserveGridOffset) {
        if (copied == null) {
            return new FreePlaceConfig(FreePlaceModel.HARD_SEAT.id(), placementYaw, 0f, 0f, fallbackOx, fallbackOy, fallbackOz);
        }
        if (copied.model() == FreePlaceModel.LUGGAGE_RACK && !preserveGridOffset
                && Math.abs(placementYaw - copied.yaw()) == 180f) {
            return RackMount.mirrorAcrossAisle(copied);
        }
        float ox, oy, oz;
        if (preserveGridOffset) {
            ox = fallbackOx;
            oy = fallbackOy;
            oz = fallbackOz;
        } else {
            double deltaRad = Math.toRadians(placementYaw - copied.yaw());
            double cos = Math.cos(deltaRad);
            double sin = Math.sin(deltaRad);
            ox = (float) (copied.offsetX() * cos - copied.offsetZ() * sin);
            oy = copied.offsetY();
            oz = (float) (copied.offsetX() * sin + copied.offsetZ() * cos);
        }
        return copied.withRotation(placementYaw, copied.pitch(), copied.roll()).withOffset(ox, oy, oz);
    }

    public static void writeNbt(CompoundTag tag, FreePlaceConfig cfg) {
        FreePlaceConfig c = cfg != null ? cfg : FreePlaceConfig.DEFAULT;
        writeCellData(tag, c.toCellData());
    }

    public static FreePlaceConfig readNbt(CompoundTag tag) {
        if (tag == null) return FreePlaceConfig.DEFAULT;
        return FreePlaceConfig.fromCellData(readCellData(tag));
    }

    /** Writes a Z0 SSOT {@link FreePlaceCellData} directly into a BlockEntity root tag with exact {@code fp_*} keys. */
    public static void writeCellData(CompoundTag tag, FreePlaceCellData data) {
        Objects.requireNonNull(tag, "tag");
        FreePlaceCellData d = data != null ? data : FreePlaceCellData.DEFAULT;
        tag.putString("fp_model", d.modelId());
        tag.putFloat("fp_yaw", d.yaw());
        tag.putFloat("fp_pitch", d.pitch());
        tag.putFloat("fp_roll", d.roll());
        tag.putFloat("fp_ox", d.offsetX());
        tag.putFloat("fp_oy", d.offsetY());
        tag.putFloat("fp_oz", d.offsetZ());
        // Writes also merge into existing tags on assembly and when emptying a rack.
        stripCargo(tag);
        if (!d.leftCargo().isEmpty()) tag.putString(LEFT, d.leftCargo());
        if (!d.rightCargo().isEmpty()) tag.putString(RIGHT, d.rightCargo());
        writeMember(tag, d.member());
        var profile = d.rackProfile();
        if (profile.equals(RackProfile.STANDARD)) {
            tag.remove(DEPTH);
            tag.remove(ANGLE);
            tag.remove(BEND);
        } else {
            tag.putFloat(DEPTH, profile.depth());
            tag.putFloat(ANGLE, profile.angle());
            tag.putFloat(BEND, profile.bend());
        }
    }

    public static void writeMember(CompoundTag tag, LayoutMember member) {
        if (member == null) tag.remove(MEMBER);
        else tag.putString(MEMBER, member.encode());
    }

    public static LayoutMember readMember(CompoundTag tag) {
        return LayoutMember.fromSave(tag.getString(MEMBER));
    }

    public static void stripCargo(CompoundTag tag) {
        tag.remove(LEFT);
        tag.remove(RIGHT);
    }

    /** Reads a BlockEntity root tag with exact {@code fp_*} keys into Z0 SSOT {@link FreePlaceCellData}. */
    public static FreePlaceCellData readCellData(CompoundTag tag) {
        if (tag == null) return FreePlaceCellData.DEFAULT;
        String id = tag.contains("fp_model") ? tag.getString("fp_model") : FreePlaceCellData.DEFAULT_MODEL_ID;
        return new FreePlaceCellData(
                id,
                tag.getFloat("fp_yaw"), tag.getFloat("fp_pitch"), tag.getFloat("fp_roll"),
                tag.getFloat("fp_ox"), tag.getFloat("fp_oy"), tag.getFloat("fp_oz"),
                tag.getString(LEFT), tag.getString(RIGHT), readMember(tag),
                tag.contains(DEPTH) && tag.contains(ANGLE) && tag.contains(BEND)
                        ? new RackProfile(tag.getFloat(DEPTH), tag.getFloat(ANGLE), tag.getFloat(BEND))
                        : RackProfile.STANDARD);
    }

    public static void writeBuf(FriendlyByteBuf buf, FreePlaceConfig cfg) {
        FreePlaceConfig c = cfg != null ? cfg : FreePlaceConfig.DEFAULT;
        buf.writeUtf(c.modelId(), FreePlaceModel.MAX_MODEL_ID_LENGTH);
        buf.writeFloat(c.yaw()); buf.writeFloat(c.pitch()); buf.writeFloat(c.roll());
        buf.writeFloat(c.offsetX()); buf.writeFloat(c.offsetY()); buf.writeFloat(c.offsetZ());
        if (c.model() == FreePlaceModel.LUGGAGE_RACK) {
            buf.writeFloat(c.rackProfile().depth());
            buf.writeFloat(c.rackProfile().angle());
            buf.writeFloat(c.rackProfile().bend());
        }
    }

    public static FreePlaceConfig readBuf(FriendlyByteBuf buf) {
        String id = buf.readUtf(FreePlaceModel.MAX_MODEL_ID_LENGTH);
        return new FreePlaceConfig(id,
                buf.readFloat(), buf.readFloat(), buf.readFloat(),
                buf.readFloat(), buf.readFloat(), buf.readFloat(),
                FreePlaceModel.ID_LUGGAGE_RACK.equals(id)
                        ? new RackProfile(buf.readFloat(), buf.readFloat(), buf.readFloat()) : RackProfile.STANDARD);
    }

    public static String readItemModelId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return FreePlaceModel.HARD_SEAT.id();
        FreePlaceBlockType type = FreePlaceBlockType.fromItem(stack);
        String fallback = type == null ? FreePlaceModel.HARD_SEAT.id() : type.defaultModelId();
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return fallback;
        CompoundTag tag = data.copyTag();
        String requested = tag.contains(ITEM_MODEL_TAG) ? tag.getString(ITEM_MODEL_TAG) : fallback;
        return type == null ? FreePlaceModel.fromId(requested).id() : type.resolveModelId(requested);
    }

    public static void writeItemModelId(ItemStack stack, String modelId) {
        if (stack == null || stack.isEmpty()) return;
        FreePlaceBlockType type = FreePlaceBlockType.fromItem(stack);
        String valid = type == null ? FreePlaceModel.fromId(modelId).id() : type.resolveModelId(modelId);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(ITEM_MODEL_TAG, valid));
    }

    public static List<Vec3> seatWorldPositions(FreePlaceConfig cfg, BlockPos pos) {
        if (cfg == null || pos == null) return List.of();
        List<Vec> corePts = cfg.seatWorldPositions(NeoForgeLevelBlockSpace.toCell(pos));
        if (corePts.isEmpty()) return List.of();
        List<Vec3> out = new ArrayList<>(corePts.size());
        for (Vec v : corePts) out.add(new Vec3(v.x(), v.y(), v.z()));
        return out;
    }

    public static AABB transformedBounds(FreePlaceConfig cfg, FreePlaceModel model) {
        FreePlaceConfig c = cfg != null ? cfg : FreePlaceConfig.DEFAULT;
        FreePlaceModel m = model != null ? model : FreePlaceModel.HARD_SEAT;
        var b = c.transformedBounds(m == c.model() ? c.bounds() : m.bounds());
        return new AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
    }

    public static void tagSeatAnchor(Entity seat, BlockPos anchorPos) {
        if (seat == null || anchorPos == null) return;
        seat.addTag(FreePlaceConfig.formatSeatAnchorTag(NeoForgeLevelBlockSpace.toCell(anchorPos)));
    }

    public static void moveSeatAnchor(Entity seat, BlockPos anchorPos) {
        if (seat.getTags().removeIf(tag -> tag.startsWith(FreePlaceConfig.SEAT_ANCHOR_PREFIX))) {
            tagSeatAnchor(seat, anchorPos);
        }
    }

    public static BlockPos readSeatAnchor(Entity seat) {
        if (seat == null) return null;
        Cell anchor = FreePlaceConfig.parseSeatAnchorTag(seat.getTags());
        return anchor == null ? null : NeoForgeLevelBlockSpace.toBlockPos(anchor);
    }
}
