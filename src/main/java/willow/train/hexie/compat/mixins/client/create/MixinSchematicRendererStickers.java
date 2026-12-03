package willow.train.hexie.compat.mixins.client.create;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.simibubi.create.content.schematics.client.SchematicRenderer;
import net.createmod.catnip.levelWrappers.SchematicLevel;
import net.createmod.catnip.render.SuperRenderTypeBuffer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.sticker.StickerMeshCutterBridge.SchematicPreview;
import willow.train.hexie.compat.sticker.TemplateStickers;

@Mixin(value = SchematicRenderer.class, remap = false)
public abstract class MixinSchematicRendererStickers {
    @Shadow @Final protected SchematicLevel schematic;
    @Shadow @Final private BlockPos anchor;
    @Unique private SchematicPreview hexie$stickerPreview;

    @Inject(method = "redraw", at = @At("HEAD"), require = 1)
    private void hexie$buildStickerPreview(CallbackInfo ci) {
        if (hexie$stickerPreview != null) hexie$stickerPreview.close();
        hexie$stickerPreview = null;
        var cutter = HexieBridges.Client.stickerMeshCutter();
        if (cutter == null) return;
        var captured = TemplateStickers.stagedForLevel(schematic);
        boolean previousMode = schematic.renderMode;
        schematic.renderMode = true;
        try {
            hexie$stickerPreview = cutter.createSchematicPreview(schematic, anchor, schematic.getAllPositions(),
                    captured.entries(), captured.images());
        } finally {
            schematic.renderMode = previousMode;
        }
    }

    @WrapOperation(method = "drawLayer", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/renderer/block/ModelBlockRenderer;tesselateBlock(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/client/resources/model/BakedModel;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;ZLnet/minecraft/util/RandomSource;JILnet/neoforged/neoforge/client/model/data/ModelData;Lnet/minecraft/client/renderer/RenderType;)V"), require = 1)
    private void hexie$skipReplacedHost(ModelBlockRenderer renderer, BlockAndTintGetter level, BakedModel model,
                                        BlockState state, BlockPos pos, PoseStack pose, VertexConsumer consumer,
                                        boolean checkSides, RandomSource random, long seed, int overlay,
                                        ModelData modelData, RenderType layer, Operation<Void> original) {
        if (hexie$stickerPreview != null && hexie$stickerPreview.replaces(pos)) return;
        original.call(renderer, level, model, state, pos, pose, consumer, checkSides, random, seed, overlay, modelData, layer);
    }

    @Inject(method = "render", at = @At("TAIL"), require = 1)
    private void hexie$renderStickerPreview(PoseStack pose, SuperRenderTypeBuffer buffers, CallbackInfo ci) {
        if (hexie$stickerPreview != null) hexie$stickerPreview.render(pose, buffers);
    }
}
