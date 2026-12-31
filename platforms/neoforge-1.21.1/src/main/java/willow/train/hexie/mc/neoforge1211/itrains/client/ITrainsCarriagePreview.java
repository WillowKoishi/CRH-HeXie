package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.itrains.ITrains3DStageState;
import willow.train.hexie.itrains.ITrains3DStageState.CarriagePose;
import willow.train.hexie.itrains.ITrains3DStageState.StageFrame;
import willow.train.hexie.itrains.ITrainsCutaway.Part;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowAssets;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPreview;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowRenderLayer;
import willow.train.hexie.mc.neoforge1211.flow.CarriagePreviewWorld;
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;
import willow.train.hexie.render.GizmoOverlaySubmission.Kind;
import willow.train.hexie.running.bogey.BogeyTuning;

/** Material batches owned by one iTrains carriage, including during the switch animation. */
final class ITrainsCarriagePreview implements AutoCloseable {
    private final Cell origin;
    private final Set<String> pendingBodyAssets = new HashSet<>();
    private final Set<String> pendingDecals = new HashSet<>();
    private CarriageFlowRenderLayer rails;
    private final Map<Part, CarriageFlowRenderLayer> body = new EnumMap<>(Part.class);
    private final Map<Part, ITrainsSignLayer> signs = new EnumMap<>(Part.class);
    private final Map<Part, ITrainsWindowPanels> panels = new EnumMap<>(Part.class);
    private Map<Part, CarriageFlowRenderLayer> dynamic = Map.of();
    private static final Part[] PARTS = Part.values();
    private final float[] opacity = new float[PARTS.length];
    private final float[] fadeFrom = new float[PARTS.length];
    private final float[] fadeTarget = new float[PARTS.length];
    private final long[] fadeStart = new long[PARTS.length];
    private final List<StickerEntry> windows;
    private final Map<UUID, WindowMotion> travel = new HashMap<>();
    private long lastSample;
    private long dynamicRevision = -1;
    private ITrainsProStage.Draft shown = ITrainsProStage.Draft.EMPTY;

