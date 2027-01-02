package willow.train.hexie.mc.neoforge1211.station.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import willow.train.hexie.base.space.payload.TableMealData;
import willow.train.hexie.mc.neoforge1211.station.MealTableEntity;
import willow.train.hexie.mc.neoforge1211.station.NoodleItem;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.station.facilities.NoodleMesh;

public final class MealRenderer implements BlockEntityRenderer<MealTableEntity>, IClientItemExtensions {
    private BlockEntityWithoutLevelRenderer itemRenderer;

    @Override public void render(MealTableEntity table, float partial, PoseStack pose, MultiBufferSource buffers,
                                 int light, int overlay) {
        for (var cup : table.meals().cups()) {
            pose.pushPose();
            pose.translate(cup.x()/16,TableMealData.TOP/16,cup.z()/16);
            draw(NoodleMesh.of(cup.flavor(),cup.bites()),pose,buffers,light,255);
            pose.popPose();
        }
    }

    @Override public BlockEntityWithoutLevelRenderer getCustomRenderer() {
        if (itemRenderer == null) {
            var mc = Minecraft.getInstance();
            itemRenderer = new BlockEntityWithoutLevelRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels()) {
                @Override public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose,
                                                  MultiBufferSource buffers, int light, int overlay) {
                    if (context == ItemDisplayContext.GUI) {
                        String name = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
                        var texture = ResourceLocation.fromNamespaceAndPath("hexie","textures/item/diet/"+name+".png");
                        var out = buffers.getBuffer(RenderType.entityCutoutNoCull(texture));
                        for (int i=0;i<4;i++) {
                            int x = i == 1 || i == 2 ? 1 : 0, y = i >= 2 ? 1 : 0;
                            vertex(out,pose.last(),x,y,.5,0,0,1,x,1-y,light,255);
                        }
                        return;
                    }
                    var item = (NoodleItem)stack.getItem();
                    pose.pushPose();
                    pose.translate(.5,.125,.5);
                    pose.scale(4,4,4);
                    draw(NoodleMesh.of(item.flavor,NoodleItem.stage(stack)),pose,buffers,light,255);
                    pose.popPose();
                }
            };
        }
        return itemRenderer;
    }

    static void draw(ProceduralMeshSpec mesh, PoseStack pose, MultiBufferSource buffers, int light, int alpha) {
        var m = pose.last();
        String last = "";
        VertexConsumer out = null;
        for (var t : mesh.triangles()) {
            if (!last.equals(t.materialId())) {
                last = t.materialId();
                var tex = ResourceLocation.parse(last.substring(4,last.lastIndexOf(':')));
                out = buffers.getBuffer(alpha == 255 ? RenderType.entityCutout(tex) : RenderType.entityTranslucent(tex));
            }
            vertex(out,m,t.ax(),t.ay(),t.az(),t.anx(),t.any(),t.anz(),t.au(),t.av(),light,alpha);
            vertex(out,m,t.bx(),t.by(),t.bz(),t.bnx(),t.bny(),t.bnz(),t.bu(),t.bv(),light,alpha);
            for (int i=0;i<2;i++)
                vertex(out,m,t.cx(),t.cy(),t.cz(),t.cnx(),t.cny(),t.cnz(),t.cu(),t.cv(),light,alpha);
        }
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose m, double x,double y,double z,
                               double nx,double ny,double nz,double u,double v,int light,int alpha) {
        out.addVertex(m.pose(),(float)x,(float)y,(float)z).setColor(255,255,255,alpha)
                .setUv((float)u,(float)v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                .setNormal(m,(float)nx,(float)ny,(float)nz);
    }
}
