package willow.train.hexie.mc.neoforge1211.custom;

import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;

/**
 * Decoupled client-side UI hooks for Z9 Custom items/blocks and Z0 iTrains so dedicated servers
 * never reference or load any {@code net.minecraft.client.*} classes.
 */
public final class CustomClientHooks {
    @FunctionalInterface
    public interface StickerEditorOpener {
        void open(BlockPos pos, Direction face, StickerMode preferredMode);
    }

    @FunctionalInterface
    public interface StickerBlockClickHandler {
        boolean handle(BlockPos pos, Direction face, Vec3 hitLocation, StickerMode mode);
    }

    @FunctionalInterface
    public interface BrushActionHandler {
        void execute(Level level, BlockPos pos, boolean isRoof, boolean sample);
    }

    @FunctionalInterface
    public interface CarriagePaintPanelOpener {
        void open(UUID carriageId, Cell cell, PanelConfig initial, boolean isBrushShift);
    }

    @FunctionalInterface
    public interface CarriagePaintRoofOpener {
        void open(UUID carriageId, Cell cell, RoofConfig initial, boolean acOpen, boolean isBrushShift);
    }

    @FunctionalInterface
    public interface OmniBrushActionHandler {
        void execute(Level level, BlockPos pos, boolean sample);
    }

    @FunctionalInterface
    public interface CarriagePaintOmniOpener {
        void open(UUID carriageId, Cell cell, OmniConfig initial, boolean isBrushShift);
    }

    @FunctionalInterface
    public interface FreePlaceBlockHandler {
        boolean place(BlockPos clickedPos, Direction clickedFace, Vec3 hitLocation, InteractionHand hand);
    }

    private static volatile Consumer<BlockPos> openPaintPanelEditor = pos -> {};
    private static volatile Consumer<BlockPos> openPaintRoofEditor = pos -> {};
    private static volatile Consumer<BlockPos> openPaintOmniEditor = pos -> {};
    private static volatile Runnable openPaintBrushStudio = () -> {};
    private static volatile Runnable openPaintRoofStudio = () -> {};
    private static volatile Runnable openPaintOmniStudio = () -> {};
    private static volatile BrushActionHandler brushActionHandler = (l, p, r, s) -> {};
    private static volatile OmniBrushActionHandler omniBrushActionHandler = (l, p, s) -> {};
    private static volatile CarriagePaintPanelOpener carriagePaintPanelOpener = (id, c, cfg, bs) -> {};
    private static volatile CarriagePaintRoofOpener carriagePaintRoofOpener = (id, c, cfg, ac, bs) -> {};
    private static volatile CarriagePaintOmniOpener carriagePaintOmniOpener = (id, c, cfg, bs) -> {};
    private static volatile StickerEditorOpener openStickerEditor = (pos, face, mode) -> {};
    private static volatile StickerBlockClickHandler stickerBlockClickHandler = (pos, face, hit, mode) -> false;
    private static volatile Consumer<StickerMode> openStickerMode = mode -> {};
    private static volatile Consumer<BlockPos> openFreePlaceEditor = pos -> {};
    private static volatile FreePlaceBlockHandler freePlaceBlockHandler = (p, f, h, hand) -> false;
    private static volatile Predicate<InteractionHand> freePlaceAirHandler = hand -> false;
    private static volatile Consumer<BlockPos> openWorkbenchEditor = pos -> {};
    private static volatile BiConsumer<BlockPos, Direction> openWorkbenchPlace = (pos, face) -> {};
    private static volatile Consumer<byte[]> openITrainsSnapshot = payload -> {};
    private static volatile Consumer<byte[]> iTrainsConsistResult = payload -> {};

    private CustomClientHooks() {}

    public static void setPaintHooks(Consumer<BlockPos> panelEditor,
                                     Consumer<BlockPos> roofEditor,
                                     Runnable brushStudio,
                                     BrushActionHandler brushAction) {
        openPaintPanelEditor = panelEditor != null ? panelEditor : pos -> {};
        openPaintRoofEditor = roofEditor != null ? roofEditor : pos -> {};
        openPaintBrushStudio = brushStudio != null ? brushStudio : () -> {};
        brushActionHandler = brushAction != null ? brushAction : (l, p, r, s) -> {};
    }

    public static void setPaintExtraHooks(Runnable roofStudio,
                                          CarriagePaintPanelOpener carriagePanel,
                                          CarriagePaintRoofOpener carriageRoof) {
        openPaintRoofStudio = roofStudio != null ? roofStudio : () -> {};
        carriagePaintPanelOpener = carriagePanel != null ? carriagePanel : (id, c, cfg, bs) -> {};
        carriagePaintRoofOpener = carriageRoof != null ? carriageRoof : (id, c, cfg, ac, bs) -> {};
    }

