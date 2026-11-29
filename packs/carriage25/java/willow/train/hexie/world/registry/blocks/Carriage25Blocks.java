package willow.train.hexie.world.registry.blocks;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.RegisterEvent;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.world.blocks.carriage.Carriage25GFloorBlock;
import willow.train.hexie.world.blocks.carriage.Carriage25GPanelBlock;
import willow.train.hexie.world.blocks.carriage.Carriage25GCarportBlock;
import willow.train.hexie.world.blocks.carriage.Carriage25AirConditionerBlock;
import willow.train.hexie.world.blocks.carriage.Carriage25GEndFaceBlock;
import willow.train.hexie.world.blocks.carriage.Carriage25GFoldingDoorLadderBlock;
import willow.train.hexie.world.blocks.carriage.Carriage25GFoldingDoorBlock;
import willow.train.hexie.core.freeplace.FreePlaceModel;
import willow.train.hexie.world.blocks.parts.PartDefinitions;

/** The carriage25 pack owns registration as well as its block and item resources. */
@EventBusSubscriber(modid = HexieConstants.MOD_ID)
public final class Carriage25Blocks {
    public static final DeferredHolder<Block, Carriage25GFloorBlock> FLOOR_DC600 = DeferredHolder.create(
            Registries.BLOCK, HexieConstants.asResource("carriage25g_floor_dc600"));
    public static final DeferredHolder<Block, Carriage25GPanelBlock> PANEL_BOTTOM = DeferredHolder.create(
            Registries.BLOCK, HexieConstants.asResource("carriage25g_panel_bottom"));
    public static final DeferredHolder<Block, Carriage25GPanelBlock> PANEL_UPPER = DeferredHolder.create(
            Registries.BLOCK, HexieConstants.asResource("carriage25g_panel_upper"));
    public static final DeferredHolder<Block, Carriage25GCarportBlock> CARPORT_MID = DeferredHolder.create(
            Registries.BLOCK, HexieConstants.asResource("carriage25g_carport_mid"));
    public static final DeferredHolder<Block, Carriage25GCarportBlock> CARPORT_SIDE = DeferredHolder.create(
            Registries.BLOCK, HexieConstants.asResource("carriage25g_carport_side"));
    public static final DeferredHolder<Block, Carriage25AirConditionerBlock> AC_KLD29 = DeferredHolder.create(
            Registries.BLOCK, HexieConstants.asResource("carriage25g_ac_kld29"));
    public static final DeferredHolder<Block, Carriage25AirConditionerBlock> AC_KLD40 = DeferredHolder.create(
            Registries.BLOCK, HexieConstants.asResource("carriage25g_ac_kld40"));
    public static final DeferredHolder<Block, Carriage25GFoldingDoorLadderBlock> FOLDINGDOOR_LADDER = DeferredHolder.create(
            Registries.BLOCK, HexieConstants.asResource("carriage25g_foldingdoor_ladder"));
    public static final DeferredHolder<Block, Carriage25GFoldingDoorBlock> FOLDING_DOOR = DeferredHolder.create(
            Registries.BLOCK, HexieConstants.asResource("carriage25g_folding_door"));
    public static final DeferredHolder<Block, Carriage25GEndFaceBlock> ENDFACE_DC600 = DeferredHolder.create(
            Registries.BLOCK, HexieConstants.asResource("carriage25g_endface_dc600"));

    private Carriage25Blocks() {}

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            for (var ac : java.util.List.of(AC_KLD29, AC_KLD40))
                FreePlaceModel.register(ac.getId().toString(), ac == AC_KLD29 ? "KLD29空调" : "KLD40空调",
                        ac.getId(), false, ac.get().modelBounds());
            PartDefinitions.register(FLOOR_DC600.getId(),
                    new PartDefinitions.Definition(PartDefinitions.Extension.FLOOR, false, false));
            PartDefinitions.register(PANEL_BOTTOM.getId(),
                    new PartDefinitions.Definition(PartDefinitions.Extension.SIDE, false, false));
            PartDefinitions.register(PANEL_UPPER.getId(),
                    new PartDefinitions.Definition(PartDefinitions.Extension.SIDE, false, false));
            for (var roof : java.util.List.of(CARPORT_MID, CARPORT_SIDE))
                PartDefinitions.register(roof.getId(),
                        new PartDefinitions.Definition(PartDefinitions.Extension.ROOF, false, false));
        });
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.BLOCK, helper -> helper.register(FOLDING_DOOR.getId(),
                new Carriage25GFoldingDoorBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                        .strength(2).sound(SoundType.METAL).noOcclusion())));
        event.register(Registries.ITEM, helper -> helper.register(FOLDING_DOOR.getId(),
                HexieBridges.itemFactory().createPartBlockItem(FOLDING_DOOR.get(), new Item.Properties())));
        event.register(Registries.BLOCK, helper -> helper.register(FOLDINGDOOR_LADDER.getId(),
                new Carriage25GFoldingDoorLadderBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                        .strength(2).sound(SoundType.METAL).noOcclusion())));
        event.register(Registries.ITEM, helper -> helper.register(FOLDINGDOOR_LADDER.getId(),
                HexieBridges.itemFactory().createPartBlockItem(FOLDINGDOOR_LADDER.get(), new Item.Properties())));
        event.register(Registries.BLOCK, helper -> helper.register(ENDFACE_DC600.getId(),
                new Carriage25GEndFaceBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                        .strength(2).sound(SoundType.METAL).noOcclusion())));
        event.register(Registries.ITEM, helper -> helper.register(ENDFACE_DC600.getId(),
                new net.minecraft.world.item.BlockItem(ENDFACE_DC600.get(), new Item.Properties())));
        event.register(Registries.BLOCK, helper -> helper.register(FLOOR_DC600.getId(),
                new Carriage25GFloorBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                        .strength(2).sound(SoundType.METAL).noOcclusion())));
        event.register(Registries.ITEM, helper -> helper.register(FLOOR_DC600.getId(),
                HexieBridges.itemFactory().createPartBlockItem(FLOOR_DC600.get(), new Item.Properties())));
        for (var panel : java.util.List.of(PANEL_BOTTOM, PANEL_UPPER)) {
            event.register(Registries.BLOCK, helper -> helper.register(panel.getId(),
                    new Carriage25GPanelBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                            .strength(2).sound(SoundType.METAL).noOcclusion(), panel.getId().getPath())));
            event.register(Registries.ITEM, helper -> helper.register(panel.getId(),
                    HexieBridges.itemFactory().createCRH2PartItem(panel.get(), new Item.Properties())));
        }
        for (var roof : java.util.List.of(CARPORT_MID, CARPORT_SIDE)) {
            event.register(Registries.BLOCK, helper -> helper.register(roof.getId(),
                    new Carriage25GCarportBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                            .strength(2).sound(SoundType.METAL).noOcclusion(), roof.getId().getPath())));
            event.register(Registries.ITEM, helper -> helper.register(roof.getId(),
                    HexieBridges.itemFactory().createPartBlockItem(roof.get(), new Item.Properties())));
        }
        for (var ac : java.util.List.of(AC_KLD29, AC_KLD40)) {
            event.register(Registries.BLOCK, helper -> helper.register(ac.getId(),
                    new Carriage25AirConditionerBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                            .strength(2).sound(SoundType.METAL), ac.getId().getPath())));
            event.register(Registries.ITEM, helper -> helper.register(ac.getId(),
                    HexieBridges.itemFactory().createFreePlaceItem(ac.get(), new Item.Properties())));
        }
    }
}
