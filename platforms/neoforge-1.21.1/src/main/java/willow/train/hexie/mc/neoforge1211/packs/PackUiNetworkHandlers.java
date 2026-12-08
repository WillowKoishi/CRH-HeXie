package willow.train.hexie.mc.neoforge1211.packs;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.signage.Carriage25EndFaceMenu;
import willow.train.hexie.mc.neoforge1211.signage.HeadNumberMenu;
import willow.train.hexie.mc.neoforge1211.signage.SS7DNumberMenu;
import willow.train.hexie.mc.neoforge1211.signage.SignageNetworkHandlers;
import willow.train.hexie.packs.carriage25.Carriage25Pack;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignageToolService;

/**
 * Thin server-side menu-opener shim ({@code D3-16}) for Z11 pack editors (25G DC600V end-face
 * markings, CRH2A head number, SS7D number plate). All C2S updates are strictly container-validated
 * inside {@link SignageNetworkHandlers} (ZERO unauthenticated {@code BlockPos}-only writes).
 */
public final class PackUiNetworkHandlers {
    private PackUiNetworkHandlers() {}

    public static void register() {
        SignageNetworkHandlers.register();
    }

    public static boolean openEndFace25g(ServerPlayer sp, BlockPos pos) {
        BlockEntity be = resolveLoaded(sp, pos);
        if (be == null) return false;
        SignDataModels.EndFace25gMarkings initial = BlockEntityPayloadCodec
                .fromBlockEntity(be, sp.registryAccess())
                .filter(CouplerCellData.class::isInstance).map(CouplerCellData.class::cast)
                .flatMap(CouplerCellData::endFace25g).map(SignageToolService::fromEndFaceCellData)
                .orElse(SignDataModels.EndFace25gMarkings.DEFAULT);
        return Carriage25EndFaceMenu.openStatic(sp, be, initial);
    }

    public static boolean sendOpenEndFace25g(ServerPlayer sp, BlockPos pos, SignDataModels.EndFace25gMarkings m) {
        BlockEntity be = resolveLoaded(sp, pos);
        return be != null && Carriage25EndFaceMenu.openStatic(sp, be, m);
    }

    public static boolean sendOpenEndFace25g(ServerPlayer sp, BlockPos pos, Carriage25Pack.EndFaceMarkings m) {
        SignDataModels.EndFace25gMarkings converted = m == null
                ? SignDataModels.EndFace25gMarkings.DEFAULT
                : SignageToolService.fromEndFaceCellData(m.toPayload());
        return sendOpenEndFace25g(sp, pos, converted);
    }

    public static boolean openCrh2HeadNumber(ServerPlayer sp, BlockPos pos) {
        BlockEntity be = resolveLoaded(sp, pos);
        if (be == null) return false;
        String current = BlockEntityPayloadCodec.fromBlockEntity(be, sp.registryAccess())
                .filter(HeadCellData.Crh2Head.class::isInstance).map(HeadCellData.Crh2Head.class::cast)
                .map(HeadCellData.Crh2Head::number).orElse("");
        return HeadNumberMenu.openStatic(sp, be, current);
    }

    public static boolean sendOpenCrh2HeadNumber(ServerPlayer sp, BlockPos pos, String current) {
        BlockEntity be = resolveLoaded(sp, pos);
        return be != null && HeadNumberMenu.openStatic(sp, be, current);
    }

    public static boolean openSs7dNumber(ServerPlayer sp, BlockPos pos) {
        BlockEntity be = resolveLoaded(sp, pos);
        if (be == null) return false;
        SignDataModels.Ss7dNumberPlate plate = BlockEntityPayloadCodec.fromBlockEntity(be, sp.registryAccess())
                .filter(HeadCellData.Ss7dHead.class::isInstance).map(HeadCellData.Ss7dHead.class::cast)
                .map(SignageToolService::fromHeadCellData).orElse(SignDataModels.Ss7dNumberPlate.DEFAULT);
        return SS7DNumberMenu.openStatic(sp, be, plate);
    }

    public static boolean sendOpenSs7dNumber(ServerPlayer sp, BlockPos pos, SignDataModels.Ss7dNumberPlate plate) {
        BlockEntity be = resolveLoaded(sp, pos);
        return be != null && SS7DNumberMenu.openStatic(sp, be, plate);
    }

    public static boolean sendOpenSs7dNumber(ServerPlayer sp, BlockPos pos, String digits, String bureau,
                                             String depot, boolean depotVis, boolean secondEnd) {
        return sendOpenSs7dNumber(sp, pos,
                new SignDataModels.Ss7dNumberPlate(digits, bureau, depot, depotVis, secondEnd));
    }

    private static BlockEntity resolveLoaded(ServerPlayer sp, BlockPos pos) {
        return (sp != null && pos != null && sp.serverLevel().isLoaded(pos))
                ? sp.serverLevel().getBlockEntity(pos) : null;
    }
}