    ITrainsCarriagePreview(Cell origin, CarriagePreviewWorld world, List<CarriageFlowAssets.Cell> cells,
                           List<BogeyAttachmentPayload> bogeys, ITrains3DStageState state) {
        this.origin = origin;
        windows = state.currentScene().stickers().stream().map(ITrains3DStageState.StageSticker::entry)
                .filter(e -> e.mode() == StickerMode.WINDOW).toList();
        try {
            for (var cell : state.currentScene().cells()) {
                if (cell.payload() != null) {
                    cell.payload().referencedAssets().forEach(asset -> pendingBodyAssets.add(asset.hex()));
                }
            }
            pendingBodyAssets.removeIf(CustomClientAssetCache.manager()::hasCachedBlob);
            bakeBody(world, cells, bogeys, state);
            for (var part : PARTS) {
                opacity[part.ordinal()] = fadeTarget[part.ordinal()] = state.cutaway().enabled(part) ? 1 : 0;
            }
            if (state.hasBogeys()) {
                try {
                    rails = bakeRails(state.trackSpan());
                } catch (RuntimeException ex) {
                    HexieNeoForgeMod.LOGGER.warn("Could not render the optional iTrains preview track", ex);
                }
            }
            refreshDynamic(state, ITrainsProStage.Draft.EMPTY);
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    private void bakeBody(CarriagePreviewWorld world, List<CarriageFlowAssets.Cell> cells,
                          List<BogeyAttachmentPayload> bogeys, ITrains3DStageState state) {
        var cut = state.cutaway();
        Map<Part, List<CarriageFlowAssets.Cell>> groups = new EnumMap<>(Part.class);
        if (!bogeys.isEmpty()) groups.put(Part.BASE, new ArrayList<>());
        for (var cell : cells) {
            var p = cell.pos();
            var part = cut.part(new Cell(p.getX()+origin.x(), p.getY()+origin.y(), p.getZ()+origin.z()));
            // One render pass splits native roof geometry, even if a mesh reaches across both sides.
            var bucket = part.roof() ? Part.ROOF_CENTER : part;
            groups.computeIfAbsent(bucket, ignored -> new ArrayList<>()).add(part.exterior() == cell.shell()
                    ? cell : new CarriageFlowAssets.Cell(p, cell.state(), cell.data(), part.exterior()));
        }
        for (var entry : groups.entrySet()) {
            Part part = entry.getKey();
            var subset = entry.getValue();
            if (part.roof()) {
                var scene = state.currentScene();
                float mid = (float) (scene.alongX() ? scene.centerZ() - origin.z() : scene.centerX() - origin.x());
                body.putAll(ITrainsRoofSplit.bake(world, subset, scene.alongX(), mid));
                continue;
            }
            if (part.wall() || part == Part.END) {
                var window = new ITrainsWindowPanels();
                panels.put(part, window);
                subset = window.capture(world, subset);
            }
            body.put(part, CarriageFlowPreview.bakeBodyLayer(world, subset,
                    part == Part.BASE ? bogeys : List.of(), part.exterior()));
        }
        for (Part part : PARTS) {
            var artwork = state.signageSurfaces(cell -> cut.part(cell.localCell()) == part);
            if (!artwork.isEmpty()) signs.put(part, ITrainsSignLayer.bake(artwork, origin));
        }
    }

    private static CarriageFlowRenderLayer bakeRails(int length) {
        BlockState track = trackState();
        // Bake the strip relative to the rail head, including the flat vanilla fallback.
        double headHeight = track.is(Blocks.RAIL) ? 1.0 / 16.0 : BogeyTuning.RAIL_SURFACE_HEIGHT;
        int half = (length + 56) / 2 + 1;
        var renderer = Minecraft.getInstance().getBlockRenderer();
        return CarriageFlowRenderLayer.capture(buffers -> {
            PoseStack pose = new PoseStack();
            for (int z = -half; z <= half; z++) {
                pose.pushPose();
                pose.translate(-0.5, -headHeight, z - 0.5);
                renderer.renderSingleBlock(track, pose, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
                pose.popPose();
            }
        });
    }

    private static BlockState trackState() {
        for (String path : List.of("create_ballastless_track", "create_standard_track")) {
            var block = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, path));
            if (block.isEmpty()) continue;
            BlockState state = block.get().defaultBlockState();
            Property<?> shape = block.get().getStateDefinition().getProperty("shape");
            return shape == null ? state : alongZ(state, shape);
        }
        return Blocks.RAIL.defaultBlockState();
    }

    private static <T extends Comparable<T>> BlockState alongZ(BlockState state, Property<T> shape) {
        return shape.getValue("zo").map(value -> state.setValue(shape, value)).orElse(state);
    }

    /** Only missing body models and paint need a new world. A downloaded decal affects the drag layers. */
    boolean checkDownloads() {
        if (!pendingBodyAssets.isEmpty() &&
                pendingBodyAssets.stream().anyMatch(CustomClientAssetCache.manager()::hasCachedBlob)) return true;
        if (pendingDecals.stream().anyMatch(hash -> CustomClientAssetCache.rgbaForHash(hash) != null)) {
            dynamicRevision = -1;
        }
        return false;
    }

    private void refreshDynamic(ITrains3DStageState state, ITrainsProStage.Draft draft) {
        // Other players' opening deltas change only the dynamic layer, never the body fingerprint.
        long now = System.nanoTime();
        if (!windows.isEmpty() && (travel.isEmpty() || now - lastSample >= 50_000_000L)) {
            lastSample = now;
            var snap = state.currentScene().snapshot();
            for (var entry : windows) {
                var current = ITrainsDynamicLayer.travel(snap.running() ? snap.carriageId() : null, entry);
                if (!current.equals(travel.put(entry.id(), current))) dynamicRevision = -1;
            }
        }
        if (dynamicRevision == state.dynamicRevision() && shown.equals(draft)) return;
        if (shown.edits().isEmpty() && draft.edits().isEmpty()
                && !state.hasDraggableItems() && state.currentScene().stickers().isEmpty()) return;
        pendingDecals.clear();
        var next = ITrainsDynamicLayer.bake(state, origin, pendingDecals, draft, panels, travel);
        dynamic.values().forEach(CarriageFlowRenderLayer::close);
        dynamic = next;
        dynamicRevision = state.dynamicRevision();
        shown = draft;
    }

    void render(GuiGraphics gui, int x, int y, int w, int h, ITrains3DStageState state,
                StageFrame frame, ITrainsCarriagePreview exiting, ITrainsProStage.Draft draft) {
        refreshDynamic(state, draft);
        fadeLayers(state);
        float scale = (float) frame.scale();
        float yaw = (float) Math.toRadians(state.yaw());
        Vec look = frame.lookAt();
        Matrix4f view = new Matrix4f(gui.pose().last().pose())
                .translate(x + 0.5f * w, y + 0.5f * h, 220f)
                .scale(scale, -scale, scale)
                .rotateX((float) Math.toRadians(state.pitch())).rotateY(yaw)
                .translate((float) -look.x(), (float) -look.y(), (float) -look.z());
        gui.enableScissor(x, y, x + w, y + h);
        try {
            RenderSystem.setShaderLights(
                    new Vector3f(-0.35f, 0.78f, 0.68f).normalize().rotateY(-yaw),
                    new Vector3f(0.45f, 0.55f, 0.20f).normalize().rotateY(-yaw));
            var trackLayer = rails != null ? rails : exiting != null ? exiting.rails : null;
            if (trackLayer != null) {
                Vec rail = state.railCenter();
                Matrix4f track = new Matrix4f(view)
                        .translate((float) rail.x(), (float) rail.y(), (float) rail.z());
                if (state.currentScene().alongX()) track.rotateY((float) Math.PI / 2);
                CarriageFlowRenderLayer.composite(0.92f, () -> trackLayer.drawNative(track));
            }
            if (frame.exiting() != null && exiting != null) exiting.drawBody(view, frame.exiting());
            drawBody(view, frame.current());
            drawGuides(view, frame.guides());
        } finally {
            Lighting.setupFor3DItems();
            gui.disableScissor();
        }
    }

    private void drawBody(Matrix4f view, CarriagePose pose) {
        // Cancel the raw world origin in double precision before uploading the normalized transform.
        double[] m = pose.transform().toMat4().mul(Mat4.translation(origin.x(), origin.y(), origin.z()))
                .toColumnMajor();
        float[] local = new float[16];
        for (int i = 0; i < local.length; i++) local[i] = (float) m[i];
        Matrix4f transform = new Matrix4f(view).mul(new Matrix4f().set(local));
        drawLayers(transform, false, pose.opacity());
        float visibility = pose.shellVisibility();
        Matrix4f lifted = new Matrix4f(transform)
                .translate(0, (1 - visibility) * (float) ITrains3DStageState.SHELL_LIFT_HEIGHT, 0);
        drawLayers(lifted, true, pose.opacity() * visibility);
    }

    private void fadeLayers(ITrains3DStageState state) {
        long now = System.nanoTime();
        for (Part part : PARTS) {
            int i = part.ordinal();
            float next = state.cutaway().enabled(part) ? 1 : 0;
            if (fadeTarget[i] != next) {
                fadeFrom[i] = opacity[i];
                fadeTarget[i] = next;
                fadeStart[i] = now;
            }
            if (opacity[i] != next) {
                double f = ITrains3DStageState.ease((now - fadeStart[i]) / 250_000_000.);
                opacity[i] = (float) (fadeFrom[i] + f * (next - fadeFrom[i]));
            }
        }
    }

    /** Keep two composites per frame at rest. Only a side transition needs extra alpha passes. */
    private void drawLayers(Matrix4f transform, boolean exterior, float alpha) {
        if (alpha <= .001f) return;
        CarriageFlowRenderLayer.composite(alpha, () -> {
            for (Part part : PARTS) {
                if (part.exterior() == exterior && opacity[part.ordinal()] >= .999f) drawPart(part, transform);
            }
        });
        for (Part part : PARTS) {
            float value = opacity[part.ordinal()];
            if (part.exterior() != exterior || value <= .001f || value >= .999f) continue;
            if (!body.containsKey(part) && !dynamic.containsKey(part) && !signs.containsKey(part)) continue;
            CarriageFlowRenderLayer.composite(alpha * value, () -> drawPart(part, transform));
        }
    }

    private void drawPart(Part part, Matrix4f transform) {
        var model = body.get(part);
        if (model != null) model.drawNative(transform);
        var wall = panels.get(part);
        if (wall != null) wall.draw(transform);
        var text = signs.get(part);
        if (text != null) text.draw(transform);
        var edit = dynamic.get(part);
        if (edit != null) edit.drawNative(transform);
    }

    private static void drawGuides(Matrix4f view, List<GizmoPrimitive> guides) {
        if (guides.isEmpty()) return;
        try (ByteBufferBuilder memory = new ByteBufferBuilder(2048)) {
            BufferBuilder lines = new BufferBuilder(memory, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            for (GizmoPrimitive guide : guides) {
                Vec a = guide.minOrStart(), b = guide.maxOrEnd();
                int color = guide.argbColor();
                if (guide.kind() == Kind.WIREFRAME_BOX) {
                    Shapes.box(a.x(), a.y(), a.z(), b.x(), b.y(), b.z())
                            .forAllEdges((x0, y0, z0, x1, y1, z1) -> {
                                lines.addVertex(view, (float) x0, (float) y0, (float) z0).setColor(color);
                                lines.addVertex(view, (float) x1, (float) y1, (float) z1).setColor(color);
                            });
                } else {
                    lines.addVertex(view, (float) a.x(), (float) a.y(), (float) a.z()).setColor(color);
                    lines.addVertex(view, (float) b.x(), (float) b.y(), (float) b.z()).setColor(color);
                }
            }
            var mesh = lines.build();
            if (mesh != null) {
                RenderSystem.disableDepthTest();
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                BufferUploader.drawWithShader(mesh);
            }
        }
    }

    @Override public void close() {
        panels.values().forEach(ITrainsWindowPanels::close);
        if (rails != null) rails.close();
        dynamic.values().forEach(CarriageFlowRenderLayer::close);
        signs.values().forEach(ITrainsSignLayer::close);
        body.values().forEach(CarriageFlowRenderLayer::close);
    }
}
