package willow.train.hexie.mc.neoforge1211.luggage;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Container;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BundleItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import willow.train.hexie.luggage.SuitcaseCatalog;
import willow.train.hexie.luggage.SuitcaseRackPose;
import willow.train.hexie.luggage.SuitcaseStyle;

/**
 * Platform component helpers for {@link SuitcaseItem}.
 *
 * <p>Uses vanilla {@link DataComponents#CONTAINER} for the 18-slot inventory and
 * {@link DataComponents#CUSTOM_DATA} for extensible style IDs and authoritative rack placement poses.</p>
 */
public final class SuitcaseDataComponents {
    private static final String KEY_STYLE = "HexieSuitcaseStyle";
    private static final String KEY_RACK_POSE = "HexieSuitcaseRackPose";

    private SuitcaseDataComponents() {}

    public static boolean isSuitcase(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.getItem() instanceof SuitcaseItem;
    }

    public static String styleId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return SuitcaseCatalog.STANDARD_NAVY_ID;
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom != null && custom.contains(KEY_STYLE)) {
            String raw = custom.copyTag().getString(KEY_STYLE);
            if (!raw.isBlank()) return raw;
        }
        if (stack.getItem() instanceof SuitcaseItem item) {
            return item.defaultStyleId();
        }
        return SuitcaseCatalog.STANDARD_NAVY_ID;
    }

    public static SuitcaseStyle style(ItemStack stack) {
        return SuitcaseCatalog.resolve(styleId(stack));
    }

    public static void setStyle(ItemStack stack, String styleId) {
        if (stack == null || stack.isEmpty()) return;
        String resolved = SuitcaseCatalog.resolve(styleId).id();
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(KEY_STYLE, resolved));
    }

    public static Optional<SuitcaseRackPose> rackPose(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return Optional.empty();
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom == null || !custom.contains(KEY_RACK_POSE)) return Optional.empty();
        CompoundTag root = custom.copyTag();
        if (!root.contains(KEY_RACK_POSE, Tag.TAG_COMPOUND)) return Optional.empty();
        CompoundTag p = root.getCompound(KEY_RACK_POSE);
        return Optional.of(new SuitcaseRackPose(
                p.getInt("O"),
                p.getFloat("X"),
                p.getFloat("Z"),
                p.getFloat("Y")));
    }

    public static void setRackPose(ItemStack stack, SuitcaseRackPose pose) {
        if (stack == null || stack.isEmpty() || pose == null) return;
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            CompoundTag p = new CompoundTag();
            p.putInt("O", pose.orientation());
            p.putFloat("X", pose.offsetX());
            p.putFloat("Z", pose.offsetZ());
            p.putFloat("Y", pose.yawJitterDeg());
            tag.put(KEY_RACK_POSE, p);
        });
    }

    public static void clearRackPose(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom == null || !custom.contains(KEY_RACK_POSE)) return;
        CompoundTag tag = custom.copyTag();
        tag.remove(KEY_RACK_POSE);
        if (tag.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
    }

    public static void readInventory(ItemStack stack, NonNullList<ItemStack> target) {
        for (int i = 0; i < target.size(); i++) {
            target.set(i, ItemStack.EMPTY);
        }
        if (stack == null || stack.isEmpty()) return;
        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        if (contents != null) {
            contents.copyInto(target);
        }
    }

    public static void writeInventory(ItemStack stack, Container container) {
        if (stack == null || stack.isEmpty() || container == null) return;
        List<ItemStack> list = new ArrayList<>(container.getContainerSize());
        boolean any = false;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack item = container.getItem(i);
            if (!item.isEmpty()) any = true;
            list.add(item.copy());
        }
        if (!any) {
            stack.remove(DataComponents.CONTAINER);
        } else {
            stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(list));
        }
    }

    public static int occupiedSlotCount(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        if (contents == null) return 0;
        int count = 0;
        for (ItemStack item : contents.nonEmptyItems()) {
            if (!item.isEmpty()) count++;
        }
        return count;
    }

    /** Prevents nested containers (suitcases, shulker boxes, bundles, or items carrying container contents). */
    public static boolean isForbiddenNestedContainer(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.getItem() instanceof SuitcaseItem) return true;
        if (stack.getItem() instanceof BundleItem) return true;
        if (stack.getItem() instanceof BlockItem bi && bi.getBlock() instanceof ShulkerBoxBlock) return true;
        if (!stack.getItem().canFitInsideContainerItems()) return true;
        ItemContainerContents container = stack.get(DataComponents.CONTAINER);
        if (container != null && container.nonEmptyItems().iterator().hasNext()) return true;
        BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
        return bundle != null && !bundle.isEmpty();
    }
}
