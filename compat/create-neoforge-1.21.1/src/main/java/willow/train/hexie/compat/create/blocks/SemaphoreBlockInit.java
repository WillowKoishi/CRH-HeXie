package willow.train.hexie.compat.create.blocks;

import com.simibubi.create.foundation.data.CreateRegistrate;
import com.simibubi.create.foundation.data.SharedProperties;
import com.tterrag.registrate.util.entry.BlockEntry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;
import willow.train.hexie.compat.create.HexieCreateCompatBootstrap;
import willow.train.hexie.compat.create.HexieCreateCompatMod;

/** Registers HeXie's color-light and adjustable semaphores with exact legacy {@code hexie:*} IDs. */
public final class SemaphoreBlockInit {
    private static final CreateRegistrate REGISTRATE = HexieCreateCompatBootstrap.registrate();

    public static final BlockEntry<ThroughSignalBlock> HX_SEMAPHORE = REGISTRATE
            .block("create_hx_semaphore", ThroughSignalBlock::new)
            .initialProperties(SharedProperties::softMetal)
            .properties(p -> p.mapColor(MapColor.PODZOL).noOcclusion().sound(SoundType.NETHERITE_BLOCK))
            .onRegister(block -> BuiltInRegistries.BLOCK.addAlias(
                    HexieCreateCompatMod.hexieId("hx_semaphore"),
                    HexieCreateCompatMod.hexieId("create_hx_semaphore")))
            .item(ThroughSignalItem::new)
            .onRegister(item -> BuiltInRegistries.ITEM.addAlias(
                    HexieCreateCompatMod.hexieId("hx_semaphore"),
                    HexieCreateCompatMod.hexieId("create_hx_semaphore")))
            .build()
            .register();

    public static final BlockEntry<AdjustableSignalBlock> ADJUSTABLE_SEMAPHORE = REGISTRATE
            .block("create_adjustable_semaphore", AdjustableSignalBlock::new)
            .initialProperties(SharedProperties::softMetal)
            .properties(p -> p.mapColor(MapColor.PODZOL).noOcclusion().sound(SoundType.NETHERITE_BLOCK))
            .onRegister(block -> BuiltInRegistries.BLOCK.addAlias(
                    HexieCreateCompatMod.hexieId("adjustable_semaphore"),
                    HexieCreateCompatMod.hexieId("create_adjustable_semaphore")))
            .item(ThroughSignalItem::new)
            .onRegister(item -> BuiltInRegistries.ITEM.addAlias(
                    HexieCreateCompatMod.hexieId("adjustable_semaphore"),
                    HexieCreateCompatMod.hexieId("create_adjustable_semaphore")))
            .build()
            .register();

    private SemaphoreBlockInit() {}

    public static void register() {}
}
