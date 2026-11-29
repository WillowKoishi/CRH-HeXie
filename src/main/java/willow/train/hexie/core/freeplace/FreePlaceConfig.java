package willow.train.hexie.core.freeplace;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Immutable transform & model configuration stored on each Free Place (随心放) block entity.
 */
public record FreePlaceConfig(
        String modelId,
        float yaw,
        float pitch,
        float roll,
        float offsetX,
        float offsetY,
        float offsetZ
) {
    public static final float MAX_OFFSET = 2.0f;
    public static final String ITEM_MODEL_TAG = "HexieFreePlaceModel";
    private static final String SEAT_ANCHOR_PREFIX = "hexie_fp_anchor:";

    /** Local seat cushion offsets relative to block center (0.5, 0, 0.5) for HARD_SEAT (seat_yz facing NORTH). */
    private static final Vec3[] HARD_SEAT_LOCAL_OFFSETS = {
            new Vec3(-0.25, 0.0, -0.3125),
            new Vec3(0.25, 0.0, -0.3125),
            new Vec3(0.25, 0.0, 0.3125),
            new Vec3(-0.25, 0.0, 0.3125)
    };

    public static final FreePlaceConfig DEFAULT =
            new FreePlaceConfig(FreePlaceModel.HARD_SEAT.id(), 0f, 0f, 0f, 0f, 0f, 0f);

    public FreePlaceConfig {
        modelId = FreePlaceModel.fromId(modelId).id();
        yaw = normalizeAngle(yaw);
        pitch = clampAngle(pitch);
        roll = clampAngle(roll);
        offsetX = clampOffset(offsetX);
        offsetY = clampOffset(offsetY);
        offsetZ = clampOffset(offsetZ);
    }

    public FreePlaceModel model() {
        return FreePlaceModel.fromId(modelId);
    }

    public FreePlaceConfig withModel(String nextModelId) {
        return new FreePlaceConfig(nextModelId, yaw, pitch, roll, offsetX, offsetY, offsetZ);
    }

    public FreePlaceConfig withRotation(float nextYaw, float nextPitch, float nextRoll) {
        return new FreePlaceConfig(modelId, nextYaw, nextPitch, nextRoll, offsetX, offsetY, offsetZ);
    }

    public FreePlaceConfig withOffset(float nextX, float nextY, float nextZ) {
        return new FreePlaceConfig(modelId, yaw, pitch, roll, nextX, nextY, nextZ);
    }

    /** Transforms rotation and sub-block offset by Minecraft's Mirror (applied first) then Y-axis Rotation. */
    public FreePlaceConfig transform(Mirror mirror, Rotation rotation) {
        float nextYaw = yaw;
        float nextPitch = pitch;
        float nextRoll = roll;
        float ox = offsetX;
        float oy = offsetY;
        float oz = offsetZ;

        if (mirror == Mirror.LEFT_RIGHT) {
            nextYaw = 180f - nextYaw;
            nextRoll = -nextRoll;
            oz = -oz;
        } else if (mirror == Mirror.FRONT_BACK) {
            nextYaw = -nextYaw;
            nextRoll = -nextRoll;
            ox = -ox;
        }

        if (rotation != null) {
            switch (rotation) {
                case CLOCKWISE_90 -> {
                    nextYaw += 90f;
                    float tmp = ox;
                    ox = -oz;
                    oz = tmp;
                }
                case CLOCKWISE_180 -> {
                    nextYaw += 180f;
                    ox = -ox;
                    oz = -oz;
                }
                case COUNTERCLOCKWISE_90 -> {
                    nextYaw += 270f;
                    float tmp = ox;
                    ox = oz;
                    oz = -tmp;
                }
                default -> {}
            }
        }
        return new FreePlaceConfig(modelId, nextYaw, nextPitch, nextRoll, ox, oy, oz);
    }

    public void writeNbt(CompoundTag tag) {
        tag.putString("fp_model", modelId);
        tag.putFloat("fp_yaw", yaw);
        tag.putFloat("fp_pitch", pitch);
        tag.putFloat("fp_roll", roll);
        tag.putFloat("fp_ox", offsetX);
        tag.putFloat("fp_oy", offsetY);
        tag.putFloat("fp_oz", offsetZ);
    }

    public static FreePlaceConfig readNbt(CompoundTag tag) {
        if (tag == null) return DEFAULT;
        String id = tag.contains("fp_model") ? tag.getString("fp_model") : FreePlaceModel.HARD_SEAT.id();
        return new FreePlaceConfig(
                id,
                tag.getFloat("fp_yaw"),
                tag.getFloat("fp_pitch"),
                tag.getFloat("fp_roll"),
                tag.getFloat("fp_ox"),
                tag.getFloat("fp_oy"),
                tag.getFloat("fp_oz"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeUtf(modelId, 64);
        buf.writeFloat(yaw);
        buf.writeFloat(pitch);
        buf.writeFloat(roll);
        buf.writeFloat(offsetX);
        buf.writeFloat(offsetY);
        buf.writeFloat(offsetZ);
    }

    public static FreePlaceConfig readBuf(FriendlyByteBuf buf) {
        return new FreePlaceConfig(
                buf.readUtf(64),
                buf.readFloat(),
                buf.readFloat(),
                buf.readFloat(),
                buf.readFloat(),
                buf.readFloat(),
                buf.readFloat());
    }

    public static String readItemModelId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return FreePlaceModel.HARD_SEAT.id();
        var type = FreePlaceBlockType.fromItem(stack);
        String fallback = type == null ? FreePlaceModel.HARD_SEAT.id() : type.defaultModelId();
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return fallback;
        CompoundTag tag = data.copyTag();
        String requested = tag.contains(ITEM_MODEL_TAG) ? tag.getString(ITEM_MODEL_TAG) : fallback;
        return type == null ? FreePlaceModel.fromId(requested).id() : type.resolveModelId(requested);
    }

    public static void writeItemModelId(ItemStack stack, String modelId) {
        if (stack == null || stack.isEmpty()) return;
        var type = FreePlaceBlockType.fromItem(stack);
        String valid = type == null ? FreePlaceModel.fromId(modelId).id() : type.resolveModelId(modelId);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(ITEM_MODEL_TAG, valid));
    }

    /**
     * Initial yaw matching HeXie seat placement convention:
     * - Clicking a horizontal wall face points the seat outward from the wall (backrest flush to wall).
     * - Clicking a floor/ceiling face points the seat toward the player (opposite player horizontal facing).
     */
    public static float initialYawForPlacement(Direction clickedFace, Direction playerHorizontalDir) {
        Direction target;
        if (clickedFace != null && clickedFace.getAxis().isHorizontal()) {
            target = clickedFace;
        } else {
            Direction horiz = (playerHorizontalDir != null && playerHorizontalDir.getAxis().isHorizontal())
                    ? playerHorizontalDir : Direction.SOUTH;
            target = horiz.getOpposite();
        }
        return switch (target) {
            case EAST -> 90f;
            case SOUTH -> 180f;
            case WEST -> 270f;
            default -> 0f;
        };
    }

    /**
     * Computes world-space seat anchor coordinates for this placed model (4 seats for HARD_SEAT,
     * 1 seat for SOFT_SEAT), transformed by the block's rotation and sub-block offset.
     */
    public List<Vec3> seatWorldPositions(BlockPos pos) {
        if (!model().seat()) return List.of();
        Quaterniond q = new Quaterniond().rotationYXZ(
                Math.toRadians(-yaw),
                Math.toRadians(pitch),
                Math.toRadians(roll));
        double cx = pos.getX() + 0.5 + offsetX;
        double cy = pos.getY() + 0.5 + offsetY;
        double cz = pos.getZ() + 0.5 + offsetZ;

        if (model() == FreePlaceModel.HARD_SEAT) {
            Vec3[] out = new Vec3[HARD_SEAT_LOCAL_OFFSETS.length];
            for (int i = 0; i < HARD_SEAT_LOCAL_OFFSETS.length; i++) {
                Vec3 loc = HARD_SEAT_LOCAL_OFFSETS[i];
                // Rotate around block center (0.5, 0.5, 0.5), then move seat entity Y to cushion base (-0.5)
                Vector3d v = q.transform(new Vector3d(loc.x, -0.5 + loc.y, loc.z));
                out[i] = new Vec3(cx + v.x, cy + v.y, cz + v.z);
            }
            return List.of(out);
        }
        Vector3d v = q.transform(new Vector3d(0.0, -0.5, 0.0));
        return List.of(new Vec3(cx + v.x, cy + v.y, cz + v.z));
    }

    /** Bounds follow the center, YXZ rotation and offset used by all rendering paths. */
    public AABB transformedBounds(AABB local) {
        var rotation = new Quaterniond().rotationYXZ(Math.toRadians(-yaw), Math.toRadians(pitch), Math.toRadians(roll));
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int corner = 0; corner < 8; corner++) {
            var point = rotation.transform(new Vector3d(
                    ((corner & 1) == 0 ? local.minX : local.maxX) - .5,
                    ((corner & 2) == 0 ? local.minY : local.maxY) - .5,
                    ((corner & 4) == 0 ? local.minZ : local.maxZ) - .5));
            point.add(.5 + offsetX, .5 + offsetY, .5 + offsetZ);
            minX = Math.min(minX, point.x); minY = Math.min(minY, point.y); minZ = Math.min(minZ, point.z);
            maxX = Math.max(maxX, point.x); maxY = Math.max(maxY, point.y); maxZ = Math.max(maxZ, point.z);
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public static void tagSeatAnchor(Entity seat, BlockPos anchorPos) {
        if (seat == null || anchorPos == null) return;
        seat.addTag(SEAT_ANCHOR_PREFIX + anchorPos.getX() + "," + anchorPos.getY() + "," + anchorPos.getZ());
    }

    public static BlockPos readSeatAnchor(Entity seat) {
        if (seat == null) return null;
        for (String tag : seat.getTags()) {
            if (!tag.startsWith(SEAT_ANCHOR_PREFIX)) continue;
            String rest = tag.substring(SEAT_ANCHOR_PREFIX.length());
            String[] parts = rest.split(",");
            if (parts.length != 3) continue;
            try {
                return new BlockPos(
                        Integer.parseInt(parts[0]),
                        Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static float normalizeAngle(float deg) {
        if (!Float.isFinite(deg)) return 0f;
        float r = deg % 360f;
        if (r < 0f) r += 360f;
        return r;
    }

    private static float clampAngle(float deg) {
        if (!Float.isFinite(deg)) return 0f;
        return Math.max(-180f, Math.min(180f, deg));
    }

    private static float clampOffset(float v) {
        if (!Float.isFinite(v)) return 0f;
        return Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, v));
    }
}
