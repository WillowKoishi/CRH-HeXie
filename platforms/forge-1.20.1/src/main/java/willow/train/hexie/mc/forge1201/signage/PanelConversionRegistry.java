package willow.train.hexie.mc.forge1201.signage;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.world.level.block.Block;

/**
 * Decoupled bidirectional mapping between rolling-stock pack panel blocks and traditional
 * editable sign variants ({@link PanelTypes}, {@link UpperPanelTypes}, {@link SlabTypes}).
 * Packs register their mappings at bootstrap time so Z8 never imports Z11 packs.
 */
public final class PanelConversionRegistry {
    private static final Map<Supplier<? extends Block>, PanelTypes> BOTTOM_TO_TYPE = new HashMap<>();
    private static final Map<PanelTypes, Supplier<? extends Block>> TYPE_TO_BOTTOM = new EnumMap<>(PanelTypes.class);

    private static final Map<Supplier<? extends Block>, UpperPanelTypes> UPPER_TO_TYPE = new HashMap<>();
    private static final Map<UpperPanelTypes, Supplier<? extends Block>> TYPE_TO_UPPER = new EnumMap<>(UpperPanelTypes.class);

    private static final Map<Supplier<? extends Block>, SlabTypes> SLAB_TO_TYPE = new HashMap<>();
    private static final Map<SlabTypes, Supplier<? extends Block>> TYPE_TO_SLAB = new EnumMap<>(SlabTypes.class);

    private PanelConversionRegistry() {}

    public static synchronized void registerBottom(Supplier<? extends Block> block, PanelTypes type) {
        BOTTOM_TO_TYPE.put(block, type);
        TYPE_TO_BOTTOM.putIfAbsent(type, block);
    }

    public static synchronized void registerUpper(Supplier<? extends Block> block, UpperPanelTypes type) {
        UPPER_TO_TYPE.put(block, type);
        TYPE_TO_UPPER.putIfAbsent(type, block);
    }

    public static synchronized void registerSlab(Supplier<? extends Block> block, SlabTypes type) {
        SLAB_TO_TYPE.put(block, type);
        TYPE_TO_SLAB.putIfAbsent(type, block);
    }

    public static synchronized boolean canTransformBottom(Block block) {
        return matchBottomBlock(block) != null;
    }

    public static synchronized PanelTypes matchBottomBlock(Block block) {
        for (var entry : BOTTOM_TO_TYPE.entrySet()) {
            if (entry.getKey().get() == block) return entry.getValue();
        }
        return null;
    }

    public static synchronized Block matchBottomType(PanelTypes type, Block fallback) {
        Supplier<? extends Block> supplier = TYPE_TO_BOTTOM.get(type);
        return supplier != null ? supplier.get() : fallback;
    }

    public static synchronized boolean canTransformUpper(Block block) {
        return matchUpperBlock(block) != null;
    }

    public static synchronized UpperPanelTypes matchUpperBlock(Block block) {
        for (var entry : UPPER_TO_TYPE.entrySet()) {
            if (entry.getKey().get() == block) return entry.getValue();
        }
        return null;
    }

    public static synchronized Block matchUpperType(UpperPanelTypes type, Block fallback) {
        Supplier<? extends Block> supplier = TYPE_TO_UPPER.get(type);
        return supplier != null ? supplier.get() : fallback;
    }

    public static synchronized boolean canTransformSlab(Block block) {
        return matchSlabBlock(block) != null;
    }

    public static synchronized SlabTypes matchSlabBlock(Block block) {
        for (var entry : SLAB_TO_TYPE.entrySet()) {
            if (entry.getKey().get() == block) return entry.getValue();
        }
        return null;
    }

    public static synchronized Block matchSlabType(SlabTypes type, Block fallback) {
        Supplier<? extends Block> supplier = TYPE_TO_SLAB.get(type);
        return supplier != null ? supplier.get() : fallback;
    }
}
