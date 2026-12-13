package willow.train.hexie.mc.neoforge1211.render;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import net.minecraft.client.renderer.block.model.ItemTransform;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.render.InventoryModelFit;
import willow.train.hexie.render.ProceduralMeshSpec;

class InventoryBlockModelsTest {
    @Test
    void compositeUsesAllPassesAndPreservesAuthoredView() {
        var fit = new InventoryModelFit(15, 135, 0);
        var corners = List.of(new Vector3f(-3, 0, 1), new Vector3f(0, 0, 3),
                new Vector3f(1, 2, 2), new Vector3f(1, 1, 1));
        for (int pass = 0; pass < 2; pass++) {
            int[] packed = new int[32];
            for (int i = 0; i < 4; i++) {
                Vector3f v = corners.get(i);
                packed[i * 8] = Float.floatToIntBits(v.x + pass * 5);
                packed[i * 8 + 1] = Float.floatToIntBits(v.y);
                packed[i * 8 + 2] = Float.floatToIntBits(v.z);
            }
            fit.includeQuad(packed);
        }
        var result = fit.finish().orElseThrow();
        assertEquals(new Vec(15, 135, 0), result.degrees());
        Vec t = result.translation();
        var view = new ItemTransform(new Vector3f(15, 135, 0),
                new Vector3f((float) t.x(), (float) t.y(), (float) t.z()), new Vector3f((float) result.scale()));
        Matrix4f m = matrix(view);
        var bounds = new Bounds();
        for (var v : corners) {
            bounds.add(m, v.x, v.y, v.z);
            bounds.add(m, v.x + 5, v.y, v.z);
        }
        bounds.verify();
    }

    @Test
    void missingViewUsesBlockAngleAndEmptyGeometryFallsBack() {
        var fit = new InventoryModelFit(0, 0, 0);
        fit.includeQuad(new int[0]);
        fit.include(Double.NaN, 0, 0);
        fit.include(0, 0, 0);
        assertTrue(fit.finish().isEmpty());
        fit.include(1, 0, 0);
        assertEquals(new Vec(30, 225, 0), fit.finish().orElseThrow().degrees());
    }

    @Test
    void customMeshesFitAfterMinecraftAppliesGuiTransform() {
        verifyMesh(CustomSceneEmitter.buildFreePaintPanelItemMesh("panel", 1, PanelConfig.DEFAULT, true, h -> false),
                24, 212, 0.68f);
        verifyMesh(CustomSceneEmitter.buildFreePaintRoofItemMesh("roof", 2,
                RoofConfig.DEFAULT.withGeometry(20, -8), h -> false), 26, 218, 0.72f);
        verifyMesh(CustomSceneEmitter.buildFreePaintOmniItemMesh("omni", 3,
                OmniConfig.DEFAULT.withGeometry(48, 2, 4, 8, 7, 6), true, h -> false), 30, 225, 0.625f);
        SceneConfig scene = new SceneConfig(List.of(Node.createCube("body").withScale(20, 4, 2),
                Node.createCube("end").withPos(11, 3, -4)), SceneConfig.CURRENT_VERSION);
        verifyMesh(CustomSceneEmitter.buildWorkbenchItemMesh("scene", 4, scene, h -> null, h -> false),
                30, 225, 0.625f);
    }

    private static void verifyMesh(ProceduralMeshSpec mesh, float pitch, float yaw, float scale) {
        assertFalse(mesh.isEmpty());
        var gui = new ItemTransform(new Vector3f(pitch, yaw, 0), new Vector3f(0.2f, -0.1f, 0), new Vector3f(scale));
        Matrix4f m = matrix(gui).mul(InventoryBlockModels.meshCorrection(gui, mesh));
        var bounds = new Bounds();
        for (var tri : mesh.triangles()) {
            bounds.add(m, tri.ax(), tri.ay(), tri.az());
            bounds.add(m, tri.bx(), tri.by(), tri.bz());
            bounds.add(m, tri.cx(), tri.cy(), tri.cz());
        }
        bounds.verify();
    }

    private static Matrix4f matrix(ItemTransform gui) {
        PoseStack pose = new PoseStack();
        gui.apply(false, pose);
        pose.translate(-0.5f, -0.5f, -0.5f);
        return pose.last().pose();
    }

    private static final class Bounds {
        final Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        final Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);

        void add(Matrix4f m, double x, double y, double z) {
            Vector3f p = m.transformPosition(new Vector3f((float) x, (float) y, (float) z));
            min.min(p);
            max.max(p);
        }

        void verify() {
            assertEquals(-min.x, max.x, 1e-5);
            assertEquals(-min.y, max.y, 1e-5);
            assertEquals(15.0 / 16, Math.max(max.x - min.x, max.y - min.y), 1e-5);
        }
    }
}
