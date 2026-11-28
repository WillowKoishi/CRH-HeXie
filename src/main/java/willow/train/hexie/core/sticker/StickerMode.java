package willow.train.hexie.core.sticker;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.core.HexieConstants;

/** Window and image-decal functions, each selected by a separate item. */
public enum StickerMode {
    WINDOW,
    DECAL;

    public static StickerMode fromItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        var key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (HexieConstants.asResource("window_sticker").equals(key)) return WINDOW;
        if (HexieConstants.asResource("custom_sticker").equals(key)) return DECAL;
        return null;
    }

    public StickerMode next() {
        return this == WINDOW ? DECAL : WINDOW;
    }

    public static StickerMode fromName(String name) {
        if (name == null) return WINDOW;
        for (var m : values()) {
            if (m.name().equalsIgnoreCase(name)) return m;
        }
        return WINDOW;
    }
}
