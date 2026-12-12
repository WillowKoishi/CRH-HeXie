package willow.train.hexie.mc.neoforge1211.builder;

import java.util.Objects;
import com.mojang.serialization.Codec;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * MC 1.21.1 NeoForge native DeferredRegister bindings for Z6 Builder (造车台、蓝图台、和谐软盘、和谐磁光盘).
 *
 * <p>Strictly registers Z6 Builder blocks, items, block entities, and menus ONLY — ZERO standalone
 * track blocks or vanilla rail bridges.
 */
public final class NeoForgeBuilderRegistries {
    private static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, HexieCore.MOD_ID);
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Byte>> MEDIA_STYLE =
            COMPONENTS.registerComponentType("media_style_v1", b -> b.persistent(Codec.BYTE)
                    .networkSynchronized(ByteBufCodecs.BYTE));

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(HexieCore.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HexieCore.MOD_ID);
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, HexieCore.MOD_ID);

    public static final DeferredBlock<CarriageAssemblyBenchBlock> CARRIAGE_ASSEMBLY_BENCH =
            BLOCKS.register("carriage_assembly_bench", () -> new CarriageAssemblyBenchBlock(
                    BlockBehaviour.Properties.of()
                            .mapColor(MapColor.METAL)
                            .strength(3.5f, 6.0f)
                            .sound(SoundType.METAL)
                            .noOcclusion()));
    public static final DeferredItem<BlockItem> CARRIAGE_ASSEMBLY_BENCH_ITEM =
            ITEMS.registerSimpleBlockItem(CARRIAGE_ASSEMBLY_BENCH);

    public static final DeferredBlock<BlueprintTableBlock> BLUEPRINT_TABLE =
            BLOCKS.register("blueprint_table", () -> new BlueprintTableBlock(
                    BlockBehaviour.Properties.of()
                            .mapColor(MapColor.WOOD)
                            .strength(2.5f, 4.0f)
                            .sound(SoundType.WOOD)
                            .noOcclusion()));
    public static final DeferredItem<BlockItem> BLUEPRINT_TABLE_ITEM =
            ITEMS.registerSimpleBlockItem(BLUEPRINT_TABLE);

    public static final DeferredBlock<MediaCustomizerBlock> CUSTOMIZER =
            BLOCKS.register("floppy_customizer", () -> new MediaCustomizerBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(3.5f, 6.0f).sound(SoundType.ANVIL).noOcclusion()));
    public static final DeferredItem<BlockItem> CUSTOMIZER_ITEM = ITEMS.registerSimpleBlockItem(CUSTOMIZER);
    public static final DeferredHolder<MenuType<?>, MenuType<MediaCustomizerMenu>> CUSTOMIZER_MENU =
            MENUS.register("floppy_customizer", () -> IMenuTypeExtension.create(MediaCustomizerMenu::new));

    public static final DeferredItem<HarmonyMediaItem> HARMONY_FLOPPY =
            ITEMS.register("harmony_floppy", () -> new HarmonyMediaItem(
                    StorageMediaRef.MediaKind.FLOPPY, new Item.Properties().stacksTo(1)));
    public static final DeferredItem<HarmonyMediaItem> HARMONY_MAGNETO_OPTICAL_DISC =
            ITEMS.register("harmony_magneto_optical_disc", () -> new HarmonyMediaItem(
                    StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC, new Item.Properties().stacksTo(1)));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CarriageAssemblyBenchBlockEntity>>
            CARRIAGE_ASSEMBLY_BENCH_BE = BLOCK_ENTITIES.register("carriage_assembly_bench",
            () -> BlockEntityType.Builder.of(
                    CarriageAssemblyBenchBlockEntity::new, CARRIAGE_ASSEMBLY_BENCH.get()).build(null));

    public static final DeferredHolder<MenuType<?>, MenuType<BlueprintTableMenu>> BLUEPRINT_TABLE_MENU =
            MENUS.register("blueprint_table", () -> IMenuTypeExtension.create(BlueprintTableMenu::new));
    public static final DeferredHolder<MenuType<?>, MenuType<AssemblyBenchMenu>> ASSEMBLY_BENCH_MENU =
            MENUS.register("carriage_assembly_bench", () -> IMenuTypeExtension.create(AssemblyBenchMenu::new));

    private NeoForgeBuilderRegistries() {}

    public static void register(IEventBus modBus) {
        Objects.requireNonNull(modBus, "modBus");
        ITEMS.addAlias(ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "harmony_hard_drive"),
                HARMONY_MAGNETO_OPTICAL_DISC.getId());
        COMPONENTS.register(modBus);
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
    }
}
