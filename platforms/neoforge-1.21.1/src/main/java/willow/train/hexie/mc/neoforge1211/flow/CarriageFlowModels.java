package willow.train.hexie.mc.neoforge1211.flow;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.client.RenderTypeHelper;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.bogey.QjRunningGearKinematics;
import willow.train.hexie.animation.emitter.WorldVisualEmitter;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlockEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.running.bogey.BogeyTuning;

/** Standalone model parts, bogeys and tracks shared by the native carriage previews. */
final class CarriageFlowModels {
    private static final String BOGEY_ASSEMBLY_DIRECTION_KEY = "AssemblyDirection";

    static final ModelResourceLocation STANDARD_TRACK = ModelResourceLocation.standalone(
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "block/carriage_preview/standard_track"));

    private CarriageFlowModels() {}

    static void register(ModelEvent.RegisterAdditional event) {
        event.register(STANDARD_TRACK);
    }

    static @Nullable BlockStateData animatedState(CarriageFlowAssets.Cell cell) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(cell.state().getBlock());
        if (!HexieCore.MOD_ID.equals(id.getNamespace()) || !WorldVisualEmitter.hasAnimatedModelParts(id.getPath())) {
            return null;
        }
        return CarriageFlowAssetsAdapter.toBlockStateData(cell.state(),
                BlockEntityPayloadCodec.read(cell.state(), cell.data(), cell.pos()));
    }

    static void renderAnimatedParts(Map<Cell, BlockStateData> cells, long gameTick,
                                    PoseStack pose, MultiBufferSource buffers) {
        var mc = Minecraft.getInstance();
        for (var part : WorldVisualEmitter.previewModelParts(cells, gameTick)) {
            var id = ModelResourceLocation.standalone(ResourceLocation.parse(part.geometryId()));
            var model = mc.getModelManager().getModel(id);
            var layer = "translucent".equals(part.materialId()) ? RenderType.translucent() : RenderType.cutoutMipped();
            var buffer = buffers.getBuffer(RenderTypeHelper.getEntityRenderType(layer, false));
            pose.pushPose();
            pose.mulPose(toJoml(part.localPose().toMat4()));
            mc.getBlockRenderer().getModelRenderer().renderModel(pose.last(), buffer, null, model,
                    1, 1, 1, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
            pose.popPose();
        }
    }

    static boolean isRealBogey(BlockState state, @Nullable BlockEntity entity) {
        if (state.getBlock() instanceof StandaloneBogeyBlock) return true;
        return entity instanceof Crh2aHeadBlocks.Crh2aHeadBlockEntity head && head.bogeyEnabled();
    }

    static void renderRealBogey(CarriageFlowAssets.Cell cell, @Nullable BlockEntity entity,
                                PoseStack pose, MultiBufferSource buffers) {
        if (cell.state().getBlock() instanceof StandaloneBogeyBlock sb) {
            BogeyCellData bd = entity instanceof StandaloneBogeyBlockEntity be
                    ? be.bogeyData()
                    : new BogeyCellData(sb.defaultBogeyTypeId(),
                            BogeyTuning.defaultFloorHeightFor(sb.defaultBogeyTypeId()), 0, false, false, false);
            String bogeyId = (bd.bogeyTypeId() == null || bd.bogeyTypeId().isBlank())
                    ? sb.defaultBogeyTypeId()
                    : bd.bogeyTypeId();
            boolean xAxis = cell.state().hasProperty(BlockStateProperties.HORIZONTAL_AXIS)
                    && cell.state().getValue(BlockStateProperties.HORIZONTAL_AXIS) == Direction.Axis.X;
            String direction = extractAssemblyDirection(cell.data());
            boolean isSouthOrEast = "south".equalsIgnoreCase(direction) || "east".equalsIgnoreCase(direction);
            renderBogeyParts(bogeyId, bd, xAxis, isSouthOrEast, 0, 0, 0, cell.state(), pose, buffers);
            return;
        }
        if (entity instanceof Crh2aHeadBlocks.Crh2aHeadBlockEntity head && head.bogeyEnabled()) {
            Direction facing = cell.state().hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                    ? cell.state().getValue(BlockStateProperties.HORIZONTAL_FACING)
                    : Direction.NORTH;
            Face face = NeoForgeLevelBlockSpace.toFace(facing);
            Cell off = HeadLayoutMath.offset45(HeadLayoutMath.CRH2A_BOGEY_PART, face);
            boolean xAxis = facing == Direction.EAST || facing == Direction.WEST;
            boolean isSouthOrEast = facing == Direction.SOUTH || facing == Direction.EAST;
            BogeyCellData bd = head.bogey();
            String bogeyId = (bd.bogeyTypeId() == null || bd.bogeyTypeId().isBlank())
                    ? "hexie:dt206"
                    : bd.bogeyTypeId();
            renderBogeyParts(bogeyId, bd, xAxis, isSouthOrEast, off.x(), off.y(), off.z(),
                    cell.state(), pose, buffers);
        }
    }

    static void renderAttachedBogey(BogeyAttachmentPayload bp, BlockState state,
                                    PoseStack pose, MultiBufferSource buffers) {
        BogeyCellData bd = bp.bogey();
        String bogeyId = (bd.bogeyTypeId() == null || bd.bogeyTypeId().isBlank())
                ? "hexie:cw2"
                : bd.bogeyTypeId();
        if (BogeyRenderEmitter.isArticulatedPlate(bogeyId)) {
            var offset = BogeyRenderEmitter.computeTopPlacement(bd, bp.xAxis(), false).bolsterOffset();
            pose.pushPose();
            pose.translate(offset.x(), offset.y(), offset.z());
            if (bp.xAxis()) {
                pose.translate(0, 0, 1);
                pose.mulPose(Axis.YP.rotationDegrees(90));
            }
            draw(ModelResourceLocation.standalone(ResourceLocation.parse(BogeyRenderEmitter.bolsterGeometry(bogeyId, null))),
                    state, pose, buffers);
            pose.popPose();
            return;
        }
        renderBogeyParts(bogeyId, bd, bp.xAxis(), false, 0, 0, 0, state, pose, buffers);
    }

    private static void renderBogeyParts(String bogeyId, BogeyCellData bd, boolean xAxis, boolean isSouthOrEast,
                                         int offsetX, int offsetY, int offsetZ,
                                         BlockState state, PoseStack pose, MultiBufferSource buffers) {
        Point3 disp = BogeyTuning.longitudinalDisplacement(xAxis, bd.longitudinal());
        double floorOffset = bd.floorHeightOffset();
        List<ModelPartRef> parts = BogeyRenderEmitter.emitParts(
                bogeyId, 0.0, bd.reversed(), Mat4.IDENTITY, false,
                0.0, QjRunningGearKinematics.MAX_SPEED_BPT, null, isSouthOrEast);
        pose.pushPose();
        pose.translate(
                offsetX + 0.5 + disp.x(),
                offsetY + 0.5 + BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y - floorOffset,
                offsetZ + 0.5 + disp.z());
        if (xAxis) {
            pose.mulPose(Axis.YP.rotationDegrees(90));
        }
        for (ModelPartRef part : parts) {
            ResourceLocation modelRl = ResourceLocation.tryParse(part.geometryId());
            if (modelRl == null) continue;
            pose.pushPose();
            pose.mulPose(toJoml(part.localPose().toMat4()));
            draw(ModelResourceLocation.standalone(modelRl), state, pose, buffers);
            pose.popPose();
        }
        pose.popPose();
    }

    private static String extractAssemblyDirection(@Nullable CompoundTag beNbt) {
        if (beNbt == null) return "";
        if (beNbt.contains(BogeyTuning.KEY_BOGEY_DATA, Tag.TAG_COMPOUND)) {
            CompoundTag bogeyData = beNbt.getCompound(BogeyTuning.KEY_BOGEY_DATA);
            if (bogeyData.contains(BOGEY_ASSEMBLY_DIRECTION_KEY, Tag.TAG_STRING)) {
                return bogeyData.getString(BOGEY_ASSEMBLY_DIRECTION_KEY);
            }
        }
        return beNbt.contains(BOGEY_ASSEMBLY_DIRECTION_KEY, Tag.TAG_STRING)
                ? beNbt.getString(BOGEY_ASSEMBLY_DIRECTION_KEY)
                : "";
    }

    private static Matrix4f toJoml(Mat4 mat) {
        double[] d = mat.toColumnMajor();
        return new Matrix4f(
                (float) d[0],  (float) d[1],  (float) d[2],  (float) d[3],
                (float) d[4],  (float) d[5],  (float) d[6],  (float) d[7],
                (float) d[8],  (float) d[9],  (float) d[10], (float) d[11],
                (float) d[12], (float) d[13], (float) d[14], (float) d[15]);
    }

    static void draw(ModelResourceLocation id, BlockState state, PoseStack pose, MultiBufferSource buffers) {
        var mc = Minecraft.getInstance();
        var baked = mc.getModelManager().getModel(id);
        for (var layer : baked.getRenderTypes(state, RandomSource.create(42), ModelData.EMPTY)) {
            var buffer = buffers.getBuffer(RenderTypeHelper.getEntityRenderType(layer, false));
            mc.getBlockRenderer().getModelRenderer().renderModel(pose.last(), buffer, state, baked, 1, 1, 1,
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, layer);
        }
    }
}
