package willow.train.hexie.ui.screens.itrains.carriageflow;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.itrains.LiveCarriageFlowSnapshot;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.sticker.DecalStickerParams;
import willow.train.hexie.core.sticker.StickerEntry;
import willow.train.hexie.core.sticker.StickerMode;
import willow.train.hexie.core.sticker.StickerPlaneMath;
import willow.train.hexie.core.sticker.WindowStickerParams;
import willow.train.hexie.ui.flow.CarriageFlowRenderLayer;
import willow.train.hexie.ui.flow.CarriagePreviewWorld;

/**
 * Baked native-material 3D CarriageFlow preview of a single live assembled dynamic carriage.
 * Reuses CarriageFlow's isolated preview world, dual-layer (interior + shell) VBO capture,
 * Bayer screen-door fade composite, inverse-matrix VoxelShape ray picking, ballastless track bed,
 * and lightweight live-rebaked dynamic layers for Stickers (随心贴) and FreePlace blocks (随心放).
 */
final class iTrainsCarriageFlowPreview implements AutoCloseable {
    private static final VoxelShape FALLBACK_PICK_BOX = Shapes.box(0.1, 0.1, 0.1, 0.9, 0.9, 0.9);
    private static final AABB SEAT_LOCAL_BOUNDS = new AABB(2.0 / 16.0, 0.0, 2.0 / 16.0, 14.0 / 16.0, 12.0 / 16.0, 14.0 / 16.0);
    private static final ResourceLocation BALLASTLESS_TRACK_ID = HexieConstants.asResource("create_ballastless_track");
    private static final ResourceLocation STANDARD_TRACK_ID = HexieConstants.asResource("create_standard_track");
    private static final ResourceLocation WHITE_TEX = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final Map<String, ResourceLocation> DECAL_TEXTURES = new HashMap<>();
    private static final Set<String> REQUESTED_DECAL_HASHES = new HashSet<>();

    enum PickKind {
        EDITABLE_BLOCK,
        STICKER,
        FREE_PLACE
    }

    record PickResult(
            PickKind kind,
            double distance,
            @Nullable LiveCarriageFlowSnapshot.Cell cell,
            @Nullable BlockState rootState,
            List<iTrainsCategory> categories,
            @Nullable VoxelShape outline,
            @Nullable LiveCarriageFlowSnapshot.StickerItem sticker,
            double stickerSurfaceOut,
            @Nullable List<Vec3> stickerLoop,
            @Nullable LiveCarriageFlowSnapshot.FreePlaceItem freePlace) {}

    private final LiveCarriageFlowSnapshot snapshot;
    private final CarriagePreviewWorld world;
    private final CarriageFlowRenderLayer interior;
    private final CarriageFlowRenderLayer shell;
    private @Nullable CarriageFlowRenderLayer dynamicInterior;
    private @Nullable CarriageFlowRenderLayer dynamicShell;
    private final @Nullable CarriageFlowRenderLayer rails;
    private final boolean hasShellBlocks;
    private final boolean alongX;
    private final int bogeyRailY;
    private final float railCenterX;
    private final float railCenterZ;
    private final Map<BlockPos, List<LiveCarriageFlowSnapshot.Cell>> cellsByRoot = new HashMap<>();
    private final Map<BlockPos, BlockState> rootStateMap = new HashMap<>();
    private final Set<BlockPos> freePlaceNormPositions = new HashSet<>();

    private final Map<UUID, float[]> stickerOverrides = new HashMap<>();
    private final Map<BlockPos, float[]> freePlaceOverrides = new HashMap<>();
    private boolean pendingMissingDecalImage = false;

