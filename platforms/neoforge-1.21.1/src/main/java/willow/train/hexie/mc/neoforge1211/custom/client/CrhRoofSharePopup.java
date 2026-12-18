package willow.train.hexie.mc.neoforge1211.custom.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.function.Supplier;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec.RoofData;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.mc.neoforge1211.custom.client.CrhPanelStorage.SaveOutcome;

public final class CrhRoofSharePopup extends CrhBlockSharePopup<RoofData, CrhPanelStorage.StoredRoofEntry> {
    public CrhRoofSharePopup(int screenW, int screenH,
                             String initialExportName,
                             Supplier<RoofData> currentRoofSupplier,
                             Consumer<RoofData> onImportRoof,
                             Runnable onClose) {
        super(screenW, screenH, initialExportName, currentRoofSupplier, onImportRoof, onClose,
                CrhPanelStorage::scanRoofLibrary, "roof");
    }

    @Override
    RoofData readFile(Path path) throws IOException {
        return CrhPanelStorage.loadRoofFromFile(path).roof();
    }

    @Override
    RoofData readCode(String code) throws IOException {
        return CrhPanelStorage.importRoofShareCode(code).roof();
    }

    @Override
    String writeCode(RoofData data) throws IOException {
        return CrhPanelStorage.exportRoofShareCode(data);
    }

    @Override
    SaveOutcome writeFile(RoofData data) throws IOException {
        return CrhPanelStorage.saveRoofToLibrary(data, fileName(data));
    }

    @Override
    Preview preview(RoofData data) {
        int[] pixels = data.slotPixels().get(RoofPaintSlot.CROWN_SIDE);
        if (pixels == null) pixels = data.slotPixels().get(RoofPaintSlot.WALL_OUTER);
        return new Preview(pixels, 0xFF7B808A, "H" + PaintLimits.formatTenth(data.wallHeight()));
    }

    public boolean mouseScrolled(double mx, double my, double deltaY) {
        return mouseScrolled(deltaY);
    }
}
