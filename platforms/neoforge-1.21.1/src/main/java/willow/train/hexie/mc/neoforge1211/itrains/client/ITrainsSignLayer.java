package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.VectorSurfaceSpec;
import dev.hexie.renderer.neoforge.text.VectorSurfaceManager;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPreview;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowRenderLayer;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.render.VectorTextSurface;

/** Native preview batch for lettering now supplied by vector surfaces instead of block entities. */
final class ITrainsSignLayer implements AutoCloseable {
    // RenderType caches by texture ID. Reuse slots while keeping both cars distinct during a slide.
    private static final BitSet LIVE_SLOTS = new BitSet();
    private int slot = LIVE_SLOTS.nextClearBit(0);
    private final List<ResourceLocation> textures = new ArrayList<>();
    private CarriageFlowRenderLayer layer;

    private ITrainsSignLayer() {
        LIVE_SLOTS.set(slot);
    }

    static ITrainsSignLayer bake(List<VectorTextSurface> surfaces, Cell origin) {
        ITrainsSignLayer result = new ITrainsSignLayer();
        try {
            result.layer = CarriageFlowRenderLayer.capture(buffers -> {
                for (VectorTextSurface surface : surfaces) {
                    // Native preview layers disable culling, so an extra back face would blend twice.
                    VectorSurfaceSpec spec = HexieV3NeoForgeRenderConsumer.toVectorSurfaceSpec(
                            surface.withDoubleSided(false));
                    ResourceLocation texture = CarriageFlowPreview.registerRgbaTexture(
                            "itrains_sign_" + result.slot + "_" + result.textures.size(),
                            spec.pixelWidth(), spec.pixelHeight(), VectorSurfaceManager.rasterizeRgba(spec));
                    result.textures.add(texture);
                    VertexConsumer vertices = buffers.getBuffer(spec.emissive()
                            ? RenderType.entityTranslucentEmissive(texture)
                            : RenderType.entityTranslucent(texture));
                    for (CompiledMesh.Tri tri : VectorSurfaceManager.buildSurfaceQuad(spec, null).triangles()) {
                        vertex(vertices, tri.a(), spec.worldPose(), origin);
                        vertex(vertices, tri.b(), spec.worldPose(), origin);
                        vertex(vertices, tri.c(), spec.worldPose(), origin);
                        vertex(vertices, tri.c(), spec.worldPose(), origin);
                    }
                }
            });
            return result;
        } catch (RuntimeException e) {
            result.close();
            throw e;
        }
    }

    private static void vertex(VertexConsumer out, CompiledMesh.Vertex vertex, Pose pose, Cell origin) {
        var p = pose.apply(vertex.pos());
        var n = pose.transformNormal(vertex.normal());
        out.addVertex((float) (p.x() - origin.x()), (float) (p.y() - origin.y()), (float) (p.z() - origin.z()))
                .setColor(0xFFFFFFFF).setUv((float) vertex.u(), (float) vertex.v())
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal((float) n.x(), (float) n.y(), (float) n.z());
    }

    void draw(Matrix4f transform) {
        layer.drawNative(transform);
    }

    @Override
    public void close() {
        if (slot < 0) return;
        if (layer != null) layer.close();
        for (ResourceLocation texture : textures) Minecraft.getInstance().getTextureManager().release(texture);
        textures.clear();
        LIVE_SLOTS.clear(slot);
        slot = -1;
    }
}
