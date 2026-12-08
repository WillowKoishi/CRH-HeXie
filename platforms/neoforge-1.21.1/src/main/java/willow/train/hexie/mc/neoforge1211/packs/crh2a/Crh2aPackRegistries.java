package willow.train.hexie.mc.neoforge1211.packs.crh2a;

import static willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper.*;

import net.neoforged.neoforge.registries.DeferredBlock;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.mc.neoforge1211.carbody.HexieSeatBlock;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.HeadFloor45Block;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackDrivingConsoleBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackEndFaceBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Part16Blocks;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlock;
import willow.train.hexie.mc.neoforge1211.signage.NeoForgeSignageRegistries;
import willow.train.hexie.packs.crh2a.Crh2aPack;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;

/**
 * Pack 4: {@code crh2a} (16 player-breakable + 1 internal P0-4 no-tool metal blocks, 2 no-tool cab seats,
 * and 1 no-tool automatic tightlock coupler — CRH2A Harmony EMU, plus aliases to DT206/SKTB200 bogeys
 * owned by {@link NeoForgeRunningRegistries}).
 */
public final class Crh2aPackRegistries {
    public static final DeferredBlock<HeadFloor45Block> CRH2A_HEAD_FLOOR =
            regBlockOnly("crh2a_head_floor", () -> new HeadFloor45Block(metalPropsNoTool().noLootTable()));
    public static final DeferredBlock<Crh2aHeadBlocks.Crh2aHeadBlock> CRH2A_HEAD =
            regPart("crh2a_head", () -> new Crh2aHeadBlocks.Crh2aHeadBlock(metalPropsNoTool()));
    public static final DeferredBlock<HexieSeatBlock> CRH2A_DRIVER_SEAT =
            regPart("crh2a_driver_seat",
                    () -> new HexieSeatBlock(driverSeatProps(), HexieSeatBlock.SeatKind.CRH2A_DRIVER));
    public static final DeferredBlock<HexieSeatBlock> CRH2A_CAB_SEAT =
            regPart("crh2a_cab_seat",
                    () -> new HexieSeatBlock(driverSeatProps(), HexieSeatBlock.SeatKind.CRH2A_CAB));
    public static final DeferredBlock<PackDrivingConsoleBlock> CRH2A_DRIVING_CONSOLE =
            regPart("crh2a_driving_console",
                    () -> new PackDrivingConsoleBlock(metalPropsNoTool(), ConsoleKind.CRH2A_STANDARD));
    public static final DeferredBlock<PackDrivingConsoleBlock> CRH2A_NONSTANDARD_DRIVING_CONSOLE =
            regConsole("crh2a_nonstandard_driving_console",
                    () -> new PackDrivingConsoleBlock(metalPropsNoTool(), ConsoleKind.CRH2A_NONSTANDARD),
                    () -> CRH2A_CAB_SEAT.get());
    public static final DeferredBlock<Crh1AndCrh2DoorBlocks.Crh2DoorBlock> CRH2A_CAB_DOOR =
            regPartDoor("crh2a_cab_door", () -> new Crh1AndCrh2DoorBlocks.Crh2DoorBlock(
                    metalPropsNoTool().dynamicShape(), Crh1AndCrh2DoorBlocks.Crh2DoorBlock.Type.CAB));
    public static final DeferredBlock<Crh1AndCrh2DoorBlocks.Crh2DoorBlock> CRH2A_PASSENGER_DOOR =
            regPartDoor("crh2a_passenger_door", () -> new Crh1AndCrh2DoorBlocks.Crh2DoorBlock(
                    metalPropsNoTool().dynamicShape(), Crh1AndCrh2DoorBlocks.Crh2DoorBlock.Type.PASSENGER));
    public static final DeferredBlock<Crh1AndCrh2DoorBlocks.Crh2DoorBlock> CRH2A_PASSENGER_DOOR_WIDE =
            regPartDoor("crh2a_passenger_door_wide", () -> new Crh1AndCrh2DoorBlocks.Crh2DoorBlock(
                    metalPropsNoTool().dynamicShape(), Crh1AndCrh2DoorBlocks.Crh2DoorBlock.Type.WIDE_PASSENGER));
    public static final DeferredBlock<Part16Blocks.Crh2aAntennaCarportBlock> CRH2A_CARPORT_MID_ANTENNA =
            regPart("crh2a_carport_mid_antenna",
                    () -> new Part16Blocks.Crh2aAntennaCarportBlock(metalPropsNoTool()));
    public static final DeferredBlock<PackEndFaceBlocks.Crh2aEndFaceBlock> CRH2A_ENDFACE =
            regPart("crh2a_endface", () -> new PackEndFaceBlocks.Crh2aEndFaceBlock(metalPropsNoTool()));
    public static final DeferredBlock<UniversalCouplerBlock> CRH2A_AUTO_COUPLER =
            regBlockItem("crh2a_auto_coupler", () -> new UniversalCouplerBlock(
                    metalPropsNoTool(),
                    CouplerAdapterRules.AUTO_MODEL,
                    true,
                    false,
                    Crh2aPack.AUTO_COUPLER_POLICY.allowsAdapters(),
                    true,
                    "/data/hexie/crh2a_auto_coupler_geometry.json"));

