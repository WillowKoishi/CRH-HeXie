package willow.train.hexie.mc.forge1201.builder;

import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import willow.train.hexie.HexieCore;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * MC 1.20.1 Forge native DeferredRegister bindings for Z6 Builder (造车台、蓝图台、和谐软盘、和谐磁光盘).
 */
public final class ForgeBuilderRegistries {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, HexieCore.MOD_ID);
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, HexieCore.MOD_ID);
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, HexieCore.MOD_ID);

    public static final RegistryObject<CarriageAssemblyBenchBlock> CARRIAGE_ASSEMBLY_BENCH =
            BLOCKS.register("carriage_assembly_bench", () -> new CarriageAssemblyBenchBlock(
                    BlockBehaviour.Properties.of().strength(3.5f, 6.0f).sound(SoundType.METAL).noOcclusion()));
    public static final RegistryObject<Item> CARRIAGE_ASSEMBLY_BENCH_ITEM =
            ITEMS.register("carriage_assembly_bench", () -> new BlockItem(
                    CARRIAGE_ASSEMBLY_BENCH.get(), new Item.Properties()));

    public static final RegistryObject<BlueprintTableBlock> BLUEPRINT_TABLE =
            BLOCKS.register("blueprint_table", () -> new BlueprintTableBlock(
                    BlockBehaviour.Properties.of().strength(2.5f, 4.0f).sound(SoundType.WOOD).noOcclusion()));
    public static final RegistryObject<Item> BLUEPRINT_TABLE_ITEM =
            ITEMS.register("blueprint_table", () -> new BlockItem(
                    BLUEPRINT_TABLE.get(), new Item.Properties()));

    public static final RegistryObject<HarmonyMediaItem> HARMONY_FLOPPY =
            ITEMS.register("harmony_floppy", () -> new HarmonyMediaItem(
                    StorageMediaRef.MediaKind.FLOPPY, new Item.Properties().stacksTo(1)));
    public static final RegistryObject<HarmonyMediaItem> HARMONY_MAGNETO_OPTICAL_DISC =
            ITEMS.register("harmony_magneto_optical_disc", () -> new HarmonyMediaItem(
                    StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC, new Item.Properties().stacksTo(1)));

    public static final RegistryObject<BlockEntityType<CarriageAssemblyBenchBlockEntity>>
            CARRIAGE_ASSEMBLY_BENCH_BE = BLOCK_ENTITIES.register("carriage_assembly_bench",
            () -> BlockEntityType.Builder.of(
                    CarriageAssemblyBenchBlockEntity::new, CARRIAGE_ASSEMBLY_BENCH.get()).build(null));

    public static final RegistryObject<MenuType<BlueprintTableMenu>> BLUEPRINT_TABLE_MENU =
            MENUS.register("blueprint_table", () -> IForgeMenuType.create(BlueprintTableMenu::new));

    private ForgeBuilderRegistries() {}

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
    }
}
