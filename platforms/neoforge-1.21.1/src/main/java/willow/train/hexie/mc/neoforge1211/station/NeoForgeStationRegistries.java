package willow.train.hexie.mc.neoforge1211.station;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.StairBlock;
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
import willow.train.hexie.mc.neoforge1211.base.HexieEffects;
import willow.train.hexie.mc.neoforge1211.carbody.PartBlockItem;
import willow.train.hexie.station.facilities.StationFacilities;
import willow.train.hexie.station.weathering.WeatheringSteel;

/**
 * Complete MC 1.21.1 NeoForge native registries for Z10 Station, Ticketing, Weathering Steel,
 * Interior Decor, and Dining — preserving 100% original {@code hexie:*} block/item/BE/menu IDs.
 */
public final class NeoForgeStationRegistries {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(HexieCore.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HexieCore.MOD_ID);
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, HexieCore.MOD_ID);

    // ---------------------------------------------------------------------
    // Station Sign, Logo & Facilities
    // ---------------------------------------------------------------------

    public static final DeferredBlock<GroundStationSignBlock> GROUND_STATION_SIGN = registerBlock(
            "ground_station_sign",
            () -> new GroundStationSignBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.QUARTZ).strength(1.5f).sound(SoundType.STONE).noOcclusion()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<Block> CR_LOGO = registerBlock(
            "cr_logo",
            () -> new Block(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.PLANT).strength(1.5f, 3.0f).sound(SoundType.POLISHED_DEEPSLATE)),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<CeilingShelfBlock> CEILIN_SHELF = registerBlock(
            "ceilin_shelf",
            () -> new CeilingShelfBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.STONE)
                    .requiresCorrectToolForDrops().lightLevel(state -> 12)),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<YZTableBlock> YZ_TABLE = registerBlock(
            "yz_table",
            () -> new YZTableBlock(BlockBehaviour.Properties.of().dynamicShape()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.STONE)
                    .requiresCorrectToolForDrops()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<TicketVendorBlock> TICKET_VENDOR = registerBlock(
            "ticket_vendor",
            () -> new TicketVendorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.STONE)
                    .requiresCorrectToolForDrops()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<TurnstileBlock> TURNS_A = registerBlock(
            "turns_a_block",
            () -> new TurnstileBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.PLANT).strength(1.5f, 3.0f).sound(SoundType.COPPER)
                    .requiresCorrectToolForDrops()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<TurnstileCRBlock> TURNS_B = registerBlock(
            "turns_b_block",
            () -> new TurnstileCRBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.PLANT).strength(1.5f, 3.0f).sound(SoundType.COPPER)
                    .requiresCorrectToolForDrops().noOcclusion()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<ElectricFenceDoor> ELECTRIC_FENCE_DOOR = registerBlock(
            "electric_fence_door_block",
            () -> new ElectricFenceDoor(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.PLANT).strength(1.5f, 3.0f).sound(SoundType.COPPER)
                    .requiresCorrectToolForDrops().noOcclusion()),
            b -> new Item(new Item.Properties()));

    public static final DeferredBlock<ElectricFenceWall> ELECTRIC_FENCE_WALL = registerBlock(
            "electric_fence_wall_block",
            () -> new ElectricFenceWall(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.PLANT).strength(1.5f, 3.0f).sound(SoundType.COPPER)
                    .requiresCorrectToolForDrops()),
            b -> new ElectricFenceWallItem(b, new Item.Properties()));

    public static final DeferredBlock<MegaphoneBlock> MEGAPHONE = registerBlock(
            "megaphone",
            () -> new MegaphoneBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.STONE)
                    .requiresCorrectToolForDrops().noOcclusion()),
            b -> new PartBlockItem(b, new Item.Properties()));

    // ---------------------------------------------------------------------
    // Station & Interior Architecture / Decor Blocks
    // ---------------------------------------------------------------------

    public static final DeferredBlock<PanelBlockHalf> SMOOTH_QUARTZ_PANEL_HALF = registerBlock(
            "smooth_quartz_panel_half",
            () -> new PanelBlockHalf(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.STONE).requiresCorrectToolForDrops()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<PanelBlock4> SMOOTH_QUARTZ_PANEL_4 = registerBlock(
            "smooth_quartz_panel_4",
            () -> new PanelBlock4(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.STONE).requiresCorrectToolForDrops()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<PanelBlock2> SMOOTH_QUARTZ_PANEL_2 = registerBlock(
            "smooth_quartz_panel_2",
            () -> new PanelBlock2(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.STONE).requiresCorrectToolForDrops()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<AngleBlock22> SMOOTH_QUARTZ_ANGLE_22_UP = registerBlock(
            "smooth_quartz_angle_22_up",
            () -> new AngleBlock22(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.STONE).requiresCorrectToolForDrops()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<SlabBlock> CLAY_SLAB = registerBlock(
            "clay_slab",
            () -> new SlabBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.STONE).strength(1.5f, 3.0f).sound(SoundType.POLISHED_DEEPSLATE)
                    .requiresCorrectToolForDrops()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<StairBlock> CLAY_STAIRS = registerBlock(
            "clay_stairs",
            () -> new StairBlock(Blocks.CLAY.defaultBlockState(), BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.COPPER)
                    .requiresCorrectToolForDrops()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<GreenInsulationFenceBlock> GREEN_FENCE = registerBlock(
            "green_fence",
            () -> new GreenInsulationFenceBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.STONE).strength(1.5f, 3.0f).sound(SoundType.POLISHED_DEEPSLATE), 0),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<GreenInsulationFenceBlock> GREEN_FENCE_45 = registerBlock(
            "green_fence_45",
            () -> new GreenInsulationFenceBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.STONE).strength(1.5f, 3.0f).sound(SoundType.POLISHED_DEEPSLATE), 1),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<PanelBlockHalf> BOILING_WATER_PLACE = registerBlock(
            "boiling_water_place",
            () -> new WaterDispenserBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.STONE)
                    .requiresCorrectToolForDrops()),
            b -> new PartBlockItem(b, new Item.Properties()));

    public static final DeferredBlock<DirectionalCarpetBlock> ORIGINAL_25Z_FLOOR_CARPET = registerBlock(
            "original_25z_floor_carpet",
            () -> new DirectionalCarpetBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(0.1f, 0.1f).sound(SoundType.WOOL)),
            b -> new PartBlockItem(b, new Item.Properties()));

    // ---------------------------------------------------------------------
    // Weathering Resistant Steel (6 Unwaxed + 6 Plain Waxed)
    // ---------------------------------------------------------------------

    private static final Map<WeatheringSteel.Stage, DeferredBlock<FullWeatheringSteelBlock>> UNWAXED_STEEL =
            new EnumMap<>(WeatheringSteel.Stage.class);
    private static final Map<WeatheringSteel.Stage, DeferredBlock<Block>> WAXED_STEEL =
            new EnumMap<>(WeatheringSteel.Stage.class);

    static {
        for (WeatheringSteel.Stage stage : WeatheringSteel.Stage.values()) {
            DeferredBlock<FullWeatheringSteelBlock> unwaxed = registerBlock(
                    stage.blockPath(),
                    () -> new FullWeatheringSteelBlock(stage, steelProperties()),
                    b -> new BlockItem(b, new Item.Properties()));
            UNWAXED_STEEL.put(stage, unwaxed);

            DeferredBlock<Block> waxed = registerBlock(
                    stage.waxedBlockPath(),
                    () -> new Block(steelProperties()),
                    b -> new BlockItem(b, new Item.Properties()));
            WAXED_STEEL.put(stage, waxed);
        }
    }

    public static Optional<Block> weatheringSteelBlock(WeatheringSteel.Stage stage, boolean waxed) {
        if (stage == null) return Optional.empty();
        DeferredBlock<? extends Block> holder = waxed ? WAXED_STEEL.get(stage) : UNWAXED_STEEL.get(stage);
        return holder != null ? Optional.of(holder.get()) : Optional.empty();
    }

    // ---------------------------------------------------------------------
    // Ticketing, Dining & Crafting Resource Items
    // ---------------------------------------------------------------------

    public static final DeferredItem<TicketItem> SINGLE_TRIP_TICKET =
            ITEMS.register("ticket", () -> new TicketItem(new Item.Properties().stacksTo(1)));
    public static final DeferredItem<TicketItem> RED_SINGLE_TRIP_TICKET =
            ITEMS.register("red_ticket", () -> new TicketItem(new Item.Properties().stacksTo(1)));
    public static final DeferredItem<CardItem> CARD =
            ITEMS.register("card", () -> new CardItem(new Item.Properties().stacksTo(1)));

    public static final DeferredItem<Food1> TRAIN_DIET_1 = ITEMS.register("train_diet_1", () -> {
        var spec = StationFacilities.TRAIN_DIET_1;
        return new Food1(new Item.Properties().food(new FoodProperties.Builder()
                .nutrition(spec.nutrition())
                .saturationModifier(spec.saturationModifier())
                .effect(() -> new MobEffectInstance(MobEffects.HUNGER, spec.hungerDurationTicks(), 0, false, true), 1.0F)
                .effect(() -> new MobEffectInstance(MobEffects.CONFUSION, spec.confusionDurationTicks(), 0, false, true), 1.0F)
                .effect(() -> new MobEffectInstance(HexieEffects.NOODLE_SMELL, spec.noodleSmellDurationTicks(), 0, false, true), 1.0F)
                .alwaysEdible()
                .build()));
    });

    public static final DeferredItem<Item> WEATHERING_RESISTANT_STEEL_INGOT =
            ITEMS.register("weathering_resistant_steel_ingot", () -> new Item(new Item.Properties()));
    public static final DeferredItem<Item> WEATHERING_RESISTANT_STEEL_NUGGET =
            ITEMS.register("weathering_resistant_steel_nugget", () -> new Item(new Item.Properties()));
    public static final DeferredItem<Item> WEATHERING_RESISTANT_STEEL_BOARD =
            ITEMS.register("weathering_resistant_steel_board", () -> new Item(new Item.Properties()));
    public static final DeferredItem<Item> WEATHERING_RESISTANT_STEEL_STICK =
            ITEMS.register("weathering_resistant_steel_stick", () -> new Item(new Item.Properties()));
    public static final DeferredItem<Item> STEEL_STRING =
            ITEMS.register("steel_string", () -> new Item(new Item.Properties()));
    public static final DeferredItem<Item> PANTOGRAPH_STICK =
            ITEMS.register("pantograph_stick", () -> new Item(new Item.Properties()));

    // ---------------------------------------------------------------------
    // BlockEntityTypes & MenuTypes (exact legacy save-compatible IDs)
    // ---------------------------------------------------------------------

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MealTableEntity>> TABLE_BE =
            BLOCK_ENTITIES.register("yz_table", () -> BlockEntityType.Builder
                    .of(MealTableEntity::new, YZ_TABLE.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<GroundStationSignEntity>> GROUND_STATION_SIGN_BE =
            BLOCK_ENTITIES.register("ground_station_sign", () -> BlockEntityType.Builder
                    .of(GroundStationSignEntity::new, GROUND_STATION_SIGN.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MegaphoneBlockEntity>> MEGAPHONE_BE =
            BLOCK_ENTITIES.register("megaphone_block_entity", () -> BlockEntityType.Builder
                    .of(MegaphoneBlockEntity::new, MEGAPHONE.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ElectricFenceDoorEntity>> ELECTRIC_FENCE_DOOR_BE =
            BLOCK_ENTITIES.register("electric_fence_door", () -> BlockEntityType.Builder
                    .of(ElectricFenceDoorEntity::new, ELECTRIC_FENCE_DOOR.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<TurnstileBlockEntity>> TURNS_A_BE =
            BLOCK_ENTITIES.register("turns_a", () -> BlockEntityType.Builder
                    .of(TurnstileBlockEntity::new, TURNS_A.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<TurnstileCRBlockEntity>> TURNS_B_BE =
            BLOCK_ENTITIES.register("turns_b", () -> BlockEntityType.Builder
                    .of(TurnstileCRBlockEntity::new, TURNS_B.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<TicketVendorEntity>> TICKET_VENDOR_BE =
            BLOCK_ENTITIES.register("ticket_vendor", () -> BlockEntityType.Builder
                    .of(TicketVendorEntity::new, TICKET_VENDOR.get()).build(null));

    public static final DeferredHolder<MenuType<?>, MenuType<GroundStationSignMenu>> GROUND_STATION_SIGN_MENU =
            MENUS.register("ground_station_sign", () -> IMenuTypeExtension.create(GroundStationSignMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<TicketVendorMenu>> TICKET_VENDOR_MENU =
            MENUS.register("ticket_vendor_menu", () -> IMenuTypeExtension.create(TicketVendorMenu::new));

    private NeoForgeStationRegistries() {}

    private static BlockBehaviour.Properties steelProperties() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.0f, 3.0f)
                .sound(SoundType.COPPER)
                .requiresCorrectToolForDrops();
    }

    private static <T extends Block> DeferredBlock<T> registerBlock(String name, Supplier<T> factory,
                                                                    Function<T, Item> itemFactory) {
        DeferredBlock<T> block = BLOCKS.register(name, factory);
        ITEMS.register(name, () -> itemFactory.apply(block.get()));
        return block;
    }

    public static void register(IEventBus modBus) {
        DiningItems.register();
        NoodleDining.install();
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
    }
}
