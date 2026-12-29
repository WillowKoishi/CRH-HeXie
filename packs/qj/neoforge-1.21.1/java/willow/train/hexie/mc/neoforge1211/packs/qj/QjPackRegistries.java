package willow.train.hexie.mc.neoforge1211.packs.qj;

import static willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper.*;

import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.FacingAndHingeBlocks;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;

/**
 * Pack 7: {@code qj} (Qianjin 2-10-2 steam locomotive boiler carcass plus forwarding aliases
 * for the QJ running-gear bogeys registered once in {@link NeoForgeRunningRegistries} under
 * {@code hexie:df11g_bogey}).
 */
public final class QjPackRegistries {
    public static final DeferredBlock<FacingAndHingeBlocks.StaticFrontBlock> QJ_POT_CARCASS =
            reg("qj_pot_carcass", () -> new FacingAndHingeBlocks.StaticFrontBlock(
                    deepslateProps().mapColor(MapColor.PLANT)));

    /** Forwarded from {@link NeoForgeRunningRegistries} to prevent duplicate block/item registration. */
    public static final DeferredBlock<StandaloneBogeyBlock> QJ_BOGEY =
            NeoForgeRunningRegistries.QJ_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> QJ_BACKWARD_BOGEY =
            NeoForgeRunningRegistries.QJ_BACKWARD_BOGEY;

    private QjPackRegistries() {}

    public static void init() {}
}
