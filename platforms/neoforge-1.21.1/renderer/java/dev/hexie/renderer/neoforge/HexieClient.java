package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.iris.*;
import dev.hexie.renderer.mc.*;
import dev.hexie.renderer.mc.ViewPassOwnership.Pass;
import dev.hexie.renderer.neoforge.text.SignFontProfiles;
import dev.hexie.renderer.neoforge.text.SignTextTextures;
import dev.hexie.renderer.neoforge.text.VectorSurfaceManager;
import dev.hexie.renderer.parse.MeshDiskCache;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import net.minecraft.client.*;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.commands.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import static dev.hexie.renderer.mc.ClientRenderState.*;

public final class HexieClient {
    public static final String VECTOR_SURFACE_PROVIDER_ID = "hexie_vector_surfaces";

    private static HexieClient instance;
    private final PrototypeRenderer backend = new PrototypeRenderer();
    private final VectorSurfaceManager vectorSurfaces = new VectorSurfaceManager();
    private final OpeningCutoutController cutoutController = new OpeningCutoutController();
    private final boolean iris = ModList.get().isLoaded("iris"),
            sodium = ModList.get().isLoaded("sodium"),
            veil = ModList.get().isLoaded("veil");
    private volatile boolean indexedMeshes = sodium || iris;
    private boolean fullGeometry;
    private net.minecraft.client.multiplayer.ClientLevel level;
    private long frame;

    public static synchronized void install(IEventBus bus) {
        if (instance != null) return;
        try {
            instance = new HexieClient(bus);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to initialize built-in HeXie renderer", e);
        }
    }

    public static VectorSurfaceManager vectorSurfaces() {
        HexieClient c = instance;
        return c != null ? c.vectorSurfaces : null;
    }

    public static OpeningCutoutController cutoutController() {
        HexieClient c = instance;
        return c != null ? c.cutoutController : null;
    }

    /** Only replace vanilla clouds in the main view when the full sky pass can draw. */
    public static boolean ownsCloudLayer(LevelRenderer renderer) {
        if (instance == null || instance.level == null || ClientRenderState.demo == null
                || engine().route().tier() != RenderSettings.Tier.FULL || !ForwardLight.isActive()) return false;
        var mc = Minecraft.getInstance();
        return renderer == mc.levelRenderer && instance.level == mc.level
                && mc.level.effects().getClass() == DimensionSpecialEffects.OverworldEffects.class
                && HexiePostProcess.canDrawClouds(mc, engine().settings());
    }

    /** Background model builders read the capabilities determined on the render thread. */
    public static boolean usesIndexedMeshes() {
        HexieClient client = instance;
        return client == null || client.indexedMeshes;
    }

    /** Model baking runs with a current GL context. Background builders only read the result. */
    public static void beginModelBake() {
        HexieClient client = instance;
        if (client == null) return;
        var caps = GL.getCapabilities();
        client.fullGeometry = client.sodium && caps.OpenGL45 && !Minecraft.ON_OSX;
        client.indexedMeshes = client.fullGeometry || (client.iris && caps.OpenGL43);
        StandardGeometry.beginModelBake(client.fullGeometry, client.iris);
    }

    /** Resolve nested draw records on the resource worker. Class literals and getNestMembers
     * do not initialize GL resources or run the classes' static initializers. */
    public static void prepareRenderTypes() {
        for (Class<?> type : new Class<?>[] {HexieClient.class, RendererBackend.class, Pose.class,
                dev.hexie.renderer.Bounds.class, dev.hexie.renderer.StructureRevision.class,
                dev.hexie.renderer.VectorSurfaceSpec.class, VectorSurfaceManager.class,
                StandardGeometry.class, GeometryBounds.class, TextureUploadState.class, PrototypeRenderer.class,
                PanelGlassRenderType.class, PooledMeshArena.class, BlockModelLayers.class,
                HexieRenderEngine.class, dev.hexie.renderer.ImageSource.class, dev.hexie.renderer.PixelImageSource.class,
                dev.hexie.renderer.parse.CompiledMesh.class, SignTextTextures.class, SignFontProfiles.class,
                dev.hexie.renderer.neoforge.text.SignTextRasterizer.class}) {
            type.getNestMembers();
        }
        HexieClient client = instance;
        if (client != null && client.sodium) {
            FullInstancedGeometry.class.getNestMembers();
            InstanceCulling.class.getNestMembers();
            InstanceVisibility.class.getNestMembers();
            if (client.iris) IrisInstancedGeometry.class.getNestMembers();
            StaticBucketBounds.class.getNestMembers();
            WorldLightVolume.class.getNestMembers();
            WorldCasters.class.getNestMembers();
            TerrainShadowCache.class.getNestMembers();
            TerrainShadowBaker.class.getNestMembers();
            ShadowVertexBuffer.class.getNestMembers();
            CameraMotion.class.getNestMembers();
            PointShadowScheduler.class.getNestMembers();
            LampGrid.class.getNestMembers();
            GpuShadowMap.class.getNestMembers();
            ForwardLight.class.getNestMembers();
            ClientRenderState.class.getNestMembers();
        }
    }

