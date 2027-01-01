package willow.train.hexie.packs.series25;

import willow.train.hexie.packs.WindowProfile;
import willow.train.hexie.packs.WindowProfile.Mirror;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.packs.RollingStockPack;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Built-in Z11 {@code series25} pack: classic Chinese 25-series passenger carriages
 * (25B, 25G, 25K, 25T, BSP25T, 25Z and Marshalled), block-only {@code isolation_door_25bg},
 * and the Janney coupler using {@code hexie:knuckle}.
 */
public final class Series25Pack implements RollingStockPack {
    @Override
    public WindowProfile windowProfile(String blockPath) {
        return switch (blockPath) {
            // Sliding sashes. Heights stop at the underside of the raised lower rail.
            case "original_color_window_25b" -> lift(8, 14.6, 7);
            case "original_color_window_25b_wide" -> lift(0, 14.6, 6.5);
            case "original_color_window_25b_small", "original_color_window_25g_small_2" -> lift(8, 8.2, 6.6);
            case "original_color_window_25_sealed", "original_color_window_25t_sealed_blue" ->
                    WindowProfile.fixed(8, 8, 16, 14.6, 14.6, 1, 2.4, Mirror.NONE);
            case "original_color_window_25g_sealed_small", "original_color_window_25k_sealed_small" ->
                    WindowProfile.fixed(8, 8, 0, 8, 14.6, 1, 2.4, Mirror.NONE);
            case "original_color_window_25t_sealed_small", "original_color_window_25t_sealed_small_blue",
                    "original_color_window_bsp25t_sealed_small_blue" ->
                    WindowProfile.fixed(8, 8, 16, 8, 14.6, 1, 2.4, Mirror.NONE);
            case "original_color_window_25b_wide_sealed", "original_color_window_25g_wide_sealed",
                    "original_color_window_25k_wide_sealed", "original_color_window_25t_wide_sealed",
                    "original_color_window_25t_wide_sealed_blue" ->
                    WindowProfile.fixed(0, 8, 0, 14.6, 14.6, 1, 2.4, Mirror.HINGE);
            case "original_color_window_bsp25t_wide_sealed_blue" ->
                    WindowProfile.fixed(0, 8, 0, 21, 14.6, 1, 2.4, Mirror.HINGE);
            case "original_color_window_25z_level" ->
                    new WindowProfile(0, 8, 0, 14.6, 14.6, 1, 2.6, Mirror.HINGE, true, 0, 0, 6.5);
            case "original_color_window_25", "original_color_window_25t_blue" -> tilt(8, 14.6);
            case "original_color_window_25g_wide", "original_color_window_25k_wide",
                    "original_color_window_25t_wide", "original_color_window_25t_wide_blue",
                    "original_color_window_25z_wide" -> tilt(0, 14.6);
            case "original_color_window_bsp25t_wide_blue" -> tilt(0, 21);
            case "original_color_window_25b_toilet", "original_color_window_25g_toilet",
                    "original_color_window_25k_toilet", "original_color_window_25t_toilet",
                    "original_color_window_25t_toilet_blue", "original_color_window_bsp25t_toilet_blue",
                    "original_color_window_25z_toilet" ->
                    new WindowProfile(8, 8, 16, 8, 14, 1, 2.4, Mirror.NONE, true, 0, -4.5, -6.5);
            case "original_color_window_25g_small", "original_color_window_25k_small",
                    "original_color_window_25t_small", "original_color_window_25t_small_blue",
                    "original_color_window_bsp25t_small_blue", "original_color_window_25z",
                    "original_color_window_25z_small2" -> tilt(8, 8);
            case "panel_25_marshalled_window", "panel_25b_marshalled_window", "panel_25b_original_window",
                    "panel_25g_original_window", "panel_25k_original_window", "panel_25t_original_window" ->
                    WindowProfile.fixed(8, 8, 0, 14, 14, 1, 2, Mirror.NONE);
            case "widepanel_bsp25t_original_mid" -> WindowProfile.fixed(8, 8, 0, 21, 14, 1, 2, Mirror.NONE);
            default -> null;
        };
    }

