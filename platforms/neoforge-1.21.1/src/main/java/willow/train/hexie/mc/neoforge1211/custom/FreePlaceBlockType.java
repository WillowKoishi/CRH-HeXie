package willow.train.hexie.mc.neoforge1211.custom;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;

/**
 * Thin MC 1.21.1 platform sub-interface of {@link willow.train.hexie.custom.freeplace.FreePlaceBlockType},
 * adding only {@link ItemStack} lookup.
 */
public interface FreePlaceBlockType extends willow.train.hexie.custom.freeplace.FreePlaceBlockType {
    static FreePlaceBlockType fromItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        if (stack.getItem() instanceof FreePlaceBlockType type) {
            return type;
        }
        if (stack.getItem() instanceof BlockItem item && item.getBlock() instanceof FreePlaceBlockType type) {
            return type;
        }
        return null;
    }
}