    /** Compile shader programs without enumerating historical model files. */
    public static void precompileShaders() {
        Runnable glPrewarm = () -> {
            if (instance != null && instance.fullGeometry) {
                StandardGeometry.prewarmForwardProgram();
                instance.backend.prepareSunPrograms();
            } else if (instance != null && !instance.iris) {
                StandardGeometry.prepareVanillaIndices(1);
            }
            if (!ShaderBinaryCache.isBinaryCacheSupported()) return;
            if (instance != null && instance.fullGeometry) {
                FullInstancedGeometry.prewarm();
                GpuShadowMap.prewarmPrograms();
                HexiePostProcess.prewarmPrograms();
            }
            if (instance != null && instance.iris) IrisInstancedGeometry.prewarm();
            Viewport3DRenderer.prewarm();
            GizmoOverlayRenderer.prewarm();
        };
        if (RenderSystem.isOnRenderThread()) {
            glPrewarm.run();
        } else {
            RenderSystem.recordRenderCall(glPrewarm::run);
        }
    }

    private HexieClient(IEventBus bus) throws IOException {
        Path cacheRoot = FMLPaths.GAMEDIR.get().resolve("hexie_cache");
        ShaderBinaryCache.setCacheDir(cacheRoot.resolve("shaders"));
        MeshDiskCache.setCacheDir(cacheRoot.resolve("models"));

        config = FMLPaths.CONFIGDIR.get().resolve("hexie-render.json");
        demo = new DemoSceneController(backend);
        engine().settings(RenderSettings.load(config));
        OpeningCutoutHost.install(cutoutController);
        ClientRenderState.registerHostProvider(VECTOR_SURFACE_PROVIDER_ID,
                (frameId, partialTick, poses, deforms, lights) -> {
                    if (vectorSurfaces.activeSurfaceCount() > 0) {
                        vectorSurfaces.collectFrame(engine(), poses);
                    }
                });
        if (iris) {
            ClientRenderState.setIrisShaderPackCheck(IrisFrames::isShaderPackActive);
            ClientRenderState.setIrisShadowPassCheck(IrisFrames::inShadow);
            IrisFrames.geometry = (view, pass, camera, matrix) -> draw(view, pass, camera, matrix, IrisFrames.shadowProjection());
            IrisFrames.expectShadow = (view, transparent) -> StandardGeometry.expect(view, true, transparent);
        }
        bus.addListener(this::reload);
        var events = NeoForge.EVENT_BUS;
        events.addListener(this::begin);
        events.addListener(this::stage);
        events.addListener(this::tick);
        events.addListener(this::commands);
        events.addListener(this::onLoggingOut);
        // When the view center jumps, vanilla can replace a storage slot without
        // sending an unload event for its previous chunk. Invalidate on arrival too.
        events.addListener(ChunkEvent.Unload.class, this::invalidateChunkLight);
        events.addListener(ChunkEvent.Load.class, this::invalidateChunkLight);
    }

    private void invalidateChunkLight(ChunkEvent event) {
        if (event.getLevel() instanceof net.minecraft.client.multiplayer.ClientLevel world && world == level) {
            var pos = event.getChunk().getPos();
            ClientRenderState.forgetChunkLight(pos.x, pos.z, world.getMinSection(), world.getMaxSection());
        }
    }

