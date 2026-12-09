package willow.train.hexie.compat.create.blocks;

import com.simibubi.create.foundation.data.CreateRegistrate;
import com.tterrag.registrate.util.entry.BlockEntityEntry;
import net.minecraft.core.registries.BuiltInRegistries;
import willow.train.hexie.compat.create.HexieCreateCompatBootstrap;
import willow.train.hexie.compat.create.HexieCreateCompatMod;

/** Registers block entity types for HeXie's Create semaphores with save-migration aliases. */
public final class SemaphoreEntityInit {
    private static final CreateRegistrate REGISTRATE = HexieCreateCompatBootstrap.registrate();

    public static final BlockEntityEntry<ThroughSignalBlockEntity> HX_SEMAPHORE = REGISTRATE
            .blockEntity("create_hx_semaphore", ThroughSignalBlockEntity::new)
            .validBlocks(SemaphoreBlockInit.HX_SEMAPHORE)
            .onRegister(type -> BuiltInRegistries.BLOCK_ENTITY_TYPE.addAlias(
                    HexieCreateCompatMod.hexieId("hx_semaphore"),
                    HexieCreateCompatMod.hexieId("create_hx_semaphore")))
            .register();

    public static final BlockEntityEntry<AdjustableSignalBlockEntity> ADJUSTABLE_SEMAPHORE = REGISTRATE
            .blockEntity("create_adjustable_semaphore", AdjustableSignalBlockEntity::new)
            .validBlocks(SemaphoreBlockInit.ADJUSTABLE_SEMAPHORE)
            .onRegister(type -> BuiltInRegistries.BLOCK_ENTITY_TYPE.addAlias(
                    HexieCreateCompatMod.hexieId("adjustable_semaphore"),
                    HexieCreateCompatMod.hexieId("create_adjustable_semaphore")))
            .register();

    private SemaphoreEntityInit() {}

    public static void register() {}
}
