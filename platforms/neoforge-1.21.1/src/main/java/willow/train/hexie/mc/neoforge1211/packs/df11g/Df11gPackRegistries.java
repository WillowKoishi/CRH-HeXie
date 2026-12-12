package willow.train.hexie.mc.neoforge1211.packs.df11g;

import static willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper.*;

import java.util.function.Function;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.registries.DeferredBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.FacingAndHingeBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.LocomotiveBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackBlockProperties;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;

/**
 * Pack 5: {@code df11g} (21 locomotive carbody blocks + 2 bogey aliases — Dongfeng 11G diesel locomotive).
 *
 * <p>1:1 aligned to original {@code BlockInit} and {@code LocomotiveFrontBlockRegistration}:
 * {@code df11g_front2} uses {@code staticFrontProps()} ({@code GOLD_BLOCK + MapColor.COLOR_BLUE + noOcclusion()});
 * all remaining 20 blocks retain tool-required {@code metalProps()}; both bogey holders alias
 * {@link NeoForgeRunningRegistries} to avoid duplicate block/item registration.
 */
public final class Df11gPackRegistries {
    public static final DeferredBlock<StandaloneBogeyBlock> DF11G_BOGEY =
            NeoForgeRunningRegistries.DF11G_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> DF11G_BACKWARD_BOGEY =
            NeoForgeRunningRegistries.DF11G_BACKWARD_BOGEY;

    public static final DeferredBlock<FacingAndHingeBlocks.StaticFrontBlock> DF11G_FRONT2 =
            regStaticFront("df11g_front2", FacingAndHingeBlocks.StaticFrontBlock::new);

    public static final DeferredBlock<FacingAndHingeBlocks.DisplayFacingHingeBlock> DF11G_COWCATCHER =
            regPart("df11g_cowcatcher",
                    () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(
                            metalProps(), s -> PackCollisionShapes.DF11G_COWCATCHER, null, false));

    static {
        Function<BlockState, VoxelShape> roof =
                s -> PackCollisionShapes.jsonShape("df11g_roof", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> wideRoof =
                s -> PackCollisionShapes.jsonShape("df11g_wide_roof", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> mirroredRoof =
                s -> PackCollisionShapes.jsonShape("df11g_mirrored_roof", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> mirroredTall =
                s -> PackCollisionShapes.jsonShape("df11g_mirrored_tall_panel", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> widePanel =
                s -> PackCollisionShapes.jsonShape("df11g_wide_panel", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> edgePanel1 =
                s -> PackCollisionShapes.jsonShape("edge_panel_1", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> panel2px =
                s -> PackCollisionShapes.get(PackCollisionShapes.PANEL_2PX, s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> endFaceOutline =
                s -> PackCollisionShapes.get(PackCollisionShapes.DF11G_ENDFACE_OUTLINE, s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> endFaceCollision =
                s -> PackCollisionShapes.get(PackCollisionShapes.DF11G_ENDFACE_COLLISION, s.getValue(PackBlockProperties.FACING));

        // End face extends OrdinaryTrainPanelBlock with supportsPassengerDisplay() == false.
        regPart("df11g_end_face",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(
                        metalProps(), endFaceOutline, endFaceCollision, false));

        // DF11GCarportBlock: width == 1 -> df11g_roof, width == 3 -> df11g_wide_roof.
        for (String id : new String[]{
                "df11g_carport_general", "df11g_carport_louver", "df11g_carport_louver_2", "df11g_carport_louver_3"
        }) {
            regPart(id, () -> new FacingAndHingeBlocks.FacingBlock(metalProps(), roof));
        }
        regPart("df11g_carport_hexie",
                () -> new FacingAndHingeBlocks.FacingBlock(metalProps(), wideRoof));

        // DF11GPanel3Wide(..., 3): df11g_wide_panel with PassengerDisplayPanel.
        regPart("df11g_panel_hexie",
                () -> new FacingAndHingeBlocks.DisplayFacingBlock(metalProps(), widePanel));
        regPart("df11g_panel_cr",
                () -> new FacingAndHingeBlocks.DisplayFacingBlock(metalProps(), widePanel));

        // PanelBlock2 (ThinPanelBlock thickness 2 -> PANEL_2PX).
        for (String id : new String[]{
                "df11g_panel_general", "df11g_panel_mid_general", "df11g_panel_mid_shades",
                "df11g_panel_mid_window", "df11g_panel_shades"
        }) {
            regPart(id, () -> new FacingAndHingeBlocks.FacingBlock(metalProps(), panel2px));
        }

        // DF11GMirrorCarportBlock: width == 1 -> df11g_mirrored_roof, width == 2 -> df11g_mirrored_tall_panel.
        regPart("df11g_carport_1",
                () -> new FacingAndHingeBlocks.FacingHingeBlock(metalProps(), mirroredRoof));
        regPart("df11g_carport_2",
                () -> new FacingAndHingeBlocks.FacingHingeBlock(metalProps(), mirroredRoof));
        regPart("df11g_panel_mid_front_2",
                () -> new FacingAndHingeBlocks.FacingHingeBlock(metalProps(), mirroredTall));

        // PanelBlock25Side (display-capable, edge_panel_1).
        regPart("df11g_panel_mid_front",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), edgePanel1));

        // Doors: cab door (TrainDoorBlock) & equipment room door (HXD3DCabDoorBlock).
        regTrainDoor("df11g_cab_door");
        reg("df11g_equip_room_door", () -> new LocomotiveBlocks.Hxd3dCabDoorBlock(metalProps()));
    }

    private Df11gPackRegistries() {}

    public static void init() {}
}
