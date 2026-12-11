package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;

/**
 * Direct client-side single-block / single-BlockEntity lifecycle hook on {@link LevelChunk}
 * so HeXie world rendering responds only to exact block/BE changes instead of polling or rescanning chunks.
 */
@Mixin(LevelChunk.class)
public abstract class MixinClientLevelChunkEvents {
    @Shadow @Final Level level;

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void hexie$onClientSetBlockState(BlockPos pos, BlockState state, boolean isMoving,
                                             CallbackInfoReturnable<BlockState> cir) {
        if (this.level instanceof ClientLevel clientLevel) {
            BlockState oldState = cir.getReturnValue();
            if (oldState != null && oldState != state) {
                NeoForgeWorldRenderBridge.onClientBlockStateChanged(
                        clientLevel, (LevelChunk) (Object) this, pos, oldState, state);
            }
        }
    }

    @Inject(method = "setBlockEntity", at = @At("TAIL"))
    private void hexie$onClientSetBlockEntity(BlockEntity blockEntity, CallbackInfo ci) {
        if (this.level instanceof ClientLevel clientLevel && blockEntity != null) {
            NeoForgeWorldRenderBridge.onClientBlockEntitySet(
                    clientLevel, (LevelChunk) (Object) this, blockEntity);
        }
    }

    @Inject(method = "removeBlockEntity", at = @At("HEAD"))
    private void hexie$onClientRemoveBlockEntity(BlockPos pos, CallbackInfo ci) {
        if (this.level instanceof ClientLevel clientLevel && pos != null) {
            NeoForgeWorldRenderBridge.onClientBlockEntityRemoved(
                    clientLevel, (LevelChunk) (Object) this, pos);
        }
    }
}
