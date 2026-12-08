package willow.train.hexie.packs.qj;

import java.util.List;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.packs.RollingStockPack;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Built-in Z11 {@code qj} pack (Qianjin 2-10-2 steam locomotive), binding the boiler carcass
 * and the QJ Walschaerts steam bogey profile.
 */
public final class QjPack implements RollingStockPack {
    public static final String PACK_ID = "qj";

    private static final List<BlockSpec> BLOCKS = List.of(
            BlockSpec.simple("qj_pot_carcass", BlockKind.EQUIPMENT)
    );

    @Override public String packId() { return PACK_ID; }
    @Override public String displayName() { return "QJ Steam Locomotive Pack"; }
    @Override public List<BlockSpec> blocks() { return BLOCKS; }
    @Override public List<BlockId> primaryBogeys() {
        return List.of(BuiltinBogeyModel.QJ.id(), BuiltinBogeyModel.QJ_BACKWARD.id());
    }

    @Override
    public void registerCoreContent(RegistrationContext ctx) {
        ctx.carbodyVariants().registerCarriageFlow(new CarbodyVariantRegistry.CarriageFlowEntry(
                "qj", "data/hexie/qj", "QJ 2-10-2"));
    }
}
