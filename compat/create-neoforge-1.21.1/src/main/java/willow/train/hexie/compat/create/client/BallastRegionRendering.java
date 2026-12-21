package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import static willow.train.hexie.compat.create.client.BallastBufferDrawing.modelView;
import static willow.train.hexie.compat.create.client.BallastCurveBuffers.Entry;
import static willow.train.hexie.compat.create.client.BallastCurveBuffers.REGIONS;
import static willow.train.hexie.compat.create.client.BallastCurveBuffers.cachedLevel;
import static willow.train.hexie.compat.create.client.BallastCurveBuffers.pending;
import static willow.train.hexie.compat.create.client.BallastCurveBuffers.prepare;
import static willow.train.hexie.compat.create.client.BallastCurveBuffers.ready;
import static willow.train.hexie.compat.create.client.BallastCurveBuffers.refreshQueue;
import static willow.train.hexie.compat.create.client.BallastCurveBuffers.visuals;

/** Manages visibility-culled curved bed mesh building and region fallback drawing. */
public final class BallastRegionRendering {
    private static final long BUILD_BUDGET_NS = 2_000_000L;
    private static final long VIEW_INTERVAL_NS = 50_000_000L;
    private static final long FLYWHEEL_INTERVAL_NS = 400_000_000L;
    static Vec3 lastCamera;
    private static final Quaternionf lastRotation = new Quaternionf();
    private static final Matrix4f lastProjection = new Matrix4f();
    private static double lastRange;
    static long nextViewCheck;

    private BallastRegionRendering() {}

    static long regionKey(int sx, int sy, int sz) {
        return SectionPos.asLong(sx >> 1, sy >> 1, sz >> 1);
    }

    static int lightBit(int sx, int sy, int sz) {
        return 1 << ((sx & 1) | (sy & 1) << 1 | (sz & 1) << 2);
    }

    public static void lightChanged(ClientLevel level, SectionPos pos) {
        if (level != cachedLevel || REGIONS.isEmpty()) {
            return;
        }
        var region = REGIONS.get(regionKey(pos.x(), pos.y(), pos.z()));
        if (region != null) {
            int bit = lightBit(pos.x(), pos.y(), pos.z());
            region.dirtyLights.getAndUpdate(mask -> mask | bit);
        }
    }

    static void renderWorld(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
        prepare();
        var mc = Minecraft.getInstance();
        if (cachedLevel == null || mc.level != cachedLevel || pending.isEmpty() && REGIONS.isEmpty()) return;

        double range = Math.min(192, mc.options.getEffectiveRenderDistance() * 16.0);
        var camera = event.getCamera().getPosition();
        boolean flywheel = visuals != null;
        if (!pending.isEmpty()) buildVisible(event, camera, range, flywheel);
        if (!flywheel && !REGIONS.isEmpty()) drawRegions(event, camera, range * range);
    }

    private static boolean refreshNeeded(RenderLevelStageEvent event, Vec3 camera, double range, boolean flywheel, long now) {
        if (lastCamera == null || lastRange != range) return true;
        if (refreshQueue && (!flywheel || pending.size() >= 64)) return true;
        if (now - nextViewCheck < 0) return false;
        if (refreshQueue || !lastCamera.equals(camera)) return true;
        // Flywheel handles rotation and frustum changes itself. Even a small translation
        // can bring a pending curve into range, so do not require a full chunk of travel.
        return !flywheel && (!lastRotation.equals(event.getCamera().rotation())
                || !lastProjection.equals(event.getProjectionMatrix()));
    }

    private static boolean inView(RenderLevelStageEvent event, AABB bounds, Vec3 camera, double rangeSq, boolean flywheel) {
        return bounds.distanceToSqr(camera) <= rangeSq && (flywheel || event.getFrustum().isVisible(bounds));
    }

