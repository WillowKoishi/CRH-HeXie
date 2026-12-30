package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.hexie.renderer.neoforge.DecalDepthBias;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
import willow.train.hexie.base.space.payload.WindowMotion;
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
import willow.train.hexie.custom.sticker.WindowSashMesh;
import willow.train.hexie.itrains.ITrains3DStageState;
import willow.train.hexie.itrains.ITrains3DStageState.StageSticker;
import willow.train.hexie.itrains.ITrainsCutaway.Part;
import willow.train.hexie.itrains.ITrainsRackLayout;
import willow.train.hexie.mc.neoforge1211.custom.client.LuggageRackRenderer;
import willow.train.hexie.mc.neoforge1211.custom.client.LuggageRackVisual;
import willow.train.hexie.mc.neoforge1211.custom.client.WindowInteractionClient;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPreview;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowRenderLayer;
import willow.train.hexie.mc.neoforge1211.render.WindowModelParts;
import willow.train.hexie.mc.neoforge1211.render.WindowTrackDepth;
import willow.train.hexie.render.ProceduralMeshSpec;

/** Native preview geometry that changes while dragging stickers and FreePlace models. */
final class ITrainsDynamicLayer {
    private ITrainsDynamicLayer() {}

    /** Motion checks anchor, UUID and revision. Never copy geometry from the interaction cache. */
    static WindowMotion travel(UUID carriage, StickerEntry entry) {
        var original = entry.window().motion();
        var live = WindowInteractionClient.motion(carriage, entry);
        if (original.style() != live.style() || original.equals(live)) return original;
        return original.withOpening(false, live.inner()).withOpening(true, live.outer());
    }

    static Map<Part, CarriageFlowRenderLayer> bake(ITrains3DStageState state, Cell origin,
            Set<String> pendingDecals, ITrainsProStage.Draft draft, Map<Part, ITrainsWindowPanels> panels,
            Map<UUID, WindowMotion> travel) {
        var scene = state.currentScene();
        var cut = state.cutaway();
        return CarriageFlowRenderLayer.captureGroups(groups -> {
            PoseStack pose = new PoseStack();
            Set<Cell> replacedSeats = new HashSet<>();
            Set<UUID> replacedImages = new HashSet<>();
            for (var edit : draft.edits()) {
                var source = edit.beforeSeat() == null ? null : state.currentCell(edit.cell());
                var contents = source != null && source.payload() instanceof FreePlaceCellData data ? data : null;
                // The server rejects removal of occupied racks. They must remain visible for Locate.
                if (edit.afterSeat() == null && contents != null && contents.hasCargo()) continue;
                if (edit.beforeSeat() != null) replacedSeats.add(edit.cell());
                if (edit.beforeSticker() != null) replacedImages.add(group(edit.beforeSticker()));
                if (edit.afterSeat() != null) {
                    var seat = edit.afterSeat();
                    // A moved original keeps its live contents. A new, mirrored or copied rack is empty.
                    seat(groups.apply(cut.furniture(edit.cell(), seat)), pose, relativeTo(edit.cell(), origin), seat,
                            seat.offsetX(), seat.offsetY(), seat.offsetZ(), cut.layers().cargo() ? contents : null);
                }
            }
            for (var cell : scene.cells()) {
                if (!(cell.payload() instanceof FreePlaceCellData data)) continue;
                if (replacedSeats.contains(cell.localCell())) continue;
                FreePlaceConfig cfg = FreePlaceConfig.fromCellData(cell.blockId(), data);
                float[] off = state.effectiveFreePlaceOffset(cell.localCell(), cfg);
                seat(groups.apply(cut.part(cell.localCell())), pose, relativeTo(cell.localCell(), origin),
                        cfg, off[0], off[1], off[2], cut.layers().cargo() ? data : null);
            }

            var poses = new FragmentPoses(scene);
            DecalWindows windows = null;
            var stickers = new ArrayList<>(scene.stickers());
            if (!replacedImages.isEmpty()) stickers.removeIf(s -> replacedImages.contains(group(s.entry())));
            Set<UUID> additions = new HashSet<>();
            for (var edit : draft.edits()) {
                var projection = edit.projectionAfter();
                if (projection != null) {
                    long layer = edit.beforeSticker() != null && edit.beforeSticker().fragment() != null
                            ? edit.beforeSticker().fragment().drawLayer() : Long.MAX_VALUE - 1;
                    for (var piece : projection.pieces()) {
                        var entry = projection.entry(piece, layer);
                        stickers.add(new StageSticker(entry, scene.snapshot().running()));
                        additions.add(entry.id());
                    }
                }
                if (edit.afterSticker() == null) continue;
                stickers.add(new StageSticker(edit.afterSticker(), scene.snapshot().running()));
                additions.add(edit.afterSticker().id());
            }
            stickers.removeIf(s -> !cut.showSticker(s.entry()));
            stickers.sort(Comparator.comparingLong(s -> s.entry().fragment() == null
                    ? Long.MIN_VALUE : s.entry().fragment().drawLayer()));
            panels.forEach((part, subset) -> subset.update(state, origin, stickers, part));
            var images = new ImageRuns();
            for (var sticker : stickers) {
                StickerEntry entry = sticker.entry();
                boolean preview = additions.contains(entry.id());
                Part part = cut.sticker(entry);
                var buffers = groups.apply(part);
                if (entry.fragment() != null) {
                    if (windows == null) {
                        var openings = new ArrayList<StickerEntry>();
                        for (var item : stickers) {
                            var w = item.entry();
                            if (w.mode() != StickerMode.WINDOW) continue;
                            var offset = state.effectiveStickerOffset(w);
                            openings.add(w.withWindow(w.window().withOffset(offset[0], offset[1])));
                        }
                        windows = new DecalWindows(openings);
                    }
                    Mat4 poseInScene = poses.at(entry);
                    if (poseInScene == null) continue;
                    drawFragment(buffers, images, entry, windows, poseInScene, origin, pendingDecals);
                    continue;
                }
                float[] off = state.effectiveStickerOffset(entry);
                var track = panels.containsKey(part) && entry.mode() == StickerMode.WINDOW
                        ? panels.get(part).track(entry.id()) : null;
                double depth = track != null ? track.center() : preview ? state.surfaceFor(entry) : state.stickerSurfaceOut(entry.id());
                Vec center = StickerPlaneMath.unproject(relativeTo(entry.anchorCell(), origin),
                        entry.facing(), off[0], off[1], depth);
                Vec u = StickerPlaneMath.axisU(entry.facing());
                Vec v = StickerPlaneMath.axisV(entry.facing());
                Vec normal = StickerPlaneMath.outward(entry.facing());
                if (entry.mode() == StickerMode.DECAL) {
                    drawDecal(buffers, entry.decal(), center, u, v, normal, pendingDecals,
                            preview && draft.flipU(entry), preview && draft.flipV(entry));
                } else {
                    var window = entry.window();
                    // A draft owns its exact opening, including the fully closed position.
                    if (!preview && travel.containsKey(entry.id())) window = window.withMotion(travel.get(entry.id()));
                    if (track != null) drawSash(buffers, window, center, u, v, normal, track);
                    else drawWindow(buffers, window, center, u, v, normal);
                }
            }
        });
    }

