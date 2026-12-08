package willow.train.hexie.mc.neoforge1211.signage;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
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

/**
 * MC 1.21.1 NeoForge native registries for Z8 Signage &amp; PIS blocks, items, BlockEntities, and menus.
 * All registry paths preserve 100% save compatibility with original {@code H:\hexie}.
 */
public final class NeoForgeSignageRegistries {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(HexieCore.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HexieCore.MOD_ID);
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, HexieCore.MOD_ID);

    private static final List<Supplier<? extends Block>> PASSENGER_PANEL_BLOCKS = new CopyOnWriteArrayList<>();
    private static final List<Supplier<? extends Block>> MARKING_PART_BLOCKS = new CopyOnWriteArrayList<>();

    // --- Editable Traditional Sign Blocks ---
    public static final DeferredBlock<TrainPanelBlock> TRAIN_BOTTOM_PANEL_BLOCK =
            BLOCKS.register("train_bottom_panel_block", () -> new TrainPanelBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.PLANT).strength(1.5f, 3.0f)
                            .sound(SoundType.COPPER).requiresCorrectToolForDrops()));

    public static final DeferredBlock<TrainNoBlock> TRAIN_NO_BLOCK =
            BLOCKS.register("train_no_block", () -> new TrainNoBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.PLANT).strength(1.5f, 3.0f)
                            .sound(SoundType.COPPER).requiresCorrectToolForDrops()));

    public static final DeferredBlock<TrainSpeedSignBlock> TRAIN_SPEED_BLOCK =
            BLOCKS.register("train_speed_block", () -> new TrainSpeedSignBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.PLANT).strength(1.5f, 3.0f)
                            .sound(SoundType.COPPER).requiresCorrectToolForDrops()));

    public static final DeferredBlock<LacqueredBoardBlock> LAQUERED_BOARD_BLOCK =
            BLOCKS.register("laquered_board_block", () -> new LacqueredBoardBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.PLANT).strength(1.5f, 3.0f)
                            .sound(SoundType.COPPER).requiresCorrectToolForDrops()));

    public static final DeferredBlock<CarriageTypeSignBlock> CARRIAGE_TYPE_SIGN_BLOCK =
            BLOCKS.register("carriage_type_sign", () -> new CarriageTypeSignBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(1.5f, 3.0f)
                            .sound(SoundType.COPPER).requiresCorrectToolForDrops().noOcclusion()));

    public static final DeferredBlock<Block> TRAIN_PANEL_SIGN_BLOCK =
            BLOCKS.register("train_panel_sign_block", () -> new Block(
                    BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(1.5f, 3.0f)
                            .sound(SoundType.COPPER).noOcclusion()));

    // --- Electronic Passenger Display Blocks (P0-4: strictly omit requiresCorrectToolForDrops per H:\hexie BlockInit:250-254) ---
    public static final DeferredBlock<Block> CRH2A_ELECTRONIC_SIGNAGE =
            BLOCKS.register("crh2a_electronic_signage", () -> new Block(
                    BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                            .strength(1.5f).sound(SoundType.METAL).noOcclusion()));

    public static final DeferredBlock<Block> CRH2A_CARRIAGE_NUMBER_DISPLAY =
            BLOCKS.register("crh2a_carriage_number_display", () -> new Block(
                    BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                            .strength(1.5f).sound(SoundType.METAL).noOcclusion()));

    // --- Sign Block Items ---
    public static final DeferredItem<TrainPanelItem> TRAIN_BOTTOM_PANEL_ITEM =
            ITEMS.register("train_bottom_panel_block",
                    () -> new TrainPanelItem(TRAIN_BOTTOM_PANEL_BLOCK.get(), new Item.Properties()));

    public static final DeferredItem<TrainNoItem> TRAIN_NO_ITEM =
            ITEMS.register("train_no_block",
                    () -> new TrainNoItem(TRAIN_NO_BLOCK.get(), new Item.Properties()));

    public static final DeferredItem<TrainNoItem> TRAIN_SPEED_ITEM =
            ITEMS.register("train_speed_block",
                    () -> new TrainNoItem(TRAIN_SPEED_BLOCK.get(), new Item.Properties()));

    public static final DeferredItem<TrainNoItem> LAQUERED_BOARD_BLOCK_ITEM =
            ITEMS.register("laquered_board_block",
                    () -> new TrainNoItem(LAQUERED_BOARD_BLOCK.get(), new Item.Properties()));

    public static final DeferredItem<BlockItem> CARRIAGE_TYPE_SIGN_ITEM =
            ITEMS.register("carriage_type_sign",
                    () -> new BlockItem(CARRIAGE_TYPE_SIGN_BLOCK.get(), new Item.Properties()));

    public static final DeferredItem<BlockItem> TRAIN_PANEL_SIGN_BLOCK_ITEM =
            ITEMS.register("train_panel_sign_block",
                    () -> new BlockItem(TRAIN_PANEL_SIGN_BLOCK.get(), new Item.Properties()));

    public static final DeferredItem<PassengerDisplayItem> CRH2A_ELECTRONIC_SIGNAGE_ITEM =
            ITEMS.register("crh2a_electronic_signage",
                    () -> new PassengerDisplayItem(CRH2A_ELECTRONIC_SIGNAGE.get(), new Item.Properties(), false));

    public static final DeferredItem<PassengerDisplayItem> CRH2A_CARRIAGE_NUMBER_DISPLAY_ITEM =
            ITEMS.register("crh2a_carriage_number_display",
                    () -> new PassengerDisplayItem(CRH2A_CARRIAGE_NUMBER_DISPLAY.get(), new Item.Properties(), true));

    // --- Signage Tools, Stickers, Markings & Logos ---
    public static final DeferredItem<BrushItem> BRUSH =
            ITEMS.register("brush", () -> new BrushItem(new Item.Properties()));

    public static final DeferredItem<ColoredBrushItem> COLORED_BRUSH =
            ITEMS.register("colored_brush", () -> new ColoredBrushItem(new Item.Properties().stacksTo(1)));

    public static final DeferredItem<GreenBrushItem> GREEN_BRUSH =
            ITEMS.register("green_brush", () -> new GreenBrushItem(new Item.Properties()));

    public static final DeferredItem<LacqueredBoardItem> LACQUERED_BOARD_ITEM =
            ITEMS.register("laquered_board_item", () -> new LacqueredBoardItem(new Item.Properties()));

    public static final DeferredItem<StickerItem> STICKER_ITEM =
            ITEMS.register("sticker_item", () -> new StickerItem(new Item.Properties()));

    public static final DeferredItem<PanelTextItem> PANEL_TEXT =
            ITEMS.register("panel_text", () -> new PanelTextItem(new Item.Properties()));

    public static final DeferredItem<CRHLogoItem> CRH_LOGO =
            ITEMS.register("crh_logo", () -> new CRHLogoItem(new Item.Properties()));

    public static final DeferredItem<Item> CA_25T =
            ITEMS.register("ca_25t", () -> new Item(new Item.Properties()));
    public static final DeferredItem<Item> SERIES_25_LOGOS =
            ITEMS.register("series25_logos", () -> new Item(new Item.Properties()));
    public static final DeferredItem<Item> LOCO_LOGOS =
            ITEMS.register("loco_logos", () -> new Item(new Item.Properties()));
    public static final DeferredItem<Item> LOGO_A25T =
            ITEMS.register("logo_a25t", () -> new Item(new Item.Properties()));

    // --- BlockEntities ---
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CarriageTypeSignEntity>> CARRIAGE_TYPE_SIGN_BE =
            BLOCK_ENTITIES.register("carriage_type_sign", () -> BlockEntityType.Builder
                    .of(CarriageTypeSignEntity::new, TRAIN_BOTTOM_PANEL_BLOCK.get(), CARRIAGE_TYPE_SIGN_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CarriageNoSignEntity>> CARRIAGE_NO_SIGN_BE =
            BLOCK_ENTITIES.register("carriage_no_sign", () -> BlockEntityType.Builder
                    .of(CarriageNoSignEntity::new, TRAIN_NO_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<TrainSpeedSignEntity>> TRAIN_SPEED_SIGN_BE =
            BLOCK_ENTITIES.register("carriage_speed_level_sign", () -> BlockEntityType.Builder
                    .of(TrainSpeedSignEntity::new, TRAIN_SPEED_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<LacqueredBoardEntity>> LAQUERED_BOARD_BE =
            BLOCK_ENTITIES.register("laquered_board", () -> BlockEntityType.Builder
                    .of(LacqueredBoardEntity::new, LAQUERED_BOARD_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PassengerPanelEntity>> PASSENGER_PANEL_BE =
            BLOCK_ENTITIES.register("passenger_panel", () -> {
                Set<Block> valid = new LinkedHashSet<>();
                for (Supplier<? extends Block> s : PASSENGER_PANEL_BLOCKS) valid.add(s.get());
                for (Block b : BuiltInRegistries.BLOCK) {
                    if (PassengerDisplayPanel.supports(b) && !(b instanceof VehicleMarkingSurface)) {
                        valid.add(b);
                    }
                }
                return BlockEntityType.Builder.of(PassengerPanelEntity::new, valid.toArray(Block[]::new)).build(null);
            });

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<VehicleMarkingPartEntity>> CRH2A_PART_BE =
            BLOCK_ENTITIES.register("crh2a_part", () -> {
                Set<Block> valid = new LinkedHashSet<>();
                for (Supplier<? extends Block> s : MARKING_PART_BLOCKS) valid.add(s.get());
                for (Block b : BuiltInRegistries.BLOCK) {
                    if (b instanceof VehicleMarkingSurface && b instanceof EntityBlock) valid.add(b);
                }
                return BlockEntityType.Builder.of(VehicleMarkingPartEntity::new, valid.toArray(Block[]::new)).build(null);
            });

    // --- Menus ---
    public static final DeferredHolder<MenuType<?>, MenuType<CarriageTypeSignEditMenu>> CARRIAGE_TYPE_SIGN_EDIT_MENU =
            MENUS.register("carriage_type_sign_edit_menu", () -> IMenuTypeExtension.create(CarriageTypeSignEditMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<CarriageNoSignEditMenu>> CARRIAGE_NO_SIGN_EDIT_MENU =
            MENUS.register("carriage_no_sign_edit_menu", () -> IMenuTypeExtension.create(CarriageNoSignEditMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<LacqueredBoardEditMenu>> LAQUERED_BOARD_EDIT_MENU =
            MENUS.register("laquered_board_edit_menu", () -> IMenuTypeExtension.create(LacqueredBoardEditMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<TrainSpeedSignEditMenu>> TRAIN_SPEED_SIGN_EDIT_MENU =
            MENUS.register("train_speed_sign_edit_menu", () -> IMenuTypeExtension.create(TrainSpeedSignEditMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<CarriageNumberMenu>> CARRIAGE_NUMBER_MENU =
            MENUS.register("carriage_number", () -> IMenuTypeExtension.create(CarriageNumberMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<PanelTextMenu>> PANEL_TEXT_MENU =
            MENUS.register("panel_text", () -> IMenuTypeExtension.create(PanelTextMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<CarriageMarkingMenu>> CARRIAGE_MARKING_MENU =
            MENUS.register("carriage_marking", () -> IMenuTypeExtension.create(CarriageMarkingMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<HeadNumberMenu>> HEAD_NUMBER_MENU =
            MENUS.register("head_number", () -> IMenuTypeExtension.create(HeadNumberMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<SS7DNumberMenu>> SS7D_NUMBER_MENU =
            MENUS.register("ss7d_number", () -> IMenuTypeExtension.create(SS7DNumberMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<Carriage25EndFaceMenu>> CARRIAGE25_ENDFACE_MENU =
            MENUS.register("carriage25g_endface_markings", () -> IMenuTypeExtension.create(Carriage25EndFaceMenu::new));

    private NeoForgeSignageRegistries() {}

    public static void addPassengerPanelBlock(Supplier<? extends Block> block) {
        PASSENGER_PANEL_BLOCKS.add(block);
    }

    public static void addMarkingPartBlock(Supplier<? extends Block> block) {
        MARKING_PART_BLOCKS.add(block);
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
    }
}