    private static WindowProfile lift(int x, double width, double gap) {
        return new WindowProfile(x, 8, 16, width, 14.6, 1, 2.4, x == 0 ? Mirror.HALF : Mirror.NONE, true, gap, 0, 0);
    }

    private static WindowProfile tilt(int x, double width) {
        return new WindowProfile(x, 8, 16, width, 14.6, 1, 2.4, x == 0 ? Mirror.HALF : Mirror.NONE, true, 0, 0, -6.5);
    }

    public static final String PACK_ID = "series25";
    public static final BlockId GENERAL_JANNEY_COUPLER_ID = BlockId.hexie("general_janney_coupler");
    /** Block-only 25B/G isolation trapdoor. */
    public static final BlockId ISOLATION_DOOR_25BG_ID = BlockId.hexie("isolation_door_25bg");

    /** Canonical V3 Janney coupler model &amp; flags verbatim to {@code JanneyCouplerBlock}. */
    public static final String JANNEY_COUPLER_MODEL = CouplerAdapterRules.KNUCKLE_MODEL;
    public static final boolean JANNEY_ALLOWS_ADAPTERS = true;
    public static final boolean JANNEY_REQUIRES_READY_STATE = false;
    public static final boolean JANNEY_HAS_STATE_DRIVEN_RELEASE = false;
    public static final boolean JANNEY_DIRECT_ONLY = false;
    public static final double JANNEY_MAX_EXTENSION = 0.5;

    public static boolean allowsAdapters(BlockId id) {
        return GENERAL_JANNEY_COUPLER_ID.equals(id) && JANNEY_ALLOWS_ADAPTERS;
    }

    /** Returns {@code false} for block-only legacy blocks without a {@code BlockItem} ({@code isolation_door_25bg}). */
    public static boolean hasBlockItem(BlockId id) {
        return !ISOLATION_DOOR_25BG_ID.equals(id);
    }

    private static final List<String> PANELS_25B = List.of(
            "panel_25b_original_bottom", "panel_25b_original_mid", "panel_25b_original_top",
            "panel_25b_original_top_b", "panel_25b_original_window",
            "panel_25b_marshalled_symbol", "panel_25b_marshalled_window");
    private static final List<String> PANELS_25G = List.of(
            "panel_25g_original_bottom", "panel_25g_original_mid", "panel_25g_original_top",
            "panel_25g_original_window", "panel_25g_marshalled_symbol");
    private static final List<String> PANELS_25K = List.of(
            "panel_25k_original_bottom", "panel_25k_original_bottom_line", "panel_25k_original_mid",
            "panel_25k_original_symbol", "panel_25k_original_top", "panel_25k_original_window",
            "panel_25k_marshalled_symbol");
    private static final List<String> PANELS_25T = List.of(
            "panel_25t_original_bottom", "panel_25t_original_bottom_b", "panel_25t_original_mid",
            "panel_25t_original_mid_b", "panel_25t_original_top", "panel_25t_original_top_b",
            "panel_25t_original_window", "panel_xl25t_original_top", "widepanel_bsp25t_original_mid");
    private static final List<String> PANELS_25Z = List.of(
            "panel_25z_original_bottom_line", "panel_25z_original_bottom_side", "panel_25z_original_bottom_symbol",
            "panel_25z_original_mid", "panel_25z_original_mid_side", "panel_25z_original_top");
    private static final List<String> PANELS_MARSHALLED = List.of(
            "panel_25_marshalled_bottom", "panel_25_marshalled_bottom_line", "panel_25_marshalled_mid",
            "panel_25_marshalled_top", "panel_25_marshalled_top_b", "panel_25_marshalled_window");

    private static final List<String> SKIRTS_25T = List.of(
            "panel_25t_original_skirt", "panel_25t_original_skirt_side",
            "panel_25t_marshalled_skirt", "panel_25t_marshalled_skirt_side");

