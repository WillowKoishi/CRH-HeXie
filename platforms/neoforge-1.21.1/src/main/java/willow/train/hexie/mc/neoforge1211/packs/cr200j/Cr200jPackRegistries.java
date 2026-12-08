package willow.train.hexie.mc.neoforge1211.packs.cr200j;

import static willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper.*;

import java.util.function.Function;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.registries.DeferredBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Cr200jFrontBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.FacingAndHingeBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackBlockProperties;
import willow.train.hexie.mc.neoforge1211.packs.blocks.WindowAndLadderBlocks;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.signage.PanelTypes;
import willow.train.hexie.mc.neoforge1211.signage.SlabTypes;
import willow.train.hexie.mc.neoforge1211.signage.UpperPanelTypes;

/**
 * Pack 2: {@code cr200j} (26 blocks — Fuxing CR200J marshalled trainset).
 *
 * <p>1:1 aligned to original {@code BlockInit} (lines 1226-1324) and {@code CustomRenderedDoorBlockInit}:
 * <ul>
 *   <li>CR200J panel shapes map verbatim from original {@code CR200jPanelBlocks} {@code module_type 0 / 1 / 3}
 *       ({@code 0 -> centered_panel}, {@code 1 -> centered_wide_panel}, {@code 3 -> centered_wide_single_panel});</li>
 *   <li>All 26 blocks retain tool-required {@code metalProps()} (P0-4);</li>
 *   <li>{@code ladder_marshalled_cr200j} uses {@link WindowAndLadderBlocks.Train25LadderBlock} and is never climbable;</li>
 *   <li>5 bottom/upper/slab conversion mappings wire into Z8 {@code PanelConversionRegistry}.</li>
 * </ul>
 */
public final class Cr200jPackRegistries {
    public static final DeferredBlock<Cr200jFrontBlocks.Cr200jFrontBlock> CR200J_FRONT =
            reg("cr200j_front", () -> new Cr200jFrontBlocks.Cr200jFrontBlock(metalProps()));

