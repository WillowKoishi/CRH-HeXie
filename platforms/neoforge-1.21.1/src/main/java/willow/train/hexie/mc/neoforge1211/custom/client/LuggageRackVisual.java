package willow.train.hexie.mc.neoforge1211.custom.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import org.joml.Matrix4f;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.LuggageRackMesh;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceNbtCodec;
import willow.train.hexie.mc.neoforge1211.render.InventoryBlockModels;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;

/** Draw the same local mesh into native item, blueprint and iTrains buffers, including copied profiles. */
public final class LuggageRackVisual implements IClientItemExtensions {
    private static final ResourceLocation SHELF = texture(LuggageRackMesh.MATERIAL_ID);
    private ItemRenderer renderer;

    @Override public BlockEntityWithoutLevelRenderer getCustomRenderer() {
        if (renderer == null) renderer = new ItemRenderer(Minecraft.getInstance());
        return renderer;
    }

    private static final class ItemRenderer extends BlockEntityWithoutLevelRenderer {
        private BakedModel lastModel;
        private RackProfile lastProfile;
        private Matrix4f correction;

        ItemRenderer(Minecraft mc) {
            super(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
        }

        @SuppressWarnings("deprecation")
        @Override public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose,
                                           MultiBufferSource buffers, int light, int overlay) {
            var profile = FreePlaceNbtCodec.readCopiedConfig(stack)
                    .map(FreePlaceConfig::rackProfile).orElse(RackProfile.STANDARD);
            pose.pushPose();
            try {
                if (context == ItemDisplayContext.GUI) {
                    var model = Minecraft.getInstance().getItemRenderer().getItemModelShaper().getItemModel(stack);
                    if (lastModel != model || !profile.equals(lastProfile)) {
                        correction = InventoryBlockModels.meshCorrection(model.getTransforms().gui, LuggageRackMesh.of(profile));
                        lastProfile = profile;
                        lastModel = model;
                    }
                    pose.mulPose(correction);
                } else {
                    var box = profile.bounds();
                    double y = context == ItemDisplayContext.NONE ? -box.minY() : .5 - (box.minY() + box.maxY()) * .5;
                    pose.translate(0, y, .5 - (box.minZ() + box.maxZ()) * .5);
                }
                draw(profile, pose, buffers, light, overlay);
            } finally {
                pose.popPose();
            }
        }
    }

    public static void draw(RackProfile profile, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        var triangles = LuggageRackMesh.of(profile).triangles();
        for (int begin = 0, end; begin < triangles.size(); begin = end) {
            var first = triangles.get(begin);
            end = begin + 1;
            while (end < triangles.size() && first.materialId().equals(triangles.get(end).materialId())
                    && first.translucent() == triangles.get(end).translucent()) end++;
            var texture = first.materialId().equals(LuggageRackMesh.MATERIAL_ID) ? SHELF : texture(first.materialId());
            var type = first.translucent() ? RenderType.entityTranslucent(texture) : RenderType.entityCutoutNoCull(texture);
            emit(triangles, begin, end, buffers.getBuffer(type), pose.last(), light, overlay);
        }
    }

    /** Feed the same centred atlas triangles to the native iTrains and carriage flow buffers. */
    static void drawItem(List<Tri> triangles, PoseStack pose, MultiBufferSource buffers, int light) {
        for (int begin = 0, end; begin < triangles.size(); begin = end) {
            boolean translucent = triangles.get(begin).translucent();
            end = begin + 1;
            while (end < triangles.size() && triangles.get(end).translucent() == translucent) end++;
            var layer = translucent ? Sheets.translucentItemSheet() : Sheets.cutoutBlockSheet();
            emit(triangles, begin, end, buffers.getBuffer(layer), pose.last(), light, OverlayTexture.NO_OVERLAY);
        }
    }

    private static ResourceLocation texture(String id) {
        int end = id.endsWith(":cutout") || id.endsWith(":translucent") ? id.lastIndexOf(':') : id.length();
        return ResourceLocation.parse(id.substring(id.startsWith("tex:") ? 4 : 0, end));
    }

    private static void emit(List<Tri> triangles, int begin, int end, VertexConsumer out,
                             PoseStack.Pose matrix, int light, int overlay) {
        for (int i = begin; i < end; i++) {
            var tri = triangles.get(i);
            vertex(out, matrix, tri.ax(), tri.ay(), tri.az(), tri.au(), tri.av(),
                    tri.anx(), tri.any(), tri.anz(), tri.argb(), light, overlay);
            vertex(out, matrix, tri.bx(), tri.by(), tri.bz(), tri.bu(), tri.bv(),
                    tri.bnx(), tri.bny(), tri.bnz(), tri.argb(), light, overlay);
            vertex(out, matrix, tri.cx(), tri.cy(), tri.cz(), tri.cu(), tri.cv(),
                    tri.cnx(), tri.cny(), tri.cnz(), tri.argb(), light, overlay);
            // Restore ABC + ACD as a quad only if the shared diagonal has no UV or normal seam.
            var last = i + 1 < end && joins(tri, triangles.get(i + 1)) ? triangles.get(++i) : tri;
            vertex(out, matrix, last.cx(), last.cy(), last.cz(), last.cu(), last.cv(),
                    last.cnx(), last.cny(), last.cnz(), last.argb(), light, overlay);
        }
    }

    private static boolean joins(Tri p, Tri q) {
        return p.faceId() == q.faceId() && p.argb() == q.argb()
                && p.ax() == q.ax() && p.ay() == q.ay() && p.az() == q.az()
                && p.cx() == q.bx() && p.cy() == q.by() && p.cz() == q.bz()
                && p.au() == q.au() && p.av() == q.av() && p.cu() == q.bu() && p.cv() == q.bv()
                && p.anx() == q.anx() && p.any() == q.any() && p.anz() == q.anz()
                && p.cnx() == q.bnx() && p.cny() == q.bny() && p.cnz() == q.bnz();
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose matrix, double x, double y, double z,
                               double u, double v, double nx, double ny, double nz, int color, int light, int overlay) {
        out.addVertex(matrix.pose(), (float) x, (float) y, (float) z)
                .setColor(color).setUv((float) u, (float) v).setOverlay(overlay).setLight(light)
                .setNormal(matrix, (float) nx, (float) ny, (float) nz);
    }
}