    private static final List<String> CARPORTS_25 = List.of(
            "carport_25bgzk", "carport_25bgzk_air_condition_all", "carport_25bgzk_air_condition_side",
            "carport_25bgzkt_centre", "carport_25bgzkt_water_tank",
            "carport_25t", "carport_25t_toilet", "carport_bsp25t_centre", "air_condition_bsp25t",
            "carport_25z", "carport_25z_ac", "carport_25z_ac_side", "carport_centre_25z", "ventiduct_25b");

    private static final List<String> SLABS_25 = List.of(
            "slab_25b_original_top", "slab_25g_original_top", "slab_25k_original_top",
            "slab_25t_original_top", "slab_25z_original_top", "slab_25_marshalled_top",
            "original_25z_floor_carpet", "train_bottom_panel_block");

    private static final List<String> WINDOWS_OPENABLE = List.of(
            "original_color_window_25", "original_color_window_25b", "original_color_window_25b_small",
            "original_color_window_25b_toilet", "original_color_window_25b_wide",
            "original_color_window_25g_small", "original_color_window_25g_small_2",
            "original_color_window_25g_toilet", "original_color_window_25g_wide",
            "original_color_window_25k_small", "original_color_window_25k_toilet", "original_color_window_25k_wide",
            "original_color_window_25t_small", "original_color_window_25t_small_blue",
            "original_color_window_25t_blue", "original_color_window_25t_toilet", "original_color_window_25t_toilet_blue",
            "original_color_window_25t_wide", "original_color_window_25t_wide_blue",
            "original_color_window_bsp25t_small_blue", "original_color_window_bsp25t_toilet_blue",
            "original_color_window_bsp25t_wide_blue",
            "original_color_window_25z", "original_color_window_25z_level", "original_color_window_25z_small2",
            "original_color_window_25z_toilet", "original_color_window_25z_wide");

    private static final List<String> WINDOWS_SEALED = List.of(
            "original_color_window_25_sealed", "original_color_window_25b_wide_sealed",
            "original_color_window_25g_sealed_small", "original_color_window_25g_wide_sealed",
            "original_color_window_25k_sealed_small", "original_color_window_25k_wide_sealed",
            "original_color_window_25t_sealed_blue", "original_color_window_25t_sealed_small",
            "original_color_window_25t_sealed_small_blue", "original_color_window_25t_wide_sealed",
            "original_color_window_25t_wide_sealed_blue",
            "original_color_window_bsp25t_sealed_small_blue", "original_color_window_bsp25t_wide_sealed_blue");

    private static final List<String> DOORS_25 = List.of(
            "original_25b_door", "original_25g_door", "original_25k_door", "original_25k_sliding_door",
            "original_25t_door", "original_25t_sliding_door", "original_25z_door", "marshalled_25_door");

    private static final List<String> ENDFACES_25 = List.of(
            "end_face_25b_original", "end_face_25b_original_upper", "end_face_25b_original_upper_2",
            "end_face_25g_original", "end_face_25g_original_upper", "end_face_25g_original_upper_2",
            "end_face_25k_original", "end_face_25k_original_upper", "end_face_25k_original_upper_2",
            "end_face_25k_original_rubber", "end_face_25k_original_rubber_upper", "end_face_25k_original_rubber_upper_2",
            "end_face_25t_original", "end_face_25t_original_upper", "end_face_25t_original_upper_2",
            "end_face_25t_original_rubber", "end_face_25t_original_rubber_upper", "end_face_25t_original_rubber_upper_2",
            "end_face_25z_original", "end_face_25z_original_upper", "end_face_25z_original_upper_ac");

    private static final List<String> LADDERS_25 = List.of(
            "ladder_25b_original", "ladder_25g_original", "ladder_25k_original_sliding",
            "ladder_25t_original_sliding", "ladder_25z_original");

    private static final List<String> SEATS_25 = List.of(
            "seat_yz", "seat_rz", "yz_seat22");

    private static final List<String> INTERIOR_AND_EQUIP = List.of(
            "direct_drainage_toilet_original_25b", "direct_drainage_toilet_original_25g",
            "direct_drainage_toilet_original_25k", "direct_drainage_toilet_original_25t",
            "direct_drainage_toilet_original_25z",
            "boiling_water_place", "ceilin_shelf", "yz_table", "pantograph");

