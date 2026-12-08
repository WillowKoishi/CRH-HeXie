package dev.hexie.renderer.sodium.mixin;

import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.hexie.renderer.mc.ClientRenderState;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.SortedSet;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips idle or HeXieRenderer-owned world BlockEntities BEFORE Sodium calls PoseStack.pushPose(),
 * PoseStack.translate(), BlockEntityType.isValid(), and PoseStack.popPose() (eliminates ~5.5% CPU!).
 */
@Mixin(value = SodiumWorldRenderer.class, remap = false)
public abstract class SodiumBlockEntitySkipMixin {
    @Inject(
            method = "renderBlockEntity(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/RenderBuffers;Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;FLnet/minecraft/client/renderer/MultiBufferSource$BufferSource;DDDLnet/minecraft/client/renderer/blockentity/BlockEntityRenderDispatcher;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/client/player/LocalPlayer;Lcom/llamalad7/mixinextras/sugar/ref/LocalBooleanRef;)V",
            at = @At("HEAD"),
            cancellable = true)
    private static void hexie$skipIdleOrManagedBlockEntity(
            PoseStack matrices,
            RenderBuffers bufferBuilders,
            Long2ObjectMap<SortedSet<BlockDestructionProgress>> blockBreakingProgressions,
            float tickDelta,
            MultiBufferSource.BufferSource immediate,
            double x,
            double y,
            double z,
            BlockEntityRenderDispatcher dispatcher,
            BlockEntity entity,
            LocalPlayer player,
            LocalBooleanRef isGlowing,
            CallbackInfo ci) {
        if (ClientRenderState.shouldSkipWorldBlockEntity(entity)) {
            ci.cancel();
        }
    }
}
