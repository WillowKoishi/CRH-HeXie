package willow.train.hexie.compat.create.shadow;

import net.minecraft.world.phys.AABB;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.spatial.model.Vec;

final class ShadowRenderBounds {
    private ShadowRenderBounds() {}

    static AABB forActors(AABB blocks) {
        // CEE extends three blocks around its base, P&W four above it. A recessed
        // roof can lower the mount by up to one block. Keep this out of Create's world bounds.
        return blocks.inflate(3, 4, 3);
    }

    static double radius(AABB local) {
        double x = Math.max(Math.abs(local.minX), Math.abs(local.maxX));
        double y = Math.max(Math.abs(local.minY), Math.abs(local.maxY));
        double z = Math.max(Math.abs(local.minZ), Math.abs(local.maxZ));
        return Math.sqrt(x * x + y * y + z * z);
    }

    static AABB swept(AABB local, SupportFrame previous, SupportFrame current) {
        AABB ends = at(local, previous).minmax(at(local, current));
        // Translation is linear. A rotating corner can bow outside the chord between
        // ticks. For slerp its acceleration is at most radius * angle² per tick²,
        // so the maximum deviation from the chord is one eighth of that bound.
        double trace = previous.x().dot(current.x()) + previous.y().dot(current.y()) + previous.z().dot(current.z());
        if (trace >= 3) return ends;
        double angle = Math.acos(Math.max(-1, (trace - 1) * 0.5));
        return ends.inflate(radius(local) * angle * angle / 8);
    }

    private static AABB at(AABB local, SupportFrame frame) {
        // The shadow can be a single block near the end of a long carriage.
        var center = local.getCenter();
        Vec world = frame.world(new Vec(center.x, center.y, center.z));
        double x = local.getXsize() * 0.5, y = local.getYsize() * 0.5, z = local.getZsize() * 0.5;
        double dx = Math.abs(frame.x().x()) * x + Math.abs(frame.y().x()) * y + Math.abs(frame.z().x()) * z;
        double dy = Math.abs(frame.x().y()) * x + Math.abs(frame.y().y()) * y + Math.abs(frame.z().y()) * z;
        double dz = Math.abs(frame.x().z()) * x + Math.abs(frame.y().z()) * y + Math.abs(frame.z().z()) * z;
        return new AABB(world.x() - dx, world.y() - dy, world.z() - dz,
                world.x() + dx, world.y() + dy, world.z() + dz);
    }

    /**
     * ClientContraption pads Y by one, then rounds both ends away from zero.
     * A shadow only contains the managed blocks, so its lower end can round up
     * (or its upper end down), excluding blocks or leaving zero sections.
     * Align just that end before Create applies its padding.
     */
    static AABB forCreate(AABB bounds) {
        double minY = bounds.minY;
        double maxY = bounds.maxY;
        if (minY > 1) minY = Math.floor((minY - 1) / 16) * 16 + 1;
        if (maxY < -1) maxY = Math.ceil((maxY + 1) / 16) * 16 - 1;
        if (minY == bounds.minY && maxY == bounds.maxY) return bounds;
        return new AABB(bounds.minX, minY, bounds.minZ, bounds.maxX, maxY, bounds.maxZ);
    }
}
