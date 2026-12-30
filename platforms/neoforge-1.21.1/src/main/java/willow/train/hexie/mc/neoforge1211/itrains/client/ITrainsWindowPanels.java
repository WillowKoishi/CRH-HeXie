package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.CoplanarLayerCutter;
import dev.hexie.renderer.parse.ParametricWindowSpec;
import dev.hexie.renderer.parse.PlaneFrame;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import willow.train.hexie.animation.emitter.WorldVisualEmitter;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.itrains.ITrains3DStageState;
import willow.train.hexie.itrains.ITrains3DStageState.StageSticker;
import willow.train.hexie.itrains.ITrainsCutaway.Part;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlock;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowAssets;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPreview;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowRenderLayer;
import willow.train.hexie.mc.neoforge1211.flow.CarriagePreviewWorld;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.render.WindowModelParts;
import willow.train.hexie.mc.neoforge1211.render.WindowTrackDepth;
import willow.train.hexie.mc.neoforge1211.signage.VehicleMarkingSurface;

/** A separately replaceable shell layer. Only a changed opening cuts panels, never slider motion. */
final class ITrainsWindowPanels implements AutoCloseable {
    private record Opening(UUID id, Cell anchor, Face face, WindowParams frame, int frameSide) {}

    private CompiledMesh panels = CompiledMesh.EMPTY;
    private CarriageFlowRenderLayer intact, cut;
    private List<Opening> shown = List.of();
    private final Map<UUID, WindowTrackDepth> tracks = new HashMap<>();

    /** Retain no level or block entities after the initial bake. Leave animated and fluid cells alone. */
    List<CarriageFlowAssets.Cell> capture(CarriagePreviewWorld world, List<CarriageFlowAssets.Cell> cells) {
        var renderer = HexieNeoForgeClientInit.renderConsumer();
        if (renderer == null) return cells;
        var nativeCells = new ArrayList<CarriageFlowAssets.Cell>();
        var side = new ArrayList<CarriageFlowAssets.Cell>();
        var parts = new ArrayList<CompiledMesh>();
        for (var cell : cells) {
            var state = cell.state();
            var pos = cell.pos();
            if (cell.shell() && state.getFluidState().isEmpty() && plainPanel(state)) {
                var mesh = renderer.compiler().resolveWorldBlockMesh(world, pos, state);
                if (!mesh.isEmpty()) {
                    var pose = new Pose(new Vec(pos.getX(), pos.getY(), pos.getZ()), 0, 0, 0, 1);
                    parts.add(mesh.transform(pose, new StructureRevision.Cell(pos.getX(), pos.getY(), pos.getZ())));
                    side.add(cell);
                    continue;
                }
            }
            nativeCells.add(cell);
        }
        if (side.isEmpty()) return cells;
        panels = CompiledMesh.merge(parts);
        intact = CarriageFlowPreview.bakeBodyLayer(world, side, List.of(), true);
        return nativeCells;
    }

    private static boolean plainPanel(BlockState state) {
        if (state.getBlock() instanceof FreePaintPanelBlock) return true;
        // 25G and CRH side panels have a block entity for markings. Their wall is still
        // a static mesh and signage already has its own preview layer. Leaving this mesh
        // in the native body would hide the sash from inside, even in a cutaway view.
        if (state.hasBlockEntity() && !(state.getBlock() instanceof VehicleMarkingSurface)) return false;
        if (WindowModelParts.supports(state)
                || PanelExtensionBridge.definitionOf(state).extension() != PartCatalog.Extension.SIDE) return false;
        return !WorldVisualEmitter.hasAnimatedModelParts(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());
    }

    void update(ITrains3DStageState state, Cell origin, List<StageSticker> stickers, Part part) {
        if (panels.isEmpty()) return;
        var next = new ArrayList<Opening>();
        for (var item : stickers) {
            var entry = item.entry();
            if (entry.mode() != StickerMode.WINDOW || state.cutaway().sticker(entry) != part) continue;
            var off = state.effectiveStickerOffset(entry);
            var source = entry.window();
            var w = new WindowParams(source.frameColorRgb(), 0, 0, source.frameThickness(), source.effectiveCornerRadius(),
                    source.width(), source.height(), off[0], off[1]);
            var c = entry.anchorCell();
            var anchor = new Cell(c.x() - origin.x(), c.y() - origin.y(), c.z() - origin.z());
            next.add(new Opening(entry.id(), anchor, entry.facing(), w, source.frameSide()));
        }
        if (shown.equals(next)) return;
        if (next.isEmpty()) {
            if (cut != null) cut.close();
            cut = null;
            tracks.clear();
            shown = List.of();
            return;
        }
        var batch = new CoplanarLayerCutter.WindowBatch(panels);
        var frames = new ArrayList<CompiledMesh>();
        var depths = new HashMap<UUID, WindowTrackDepth>();
        for (var opening : next) {
            var center = StickerPlaneMath.faceCenter(opening.anchor, opening.face);
            var face = PlaneFrame.CardinalFace.valueOf(opening.face.name());
            var plane = face.frameAt(new Vec(center.x(), center.y(), center.z()));
            var w = opening.frame;
            var spec = new ParametricWindowSpec(w.frameColorRgb(), 0, 0, w.frameThickness(), w.cornerRadius(),
                    w.width(), w.height(), face, w.offsetU(), w.offsetV(), opening.frameSide());
            var track = WindowTrackDepth.fromSurface(w, batch.addWithSurface(plane, spec, frames));
            if (track != null) depths.put(opening.id, track);
        }
        var layer = depths.isEmpty() ? null : CarriageFlowRenderLayer.capture(buffers -> {
            emit(buffers, batch.finish());
            for (var frame : frames) emit(buffers, frame);
        });
        if (cut != null) cut.close();
        cut = layer;
        shown = next;
        tracks.clear();
        tracks.putAll(depths);
    }

    WindowTrackDepth track(UUID id) { return tracks.get(id); }

    private static void emit(MultiBufferSource buffers, CompiledMesh mesh) {
        String material = null;
        boolean translucent = false;
        VertexConsumer out = null;
        for (var t : mesh.triangles()) {
            if (out == null || !t.materialId().equals(material) || t.translucent() != translucent) {
                material = t.materialId();
                translucent = t.translucent();
                var texture = material.startsWith("atlas:blocks") ? InventoryMenu.BLOCK_ATLAS
                        : CarriageFlowPreview.resolveMaterialTexture(material);
                out = buffers.getBuffer(translucent ? RenderType.entityTranslucent(texture)
                        : RenderType.entityCutoutNoCull(texture));
            }
            vertex(out, t.a(), t.argb());
            vertex(out, t.b(), t.argb());
            vertex(out, t.c(), t.argb());
            vertex(out, t.c(), t.argb());
        }
    }

    private static void vertex(VertexConsumer out, CompiledMesh.Vertex v, int color) {
        var p = v.pos();
        var n = v.normal();
        out.addVertex((float) p.x(), (float) p.y(), (float) p.z()).setColor(color)
                .setUv((float) v.u(), (float) v.v()).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal((float) n.x(), (float) n.y(), (float) n.z());
    }

    void draw(Matrix4f transform) {
        var layer = cut == null ? intact : cut;
        if (layer != null) layer.drawNative(transform);
    }

    @Override public void close() {
        if (cut != null) cut.close();
        if (intact != null) intact.close();
    }
}
