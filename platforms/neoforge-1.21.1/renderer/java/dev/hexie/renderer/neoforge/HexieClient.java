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
import dev.hexie.renderer.parse.StickerModifiedModelCache;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import net.minecraft.client.*;
import net.minecraft.commands.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;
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

    /**
     * Startup shader-binary &amp; disk-mesh prewarm ONLY:
     * <ul>
     *   <li>Asynchronously prewarms persistent {@code .hxsm} sticker-modified models into RAM;</li>
     *   <li>Pre-compiles and caches shader binaries via {@link ShaderBinaryCache} on the GL thread
     *       with ZERO VAO / FBO / SSBO / {@code fullArena} VRAM allocation (keeps ~17 MB lazy).</li>
     * </ul>
     */
    public static void precompileShaders() {
        dev.hexie.renderer.asset.WarmSession.startAsync();
        Runnable glPrewarm = () -> {
            if (!ShaderBinaryCache.isBinaryCacheSupported()) return;
            StandardGeometry.prewarmForwardProgram();
            FullInstancedGeometry.prewarm();
            IrisInstancedGeometry.prewarm();
            GpuShadowMap.prewarmPrograms();
            HexiePostProcess.prewarmPrograms();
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
        dev.hexie.renderer.asset.ClientAssetCatalog.setRootDir(cacheRoot.resolve("catalog"));
        BlockAtlasSpriteCanonicalizer.install();

        config = FMLPaths.CONFIGDIR.get().resolve("hexie-render.json");
        demo = new DemoSceneController(backend);
        engine().settings(RenderSettings.load(config));
        engine().setOnShaderModeToggle(() -> {
            var mc = Minecraft.getInstance();
            if (mc == null) return;
            PipelineSet.requestModeSwitch(() -> {
                ForwardLight.invalidatePrograms();
                if (mc.gameRenderer instanceof dev.hexie.renderer.neoforge.mixin.GameRendererShaderReloader reloader
                        && mc.getResourceManager() != null) {
                    reloader.hexie$reloadShaders(mc.getResourceManager());
                }
                // Only rebuild chunk renderers when Sodium is present (Sodium recompiles terrain shaders inside allChanged();
                // Vanilla reloads shaders cleanly via GameRendererShaderReloader with zero chunk-mesh rebuild freeze!).
                if (sodium && mc.levelRenderer != null) {
                    mc.levelRenderer.allChanged();
                }
            });
        });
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
    }

    private void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(SignFontProfiles.INSTANCE);
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            BlockAtlasSpriteCanonicalizer.invalidate();
            dev.hexie.renderer.parse.IndexedLodMesh.clearRuntimeCaches();
            backend.reload();
            StandardGeometry.dispose();
            HexiePostProcess.dispose();
            Viewport3DRenderer.dispose();
            GizmoOverlayRenderer.dispose();
            vectorSurfaces.clearResourceCache();
            vectorSurfaces.invalidateUploaded();
            if (iris) IrisFrames.invalidate();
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
     * Explicit disconnect/logout transient teardown on the GL thread (Override #3 / Lock #2):
     * clears runtime demo/surfaces/cutouts, drains removed DynamicTexture VRAM, and releases
     * sign text atlas pages. NEVER clears persistent shader/model/cutout disk caches.
     */
    private void clearTransientOnDisconnect() {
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
            GpuPassProfiler.dispose();
            PipelineSet.dispose();
            GpuBellowsBuffer.clearHost();
            level = null;
        }
    }

    private void tick(ClientTickEvent.Post event) {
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
                dev.hexie.renderer.asset.WarmSession.ensureWarmOnWorldJoin();
            }
            level = mc.level;
        }
        HexiePostProcess.beginFrame();
        PipelineSet.pumpFrameBoundary();
        boolean full = GL.getCapabilities().OpenGL45 && !Minecraft.ON_OSX;
        var tier = engine().route().begin(++frame, () -> iris && IrisFrames.sample(), full);
        GpuPassProfiler.beginFrame(frame);
        reason = switch (tier) {
            case BASIC -> Minecraft.ON_OSX ? "macOS OpenGL 4.1 basic tier"
                    : "OpenGL 4.5 unavailable";
            case IRIS -> "shader pack owns direct light";
            case FULL -> sodium ? "multi-light full tier (Sodium)" : "multi-light full tier (Vanilla)";
        };
        terrainBatches = shipBatches = wrapperMismatches = 0;
        long presStart = System.nanoTime();
        presentAll(frame, event.getPartialTick().getGameTimeDeltaPartialTick(false));
        timings.presentNs += System.nanoTime() - presStart;
        if (engine().hasPendingImageUpdates()) StandardGeometry.pumpImageUpdates();
        var snap = engine().snapshot();
        if (level != null && (snap == null || (snap.sections().isEmpty() && snap.frame().lights().isEmpty()))) {
            backend.prepareWorldIfIdle(level, engine().settings());
        }
    }

    private record View(Object renderer, Camera camera, net.minecraft.world.phys.Vec3 origin, Matrix4f matrix, Matrix4f projection) {}
    private final Matrix4f stageMvScratch = new Matrix4f();
    private final Matrix4f stageProjScratch = new Matrix4f();
    private View cachedStageView;
    private Object cachedStageRenderer;
    private Camera cachedStageCamera;
    private net.minecraft.world.phys.Vec3 cachedStageOrigin;

    private View reuseStageView(RenderLevelStageEvent event) {
        Object renderer = event.getLevelRenderer();
        Camera cam = event.getCamera();
        var origin = cam.getPosition();
        stageMvScratch.set(event.getModelViewMatrix());
        stageProjScratch.set(event.getProjectionMatrix());
        if (cachedStageView == null || cachedStageRenderer != renderer
                || cachedStageCamera != cam || !origin.equals(cachedStageOrigin)) {
            cachedStageRenderer = renderer;
            cachedStageCamera = cam;
            cachedStageOrigin = origin;
            cachedStageView = new View(renderer, cam, origin, stageMvScratch, stageProjScratch);
        }
        return cachedStageView;
    }

    private void stage(RenderLevelStageEvent event) {
        if (level == null || (iris && IrisFrames.inShadow())) return;
        var s = event.getStage();
        boolean fullActive = engine().route().tier() == RenderSettings.Tier.FULL && ForwardLight.isActive();
        if (s == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            if (fullActive && engine().settings().get(RenderSettings.Field.REFLECTION_QUALITY) >= 2) {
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
                StandardGeometry.expect(reuseStageView(event), false, true);
            }
            return;
        }
        Pass pass;
        if (s == RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS) pass = Pass.SOLID;
        else if (s == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) pass = Pass.CUTOUT;
        else if (s == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) pass = Pass.TRANSLUCENT;
        else return;

        if (hasSections) {
            var view = reuseStageView(event);
            draw(view, pass, event.getCamera(), stageMvScratch, stageProjScratch);
        }
        if (pass == Pass.TRANSLUCENT) {
            var overlays = engine().gizmoOverlays();
            if (!overlays.isEmpty()) {
                var camPos = event.getCamera().getPosition();
                // Zero redundant Matrix4f or Vec allocations on AFTER_TRANSLUCENT_BLOCKS
                if (veil && engine().route().tier() == RenderSettings.Tier.IRIS) {
                    PassTarget.standard(() -> GizmoOverlayRenderer.renderWorld(
                            overlays, camPos.x, camPos.y, camPos.z,
                            event.getModelViewMatrix(), event.getProjectionMatrix()));
                } else {
                    GizmoOverlayRenderer.renderWorld(
                            overlays, camPos.x, camPos.y, camPos.z,
                            event.getModelViewMatrix(), event.getProjectionMatrix());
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
