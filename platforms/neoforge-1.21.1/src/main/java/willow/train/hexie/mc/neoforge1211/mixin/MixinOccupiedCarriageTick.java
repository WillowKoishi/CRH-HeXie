package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;

/**
 * Ensures an occupied moving {@link HexieSeatEntity} or standing local player still ticks cleanly
 * when terrain excludes them from vanilla's client {@link EntityTickList}.
 */
@Mixin(ClientLevel.class)
public abstract class MixinOccupiedCarriageTick {
    @WrapOperation(method = "tickEntities", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/entity/EntityTickList;forEach(Ljava/util/function/Consumer;)V"))
    private void hexie$tickOccupiedCarriage(EntityTickList entities, Consumer<Entity> tick, Operation<Void> original) {
        var player = Minecraft.getInstance().player;
        if (player == null || player.level() != (Object) this) {
            original.call(entities, tick);
            return;
        }
        HexieSeatEntity seat = (player.getVehicle() instanceof HexieSeatEntity hs && hs.attachedCarriageId().isPresent())
                ? hs : null;
        boolean supplementSeat = seat != null && !entities.contains(seat);
        boolean supplementPlayer = seat == null && !player.isPassenger()
                && ClientCarriagePhysicsController.isLocalPlayerAttached() && !entities.contains(player);
        if (!supplementSeat && !supplementPlayer) {
            original.call(entities, tick);
            return;
        }
        int seatAge = supplementSeat ? seat.tickCount : -1;
        int playerAge = supplementPlayer ? player.tickCount : -1;
        original.call(entities, tick);
        if (supplementSeat && !seat.isRemoved() && seat.tickCount == seatAge && player.getVehicle() == seat) {
            tick.accept(seat);
        } else if (supplementPlayer && !player.isRemoved() && !player.isPassenger()
                && player.tickCount == playerAge && ClientCarriagePhysicsController.isLocalPlayerAttached()) {
            tick.accept(player);
        }
    }
}