    private void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(SignFontProfiles.INSTANCE);
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            backend.reload();
            StandardGeometry.dispose();
            HexiePostProcess.dispose();
            Viewport3DRenderer.dispose();
            GizmoOverlayRenderer.dispose();
            vectorSurfaces.invalidateUploaded();
            if (iris) IrisFrames.invalidate();
            precompileShaders();
            StandardGeometry.finishModelBake(fullGeometry);
            if (fullGeometry) StandardGeometry.pumpGpuPrewarm(1_500_000L);
        });
    }

    private void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        if (RenderSystem.isOnRenderThread()) {
            clearTransientOnDisconnect();
        } else {
            final var departing = this.level;
            RenderSystem.recordRenderCall(() -> {
                var cur = Minecraft.getInstance().level;
                if (cur == null || cur == departing) clearTransientOnDisconnect();
            });
        }
    }

    /**
     * Explicit disconnect/logout transient teardown on the GL thread:
     * clears runtime demo/surfaces/cutouts, drains removed DynamicTexture VRAM, and releases
     * sign text atlas pages. NEVER clears persistent shader/model/cutout disk caches.
     */
    private void clearTransientOnDisconnect() {
        AttachedText.clear();
        HexieRenderEngine eng = ClientRenderState.demo != null ? engine() : null;
        vectorSurfaces.clear(eng);
        cutoutController.clear();
        if (ClientRenderState.demo != null) {
            demo.clear();
        }
        StandardGeometry.pumpImageUpdates();
        SignTextTextures.clear();
        if (level != null) {
            backend.reload();
            HexiePostProcess.dispose();
            level = null;
        }
    }

    private void tick(ClientTickEvent.Post event) {
        vectorSurfaces.tick20Hz();
        if (Minecraft.getInstance().level != null && !Minecraft.getInstance().isPaused()) demo.tick();
    }

    private void begin(RenderFrameEvent.Pre event) {
        timings.begin(System.nanoTime());
        var mc = Minecraft.getInstance();
        if (frame == 0) maxTextureSize = org.lwjgl.opengl.GL11C.glGetInteger(org.lwjgl.opengl.GL11C.GL_MAX_TEXTURE_SIZE);
        if (level != mc.level) {
            // Never wipe host sections that ChunkEvent.Load already registered for the newly joined level!
            if (mc.level == null) {
                clearTransientOnDisconnect();
            } else if (level != null) {
                // Dimension switch (Lock #2): keep host sections for new dimension, clear ONLY departing
                // dimension's transient surfaces/cutouts, and drain removed image VRAM immediately.
                demo.clearDemoOnly();
                engine().clearGizmoOverlays();
                vectorSurfaces.clear(engine());
                cutoutController.clearWorldOpeningsOnly();
                StandardGeometry.pumpImageUpdates();
                backend.reload();
                HexiePostProcess.dispose();
            } else {
                demo.clearDemoOnly();
            }
            level = mc.level;
        }
        HexiePostProcess.beginFrame();
        boolean full = sodium && GL.getCapabilities().OpenGL45 && !Minecraft.ON_OSX;
        var tier = engine().route().begin(++frame, () -> iris && IrisFrames.sample(), full);
        reason = switch (tier) {
            case BASIC -> Minecraft.ON_OSX ? "macOS OpenGL 4.1 basic tier"
                    : (sodium ? "OpenGL 4.5 unavailable" : "vanilla terrain");
            case IRIS -> "shader pack owns direct light";
            case FULL -> "multi-light full tier";
        };
        terrainBatches = shipBatches = wrapperMismatches = 0;
        long presStart = System.nanoTime();
        AttachedText.beginFrame();
        presentAll(frame, event.getPartialTick().getGameTimeDeltaPartialTick(false));
        timings.presentNs += System.nanoTime() - presStart;
        if (engine().hasPendingImageUpdates()) StandardGeometry.pumpImageUpdates();
        if (tier == RenderSettings.Tier.FULL && level == null) {
            StandardGeometry.pumpGpuPrewarm(1_500_000L);
        }
        var snap = engine().snapshot();
        if (snap == null || snap.sections().isEmpty()) {
            StandardGeometry.releaseEmptyScene();
            backend.volume.clearGroupBounds();
        }
        if (level != null && (snap == null || (snap.sections().isEmpty() && snap.frame().lights().isEmpty()))) {
            if (tier == RenderSettings.Tier.FULL && backend.volume.grid() == null && mc.player != null) {
                backend.volume.prepareInitial(level, new Vec(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ()));
            }
            backend.prepareWorldIfIdle(level, engine().settings());
        }
    }

    private record View(Object renderer, Camera camera, net.minecraft.world.phys.Vec3 origin, Matrix4f matrix, Matrix4f projection) {}

    private void stage(RenderLevelStageEvent event) {
        if (level == null || (iris && IrisFrames.inShadow())) return;
        var s = event.getStage();
        boolean fullActive = engine().route().tier() == RenderSettings.Tier.FULL && ForwardLight.isActive();
        if (s == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            AttachedText.draw(event);
            if (fullActive) {
                HexiePostProcess.captureOpaqueSnapshot(event.getCamera(), event.getModelViewMatrix(),
                        event.getProjectionMatrix(), engine().settings());
            }
            return;
        }
        if (s == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            if (fullActive) {
                HexiePostProcess.applyPostProcess(event.getCamera(), event.getModelViewMatrix(), event.getProjectionMatrix(),
                        engine().settings());
            }
            return;
        }
        boolean hasSections = engine().snapshot() != null && !engine().snapshot().sections().isEmpty();
        if (s == RenderLevelStageEvent.Stage.AFTER_SKY) {
            if (hasSections) {
                var view = new View(event.getLevelRenderer(), event.getCamera(), event.getCamera().getPosition(),
                        new Matrix4f(event.getModelViewMatrix()), new Matrix4f(event.getProjectionMatrix()));
                StandardGeometry.expect(view, false, true);
            }
            return;
        }
        Pass pass;
        if (s == RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS) pass = Pass.SOLID;
        else if (s == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) pass = Pass.CUTOUT;
        else if (s == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) pass = Pass.TRANSLUCENT;
        else return;

        if (hasSections) {
            var view = new View(event.getLevelRenderer(), event.getCamera(), event.getCamera().getPosition(),
                    new Matrix4f(event.getModelViewMatrix()), new Matrix4f(event.getProjectionMatrix()));
            draw(view, pass, event.getCamera(), view.matrix(), view.projection());
        }
        if (pass == Pass.TRANSLUCENT) {
            var overlays = engine().gizmoOverlays();
            if (!overlays.isEmpty()) {
                var snapshot = engine().snapshot();
                var worldPoses = snapshot == null ? null : snapshot.world();
                var camPos = event.getCamera().getPosition();
                // Zero redundant Matrix4f or Vec allocations on AFTER_TRANSLUCENT_BLOCKS
                if (veil && engine().route().tier() == RenderSettings.Tier.IRIS) {
                    PassTarget.standard(() -> GizmoOverlayRenderer.renderWorld(
                            overlays, camPos.x, camPos.y, camPos.z,
                            event.getModelViewMatrix(), event.getProjectionMatrix(), worldPoses));
                } else {
                    GizmoOverlayRenderer.renderWorld(
                            overlays, camPos.x, camPos.y, camPos.z,
                            event.getModelViewMatrix(), event.getProjectionMatrix(), worldPoses);
                }
            }
        }
    }

    private void draw(Object view, Pass pass, Camera camera, Matrix4f matrix, Matrix4f projection) {
        if (engine().snapshot() == null || engine().snapshot().sections().isEmpty()) return;
        Runnable standard = () -> StandardGeometry.draw(view, pass, camera, matrix, projection, backend.volume);
        if (veil && engine().route().tier() == RenderSettings.Tier.IRIS) PassTarget.standard(standard);
        else standard.run();
    }

    private void commands(RegisterClientCommandsEvent event) {
        var root = Commands.literal("hexie_render");
        for (String scene : new String[]{"demo", "corridor"}) root.then(Commands.literal(scene).executes(c -> {
            var player = Minecraft.getInstance().player;
            if (player == null) return 0;
            double yaw = -Math.toRadians(player.getYRot());
            var at = player.position().add(4 * Math.sin(yaw), 0, 4 * Math.cos(yaw));
            demo.start(new Pose(new Vec(at.x, at.y, at.z), 0, Math.sin(yaw / 2), 0, Math.cos(yaw / 2)), scene.equals("corridor"));
            return reply(c.getSource(), scene);
        }));
        root.then(Commands.literal("lights").then(Commands.argument("n", IntegerArgumentType.integer(0, 8192)).executes(c -> {
            demo.lights(IntegerArgumentType.getInteger(c, "n"));
            return reply(c.getSource(), "lights=" + demo.lights());
        })));
        var preset = Commands.literal("preset");
        for (var p : RenderSettings.Preset.values()) preset.then(Commands.literal(p.name().toLowerCase(java.util.Locale.ROOT)).executes(c -> {
            engine().settings(RenderSettings.of(p));
            if (p == RenderSettings.Preset.OFF) ForwardLight.clear();
            save();
            return reply(c.getSource(), "preset=" + p);
        }));
        root.then(preset);
        var setCmd = Commands.literal("set");
        for (var f : RenderSettings.Field.values()) {
            String key = f.name().toLowerCase(java.util.Locale.ROOT);
            setCmd.then(Commands.literal(key).then(Commands.argument("value", IntegerArgumentType.integer(0, 8192)).executes(c -> {
                int v = IntegerArgumentType.getInteger(c, "value");
                engine().settings(engine().settings().with(f, v));
                save();
                return reply(c.getSource(), key + "=" + v);
            })));
        }
        root.then(setCmd);
        root.then(Commands.literal("stats").executes(c -> reply(c.getSource(), stats())));
        root.then(Commands.literal("clear").executes(c -> { demo.clear(); return reply(c.getSource(), "cleared"); }));
        event.getDispatcher().register(root);
    }

    private static int reply(CommandSourceStack source, String text) {
        source.sendSystemMessage(Component.literal("HeXie | " + text));
        return 1;
    }
}
