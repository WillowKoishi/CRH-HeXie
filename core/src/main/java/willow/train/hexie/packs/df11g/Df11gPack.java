package willow.train.hexie.packs.df11g;

import java.util.List;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.packs.RollingStockPack;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Built-in Z11 {@code df11g} pack (Dongfeng 11G twin-unit high-speed diesel locomotive).
 */
public final class Df11gPack implements RollingStockPack {
    public static final String PACK_ID = "df11g";

    private static final List<BlockSpec> BLOCKS = List.of(
            BlockSpec.simple("df11g_front2", BlockKind.HEAD),
            BlockSpec.simple("df11g_cowcatcher", BlockKind.SKIRT),
            BlockSpec.simple("df11g_end_face", BlockKind.ENDFACE),
            BlockSpec.door("df11g_cab_door", true),
            BlockSpec.door("df11g_equip_room_door", true),
            BlockSpec.simple("df11g_carport_1", BlockKind.CARPORT),
            BlockSpec.simple("df11g_carport_2", BlockKind.CARPORT),
            BlockSpec.simple("df11g_carport_general", BlockKind.CARPORT),
            BlockSpec.simple("df11g_carport_hexie", BlockKind.CARPORT),
            BlockSpec.simple("df11g_carport_louver", BlockKind.CARPORT),
            BlockSpec.simple("df11g_carport_louver_2", BlockKind.CARPORT),
            BlockSpec.simple("df11g_carport_louver_3", BlockKind.CARPORT),
            BlockSpec.panel("df11g_panel_cr"),
            BlockSpec.panel("df11g_panel_general"),
            BlockSpec.panel("df11g_panel_hexie"),
            BlockSpec.panel("df11g_panel_shades"),
            BlockSpec.panel("df11g_panel_mid_front"),
            BlockSpec.panel("df11g_panel_mid_front_2"),
            BlockSpec.panel("df11g_panel_mid_general"),
            BlockSpec.panel("df11g_panel_mid_shades"),
            BlockSpec.panel("df11g_panel_mid_window")
    );

    @Override public String packId() { return PACK_ID; }
    @Override public String displayName() { return "DF11G Diesel Locomotive Pack"; }
    @Override public List<BlockSpec> blocks() { return BLOCKS; }
    @Override public List<BlockId> primaryBogeys() {
        return List.of(BuiltinBogeyModel.DF11G.id(), BuiltinBogeyModel.DF11G_BACKWARD.id());
    }

    @Override
    public void registerCoreContent(RegistrationContext ctx) {
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:df11g_panels", List.of(
                        "hexie:df11g_panel_general", "hexie:df11g_panel_cr",
                        "hexie:df11g_panel_hexie", "hexie:df11g_panel_shades")));
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:df11g_mid_panels", List.of(
                        "hexie:df11g_panel_mid_general", "hexie:df11g_panel_mid_front",
                        "hexie:df11g_panel_mid_front_2", "hexie:df11g_panel_mid_shades", "hexie:df11g_panel_mid_window")));
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:df11g_carports", List.of(
                        "hexie:df11g_carport_general", "hexie:df11g_carport_1", "hexie:df11g_carport_2",
                        "hexie:df11g_carport_hexie", "hexie:df11g_carport_louver",
                        "hexie:df11g_carport_louver_2", "hexie:df11g_carport_louver_3")));
        ctx.carbodyVariants().registerCarriageFlow(new CarbodyVariantRegistry.CarriageFlowEntry(
                "df11g", "data/hexie/df11g", "DF11G"));
    }
}
