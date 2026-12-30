package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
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
    private CarriageFlowRenderLayer interior, shell, rails;
    private CarriageFlowRenderLayer dynamicInterior, dynamicShell;
    private final ITrainsWindowPanels panels = new ITrainsWindowPanels();
    private final List<StickerEntry> windows;
    private final Map<UUID, WindowMotion> travel = new HashMap<>();
    private long lastSample;
    private ITrainsSignLayer interiorSigns, shellSigns;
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
            interior = CarriageFlowPreview.bakeBodyLayer(world, cells, bogeys, false);
            shell = CarriageFlowPreview.bakeBodyLayer(world, panels.capture(world, cells), bogeys, true);
            interiorSigns = ITrainsSignLayer.bake(state.signageSurfaces(false), origin);
            shellSigns = ITrainsSignLayer.bake(state.signageSurfaces(true), origin);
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
        CarriageFlowRenderLayer nextInterior = ITrainsDynamicLayer.bake(state, false, origin, pendingDecals, draft, panels, travel);
        CarriageFlowRenderLayer nextShell;
        try {
            nextShell = ITrainsDynamicLayer.bake(state, true, origin, pendingDecals, draft, panels, travel);
        } catch (RuntimeException e) {
            nextInterior.close();
            throw e;
        }
        if (dynamicInterior != null) dynamicInterior.close();
        if (dynamicShell != null) dynamicShell.close();
        dynamicInterior = nextInterior;
        dynamicShell = nextShell;
        dynamicRevision = state.dynamicRevision();
        shown = draft;
    }

    void render(GuiGraphics gui, int x, int y, int w, int h, ITrains3DStageState state,
                StageFrame frame, ITrainsCarriagePreview exiting, ITrainsProStage.Draft draft) {
        refreshDynamic(state, draft);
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
        CarriageFlowRenderLayer.composite(pose.opacity(), () -> {
            interior.drawNative(transform);
            interiorSigns.draw(transform);
            if (dynamicInterior != null) dynamicInterior.drawNative(transform);
        });
        float visibility = pose.shellVisibility();
        CarriageFlowRenderLayer.composite(pose.opacity() * visibility, () -> {
            Matrix4f lifted = new Matrix4f(transform)
                    .translate(0, (1 - visibility) * (float) ITrains3DStageState.SHELL_LIFT_HEIGHT, 0);
            shell.drawNative(lifted);
            panels.draw(lifted);
            shellSigns.draw(lifted);
            if (dynamicShell != null) dynamicShell.drawNative(lifted);
        });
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
        panels.close();
        if (rails != null) rails.close();
        if (dynamicShell != null) dynamicShell.close();
        if (dynamicInterior != null) dynamicInterior.close();
        if (shellSigns != null) shellSigns.close();
        if (interiorSigns != null) interiorSigns.close();
        if (shell != null) shell.close();
        if (interior != null) interior.close();
    }
}