    static UUID group(StickerEntry entry) {
        return entry.fragment() == null ? entry.id() : entry.fragment().placementId();
    }

    private static void seat(MultiBufferSource buffers, PoseStack pose, Cell pos, FreePlaceConfig cfg,
                             float x, float y, float z, FreePlaceCellData contents) {
        var dispatcher = Minecraft.getInstance().getBlockRenderer();
        var id = cfg.model().blockId();
        var target = BuiltInRegistries.BLOCK.get(
                ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path())).defaultBlockState();
        if (target.isAir()) return;
        pose.pushPose();
        pose.translate(pos.x() + 0.5 + x, pos.y() + 0.5 + y, pos.z() + 0.5 + z);
        pose.mulPose(new Quaternionf().rotationYXZ(
                (float) Math.toRadians(-cfg.yaw()), (float) Math.toRadians(cfg.pitch()), (float) Math.toRadians(cfg.roll())));
        pose.translate(-0.5, -0.5, -0.5);
        if (ITrainsRackLayout.isRack(cfg)) {
            LuggageRackVisual.draw(cfg.rackProfile(), pose, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        } else {
            dispatcher.getModelRenderer().renderModel(pose.last(), buffers.getBuffer(RenderType.cutoutMipped()),
                    target, dispatcher.getBlockModel(target), 1f, 1f, 1f, LightTexture.FULL_BRIGHT,
                    OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
        }
        if (contents != null && contents.hasCargo() && ITrainsRackLayout.isRack(cfg)) {
            LuggageRackRenderer.renderContents(contents.withRackProfile(cfg.rackProfile()), pose, buffers, LightTexture.FULL_BRIGHT,
                    Minecraft.getInstance().level);
        }
        pose.popPose();
    }

    /** Shared by picking and rendering, so door and sash coordinates are identical. */
    static final class FragmentPoses {
        private final ITrains3DStageState.StageScene scene;
        private final HashMap<Cell, BlockStateData> cells = new HashMap<>();
        private DecalBatch.Frames frames;

        FragmentPoses(ITrains3DStageState.StageScene scene) {
            this.scene = scene;
        }

        Mat4 at(StickerEntry e) {
            Cell c = e.anchorCell();
            if (!e.fragment().moving()) return Mat4.translation(c.x(), c.y(), c.z());
            if (cells.isEmpty()) {
                for (var host : scene.cells()) cells.put(host.localCell(),
                        new BlockStateData(host.blockId(), host.properties(), Optional.ofNullable(host.payload())));
            }
            String key = e.fragment().partKey();
            if (DecalDoor.HINGE.equals(key) || key.startsWith(DecalBatch.WINDOW_PART)) {
                var leaf = DecalDoor.HINGE.equals(key) ? DecalDoor.pose(c, cells.get(c))
                        : WindowModelParts.pose(c, cells.get(c), key);
                return leaf == null ? null : leaf.toMat4();
            }
            if (frames == null) frames = WorldVisualEmitter.previewFrames(cells, 0);
            var frame = DecalBatch.find(frames, c, key);
            return frame == null ? null : frame.currentPose().toMat4();
        }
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
                                  Vec normal, Set<String> pendingDecals, boolean flipU, boolean flipV) {
        ResourceLocation tex = decal.hasImage() ? CarriageFlowPreview.stickerTexture(decal.imageHash()) : null;
        if (tex == null && decal.hasImage()) pendingDecals.add(decal.imageHash());
        int tint = tex != null ? 0xFFFFFFFF : 0xAA4FA9F5;
        VertexConsumer buf = buffers.getBuffer(tex != null ? DecalDepthBias.imageType(tex)
                : RenderType.entityTranslucent(CarriageFlowPreview.ensureWhiteTexture()));
        double angle = Math.toRadians(decal.rotationDegrees());
        double cos = Math.cos(angle), sin = Math.sin(angle);
        Vec right = u.scale(cos).add(v.scale(sin)).scale(decal.width() * 0.5);
        Vec up = v.scale(cos).subtract(u.scale(sin)).scale(decal.height() * 0.5);
        float left = flipU ? 1 : 0, top = flipV ? 1 : 0;
        vertex(buf, center.subtract(right).subtract(up), left, 1 - top, normal, tint);
        vertex(buf, center.add(right).subtract(up), 1 - left, 1 - top, normal, tint);
        vertex(buf, center.add(right).add(up), 1 - left, top, normal, tint);
        vertex(buf, center.subtract(right).add(up), left, top, normal, tint);
    }

    private static void drawWindow(MultiBufferSource buffers, WindowParams window, Vec center, Vec u, Vec v, Vec normal) {
        VertexConsumer buf = buffers.getBuffer(RenderType.entityTranslucent(CarriageFlowPreview.ensureWhiteTexture()));
        double hw = window.width() * 0.5, hh = window.height() * 0.5;
        double thickness = window.frameThickness();
        double radius = window.effectiveCornerRadius();
        int steps = radius > 1e-4 ? 6 : 1;
        Vec[] outer = contour(center, u, v, hw, hh, radius, steps);
        double innerW = hw - thickness, innerH = hh - thickness;
        if (innerW <= 1e-3 || innerH <= 1e-3) {
            if (window.frameSide() >= 0) fill(buf, center, outer, normal, window.frameArgb());
            return;
        }

        Vec[] inner = contour(center, u, v, innerW, innerH, Math.max(0, radius - thickness), steps);
        if (thickness > 1e-4 && window.frameSide() >= 0) {
            for (int i = 0; i < outer.length; i++) {
                int j = (i + 1) % outer.length;
                vertex(buf, outer[i], 0, 0, normal, window.frameArgb());
                vertex(buf, outer[j], 1, 0, normal, window.frameArgb());
                vertex(buf, inner[j], 1, 1, normal, window.frameArgb());
                vertex(buf, inner[i], 0, 1, normal, window.frameArgb());
            }
        }
        drawSash(buffers, window, center.add(normal.scale(.034)), u, v, normal, null);
    }

    private static void drawSash(MultiBufferSource buffers, WindowParams window, Vec center, Vec u,
                                 Vec v, Vec normal, WindowTrackDepth track) {
        var triangles = new ArrayList<ProceduralMeshSpec.Tri>();
        WindowSashMesh.append(triangles, window, window.motion(), center, u, v, normal,
                track == null ? WindowSashMesh.aperture(window, null) : track.aperture(), false);
        var white = CarriageFlowPreview.ensureWhiteTexture();
        var opaque = buffers.getBuffer(RenderType.entityCutoutNoCull(white));
        var glass = buffers.getBuffer(RenderType.entityTranslucent(white));
        for (var tri : triangles) {
            Vec n = new Vec(tri.anx(), tri.any(), tri.anz());
            // The native preview disables culling. One face suffices for zero-thickness glass.
            if (tri.translucent() && n.dot(normal) < 0) continue;
            var buf = tri.translucent() ? glass : opaque;
            vertex(buf, new Vec(tri.ax(), tri.ay(), tri.az()), 0, 0, n, tri.argb());
            vertex(buf, new Vec(tri.bx(), tri.by(), tri.bz()), 1, 0, n, tri.argb());
            Vec c = new Vec(tri.cx(), tri.cy(), tri.cz());
            vertex(buf, c, 1, 1, n, tri.argb());
            vertex(buf, c, 1, 1, n, tri.argb());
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
