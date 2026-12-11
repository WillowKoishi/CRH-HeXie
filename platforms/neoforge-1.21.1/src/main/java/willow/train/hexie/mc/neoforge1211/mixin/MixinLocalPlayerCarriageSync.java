package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.consist.CarriageCamera;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;

/**
 * Client-only LocalPlayer sync hook:
 * <ul>
 *   <li>Projects 3-axis carriage-local camera look at {@code LocalPlayer.tick} HEAD before movement input;</li>
 *   <li>Keeps {@link LocalPlayer} ticking smoothly inside moving carriages even over unloaded client chunks;</li>
 *   <li>Defers vanilla {@link ServerboundMovePlayerPacket} until after {@code ClientTickEvent.Post} resolves
 *       native pure-client carriage SAT collision, replacing it with {@code PLAYER_RELATIVE_MOVE_C2S} when attached.</li>
 * </ul>
 */
@Mixin(LocalPlayer.class)
public abstract class MixinLocalPlayerCarriageSync {
    @Inject(method = "tick", at = @At("HEAD"))
    private void hexie$projectCarriageCameraBeforeTick(CallbackInfo ci) {
        CarriageCamera.beforePlayerTick();
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void hexie$preserveCarriedOldPosition(CallbackInfo ci) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        if (self == Minecraft.getInstance().player) {
            ClientCarriagePhysicsController.afterLocalPlayerTick(self);
        }
    }

    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;hasChunkAt(II)Z"))
    private boolean hexie$tickWhileOnCarriage(boolean loaded) {
        return loaded || ((Object) this == Minecraft.getInstance().player
                && ClientCarriagePhysicsController.isLocalPlayerAttached());
    }

    @WrapOperation(method = "sendPosition", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private void hexie$deferMovePacketForCarriageSync(ClientPacketListener connection, Packet<?> packet,
                                                      Operation<Void> original) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        Minecraft mc = Minecraft.getInstance();
        if (!(packet instanceof ServerboundMovePlayerPacket) || self.isPassenger()
                || self != mc.player || mc.isPaused()) {
            original.call(connection, packet);
            return;
        }
        ClientCarriagePhysicsController.deferVanillaMovePacket(() -> original.call(connection, packet));
    }
}