    private static void buildVisible(RenderLevelStageEvent event, Vec3 camera, double range, boolean flywheel) {
        long now = System.nanoTime();
        double rangeSq = range * range;
        if (refreshNeeded(event, camera, range, flywheel, now)) {
            refreshQueue = false;
            lastCamera = camera;
            lastRange = range;
            nextViewCheck = now + (flywheel ? FLYWHEEL_INTERVAL_NS : VIEW_INTERVAL_NS);
            if (!flywheel) {
                lastRotation.set(event.getCamera().rotation());
                lastProjection.set(event.getProjectionMatrix());
            }
            var visible = new ArrayList<Entry>();
            for (var entry : pending) {
                if (inView(event, entry.bounds, camera, rangeSq, flywheel)) visible.add(entry);
            }
            visible.sort(Comparator.comparingDouble(entry -> entry.bounds.distanceToSqr(camera)));
            ready.clear();
            ready.addAll(visible);
        }

        if (ready.isEmpty()) return;
        long start = System.nanoTime();
        while (!ready.isEmpty()) {
            var entry = ready.removeFirst();
            if (!inView(event, entry.bounds, camera, rangeSq, flywheel)) {
                refreshQueue = true;
                continue;
            }
            if (!pending.remove(entry)) continue;
            entry.build(cachedLevel);
            if (System.nanoTime() - start >= BUILD_BUDGET_NS) break;
        }
    }

    private static void drawRegions(RenderLevelStageEvent event, Vec3 camera, double rangeSq) {
        try (var pass = new RegionPass()) {
            for (var region : REGIONS.values()) {
                if (inView(event, region.bounds, camera, rangeSq, false)) pass.draw(region, event, camera);
            }
        }
    }

    /** Bind the layer lazily and reuse its shader and texture between visible regions. */
    private static final class RegionPass implements AutoCloseable {
        private final RenderType layer = RenderType.cutoutMipped();
        private final int previousTexture = RenderSystem.getShaderTexture(0);
        private ResourceLocation boundTexture;
        private ShaderInstance shader;
        private boolean drawing;

        void draw(Region region, RenderLevelStageEvent event, Vec3 camera) {
            if (!drawing) {
                layer.setupRenderState();
                drawing = true;
                shader = Objects.requireNonNull(RenderSystem.getShader());
            }
            float x = (float) (region.origin.getX() - camera.x);
            float y = (float) (region.origin.getY() - camera.y);
            float z = (float) (region.origin.getZ() - camera.z);
            var view = event.getModelViewMatrix();
            if (shader.CHUNK_OFFSET != null) shader.CHUNK_OFFSET.set(x, y, z);
            else view = modelView(view, x, y, z);

            int lights = region.dirtyLights.getAndSet(0);
            boolean updateShader = true;
            for (var batch : region.batches.values()) {
                if (!batch.texture.equals(boundTexture)) {
                    boundTexture = batch.texture;
                    RenderSystem.setShaderTexture(0, boundTexture);
                    updateShader = true;
                }
                if (updateShader) {
                    shader.setDefaultUniforms(VertexFormat.Mode.QUADS, view, event.getProjectionMatrix(),
                            Minecraft.getInstance().getWindow());
                    shader.apply();
                    updateShader = false;
                }
                batch.draw(cachedLevel, lights);
            }
        }

        @Override public void close() {
            if (!drawing) return;
            if (shader != null) {
                if (shader.CHUNK_OFFSET != null) shader.CHUNK_OFFSET.set(0f, 0f, 0f);
                shader.clear();
            }
            VertexBuffer.unbind();
            layer.clearRenderState();
            RenderSystem.setShaderTexture(0, previousTexture);
        }
    }

    record MaterialKey(BlockState texture, boolean slab) {}

    static final class Region {
        final BlockPos origin;
        final AABB bounds;
        final Map<MaterialKey, CurveBedBatch> batches = new HashMap<>();
        final AtomicInteger dirtyLights = new AtomicInteger();

        Region(long key) {
            origin = new BlockPos(SectionPos.x(key) << 5, SectionPos.y(key) << 5, SectionPos.z(key) << 5);
            bounds = new AABB(Vec3.atLowerCornerOf(origin), Vec3.atLowerCornerOf(origin.offset(32, 32, 32)))
                    .inflate(6);
        }
    }
}