    static {
        Function<BlockState, VoxelShape> carportShape =
                s -> PackCollisionShapes.get(PackCollisionShapes.CARPORT_25BGKZ, s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> lowerHalfSlab =
                s -> PackCollisionShapes.jsonShape("lower_half_slab", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> edgePanel1 =
                s -> PackCollisionShapes.jsonShape("edge_panel_1", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> boundaryPanel2 =
                s -> PackCollisionShapes.jsonShape("boundary_panel_2", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> centeredPanel =
                s -> PackCollisionShapes.jsonShape("centered_panel", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> centeredWidePanel =
                s -> PackCollisionShapes.jsonShape("centered_wide_panel", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> centeredWideSingle =
                s -> PackCollisionShapes.jsonShape("centered_wide_single_panel", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> topPanelSlab = s -> PackCollisionShapes.TOP_PANEL_SLAB;

        // Carports & top slabs (CarPortBlockBGKZ, HXD3DPanelBlocks(..., 2) non-display, TopPanelSlabBlock)
        regPart("carport_cr200j_marshalled",
                () -> new FacingAndHingeBlocks.FacingBlock(metalProps(), carportShape));
        regPart("carport_cr200j_marshalled_center",
                () -> new FacingAndHingeBlocks.DisplayFacingBlock(metalProps(), lowerHalfSlab, null, false));
        regPart("direct_drainage_toilet_marshalled_cr200j",
                () -> new FacingAndHingeBlocks.FacingBlock(metalProps(), topPanelSlab));
        regPart("slab_cr200j_marshalled_top",
                () -> new FacingAndHingeBlocks.FacingBlock(metalProps(), topPanelSlab));

        // TrainGlassPanelBlock: edge_panel_1 + Glass/Skylight overrides + PassengerDisplayPanel, NO HINGE
        regPart("marshalled_window_cr200j_sealed",
                () -> new FacingAndHingeBlocks.GlassFacingBlock(metalProps(), edgePanel1));
        regPart("panel_marshalled_cr200j_skirt",
                () -> new FacingAndHingeBlocks.GlassFacingBlock(metalProps(), edgePanel1));

        // OrdinaryTrainPanelBlock (boundary_panel_2) & OrdinaryTrainUpperPanelBlock (edge_panel_1 + glass)
        regPart("panel_cr200j_marshalled_bottom",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), boundaryPanel2));
        regPart("panel_cr200j_marshalled_top",
                () -> new FacingAndHingeBlocks.GlassFacingHingeBlock(metalProps(), edgePanel1));
        regPart("panel_cr200j_marshalled_top_3",
                () -> new FacingAndHingeBlocks.GlassFacingHingeBlock(metalProps(), edgePanel1));

        // CR200jPanelBlocks verbatim from H:\hexie BlockInit.java (module_type 0 / 1 / 3):
        //   module_type == 0 -> centered_panel
        //   module_type == 1 -> centered_wide_panel
        //   module_type == 3 -> centered_wide_single_panel
        regPart("panel_cr200j_marshalled_middle",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), centeredPanel));
        regPart("panel_cr200j_marshalled_top_2",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), centeredPanel));
        regPart("widepanel_marshalled_cr200j",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), centeredWidePanel));
        regPart("widepanel_marshalled_cr200j_logo_cr",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), centeredWidePanel));
        regPart("widepanel_marshalled_cr200j_fu_xing",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), centeredWideSingle));

        // PanelBlock25Side: logo_cr display-capable; skirt_side has supportsPassengerDisplay() == false
        regPart("panel_cr200j_marshalled_middle_logo_cr",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), edgePanel1));
        regPart("panel_marshalled_cr200j_skirt_side",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), edgePanel1, null, false));

        // OBJRenderableEndFaceBlock (rotateDoor = false / true)
        regObjEndFace("end_face_marshalled_cr200j",
                "carriage/carriage_marshalled_cr200j/end_face/end_face_door_lh",
                "carriage/carriage_marshalled_cr200j/end_face/end_face_door",
                false);
        regObjEndFace("end_face_marshalled_cr200j_2",
                "carriage/carriage_marshalled_cr200j/end_face/end_face_door_lh",
                "carriage/carriage_marshalled_cr200j/end_face/end_face_door",
                true);

        // Boarding ladder (Train25GLadderBlock — never climbable) & windows (single/wide openable + wide sealed)
        regPart("ladder_marshalled_cr200j",
                () -> new WindowAndLadderBlocks.Train25LadderBlock(metalProps()));
        regPart("marshalled_window_cr200j_toilet",
                () -> new WindowAndLadderBlocks.FacingHalfOpenBlock(metalProps(), 0));
        regPart("marshalled_window_cr200j_wide",
                () -> new WindowAndLadderBlocks.FacingHalfOpenBlock(metalProps(), 1));
        regPart("marshalled_window_cr200j_wide_sealed",
                () -> new WindowAndLadderBlocks.FacingHalfBlock(metalProps(), 1));

        // 3 Custom Rendered Animated Doors (CustomRenderedDoorBlockInit:20-51)
        regCustomDoor("marshalled_cr200j_door",
                "carriage/carriage_marshalled_cr200j/door/door_bottom_lh",
                "carriage/carriage_marshalled_cr200j/door/door_top_lh",
                "carriage/carriage_marshalled_cr200j/door/door_bottom",
                "carriage/carriage_marshalled_cr200j/door/door_top",
                false);
        regCustomDoor("marshalled_cr200j_cabin_door",
                "carriage/carriage_marshalled_cr200j/door/door_bottom_lh",
                "carriage/carriage_marshalled_cr200j/door/door_top_lh_2",
                "carriage/carriage_marshalled_cr200j/door/door_bottom",
                "carriage/carriage_marshalled_cr200j/door/door_top_2",
                false);
        regCustomDoor("marshalled_cr200j_door_2",
                "carriage/carriage_marshalled_cr200j/door/door_bottom_lh_2",
                "carriage/carriage_marshalled_cr200j/door/door_top_lh",
                "carriage/carriage_marshalled_cr200j/door/door_bottom_2",
                "carriage/carriage_marshalled_cr200j/door/door_top",
                true);
    }

    private Cr200jPackRegistries() {}

    public static void init() {}

    public static void registerPanelConversions() {
        regBottomConv("panel_cr200j_marshalled_bottom", PanelTypes.M25KB);
        regUpperConv("panel_cr200j_marshalled_top", UpperPanelTypes.CR200J);
        regUpperConv("panel_cr200j_marshalled_top_3", UpperPanelTypes.CR200J_3);
        regSlabConv("slab_cr200j_marshalled_top", SlabTypes.CR200J);
        regSlabConv("direct_drainage_toilet_marshalled_cr200j", SlabTypes.DCR200J);
    }
}
