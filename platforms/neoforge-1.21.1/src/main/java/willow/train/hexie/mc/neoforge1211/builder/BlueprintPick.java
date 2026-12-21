package willow.train.hexie.mc.neoforge1211.builder;

import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.Half;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchItem;
import willow.train.hexie.mc.neoforge1211.custom.WorkbenchNbtCodec;

/** The item determines the only compound a blueprint pick can copy, upload or restore. */
enum BlueprintPick {
    WORKBENCH(ModelWorkbenchItem.COPIED_SCENE_KEY),
    PANEL(FreePaintNbtCodec.PANEL_NBT_KEY),
    ROOF(FreePaintNbtCodec.ROOF_NBT_KEY),
    OMNI(FreePaintNbtCodec.OMNI_NBT_KEY),
    FREE_PLACE(FreePlaceNbtCodec.COPIED_CONFIG_TAG),
    PLAIN("");

    private final String key;

    BlueprintPick(String key) {
        this.key = key;
    }

    static BlueprintPick forItem(Item item) {
        return switch (item) {
            case ModelWorkbenchItem ignored -> WORKBENCH;
            case FreePaintPanelBlockItem ignored -> PANEL;
            case FreePaintRoofBlockItem ignored -> ROOF;
            case FreePaintOmniBlockItem ignored -> OMNI;
            case FreePlaceItem ignored -> FREE_PLACE;
            default -> PLAIN;
        };
    }

    CompoundTag copy(ItemStack stack) {
        if (this == PLAIN) return null;
        CompoundTag data = ItemData.getTagElement(stack, key);
        if (data == null || data.isEmpty()) return null;
        // ItemData already detached the compound from the stack's immutable component.
        CompoundTag filtered = new CompoundTag();
        filtered.put(key, data);
        return filtered;
    }

    Set<String> assets(CompoundTag filtered) {
        CompoundTag data = filtered.getCompound(key);
        return switch (this) {
            case WORKBENCH -> WorkbenchNbtCodec.readScene(data).referencedAssetHashes();
            case PANEL -> FreePaintNbtCodec.readPanel(data).allReferencedHashes();
            case ROOF -> FreePaintNbtCodec.readRoof(data).allReferencedHashes();
            case OMNI -> FreePaintNbtCodec.readOmni(data).allReferencedHashes();
            case FREE_PLACE, PLAIN -> Set.of();
        };
    }

    // Rebuild the stack on the server. Never install the client's compound directly.
    ItemStack restore(Item item, CompoundTag received) {
        if (this == PLAIN || received == null || !received.contains(key, Tag.TAG_COMPOUND)) {
            return new ItemStack(item);
        }
        CompoundTag data = received.getCompound(key);
        return switch (this) {
            case WORKBENCH -> {
                Direction dir = Direction.byName(data.getString(ModelWorkbenchItem.SRC_FACING_KEY));
                Direction facing = dir != null && dir.getAxis().isHorizontal() ? dir : Direction.NORTH;
                Half half = data.getBoolean(ModelWorkbenchItem.SRC_HALF_KEY) ? Half.TOP : Half.BOTTOM;
                yield ModelWorkbenchItem.withConfig(item, WorkbenchNbtCodec.readScene(data), facing, half);
            }
            case PANEL -> FreePaintPanelBlockItem.withConfig(item, FreePaintNbtCodec.readPanel(data));
            case ROOF -> FreePaintRoofBlockItem.withConfig(item, FreePaintNbtCodec.readRoof(data));
            case OMNI -> FreePaintOmniBlockItem.withConfig(item, FreePaintNbtCodec.readOmni(data));
            case FREE_PLACE -> {
                ItemStack stack = new ItemStack(item);
                FreePlaceNbtCodec.writeCopiedConfig(stack, FreePlaceNbtCodec.readNbt(data));
                yield stack;
            }
            case PLAIN -> new ItemStack(item);
        };
    }
}