    iTrainsCarriageFlowPreview(LiveCarriageFlowSnapshot snapshot) {
        this.snapshot = snapshot;
        Minecraft mc = Minecraft.getInstance();
        this.world = new CarriagePreviewWorld(mc.level, snapshot.height());

        for (var fp : snapshot.freePlaces()) {
            freePlaceNormPositions.add(fp.normPos());
        }

        boolean anyShell = false;
        int minBogeyY = Integer.MAX_VALUE;
        int bogeyCount = 0;
        double bogeySumX = 0.0;
        double bogeySumZ = 0.0;
        int bogeyAxisXVotes = 0;
        int bogeyAxisZVotes = 0;
        for (var cell : snapshot.cells()) {
            world.setBlock(cell.pos(), cell.state(), 0);
            cellsByRoot.computeIfAbsent(cell.rootPos(), k -> new ArrayList<>()).add(cell);
            if (cell.pos().equals(cell.rootPos())) {
                rootStateMap.put(cell.rootPos(), cell.state());
            }
            if (cell.shell()) anyShell = true;
            if (cell.editableCategories().contains(iTrainsCategory.BOGEY)) {
                if (cell.pos().getY() < minBogeyY) minBogeyY = cell.pos().getY();
                bogeySumX += cell.pos().getX() + 0.5;
                bogeySumZ += cell.pos().getZ() + 0.5;
                bogeyCount++;
                if (cell.state().hasProperty(BlockStateProperties.HORIZONTAL_AXIS)) {
                    if (cell.state().getValue(BlockStateProperties.HORIZONTAL_AXIS) == Direction.Axis.X) {
                        bogeyAxisXVotes++;
                    } else {
                        bogeyAxisZVotes++;
                    }
                }
            }
        }
        for (var s : snapshot.stickers()) {
            if (s.shell()) anyShell = true;
        }
        for (var cell : snapshot.cells()) {
            rootStateMap.putIfAbsent(cell.rootPos(), cell.state());
            if (cell.state().getBlock() instanceof EntityBlock factory) {
                BlockEntity entity = factory.newBlockEntity(cell.pos(), cell.state());
                if (entity != null) {
                    entity.setLevel(world);
                    if (cell.nbt() != null) {
                        entity.loadWithComponents(cell.nbt().copy(), world.registryAccess());
                    }
                    world.setBlockEntity(entity);
                }
            }
        }
        this.hasShellBlocks = anyShell;
        this.bogeyRailY = minBogeyY == Integer.MAX_VALUE ? -1 : minBogeyY;
        this.alongX = bogeyAxisXVotes != bogeyAxisZVotes
                ? (bogeyAxisXVotes > bogeyAxisZVotes)
                : (snapshot.width() > snapshot.length());
        this.railCenterX = bogeyCount > 0 ? (float) (bogeySumX / bogeyCount) : (snapshot.width() / 2.0f);
        this.railCenterZ = bogeyCount > 0 ? (float) (bogeySumZ / bogeyCount) : (snapshot.length() / 2.0f);

        this.interior = bakeStaticLayer(false);
        CarriageFlowRenderLayer bakedShell;
        try {
            bakedShell = bakeStaticLayer(true);
        } catch (RuntimeException e) {
            if (interior != null) interior.close();
            world.clear();
            throw e;
        }
        this.shell = bakedShell;

        rebakeDynamicLayers();

        CarriageFlowRenderLayer bakedRails = null;
        if (this.bogeyRailY >= 0) {
            try {
                bakedRails = bakeRails();
            } catch (RuntimeException ignored) {
                bakedRails = null;
            }
        }
        this.rails = bakedRails;
    }

    int width() { return snapshot.width(); }
    int height() { return snapshot.height(); }
    int length() { return snapshot.length(); }
    boolean alongX() { return alongX; }
    int longSpan() { return alongX ? snapshot.width() : snapshot.length(); }
    boolean hasShellBlocks() { return hasShellBlocks; }
    boolean hasRails() { return rails != null; }
    int bogeyRailY() { return bogeyRailY; }
    float railCenterX() { return railCenterX; }
    float railCenterZ() { return railCenterZ; }
    int contentHash() { return snapshot.contentHash(); }
    boolean hasDraggableItems() { return !snapshot.stickers().isEmpty() || !snapshot.freePlaces().isEmpty(); }

    void checkAsyncDecalDownloads() {
        if (!pendingMissingDecalImage) return;
        for (var s : snapshot.stickers()) {
            if (s.entry().mode() == StickerMode.DECAL && s.entry().decal().hasImage()) {
                String hash = s.entry().decal().imageHash();
                if (!DECAL_TEXTURES.containsKey(hash) && HexieBridges.sticker().clientImage(hash).isPresent()) {
                    rebakeDynamicLayers();
                    return;
                }
            }
        }
    }

    float[] effectiveStickerOffset(LiveCarriageFlowSnapshot.StickerItem item) {
        float[] ov = stickerOverrides.get(item.entry().id());
        if (ov != null) return new float[] { ov[0], ov[1] };
        if (item.entry().mode() == StickerMode.WINDOW) {
            return new float[] { item.entry().window().offsetU(), item.entry().window().offsetV() };
        }
        return new float[] { item.entry().decal().offsetU(), item.entry().decal().offsetV() };
    }

