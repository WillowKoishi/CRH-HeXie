package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import willow.train.hexie.compat.create.mixin.MixinCarriageModelPart.NormalAccess;

/**
 * Inputs of one completed local draw, owned by the shared mesh. The block renderer
 * still runs, including its time, inventory, visibility and material decisions.
 * Only the vanilla expansion of an identical draw into vertices is reusable.
 */
final class CarriageDraw {
    private final int layer, light, overlay;
    private final PoseStack.Pose transform;
    private final Object geometry;
    private final Object mapping;
    private final int color;
    private final float red, green, blue, alpha;
    int end;
    boolean fullBright, lightSeen;

    private CarriageDraw(int layer, PoseStack.Pose pose, int light, int overlay, Object geometry,
                         Object mapping, int color, float red, float green, float blue, float alpha) {
        this.layer = layer;
        this.transform = pose;
        this.light = light;
        this.overlay = overlay;
        this.geometry = geometry;
        this.mapping = mapping;
        this.color = color;
        this.red = red;
        this.green = green;
        this.blue = blue;
        this.alpha = alpha;
    }

    static CarriageDraw cubes(int layer, PoseStack.Pose pose, int light, int overlay,
                              List<ModelPart.Cube> cubes, int color, TextureAtlasSprite sprite) {
        return new CarriageDraw(layer, pose, light, overlay, cubes.toArray(), sprite, color, 0, 0, 0, 0);
    }

    static CarriageDraw quad(int layer, PoseStack.Pose pose, int light, int overlay, BakedQuad quad,
                             boolean tint, float r, float g, float b, float a) {
        // BakedQuad exposes its mutable vertex array. An identity check would miss an in-place UV change.
        return new CarriageDraw(layer, pose, light, overlay, quad.getVertices().clone(), quad.getDirection(),
                tint ? 1 : 0, r, g, b, a);
    }

    private boolean sameTransform(PoseStack.Pose pose) {
        return transform.pose().equals(pose.pose()) && transform.normal().equals(pose.normal())
                && ((NormalAccess) (Object) transform).hexie$trustedNormals()
                == ((NormalAccess) (Object) pose).hexie$trustedNormals();
    }

    static PoseStack.Pose snapshot(PoseStack.Pose pose, CarriageDraw last) {
        return last != null && last.sameTransform(pose) ? last.transform : pose.copy();
    }

    boolean matches(int layer, PoseStack.Pose pose, int light, int overlay) {
        return this.layer == layer && this.light == light && this.overlay == overlay && sameTransform(pose);
    }

    boolean sameCubes(List<ModelPart.Cube> cubes, int color, TextureAtlasSprite sprite) {
        if (this.color != color || mapping != sprite || !(geometry instanceof Object[] list) || list.length != cubes.size()) return false;
        for (int i = 0; i < list.length; i++) if (list[i] != cubes.get(i)) return false;
        return true;
    }

    boolean sameQuad(BakedQuad quad, boolean tint, float r, float g, float b, float a) {
        return color == (tint ? 1 : 0) && red == r && green == g && blue == b && alpha == a
                && mapping == quad.getDirection() && geometry instanceof int[] data
                && Arrays.equals(data, quad.getVertices());
    }
}
