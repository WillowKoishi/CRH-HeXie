package willow.train.hexie.core.modelworkbench;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.AABB;

/**
 * Custom cross-block collision box (AABB in block coordinates relative to the workbench block origin (0,0,0)).
 * Supports spanning multiple blocks around the anchor block (clamped to [-12, +13]).
 */
public record CollisionBoxEntry(
        String id,
        String name,
        float minX,
        float minY,
        float minZ,
        float maxX,
        float maxY,
        float maxZ,
        boolean enabled
) {
    public static final float MIN_COORD = -12.0f;
    public static final float MAX_COORD = 13.0f;
    public static final float MIN_SIZE = 0.03125f;

    public CollisionBoxEntry {
        id = (id == null || id.isBlank()) ? shortId() : id;
        name = (name == null || name.isBlank()) ? "碰撞箱" : name;
        float x0 = clampCoord(Math.min(minX, maxX));
        float y0 = clampCoord(Math.min(minY, maxY));
        float z0 = clampCoord(Math.min(minZ, maxZ));
        float x1 = clampCoord(Math.max(minX, maxX));
        float y1 = clampCoord(Math.max(minY, maxY));
        float z1 = clampCoord(Math.max(minZ, maxZ));
        if (x1 - x0 < MIN_SIZE) x1 = Math.min(MAX_COORD, x0 + MIN_SIZE);
        if (y1 - y0 < MIN_SIZE) y1 = Math.min(MAX_COORD, y0 + MIN_SIZE);
        if (z1 - z0 < MIN_SIZE) z1 = Math.min(MAX_COORD, z0 + MIN_SIZE);
        minX = x0; minY = y0; minZ = z0;
        maxX = x1; maxY = y1; maxZ = z1;
    }

    public static CollisionBoxEntry createDefault(String name) {
        return new CollisionBoxEntry(shortId(), name, 0f, 0f, 0f, 1f, 1f, 1f, true);
    }

    public static CollisionBoxEntry fromCenterSize(String id, String name,
                                                   float cx, float cy, float cz,
                                                   float sx, float sy, float sz,
                                                   boolean enabled) {
        float hx = Math.max(MIN_SIZE * 0.5f, Math.abs(sx) * 0.5f);
        float hy = Math.max(MIN_SIZE * 0.5f, Math.abs(sy) * 0.5f);
        float hz = Math.max(MIN_SIZE * 0.5f, Math.abs(sz) * 0.5f);
        return new CollisionBoxEntry(id, name, cx - hx, cy - hy, cz - hz, cx + hx, cy + hy, cz + hz, enabled);
    }

    public float centerX() { return (minX + maxX) * 0.5f; }
    public float centerY() { return (minY + maxY) * 0.5f; }
    public float centerZ() { return (minZ + maxZ) * 0.5f; }
    public float sizeX() { return maxX - minX; }
    public float sizeY() { return maxY - minY; }
    public float sizeZ() { return maxZ - minZ; }

    public CollisionBoxEntry withName(String next) {
        return new CollisionBoxEntry(id, next, minX, minY, minZ, maxX, maxY, maxZ, enabled);
    }

    public CollisionBoxEntry withEnabled(boolean next) {
        return new CollisionBoxEntry(id, name, minX, minY, minZ, maxX, maxY, maxZ, next);
    }

    public CollisionBoxEntry translated(float dx, float dy, float dz) {
        return new CollisionBoxEntry(id, name, minX + dx, minY + dy, minZ + dz, maxX + dx, maxY + dy, maxZ + dz, enabled);
    }

    public CollisionBoxEntry withCenter(float cx, float cy, float cz) {
        return fromCenterSize(id, name, cx, cy, cz, sizeX(), sizeY(), sizeZ(), enabled);
    }

    public CollisionBoxEntry withSize(float sx, float sy, float sz) {
        return fromCenterSize(id, name, centerX(), centerY(), centerZ(), sx, sy, sz, enabled);
    }

    public CollisionBoxEntry duplicate() {
        return new CollisionBoxEntry(shortId(), name + "_copy", minX, minY, minZ, maxX, maxY, maxZ, enabled);
    }

    public AABB toAabb() {
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", id);
        tag.putString("name", name);
        tag.putFloat("x0", minX);
        tag.putFloat("y0", minY);
        tag.putFloat("z0", minZ);
        tag.putFloat("x1", maxX);
        tag.putFloat("y1", maxY);
        tag.putFloat("z1", maxZ);
        tag.putBoolean("en", enabled);
        return tag;
    }

    public static CollisionBoxEntry readNbt(CompoundTag tag) {
        if (tag == null) return createDefault("碰撞箱");
        return new CollisionBoxEntry(
                tag.getString("id"),
                tag.getString("name"),
                tag.getFloat("x0"),
                tag.getFloat("y0"),
                tag.getFloat("z0"),
                tag.getFloat("x1"),
                tag.getFloat("y1"),
                tag.getFloat("z1"),
                !tag.contains("en") || tag.getBoolean("en"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeUtf(id, 48);
        buf.writeUtf(name, 96);
        buf.writeFloat(minX);
        buf.writeFloat(minY);
        buf.writeFloat(minZ);
        buf.writeFloat(maxX);
        buf.writeFloat(maxY);
        buf.writeFloat(maxZ);
        buf.writeBoolean(enabled);
    }

    public static CollisionBoxEntry readBuf(FriendlyByteBuf buf) {
        return new CollisionBoxEntry(
                buf.readUtf(48),
                buf.readUtf(96),
                buf.readFloat(), buf.readFloat(), buf.readFloat(),
                buf.readFloat(), buf.readFloat(), buf.readFloat(),
                buf.readBoolean());
    }

    public long signature() {
        long h = 17L;
        h = h * 31L + Float.floatToIntBits(minX);
        h = h * 31L + Float.floatToIntBits(minY);
        h = h * 31L + Float.floatToIntBits(minZ);
        h = h * 31L + Float.floatToIntBits(maxX);
        h = h * 31L + Float.floatToIntBits(maxY);
        h = h * 31L + Float.floatToIntBits(maxZ);
        h = h * 31L + (enabled ? 1 : 0);
        return h;
    }

    private static float clampCoord(float v) {
        if (!Float.isFinite(v)) return 0f;
        return Math.max(MIN_COORD, Math.min(MAX_COORD, v));
    }

    private static String shortId() {
        return "cb_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }
}
