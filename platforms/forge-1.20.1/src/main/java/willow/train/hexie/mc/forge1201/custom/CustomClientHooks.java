package willow.train.hexie.mc.forge1201.custom;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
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
    public interface BrushActionHandler {
        void execute(Level level, BlockPos pos, boolean isRoof, boolean sample);
    }

    private static volatile Consumer<BlockPos> openPaintPanelEditor = pos -> {};
    private static volatile Consumer<BlockPos> openPaintRoofEditor = pos -> {};
    private static volatile Runnable openPaintBrushStudio = () -> {};
    private static volatile BrushActionHandler brushActionHandler = (l, p, r, s) -> {};
    private static volatile StickerEditorOpener openStickerEditor = (pos, face, mode) -> {};
    private static volatile Consumer<StickerMode> openStickerMode = mode -> {};
    private static volatile Consumer<BlockPos> openFreePlaceEditor = pos -> {};
    private static volatile Consumer<BlockPos> openWorkbenchEditor = pos -> {};
    private static volatile BiConsumer<BlockPos, Direction> openWorkbenchPlace = (pos, face) -> {};
    private static volatile Consumer<byte[]> openITrainsSnapshot = payload -> {};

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

    public static void setStickerEditorOpener(StickerEditorOpener opener) {
        openStickerEditor = opener != null ? opener : (pos, face, mode) -> {};
    }

    public static void setStickerModeOpener(Consumer<StickerMode> opener) {
        openStickerMode = opener != null ? opener : mode -> {};
    }

    public static void setFreePlaceEditorOpener(Consumer<BlockPos> opener) {
        openFreePlaceEditor = opener != null ? opener : pos -> {};
    }

    public static void setWorkbenchHooks(Consumer<BlockPos> editor, BiConsumer<BlockPos, Direction> placeOpener) {
        openWorkbenchEditor = editor != null ? editor : pos -> {};
        openWorkbenchPlace = placeOpener != null ? placeOpener : (pos, face) -> {};
    }

    public static void setITrainsOpener(Consumer<byte[]> opener) {
        openITrainsSnapshot = opener != null ? opener : p -> {};
    }

    public static void openFreePaintPanel(BlockPos pos) { openPaintPanelEditor.accept(pos); }
    public static void openFreePaintRoof(BlockPos pos) { openPaintRoofEditor.accept(pos); }
    public static void openFreePaintBrushStudio() { openPaintBrushStudio.run(); }
    public static void handleBrushAction(Level level, BlockPos pos, boolean isRoof, boolean sample) {
        brushActionHandler.execute(level, pos, isRoof, sample);
    }
    public static void openStickerEditor(BlockPos pos, Direction face, StickerMode mode) {
        openStickerEditor.open(pos, face, mode);
    }
    public static void openStickerMode(StickerMode mode) {
        openStickerMode.accept(mode);
    }
    public static void openFreePlaceEditor(BlockPos pos) { openFreePlaceEditor.accept(pos); }
    public static void openWorkbenchEditor(BlockPos pos) { openWorkbenchEditor.accept(pos); }
    public static void openWorkbenchPlace(BlockPos pos, Direction face) { openWorkbenchPlace.accept(pos, face); }
    public static void openITrains(byte[] snapshotBytes) { openITrainsSnapshot.accept(snapshotBytes); }
}