    public static void setPaintOmniHooks(Consumer<BlockPos> omniEditor,
                                         Runnable omniStudio,
                                         OmniBrushActionHandler omniBrush,
                                         CarriagePaintOmniOpener carriageOmni) {
        openPaintOmniEditor = omniEditor != null ? omniEditor : pos -> {};
        openPaintOmniStudio = omniStudio != null ? omniStudio : () -> {};
        omniBrushActionHandler = omniBrush != null ? omniBrush : (l, p, s) -> {};
        carriagePaintOmniOpener = carriageOmni != null ? carriageOmni : (id, c, cfg, bs) -> {};
    }

    public static void setStickerEditorOpener(StickerEditorOpener opener) {
        openStickerEditor = opener != null ? opener : (pos, face, mode) -> {};
    }

    public static void setStickerBlockClickHandler(StickerBlockClickHandler handler) {
        stickerBlockClickHandler = handler != null ? handler : (pos, face, hit, mode) -> false;
    }

    public static void setStickerModeOpener(Consumer<StickerMode> opener) {
        openStickerMode = opener != null ? opener : mode -> {};
    }

    public static void setFreePlaceEditorOpener(Consumer<BlockPos> opener) {
        openFreePlaceEditor = opener != null ? opener : pos -> {};
    }

    public static void setFreePlaceHandlers(FreePlaceBlockHandler blockHandler,
                                            Predicate<InteractionHand> airHandler) {
        freePlaceBlockHandler = blockHandler != null ? blockHandler : (p, f, h, hand) -> false;
        freePlaceAirHandler = airHandler != null ? airHandler : hand -> false;
    }

    public static void setWorkbenchHooks(Consumer<BlockPos> editor, BiConsumer<BlockPos, Direction> placeOpener) {
        openWorkbenchEditor = editor != null ? editor : pos -> {};
        openWorkbenchPlace = placeOpener != null ? placeOpener : (pos, face) -> {};
    }

    public static void setITrainsOpener(Consumer<byte[]> opener) {
        openITrainsSnapshot = opener != null ? opener : p -> {};
    }

    public static void setITrainsConsistResultHandler(Consumer<byte[]> handler) {
        iTrainsConsistResult = handler != null ? handler : p -> {};
    }

    public static void openFreePaintPanel(BlockPos pos) { openPaintPanelEditor.accept(pos); }
    public static void openFreePaintRoof(BlockPos pos) { openPaintRoofEditor.accept(pos); }
    public static void openFreePaintOmni(BlockPos pos) { openPaintOmniEditor.accept(pos); }
    public static void openFreePaintBrushStudio() { openPaintBrushStudio.run(); }
    public static void openFreePaintRoofStudio() { openPaintRoofStudio.run(); }
    public static void openFreePaintOmniStudio() { openPaintOmniStudio.run(); }
    public static void handleBrushAction(Level level, BlockPos pos, boolean isRoof, boolean sample) {
        brushActionHandler.execute(level, pos, isRoof, sample);
    }
    public static void handleOmniBrushAction(Level level, BlockPos pos, boolean sample) {
        omniBrushActionHandler.execute(level, pos, sample);
    }
    public static void openCarriageFreePaintPanel(UUID carriageId, Cell cell, PanelConfig initial, boolean isBrushShift) {
        carriagePaintPanelOpener.open(carriageId, cell, initial, isBrushShift);
    }
    public static void openCarriageFreePaintRoof(UUID carriageId, Cell cell, RoofConfig initial, boolean acOpen, boolean isBrushShift) {
        carriagePaintRoofOpener.open(carriageId, cell, initial, acOpen, isBrushShift);
    }
    public static void openCarriageFreePaintOmni(UUID carriageId, Cell cell, OmniConfig initial, boolean isBrushShift) {
        carriagePaintOmniOpener.open(carriageId, cell, initial, isBrushShift);
    }
    public static void openStickerEditor(BlockPos pos, Direction face, StickerMode mode) {
        openStickerEditor.open(pos, face, mode);
    }
    public static boolean handleStickerBlockClick(BlockPos pos, Direction face, Vec3 hitLocation, StickerMode mode) {
        return stickerBlockClickHandler.handle(pos, face, hitLocation, mode);
    }
    public static void openStickerMode(StickerMode mode) {
        openStickerMode.accept(mode);
    }
    public static void openFreePlaceEditor(BlockPos pos) { openFreePlaceEditor.accept(pos); }
    public static boolean handleFreePlaceBlock(BlockPos clickedPos, Direction clickedFace, Vec3 hitLocation, InteractionHand hand) {
        return freePlaceBlockHandler.place(clickedPos, clickedFace, hitLocation, hand);
    }
    public static boolean handleFreePlaceAir(InteractionHand hand) {
        return freePlaceAirHandler.test(hand);
    }
    public static void openWorkbenchEditor(BlockPos pos) { openWorkbenchEditor.accept(pos); }
    public static void openWorkbenchPlace(BlockPos pos, Direction face) { openWorkbenchPlace.accept(pos, face); }
    public static void openITrains(byte[] snapshotBytes) { openITrainsSnapshot.accept(snapshotBytes); }
    public static void onITrainsConsistResult(byte[] resultBytes) { iTrainsConsistResult.accept(resultBytes); }
}
