package willow.train.hexie.mc.neoforge1211.packs.series25;

import static willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper.*;

import java.util.function.Function;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.registries.DeferredBlock;
import willow.train.hexie.mc.neoforge1211.carbody.Train25EndFaceBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.FacingAndHingeBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackBlockProperties;
import willow.train.hexie.mc.neoforge1211.packs.blocks.WindowAndLadderBlocks;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.signage.PanelTypes;
import willow.train.hexie.mc.neoforge1211.signage.SlabTypes;
import willow.train.hexie.mc.neoforge1211.signage.UpperPanelTypes;

/**
 * Pack 8: {@code series25} (143 carriage blocks + 6 bogey aliases — 25B/25G/25K/25T/25Z/BSP25T coaches).
 *
 * <p>1:1 aligned to original {@code BlockInit} and {@code CustomRenderedDoorBlockInit}:
 * <ul>
 *   <li>All 143 blocks retain tool-required {@code metalProps()} (P0-4);</li>
 *   <li>{@code isolation_door_25bg} registers block-only via {@code regBlockOnly} (no BlockItem, Batch 4 Dir #8);</li>
 *   <li>5 boarding ladders use {@link WindowAndLadderBlocks.Train25LadderBlock} and never declare climbability;</li>
 *   <li>6 bogey holders alias {@link NeoForgeRunningRegistries} to avoid duplicate block/item registration;</li>
 *   <li>41 bottom/upper/slab conversion mappings wire into Z8 {@code PanelConversionRegistry}.</li>
 * </ul>
 */
public final class Series25PackRegistries {
    public static final DeferredBlock<StandaloneBogeyBlock> PK209P_BOGEY =
            NeoForgeRunningRegistries.PK209P_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> PK209P_NO_MOTOR_BOGEY =
            NeoForgeRunningRegistries.PK209P_NO_MOTOR_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> PK209P_BACKWARD_BOGEY =
            NeoForgeRunningRegistries.PK209P_BACKWARD_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> SW160_BOGEY =
            NeoForgeRunningRegistries.SW160_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> SW220K_BOGEY =
            NeoForgeRunningRegistries.SW220K_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> SW220K_BACKWARD_BOGEY =
            NeoForgeRunningRegistries.SW220K_BACKWARD_BOGEY;

    public static final DeferredBlock<WindowAndLadderBlocks.Window25ZLevelBlock> ORIGINAL_COLOR_WINDOW_25Z_LEVEL =
            regPart("original_color_window_25z_level",
                    () -> new WindowAndLadderBlocks.Window25ZLevelBlock(metalProps()));
    public static final DeferredBlock<WindowAndLadderBlocks.MultiType25ZMidBlock> PANEL_25Z_ORIGINAL_MID =
            reg("panel_25z_original_mid",
                    () -> new WindowAndLadderBlocks.MultiType25ZMidBlock(metalProps()));
    public static final DeferredBlock<WindowAndLadderBlocks.TrainIsolationDoorBlock> ISOLATION_DOOR_25BG =
            regBlockOnly("isolation_door_25bg",
                    () -> new WindowAndLadderBlocks.TrainIsolationDoorBlock(metalProps()));

