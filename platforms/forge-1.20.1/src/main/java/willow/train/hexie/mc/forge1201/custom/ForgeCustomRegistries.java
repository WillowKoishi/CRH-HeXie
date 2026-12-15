package willow.train.hexie.mc.forge1201.custom;

import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import willow.train.hexie.HexieCore;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.mc.forge1201.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.forge1201.itrains.ITrainsItem;

/**
 * Pure-V3 MC 1.21.1 NeoForge registry for Z9 Custom (FreePaint, FreeSticker, FreePlace, ModelWorkbench)
 * and Z0 {@code itrains}, preserving 100% save-compatible {@code H:\hexie} registry IDs.
 */
public final class ForgeCustomRegistries {
    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, HexieCore.MOD_ID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, HexieCore.MOD_ID);

    // ---- Z9 Blocks ----

    public static final RegistryObject<FreePlaceBlock> FREE_PLACE = BLOCKS.register(
            "free_place", () -> new FreePlaceBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.WOOD).strength(1.5f).sound(SoundType.WOOD).noOcclusion().dynamicShape().forceSolidOn()));

    public static final RegistryObject<FreePaintPanelBlock> FREE_PAINT_PANEL = BLOCKS.register(
            "free_paint_panel", () -> new FreePaintPanelBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(2.0f).sound(SoundType.METAL).noOcclusion().dynamicShape().forceSolidOn()));

    public static final RegistryObject<FreePaintRoofBlock> FREE_PAINT_ROOF = BLOCKS.register(
            "free_paint_roof", () -> new FreePaintRoofBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(2.0f).sound(SoundType.METAL).noOcclusion().dynamicShape().forceSolidOn()));

    public static final RegistryObject<ModelWorkbenchBlock> MODEL_WORKBENCH = BLOCKS.register(
            "model_workbench", () -> new ModelWorkbenchBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(2.5f).sound(SoundType.METAL).noOcclusion().dynamicShape().forceSolidOn()));

    public static final RegistryObject<ModelWorkbenchColliderBlock> MODEL_WORKBENCH_COLLIDER = BLOCKS.register(
            "model_workbench_collider", () -> new ModelWorkbenchColliderBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE).strength(-1.0f, 3600000.0f).noOcclusion().noLootTable().dynamicShape().forceSolidOn()));

    // ---- Z9 + Z0-iTrains Items ----

    public static final RegistryObject<FreePlaceItem> FREE_PLACE_ITEM = ITEMS.register(
            "free_place", () -> new FreePlaceItem(FREE_PLACE.get(), FreePlaceModel.HARD_SEAT, new Item.Properties()));

    public static final RegistryObject<FreePlaceItem> FREE_PLACE_SOFT_SEAT = ITEMS.register(
            "free_place_soft_seat", () -> new FreePlaceItem(FREE_PLACE.get(), FreePlaceModel.SOFT_SEAT, new Item.Properties()));

    public static final RegistryObject<FreePaintPanelBlockItem> FREE_PAINT_PANEL_ITEM = ITEMS.register(
            "free_paint_panel", () -> new FreePaintPanelBlockItem(FREE_PAINT_PANEL.get(), new Item.Properties()));

    public static final RegistryObject<FreePaintRoofBlockItem> FREE_PAINT_ROOF_ITEM = ITEMS.register(
            "free_paint_roof", () -> new FreePaintRoofBlockItem(FREE_PAINT_ROOF.get(), new Item.Properties()));

    public static final RegistryObject<ModelWorkbenchItem> MODEL_WORKBENCH_ITEM = ITEMS.register(
            "model_workbench", () -> new ModelWorkbenchItem(MODEL_WORKBENCH.get(), new Item.Properties().stacksTo(1)));

    public static final RegistryObject<FreePaintBrushItem> FREE_PAINT_BRUSH = ITEMS.register(
            "free_paint_brush", () -> new FreePaintBrushItem(new Item.Properties().stacksTo(1)));

    public static final RegistryObject<CustomStickerItem> CUSTOM_STICKER = ITEMS.register(
            "custom_sticker", () -> new CustomStickerItem(StickerMode.DECAL, new Item.Properties().stacksTo(1)));

    public static final RegistryObject<CustomStickerItem> WINDOW_STICKER = ITEMS.register(
            "window_sticker", () -> new CustomStickerItem(StickerMode.WINDOW, new Item.Properties().stacksTo(1)));

    public static final RegistryObject<ITrainsItem> ITRAINS = ITEMS.register(
            "itrains", () -> new ITrainsItem(new Item.Properties().stacksTo(1)));

    // ---- Z9 BlockEntities ----

    public static final RegistryObject<BlockEntityType<FreePlaceBlockEntity>> FREE_PLACE_BE =
            BLOCK_ENTITIES.register("free_place", () -> BlockEntityType.Builder.of(
                    FreePlaceBlockEntity::new, FREE_PLACE.get()).build(null));

    public static final RegistryObject<BlockEntityType<FreePaintPanelBlockEntity>> FREE_PAINT_PANEL_BE =
            BLOCK_ENTITIES.register("free_paint_panel", () -> BlockEntityType.Builder.of(
                    FreePaintPanelBlockEntity::new, FREE_PAINT_PANEL.get()).build(null));

    public static final RegistryObject<BlockEntityType<FreePaintRoofBlockEntity>> FREE_PAINT_ROOF_BE =
            BLOCK_ENTITIES.register("free_paint_roof", () -> BlockEntityType.Builder.of(
                    FreePaintRoofBlockEntity::new, FREE_PAINT_ROOF.get()).build(null));

    public static final RegistryObject<BlockEntityType<ModelWorkbenchBlockEntity>> MODEL_WORKBENCH_BE =
            BLOCK_ENTITIES.register("model_workbench", () -> BlockEntityType.Builder.of(
                    ModelWorkbenchBlockEntity::new, MODEL_WORKBENCH.get()).build(null));

    public static final RegistryObject<BlockEntityType<ModelWorkbenchColliderBlockEntity>> MODEL_WORKBENCH_COLLIDER_BE =
            BLOCK_ENTITIES.register("model_workbench_collider", () -> BlockEntityType.Builder.of(
                    ModelWorkbenchColliderBlockEntity::new, MODEL_WORKBENCH_COLLIDER.get()).build(null));

    private ForgeCustomRegistries() {}

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        StickerAttachments.register(modBus);
        StickerServerStore.registerEvents();

        // Ensure FreePaint panel & roof have coplanar extension definitions and inherit livery on extend!
        if (HexieCore.partCatalog().raw("hexie:free_paint_panel") == PartCatalog.PartDefinition.NONE) {
            HexieCore.partCatalog().register("hexie:free_paint_panel",
                    new PartCatalog.PartDefinition(PartCatalog.Extension.SIDE, false, false));
        }
        if (HexieCore.partCatalog().raw("hexie:free_paint_roof") == PartCatalog.PartDefinition.NONE) {
            HexieCore.partCatalog().register("hexie:free_paint_roof",
                    new PartCatalog.PartDefinition(PartCatalog.Extension.ROOF, false, false));
        }
        PanelExtensionBridge.registerPostPlaceHook((level, sourcePos, placedPos, heldStack) -> {
            if (level.getBlockEntity(sourcePos) instanceof FreePaintPanelBlockEntity src
                    && level.getBlockEntity(placedPos) instanceof FreePaintPanelBlockEntity dst) {
                dst.setConfig(src.config());
            } else if (level.getBlockEntity(sourcePos) instanceof FreePaintRoofBlockEntity src
                    && level.getBlockEntity(placedPos) instanceof FreePaintRoofBlockEntity dst) {
                dst.setConfig(src.config());
            }
        });
    }
}
