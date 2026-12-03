package willow.train.hexie.render.sticker;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RenderShape;
import net.neoforged.neoforge.client.model.data.ModelData;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.sticker.StickerMeshCutterBridge.SchematicPreview;
import willow.train.hexie.core.sticker.StickerEntry;
import willow.train.hexie.core.sticker.StickerMode;

/** Cached meshes in schematic-local coordinates, rendered with Create's existing preview pose. */
final class SchematicStickerPreview implements SchematicPreview {
    private final Set<BlockPos> replacedBlocks = new HashSet<>();
    private final Map<RenderType, StickerPreviewMesh> layers = new LinkedHashMap<>();
    private final List<DecalMesh> decals = new ArrayList<>();
    private final Runnable release;

    SchematicStickerPreview(Level level, BlockPos anchor, Iterable<BlockPos> positions,
                             List<StickerEntry> entries, Map<String, byte[]> images, BlockModelCutter cutter,
                             Runnable release) {
        this.release = release;
        images.forEach((hash, bytes) -> HexieBridges.sticker().putClientImage(hash, bytes));
        var dispatcher = Minecraft.getInstance().getBlockRenderer();
        var pose = new PoseStack();
        var random = RandomSource.create();
        for (BlockPos local : positions) {
            BlockPos pos = local.offset(anchor).immutable();
            if (!cutter.hasCandidateCutAt(pos)) continue;
            var state = level.getBlockState(pos);
            if (state.getRenderShape() != RenderShape.MODEL) continue;
            var model = dispatcher.getBlockModel(state);
            var entity = level.getBlockEntity(pos);
            ModelData data = entity == null ? ModelData.EMPTY : entity.getModelData();
            data = model.getModelData(level, pos, state, data);
            long seed = state.getSeed(pos);
            random.setSeed(seed);
            var untouchedLayers = new ArrayList<RenderType>();
            boolean replaced = false;
            pose.pushPose();
            pose.translate(local.getX(), local.getY(), local.getZ());
            for (RenderType layer : model.getRenderTypes(state, random, data)) {
                random.setSeed(seed);
                boolean cut = cutter.tesselateCutBlock(dispatcher, state, pos, level, pose, layer(layer),
                        this::layer, random, data, layer);
                if (cut) replaced = true;
                else untouchedLayers.add(layer);
            }
            if (replaced) {
                replacedBlocks.add(pos);
                for (RenderType layer : untouchedLayers) {
                    random.setSeed(seed);
                    dispatcher.getModelRenderer().tesselateBlock(level, model, state, pos, pose, layer(layer),
                            true, random, seed, OverlayTexture.NO_OVERLAY, data, layer);
                }
            }
            pose.popPose();
        }
        pose.translate(-anchor.getX(), -anchor.getY(), -anchor.getZ());
        for (StickerEntry entry : entries) {
            if (entry.mode() != StickerMode.DECAL || !entry.decal().hasImage()) continue;
            var mesh = new StickerPreviewMesh();
            StickerWorldRenderer.tesselateDecal(level, entry, pose, mesh, true);
            if (mesh.vertexCount() > 0) decals.add(new DecalMesh(entry.decal().imageHash(), mesh));
        }
    }

    private StickerPreviewMesh layer(RenderType type) { return layers.computeIfAbsent(type, key -> new StickerPreviewMesh()); }

    @Override public boolean replaces(BlockPos pos) { return replacedBlocks.contains(pos); }

    @Override public void render(PoseStack pose, MultiBufferSource buffers) {
        layers.forEach((type, mesh) -> {
            if (mesh.vertexCount() > 0) mesh.render(pose, buffers.getBuffer(type));
        });
        for (var decal : decals) {
            var texture = StickerWorldRenderer.resolveDecalTexture(decal.hash());
            if (texture != null) decal.mesh().render(pose, buffers.getBuffer(RenderType.entityTranslucent(texture)));
        }
    }

    @Override public void close() {
        release.run();
        replacedBlocks.clear();
        layers.clear();
        decals.clear();
    }

    private record DecalMesh(String hash, StickerPreviewMesh mesh) {}
}
