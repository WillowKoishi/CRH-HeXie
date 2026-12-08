package willow.train.hexie.packs.hxd3d;

import java.util.List;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.packs.RollingStockPack;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Built-in Z11 {@code hxd3d} pack (Hexie 3D passenger electric locomotive),
 * preserving verbatim {@code HXD3DPanelBlocks} module types ({@code 0=panel_red, 1=panel_hexie,
 * 2=carport_general}) and {@code supportsPassengerDisplay = (moduleType != 2)}
 * ({@code BlockInit.java:1422-1434}, {@code HXD3DPanelBlocks.java:15}).
 */
public final class Hxd3dPack implements RollingStockPack {
    public static final String PACK_ID = "hxd3d";
    public static final int MODULE_PANEL_RED = 0;
    public static final int MODULE_PANEL_HEXIE = 1;
    public static final int MODULE_CARPORT_GENERAL = 2;

    /** Verbatim {@code HXD3DPanelBlocks.supportsPassengerDisplay}: {@code moduleType != 2}. */
    public static boolean supportsPassengerDisplay(int moduleType) {
        return moduleType != MODULE_CARPORT_GENERAL;
    }

    /** Evaluates passenger-display eligibility for an HXD3D {@link BlockSpec} via its {@code moduleType}. */
    public static boolean supportsPassengerDisplay(BlockSpec spec) {
        return spec != null && spec.supportsPassengerDisplay() && supportsPassengerDisplay(spec.moduleType());
    }

    private static final List<BlockSpec> BLOCKS = List.of(
            BlockSpec.simple("hxd3d_front", BlockKind.HEAD),
            BlockSpec.door("hxd3d_cab_door", true),
            new BlockSpec(BlockId.hexie("hxd3d_carport_general"), BlockKind.CARPORT,
                    false, supportsPassengerDisplay(MODULE_CARPORT_GENERAL), false, false, false, MODULE_CARPORT_GENERAL),
            BlockSpec.panel("hxd3d_panel_red", MODULE_PANEL_RED, supportsPassengerDisplay(MODULE_PANEL_RED)),
            BlockSpec.panel("hxd3d_panel_hexie", MODULE_PANEL_HEXIE, supportsPassengerDisplay(MODULE_PANEL_HEXIE)),
            BlockSpec.simple("hxd3d_slab", BlockKind.SLAB)
    );

    @Override public String packId() { return PACK_ID; }
    @Override public String displayName() { return "HXD3D Electric Locomotive Pack"; }
    @Override public List<BlockSpec> blocks() { return BLOCKS; }
    @Override public List<BlockId> primaryBogeys() { return List.of(BuiltinBogeyModel.DF11G.id()); }

    @Override
    public void registerCoreContent(RegistrationContext ctx) {
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:hxd3d_panels", List.of("hexie:hxd3d_panel_hexie", "hexie:hxd3d_panel_red")));
        ctx.carbodyVariants().registerCarriageFlow(new CarbodyVariantRegistry.CarriageFlowEntry(
                "hxd3d", "data/hexie/hxd3d", "HXD3D"));
    }
}
