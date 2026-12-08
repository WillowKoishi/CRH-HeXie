package willow.train.hexie.mc.neoforge1211.signage;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.signage.PanelConversionCatalog;
import willow.train.hexie.signage.SignagePanelEnums;

/**
 * Thin MC registry adapter over {@code :core} {@link PanelConversionCatalog} for all 46 built-in
 * 25-series/CR200J panel conversions, with optional runtime extension hooks so packs never create
 * circular dependencies into Z8.
 */
public final class PanelConversionRegistry {
    private static final Map<Supplier<? extends Block>, PanelTypes> EXTRA_BOTTOM_TO_TYPE = new HashMap<>();
    private static final Map<PanelTypes, Supplier<? extends Block>> EXTRA_TYPE_TO_BOTTOM = new EnumMap<>(PanelTypes.class);

    private static final Map<Supplier<? extends Block>, UpperPanelTypes> EXTRA_UPPER_TO_TYPE = new HashMap<>();
    private static final Map<UpperPanelTypes, Supplier<? extends Block>> EXTRA_TYPE_TO_UPPER = new EnumMap<>(UpperPanelTypes.class);

    private static final Map<Supplier<? extends Block>, SlabTypes> EXTRA_SLAB_TO_TYPE = new HashMap<>();
    private static final Map<SlabTypes, Supplier<? extends Block>> EXTRA_TYPE_TO_SLAB = new EnumMap<>(SlabTypes.class);

    private PanelConversionRegistry() {}

    public static synchronized void registerBottom(Supplier<? extends Block> block, PanelTypes type) {
        if (block == null || type == null) return;
        EXTRA_BOTTOM_TO_TYPE.put(block, type);
        EXTRA_TYPE_TO_BOTTOM.putIfAbsent(type, block);
    }

    public static synchronized void registerUpper(Supplier<? extends Block> block, UpperPanelTypes type) {
        if (block == null || type == null) return;
        EXTRA_UPPER_TO_TYPE.put(block, type);
        EXTRA_TYPE_TO_UPPER.putIfAbsent(type, block);
    }

    public static synchronized void registerSlab(Supplier<? extends Block> block, SlabTypes type) {
        if (block == null || type == null) return;
        EXTRA_SLAB_TO_TYPE.put(block, type);
        EXTRA_TYPE_TO_SLAB.putIfAbsent(type, block);
    }

    public static synchronized boolean canTransformBottom(Block block) {
        return matchBottomBlock(block) != null;
    }

    public static synchronized PanelTypes matchBottomBlock(Block block) {
        if (block == null) return null;
        Optional<SignagePanelEnums.PanelTypes> core = PanelConversionCatalog.matchBottomBlock(blockId(block));
        if (core.isPresent()) return fromCore(core.get());
        for (var entry : EXTRA_BOTTOM_TO_TYPE.entrySet()) {
            if (entry.getKey().get() == block) return entry.getValue();
        }
        return null;
    }

    public static synchronized Block matchBottomType(PanelTypes type, Block fallback) {
        if (type == null) return fallback;
        Block catalogBlock = resolveBlock(PanelConversionCatalog.matchBottomType(toCore(type)));
        if (catalogBlock != null) return catalogBlock;
        Supplier<? extends Block> supplier = EXTRA_TYPE_TO_BOTTOM.get(type);
        return supplier != null ? supplier.get() : fallback;
    }

    public static synchronized boolean canTransformUpper(Block block) {
        return matchUpperBlock(block) != null;
    }

    public static synchronized UpperPanelTypes matchUpperBlock(Block block) {
        if (block == null) return null;
        Optional<SignagePanelEnums.UpperPanelTypes> core = PanelConversionCatalog.matchUpperBlock(blockId(block));
        if (core.isPresent()) return fromCore(core.get());
        for (var entry : EXTRA_UPPER_TO_TYPE.entrySet()) {
            if (entry.getKey().get() == block) return entry.getValue();
        }
        return null;
    }

    public static synchronized Block matchUpperType(UpperPanelTypes type, Block fallback) {
        if (type == null) return fallback;
        Block catalogBlock = resolveBlock(PanelConversionCatalog.matchUpperType(toCore(type)));
        if (catalogBlock != null) return catalogBlock;
        Supplier<? extends Block> supplier = EXTRA_TYPE_TO_UPPER.get(type);
        return supplier != null ? supplier.get() : fallback;
    }

    public static synchronized boolean canTransformSlab(Block block) {
        return matchSlabBlock(block) != null;
    }

    public static synchronized SlabTypes matchSlabBlock(Block block) {
        if (block == null) return null;
        Optional<SignagePanelEnums.SlabTypes> core = PanelConversionCatalog.matchSlabBlock(blockId(block));
        if (core.isPresent()) return fromCore(core.get());
        for (var entry : EXTRA_SLAB_TO_TYPE.entrySet()) {
            if (entry.getKey().get() == block) return entry.getValue();
        }
        return null;
    }

    public static synchronized Block matchSlabType(SlabTypes type, Block fallback) {
        if (type == null) return fallback;
        Block catalogBlock = resolveBlock(PanelConversionCatalog.matchSlabType(toCore(type)));
        if (catalogBlock != null) return catalogBlock;
        Supplier<? extends Block> supplier = EXTRA_TYPE_TO_SLAB.get(type);
        return supplier != null ? supplier.get() : fallback;
    }

    static BlockId blockId(Block block) {
        if (block == null) return null;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        return id == null ? null : new BlockId(id.getNamespace(), id.getPath());
    }

    static Block resolveBlock(BlockId id) {
        if (id == null) return null;
        ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
        return BuiltInRegistries.BLOCK.containsKey(rl) ? BuiltInRegistries.BLOCK.get(rl) : null;
    }

    static SignagePanelEnums.PanelTypes toCore(PanelTypes type) {
        return SignagePanelEnums.PanelTypes.valueOf(type.name());
    }

    static PanelTypes fromCore(SignagePanelEnums.PanelTypes type) {
        return PanelTypes.valueOf(type.name());
    }

    static SignagePanelEnums.UpperPanelTypes toCore(UpperPanelTypes type) {
        return SignagePanelEnums.UpperPanelTypes.valueOf(type.name());
    }

    static UpperPanelTypes fromCore(SignagePanelEnums.UpperPanelTypes type) {
        return UpperPanelTypes.valueOf(type.name());
    }

    static SignagePanelEnums.SlabTypes toCore(SlabTypes type) {
        return SignagePanelEnums.SlabTypes.valueOf(type.name());
    }

    static SlabTypes fromCore(SignagePanelEnums.SlabTypes type) {
        return SlabTypes.valueOf(type.name());
    }
}
