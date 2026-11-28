package willow.train.hexie.interaction.item.tools;

import java.util.List;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.core.creative.CreativeCatalog;

/**
 * Compatibility facade over the unified {@link CreativeCatalog}.
 * Keeps legacy carriage pickers, CarriageFlow palettes, and GameTests working unchanged.
 */
public final class CarriagePartCatalog {
    private CarriagePartCatalog() {}

    public static String[] creativeNames() {
        return CreativeCatalog.get().legacyCreativeNames();
    }

    /** Fresh stacks; callers never own or mutate the shared declarations. Call after item registration. */
    public static List<ItemStack> palette(String name) {
        return CreativeCatalog.get().legacyPalette(name);
    }
}
