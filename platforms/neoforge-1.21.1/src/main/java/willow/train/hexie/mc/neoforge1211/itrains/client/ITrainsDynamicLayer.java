package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Quaternionf;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.itrains.ITrains3DStageState;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPreview;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowRenderLayer;

/** Native preview geometry that changes while dragging stickers and FreePlace models. */
final class ITrainsDynamicLayer {
    private ITrainsDynamicLayer() {}

    static CarriageFlowRenderLayer bake(ITrains3DStageState state, boolean exterior, Cell origin,
                                         Set<String> pendingDecals) {
        var scene = state.currentScene();
        var dispatcher = Minecraft.getInstance().getBlockRenderer();
        return CarriageFlowRenderLayer.capture(buffers -> {
            PoseStack pose = new PoseStack();
            for (var cell : scene.cells()) {
                if (cell.shell() != exterior || !(cell.payload() instanceof FreePlaceCellData data)) continue;
                FreePlaceConfig cfg = FreePlaceConfig.fromCellData(data);
                var id = cfg.model().blockId();
                var target = BuiltInRegistries.BLOCK.get(
                        ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path())).defaultBlockState();
                if (target.isAir()) continue;
                float[] off = state.effectiveFreePlaceOffset(cell.localCell(), cfg);
                Cell pos = relativeTo(cell.localCell(), origin);
                pose.pushPose();
                pose.translate(pos.x() + 0.5 + off[0], pos.y() + 0.5 + off[1], pos.z() + 0.5 + off[2]);
                pose.mulPose(new Quaternionf().rotationYXZ(
                        (float) Math.toRadians(-cfg.yaw()),
                        (float) Math.toRadians(cfg.pitch()),
                        (float) Math.toRadians(cfg.roll())));
                pose.translate(-0.5, -0.5, -0.5);
                dispatcher.getModelRenderer().renderModel(
                        pose.last(), buffers.getBuffer(RenderType.cutoutMipped()),
                        target, dispatcher.getBlockModel(target), 1f, 1f, 1f,
                        LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
                pose.popPose();
            }

            for (var sticker : scene.stickers()) {
                StickerEntry entry = sticker.entry();
                if (state.isStickerShell(entry.id()) != exterior) continue;
                float[] off = state.effectiveStickerOffset(entry);
                Vec center = StickerPlaneMath.unproject(relativeTo(entry.anchorCell(), origin),
                        entry.facing(), off[0], off[1], state.stickerSurfaceOut(entry.id()));
                Vec u = StickerPlaneMath.axisU(entry.facing());
                Vec v = StickerPlaneMath.axisV(entry.facing());
                Vec normal = StickerPlaneMath.outward(entry.facing());
                if (entry.mode() == StickerMode.DECAL) {
                    drawDecal(buffers, entry.decal(), center, u, v, normal, pendingDecals);
                } else {
                    drawWindow(buffers, entry.window(), center, u, v, normal);
                }
            }
        });
    }

    private static Cell relativeTo(Cell pos, Cell origin) {
        return new Cell(pos.x() - origin.x(), pos.y() - origin.y(), pos.z() - origin.z());
    }

    private static void drawDecal(MultiBufferSource buffers, DecalParams decal, Vec center, Vec u, Vec v,
                                  Vec normal, Set<String> pendingDecals) {
        ResourceLocation tex = decal.hasImage() ? CarriageFlowPreview.stickerTexture(decal.imageHash()) : null;
        if (tex == null && decal.hasImage()) pendingDecals.add(decal.imageHash());
        int tint = tex != null ? 0xFFFFFFFF : 0xAA4FA9F5;
        VertexConsumer buf = buffers.getBuffer(RenderType.entityTranslucent(
                tex != null ? tex : CarriageFlowPreview.ensureWhiteTexture()));
        double angle = Math.toRadians(decal.rotationDegrees());
        double cos = Math.cos(angle), sin = Math.sin(angle);
        Vec right = u.scale(cos).add(v.scale(sin)).scale(decal.width() * 0.5);
        Vec up = v.scale(cos).subtract(u.scale(sin)).scale(decal.height() * 0.5);
        vertex(buf, center.subtract(right).subtract(up), 0, 1, normal, tint);
        vertex(buf, center.add(right).subtract(up), 1, 1, normal, tint);
        vertex(buf, center.add(right).add(up), 1, 0, normal, tint);
        vertex(buf, center.subtract(right).add(up), 0, 0, normal, tint);
    }

    private static void drawWindow(MultiBufferSource buffers, WindowParams window, Vec center, Vec u, Vec v, Vec normal) {
        VertexConsumer buf = buffers.getBuffer(RenderType.entityTranslucent(CarriageFlowPreview.ensureWhiteTexture()));
        double hw = window.width() * 0.5, hh = window.height() * 0.5;
        double thickness = window.frameThickness();
        double radius = window.cornerRadius();
        int steps = radius > 1e-4 ? 5 : 1;
        Vec[] outer = contour(center, u, v, hw, hh, radius, steps);
        double innerW = hw - thickness, innerH = hh - thickness;
        if (innerW <= 1e-3 || innerH <= 1e-3) {
            fill(buf, center, outer, normal, window.frameArgb());
            return;
        }

        Vec[] inner = contour(center, u, v, innerW, innerH, Math.max(0, radius - thickness), steps);
        if (thickness > 1e-4) {
            for (int i = 0; i < outer.length; i++) {
                int j = (i + 1) % outer.length;
                vertex(buf, outer[i], 0, 0, normal, window.frameArgb());
                vertex(buf, outer[j], 1, 0, normal, window.frameArgb());
                vertex(buf, inner[j], 1, 1, normal, window.frameArgb());
                vertex(buf, inner[i], 0, 1, normal, window.frameArgb());
            }
        }
        if ((window.glassArgb() >>> 24) > 2) {
            Vec inset = normal.scale(0.002);
            for (int i = 0; i < inner.length; i++) inner[i] = inner[i].subtract(inset);
            fill(buf, center.subtract(inset), inner, normal, window.glassArgb());
        }
    }

    private static Vec[] contour(Vec center, Vec u, Vec v, double hw, double hh, double radius, int steps) {
        var loop = StickerPlaneMath.sampleRoundedRect(0, 0, hw, hh, radius, steps);
        Vec[] points = new Vec[loop.size()];
        for (int i = 0; i < points.length; i++) {
            var uv = loop.get(i);
            points[i] = center.add(u.scale(uv.u())).add(v.scale(uv.v()));
        }
        return points;
    }

    private static void fill(VertexConsumer buf, Vec center, Vec[] loop, Vec normal, int color) {
        // The native translucent layer consumes quads. Repeat the last vertex of each fan triangle.
        for (int i = 0; i < loop.length; i++) {
            Vec next = loop[(i + 1) % loop.length];
            vertex(buf, center, 0.5f, 0.5f, normal, color);
            vertex(buf, loop[i], 0, 0, normal, color);
            vertex(buf, next, 1, 0, normal, color);
            vertex(buf, next, 1, 0, normal, color);
        }
    }

    private static void vertex(VertexConsumer buf, Vec p, float u, float v, Vec normal, int argb) {
        buf.addVertex((float) p.x(), (float) p.y(), (float) p.z())
                .setColor(argb)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT)
                .setNormal((float) normal.x(), (float) normal.y(), (float) normal.z());
    }
}
