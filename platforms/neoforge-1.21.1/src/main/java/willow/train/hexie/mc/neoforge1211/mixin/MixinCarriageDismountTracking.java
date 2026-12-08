package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.CarriagePlayerConnectionAccess;
import willow.train.hexie.mc.neoforge1211.consist.CarriageRuntimeEntity;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;

/** Leave client-resolved seat exits out of the tracker's redundant world teleport. */
@Mixin(ServerEntity.class)
public abstract class MixinCarriageDismountTracking {
    @Shadow @Final private Entity entity;

    @ModifyExpressionValue(method = "sendChanges", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerEntity;removedPassengers(Ljava/util/List;Ljava/util/List;)Ljava/util/stream/Stream;"))
    private Stream<Entity> hexie$clientResolvedSeatExit(Stream<Entity> removed) {
        UUID carriageId = null;
        if (entity instanceof HexieSeatEntity seat) {
            carriageId = seat.attachedCarriageId().orElse(null);
        } else if (entity instanceof CarriageRuntimeEntity car) {
            carriageId = car.carriageId().orElse(null);
        }
        if (carriageId == null) return removed;
        UUID carId = carriageId;
        // sendChanges has already broadcast the actual passenger list. Its following
        // forEach only teleports departing players to their server position; that would
        // clear our pending local exit on both sides before the client can place it.
        // Filter only this call site: real teleports still cancel carriage following.
        return removed.filter(passenger -> !(passenger instanceof ServerPlayer player)
                || !(ServerCarriagePlayerManager.attachedCarriageId(player.getUUID()).filter(carId::equals).isPresent()
                || (player.connection instanceof CarriagePlayerConnectionAccess connection
                && connection.hexie$wasCarriedBy(carId))));
    }
}