    float[] effectiveFreePlaceOffset(LiveCarriageFlowSnapshot.FreePlaceItem item) {
        float[] ov = freePlaceOverrides.get(item.rawPos());
        if (ov != null) return new float[] { ov[0], ov[1], ov[2] };
        return new float[] { item.config().offsetX(), item.config().offsetY(), item.config().offsetZ() };
    }

    void setStickerOverride(UUID stickerId, float u, float v) {
        stickerOverrides.put(stickerId, new float[] { u, v });
        rebakeDynamicLayers();
    }

    void setFreePlaceOverride(BlockPos rawPos, float ox, float oy, float oz) {
        freePlaceOverrides.put(rawPos.immutable(), new float[] { ox, oy, oz });
        rebakeDynamicLayers();
    }

    private void rebakeDynamicLayers() {
        if (dynamicInterior != null) {
            dynamicInterior.close();
            dynamicInterior = null;
        }
        if (dynamicShell != null) {
            dynamicShell.close();
            dynamicShell = null;
        }
        this.pendingMissingDecalImage = false;
        if (snapshot.stickers().isEmpty() && snapshot.freePlaces().isEmpty()) return;
        this.dynamicInterior = bakeDynamicLayer(false);
        this.dynamicShell = bakeDynamicLayer(true);
    }

