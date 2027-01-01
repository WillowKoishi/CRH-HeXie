package willow.train.hexie.mc.neoforge1211.custom;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleBlock;
import willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleBlockEntity;
import willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleItem;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsItem;
import willow.train.hexie.mc.neoforge1211.luggage.SuitcaseBlock;
import willow.train.hexie.mc.neoforge1211.luggage.SuitcaseBlockEntity;
import willow.train.hexie.mc.neoforge1211.luggage.SuitcaseItem;

/**
 * Pure-V3 MC 1.21.1 NeoForge registry for Z9 Custom (FreePaint, FreeSticker, FreePlace, ModelWorkbench)
 * and Z0 {@code itrains}, preserving 100% save-compatible legacy HeXie registry IDs, block properties,
 * item stack caps, BlockEntity valid-block sets, and coplanar FreePaint extension inheritance.
 */
public final class NeoForgeCustomRegistries {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(HexieCore.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HexieCore.MOD_ID);

    // ---- Z9 Blocks ----

    public static final DeferredBlock<FreePlaceBlock> FREE_PLACE = BLOCKS.register(
            "free_place", () -> new FreePlaceBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(1.5f, 3.0f).sound(SoundType.STONE).noOcclusion().dynamicShape().forceSolidOn()));

    public static final DeferredBlock<FreePlaceBlock> FREE_PLACE_LUGGAGE_RACK = BLOCKS.register(
            FreePlaceModel.LUGGAGE_RACK.blockId().path(), () -> new FreePlaceBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(1.5f, 3.0f).sound(SoundType.METAL),
                    FreePlaceModel.ID_LUGGAGE_RACK));

    public static final DeferredBlock<FreePaintPanelBlock> FREE_PAINT_PANEL = BLOCKS.register(
            "free_paint_panel", () -> new FreePaintPanelBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(1.5f, 3.0f).sound(SoundType.METAL).noOcclusion().dynamicShape().forceSolidOn()));

    public static final DeferredBlock<FreePaintRoofBlock> FREE_PAINT_ROOF = BLOCKS.register(
            "free_paint_roof", () -> new FreePaintRoofBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(1.5f, 3.0f).sound(SoundType.METAL).noOcclusion().dynamicShape().forceSolidOn()));

    public static final DeferredBlock<FreePaintOmniBlock> FREE_PAINT_OMNI = BLOCKS.register(
            "free_paint_omni", () -> new FreePaintOmniBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(1.5f, 3.0f).sound(SoundType.METAL).noOcclusion().dynamicShape().forceSolidOn()));

    public static final DeferredBlock<ModelWorkbenchBlock> MODEL_WORKBENCH = BLOCKS.register(
            "model_workbench", () -> new ModelWorkbenchBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(1.5f, 3.0f).sound(SoundType.METAL).noOcclusion().dynamicShape().forceSolidOn()));

    public static final DeferredBlock<ModelWorkbenchColliderBlock> MODEL_WORKBENCH_COLLIDER = BLOCKS.register(
            "model_workbench_collider", () -> new ModelWorkbenchColliderBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(-1.0f, 3600000.0f).noOcclusion().noLootTable().dynamicShape().forceSolidOn()));

    public static final DeferredBlock<OmniConsoleBlock> OMNI_CONSOLE = BLOCKS.register(
            "omni_console", () -> new OmniConsoleBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(2.0f, 6.0f).sound(SoundType.METAL).noOcclusion().dynamicShape().forceSolidOn()));

    public static final DeferredBlock<SuitcaseBlock> SUITCASE = BLOCKS.register(
            "suitcase", () -> new SuitcaseBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLUE).strength(0.8f, 2.0f).sound(SoundType.WOOD).noOcclusion().noCollission().dynamicShape()));

    // ---- Z9 + Z0-iTrains Items ----

    public static final DeferredItem<FreePlaceItem> FREE_PLACE_ITEM = ITEMS.register(
            "free_place", () -> new FreePlaceItem(FREE_PLACE.get(), FreePlaceModel.HARD_SEAT, new Item.Properties()));

    public static final DeferredItem<FreePlaceItem> FREE_PLACE_SOFT_SEAT = ITEMS.register(
            "free_place_soft_seat", () -> new FreePlaceItem(FREE_PLACE.get(), FreePlaceModel.SOFT_SEAT, new Item.Properties()));

    public static final DeferredItem<FreePlaceItem> FREE_PLACE_LUGGAGE_RACK_ITEM = ITEMS.register(
            FreePlaceModel.LUGGAGE_RACK.itemId().path(),
            () -> new FreePlaceItem(FREE_PLACE_LUGGAGE_RACK.get(), FreePlaceModel.LUGGAGE_RACK, new Item.Properties()));

    public static final DeferredItem<FreePaintPanelBlockItem> FREE_PAINT_PANEL_ITEM = ITEMS.register(
            "free_paint_panel", () -> new FreePaintPanelBlockItem(FREE_PAINT_PANEL.get(), new Item.Properties()));

    public static final DeferredItem<FreePaintRoofBlockItem> FREE_PAINT_ROOF_ITEM = ITEMS.register(
            "free_paint_roof", () -> new FreePaintRoofBlockItem(FREE_PAINT_ROOF.get(), new Item.Properties()));

    public static final DeferredItem<FreePaintOmniBlockItem> FREE_PAINT_OMNI_ITEM = ITEMS.register(
            "free_paint_omni", () -> new FreePaintOmniBlockItem(FREE_PAINT_OMNI.get(), new Item.Properties()));

    public static final DeferredItem<ModelWorkbenchItem> MODEL_WORKBENCH_ITEM = ITEMS.register(
            "model_workbench", () -> new ModelWorkbenchItem(MODEL_WORKBENCH.get(), new Item.Properties().stacksTo(1)));

    public static final DeferredItem<OmniConsoleItem> OMNI_CONSOLE_ITEM = ITEMS.register(
            "omni_console", () -> new OmniConsoleItem(OMNI_CONSOLE.get(), new Item.Properties()));

    public static final DeferredItem<SuitcaseItem> SUITCASE_ITEM = ITEMS.register(
            "suitcase", () -> new SuitcaseItem(SUITCASE.get(), new Item.Properties().stacksTo(1)));

    public static final DeferredItem<FreePaintBrushItem> FREE_PAINT_BRUSH = ITEMS.register(
            "free_paint_brush", () -> new FreePaintBrushItem(new Item.Properties().stacksTo(1)));

    public static final DeferredItem<CustomStickerItem> CUSTOM_STICKER = ITEMS.register(
            "custom_sticker", () -> new CustomStickerItem(StickerMode.DECAL, new Item.Properties().stacksTo(1)));

    public static final DeferredItem<CustomStickerItem> WINDOW_STICKER = registerWindow(Style.SEALED);
    public static final DeferredItem<CustomStickerItem> DOUBLE_LIFT_WINDOW_STICKER = registerWindow(Style.DOUBLE_LIFT);
    public static final DeferredItem<CustomStickerItem> HALF_LIFT_WINDOW_STICKER = registerWindow(Style.HALF_LIFT);
    public static final DeferredItem<CustomStickerItem> INWARD_TILT_WINDOW_STICKER = registerWindow(Style.INWARD_TILT);

    private static DeferredItem<CustomStickerItem> registerWindow(Style style) {
        String path = ResourceLocation.parse(WindowMechanics.itemId(style)).getPath();
        return ITEMS.register(path, () -> new CustomStickerItem(style, new Item.Properties().stacksTo(1)));
    }

    public static CustomStickerItem windowItem(Style style) {
        return switch (style) {
            case SEALED -> WINDOW_STICKER.get();
            case DOUBLE_LIFT -> DOUBLE_LIFT_WINDOW_STICKER.get();
            case HALF_LIFT -> HALF_LIFT_WINDOW_STICKER.get();
            case INWARD_TILT -> INWARD_TILT_WINDOW_STICKER.get();
        };
    }

    public static final DeferredItem<ITrainsItem> ITRAINS = ITEMS.register(
            "itrains", () -> new ITrainsItem(new Item.Properties().stacksTo(1)));

    private static final List<Supplier<? extends Block>> EXTRA_FREE_PLACE_BLOCKS = new CopyOnWriteArrayList<>();

    public static void addFreePlaceBlock(Supplier<? extends Block> block) {
        if (block != null) {
            EXTRA_FREE_PLACE_BLOCKS.add(block);
        }
    }

    public static List<Block> freePlaceBlocks() {
        Set<Block> valid = new LinkedHashSet<>();
        valid.add(FREE_PLACE.get());
        valid.add(FREE_PLACE_LUGGAGE_RACK.get());
        for (Supplier<? extends Block> s : EXTRA_FREE_PLACE_BLOCKS) {
            Block b = s.get();
            if (b != null) valid.add(b);
        }
        return List.copyOf(valid);
    }

    // ---- Z9 BlockEntities ----

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FreePlaceBlockEntity>> FREE_PLACE_BE =
            BLOCK_ENTITIES.register("free_place", () -> {
                Set<Block> valid = new LinkedHashSet<>(freePlaceBlocks());
                for (Block b : BuiltInRegistries.BLOCK) {
                    if (b instanceof FreePlaceBlock) {
                        valid.add(b);
                    }
                }
                return BlockEntityType.Builder.of(FreePlaceBlockEntity::new, valid.toArray(Block[]::new)).build(null);
            });

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FreePaintPanelBlockEntity>> FREE_PAINT_PANEL_BE =
            BLOCK_ENTITIES.register("free_paint_panel", () -> BlockEntityType.Builder.of(
                    FreePaintPanelBlockEntity::new, FREE_PAINT_PANEL.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FreePaintRoofBlockEntity>> FREE_PAINT_ROOF_BE =
            BLOCK_ENTITIES.register("free_paint_roof", () -> BlockEntityType.Builder.of(
                    FreePaintRoofBlockEntity::new, FREE_PAINT_ROOF.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FreePaintOmniBlockEntity>> FREE_PAINT_OMNI_BE =
            BLOCK_ENTITIES.register("free_paint_omni", () -> BlockEntityType.Builder.of(
                    FreePaintOmniBlockEntity::new, FREE_PAINT_OMNI.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ModelWorkbenchBlockEntity>> MODEL_WORKBENCH_BE =
            BLOCK_ENTITIES.register("model_workbench", () -> BlockEntityType.Builder.of(
                    ModelWorkbenchBlockEntity::new, MODEL_WORKBENCH.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ModelWorkbenchColliderBlockEntity>> MODEL_WORKBENCH_COLLIDER_BE =
            BLOCK_ENTITIES.register("model_workbench_collider", () -> BlockEntityType.Builder.of(
                    ModelWorkbenchColliderBlockEntity::new, MODEL_WORKBENCH_COLLIDER.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<OmniConsoleBlockEntity>> OMNI_CONSOLE_BE =
            BLOCK_ENTITIES.register("omni_console", () -> BlockEntityType.Builder.of(
                    OmniConsoleBlockEntity::new, OMNI_CONSOLE.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SuitcaseBlockEntity>> SUITCASE_BE =
            BLOCK_ENTITIES.register("suitcase", () -> BlockEntityType.Builder.of(
                    SuitcaseBlockEntity::new, SUITCASE.get()).build(null));

    private NeoForgeCustomRegistries() {}

    public static void register(IEventBus modBus) {
        ResourceLocation legacyCustomDrivingConsole =
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "custom_driving_console");
        BLOCKS.addAlias(legacyCustomDrivingConsole, OMNI_CONSOLE.getId());
        ITEMS.addAlias(legacyCustomDrivingConsole, OMNI_CONSOLE_ITEM.getId());
        BLOCK_ENTITIES.addAlias(legacyCustomDrivingConsole, OMNI_CONSOLE_BE.getId());
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        StickerAttachments.register(modBus);
        StickerServerStore.registerEvents();

        // Ensure FreePaint panel & roof have coplanar extension definitions and inherit livery on extend
        if (HexieCore.partCatalog().raw("hexie:free_paint_panel") == PartCatalog.PartDefinition.NONE) {
            HexieCore.partCatalog().register("hexie:free_paint_panel",
                    new PartCatalog.PartDefinition(PartCatalog.Extension.SIDE, false, false));
        }
        if (HexieCore.partCatalog().raw("hexie:free_paint_roof") == PartCatalog.PartDefinition.NONE) {
            HexieCore.partCatalog().register("hexie:free_paint_roof",
                    new PartCatalog.PartDefinition(PartCatalog.Extension.ROOF, false, false));
        }
        PanelExtensionBridge.registerPostPlaceHook((level, sourcePos, placedPos, heldStack) -> {
            if (level.getBlockEntity(placedPos) instanceof FreePaintPanelBlockEntity dst) {
                if (ItemData.getTagElement(heldStack, FreePaintNbtCodec.PANEL_NBT_KEY) != null) {
                    dst.setConfig(FreePaintNbtCodec.readPanel(ItemData.getTag(heldStack)));
                } else if (level.getBlockEntity(sourcePos) instanceof FreePaintPanelBlockEntity src
                        && src.config().hasAnyTexture()) {
                    dst.setConfig(src.config());
                }
            } else if (level.getBlockEntity(placedPos) instanceof FreePaintRoofBlockEntity dst) {
                if (ItemData.getTagElement(heldStack, FreePaintNbtCodec.ROOF_NBT_KEY) != null) {
                    dst.setConfig(FreePaintNbtCodec.readRoof(ItemData.getTag(heldStack)));
                } else if (level.getBlockEntity(sourcePos) instanceof FreePaintRoofBlockEntity src) {
                    dst.setConfig(src.config());
                }
            } else if (level.getBlockEntity(placedPos) instanceof FreePaintOmniBlockEntity dst) {
                if (ItemData.getTagElement(heldStack, FreePaintNbtCodec.OMNI_NBT_KEY) != null) {
                    dst.setConfig(FreePaintNbtCodec.readOmni(ItemData.getTag(heldStack)));
                } else if (level.getBlockEntity(sourcePos) instanceof FreePaintOmniBlockEntity src) {
                    dst.setConfig(src.config());
                }
            }
        });
    }
}
