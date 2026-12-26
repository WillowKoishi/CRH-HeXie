package willow.train.hexie.mc.neoforge1211.packs.carriage25;

import static willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper.*;

import net.neoforged.neoforge.registries.DeferredBlock;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Carriage25GBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackEndFaceBlocks;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.signage.NeoForgeSignageRegistries;

/**
 * Pack 1: {@code carriage25} — 25G DC600V passenger coach parts and 25B roof vents.
 */
public final class Carriage25PackRegistries {
    public static final DeferredBlock<PackEndFaceBlocks.Carriage25GEndFaceBlock> CARRIAGE25G_ENDFACE_DC600 =
            regBlockItem("carriage25g_endface_dc600",
                    () -> new PackEndFaceBlocks.Carriage25GEndFaceBlock(metalPropsNoTool()));
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GFloorBlock> CARRIAGE25G_FLOOR_DC600 =
            regPart("carriage25g_floor_dc600",
                    () -> new Carriage25GBlocks.Carriage25GFloorBlock(metalPropsNoTool()));
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GPanelBlock> CARRIAGE25G_PANEL_BOTTOM =
            regPart("carriage25g_panel_bottom",
                    () -> new Carriage25GBlocks.Carriage25GPanelBlock(metalPropsNoTool(), "carriage25g_panel_bottom"));
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GPanelBlock> CARRIAGE25G_PANEL_UPPER =
            regPart("carriage25g_panel_upper",
                    () -> new Carriage25GBlocks.Carriage25GPanelBlock(metalPropsNoTool(), "carriage25g_panel_upper"));
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GCarportBlock> CARRIAGE25G_CARPORT_MID =
            regPart("carriage25g_carport_mid",
                    () -> new Carriage25GBlocks.Carriage25GCarportBlock(metalPropsNoTool(), "carriage25g_carport_mid"));
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GCarportBlock> CARRIAGE25G_CARPORT_SIDE =
            regPart("carriage25g_carport_side",
                    () -> new Carriage25GBlocks.Carriage25GCarportBlock(metalPropsNoTool(), "carriage25g_carport_side"));
    public static final DeferredBlock<Carriage25GBlocks.Carriage25AirConditionerBlock> CARRIAGE25G_AC_KLD29 =
            regFreePlace("carriage25g_ac_kld29",
                    () -> new Carriage25GBlocks.Carriage25AirConditionerBlock(
                            metalPropsNoToolSolid(), FreePlaceModel.AC_KLD29),
                    FreePlaceModel.AC_KLD29);
    public static final DeferredBlock<Carriage25GBlocks.Carriage25AirConditionerBlock> CARRIAGE25G_AC_KLD40 =
            regFreePlace("carriage25g_ac_kld40",
                    () -> new Carriage25GBlocks.Carriage25AirConditionerBlock(
                            metalPropsNoToolSolid(), FreePlaceModel.AC_KLD40),
                    FreePlaceModel.AC_KLD40);
    public static final DeferredBlock<FreePlaceBlock> CARRIAGE25B_ROOF_VENT_A = roofVent(FreePlaceModel.ROOF_VENT_A);
    public static final DeferredBlock<FreePlaceBlock> CARRIAGE25B_ROOF_VENT_B = roofVent(FreePlaceModel.ROOF_VENT_B);
    public static final DeferredBlock<FreePlaceBlock> CARRIAGE25B_ROOF_VENT_C = roofVent(FreePlaceModel.ROOF_VENT_C);
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GFoldingDoorLadderBlock> CARRIAGE25G_FOLDINGDOOR_LADDER =
            regPart("carriage25g_foldingdoor_ladder",
                    () -> new Carriage25GBlocks.Carriage25GFoldingDoorLadderBlock(metalPropsNoTool()));
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GFoldingDoorBlock> CARRIAGE25G_FOLDING_DOOR =
            regPart("carriage25g_folding_door",
                    () -> new Carriage25GBlocks.Carriage25GFoldingDoorBlock(metalPropsNoTool()));

    static {
        NeoForgeRunningRegistries.addCouplerBlock(CARRIAGE25G_ENDFACE_DC600);
        NeoForgeSignageRegistries.addMarkingPartBlock(CARRIAGE25G_PANEL_BOTTOM);
        NeoForgeSignageRegistries.addMarkingPartBlock(CARRIAGE25G_PANEL_UPPER);
    }

    private Carriage25PackRegistries() {}

    private static DeferredBlock<FreePlaceBlock> roofVent(FreePlaceModel model) {
        return regFreePlaceAc(model.blockId().path(), model);
    }

    public static void init() {}
}
