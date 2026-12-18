package willow.train.hexie.mc.neoforge1211.custom.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.function.Supplier;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec.OmniData;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.mc.neoforge1211.custom.client.CrhPanelStorage.SaveOutcome;

public final class CrhOmniSharePopup extends CrhBlockSharePopup<OmniData, CrhPanelStorage.StoredOmniEntry> {
    public CrhOmniSharePopup(int screenW, int screenH,
                             String initialExportName,
                             Supplier<OmniData> currentOmniSupplier,
                             Consumer<OmniData> onImportOmni,
                             Runnable onClose) {
        super(screenW, screenH, initialExportName, currentOmniSupplier, onImportOmni, onClose,
                CrhPanelStorage::scanOmniLibrary, "omni");
    }

    @Override
    OmniData readFile(Path path) throws IOException {
        return CrhPanelStorage.loadOmniFromFile(path).omni();
    }

    @Override
    OmniData readCode(String code) throws IOException {
        return CrhPanelStorage.importOmniShareCode(code).omni();
    }

    @Override
    String writeCode(OmniData data) throws IOException {
        return CrhPanelStorage.exportOmniShareCode(data);
    }

    @Override
    SaveOutcome writeFile(OmniData data) throws IOException {
        return CrhPanelStorage.saveOmniToLibrary(data, fileName(data));
    }

    @Override
    Preview preview(OmniData data) {
        String dimensions = PaintLimits.formatTenth(data.sizeX()) + "x"
                + PaintLimits.formatTenth(data.sizeY()) + "x" + PaintLimits.formatTenth(data.sizeZ());
        return new Preview(data.facePixels().get(PaintFace.FRONT), 0xFF000000 | data.edgeColorRgb(), dimensions);
    }
}
