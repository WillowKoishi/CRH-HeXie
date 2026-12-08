package willow.train.hexie.packs;

import java.util.List;
import willow.train.hexie.packs.carriage25.Carriage25Pack;
import willow.train.hexie.packs.cr200j.Cr200jPack;
import willow.train.hexie.packs.crh1a.Crh1aPack;
import willow.train.hexie.packs.crh2a.Crh2aPack;
import willow.train.hexie.packs.df11g.Df11gPack;
import willow.train.hexie.packs.hxd3d.Hxd3dPack;
import willow.train.hexie.packs.qj.QjPack;
import willow.train.hexie.packs.series25.Series25Pack;
import willow.train.hexie.packs.ss7d.Ss7dPack;

/**
 * Deterministic bootstrap registering all 9 built-in HeXie rolling-stock content packs
 * exclusively through `:core` public APIs.
 */
public final class BuiltinPacks {
    public static final List<String> ORDERED_PACK_IDS = List.of(
            Carriage25Pack.PACK_ID,
            Series25Pack.PACK_ID,
            Crh1aPack.PACK_ID,
            Crh2aPack.PACK_ID,
            Cr200jPack.PACK_ID,
            Ss7dPack.PACK_ID,
            Df11gPack.PACK_ID,
            Hxd3dPack.PACK_ID,
            QjPack.PACK_ID
    );

    private BuiltinPacks() {}

    public static void registerAll(RollingStockPack.Registry registry, RollingStockPack.RegistrationContext ctx) {
        List<RollingStockPack> builtins = List.of(
                new Carriage25Pack(),
                new Series25Pack(),
                new Crh1aPack(),
                new Crh2aPack(),
                new Cr200jPack(),
                new Ss7dPack(),
                new Df11gPack(),
                new Hxd3dPack(),
                new QjPack()
        );
        for (RollingStockPack pack : builtins) {
            registry.register(pack, ctx);
        }
    }
}
