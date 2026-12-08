package willow.train.hexie.mc.neoforge1211.packs.crh1a;

import static willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper.*;

import net.neoforged.neoforge.registries.DeferredBlock;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh1aAndSs7dHeadBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.HeadFloor6Block;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackDrivingConsoleBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackEndFaceBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Part16Blocks;
import willow.train.hexie.mc.neoforge1211.packs.crh2a.Crh2aPackRegistries;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.signage.NeoForgeSignageRegistries;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;

/**
 * Pack 3: {@code crh1a} (11 player-breakable + 2 internal P0-4 no-tool blocks — CRH1A Harmony EMU,
 * plus aliases to CRH1A bogeys owned by {@link NeoForgeRunningRegistries}).
 */
public final class Crh1aPackRegistries {
    public static final DeferredBlock<HeadFloor6Block> CRH1A_HEAD_FLOOR =
            regBlockOnly("crh1a_head_floor", () -> new HeadFloor6Block(metalPropsNoTool().noLootTable()));
    public static final DeferredBlock<Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock> CRH1A_HEAD =
            regPart("crh1a_head", () -> new Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock(metalPropsNoTool()));
    public static final DeferredBlock<PackDrivingConsoleBlock> CRH1A_DRIVING_CONSOLE =
            regConsole("crh1a_driving_console",
                    () -> new PackDrivingConsoleBlock(metalPropsNoTool(), ConsoleKind.CRH1A),
                    () -> Crh2aPackRegistries.CRH2A_DRIVER_SEAT.get());
    public static final DeferredBlock<PackEndFaceBlocks.Crh1aEndFaceBlock> CRH1A_ENDFACE =
            regPart("crh1a_endface", () -> new PackEndFaceBlocks.Crh1aEndFaceBlock(metalPropsNoTool()));
    public static final DeferredBlock<Part16Blocks.Crh1FloorBlock> CRH1A_FLOOR =
            regPart("crh1a_floor", () -> new Part16Blocks.Crh1FloorBlock(metalPropsNoTool()));
    public static final DeferredBlock<Crh1AndCrh2DoorBlocks.Crh1DoorMemberBlock> CRH1A_PSG_DOOR_MEMBER =
            regBlockOnly("crh1a_psg_door_member",
                    () -> new Crh1AndCrh2DoorBlocks.Crh1DoorMemberBlock(metalPropsNoTool().noLootTable()));
    public static final DeferredBlock<Crh1AndCrh2DoorBlocks.Crh1DoorBlock> CRH1A_PSG_DOOR =
            regPartDoor("crh1a_psg_door",
                    () -> new Crh1AndCrh2DoorBlocks.Crh1DoorBlock(metalPropsNoTool().dynamicShape()));

    public static final DeferredBlock<Part16Blocks.Part16Block> CRH1A_CARPORT_MID =
            regPart("crh1a_carport_mid", () -> new Part16Blocks.Part16Block(metalPropsNoTool(), "crh1a_carport_mid"));
    public static final DeferredBlock<Part16Blocks.Part16Block> CRH1A_CARPORT_SIDE =
            regPart("crh1a_carport_side", () -> new Part16Blocks.Part16Block(metalPropsNoTool(), "crh1a_carport_side"));
    public static final DeferredBlock<Part16Blocks.Part16Block> CRH1A_SKIRT =
            regPart("crh1a_skirt", () -> new Part16Blocks.Part16Block(metalPropsNoTool(), "crh1a_skirt"));

    public static final DeferredBlock<Part16Blocks.Crh1PlainPanelBlock> CRH1A_PANEL_NOWINDOW =
            regPart("crh1a_panel_nowindow",
                    () -> new Part16Blocks.Crh1PlainPanelBlock(metalPropsNoTool(), "crh1a_panel_nowindow"));
    public static final DeferredBlock<Part16Blocks.Crh1PlainPanelBlock> CRH1A_PANEL_SMALL_WINDOW =
            regPart("crh1a_panel_small_window",
                    () -> new Part16Blocks.Crh1PlainPanelBlock(metalPropsNoTool(), "crh1a_panel_small_window"));
    public static final DeferredBlock<Part16Blocks.Crh1PanelBlock> CRH1A_PANEL_WIDE_WINDOW =
            regPart("crh1a_panel_wide_window",
                    () -> new Part16Blocks.Crh1PanelBlock(metalPropsNoTool()));

    public static final DeferredBlock<StandaloneBogeyBlock> CRH1A_MOTOR_BOGEY =
            NeoForgeRunningRegistries.CRH1A_MOTOR_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> CRH1A_TRAILER_BOGEY =
            NeoForgeRunningRegistries.CRH1A_TRAILER_BOGEY;

    static {
        NeoForgeRunningRegistries.addCouplerBlock(CRH1A_ENDFACE);
        NeoForgeSignageRegistries.addMarkingPartBlock(CRH1A_PANEL_NOWINDOW);
        NeoForgeSignageRegistries.addMarkingPartBlock(CRH1A_PANEL_SMALL_WINDOW);
        NeoForgeSignageRegistries.addMarkingPartBlock(CRH1A_PANEL_WIDE_WINDOW);
    }

    private Crh1aPackRegistries() {}

    public static void init() {}
}