    private static final List<BlockSpec> BLOCKS = buildBlocks();

    private static List<BlockSpec> buildBlocks() {
        List<BlockSpec> out = new ArrayList<>();
        for (String s : PANELS_25B) out.add(BlockSpec.panel(s));
        for (String s : PANELS_25G) out.add(BlockSpec.panel(s));
        for (String s : PANELS_25K) out.add(BlockSpec.panel(s));
        for (String s : PANELS_25T) out.add(BlockSpec.panel(s));
        for (String s : PANELS_25Z) out.add(BlockSpec.panel(s));
        for (String s : PANELS_MARSHALLED) out.add(BlockSpec.panel(s));
        for (String s : SKIRTS_25T) out.add(BlockSpec.simple(s, BlockKind.SKIRT));
        for (String s : CARPORTS_25) out.add(BlockSpec.simple(s, BlockKind.CARPORT));
        for (String s : SLABS_25) out.add(BlockSpec.simple(s, BlockKind.SLAB));
        for (String s : WINDOWS_OPENABLE) out.add(BlockSpec.window(s, true));
        for (String s : WINDOWS_SEALED) out.add(BlockSpec.window(s, false));
        for (String s : DOORS_25) out.add(BlockSpec.door(s, true));
        out.add(BlockSpec.door("isolation_door_25bg", false));
        for (String s : ENDFACES_25) out.add(BlockSpec.simple(s, BlockKind.ENDFACE));
        for (String s : LADDERS_25) out.add(BlockSpec.simple(s, BlockKind.LADDER));
        for (String s : SEATS_25) out.add(BlockSpec.simple(s, BlockKind.SEAT));
        for (String s : INTERIOR_AND_EQUIP) out.add(BlockSpec.simple(s, BlockKind.EQUIPMENT));
        out.add(BlockSpec.simple("general_janney_coupler", BlockKind.COUPLER));
        return List.copyOf(out);
    }

    @Override public String packId() { return PACK_ID; }
    @Override public String displayName() { return "25-Series Passenger Carriage Pack"; }
    @Override public List<BlockSpec> blocks() { return BLOCKS; }
    @Override public List<BlockId> primaryBogeys() {
        return List.of(
                BuiltinBogeyModel.CW2.id(), BuiltinBogeyModel.PK209P.id(),
                BuiltinBogeyModel.SW160.id(), BuiltinBogeyModel.SW220K.id());
    }

    @Override
    public void registerCoreContent(RegistrationContext ctx) {
        ctx.couplers().registerStandardCoupler(
                GENERAL_JANNEY_COUPLER_ID, JANNEY_COUPLER_MODEL, true,
                0.0, 0.549429375,
                new Point3(0.0, 0.1051, 0.0),
                new Point3(0.0, 0.1051, 0.0),
                JANNEY_MAX_EXTENSION, JANNEY_DIRECT_ONLY);
        registerFamily(ctx, "hexie:25b_panels", PANELS_25B);
        registerFamily(ctx, "hexie:25g_panels", PANELS_25G);
        registerFamily(ctx, "hexie:25k_panels", PANELS_25K);
        registerFamily(ctx, "hexie:25t_panels", PANELS_25T);
        registerFamily(ctx, "hexie:25z_panels", PANELS_25Z);
        registerFamily(ctx, "hexie:25_marshalled_panels", PANELS_MARSHALLED);
        registerFamily(ctx, "hexie:25_doors", DOORS_25);
        registerFamily(ctx, "hexie:25_ladders", LADDERS_25);
        ctx.carbodyVariants().registerCarriageFlow(new CarbodyVariantRegistry.CarriageFlowEntry(
                "series25", "data/hexie/series25", "25B/G/K/T/Z"));
    }

    private static void registerFamily(RegistrationContext ctx, String id, List<String> names) {
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                id, names.stream().map(n -> "hexie:" + n).toList()));
    }
}
