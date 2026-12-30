package willow.train.hexie.mc.neoforge1211.flow;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.*;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.asset.CustomClientAssetManager;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchColliderBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchColliderBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.custom.client.LuggageRackRenderer;
import willow.train.hexie.mc.neoforge1211.custom.client.LuggageRackVisual;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.ProceduralMeshSpec;

/** Cached native material batches and initial-frame block entities in an isolated preview world. */
public final class CarriageFlowPreview implements AutoCloseable {
    public static ShaderInstance shader;

    private static final ResourceLocation WHITE_TEX_ID =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "dynamic/flow_solid_white");
    private static final Map<String, ResourceLocation> DYNAMIC_TEXTURES = new HashMap<>();
    private static boolean whiteTextureRegistered;

    private record MeshPickTarget(
            CarriageFlowAssets.Cell cell,
            BlockPos origin,
            AABB worldBounds,
            VoxelShape outline,
            PickGeometry geometry
    ) {}

    private final CarriageFlowAssets.Model model;
    private final CarriagePreviewWorld world;
    private final Map<BlockPos, CarriageFlowAssets.Cell> cellByPos;
    private final List<MeshPickTarget> meshPickTargets;
    private final CarriageFlowRenderLayer shell;
    private final CarriageFlowRenderLayer interior;
    private RailStrip rails;

    public CarriageFlowPreview(CarriageFlowAssets.Model model) {
        this(model, new PickGeometryPool());
    }

    CarriageFlowPreview(CarriageFlowAssets.Model model, PickGeometryPool geometry) {
        this(new Bake(model, geometry, null).finish());
    }

    private CarriageFlowPreview(Bake bake) {
        model = bake.model;
        world = bake.world;
        cellByPos = bake.cellByPos;
        meshPickTargets = bake.meshPickTargets;
        interior = bake.interior;
        shell = bake.shell;
        rails = bake.rails;
        bake.transferred = true;
    }

    /** Only a completed bake can become a preview. All block, renderer and GL calls stay
     * on the client thread. A cancelled build owns its native memory until close(). */
    static final class Bake implements AutoCloseable {
        private final CarriageFlowAssets.Model model;
        private final PickGeometryPool geometry;
        private final CarriagePreviewWorld world;
        private final Map<BlockPos, CarriageFlowAssets.Cell> cellByPos = new HashMap<>();
        private final List<MeshPickTarget> meshPickTargets = new ArrayList<>();
        private final BiConsumer<CarriageFlowAssets.Cell, ProceduralMeshSpec> picks;
        private int blocks, entities;
        private BodyBake layer;
        private CarriageFlowRenderLayer interior, shell;
        private RailStrip rails;
        private boolean transferred;

        private final CarriageFlowRenderLayer.Staging staging;

        Bake(CarriageFlowAssets.Model model, PickGeometryPool geometry, @Nullable CarriageFlowRenderLayer.Staging staging) {
            this.staging = staging;
            this.model = model;
            this.geometry = geometry;
            world = new CarriagePreviewWorld(Minecraft.getInstance().level, model.height());
            picks = (cell, mesh) -> {
                if (!mesh.triangles().isEmpty()) {
                    recordMeshPickTarget(meshPickTargets, cell, geometry.get(mesh.triangles()));
                }
            };
        }

        boolean advance(long deadline) {
            List<CarriageFlowAssets.Cell> cells = model.cells();
            while (blocks < cells.size()) {
                var cell = cells.get(blocks++);
                world.setBlock(cell.pos(), cell.state(), 0);
                if ((blocks & 15) == 0 && System.nanoTime() >= deadline) return false;
            }
            while (entities < cells.size()) {
                var cell = cells.get(entities++);
                if (cell.state().getBlock() instanceof EntityBlock factory) {
                    BlockEntity entity = factory.newBlockEntity(cell.pos(), cell.state());
                    if (entity != null) {
                        entity.setLevel(world);
                        if (cell.data() != null) entity.loadWithComponents(cell.data().copy(), world.registryAccess());
                        world.setBlockEntity(entity);
                    }
                    if (System.nanoTime() >= deadline) return false;
                }
            }
            while (shell == null) {
                boolean exterior = interior != null;
                if (layer == null) layer = new BodyBake(world, cells,
                        exterior ? List.of() : CrhBlueprintFlowAdapter.attachedBogeysFor(model.id()),
                        exterior, model.track(), picks, staging);
                if (!layer.advance(deadline)) return false;
                if (exterior) shell = layer.buffers.upload();
                else interior = layer.buffers.upload();
                layer.close();
                layer = null;
                if (System.nanoTime() >= deadline) return false;
            }
            if (rails == null) rails = geometry.acquireRails(model.track(), model.trackModel());
            return true;
        }

        private Bake finish() {
            try {
                advance(Long.MAX_VALUE);
                return this;
            } catch (RuntimeException | Error e) {
                close();
                throw e;
            }
        }

        CarriageFlowPreview take() {
            if (transferred || rails == null) throw new IllegalStateException("Incomplete preview");
            return new CarriageFlowPreview(this);
        }

        @Override public void close() {
            if (transferred) return;
            transferred = true;
            if (layer != null) layer.close();
            if (rails != null) rails.release();
            if (shell != null) shell.close();
            if (interior != null) interior.close();
            world.clear();
        }
    }

    private static CarriageFlowRenderLayer bakeTrackLayer(BlockState track, @Nullable ModelResourceLocation trackModel) {
        return CarriageFlowRenderLayer.capture(buffers -> {
            PoseStack pose = new PoseStack();
            for (int z = -64; z < 64; z++) {
                pose.pushPose();
                pose.translate(-.5, 0, z);
                if (trackModel != null) {
                    CarriageFlowModels.draw(trackModel, track, pose, buffers);
                } else {
                    Minecraft.getInstance().getBlockRenderer().renderSingleBlock(track, pose, buffers,
                            LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
                }
                pose.popPose();
            }
        });
    }

    public void renderRails(Matrix4f trackOrigin, int copies) {
        CarriageFlowRenderLayer.composite(1, () -> {
            for (int i = -copies; i <= copies; i++)
                rails.layer.drawNative(new Matrix4f(trackOrigin).translate(0, 0, i * 128));
        });
    }

    /** The supplied cells and bogey anchors use the same coordinates as the populated preview world. */
    public static CarriageFlowRenderLayer bakeBodyLayer(
            CarriagePreviewWorld world, List<CarriageFlowAssets.Cell> cells,
            List<BogeyAttachmentPayload> attachedBogeys, boolean exterior) {
        try (var bake = new BodyBake(world, cells, attachedBogeys, exterior, Blocks.RAIL.defaultBlockState(), null, null)) {
            bake.advance(Long.MAX_VALUE);
            return bake.buffers.upload();
        }
    }

    /** Previews can partition shell vertices while retaining the normal model and entity renderers. */
    public static void emitShell(CarriagePreviewWorld world, List<CarriageFlowAssets.Cell> cells,
                                 MultiBufferSource destination) {
        try (var bake = new BodyBake(world, cells, List.of(), true, Blocks.RAIL.defaultBlockState(), null, null)) {
            bake.advance(Long.MAX_VALUE, destination);
        }
    }

    private static final class BodyBake implements AutoCloseable {
        private final CarriagePreviewWorld world;
        private final List<CarriageFlowAssets.Cell> cells;
        private final List<BogeyAttachmentPayload> attachments;
        private final boolean exterior;
        private final BlockState fallbackTrack;
        private final BiConsumer<CarriageFlowAssets.Cell, ProceduralMeshSpec> pickTargets;
        private final CarriageFlowRenderLayer.Capture buffers;
        private final PoseStack pose = new PoseStack();
        private final Map<Cell, BlockStateData> animated = new LinkedHashMap<>();
        private int index, bogey;
        private boolean renderedAnimated;

        BodyBake(CarriagePreviewWorld world, List<CarriageFlowAssets.Cell> cells,
                List<BogeyAttachmentPayload> attachments, boolean exterior,
                BlockState fallbackTrack, @Nullable BiConsumer<CarriageFlowAssets.Cell, ProceduralMeshSpec> pickTargets,
                @Nullable CarriageFlowRenderLayer.Staging staging) {
            buffers = new CarriageFlowRenderLayer.Capture(staging);
            this.world = world;
            this.cells = cells;
            this.attachments = attachments;
            this.exterior = exterior;
            this.fallbackTrack = fallbackTrack;
            this.pickTargets = pickTargets;
        }

        boolean advance(long deadline) {
            return advance(deadline, buffers);
        }

        private boolean advance(long deadline, MultiBufferSource buffers) {
            Minecraft mc = Minecraft.getInstance();
            while (index < cells.size()) {
                var cell = cells.get(index++);
                if (cell.shell() != exterior) continue;
                pose.pushPose();
                pose.translate(cell.pos().getX(), cell.pos().getY(), cell.pos().getZ());
                var entity = world.getBlockEntity(cell.pos());
                boolean realBogey = CarriageFlowModels.isRealBogey(cell.state(), entity);
                // Capture the model and block entity once, in the same material cache.
                if (cell.state().getRenderShape() == net.minecraft.world.level.block.RenderShape.MODEL) {
                    var baked = mc.getBlockRenderer().getBlockModel(cell.state());
                    var data = baked.getModelData(world, cell.pos(), cell.state(), world.getModelData(cell.pos()));
                    var random = net.minecraft.util.RandomSource.create(cell.state().getSeed(cell.pos()));
                    for (RenderType type : baked.getRenderTypes(cell.state(), random, data)) {
                        mc.getBlockRenderer().renderBatched(cell.state(), cell.pos(), world, pose,
                                buffers.getBuffer(type), false, random, data, type);
                    }
                }
                if (!cell.state().getFluidState().isEmpty()) {
                    VertexConsumer fluid = buffers.getBuffer(ItemBlockRenderTypes.getRenderLayer(cell.state().getFluidState()));
                    mc.getBlockRenderer().renderLiquid(cell.pos(), world,
                            new FluidOffset(fluid, cell.pos()), cell.state(), cell.state().getFluidState());
                }
                var animatedState = CarriageFlowModels.animatedState(cell);
                if (animatedState != null) {
                    // HeXie supplies these parts outside the vanilla block entity dispatcher.
                    animated.put(NeoForgeLevelBlockSpace.toCell(cell.pos()), animatedState);
                } else if (realBogey) CarriageFlowModels.renderRealBogey(cell, entity, pose, buffers);
                else if (entity != null && renderCustomProceduralBlockEntity(cell, entity, pose, buffers, pickTargets)) {
                    // Rendered via HeXie procedural mesh pipeline (ModelWorkbench / FreePaint)
                } else if (entity != null) renderEntity(entity, pose, buffers);
                else if (cell.state().getRenderShape() == net.minecraft.world.level.block.RenderShape.ENTITYBLOCK_ANIMATED)
                    mc.getBlockRenderer().renderSingleBlock(cell.state(), pose, buffers,
                            LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
                pose.popPose();
                if (System.nanoTime() >= deadline) return false;
            }
            if (!renderedAnimated) {
                CarriageFlowModels.renderAnimatedParts(animated, world.getGameTime(), pose, buffers);
                renderedAnimated = true;
                if (System.nanoTime() >= deadline) return false;
            }
            while (!exterior && bogey < attachments.size()) {
                var bp = attachments.get(bogey++);
                BlockPos anchorPos = new BlockPos(bp.anchorCell().x(), bp.anchorCell().y(), bp.anchorCell().z());
                BlockState anchor = world.getBlockState(anchorPos);
                if (CarriageFlowModels.isRealBogey(anchor, world.getBlockEntity(anchorPos))) {
                    continue;
                }
                pose.pushPose();
                pose.translate(anchorPos.getX(), anchorPos.getY(), anchorPos.getZ());
                CarriageFlowModels.renderAttachedBogey(bp, anchor.isAir() ? fallbackTrack : anchor, pose, buffers);
                pose.popPose();
                if (System.nanoTime() >= deadline) return false;
            }
            return true;
        }

        @Override public void close() {
            buffers.close();
        }
    }

    private static boolean renderCustomProceduralBlockEntity(
            CarriageFlowAssets.Cell cell, BlockEntity entity, PoseStack pose, MultiBufferSource buffers,
            @Nullable BiConsumer<CarriageFlowAssets.Cell, ProceduralMeshSpec> pickTargets) {
        if (entity instanceof FreePlaceBlockEntity rack && rack.config().model() == FreePlaceModel.LUGGAGE_RACK) {
            var local = CustomSceneEmitter.computeFreePlacePose(new Cell(0, 0, 0), rack.config());
            pose.pushPose();
            try {
                pose.mulPose(CarriageFlowModels.toJoml(local.toMat4()));
                LuggageRackVisual.draw(rack.config().rackProfile(), pose, buffers,
                        LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                LuggageRackRenderer.renderContents(rack.rackData(), pose, buffers, LightTexture.FULL_BRIGHT,
                        Minecraft.getInstance().level);
            } finally {
                pose.popPose();
            }
            return true;
        }
        if (entity instanceof ModelWorkbenchBlockEntity wb) {
            CustomClientAssetManager assets = CustomClientAssetCache.manager();
            ProceduralMeshSpec mesh = CustomSceneEmitter.buildWorkbenchMesh(
                    "flow_wb_" + cell.pos().asLong(),
                    1L,
                    wb.config(),
                    wb.isDoorOpen() ? 1.0f : 0.0f,
                    assets::meshForHash,
                    h -> assets.rgbaForHash(h) != null);
            if (!mesh.isEmpty()) {
                emitProceduralMesh(mesh, pose, buffers);
                if (pickTargets != null) pickTargets.accept(cell, mesh);
            }
            return true;
        }
        if (entity instanceof FreePaintPanelBlockEntity fp) {
            CustomClientAssetManager assets = CustomClientAssetCache.manager();
            Face facing = NeoForgeLevelBlockSpace.toFace(cell.state().getValue(FreePaintPanelBlock.FACING));
            ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintPanelMesh(
                    "flow_fp_" + cell.pos().asLong(),
                    1L,
                    0.0, 0.0, 0.0,
                    facing,
                    fp.config(),
                    h -> assets.rgbaForHash(h) != null);
            if (!mesh.isEmpty()) {
                emitProceduralMesh(mesh, pose, buffers);
            }
            return true;
        }
        if (entity instanceof FreePaintRoofBlockEntity fr) {
            CustomClientAssetManager assets = CustomClientAssetCache.manager();
            Face facing = NeoForgeLevelBlockSpace.toFace(cell.state().getValue(FreePaintRoofBlock.FACING));
            boolean open = cell.state().hasProperty(FreePaintRoofBlock.OPEN)
                    && cell.state().getValue(FreePaintRoofBlock.OPEN);
            ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintRoofMesh(
                    "flow_fr_" + cell.pos().asLong(),
                    1L,
                    0.0, 0.0, 0.0,
                    facing,
                    fr.config(),
                    open,
                    h -> assets.rgbaForHash(h) != null);
            if (!mesh.isEmpty()) {
                emitProceduralMesh(mesh, pose, buffers);
            }
            return true;
        }
        if (entity instanceof FreePaintOmniBlockEntity fo) {
            CustomClientAssetManager assets = CustomClientAssetCache.manager();
            Face facing = NeoForgeLevelBlockSpace.toFace(cell.state().getValue(FreePaintOmniBlock.FACING));
            ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintOmniMesh(
                    "flow_fo_" + cell.pos().asLong(),
                    1L,
                    0.0, 0.0, 0.0,
                    facing,
                    fo.config(),
                    h -> assets.rgbaForHash(h) != null);
            if (!mesh.isEmpty()) {
                emitProceduralMesh(mesh, pose, buffers);
            }
            return true;
        }
        return false;
    }

    /** Rail geometry is shared across live previews. The last owner frees its GPU buffers. */
    // A batch of previews uses the same 128 track segments. Leases can close in any order
    // as creative tabs and the blueprint LRU drop their individual carriages.
    private record RailKey(BlockState state, @Nullable ModelResourceLocation model) {}
    private static final class RailStrip {
        final CarriageFlowRenderLayer layer;
        final PickGeometryPool owner;
        final RailKey key;
        int users;

        RailStrip(PickGeometryPool owner, RailKey key) {
            this.owner = owner;
            this.key = key;
            layer = bakeTrackLayer(key.state(), key.model());
        }

        void release() {
            if (--users == 0) {
                owner.rails.remove(key, this);
                layer.close();
            }
        }
    }

    static final class PickGeometryPool {
        private final Map<RailKey, RailStrip> rails = new HashMap<>();

        private RailStrip acquireRails(BlockState state, @Nullable ModelResourceLocation model) {
            var key = new RailKey(state, model);
            RailStrip strip = rails.get(key);
            if (strip == null) {
                strip = new RailStrip(this, key);
                rails.put(key, strip);
            }
            strip.users++;
            return strip;
        }

        private record Key(int count, double ax, double ay, double az, double cx, double cy, double cz) {}
        // Real pick targets keep the arrays alive. The lookup itself must not keep models
        // in memory when the last preview is evicted.
        private final LinkedHashMap<Key, WeakReference<PickGeometry>> bySample =
                new LinkedHashMap<>(64, .75f, true);

        void clear() {
            rails.clear();
            bySample.clear();
        }

        PickGeometry get(List<ProceduralMeshSpec.Tri> triangles) {
            var first = triangles.getFirst();
            var last = triangles.getLast();
            var key = new Key(triangles.size(), first.ax(), first.ay(), first.az(), last.cx(), last.cy(), last.cz());
            var ref = bySample.get(key);
            PickGeometry candidate = ref == null ? null : ref.get();
            // A sample only selects a candidate. A different pose or a partially loaded mesh must never alias it.
            if (candidate != null && candidate.matches(triangles)) return candidate;
            PickGeometry geometry = packPickGeometry(triangles);
            bySample.put(key, new WeakReference<>(geometry));
            if (bySample.size() > 512) bySample.pollFirstEntry();
            return geometry;
        }
    }

    private record PickGeometry(AABB bounds, double[] vertices) {
        boolean matches(List<ProceduralMeshSpec.Tri> triangles) {
            int i = 0;
            for (var t : triangles) {
                if (vertices[i++] != t.ax() || vertices[i++] != t.ay() || vertices[i++] != t.az()
                        || vertices[i++] != t.bx() || vertices[i++] != t.by() || vertices[i++] != t.bz()
                        || vertices[i++] != t.cx() || vertices[i++] != t.cy() || vertices[i++] != t.cz()) return false;
            }
            return true;
        }
    }

    private static PickGeometry packPickGeometry(List<ProceduralMeshSpec.Tri> triangles) {
        double[] vertices = new double[Math.multiplyExact(triangles.size(), 9)];
        int i = 0;
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (var tri : triangles) {
            vertices[i++] = tri.ax(); vertices[i++] = tri.ay(); vertices[i++] = tri.az();
            vertices[i++] = tri.bx(); vertices[i++] = tri.by(); vertices[i++] = tri.bz();
            vertices[i++] = tri.cx(); vertices[i++] = tri.cy(); vertices[i++] = tri.cz();
            minX = Math.min(minX, Math.min(tri.ax(), Math.min(tri.bx(), tri.cx())));
            minY = Math.min(minY, Math.min(tri.ay(), Math.min(tri.by(), tri.cy())));
            minZ = Math.min(minZ, Math.min(tri.az(), Math.min(tri.bz(), tri.cz())));
            maxX = Math.max(maxX, Math.max(tri.ax(), Math.max(tri.bx(), tri.cx())));
            maxY = Math.max(maxY, Math.max(tri.ay(), Math.max(tri.by(), tri.cy())));
            maxZ = Math.max(maxZ, Math.max(tri.az(), Math.max(tri.bz(), tri.cz())));
        }
        return new PickGeometry(new AABB(minX, minY, minZ,
                Math.max(maxX, minX + 1e-3), Math.max(maxY, minY + 1e-3), Math.max(maxZ, minZ + 1e-3)), vertices);
    }

    private static void recordMeshPickTarget(List<MeshPickTarget> meshPickTargets,
            CarriageFlowAssets.Cell cell, PickGeometry geometry) {
        if (!Double.isFinite(geometry.bounds().minX)) return;
        BlockPos origin = cell.pos().immutable();
        AABB worldBounds = geometry.bounds().move(origin);
        meshPickTargets.add(new MeshPickTarget(
                cell, origin, worldBounds, Shapes.create(worldBounds), geometry));
    }

    private static void emitProceduralMesh(ProceduralMeshSpec mesh, PoseStack pose, MultiBufferSource buffers) {
        PoseStack.Pose poseEntry = pose.last();
        // Emit opaque/cutout triangles first, translucent second, so glass renders over interior geometry.
        for (int pass = 0; pass < 2; pass++) {
            boolean translucentPass = pass == 1;
            String material = null;
            VertexConsumer vc = null;
            for (ProceduralMeshSpec.Tri tri : mesh.triangles()) {
                if (tri.translucent() != translucentPass) {
                    continue;
                }
                if (!tri.materialId().equals(material)) {
                    material = tri.materialId();
                    ResourceLocation texLoc = resolveMaterialTexture(material);
                    vc = buffers.getBuffer(translucentPass
                            ? RenderType.entityTranslucent(texLoc)
                            : RenderType.entityCutoutNoCull(texLoc));
                }
                int a = (tri.argb() >>> 24) & 0xFF;
                int r = (tri.argb() >>> 16) & 0xFF;
                int g = (tri.argb() >>> 8) & 0xFF;
                int b = tri.argb() & 0xFF;
                float fnx = (float) tri.anx(), fny = (float) tri.any(), fnz = (float) tri.anz();
                if (fnx * fnx + fny * fny + fnz * fnz < 1e-8f) {
                    double ux = tri.bx() - tri.ax(), uy = tri.by() - tri.ay(), uz = tri.bz() - tri.az();
                    double vx = tri.cx() - tri.ax(), vy = tri.cy() - tri.ay(), vz = tri.cz() - tri.az();
                    double cx = uy * vz - uz * vy, cy = uz * vx - ux * vz, cz = ux * vy - uy * vx;
                    double len = Math.sqrt(cx * cx + cy * cy + cz * cz);
                    if (len > 1e-8) {
                        fnx = (float) (cx / len);
                        fny = (float) (cy / len);
                        fnz = (float) (cz / len);
                    } else {
                        fnx = 0f; fny = 1f; fnz = 0f;
                    }
                }
                emitQuadVertex(vc, poseEntry, tri.ax(), tri.ay(), tri.az(),
                        safeNormal(tri.anx(), fnx), safeNormal(tri.any(), fny), safeNormal(tri.anz(), fnz),
                        tri.au(), tri.av(), r, g, b, a);
                emitQuadVertex(vc, poseEntry, tri.bx(), tri.by(), tri.bz(),
                        safeNormal(tri.bnx(), fnx), safeNormal(tri.bny(), fny), safeNormal(tri.bnz(), fnz),
                        tri.bu(), tri.bv(), r, g, b, a);
                emitQuadVertex(vc, poseEntry, tri.cx(), tri.cy(), tri.cz(),
                        safeNormal(tri.cnx(), fnx), safeNormal(tri.cny(), fny), safeNormal(tri.cnz(), fnz),
                        tri.cu(), tri.cv(), r, g, b, a);
                emitQuadVertex(vc, poseEntry, tri.cx(), tri.cy(), tri.cz(),
                        safeNormal(tri.cnx(), fnx), safeNormal(tri.cny(), fny), safeNormal(tri.cnz(), fnz),
                        tri.cu(), tri.cv(), r, g, b, a);
            }
        }
    }

    private static float safeNormal(double n, float fallback) {
        return Double.isFinite(n) && Math.abs(n) > 1e-6 ? (float) n : fallback;
    }

    private static void emitQuadVertex(
            VertexConsumer vc, PoseStack.Pose poseEntry,
            double x, double y, double z,
            float nx, float ny, float nz,
            double u, double v,
            int r, int g, int b, int a) {
        vc.addVertex(poseEntry.pose(), (float) x, (float) y, (float) z)
                .setColor(r, g, b, a)
                .setUv((float) u, (float) v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT)
                .setNormal(poseEntry, nx, ny, nz);
    }

    record MaterialTextureRef(Kind kind, String key, boolean translucent) {
        enum Kind { SOLID, WORKBENCH_SMOOTH, PAINT_HASH, BUILTIN }
    }

    static MaterialTextureRef parseMaterialTextureRef(@Nullable String materialId) {
        if (materialId == null || materialId.isEmpty() || "solid".equals(materialId)) {
            return new MaterialTextureRef(MaterialTextureRef.Kind.SOLID, "solid", false);
        }
        String base = materialId;
        if (base.endsWith(":translucent")) {
            base = base.substring(0, base.length() - ":translucent".length());
        } else if (base.endsWith(":cutout")) {
            base = base.substring(0, base.length() - ":cutout".length());
        }
        if (base.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX)) {
            String hash = base.substring(CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX.length());
            return new MaterialTextureRef(MaterialTextureRef.Kind.WORKBENCH_SMOOTH, hash, true);
        }
        if (base.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX)) {
            String hash = base.substring(CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX.length());
            return new MaterialTextureRef(MaterialTextureRef.Kind.WORKBENCH_SMOOTH, hash, false);
        }
        if (base.startsWith("paint:builtin_")) {
            return new MaterialTextureRef(MaterialTextureRef.Kind.BUILTIN, base, false);
        }
        if (base.startsWith("paint:")) {
            String hash = base.substring("paint:".length());
            return new MaterialTextureRef(MaterialTextureRef.Kind.PAINT_HASH, hash, false);
        }
        return new MaterialTextureRef(MaterialTextureRef.Kind.SOLID, "solid", false);
    }

    public static ResourceLocation resolveMaterialTexture(@Nullable String materialId) {
        MaterialTextureRef ref = parseMaterialTextureRef(materialId);
        if (ref.kind() == MaterialTextureRef.Kind.SOLID || ref.key().isEmpty()) {
            return ensureWhiteTexture();
        }
        String cacheKey = switch (ref.kind()) {
            case WORKBENCH_SMOOTH -> (ref.translucent() ? "sm_tr_" : "sm_") + ref.key().toLowerCase(Locale.ROOT);
            case PAINT_HASH -> "p_" + ref.key().toLowerCase(Locale.ROOT);
            case BUILTIN -> "bi_" + ref.key().substring("paint:".length()).toLowerCase(Locale.ROOT);
            default -> "solid";
        };
        ResourceLocation existing = DYNAMIC_TEXTURES.get(cacheKey);
        if (existing != null) {
            return existing;
        }
        try {
            byte[] rgbaBytes = null;
            int width = 0;
            int height = 0;
            boolean smooth = ref.kind() == MaterialTextureRef.Kind.WORKBENCH_SMOOTH;
            if (smooth || ref.kind() == MaterialTextureRef.Kind.PAINT_HASH) {
                CustomClientAssetManager.RgbaImage img = CustomClientAssetCache.manager().rgbaForHash(ref.key());
                if (img != null && img.width() > 0 && img.height() > 0) {
                    width = img.width();
                    height = img.height();
                    rgbaBytes = img.rgba();
                }
            } else if (ref.kind() == MaterialTextureRef.Kind.BUILTIN) {
                DynamicTextureSpec spec = CustomClientAssetCache.cachedBuiltinDefaultTextureSpecs().get(ref.key());
                if (spec != null && spec.width() > 0 && spec.height() > 0) {
                    width = spec.width();
                    height = spec.height();
                    rgbaBytes = spec.rgbaPixelsCopy();
                }
            }
            if (rgbaBytes == null || width <= 0 || height <= 0) {
                return ensureWhiteTexture();
            }
            int threshold = smooth && !ref.translucent()
                    ? CustomSceneEmitter.workbenchCutoutThreshold(rgbaBytes, width, height) : -1;
            ResourceLocation loc = registerRgbaTexture(cacheKey, width, height, rgbaBytes, threshold);
            DYNAMIC_TEXTURES.put(cacheKey, loc);
            return loc;
        } catch (RuntimeException ex) {
            HexieNeoForgeMod.LOGGER.debug("Fallback to solid texture for CarriageFlow material {}: {}",
                    materialId, ex.getMessage());
            return ensureWhiteTexture();
        }
    }

    /** Decals share unmodified RGBA textures with the paint cache. A cold lookup starts an asynchronous load. */
    public static @Nullable ResourceLocation stickerTexture(String hash) {
        if (hash == null || hash.isBlank()) return null;
        String cacheKey = "p_" + hash.toLowerCase(Locale.ROOT);
        ResourceLocation cached = DYNAMIC_TEXTURES.get(cacheKey);
        if (cached != null) return cached;
        var image = CustomClientAssetCache.rgbaForHash(hash);
        if (image == null) {
            CustomClientAssetCache.requestMissingStickerHash(hash);
            return null;
        }
        ResourceLocation texture = registerRgbaTexture(cacheKey, image.width(), image.height(), image.rgbaTopDown());
        DYNAMIC_TEXTURES.put(cacheKey, texture);
        return texture;
    }

    /** Registers a texture without caching it. The caller owns its lifetime. */
    public static ResourceLocation registerRgbaTexture(String cacheKey, int width, int height, byte[] rgbaTopDown) {
        return registerRgbaTexture(cacheKey, width, height, rgbaTopDown, -1);
    }

    private static ResourceLocation registerRgbaTexture(
            String cacheKey, int width, int height, byte[] rgbaTopDown, int alphaThreshold) {
        NativeImage image = createNativeImage(width, height, rgbaTopDown, alphaThreshold);
        String sanitized = cacheKey.replaceAll("[^a-z0-9/_.-]", "_");
        ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "dynamic/flow_" + sanitized);
        DynamicTexture tex = new DynamicTexture(image);
        Minecraft.getInstance().getTextureManager().register(loc, tex);
        return loc;
    }

    /** Apply cutout directly during upload. A negative threshold preserves the source alpha. */
    private static NativeImage createNativeImage(int width, int height, byte[] rgbaTopDown, int alphaThreshold) {
        NativeImage image = new NativeImage(width, height, false);
        int idx = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = rgbaTopDown[idx++] & 0xFF;
                int g = rgbaTopDown[idx++] & 0xFF;
                int b = rgbaTopDown[idx++] & 0xFF;
                int a = rgbaTopDown[idx++] & 0xFF;
                if (alphaThreshold >= 0) a = a < alphaThreshold ? 0 : 255;
                int abgr = (a << 24) | (b << 16) | (g << 8) | r;
                image.setPixelRGBA(x, y, abgr);
            }
        }
        return image;
    }

    public static ResourceLocation ensureWhiteTexture() {
        if (!whiteTextureRegistered) {
            NativeImage white = new NativeImage(1, 1, false);
            white.setPixelRGBA(0, 0, 0xFFFFFFFF);
            Minecraft.getInstance().getTextureManager().register(WHITE_TEX_ID, new DynamicTexture(white));
            whiteTextureRegistered = true;
        }
        return WHITE_TEX_ID;
    }

    /** Releases all dynamic preview textures registered with Minecraft's TextureManager. */
    static void clearDynamicTextures() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getTextureManager() != null) {
            for (ResourceLocation loc : DYNAMIC_TEXTURES.values()) {
                mc.getTextureManager().release(loc);
            }
            if (whiteTextureRegistered) {
                mc.getTextureManager().release(WHITE_TEX_ID);
            }
        }
        DYNAMIC_TEXTURES.clear();
        whiteTextureRegistered = false;
    }

    // LiquidBlockRenderer emits chunk-local coordinates; the preview can span several chunks.
    private record FluidOffset(VertexConsumer delegate, BlockPos pos) implements VertexConsumer {
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            delegate.addVertex(x + (pos.getX() & ~15), y + (pos.getY() & ~15), z + (pos.getZ() & ~15));
            return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { delegate.setColor(r,g,b,a); return this; }
        @Override public VertexConsumer setUv(float u, float v) { delegate.setUv(u,v); return this; }
        @Override public VertexConsumer setUv1(int u, int v) { delegate.setUv1(u,v); return this; }
        @Override public VertexConsumer setUv2(int u, int v) { delegate.setUv2(u,v); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { delegate.setNormal(x,y,z); return this; }
    }

    private static <T extends BlockEntity> void renderEntity(T entity, PoseStack pose, MultiBufferSource buffers) {
        BlockEntityRenderer<T> renderer = Minecraft.getInstance().getBlockEntityRenderDispatcher().getRenderer(entity);
        if (renderer != null) renderer.render(entity, 0, pose, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
    }

    public void render(Matrix4f transform, float opacity, float shellVisibility) {
        if (!interior.isEmpty()) CarriageFlowRenderLayer.composite(opacity, () -> interior.drawNative(transform));
        if (shellVisibility > .001f && !shell.isEmpty()) {
            Matrix4f lifted = new Matrix4f(transform).translate(0, (1 - shellVisibility) * 4, 0);
            CarriageFlowRenderLayer.composite(opacity * shellVisibility, () -> {
                shell.drawNative(lifted);
            });
        }
    }

    public record Hit(CarriageFlowAssets.Cell cell, net.minecraft.world.phys.shapes.VoxelShape outline, double distance) {}

    public Hit pick(Matrix4f transform, double mouseX, double mouseY, boolean showShell) {
        Matrix4f inverse = new Matrix4f(transform).invert();
        Vector3f a = inverse.transformPosition(new Vector3f((float) mouseX, (float) mouseY, 2000));
        Vector3f b = inverse.transformPosition(new Vector3f((float) mouseX, (float) mouseY, -2000));
        Vec3 start = new Vec3(a.x, a.y, a.z), end = new Vec3(b.x, b.y, b.z);
        Vec3 rayDir = end.subtract(start);
        double rayLenSq = rayDir.lengthSqr();
        Hit best = null;
        for (var cell : model.cells()) {
            CarriageFlowAssets.Cell resolvedCell = resolvePickCell(cell);
            if (resolvedCell.shell() && !showShell) continue;
            var shape = cell.state().getShape(world, cell.pos());
            if (shape.isEmpty()) continue;
            double closest = Double.POSITIVE_INFINITY;
            for (AABB local : shape.toAabbs()) {
                AABB box = local.move(cell.pos());
                var hit = box.clip(start, end);
                if (hit.isEmpty()) continue;
                double distance = hit.get().distanceToSqr(start);
                if (distance < closest) closest = distance;
            }
            if (closest < (best == null ? Double.POSITIVE_INFINITY : best.distance())) {
                // Only build the union outline for a block that actually improves the hit.
                var outline = shape.optimize().move(cell.pos().getX(), cell.pos().getY(), cell.pos().getZ());
                best = new Hit(resolvedCell, outline, closest);
            }
        }
        // Exact ray-triangle picking for imported ModelWorkbench ("忘了") meshes (including overhang beyond anchor cell).
        for (MeshPickTarget target : meshPickTargets) {
            if (target.cell().shell() && !showShell) continue;
            if (target.worldBounds().clip(start, end).isEmpty()) continue;
            double ox = target.origin().getX();
            double oy = target.origin().getY();
            double oz = target.origin().getZ();
            double bestT = Double.POSITIVE_INFINITY;
            double[] v = target.geometry().vertices();
            for (int i = 0; i < v.length; i += 9) {
                double t = intersectRayTriangle(
                        start, rayDir,
                        ox + v[i], oy + v[i + 1], oz + v[i + 2],
                        ox + v[i + 3], oy + v[i + 4], oz + v[i + 5],
                        ox + v[i + 6], oy + v[i + 7], oz + v[i + 8]);
                if (Double.isFinite(t) && t < bestT) {
                    bestT = t;
                }
            }
            if (Double.isFinite(bestT)) {
                double distance = bestT * bestT * rayLenSq;
                if (best == null || distance < best.distance()) {
                    best = new Hit(target.cell(), target.outline(), distance);
                }
            }
        }
        return best;
    }

    private CarriageFlowAssets.Cell resolvePickCell(CarriageFlowAssets.Cell cell) {
        if (cell.state().getBlock() instanceof ModelWorkbenchColliderBlock
                && world.getBlockEntity(cell.pos()) instanceof ModelWorkbenchColliderBlockEntity proxy) {
            BlockPos anchor = proxy.anchorPos();
            if (anchor != null) {
                if (cellByPos.isEmpty()) {
                    for (var candidate : model.cells()) cellByPos.put(candidate.pos().immutable(), candidate);
                }
                CarriageFlowAssets.Cell anchorCell = cellByPos.get(anchor);
                if (anchorCell != null) {
                    return anchorCell;
                }
            }
        }
        return cell;
    }

    /**
     * Double-sided Möller–Trumbore ray-segment vs triangle intersection returning parameter {@code t in [0, 1]}
     * along {@code start + t * dir}, or {@link Double#NaN} on miss.
     */
    static double intersectRayTriangle(
            Vec3 start, Vec3 dir,
            double ax, double ay, double az,
            double bx, double by, double bz,
            double cx, double cy, double cz) {
        double e1x = bx - ax, e1y = by - ay, e1z = bz - az;
        double e2x = cx - ax, e2y = cy - ay, e2z = cz - az;
        double px = dir.y * e2z - dir.z * e2y;
        double py = dir.z * e2x - dir.x * e2z;
        double pz = dir.x * e2y - dir.y * e2x;
        double det = e1x * px + e1y * py + e1z * pz;
        if (Math.abs(det) < 1e-10) {
            return Double.NaN;
        }
        double invDet = 1.0 / det;
        double tx = start.x - ax, ty = start.y - ay, tz = start.z - az;
        double u = (tx * px + ty * py + tz * pz) * invDet;
        if (u < -1e-6 || u > 1.0 + 1e-6) {
            return Double.NaN;
        }
        double qx = ty * e1z - tz * e1y;
        double qy = tz * e1x - tx * e1z;
        double qz = tx * e1y - ty * e1x;
        double v = (dir.x * qx + dir.y * qy + dir.z * qz) * invDet;
        if (v < -1e-6 || u + v > 1.0 + 1e-6) {
            return Double.NaN;
        }
        double t = (e2x * qx + e2y * qy + e2z * qz) * invDet;
        return (t >= 0.0 && t <= 1.0) ? t : Double.NaN;
    }

    @Override public void close() {
        if (shell != null) shell.close();
        if (interior != null) interior.close();
        if (rails != null) {
            rails.release();
            rails = null;
        }
        meshPickTargets.clear();
        cellByPos.clear();
        world.clear();
    }
}
