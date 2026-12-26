package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.hexie.renderer.neoforge.DecalDepthBias;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Optional;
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
import willow.train.hexie.animation.emitter.DecalBatch;
import willow.train.hexie.animation.emitter.WorldVisualEmitter;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.sticker.DecalDoor;
import willow.train.hexie.custom.sticker.DecalMeshes;
import willow.train.hexie.custom.sticker.DecalWindows;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.itrains.ITrains3DStageState;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPreview;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowRenderLayer;
import willow.train.hexie.mc.neoforge1211.render.WindowModelParts;
import willow.train.hexie.render.ProceduralMeshSpec;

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
                FreePlaceConfig cfg = FreePlaceConfig.fromCellData(cell.blockId(), data);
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

            DecalBatch.Frames frames = null;
            var cells = new HashMap<Cell, BlockStateData>();
            DecalWindows windows = null;
            var stickers = new ArrayList<>(scene.stickers());
            stickers.sort(Comparator.comparingLong(s -> s.entry().fragment() == null
                    ? Long.MIN_VALUE : s.entry().fragment().drawLayer()));
            var images = new ImageRuns();
            for (var sticker : stickers) {
                StickerEntry entry = sticker.entry();
                if (state.isStickerShell(entry.id()) != exterior) continue;
                if (entry.fragment() != null) {
                    if (windows == null) {
                        var openings = new ArrayList<StickerEntry>();
                        for (var item : scene.stickers()) {
                            var w = item.entry();
                            if (w.mode() != StickerMode.WINDOW) continue;
                            var offset = state.effectiveStickerOffset(w);
                            openings.add(w.withWindow(w.window().withOffset(offset[0], offset[1])));
                        }
                        windows = new DecalWindows(openings);
                    }
                    var c = entry.anchorCell();
                    Mat4 poseInScene = Mat4.translation(c.x(), c.y(), c.z());
                    if (entry.fragment().moving()) {
                        if (cells.isEmpty()) {
                            for (var host : scene.cells()) {
                                cells.put(host.localCell(), new BlockStateData(host.blockId(), host.properties(),
                                        Optional.ofNullable(host.payload())));
                            }
                        }
                        String key = entry.fragment().partKey();
                        if (DecalDoor.HINGE.equals(key) || key.startsWith(DecalBatch.WINDOW_PART)) {
                            var leaf = DecalDoor.HINGE.equals(key) ? DecalDoor.pose(c, cells.get(c))
                                    : WindowModelParts.pose(c, cells.get(c), key);
                            if (leaf == null) continue;
                            poseInScene = leaf.toMat4();
                        } else {
                            if (frames == null) frames = WorldVisualEmitter.previewFrames(cells, 0);
                            var frame = DecalBatch.find(frames, c, entry.fragment().partKey());
                            if (frame == null) continue;
                            poseInScene = frame.currentPose().toMat4();
                        }
                    }
                    drawFragment(buffers, images, entry, windows, poseInScene, origin, pendingDecals);
                    continue;
                }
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

    // Capture merges equal RenderTypes across the whole preview. Share a type within a
    // consecutive run only, so reusing the first image later preserves the intervening layers.
    private static final class ImageRuns {
        private ResourceLocation last;
        private RenderType type;

        RenderType type(ResourceLocation texture) {
            if (!texture.equals(last)) {
                last = texture;
                type = DecalDepthBias.newImageType(texture);
            }
            return type;
        }
    }

    private static void drawFragment(MultiBufferSource buffers, ImageRuns images, StickerEntry entry, DecalWindows windows,
                                     Mat4 pose, Cell origin, Set<String> pendingDecals) {
        var meshes = windows.visible(entry.fragment().mesh(), pose);
        if (meshes.isEmpty()) return;
        String hash = entry.decal().imageHash();
        var texture = CarriageFlowPreview.stickerTexture(hash);
        if (texture == null) {
            pendingDecals.add(hash);
            return;
        }
        var buf = buffers.getBuffer(images.type(texture));
        var tris = new ArrayList<ProceduralMeshSpec.Tri>(meshes.get(0).indexCount() / 3);
        Mat4 transform = Mat4.translation(-origin.x(), -origin.y(), -origin.z()).mul(pose);
        for (var mesh : meshes) DecalMeshes.append(tris, mesh, transform, hash);
        for (var t : tris) {
            Vec n = new Vec(t.anx(), t.any(), t.anz());
            vertex(buf, new Vec(t.ax(), t.ay(), t.az()), (float) t.au(), (float) t.av(), n, -1);
            vertex(buf, new Vec(t.bx(), t.by(), t.bz()), (float) t.bu(), (float) t.bv(), n, -1);
            // entityTranslucent uses quads. Repeat the last vertex to preserve the exact triangle.
            Vec c = new Vec(t.cx(), t.cy(), t.cz());
            vertex(buf, c, (float) t.cu(), (float) t.cv(), n, -1);
            vertex(buf, c, (float) t.cu(), (float) t.cv(), n, -1);
        }
    }

    private static void drawDecal(MultiBufferSource buffers, DecalParams decal, Vec center, Vec u, Vec v,
                                  Vec normal, Set<String> pendingDecals) {
        ResourceLocation tex = decal.hasImage() ? CarriageFlowPreview.stickerTexture(decal.imageHash()) : null;
        if (tex == null && decal.hasImage()) pendingDecals.add(decal.imageHash());
        int tint = tex != null ? 0xFFFFFFFF : 0xAA4FA9F5;
        VertexConsumer buf = buffers.getBuffer(tex != null ? DecalDepthBias.imageType(tex)
                : RenderType.entityTranslucent(CarriageFlowPreview.ensureWhiteTexture()));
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
