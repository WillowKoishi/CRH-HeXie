package willow.train.hexie.packs.cr200j;

import willow.train.hexie.packs.WindowProfile;
import willow.train.hexie.packs.WindowProfile.Mirror;

import java.util.List;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.packs.RollingStockPack;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Built-in Z11 {@code cr200j} pack (Fuxing CR200J power-concentrated EMU).
 */
public final class Cr200jPack implements RollingStockPack {
    @Override
    public WindowProfile windowProfile(String blockPath) {
        return switch (blockPath) {
            case "marshalled_window_cr200j_wide" ->
                    new WindowProfile(0, 8, 16, 21, 14.6, 1, 2.4, Mirror.HALF, true, 0, 0, -6.5);
            case "marshalled_window_cr200j_toilet" ->
                    new WindowProfile(8, 8, 16, 8, 14, 1, 2.4, Mirror.NONE, true, 0, -4.5, -6.5);
            case "marshalled_window_cr200j_sealed" -> WindowProfile.fixed(8, 8, 0, 8, 14, 1, 2.4, Mirror.NONE);
            case "marshalled_window_cr200j_wide_sealed" -> WindowProfile.fixed(0, 8, 16, 21, 14.6, 1, 2.4, Mirror.HALF);
            default -> null;
        };
    }

    public static final String PACK_ID = "cr200j";

    private static final List<BlockSpec> BLOCKS = List.of(
            BlockSpec.simple("cr200j_front", BlockKind.HEAD),
            BlockSpec.panel("panel_cr200j_marshalled_bottom", 0, true),
            BlockSpec.panel("panel_cr200j_marshalled_middle", 1, true),
            BlockSpec.panel("panel_cr200j_marshalled_middle_logo_cr", 1, true),
            BlockSpec.panel("panel_cr200j_marshalled_top", 2, true),
            BlockSpec.panel("panel_cr200j_marshalled_top_2", 2, true),
            BlockSpec.panel("panel_cr200j_marshalled_top_3", 2, true),
            BlockSpec.panel("widepanel_marshalled_cr200j", 1, true),
            BlockSpec.panel("widepanel_marshalled_cr200j_fu_xing", 1, true),
            BlockSpec.panel("widepanel_marshalled_cr200j_logo_cr", 1, true),
            BlockSpec.simple("panel_marshalled_cr200j_skirt", BlockKind.SKIRT),
            BlockSpec.simple("panel_marshalled_cr200j_skirt_side", BlockKind.SKIRT),
            BlockSpec.simple("carport_cr200j_marshalled", BlockKind.CARPORT),
            BlockSpec.simple("carport_cr200j_marshalled_center", BlockKind.CARPORT),
            BlockSpec.door("marshalled_cr200j_door", true),
            BlockSpec.door("marshalled_cr200j_door_2", true),
            BlockSpec.door("marshalled_cr200j_cabin_door", true),
            BlockSpec.window("marshalled_window_cr200j_sealed", false),
            BlockSpec.window("marshalled_window_cr200j_toilet", true),
            BlockSpec.window("marshalled_window_cr200j_wide", true),
            BlockSpec.window("marshalled_window_cr200j_wide_sealed", false),
            BlockSpec.simple("ladder_marshalled_cr200j", BlockKind.LADDER),
            BlockSpec.simple("slab_cr200j_marshalled_top", BlockKind.SLAB),
            BlockSpec.simple("direct_drainage_toilet_marshalled_cr200j", BlockKind.EQUIPMENT),
            BlockSpec.simple("end_face_marshalled_cr200j", BlockKind.ENDFACE),
            BlockSpec.simple("end_face_marshalled_cr200j_2", BlockKind.ENDFACE)
    );

    @Override public String packId() { return PACK_ID; }
    @Override public String displayName() { return "CR200J Fuxing Pack"; }
    @Override public List<BlockSpec> blocks() { return BLOCKS; }
    @Override public List<BlockId> primaryBogeys() {
        return List.of(BuiltinBogeyModel.SW220K.id(), BuiltinBogeyModel.SW160.id());
    }

    @Override
    public void registerCoreContent(RegistrationContext ctx) {
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:cr200j_panels", List.of(
                        "hexie:panel_cr200j_marshalled_bottom",
                        "hexie:panel_cr200j_marshalled_middle",
                        "hexie:panel_cr200j_marshalled_middle_logo_cr",
                        "hexie:panel_cr200j_marshalled_top",
                        "hexie:panel_cr200j_marshalled_top_2",
                        "hexie:panel_cr200j_marshalled_top_3")));
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:cr200j_widepanels", List.of(
                        "hexie:widepanel_marshalled_cr200j",
                        "hexie:widepanel_marshalled_cr200j_fu_xing",
                        "hexie:widepanel_marshalled_cr200j_logo_cr")));
        ctx.carbodyVariants().registerCarriageFlow(new CarbodyVariantRegistry.CarriageFlowEntry(
                "cr200j", "data/hexie/cr200j", "CR200J"));
    }
}