    static {
        Function<BlockState, VoxelShape> carportSide =
                s -> PackCollisionShapes.get(PackCollisionShapes.CARPORT_25BGKZ, s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> lowerHalfSlab =
                s -> PackCollisionShapes.jsonShape("lower_half_slab", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> mirroredRoof =
                s -> PackCollisionShapes.jsonShape("df11g_mirrored_roof", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> edgePanel1 =
                s -> PackCollisionShapes.jsonShape("edge_panel_1", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> boundaryPanel2 =
                s -> PackCollisionShapes.jsonShape("boundary_panel_2", s.getValue(PackBlockProperties.FACING));
        Function<BlockState, VoxelShape> topPanelSlab = s -> PackCollisionShapes.TOP_PANEL_SLAB;
        Function<BlockState, VoxelShape> bsp25tAc = s -> PackCollisionShapes.BSP25T_AC;
        Function<BlockState, VoxelShape> sealedWideWindow = s -> PackCollisionShapes.get(
                s.getValue(PackBlockProperties.HINGE) == DoorHingeSide.RIGHT
                        ? PackCollisionShapes.SEALED_WIDE_WINDOW_RIGHT
                        : PackCollisionShapes.SEALED_WIDE_WINDOW_LEFT,
                s.getValue(PackBlockProperties.FACING));

        // Roofs & AC (14 blocks: BSP25T AC, 6 CarPortBlockBGKZ, 5 HXD3DPanelBlocks(..., 2), 2 DF11GMirrorCarportBlock)
        regPart("air_condition_bsp25t",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), bsp25tAc, null, false));
        for (String id : new String[]{
                "carport_25bgzk", "carport_25bgzk_air_condition_all",
                "carport_25t", "carport_25t_toilet", "carport_25z", "carport_25z_ac"
        }) {
            regPart(id, () -> new FacingAndHingeBlocks.FacingBlock(metalProps(), carportSide));
        }
        for (String id : new String[]{
                "carport_25bgzkt_centre", "carport_25bgzkt_water_tank", "carport_bsp25t_centre", "carport_centre_25z",
                "ventiduct_25b"
        }) {
            // Original HXD3DPanelBlocks(..., 2): lower_half_slab with supportsPassengerDisplay() == false.
            regPart(id, () -> new FacingAndHingeBlocks.DisplayFacingBlock(metalProps(), lowerHalfSlab, null, false));
        }
        regPart("carport_25bgzk_air_condition_side",
                () -> new FacingAndHingeBlocks.FacingHingeBlock(metalProps(), mirroredRoof));
        regPart("carport_25z_ac_side",
                () -> new FacingAndHingeBlocks.FacingHingeBlock(metalProps(), mirroredRoof));

        // TopPanelSlabBlock: upper half-slab y=8..16 (10 blocks; slab_25_marshalled_top lives in NeoForgePacksRegistries)
        for (String id : new String[]{
                "direct_drainage_toilet_original_25b", "direct_drainage_toilet_original_25g",
                "direct_drainage_toilet_original_25k", "direct_drainage_toilet_original_25t",
                "direct_drainage_toilet_original_25z",
                "slab_25b_original_top", "slab_25g_original_top", "slab_25k_original_top",
                "slab_25t_original_top", "slab_25z_original_top"
        }) {
            regPart(id, () -> new FacingAndHingeBlocks.FacingBlock(metalProps(), topPanelSlab));
        }

        // Upper end faces (13 OrdinaryTrainPanelBlock display-capable + 1 non-display AC variant)
        for (String id : new String[]{
                "end_face_25b_original_upper", "end_face_25b_original_upper_2",
                "end_face_25g_original_upper", "end_face_25g_original_upper_2",
                "end_face_25k_original_rubber_upper", "end_face_25k_original_rubber_upper_2",
                "end_face_25k_original_upper", "end_face_25k_original_upper_2",
                "end_face_25t_original_rubber_upper", "end_face_25t_original_rubber_upper_2",
                "end_face_25t_original_upper", "end_face_25t_original_upper_2",
                "end_face_25z_original_upper"
        }) {
            regPart(id, () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), boundaryPanel2));
        }
        regPart("end_face_25z_original_upper_ac",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), boundaryPanel2, null, false));

        // OrdinaryTrainPanelBlock: bottom / mid / line / symbol / widepanel_bsp25t (22 blocks, HINGE preserved)
        for (String id : new String[]{
                "panel_25_marshalled_bottom", "panel_25_marshalled_bottom_line", "panel_25_marshalled_mid",
                "panel_25b_original_bottom", "panel_25b_original_mid", "panel_25b_marshalled_symbol",
                "panel_25g_original_bottom", "panel_25g_original_mid", "panel_25g_marshalled_symbol",
                "panel_25k_original_bottom", "panel_25k_original_bottom_line", "panel_25k_original_mid",
                "panel_25k_original_symbol", "panel_25k_marshalled_symbol",
                "panel_25t_original_bottom", "panel_25t_original_bottom_b", "panel_25t_original_mid",
                "widepanel_bsp25t_original_mid",
                "panel_25z_original_bottom_line", "panel_25z_original_bottom_side",
                "panel_25z_original_bottom_symbol", "panel_25z_original_mid_side"
        }) {
            regPart(id, () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), boundaryPanel2));
        }
        // PanelBlock25Side (display-capable, edge_panel_1)
        regPart("panel_25t_original_mid_b",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), edgePanel1));

        // OrdinaryTrainUpperPanelBlock: edge_panel_1 + Glass/Skylight overrides + PassengerDisplayPanel + HINGE (10 blocks)
        for (String id : new String[]{
                "panel_25_marshalled_top", "panel_25_marshalled_top_b",
                "panel_25b_original_top", "panel_25b_original_top_b",
                "panel_25g_original_top", "panel_25k_original_top",
                "panel_25t_original_top", "panel_25t_original_top_b",
                "panel_25z_original_top", "panel_xl25t_original_top"
        }) {
            regPart(id, () -> new FacingAndHingeBlocks.GlassFacingHingeBlock(metalProps(), edgePanel1));
        }

        // TrainGlassPanelBlock: edge_panel_1 + Glass/Skylight overrides + PassengerDisplayPanel, NO HINGE (8 blocks)
        for (String id : new String[]{
                "panel_25_marshalled_window", "panel_25b_marshalled_window", "panel_25b_original_window",
                "panel_25g_original_window", "panel_25k_original_window", "panel_25t_original_window",
                "panel_25t_marshalled_skirt", "panel_25t_original_skirt"
        }) {
            regPart(id, () -> new FacingAndHingeBlocks.GlassFacingBlock(metalProps(), edgePanel1));
        }

        // 25T skirt corners: PanelBlock25Side(..., false) -> HINGE + edge_panel_1, supportsPassengerDisplay() == false
        regPart("panel_25t_marshalled_skirt_side",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), edgePanel1, null, false));
        regPart("panel_25t_original_skirt_side",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), edgePanel1, null, false));

        // 7 Series-25 Lower End Faces: 25B/25G/rubber = swing (false), 25K/25T/25Z = sliding 18-box (true)
        reg("end_face_25b_original", () -> new Train25EndFaceBlock(metalProps(), false));
        reg("end_face_25g_original", () -> new Train25EndFaceBlock(metalProps(), false));
        reg("end_face_25k_original", () -> new Train25EndFaceBlock(metalProps(), true));
        reg("end_face_25k_original_rubber", () -> new Train25EndFaceBlock(metalProps(), false));
        reg("end_face_25t_original", () -> new Train25EndFaceBlock(metalProps(), true));
        reg("end_face_25t_original_rubber", () -> new Train25EndFaceBlock(metalProps(), false));
        reg("end_face_25z_original", () -> new Train25EndFaceBlock(metalProps(), true));

        // 5 Series-25 boarding ladders (Train25GLadderBlock — never climbable)
        for (String id : new String[]{
                "ladder_25b_original", "ladder_25g_original",
                "ladder_25k_original_sliding", "ladder_25t_original_sliding", "ladder_25z_original"
        }) {
            regPart(id, () -> new WindowAndLadderBlocks.Train25LadderBlock(metalProps()));
        }

        // Sealed single windows: original_color_window_25_sealed is TrainUnOpenableWindowBlock(..., 0);
        // 25G/25K sealed small windows are OrdinaryTrainPanelBlock (boundary_panel_2).
        regPart("original_color_window_25_sealed",
                () -> new WindowAndLadderBlocks.FacingHalfBlock(metalProps(), 0));
        regPart("original_color_window_25g_sealed_small",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), boundaryPanel2));
        regPart("original_color_window_25k_sealed_small",
                () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), boundaryPanel2));

        // Single openable windows (23 blocks: 19 standard + 4 25T/BSP25T *_sealed* that use TrainOpenableWindowBlock(..., 0))
        for (String id : new String[]{
                "original_color_window_25", "original_color_window_25b", "original_color_window_25b_small",
                "original_color_window_25b_toilet", "original_color_window_25g_small",
                "original_color_window_25g_small_2", "original_color_window_25g_toilet",
                "original_color_window_25k_small", "original_color_window_25k_toilet",
                "original_color_window_25t_blue", "original_color_window_25t_small", "original_color_window_25t_small_blue",
                "original_color_window_25t_toilet", "original_color_window_25t_toilet_blue",
                "original_color_window_25t_sealed_blue", "original_color_window_25t_sealed_small",
                "original_color_window_25t_sealed_small_blue", "original_color_window_bsp25t_sealed_small_blue",
                "original_color_window_25z", "original_color_window_25z_small2",
                "original_color_window_25z_toilet", "original_color_window_bsp25t_small_blue",
                "original_color_window_bsp25t_toilet_blue"
        }) {
            regPart(id, () -> new WindowAndLadderBlocks.FacingHalfOpenBlock(metalProps(), 0));
        }

        // Double wide openable windows (7 blocks: TrainOpenableWindowBlock(..., 1))
        for (String id : new String[]{
                "original_color_window_25b_wide", "original_color_window_25g_wide", "original_color_window_25k_wide",
                "original_color_window_25t_wide", "original_color_window_25t_wide_blue",
                "original_color_window_25z_wide", "original_color_window_bsp25t_wide_blue"
        }) {
            regPart(id, () -> new WindowAndLadderBlocks.FacingHalfOpenBlock(metalProps(), 1));
        }

        // 6 TrainSealedWindowBlock: hinge-mirrored 2-wide sealed windows with PassengerDisplayPanel
        for (String id : new String[]{
                "original_color_window_25b_wide_sealed", "original_color_window_25g_wide_sealed",
                "original_color_window_25k_wide_sealed", "original_color_window_25t_wide_sealed",
                "original_color_window_25t_wide_sealed_blue", "original_color_window_bsp25t_wide_sealed_blue"
        }) {
            regPart(id, () -> new FacingAndHingeBlocks.DisplayFacingHingeBlock(metalProps(), sealedWideWindow));
        }

        // 5 Standard Series-25 Doors + 3 Custom Rendered Animated Doors
        regTrainDoor("marshalled_25_door");
        regTrainDoor("original_25b_door");
        regTrainDoor("original_25g_door");
        regTrainDoor("original_25k_door");
        regCustomDoor("original_25k_sliding_door",
                "door/sliding_door_25k_bottom",
                "door/sliding_door_25k_upper",
                "door/sliding_door_25k_bottom_lh",
                "door/sliding_door_25k_upper_lh",
                true);
        regTrainDoor("original_25t_door");
        regCustomDoor("original_25t_sliding_door",
                "door/sliding_door_25t_bottom",
                "door/sliding_door_25t_upper",
                "door/sliding_door_25t_bottom_lh",
                "door/sliding_door_25t_upper_lh",
                true);
        regCustomDoor("original_25z_door",
                "carriage/carriage25z/door/original_25z_door_bottom_hinge",
                "carriage/carriage25z/door/original_25z_door_top_hinge",
                "carriage/carriage25z/door/original_25z_door_bottom",
                "carriage/carriage25z/door/original_25z_door_top",
                false);
    }

    private Series25PackRegistries() {}

    public static void init() {}

    public static void registerPanelConversions() {
        regBottomConv("panel_25b_original_bottom", PanelTypes.P25B);
        regBottomConv("panel_25g_original_bottom", PanelTypes.P25G);
        regBottomConv("panel_25z_original_bottom_side", PanelTypes.P25ZA);
        regBottomConv("panel_25z_original_bottom_line", PanelTypes.P25ZB);
        regBottomConv("panel_25z_original_bottom_symbol", PanelTypes.P25ZC);
        regBottomConv("panel_25k_original_bottom", PanelTypes.P25KA);
        regBottomConv("panel_25k_original_bottom_line", PanelTypes.P25KB);
        regBottomConv("panel_25k_original_symbol", PanelTypes.P25KC);
        regBottomConv("panel_25t_original_bottom", PanelTypes.P25TA);
        regBottomConv("panel_25t_original_bottom_b", PanelTypes.P25TB);
        regBottomConv("panel_25b_marshalled_symbol", PanelTypes.M25B);
        regBottomConv("panel_25g_marshalled_symbol", PanelTypes.M25G);
        regBottomConv("panel_25k_marshalled_symbol", PanelTypes.M25KA);
        regBottomConv("panel_25_marshalled_bottom", PanelTypes.M25Z);
        regBottomConv("panel_25_marshalled_bottom_line", PanelTypes.M25T);
        regBottomConv("panel_25b_original_mid", PanelTypes.P25BM);
        regBottomConv("panel_25g_original_mid", PanelTypes.P25GM);
        regBottomConv("panel_25k_original_mid", PanelTypes.P25KM);
        regBottomConv("panel_25t_original_mid", PanelTypes.P25TM);
        regBottomConv("panel_25_marshalled_mid", PanelTypes.M25M);

        regUpperConv("panel_25b_original_top", UpperPanelTypes.P25BA);
        regUpperConv("panel_25b_original_top_b", UpperPanelTypes.P25BB);
        regUpperConv("panel_25g_original_top", UpperPanelTypes.P25G);
        regUpperConv("panel_25z_original_top", UpperPanelTypes.P25Z);
        regUpperConv("panel_25k_original_top", UpperPanelTypes.P25K);
        regUpperConv("panel_25t_original_top", UpperPanelTypes.P25TA);
        regUpperConv("panel_25t_original_top_b", UpperPanelTypes.P25TB);
        regUpperConv("panel_xl25t_original_top", UpperPanelTypes.P25TC);
        regUpperConv("panel_25_marshalled_top", UpperPanelTypes.M25A);
        regUpperConv("panel_25_marshalled_top_b", UpperPanelTypes.M25B);

        regSlabConv("slab_25_marshalled_top", SlabTypes.S25M);
        regSlabConv("slab_25b_original_top", SlabTypes.S25B);
        regSlabConv("slab_25z_original_top", SlabTypes.S25Z);
        regSlabConv("slab_25g_original_top", SlabTypes.S25G);
        regSlabConv("slab_25t_original_top", SlabTypes.S25T);
        regSlabConv("slab_25k_original_top", SlabTypes.S25K);
        regSlabConv("direct_drainage_toilet_original_25b", SlabTypes.D25B);
        regSlabConv("direct_drainage_toilet_original_25g", SlabTypes.D25G);
        regSlabConv("direct_drainage_toilet_original_25k", SlabTypes.D25K);
        regSlabConv("direct_drainage_toilet_original_25t", SlabTypes.D25T);
        regSlabConv("direct_drainage_toilet_original_25z", SlabTypes.D25Z);
    }
}