    public static final DeferredBlock<Part16Blocks.Crh2aFloorBlock> CRH2A_FLOOR =
            regPart("crh2a_floor", () -> new Part16Blocks.Crh2aFloorBlock(metalPropsNoTool()));
    public static final DeferredBlock<Part16Blocks.Part16Block> CRH2A_CARPORT_SIDE =
            regPart("crh2a_carport_side", () -> new Part16Blocks.Part16Block(metalPropsNoTool(), "crh2a_carport_side"));
    public static final DeferredBlock<Part16Blocks.Part16Block> CRH2A_SKIRT_FORBOGEY =
            regPart("crh2a_skirt_forbogey",
                    () -> new Part16Blocks.Part16Block(metalPropsNoTool(), "crh2a_skirt_forbogey"));
    public static final DeferredBlock<Part16Blocks.Part16Block> CRH2A_SKIRT_NORMAL =
            regPart("crh2a_skirt_normal", () -> new Part16Blocks.Part16Block(metalPropsNoTool(), "crh2a_skirt_normal"));

    public static final DeferredBlock<Part16Blocks.Crh2PanelBlock> CRH2A_PANEL_NOWINDOW =
            regPart("crh2a_panel_nowindow",
                    () -> new Part16Blocks.Crh2PanelBlock(metalPropsNoTool(), "crh2a_panel_nowindow"));
    public static final DeferredBlock<Part16Blocks.Crh2PanelBlock> CRH2A_PANEL_NOWINDOW_THICK =
            regPart("crh2a_panel_nowindow_thick",
                    () -> new Part16Blocks.Crh2PanelBlock(metalPropsNoTool(), "crh2a_panel_nowindow_thick"));
    public static final DeferredBlock<Part16Blocks.Crh2PanelBlock> CRH2A_PANEL_SMALL_WINDOW =
            regPart("crh2a_panel_small_window",
                    () -> new Part16Blocks.Crh2PanelBlock(metalPropsNoTool(), "crh2a_panel_small_window"));
    public static final DeferredBlock<Part16Blocks.Crh2PanelBlock> CRH2A_PANEL_WIDE_WINDOW =
            regPart("crh2a_panel_wide_window",
                    () -> new Part16Blocks.Crh2PanelBlock(metalPropsNoTool(), "crh2a_panel_wide_window"));

    public static final DeferredBlock<StandaloneBogeyBlock> DT206_BOGEY =
            NeoForgeRunningRegistries.DT206_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> SKTB200_BOGEY =
            NeoForgeRunningRegistries.SKTB200_BOGEY;

    static {
        NeoForgeRunningRegistries.addCouplerBlock(CRH2A_ENDFACE);
        NeoForgeRunningRegistries.addCouplerBlock(CRH2A_AUTO_COUPLER);
        NeoForgeSignageRegistries.addMarkingPartBlock(CRH2A_PANEL_NOWINDOW);
        NeoForgeSignageRegistries.addMarkingPartBlock(CRH2A_PANEL_NOWINDOW_THICK);
        NeoForgeSignageRegistries.addMarkingPartBlock(CRH2A_PANEL_SMALL_WINDOW);
        NeoForgeSignageRegistries.addMarkingPartBlock(CRH2A_PANEL_WIDE_WINDOW);
    }

    private Crh2aPackRegistries() {}

    public static void init() {}
}
