package willow.train.hexie.compat.create.shadow;

import net.minecraft.world.phys.AABB;

final class ShadowRenderBounds {
    private ShadowRenderBounds() {}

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
