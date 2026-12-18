package willow.train.hexie.mc.neoforge1211.custom.client;

import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintViewport;

/** Common camera controls for the client-side studio adapters. */
abstract class PaintStudioViewport {
    interface FacePick {
        PaintFace face();
        int px();
        int py();
    }

    public abstract PaintViewport controller();

    public void markAllDirty() { controller().markAllDirty(); }
    public boolean isShadingEnabled() { return controller().isShadingEnabled(); }
    public void toggleShading() { controller().toggleShading(); }
    public float yaw() { return controller().yaw(); }
    public float pitch() { return controller().pitch(); }
    public float zoom() { return controller().zoom(); }
    public boolean hasValidTarget() { return controller().hasValidTarget(); }
    public float lastTargetScreenX() { return controller().lastTargetScreenX(); }
    public float lastTargetScreenY() { return controller().lastTargetScreenY(); }
    public float lastTargetScreenScale() { return controller().lastTargetScreenScale(); }
    public float[] projectAxisScreenDir(float ax, float ay, float az) { return controller().projectAxisScreenDir(ax, ay, az); }
    public void orbit(double dx, double dy) { controller().orbit(dx, dy); }
    public void pan(double dx, double dy) { controller().pan(dx, dy); }
    public void zoom(double delta) { controller().zoom(delta); }
    public void snapIsoReset() { controller().snapIsoReset(); }
    public void tickSnap() { controller().tickSnap(); }
}
