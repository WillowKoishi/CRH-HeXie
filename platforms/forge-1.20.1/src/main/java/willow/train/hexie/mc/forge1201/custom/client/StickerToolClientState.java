package willow.train.hexie.mc.forge1201.custom.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.workbench.ExternalModelImporter;
import willow.train.hexie.mc.forge1201.custom.CustomNetworkHandlers;

/**
 * Client-side authoring state for Free Sticker (万象车窗 &amp; 图片贴花) tool screens &amp; Channel E arrow gizmos.
 */
public final class StickerToolClientState {
    public enum GizmoAxis { NONE, UP, DOWN, LEFT, RIGHT }

    private static WindowParams windowParams = WindowParams.DEFAULT;
    private static DecalParams decalParams = DecalParams.DEFAULT;
    private static String localImageName = "";
    private static StickerEntry editingEntry = null;
    private static GizmoAxis hoveredAxis = GizmoAxis.NONE;
    private static GizmoAxis draggingAxis = GizmoAxis.NONE;

    private StickerToolClientState() {}

    public static WindowParams windowParams() { return windowParams; }
    public static void setWindowParams(WindowParams p) { windowParams = p != null ? p : WindowParams.DEFAULT; }

    public static DecalParams decalParams() { return decalParams; }
    public static void setDecalParams(DecalParams d) { decalParams = d != null ? d : DecalParams.DEFAULT; }

    public static boolean hasLocalImage() { return decalParams.hasImage(); }
    public static String localImageName() { return localImageName; }

    public static String loadLocalImage(Path path) {
        try {
            Map.Entry<String, byte[]> norm = ExternalModelImporter.loadImageAsPngBlob(path);
            String hash = norm.getKey();
            byte[] png = norm.getValue();
            CustomClientAssetCache.putLocalBlob(hash, png);
            CustomNetworkHandlers.sendAssetUpload(AssetKind.STICKER_PNG, hash, png);
            decalParams = new DecalParams(hash, decalParams.width(), decalParams.height(),
                    decalParams.rotationDegrees(), decalParams.offsetU(), decalParams.offsetV());
            localImageName = path.getFileName().toString();
            return null;
        } catch (IOException ex) {
            return ex.getMessage();
        }
    }

    public static StickerEntry editingEntry() { return editingEntry; }
    public static void setEditingEntry(StickerEntry entry) { editingEntry = entry; }
    public static GizmoAxis hoveredAxis() { return hoveredAxis; }
    public static void setHoveredAxis(GizmoAxis axis) { hoveredAxis = axis != null ? axis : GizmoAxis.NONE; }
    public static GizmoAxis draggingAxis() { return draggingAxis; }
    public static void setDraggingAxis(GizmoAxis axis) { draggingAxis = axis != null ? axis : GizmoAxis.NONE; }
}
