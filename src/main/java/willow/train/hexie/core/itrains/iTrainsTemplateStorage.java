package willow.train.hexie.core.itrains;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.core.util.general.ItemData;

/** Reads and writes saved iTrains carriage templates on handheld ItemStacks. */
public final class iTrainsTemplateStorage {
    public static final String ITEM_TEMPLATE_KEY = "HexieiTrainsTemplate";
    public static final String LEGACY_ITEM_TEMPLATE_KEY = "HexieCarriageBoardTemplate";

    private iTrainsTemplateStorage() {}

    public static boolean hasItemTemplate(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && (ItemData.getTagElement(stack, ITEM_TEMPLATE_KEY) != null
                        || ItemData.getTagElement(stack, LEGACY_ITEM_TEMPLATE_KEY) != null);
    }

    public static @Nullable iTrainsData readItemTemplate(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CompoundTag tag = ItemData.getTagElement(stack, ITEM_TEMPLATE_KEY);
        if (tag == null) tag = ItemData.getTagElement(stack, LEGACY_ITEM_TEMPLATE_KEY);
        if (tag == null || tag.isEmpty()) return null;
        return iTrainsData.readNbt(tag);
    }

    public static void writeItemTemplate(ItemStack stack, iTrainsData data) {
        if (stack == null || stack.isEmpty() || data == null) return;
        ItemData.setTagElement(stack, ITEM_TEMPLATE_KEY, data.sanitized().writeNbt());
    }
}
