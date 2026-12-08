package willow.train.hexie.mc.neoforge1211.packs.ss7d;

import static willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper.*;

import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.neoforged.neoforge.registries.DeferredBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh1aAndSs7dHeadBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.FacingAndHingeBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.HeadFloor6Block;
import willow.train.hexie.mc.neoforge1211.packs.blocks.LocomotiveBlocks;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;

/**
 * Pack 9: {@code ss7d} (7 player-breakable + 1 internal P0-4 no-tool blocks — Shaoshan 7D Bo-Bo-Bo
 * electric locomotive, plus alias to {@code ss7d_front_bogey} owned by {@link NeoForgeRunningRegistries}).
 */
public final class Ss7dPackRegistries {
    public static final DeferredBlock<HeadFloor6Block> SS7D_HEAD_FLOOR =
            regBlockOnly("ss7d_head_floor", () -> new HeadFloor6Block(metalPropsNoTool().noLootTable()));
    public static final DeferredBlock<Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock> SS7D_HEAD =
            regPart("ss7d_head", () -> new Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock(metalPropsNoTool()));
    public static final DeferredBlock<FacingAndHingeBlocks.FacingBlock> SS7D_PANEL_BOTTOM =
            regPart("ss7d_panel_bottom", () -> new FacingAndHingeBlocks.FacingBlock(
                    metalPropsNoTool(),
                    s -> PackCollisionShapes.get(
                            PackCollisionShapes.PANEL_THIN, s.getValue(HorizontalDirectionalBlock.FACING))));
    public static final DeferredBlock<FacingAndHingeBlocks.FacingBlock> SS7D_PANEL_TOP =
            regPart("ss7d_panel_top", () -> new FacingAndHingeBlocks.FacingBlock(
                    metalPropsNoTool(),
                    s -> PackCollisionShapes.get(
                            PackCollisionShapes.PANEL_THIN, s.getValue(HorizontalDirectionalBlock.FACING))));
    public static final DeferredBlock<LocomotiveBlocks.Ss7dCenterCarportBlock> SS7D_CARPORT_MID =
            regPart("ss7d_carport_mid", () -> new LocomotiveBlocks.Ss7dCenterCarportBlock(metalPropsNoTool()));
    public static final DeferredBlock<LocomotiveBlocks.Ss7dSideCarportBlock> SS7D_CARPORT_SIDE =
            regPart("ss7d_carport_side", () -> new LocomotiveBlocks.Ss7dSideCarportBlock(metalPropsNoTool()));
    public static final DeferredBlock<LocomotiveBlocks.Ss7dDoorBlock> SS7D_DOOR =
            regPart("ss7d_door", () -> new LocomotiveBlocks.Ss7dDoorBlock(metalPropsNoTool()));
    public static final DeferredBlock<LocomotiveBlocks.Ss7dFloorBlock> SS7D_FLOOR =
            regPart("ss7d_floor", () -> new LocomotiveBlocks.Ss7dFloorBlock(metalPropsNoTool()));

    public static final DeferredBlock<StandaloneBogeyBlock> SS7D_FRONT_BOGEY =
            NeoForgeRunningRegistries.SS7D_FRONT_BOGEY;

    private Ss7dPackRegistries() {}

    public static void init() {}
}