    private CarriageFlowRenderLayer bakeStaticLayer(boolean exterior) {
        Minecraft mc = Minecraft.getInstance();
        return CarriageFlowRenderLayer.capture(buffers -> {
            PoseStack pose = new PoseStack();
            for (var cell : snapshot.cells()) {
                if (cell.shell() != exterior) continue;
                if (freePlaceNormPositions.contains(cell.pos())
                        || cell.state().getBlock() instanceof FreePlaceBlockType) {
                    continue;
                }
                pose.pushPose();
                pose.translate(cell.pos().getX(), cell.pos().getY(), cell.pos().getZ());
                BlockEntity entity = world.getBlockEntity(cell.pos());
                if (cell.state().getRenderShape() == RenderShape.MODEL) {
                    var baked = mc.getBlockRenderer().getBlockModel(cell.state());
                    var data = baked.getModelData(world, cell.pos(), cell.state(), world.getModelData(cell.pos()));
                    var random = RandomSource.create(cell.state().getSeed(cell.pos()));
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
                if (entity != null) {
                    renderEntity(entity, pose, buffers);
                } else if (cell.state().getRenderShape() == RenderShape.ENTITYBLOCK_ANIMATED) {
                    mc.getBlockRenderer().renderSingleBlock(cell.state(), pose, buffers,
                            LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                }
                pose.popPose();
            }
        });
    }

    private CarriageFlowRenderLayer bakeDynamicLayer(boolean exterior) {
        BlockRenderDispatcher dispatcher = Minecraft.getInstance().getBlockRenderer();
        return CarriageFlowRenderLayer.capture(buffers -> {
            PoseStack pose = new PoseStack();

            for (var fp : snapshot.freePlaces()) {
                if (fp.shell() != exterior) continue;
                FreePlaceConfig cfg = fp.config();
                Block targetBlock = BuiltInRegistries.BLOCK.get(cfg.model().blockId());
                if (targetBlock == Blocks.AIR) continue;
                BlockState targetState = targetBlock.defaultBlockState();
                BakedModel model = dispatcher.getBlockModel(targetState);
                float[] off = effectiveFreePlaceOffset(fp);

                pose.pushPose();
                pose.translate(fp.normPos().getX() + 0.5 + off[0],
                        fp.normPos().getY() + 0.5 + off[1],
                        fp.normPos().getZ() + 0.5 + off[2]);
                pose.mulPose(new Quaternionf().rotationYXZ(
                        (float) Math.toRadians(-cfg.yaw()),
                        (float) Math.toRadians(cfg.pitch()),
                        (float) Math.toRadians(cfg.roll())));
                pose.translate(-0.5, -0.5, -0.5);
                dispatcher.getModelRenderer().renderModel(
                        pose.last(),
                        buffers.getBuffer(RenderType.cutoutMipped()),
                        targetState,
                        model,
                        1.0f, 1.0f, 1.0f,
                        LightTexture.FULL_BRIGHT,
                        OverlayTexture.NO_OVERLAY);
                pose.popPose();
            }

            for (var s : snapshot.stickers()) {
                if (s.shell() != exterior) continue;
                renderSticker(s, pose, buffers);
            }
        });
    }

    private void renderSticker(LiveCarriageFlowSnapshot.StickerItem item, PoseStack pose, MultiBufferSource buffers) {
        StickerEntry entry = item.entry();
        Direction facing = entry.facing();
        float[] off = effectiveStickerOffset(item);
        double surfaceOut = surfaceOutwardOffset(item);
        Vec3 outN = StickerPlaneMath.outward(facing);
        Vec3 uAxis = StickerPlaneMath.axisU(facing);
        Vec3 vAxis = StickerPlaneMath.axisV(facing);
        var mat = pose.last();

        if (entry.mode() == StickerMode.DECAL) {
            DecalStickerParams d = entry.decal();
            ResourceLocation tex = d.hasImage() ? resolveDecalTexture(d.imageHash()) : null;
            if (d.hasImage() && tex == null) {
                pendingMissingDecalImage = true;
            }
            ResourceLocation renderTex = tex != null ? tex : WHITE_TEX;
            int tint = tex != null ? 0xFFFFFFFF : 0xAA4FA9F5;
            VertexConsumer buf = buffers.getBuffer(RenderType.entityTranslucent(renderTex));

            double hw = d.width() * 0.5;
            double hh = d.height() * 0.5;
            double rad = Math.toRadians(d.rotationDegrees());
            double cos = Math.cos(rad);
            double sin = Math.sin(rad);
            Vec3 center = StickerPlaneMath.unproject(item.normAnchorPos(), facing, off[0], off[1], surfaceOut);

            double[][] corners = { { -hw, -hh, 0, 1 }, { hw, -hh, 1, 1 }, { hw, hh, 1, 0 }, { -hw, hh, 0, 0 } };
            for (double[] c : corners) {
                double rx = c[0] * cos - c[1] * sin;
                double ry = c[0] * sin + c[1] * cos;
                Vec3 pt = center.add(uAxis.scale(rx)).add(vAxis.scale(ry));
                emitVert(buf, mat, pt, (float) c[2], (float) c[3], outN, tint);
            }
            return;
        }

        WindowStickerParams w = entry.window();
        double hw = w.width() * 0.5;
        double hh = w.height() * 0.5;
        double thick = Math.min(w.frameThickness(), Math.min(hw, hh));
        double rOut = Math.min(w.cornerRadius(), Math.min(hw, hh));
        double ihw = Math.max(0.0, hw - thick);
        double ihh = Math.max(0.0, hh - thick);
        double rIn = Math.max(0.0, Math.min(rOut - thick, Math.min(ihw, ihh)));
        int steps = rOut > 1e-4 ? 5 : 1;

        List<StickerPlaneMath.UV> outer = StickerPlaneMath.sampleRoundedRect(off[0], off[1], hw, hh, rOut, steps);
        List<StickerPlaneMath.UV> inner = (ihw > 1e-3 && ihh > 1e-3)
                ? StickerPlaneMath.sampleRoundedRect(off[0], off[1], ihw, ihh, rIn, steps)
                : null;
        VertexConsumer buf = buffers.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
        int frameArgb = w.frameArgb();
        int glassArgb = w.glassArgb();

        if (inner == null) {
            Vec3 center = StickerPlaneMath.unproject(item.normAnchorPos(), facing, off[0], off[1], surfaceOut);
            for (int i = 0; i < outer.size(); i++) {
                var a = outer.get(i);
                var b = outer.get((i + 1) % outer.size());
                Vec3 pa = StickerPlaneMath.unproject(item.normAnchorPos(), facing, a.u(), a.v(), surfaceOut);
                Vec3 pb = StickerPlaneMath.unproject(item.normAnchorPos(), facing, b.u(), b.v(), surfaceOut);
                emitVert(buf, mat, center, 0.5f, 0.5f, outN, frameArgb);
                emitVert(buf, mat, pa, 0f, 0f, outN, frameArgb);
                emitVert(buf, mat, pb, 1f, 0f, outN, frameArgb);
                emitVert(buf, mat, pb, 1f, 0f, outN, frameArgb);
            }
            return;
        }

        if (thick > 1e-4 && outer.size() == inner.size()) {
            for (int i = 0; i < outer.size(); i++) {
                int j = (i + 1) % outer.size();
                Vec3 o0 = StickerPlaneMath.unproject(item.normAnchorPos(), facing, outer.get(i).u(), outer.get(i).v(), surfaceOut);
                Vec3 o1 = StickerPlaneMath.unproject(item.normAnchorPos(), facing, outer.get(j).u(), outer.get(j).v(), surfaceOut);
                Vec3 i1 = StickerPlaneMath.unproject(item.normAnchorPos(), facing, inner.get(j).u(), inner.get(j).v(), surfaceOut);
                Vec3 i0 = StickerPlaneMath.unproject(item.normAnchorPos(), facing, inner.get(i).u(), inner.get(i).v(), surfaceOut);
                emitVert(buf, mat, o0, 0f, 0f, outN, frameArgb);
                emitVert(buf, mat, o1, 1f, 0f, outN, frameArgb);
                emitVert(buf, mat, i1, 1f, 1f, outN, frameArgb);
                emitVert(buf, mat, i0, 0f, 1f, outN, frameArgb);
            }
        }
        if ((glassArgb >>> 24) > 2) {
            Vec3 center = StickerPlaneMath.unproject(item.normAnchorPos(), facing, off[0], off[1], surfaceOut - 0.002);
            for (int i = 0; i < inner.size(); i++) {
                var a = inner.get(i);
                var b = inner.get((i + 1) % inner.size());
                Vec3 pa = StickerPlaneMath.unproject(item.normAnchorPos(), facing, a.u(), a.v(), surfaceOut - 0.002);
                Vec3 pb = StickerPlaneMath.unproject(item.normAnchorPos(), facing, b.u(), b.v(), surfaceOut - 0.002);
                emitVert(buf, mat, center, 0.5f, 0.5f, outN, glassArgb);
                emitVert(buf, mat, pa, 0f, 0f, outN, glassArgb);
                emitVert(buf, mat, pb, 1f, 0f, outN, glassArgb);
                emitVert(buf, mat, pb, 1f, 0f, outN, glassArgb);
            }
        }
    }

    private static void emitVert(VertexConsumer buf, PoseStack.Pose mat, Vec3 p, float u, float v, Vec3 n, int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        buf.addVertex(mat, (float) p.x, (float) p.y, (float) p.z)
                .setColor(r, g, b, a)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT)
                .setNormal(mat, (float) n.x, (float) n.y, (float) n.z);
    }

    private static @Nullable ResourceLocation resolveDecalTexture(String hash) {
        if (hash == null || hash.isEmpty()) return null;
        ResourceLocation cached = DECAL_TEXTURES.get(hash);
        if (cached != null) return cached;
        var bytesOpt = HexieBridges.sticker().clientImage(hash);
        if (bytesOpt.isEmpty()) {
            if (REQUESTED_DECAL_HASHES.add(hash)) {
                HexieBridges.sync().sendStickerImageRequest(hash);
            }
            return null;
        }
        try {
            NativeImage img = NativeImage.read(new ByteArrayInputStream(bytesOpt.get()));
            DynamicTexture dyn = new DynamicTexture(img);
            String safeHash = hash.replaceAll("[^a-z0-9_.-]", "_");
            ResourceLocation id = HexieConstants.asResource("itrains_carriage_flow_decal/" + safeHash);
            Minecraft.getInstance().getTextureManager().register(id, dyn);
            DECAL_TEXTURES.put(hash, id);
            return id;
        } catch (Exception ignored) {
            return null;
        }
    }

    double surfaceOutwardOffset(LiveCarriageFlowSnapshot.StickerItem item) {
        BlockPos normAnchor = item.normAnchorPos();
        Direction facing = item.entry().facing();
        BlockState state = world.getBlockState(normAnchor);
        if (!state.isAir()) {
            VoxelShape shape = state.getShape(world, normAnchor);
            if (!shape.isEmpty()) {
                AABB b = shape.bounds();
                double facePos = facing.getAxisDirection() == Direction.AxisDirection.POSITIVE
                        ? b.max(facing.getAxis())
                        : (1.0 - b.min(facing.getAxis()));
                return (facePos - 1.0) + 0.015;
            }
        }
        return 0.015;
    }

    private @Nullable CarriageFlowRenderLayer bakeRails() {
        BlockState trackState = resolveTrackState();
        if (trackState == null) return null;
        int span = longSpan() + 56;
        int half = span / 2 + 1;
        int trackY = bogeyRailY - 1;
        float cx = railCenterX;
        float cz = railCenterZ;
        return CarriageFlowRenderLayer.capture(buffers -> {
            PoseStack pose = new PoseStack();
            for (int i = -half; i <= half; i++) {
                pose.pushPose();
                if (alongX) {
                    pose.translate(cx + i, trackY, cz);
                    pose.mulPose(Axis.YP.rotationDegrees(90));
                    pose.translate(-0.5, 0, -0.5);
                } else {
                    pose.translate(cx - 0.5, trackY, cz + i - 0.5);
                }
                Minecraft.getInstance().getBlockRenderer().renderSingleBlock(trackState, pose, buffers,
                        LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                pose.popPose();
            }
        });
    }

    private static @Nullable BlockState resolveTrackState() {
        ResourceLocation preferred = BuiltInRegistries.BLOCK.containsKey(BALLASTLESS_TRACK_ID)
                ? BALLASTLESS_TRACK_ID
                : (BuiltInRegistries.BLOCK.containsKey(STANDARD_TRACK_ID) ? STANDARD_TRACK_ID : null);
        if (preferred != null) {
            BlockState state = BuiltInRegistries.BLOCK.get(preferred).defaultBlockState();
            Property<?> shape = state.getBlock().getStateDefinition().getProperty("shape");
            if (shape != null) {
                state = trySetProperty(state, shape, "zo");
            }
            return state;
        }
        return Blocks.RAIL.defaultBlockState();
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> BlockState trySetProperty(BlockState state, Property<T> prop, String value) {
        return prop.getValue(value).map(v -> state.setValue(prop, v)).orElse(state);
    }

    private static <T extends BlockEntity> void renderEntity(T entity, PoseStack pose, MultiBufferSource buffers) {
        BlockEntityRenderer<T> renderer = Minecraft.getInstance().getBlockEntityRenderDispatcher().getRenderer(entity);
        if (renderer != null) {
            renderer.render(entity, 0, pose, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        }
    }

    void renderRails(Matrix4f transform, float opacity) {
        if (rails != null && opacity > 0.001f) {
            CarriageFlowRenderLayer.composite(opacity, () -> rails.drawNative(transform));
        }
    }

    void renderBody(Matrix4f transform, float opacity, float shellVisibility) {
        if (opacity <= 0.001f) return;
        CarriageFlowRenderLayer.composite(opacity, () -> {
            interior.drawNative(transform);
            if (dynamicInterior != null) dynamicInterior.drawNative(transform);
        });
        float shellAlpha = opacity * shellVisibility;
        if (hasShellBlocks && shellAlpha > 0.001f) {
            Matrix4f lifted = new Matrix4f(transform).translate(0, (1.0f - shellVisibility) * 4.0f, 0);
            CarriageFlowRenderLayer.composite(shellAlpha, () -> {
                shell.drawNative(lifted);
                if (dynamicShell != null) dynamicShell.drawNative(lifted);
            });
        }
    }

    @Nullable PickResult pick(Matrix4f transform, double mouseX, double mouseY, boolean includeShell, int visibleCategoryMask) {
        Matrix4f inverse;
        try {
            inverse = new Matrix4f(transform).invert();
        } catch (RuntimeException ignored) {
            return null;
        }
        Vector3f a = inverse.transformPosition(new Vector3f((float) mouseX, (float) mouseY, 2000));
        Vector3f b = inverse.transformPosition(new Vector3f((float) mouseX, (float) mouseY, -2000));
        Vec3 start = new Vec3(a.x, a.y, a.z);
        Vec3 end = new Vec3(b.x, b.y, b.z);
        Vec3 rayDir = end.subtract(start);
        double rayLen = rayDir.length();
        if (rayLen < 1e-6) return null;
        Vec3 rayUnit = rayDir.scale(1.0 / rayLen);

        LiveCarriageFlowSnapshot.Cell nearestCell = null;
        double nearestDist = Double.POSITIVE_INFINITY;
        for (var cell : snapshot.cells()) {
            if (cell.shell() && !includeShell) continue;
            if (freePlaceNormPositions.contains(cell.pos())) continue;
            VoxelShape shape = cell.state().getShape(world, cell.pos());
            if (shape.isEmpty()) {
                if (!cell.editable()) continue;
                shape = FALLBACK_PICK_BOX;
            }
            for (AABB local : shape.toAabbs()) {
                AABB box = local.move(cell.pos());
                var hit = box.clip(start, end);
                if (hit.isEmpty()) continue;
                double dist = hit.get().distanceTo(start);
                if (dist < nearestDist) {
                    nearestDist = dist;
                    nearestCell = cell;
                }
            }
        }

        LiveCarriageFlowSnapshot.FreePlaceItem nearestFp = null;
        AABB nearestFpBox = null;
        double fpDist = nearestDist;
        for (var fp : snapshot.freePlaces()) {
            if (fp.shell() && !includeShell) continue;
            AABB box = freePlaceWorldBox(fp);
            var hit = box.clip(start, end);
            if (hit.isEmpty()) continue;
            double dist = hit.get().distanceTo(start);
            if (dist < fpDist) {
                fpDist = dist;
                nearestFp = fp;
                nearestFpBox = box;
            }
        }

        LiveCarriageFlowSnapshot.StickerItem nearestSticker = null;
        double nearestStickerOut = 0.015;
        List<Vec3> nearestStickerLoop = null;
        double stickerDist = fpDist + 0.08;
        for (var s : snapshot.stickers()) {
            if (s.shell() && !includeShell) continue;
            Direction facing = s.entry().facing();
            Vec3 n = StickerPlaneMath.outward(facing);
            double denom = rayUnit.dot(n);
            if (Math.abs(denom) < 1e-6) continue;
            double surfOut = surfaceOutwardOffset(s);
            Vec3 planePoint = StickerPlaneMath.faceCenter(s.normAnchorPos(), facing).add(n.scale(surfOut));
            double t = planePoint.subtract(start).dot(n) / denom;
            if (t < 0 || t >= stickerDist) continue;
            Vec3 hit = start.add(rayUnit.scale(t));

            Vec3 rel = hit.subtract(planePoint);
            float[] off = effectiveStickerOffset(s);
            double du = rel.dot(StickerPlaneMath.axisU(facing)) - off[0];
            double dv = rel.dot(StickerPlaneMath.axisV(facing)) - off[1];
            double hw, hh, rotDeg;
            if (s.entry().mode() == StickerMode.WINDOW) {
                hw = s.entry().window().width() * 0.5;
                hh = s.entry().window().height() * 0.5;
                rotDeg = 0.0;
            } else {
                hw = s.entry().decal().width() * 0.5;
                hh = s.entry().decal().height() * 0.5;
                rotDeg = s.entry().decal().rotationDegrees();
            }
            double rad = Math.toRadians(rotDeg);
            double cos = Math.cos(rad);
            double sin = Math.sin(rad);
            double lu = du * cos + dv * sin;
            double lv = -du * sin + dv * cos;
            if (Math.abs(lu) <= hw + 0.04 && Math.abs(lv) <= hh + 0.04) {
                stickerDist = t;
                nearestSticker = s;
                nearestStickerOut = surfOut;
                nearestStickerLoop = buildStickerOutlineLoop(s, off[0], off[1], surfOut);
            }
        }

        if (nearestSticker != null) {
            return new PickResult(PickKind.STICKER, stickerDist, null, null, List.of(),
                    null, nearestSticker, nearestStickerOut, nearestStickerLoop, null);
        }

        if (nearestFp != null && nearestFpBox != null) {
            return new PickResult(PickKind.FREE_PLACE, fpDist, null, nearestFp.state(), List.of(),
                    Shapes.create(nearestFpBox), null, 0.0, null, nearestFp);
        }

        if (nearestCell == null || !nearestCell.editable()) return null;

        List<iTrainsCategory> activeCats = new ArrayList<>();
        for (iTrainsCategory cat : nearestCell.editableCategories()) {
            if (cat.inMask(visibleCategoryMask)) {
                activeCats.add(cat);
            }
        }
        if (activeCats.isEmpty()) return null;

        VoxelShape outline = buildRootOutline(nearestCell, includeShell);
        BlockState rootState = rootStateMap.getOrDefault(nearestCell.rootPos(), nearestCell.state());
        return new PickResult(PickKind.EDITABLE_BLOCK, nearestDist, nearestCell, rootState,
                List.copyOf(activeCats), outline, null, 0.0, null, null);
    }

    AABB freePlaceWorldBox(LiveCarriageFlowSnapshot.FreePlaceItem fp) {
        float[] off = effectiveFreePlaceOffset(fp);
        FreePlaceConfig liveCfg = fp.config().withOffset(off[0], off[1], off[2]);
        if (!liveCfg.model().seat()) {
            return liveCfg.transformedBounds(liveCfg.model().bounds()).move(fp.normPos());
        }
        return SEAT_LOCAL_BOUNDS.move(off[0], off[1], off[2]).move(fp.normPos());
    }

    List<Vec3> buildStickerOutlineLoop(LiveCarriageFlowSnapshot.StickerItem item, float offU, float offV, double surfOut) {
        Direction facing = item.entry().facing();
        Vec3 uAxis = StickerPlaneMath.axisU(facing);
        Vec3 vAxis = StickerPlaneMath.axisV(facing);
        double hw, hh, rotDeg;
        if (item.entry().mode() == StickerMode.WINDOW) {
            hw = item.entry().window().width() * 0.5;
            hh = item.entry().window().height() * 0.5;
            rotDeg = 0.0;
        } else {
            hw = item.entry().decal().width() * 0.5;
            hh = item.entry().decal().height() * 0.5;
            rotDeg = item.entry().decal().rotationDegrees();
        }
        double rad = Math.toRadians(rotDeg);
        double cos = Math.cos(rad);
        double sin = Math.sin(rad);
        Vec3 center = StickerPlaneMath.unproject(item.normAnchorPos(), facing, offU, offV, surfOut + 0.004);
        double[][] corners = { { -hw, -hh }, { hw, -hh }, { hw, hh }, { -hw, hh } };
        List<Vec3> loop = new ArrayList<>(4);
        for (double[] c : corners) {
            double rx = c[0] * cos - c[1] * sin;
            double ry = c[0] * sin + c[1] * cos;
            loop.add(center.add(uAxis.scale(rx)).add(vAxis.scale(ry)));
        }
        return loop;
    }

    private VoxelShape buildRootOutline(LiveCarriageFlowSnapshot.Cell hitCell, boolean includeShell) {
        List<LiveCarriageFlowSnapshot.Cell> siblings = cellsByRoot.get(hitCell.rootPos());
        if (siblings == null || siblings.size() <= 1) {
            VoxelShape s = hitCell.state().getShape(world, hitCell.pos());
            if (s.isEmpty()) s = FALLBACK_PICK_BOX;
            return s.optimize().move(hitCell.pos().getX(), hitCell.pos().getY(), hitCell.pos().getZ());
        }
        VoxelShape combined = Shapes.empty();
        int count = 0;
        for (var cell : siblings) {
            if (cell.shell() && !includeShell) continue;
            VoxelShape s = cell.state().getShape(world, cell.pos());
            if (s.isEmpty()) s = FALLBACK_PICK_BOX;
            combined = Shapes.joinUnoptimized(combined, s.move(cell.pos().getX(), cell.pos().getY(), cell.pos().getZ()), BooleanOp.OR);
            if (++count >= 24) break;
        }
        return combined.isEmpty()
                ? FALLBACK_PICK_BOX.move(hitCell.pos().getX(), hitCell.pos().getY(), hitCell.pos().getZ())
                : combined.optimize();
    }

    private record FluidOffset(VertexConsumer delegate, BlockPos pos) implements VertexConsumer {
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            delegate.addVertex(x + (pos.getX() & ~15), y + (pos.getY() & ~15), z + (pos.getZ() & ~15));
            return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { delegate.setColor(r, g, b, a); return this; }
        @Override public VertexConsumer setUv(float u, float v) { delegate.setUv(u, v); return this; }
        @Override public VertexConsumer setUv1(int u, int v) { delegate.setUv1(u, v); return this; }
        @Override public VertexConsumer setUv2(int u, int v) { delegate.setUv2(u, v); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { delegate.setNormal(x, y, z); return this; }
    }

    @Override
    public void close() {
        if (rails != null) rails.close();
        if (dynamicShell != null) dynamicShell.close();
        if (dynamicInterior != null) dynamicInterior.close();
        if (shell != null) shell.close();
        if (interior != null) interior.close();
        world.clear();
    }
}
